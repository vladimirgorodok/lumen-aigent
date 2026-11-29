package ru.lumen.aigent.data.build

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Облачная сборка APK через GitHub Actions.
 *
 * Агент создаёт отдельный репозиторий (или использует существующий), кладёт туда
 * сгенерированный проект и workflow из [workflowYaml], запускает его через API
 * workflow_dispatch. CI на раннере сам тянет Android SDK и собирает APK,
 * прикрепляя его как артефакт. Мы опрашиваем статус и отдаём ссылку/файл.
 *
 * Это резервный путь для устройств без Termux — «пусть облако тянет SDK само».
 */
class CloudBuilder(private val token: String) {

    private val json = Json { ignoreUnknownKeys = true }
    private val api = "https://api.github.com"
    private val uploads = "https://uploads.github.com"
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun req(path: String) = Request.Builder()
        .url(if (path.startsWith("http")) path else "$api$path")
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")

    private fun call(request: Request): String {
        http.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("GitHub ${resp.code}: ${body.take(300)}")
            return body
        }
    }

    /** Логин владельца токена. */
    suspend fun whoami(): String = withContext(Dispatchers.IO) {
        json.parseToJsonElement(call(req("/user").get().build()))
            .jsonObject["login"]!!.jsonPrimitive.content
    }

    /** Создаёт репозиторий (если нет). */
    suspend fun ensureRepo(owner: String, name: String, private: Boolean = false): String =
        withContext(Dispatchers.IO) {
            val exists = try {
                call(req("/repos/$owner/$name").get().build()); true
            } catch (e: Exception) { false }
            if (!exists) {
                val body = """
                    {"name":"$name","private":$private,"auto_init":true,"description":"Сборка APK из Lumen AIgent"}
                """.trimIndent().toRequestBody("application/json".toMediaType())
                call(req("/user/repos").post(body).build())
            }
            "$owner/$name"
        }

    /** Полный SHA ветки. */
    private fun branchSha(repo: String, branch: String): String {
        val obj = json.parseToJsonElement(call(req("/repos/$repo/git/ref/heads/$branch").get().build())).jsonObject
        return obj["object"]!!.jsonObject["sha"]!!.jsonPrimitive.content
    }

    /**
     * Кладёт файлы проекта одним коммитом в ветку.
     * @return sha коммита
     */
    suspend fun commitProject(repo: String, branch: String, files: Map<String, String>, message: String): String =
        withContext(Dispatchers.IO) {
            val baseSha = branchSha(repo, branch)
            // Родительское дерево
            val commitObj = json.parseToJsonElement(call(req("/repos/$repo/git/commits/$baseSha").get().build())).jsonObject
            val baseTree = commitObj["tree"]!!.jsonObject["sha"]!!.jsonPrimitive.content

            // Блобы
            val tree = files.map { (path, content) ->
                val b64 = android.util.Base64.encodeToString(content.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                val blobBody = """{"content":"$b64","encoding":"base64"}""".toRequestBody("application/json".toMediaType())
                val blobSha = json.parseToJsonElement (
                    call(req("/repos/$repo/git/blobs").post(blobBody).build())
                ).jsonObject["sha"]!!.jsonPrimitive.content
                """{"path":"$path","mode":"100644","type":"blob","sha":"$blobSha"}"""
            }.joinToString(",")

            val treeBody = """{"base_tree":"$baseTree","tree":[$tree]}""".toRequestBody("application/json".toMediaType())
            val newTree = json.parseToJsonElement(call(req("/repos/$repo/git/trees").post(treeBody).build()))
                .jsonObject["sha"]!!.jsonPrimitive.content

            val commitBody = """{"message":"$message","tree":"$newTree","parents":["$baseSha"]}"""
                .toRequestBody("application/json".toMediaType())
            val newCommit = json.parseToJsonElement(call(req("/repos/$repo/git/commits").post(commitBody).build()))
                .jsonObject["sha"]!!.jsonPrimitive.content

            val refBody = """{"sha":"$newCommit"}""".toRequestBody("application/json".toMediaType())
            call(req("/repos/$repo/git/refs/heads/$branch").patch(refBody).build())
            newCommit
        }

    /** Запускает workflow. */
    suspend fun dispatch(repo: String, workflowFile: String, ref: String, inputs: Map<String, String> = emptyMap()) =
        withContext(Dispatchers.IO) {
            val inputsJson = inputs.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }
            val body = """{"ref":"$ref","inputs":{$inputsJson}}""".toRequestBody("application/json".toMediaType())
            call(req("/repos/$repo/actions/workflows/$workflowFile/dispatches").post(body).build())
        }

    /** Последний run указанного workflow. */
    suspend fun latestRun(repo: String, workflowFile: String): RunInfo? = withContext(Dispatchers.IO) {
        val body = call(req("/repos/$repo/actions/workflows/$workflowFile/runs?per_page=1").get().build())
        val arr = json.parseToJsonElement(body).jsonObject["workflow_runs"]!!.jsonArray
        if (arr.isEmpty()) return@withContext null
        val r = arr[0].jsonObject
        RunInfo(
            id = r["id"]!!.jsonPrimitive.content,
            status = r["status"]!!.jsonPrimitive.content,
            conclusion = r["conclusion"]?.jsonPrimitive?.content,
        )
    }

    /** Ссылка на артефакт APK последнего успешного run. */
    suspend fun artifactUrl(repo: String, runId: String): String? = withContext(Dispatchers.IO) {
        val body = call(req("/repos/$repo/actions/runs/$runId/artifacts").get().build())
        val arr = json.parseToJsonElement(body).jsonObject["artifacts"]!!.jsonArray
        arr.firstOrNull { it.jsonObject["name"]!!.jsonPrimitive.content.contains("apk", true) }
            ?.jsonObject?.get("archive_download_url")?.jsonPrimitive?.content
    }

    data class RunInfo(val id: String, val status: String, val conclusion: String?)

    companion object {
        /** Универсальный workflow: собирает APK из app/ на раннере (там есть SDK). */
        val workflowYaml: String = """
            name: Build APK
            on:
              workflow_dispatch:
            jobs:
              build:
                runs-on: ubuntu-latest
                steps:
                  - uses: actions/checkout@v4
                  - uses: actions/setup-java@v4
                    with:
                      distribution: temurin
                      java-version: "17"
                  - name: Grant execute permission
                    run: chmod +x ./gradlew
                  - name: Build debug APK
                    run: ./gradlew assembleDebug --no-daemon
                  - uses: actions/upload-artifact@v4
                    with:
                      name: apk
                      path: app/build/outputs/apk/debug/*.apk
        """.trimIndent()
    }
}
