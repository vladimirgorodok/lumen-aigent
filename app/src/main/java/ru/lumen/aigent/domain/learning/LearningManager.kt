package ru.lumen.aigent.domain.learning

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lumen.aigent.data.db.AppDatabase
import ru.lumen.aigent.data.db.LearningEpisodeEntity
import ru.lumen.aigent.data.db.LearningProposalEntity
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.domain.model.ChatMessage
import ru.lumen.aigent.domain.model.Role

/**
 * «Рефлексия» агента: берёт последние эпизоды дневника обучения,
 * отправляет их большой модели и получает предложения:
 * новые навыки и уточнения системного промпта.
 */
class LearningManager(private val db: AppDatabase) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun reflect(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        maxEpisodes: Int = 40,
    ): List<LearningProposalEntity> {
        val dao = db.learningDao()
        val episodes = dao.recent(maxEpisodes)
        require(episodes.isNotEmpty()) { "Нет эпизодов для анализа — пообщайтесь с агентом и оцените ответы" }

        val client = LlmClient(baseUrl, apiKey)
        val response = client.complete(
            model = model,
            messages = listOf(
                ChatMessage(role = Role.SYSTEM, content = REFLECTION_SYSTEM_PROMPT),
                ChatMessage(role = Role.USER, content = buildUserPrompt(episodes, systemPrompt)),
            ),
        )

        val proposals = parseProposals(response.content)
        require(proposals.isNotEmpty()) { "Модель не вернула предложений. Ответ:\n${response.content.take(300)}" }

        proposals.forEach { dao.insertProposal(it) }
        return proposals
    }

    private fun buildUserPrompt(episodes: List<LearningEpisodeEntity>, systemPrompt: String): String =
        buildString {
            appendLine("Текущий системный промпт агента:")
            appendLine("\"\"\"")
            appendLine(systemPrompt.take(800))
            appendLine("\"\"\"")
            appendLine()
            appendLine("Эпизоды из дневника (задача → ответ агента → оценка/правка пользователя):")
            episodes.forEachIndexed { i, e ->
                appendLine("── Эпизод ${i + 1} ──")
                appendLine("Задача: ${e.userText.take(400)}")
                appendLine("Ответ: ${e.assistantText.take(600)}")
                if (!e.correction.isNullOrBlank()) appendLine("Правка пользователя: ${e.correction.take(400)}")
                appendLine("Оценка: ${when (e.rating) { 1 -> "👍"; -1 -> "👎"; else -> "без оценки" }}")
            }
            appendLine()
            appendLine("Проанализируй эпизоды и верни JSON по формату из инструкции.")
        }

    /** Парсит JSON из ответа модели (устойчиво к markdown-обёртке ```json ... ```). */
    private fun parseProposals(text: String): List<LearningProposalEntity> {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val root = runCatching { json.parseToJsonElement(text.substring(start, end + 1)).jsonObject }
            .getOrNull() ?: return emptyList()

        val now = System.currentTimeMillis()
        val result = mutableListOf<LearningProposalEntity>()

        (root["skills"] as? JsonArray)?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val title = obj["name"]?.jsonPrimitive?.content ?: return@forEach
            val content = obj["instruction"]?.jsonPrimitive?.content ?: return@forEach
            result += LearningProposalEntity(
                type = "skill",
                title = title.take(60),
                content = content,
                createdAt = now,
            )
        }

        (root["prompt_additions"] as? JsonArray)?.forEach { el ->
            val content = (el as? JsonObject)?.get("text")?.jsonPrimitive?.content
                ?: (el as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: return@forEach
            if (content.isNotBlank()) {
                result += LearningProposalEntity(
                    type = "prompt",
                    title = content.take(50),
                    content = content,
                    createdAt = now,
                )
            }
        }
        return result
    }

    companion object {
        private const val REFLECTION_SYSTEM_PROMPT = """Ты — модуль самообучения AI-агента Lumen. Твоя задача: анализировать дневник общения агента с пользователем и предлагать улучшения.

Верни СТРОГО JSON (без пояснений до и после), формат:
{
  "skills": [
    {"name": "краткое-имя-навыка", "description": "что умеет", "instruction": "полная инструкция для системного промпта, 100-300 слов, конкретные шаги"}
  ],
  "prompt_additions": [
    {"text": "короткое дополнение системного промпта, 1-2 предложения, устраняющее замеченные ошибки"}
  ]
}

Правила:
- Предлагай 1–3 навыка и 1–3 дополнения промпта, не больше.
- Опирайся только на то, что видно в эпизодах: повторяющиеся типы задач, ошибки агента, правки пользователя (они самые важные!).
- Не дублируй то, что уже покрыто текущим системным промптом.
- Инструкции пиши на русском языке, в императиве, как для агента."""
    }
}
