package ru.lumen.aigent.data.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lumen.aigent.domain.model.ModelCategory
import java.util.concurrent.TimeUnit

/**
 * Генерация медиа (image/video/speech) через RouterAI.
 * Основано на документации RouterAI: асинхронные задачи + polling статуса.
 */
class MediaClient(private val baseUrl: String, private val apiKey: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class CreateReq(val model: String, val prompt: String, val input: String? = null)

    /** Запускает генерацию, возвращает URL задачи для поллинга. */
    suspend fun create(category: ModelCategory, model: String, prompt: String): String =
        withContext(Dispatchers.IO) {
            val path = when (category) {
                ModelCategory.IMAGE -> "/images/generations"
                ModelCategory.VIDEO -> "/videos"
                ModelCategory.SPEECH -> "/audio/speech"
                else -> error("Категория $category не является медиа")
            }
            val body = json.encodeToString(CreateReq(model = model, prompt = prompt, input = prompt))
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("$baseUrl$path")
                .header("Authorization", "Bearer $apiKey")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code}: ${resp.body?.string()?.take(300)}" }
                val root = json.parseToJsonElement(resp.body!!.string()).jsonObject
                // RouterAI: id + polling_url / url
                root["polling_url"]?.jsonPrimitive?.content
                    ?: root["url"]?.jsonPrimitive?.content
                    ?: root["id"]?.jsonPrimitive?.content?.let { "$baseUrl$path/${it}" }
                    ?: throw IllegalStateException("Нет id задачи в ответе")
            }
        }

    /** Опрашивает статус задачи; возвращает URL готового медиа или null (ещё не готово). */
    suspend fun poll(pollingUrl: String): String? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(pollingUrl).header("Authorization", "Bearer $apiKey").build()
        http.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            val root = json.parseToJsonElement(resp.body!!.string()).jsonObject
            val status = root["status"]?.jsonPrimitive?.content ?: "unknown"
            when (status) {
                "completed", "succeeded", "done" ->
                    root["output_url"]?.jsonPrimitive?.content
                        ?: root["url"]?.jsonPrimitive?.content
                        ?: root["data"]?.jsonArray?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.content
                "failed", "error" -> throw IllegalStateException("Генерация не удалась")
                else -> null
            }
        }
    }
}
