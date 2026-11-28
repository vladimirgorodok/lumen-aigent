package ru.lumen.aigent.data.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lumen.aigent.data.settings.ExternalSearchEngine
import ru.lumen.aigent.domain.model.ToolDefinition
import java.util.concurrent.TimeUnit

/** Результат веб-поиска. */
@Serializable
data class SearchResult(
    val title: String,
    val url: String,
    val snippet: String,
)

/**
 * Инструмент веб-поиска.
 * RouterAI-поиск реализован на уровне плагина в LlmClient (plugins: [{id:"web"}]),
 * здесь — внешний поиск через SerpApi/Brave/Tavily по выбору пользователя.
 */
class WebSearchTool(
    private val engine: ExternalSearchEngine,
    private val apiKey: String,
    private val maxResults: Int = 5,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    val definition = ToolDefinition(
        name = "web_search",
        description = "Ищет актуальную информацию в интернете. Используй для свежих данных, документов, версий библиотек.",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "query":{"type":"string","description":"Поисковый запрос"}
            },"required":["query"]}
        """.trimIndent(),
    )

    /** Выполняет поиск. Вызывается агентом, когда модель запросила web_search. */
    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        when (engine) {
            ExternalSearchEngine.SERPAPI -> serpApi(query)
            ExternalSearchEngine.BRAVE -> brave(query)
            ExternalSearchEngine.TAVILY -> tavily(query)
            ExternalSearchEngine.NONE -> emptyList()
        }
    }

    private fun serpApi(query: String): List<SearchResult> {
        val url = "https://serpapi.com/search.json?engine=google&q=${enc(query)}&api_key=$apiKey"
        val root = fetchJson(url)
        val arr = root.jsonObjectValue()["organic_results"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            SearchResult(
                title = obj.str("title"),
                url = obj.str("link"),
                snippet = obj.str("snippet"),
            )
        }.take(maxResults)
    }

    private fun brave(query: String): List<SearchResult> {
        val request = Request.Builder()
            .url("https://api.search.brave.com/res/v1/web/search?q=${enc(query)}&count=$maxResults")
            .header("X-Subscription-Token", apiKey)
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { resp ->
            require(resp.isSuccessful) { "Brave HTTP ${resp.code}" }
            val root = json.parseToJsonElement(resp.body!!.string()).jsonObjectValue()
            val arr = root["web"]
                ?.jsonObjectValue()
                ?.get("results")
                ?.jsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                SearchResult(
                    title = obj.str("title"),
                    url = obj.str("url"),
                    snippet = obj.str("description"),
                )
            }
        }
    }

    private fun tavily(query: String): List<SearchResult> {
        val body = json.encodeToString(TavilyReq(query, maxResults))
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://api.tavily.com/search")
            .post(body)
            .build()
        http.newCall(request).execute().use { resp ->
            require(resp.isSuccessful) { "Tavily HTTP ${resp.code}" }
            val root = json.parseToJsonElement(resp.body!!.string()).jsonObjectValue()
            val arr = root["results"]?.jsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                SearchResult(
                    title = obj.str("title"),
                    url = obj.str("url"),
                    snippet = obj.str("content"),
                )
            }
        }
    }

    private fun fetchJson(url: String) =
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            json.parseToJsonElement(resp.body!!.string())
        }

    /** JsonObject без null-проверок: для чтения полей ответа API. */
    private fun JsonElement.jsonObjectValue(): JsonObject = this.jsonObject

    /** Читает строковое поле объекта (пустая строка, если поля нет). */
    private fun JsonObject.str(name: String): String =
        this[name]?.toString()?.removePrefix("\"")?.removeSuffix("\"") ?: ""

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    @Serializable private data class TavilyReq(val query: String, val max_results: Int)
}
