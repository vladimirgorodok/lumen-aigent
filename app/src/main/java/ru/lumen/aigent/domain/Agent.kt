package ru.lumen.aigent.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.data.provider.StreamEvent
import ru.lumen.aigent.data.settings.AppSettings
import ru.lumen.aigent.data.tools.WebSearchTool
import ru.lumen.aigent.domain.model.ChatMessage
import ru.lumen.aigent.domain.model.Role
import ru.lumen.aigent.domain.model.ToolDefinition

/**
 * Цикл агента: LLM → tool_calls → инструменты → LLM → … → финальный ответ.
 * Как в OpenCode: модель может несколько раз попросить инструменты,
 * агент выполняет их и возвращает результат модели.
 */
class Agent(
    private val client: LlmClient,
    private val settings: AppSettings,
    private val webSearchTool: WebSearchTool?,
) {

    private val json = Json { ignoreUnknownKeys = true }

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private fun toolsAvailable(): List<ToolDefinition> =
        listOfNotNull(webSearchTool?.definition)

    /** Доступен ли поиск через RouterAI-плагин (":online"-стиль). */
    private fun routerAiSearchEnabled() =
        webSearchTool == null && settings.search.routerAiOnline

    /**
     * Стриминговый запуск хода агента на сообщение пользователя.
     * Эмитит кусочки текста ассистента; tool-фаза выполняется внутри.
     */
    fun run(userText: String): Flow<AgentEvent> = kotlinx.coroutines.flow.flow {
        _busy.value = true
        try {
            var history = _messages.value +
                ChatMessage(role = Role.USER, content = userText)

            // Системный промпт — всегда первым
            val withSystem = listOfNotNull(
                settings.systemPrompt.takeIf { it.isNotBlank() }
                    ?.let { ChatMessage(role = Role.SYSTEM, content = it) }
            ) + history

            var iteration = 0
            while (iteration < MAX_TOOL_ITERATIONS) {
                iteration++
                var assistantText = ""
                var pendingCalls: List<ru.lumen.aigent.domain.model.ToolCall> = emptyList()

                // Один проход LLM (стриминг)
                client.stream(
                    model = settings.defaultModelId,
                    messages = withSystem,
                    tools = toolsAvailable(),
                    webSearch = routerAiSearchEnabled(),
                    maxSearchResults = settings.search.maxResults,
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            assistantText += event.text
                            emit(AgentEvent.Delta(event.text))
                        }
                        is StreamEvent.ToolCalls -> pendingCalls = event.calls
                        is StreamEvent.Error -> throw event.throwable
                        StreamEvent.Done -> Unit
                    }
                }

                if (pendingCalls.isEmpty()) {
                    history = history + ChatMessage(role = Role.ASSISTANT, content = assistantText)
                    _messages.value = history
                    emit(AgentEvent.Finished)
                    return@flow
                }

                // Модель просит инструменты
                history = history + ChatMessage(
                    role = Role.ASSISTANT,
                    content = assistantText,
                    toolCalls = pendingCalls,
                )
                emit(AgentEvent.ToolPhase(pendingCalls.map { it.name }))

                for (call in pendingCalls) {
                    val result = executeTool(call)
                    history = history + ChatMessage(
                        role = Role.TOOL,
                        content = result,
                        toolCallId = call.id,
                    )
                    emit(AgentEvent.ToolResult(call.name, result))
                }
                // Следующая итерация отправит tool-результаты модели
                withSystem.drop(1).let { /* history уже включает user */ }
            }
            // Превышен лимит итераций
            history = history + ChatMessage(
                role = Role.ASSISTANT,
                content = "⚠️ Превышен лимит итераций инструментов ($MAX_TOOL_ITERATIONS).",
            )
            _messages.value = history
            emit(AgentEvent.Finished)
        } catch (e: Exception) {
            emit(AgentEvent.Error(e.message ?: e.toString()))
        } finally {
            _busy.value = false
        }
    }

    private suspend fun executeTool(call: ru.lumen.aigent.domain.model.ToolCall): String {
        return when (call.name) {
            "web_search" -> {
                val tool = webSearchTool ?: return "Ошибка: поиск недоступен"
                val query = runCatching {
                    json.parseToJsonElement(call.argumentsJson).jsonObject["query"]!!.jsonPrimitive.content
                }.getOrDefault("")
                if (query.isBlank()) return "Ошибка: пустой query"
                val results = runCatching { tool.search(query) }
                    .getOrElse { return "Ошибка поиска: ${it.message}" }
                if (results.isEmpty()) "Ничего не найдено"
                else results.joinToString("\n\n") { "• ${it.title}\n${it.url}\n${it.snippet}" }
            }
            else -> "Неизвестный инструмент: ${call.name}"
        }
    }

    fun newConversation() {
        _messages.value = emptyList()
    }

    companion object {
        private const val MAX_TOOL_ITERATIONS = 8
    }
}

/** События хода агента для UI. */
sealed class AgentEvent {
    data class Delta(val text: String) : AgentEvent()
    data class ToolPhase(val toolNames: List<String>) : AgentEvent()
    data class ToolResult(val toolName: String, val result: String) : AgentEvent()
    data class Error(val message: String) : AgentEvent()
    object Finished : AgentEvent()
}
