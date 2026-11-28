package ru.lumen.aigent.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Информация о новой версии из GitHub Releases. */
@Serializable
data class UpdateInfo(
    val version: String,
    val apkUrl: String,
    val releaseNotes: String,
    val publishedAt: String = "",
)

/**
 * Проверка обновлений через GitHub Releases.
 * Сравнивает versionName текущей сборки с последним тегом релиза.
 */
class UpdateChecker(private val repo: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    /** Возвращает последний релиз или null, если обновление недоступно/новее нет. */
    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.github.com/repos/$repo/releases/latest"
            val resp = http.newCall(Request.Builder().url(url).build()).execute()
            resp.use { r ->
                if (!r.isSuccessful) return@runCatching null // 404 = релизов нет
                val root = json.parseToJsonElement(r.body!!.string()).jsonObject
                val tag = root["tag_name"]?.jsonPrimitive?.content ?: return@runCatching null
                val latest = tag.removePrefix("v")
                if (compareVersions(latest, currentVersion) <= 0) return@runCatching null

                val apk = root["assets"]?.jsonArray
                    ?.firstOrNull { it.jsonObject["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
                    ?.jsonObject?.get("browser_download_url")?.jsonPrimitive?.content

                UpdateInfo(
                    version = latest,
                    apkUrl = apk ?: return@runCatching null,
                    releaseNotes = root["body"]?.jsonPrimitive?.content.orEmpty(),
                    publishedAt = root["published_at"]?.jsonPrimitive?.content.orEmpty(),
                )
            }
        }.getOrNull()
    }

    /** Сравнение semver-строк: 1.2.10 > 1.2.9. */
    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
            if (x != y) return x - y
        }
        return 0
    }
}
