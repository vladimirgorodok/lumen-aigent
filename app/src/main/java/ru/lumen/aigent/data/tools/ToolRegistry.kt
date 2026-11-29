package ru.lumen.aigent.data.tools

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.objecthunter.exp4j.ExpressionBuilder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lumen.aigent.domain.model.ToolDefinition
import java.io.File
import java.util.concurrent.TimeUnit

/** Реестр всех инструментов агента. Выполняет tool_calls от модели. */
class ToolRegistry(
    private val context: Context,
    private val searchTool: WebSearchTool?,
    /** Таймаут HTTP-инструмента, сек (берётся из настроек провайдера). */
    readTimeoutSec: Long = 60,
) {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .build()

    private val filesDir = File(context.filesDir, "agent_files").apply { mkdirs() }

    /** Сборка APK (Termux/облако). Включается, если задан сервис. */
    var buildCallback: (suspend (String, String, String, Boolean) -> String)? = null

    fun definitions(): List<ToolDefinition> = buildList {
        searchTool?.let { add(it.definition) }
        add(httpToolDef)
        add(readFileDef)
        add(writeFileDef)
        add(calcDef)
        if (buildCallback != null) add(buildApkDef)
    }

    /** Выполняет вызов инструмента, возвращает строку-результат для модели. */
    suspend fun execute(name: String, argumentsJson: String): String = withContext(Dispatchers.IO) {
        val args = runCatching { json.parseToJsonElement(argumentsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        runCatching {
            when (name) {
                "web_search" -> {
                    val t = searchTool ?: return@runCatching "Ошибка: внешний поиск не настроен"
                    val query = args.str("query")
                    t.search(query).joinToString("\n\n") { "• ${it.title}\n${it.url}\n${it.snippet}" }
                        .ifEmpty { "Ничего не найдено" }
                }
                "http_request" -> httpRequest(args)
                "read_file" -> readFile(args.str("path"))
                "write_file" -> writeFile(args.str("path"), args.str("content"))
                "calculator" -> calculator(args.str("expression"))
                "build_android_apk" -> {
                    val cb = buildCallback ?: return@runCatching "Сборка APK недоступна"
                    cb(
                        args.str("app_name"),
                        args.str("package_name"),
                        args.str("description"),
                        args.str("counter").toBoolean(),
                    )
                }
                else -> "Неизвестный инструмент: $name"
            }
        }.getOrElse { "Ошибка инструмента $name: ${it.message}" }
    }

    // ----- HTTP -----

    private val httpToolDef = ToolDefinition(
        name = "http_request",
        description = "Выполняет HTTP-запрос к любому API и возвращает ответ (до 4000 символов).",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "method":{"type":"string","enum":["GET","POST","PUT","DELETE"],"description":"HTTP-метод"},
              "url":{"type":"string","description":"Полный URL"},
              "headers":{"type":"object","description":"Заголовки {\"Имя\":\"Значение\"}","additionalProperties":{"type":"string"}},
              "body":{"type":"string","description":"Тело запроса (для POST/PUT)"}
            },"required":["method","url"]}
        """.trimIndent(),
    )

    private fun httpRequest(args: JsonObject): String {
        val method = args.str("method").uppercase().ifBlank { "GET" }
        val url = args.str("url")
        val builder = Request.Builder().url(url)
        args["headers"]?.jsonObject?.forEach { (k, v) -> builder.header(k, v.jsonPrimitive.content) }
        val bodyStr = args.str("body")
        when (method) {
            "POST", "PUT" -> builder.method(method, bodyStr.toRequestBody("application/json; charset=utf-8".toMediaType()))
            "DELETE" -> builder.delete()
            else -> builder.get()
        }
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            return "HTTP ${resp.code}\n${text.take(4000)}"
        }
    }

    // ----- Файлы (песочница внутри filesDir/agent_files) -----

    private val readFileDef = ToolDefinition(
        name = "read_file",
        description = "Читает текстовый файл из рабочего каталога агента.",
        parametersSchemaJson = """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""".trimIndent(),
    )

    private val writeFileDef = ToolDefinition(
        name = "write_file",
        description = "Записывает текстовый файл в рабочий каталог агента.",
        parametersSchemaJson = """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}""".trimIndent(),
    )

    private fun safeFile(path: String): File? {
        val f = File(filesDir, path)
        return if (f.canonicalPath.startsWith(filesDir.canonicalPath)) f else null
    }

    private fun readFile(path: String): String {
        val f = safeFile(path) ?: return "Ошибка: путь вне песочницы"
        if (!f.isFile) return "Файл не найден: $path"
        return f.readText().take(8000)
    }

    private fun writeFile(path: String, content: String): String {
        val f = safeFile(path) ?: return "Ошибка: путь вне песочницы"
        f.parentFile?.mkdirs()
        f.writeText(content)
        return "Записано ${content.length} символов в $path"
    }

    // ----- Калькулятор -----

    private val calcDef = ToolDefinition(
        name = "calculator",
        description = "Вычисляет математическое выражение: +, -, *, /, ^, sqrt, sin, cos, log и др.",
        parametersSchemaJson = """{"type":"object","properties":{"expression":{"type":"string","description":"Например: (2+3)*4/5"}},"required":["expression"]}""".trimIndent(),
    )

    private fun calculator(expression: String): String =
        try {
            ExpressionBuilder(expression).build().evaluate().toString()
        } catch (e: Exception) {
            "Ошибка выражения: ${e.message}"
        }

    // ----- Сборка APK -----

    private val buildApkDef = ToolDefinition(
        name = "build_android_apk",
        description = "Создаёт Android-приложение и собирает APK. Генерирует готовый Gradle-проект " +
            "и запускает сборку: локально в Termux (если установлен) или в облаке GitHub Actions. " +
            "Используй, когда просят «создай/собери APK», «сделай приложение».",
        parametersSchemaJson = """
            {"type":"object","properties":{
              "app_name":{"type":"string","description":"Название приложения, напр. 'Калькулятор'"},
              "package_name":{"type":"string","description":"Пакет, напр. com.example.calc (необязательно)"},
              "description":{"type":"string","description":"Что делает приложение, подзаголовок на экране"},
              "counter":{"type":"boolean","description":"true — сделать экран-счётчик с кнопкой"}
            },"required":["app_name"]}
        """.trimIndent(),
    )

    private fun JsonObject.str(name: String): String =
        this[name]?.let { runCatching { it.jsonPrimitive.content }.getOrDefault(it.toString()) } ?: ""
}
