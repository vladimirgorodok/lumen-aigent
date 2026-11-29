package ru.lumen.aigent.data.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import ru.lumen.aigent.domain.model.ChatMessage
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.domain.model.ModelInfo
import ru.lumen.aigent.domain.model.Role
import ru.lumen.aigent.domain.model.ToolCall
import ru.lumen.aigent.domain.model.ToolDefinition
import java.util.concurrent.TimeUnit

/**
 * Универсальный OpenAI-совместимый клиент.
 * Работает с RouterAI (https://routerai.ru/api/v1) и любым OpenAI-совместимым endpoint.
 * Поддерживает стриминг (SSE) и вызов инструментов (tool_calls).
 */
class LlmClient(
    private val baseUrl: String,
    private val apiKey: String,
    /** Таймаут чтения ответа, сек (устанавливается провайдером). */
    readTimeoutSec: Long = 300,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    // ----- Wire-модели (tool_calls) -----

    private data class WireToolCall(
        val id: String,
        val type: String = "function",
        val function: WireFunction,
    )

    private data class WireFunction(val name: String, val arguments: String)

    private data class WireTool(
        val type: String = "function",
        val function: WireFunctionDef,
    )

    private data class WireFunctionDef(
        val name: String,
        val description: String,
        val parameters: JsonObject,
    )

    /** Плагины RouterAI (веб-поиск). Игнорируется другими серверами. */
    private data class RouterAiPlugin(
        val id: String = "web",
        val max_results: Int = 5,
    )

    // ----- Публичный API -----

    /** Параметры генерации; null-поля не отправляются в API. */
    data class GenParams(
        val temperature: Double? = null,
        val maxTokens: Int? = null,
        val topP: Double? = null,
    )

    /**
     * Отправляет сообщения и возвращает полный ответ (без стриминга).
     */
    suspend fun complete(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        webSearch: Boolean = false,
        maxSearchResults: Int = 5,
        gen: GenParams? = null,
    ): ChatMessage = withContext(Dispatchers.IO) {
        val body = buildRequest(model, messages, tools, webSearch, maxSearchResults, stream = false, gen = gen)
        val request = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()

        http.newCall(request).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}: ${resp.body?.string()?.take(500)}" }
            val payload = json.parseToJsonElement(resp.body!!.string()).jsonObject
            parseChoice(payload)
        }
    }

    /**
     * Стриминговый вариант: эмитит кусочки текста и (в конце) tool_calls.
     */
    fun stream(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        webSearch: Boolean = false,
        maxSearchResults: Int = 5,
        gen: GenParams? = null,
    ): Flow<StreamEvent> = callbackFlow {
        val body = buildRequest(model, messages, tools, webSearch, maxSearchResults, stream = true, gen = gen)
        val request = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body)
            .build()

        var es: EventSource? = null
        try {
            es = EventSources.createFactory(http).newEventSource(request, object : EventSourceListener() {
                val contentBuf = StringBuilder()
                val toolBuf = mutableMapOf<Int, StringBuilder>() // index -> arguments
                val toolNames = mutableMapOf<Int, String>()
                val toolIds = mutableMapOf<Int, String>()

                override fun onEvent(es: EventSource, id: String?, type: String?, data: String) {
                    if (data == "[DONE]") {
                        flushTools()
                        trySend(StreamEvent.Done)
                        close()
                        return
                    }
                    runCatching {
                        val chunk = json.parseToJsonElement(data).jsonObject
                        // Токены (usage) — в финальном чанке, когда stream_options.include_usage
                        chunk["usage"]?.jsonObject?.let { u ->
                            val pt = u["prompt_tokens"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                            val ct = u["completion_tokens"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                            if (pt > 0 || ct > 0) trySend(StreamEvent.Usage(pt, ct))
                        }
                        val delta = chunk["choices"]?.jsonArray?.firstOrNull()
                            ?.jsonObject?.get("delta")?.jsonObject ?: return
                        delta["content"]?.jsonPrimitive?.content?.let { piece ->
                            contentBuf.append(piece)
                            trySend(StreamEvent.Delta(piece))
                        }
                        delta["tool_calls"]?.jsonArray?.forEach { tc ->
                            val obj = tc.jsonObject
                            val idx = obj["index"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                            obj["id"]?.jsonPrimitive?.content?.let { toolIds[idx] = it }
                            obj["function"]?.jsonObject?.let { fn ->
                                fn["name"]?.jsonPrimitive?.content?.let { toolNames[idx] = it }
                                fn["arguments"]?.jsonPrimitive?.content?.let { args ->
                                    toolBuf.getOrPut(idx) { StringBuilder() }.append(args)
                                }
                            }
                        }
                    }
                }

                fun flushTools() {
                    if (toolBuf.isEmpty()) return
                    val calls = toolBuf.map { (idx, sb) ->
                        ToolCall(
                            id = toolIds[idx] ?: "call_$idx",
                            name = toolNames[idx] ?: "unknown",
                            argumentsJson = sb.toString().ifBlank { "{}" },
                        )
                    }
                    trySend(StreamEvent.ToolCalls(calls))
                }

                override fun onFailure(es: EventSource, t: Throwable?, resp: okhttp3.Response?) {
                    trySend(StreamEvent.Error(t ?: IllegalStateException("SSE failed")))
                    close()
                }

                override fun onClosed(es: EventSource) {
                    close()
                }
            })
        } catch (e: Exception) {
            trySend(StreamEvent.Error(e))
            close()
        }
        awaitClose { es?.cancel() }
    }

    // ----- Служебное -----

    /**
     * Wire-сообщение: role + content (строка ИЛИ массив частей) + tool_calls.
     * Строится вручную, чтобы content был либо строкой, либо vision-массивом.
     */
    private fun WireMessageRaw(
        role: String,
        contentElement: kotlinx.serialization.json.JsonElement? = null,
        toolCalls: List<WireToolCall>? = null,
        toolCallId: String? = null,
    ): JsonObject = buildJsonObject {
        put("role", role)
        contentElement?.let { put("content", it) }
        toolCalls?.let { calls ->
            put("tool_calls", buildJsonArray {
                calls.forEach { tc ->
                    addJsonObject {
                        put("id", tc.id)
                        put("type", tc.type)
                        putJsonObject("function") {
                            put("name", tc.function.name)
                            put("arguments", tc.function.arguments)
                        }
                    }
                }
            })
        }
        toolCallId?.let { put("tool_call_id", it) }
    }

    private fun buildRequest(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        webSearch: Boolean,
        maxSearchResults: Int,
        stream: Boolean,
        gen: GenParams? = null,
    ): okhttp3.RequestBody {
        val wireMessages = messages.map { m ->
            // User с картинками → content как массив частей (OpenAI vision), строится вручную
            if (m.role == Role.USER && m.images.isNotEmpty()) {
                val parts = buildJsonArray {
                    addJsonObject { put("type", "text"); put("text", m.content) }
                    m.images.forEach { dataUrl ->
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", dataUrl) }
                        }
                    }
                }
                return@map WireMessageRaw(
                    role = "user",
                    contentElement = parts,
                )
            }
            when (m.role) {
                Role.ASSISTANT -> WireMessageRaw(
                    role = "assistant",
                    contentElement = kotlinx.serialization.json.JsonPrimitive(m.content).takeIf { m.content.isNotBlank() },
                    toolCalls = m.toolCalls.map { tc ->
                        WireToolCall(tc.id, "function", WireFunction(tc.name, tc.argumentsJson))
                    }.takeIf { it.isNotEmpty() },
                )
                Role.TOOL -> WireMessageRaw(role = "tool", contentElement = kotlinx.serialization.json.JsonPrimitive(m.content), toolCallId = m.toolCallId)
                else -> WireMessageRaw(role = m.role.name.lowercase(), contentElement = kotlinx.serialization.json.JsonPrimitive(m.content))
            }
        }
        val wireTools = tools.takeIf { it.isNotEmpty() }?.map {
            WireTool("function", WireFunctionDef(it.name, it.description,
                json.parseToJsonElement(it.parametersSchemaJson).jsonObject))
        }
        val plugins = if (webSearch) listOf(RouterAiPlugin(max_results = maxSearchResults)) else null
        val bodyJson = buildJsonObject {
            put("model", model)
            put("messages", buildJsonArray { wireMessages.forEach { add(it) } })
            if (stream) {
                put("stream", true)
                // Просим сервер прислать usage в конце стрима
                putJsonObject("stream_options") { put("include_usage", true) }
            }
            // Параметры генерации (null не отправляем — серверный дефолт)
            gen?.temperature?.let { put("temperature", it) }
            gen?.maxTokens?.let { if (it > 0) put("max_tokens", it) }
            gen?.topP?.let { put("top_p", it) }
            wireTools?.let { ts ->
                put("tools", buildJsonArray {
                    ts.forEach { t ->
                        addJsonObject {
                            put("type", t.type)
                            putJsonObject("function") {
                                put("name", t.function.name)
                                put("description", t.function.description)
                                put("parameters", t.function.parameters)
                            }
                        }
                    }
                })
            }
            plugins?.let { ps ->
                put("plugins", buildJsonArray {
                    ps.forEach { p -> addJsonObject { put("id", p.id); put("max_results", p.max_results) } }
                })
            }
        }
        return bodyJson.toString().toRequestBody("application/json".toMediaType())
    }

    private fun parseChoice(payload: JsonObject): ChatMessage {
        val msg = payload["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")?.jsonObject
            ?: throw IllegalStateException("Нет поля choices[0].message в ответе")
        val content = msg["content"]?.jsonPrimitive?.content ?: ""
        val calls = msg["tool_calls"]?.jsonArray?.map { tc ->
            val obj = tc.jsonObject
            ToolCall(
                id = obj["id"]?.jsonPrimitive?.content ?: "",
                name = obj["function"]?.jsonObject?.get("name")?.jsonPrimitive?.content ?: "",
                argumentsJson = obj["function"]?.jsonObject?.get("arguments")?.jsonPrimitive?.content ?: "{}",
            )
        } ?: emptyList()
        return ChatMessage(role = Role.ASSISTANT, content = content, toolCalls = calls)
    }

    /** Проверка соединения и получение списка моделей. */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/models")
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            val payload = json.parseToJsonElement(resp.body!!.string()).jsonObject
            payload["data"]?.jsonArray?.map { it.jsonObject["id"]?.jsonPrimitive?.content ?: "" }
                ?.filter { it.isNotBlank() } ?: emptyList()
        }
    }

    /**
     * Богатый список моделей: цены (₽/1М токенов) и категории из output_modalities.
     * Работает с RouterAI (/models отдаёт pricing и architecture);
     * для других серверов поля отсутствуют — вернутся null/TEXT.
     */
    suspend fun listModelsDetailed(): List<ModelInfo> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$baseUrl/models")
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        http.newCall(request).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            val payload = json.parseToJsonElement(resp.body!!.string()).jsonObject
            payload["data"]?.jsonArray?.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                if (id.isBlank()) return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.content ?: id.substringAfterLast('/')

                // Цены: pricing в ₽ за токен → умножаем на 1М
                val pricing = obj["pricing"] as? JsonObject
                val out = doubleField(pricing, "completion")
                val inp = doubleField(pricing, "prompt")

                // Категория из architecture.output_modalities
                val outMod = obj["architecture"]?.jsonObject?.get("output_modalities")?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
                val category = when {
                    "image" in outMod -> ModelCategory.IMAGE
                    "video" in outMod -> ModelCategory.VIDEO
                    "audio" in outMod -> ModelCategory.SPEECH
                    else -> ModelCategory.TEXT
                }

                ModelInfo(
                    id = id,
                    providerId = "",
                    displayName = name,
                    category = category,
                    pricePerMillion = out?.times(1_000_000),
                    priceInPerMillion = inp?.times(1_000_000),
                )
            } ?: emptyList()
        }
    }

    /** Безопасное чтение числового поля JSON-объекта. */
    private fun doubleField(obj: JsonObject?, name: String): Double? {
        val v = obj?.get(name) ?: return null
        if (v is JsonNull) return null
        return runCatching { v.jsonPrimitive.content.toDoubleOrNull() }.getOrNull()
    }
}

/** События стриминга. */
sealed class StreamEvent {
    data class Delta(val text: String) : StreamEvent()
    data class ToolCalls(val calls: List<ToolCall>) : StreamEvent()
    data class Error(val throwable: Throwable) : StreamEvent()
    /** Токены за запрос (если сервер вернул usage). */
    data class Usage(val promptTokens: Int, val completionTokens: Int) : StreamEvent()
    object Done : StreamEvent()
}
