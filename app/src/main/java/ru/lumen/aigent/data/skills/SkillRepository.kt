package ru.lumen.aigent.data.skills

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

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

class SkillRepository(context: Context) {

    private val skillsDir = File(context.filesDir, "skills").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Список установленных навыков. */
    fun list(): List<Skill> =
        skillsDir.listFiles()?.mapNotNull { dir ->
            val manifest = File(dir, "skill.json")
            if (!manifest.isFile) return@mapNotNull null
            runCatching { json.decodeFromString<Skill>(manifest.readText()) }.getOrNull()
        } ?: emptyList()

    /** Устанавливает навык из манифеста (например, импортированного или созданного в UI). */
    fun install(skill: Skill) {
        val dir = File(skillsDir, skill.id).apply { mkdirs() }
        File(dir, "skill.json").writeText(json.encodeToString(skill))
        File(dir, "SKILL.md").writeText(skill.instruction)
    }

    fun uninstall(skillId: String) {
        File(skillsDir, skillId).deleteRecursively()
    }

    fun readInstruction(skillId: String): String {
        val f = File(skillsDir, "$skillId/SKILL.md")
        return if (f.isFile) f.readText() else ""
    }
}
