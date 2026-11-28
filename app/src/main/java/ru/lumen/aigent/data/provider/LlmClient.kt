package ru.lumen.aigent.data.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import ru.lumen.aigent.domain.model.ChatMessage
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
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    // ----- Запросы/ответы (OpenAI chat.completions) -----

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<WireMessage>,
        val stream: Boolean = false,
        val tools: List<WireTool>? = null,
        /** Плагины RouterAI (веб-поиск). Игнорируется другими серверами. */
        val plugins: List<RouterAiPlugin>? = null,
    )

    @Serializable
    private data class RouterAiPlugin(
        val id: String = "web",
        val max_results: Int = 5,
    )

    @Serializable
    private data class WireMessage(
        val role: String,
        val content: String? = null,
        val tool_calls: List<WireToolCall>? = null,
        val tool_call_id: String? = null,
    )

    @Serializable
    private data class WireToolCall(
        val id: String,
        val type: String = "function",
        val function: WireFunction,
    )

    @Serializable
    private data class WireFunction(val name: String, val arguments: String)

    @Serializable
    private data class WireTool(
        val type: String = "function",
        val function: WireFunctionDef,
    )

    @Serializable
    private data class WireFunctionDef(
        val name: String,
        val description: String,
        val parameters: JsonObject,
    )

    // ----- Публичный API -----

    /**
     * Отправляет сообщения и возвращает полный ответ (без стриминга).
     */
    suspend fun complete(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        webSearch: Boolean = false,
        maxSearchResults: Int = 5,
    ): ChatMessage = withContext(Dispatchers.IO) {
        val body = buildRequest(model, messages, tools, webSearch, maxSearchResults, stream = false)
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
    ): Flow<StreamEvent> = callbackFlow {
        val body = buildRequest(model, messages, tools, webSearch, maxSearchResults, stream = true)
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

    private fun buildRequest(
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        webSearch: Boolean,
        maxSearchResults: Int,
        stream: Boolean,
    ): okhttp3.RequestBody {
        val wireMessages = messages.map { m ->
            when (m.role) {
                Role.ASSISTANT -> WireMessage(
                    role = "assistant",
                    content = m.content.ifBlank { null },
                    tool_calls = m.toolCalls.map { tc ->
                        WireToolCall(tc.id, "function", WireFunction(tc.name, tc.argumentsJson))
                    }.takeIf { it.isNotEmpty() },
                )
                Role.TOOL -> WireMessage(role = "tool", content = m.content, tool_call_id = m.toolCallId)
                else -> WireMessage(role = m.role.name.lowercase(), content = m.content)
            }
        }
        val wireTools = tools.takeIf { it.isNotEmpty() }?.map {
            WireTool("function", WireFunctionDef(it.name, it.description,
                json.parseToJsonElement(it.parametersSchemaJson).jsonObject))
        }
        val plugins = if (webSearch) listOf(RouterAiPlugin(max_results = maxSearchResults)) else null
        val req = ChatRequest(model, wireMessages, stream, wireTools, plugins)
        return json.encodeToString(req).toRequestBody("application/json".toMediaType())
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
}

/** События стриминга. */
sealed class StreamEvent {
    data class Delta(val text: String) : StreamEvent()
    data class ToolCalls(val calls: List<ToolCall>) : StreamEvent()
    data class Error(val throwable: Throwable) : StreamEvent()
    object Done : StreamEvent()
}
