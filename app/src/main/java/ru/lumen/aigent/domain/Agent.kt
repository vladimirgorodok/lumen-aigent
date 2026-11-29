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
import ru.lumen.aigent.data.tools.ToolRegistry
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
    private val tools: ToolRegistry?,
    /** Переопределение модели (для настроек отдельного чата). */
    private val modelOverride: String? = null,
    /** Параметры генерации (чат → модель → глобальные, считает вызывающий). */
    private val gen: LlmClient.GenParams? = null,
    /** История прошлых ходов (из БД), чтобы агент помнил контекст диалога. */
    initialHistory: List<ChatMessage> = emptyList(),
) {

    private val json = Json { ignoreUnknownKeys = true }

    private val _messages = MutableStateFlow(initialHistory)
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private fun toolsAvailable(): List<ToolDefinition> =
        tools?.definitions() ?: emptyList()

    /** Доступен ли поиск через RouterAI-плагин (":online"-стиль). */
    private fun routerAiSearchEnabled() =
        settings.search.routerAiOnline &&
            (tools == null || tools.definitions().none { it.name == "web_search" })

    /**
     * Стриминговый запуск хода агента на сообщение пользователя.
     * Эмитит кусочки текста ассистента; tool-фаза выполняется внутри.
     */
    fun run(userText: String): Flow<AgentEvent> = runWithImages(userText, emptyList())

    /** Вариант с картинками (vision): data-URL прикрепляются к user-сообщению. */
    fun runWithImages(userText: String, images: List<String>): Flow<AgentEvent> = kotlinx.coroutines.flow.flow {
        _busy.value = true
        try {
            var history = _messages.value +
                ChatMessage(role = Role.USER, content = userText, images = images)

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
                var usagePt = 0
                var usageCt = 0

                // Один проход LLM (стриминг)
                client.stream(
                    model = modelOverride ?: settings.defaultModelId,
                    messages = withSystem,
                    tools = toolsAvailable(),
                    webSearch = routerAiSearchEnabled(),
                    maxSearchResults = settings.search.maxResults,
                    gen = gen,
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            assistantText += event.text
                            emit(AgentEvent.Delta(event.text))
                        }
                        is StreamEvent.ToolCalls -> pendingCalls = event.calls
                        is StreamEvent.Usage -> { usagePt = event.promptTokens; usageCt = event.completionTokens }
                        is StreamEvent.Error -> throw event.throwable
                        StreamEvent.Done -> Unit
                    }
                }
                if (usagePt > 0 || usageCt > 0) emit(AgentEvent.Usage(usagePt, usageCt))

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
        return tools?.execute(call.name, call.argumentsJson)
            ?: "Ошибка: инструменты недоступны"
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
    /** Токены последнего вызова модели (суммарно за ход). */
    data class Usage(val promptTokens: Int, val completionTokens: Int) : AgentEvent()
    object Finished : AgentEvent()
}
