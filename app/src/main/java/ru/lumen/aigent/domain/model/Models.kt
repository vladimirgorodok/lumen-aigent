package ru.lumen.aigent.domain.model

import kotlinx.serialization.Serializable

/** Провайдер LLM: RouterAI или любой OpenAI-совместимый endpoint. */
@Serializable
data class Provider(
    val id: String,
    val name: String,
    /** Тип провайдера определяет базовый URL и особенности API. */
    val kind: ProviderKind,
    /** Базовый URL, например https://routerai.ru/api/v1 */
    val baseUrl: String,
    /**Id ключа в защищённом хранилище (сам ключ не хранится здесь). */
    val apiKeyRef: String,
    val enabled: Boolean = true,
)

@Serializable
enum class ProviderKind {
    /** RouterAI: https://routerai.ru/api/v1, поддержка :online и plugins. */
    ROUTER_AI,

    /** Универсальный OpenAI-совместимый (Ollama, LM Studio, vLLM...). */
    OPENAI_COMPATIBLE,
}

/** Модель, доступная у провайдера. */
@Serializable
data class ModelInfo(
    val id: String,
    val providerId: String,
    val displayName: String,
    val supportsStreaming: Boolean = true,
    val supportsTools: Boolean = true,
)

/** Роль сообщения в чате. */
@Serializable
enum class Role { SYSTEM, USER, ASSISTANT, TOOL }

/** Сообщение диалога. */
@Serializable
data class ChatMessage(
    val role: Role,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
)

/** Вызов инструмента, запрошенный моделью. */
@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    /** Аргументы в виде JSON-строки. */
    val argumentsJson: String,
)

/** Доступный модели инструмент. */
@Serializable
data class ToolDefinition(
    val name: String,
    val description: String,
    /** JSON Schema параметров. */
    val parametersSchemaJson: String,
)
