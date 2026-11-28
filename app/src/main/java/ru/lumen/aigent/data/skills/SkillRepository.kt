package ru.lumen.aigent.data.skills

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Навык (skill) — как в OpenCode: Markdown-инструкция + манифест.
 * Навыки лежат в filesDir/skills/<id>/skill.json и SKILL.md.
 */
@Serializable
data class Skill(
    val id: String,
    val name: String,
    val description: String = "",
    /** Дополнительный текст, добавляемый к системному промпту при включении. */
    val instruction: String = "",
)

/** Формат импорта: один навык или набор. */
@Serializable
data class SkillImport(
    val skills: List<Skill>,
)

class SkillRepository(context: Context) {

    private val skillsDir = File(context.filesDir, "skills").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Список установленных навыков. */
    fun list(): List<Skill> =
        skillsDir.listFiles()?.mapNotNull { dir ->
            val manifest = File(dir, "skill.json")
            if (!manifest.isFile) return@mapNotNull null
            runCatching { json.decodeFromString<Skill>(manifest.readText()) }.getOrNull()
        } ?: emptyList()

    /** Устанавливает навык (создаёт файлы). */
    fun install(skill: Skill): Skill {
        val withId = if (skill.id.isBlank()) skill.copy(id = "s_${System.currentTimeMillis()}") else skill
        val dir = File(skillsDir, withId.id).apply { mkdirs() }
        File(dir, "skill.json").writeText(json.encodeToString(withId))
        File(dir, "SKILL.md").writeText(withId.instruction)
        return withId
    }

    fun uninstall(skillId: String) {
        File(skillsDir, skillId).deleteRecursively()
    }

    fun readInstruction(skillId: String): String {
        val f = File(skillsDir, "$skillId/SKILL.md")
        return if (f.isFile) f.readText() else ""
    }

    // ----- Импорт -----

    /** Импорт из JSON-строки (один навык, {skills:[…]} или массив). */
    fun importFromJson(text: String): List<Skill> {
        val skills = parseSkillsJson(text)
        require(skills.isNotEmpty()) { "В файле не найдено ни одного навыка" }
        return skills.map { install(it) }
    }

    /** Импорт из локального файла ( SAF uri → строка). */
    fun importFromFile(path: String): List<Skill> = importFromJson(File(path).readText())

    /** Импорт по URL (http/https). */
    suspend fun importFromUrl(url: String): List<Skill> = withContext(Dispatchers.IO) {
        val resp = http.newCall(Request.Builder().url(url).build()).execute()
        resp.use { require(it.isSuccessful) { "HTTP ${it.code}" }; importFromJson(it.body!!.string()) }
    }

    /** Экспорт всех навыков в JSON-строку (для бэкапа). */
    fun exportAll(): String = json.encodeToString(SkillImport(list()))

    private fun parseSkillsJson(text: String): List<Skill> {
        val el = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return emptyList()
        val obj = el as? kotlinx.serialization.json.JsonObject
        return when {
            obj?.containsKey("skills") == true ->
                runCatching { json.decodeFromString<SkillImport>(text) }.getOrNull()?.skills ?: emptyList()
            obj?.containsKey("name") == true || obj?.containsKey("instruction") == true ->
                runCatching { listOf(json.decodeFromString<Skill>(text)) }.getOrDefault(emptyList())
            el is kotlinx.serialization.json.JsonArray ->
                runCatching { json.decodeFromString<List<Skill>>(text) }.getOrDefault(emptyList())
            else -> emptyList()
        }
    }
}
