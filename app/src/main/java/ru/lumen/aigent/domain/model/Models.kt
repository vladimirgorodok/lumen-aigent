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
    /** Иконка (emoji) для списка провайдеров. */
    val icon: String = "",
    /** Порядок в списке = приоритет (меньше — выше). */
    val order: Int = 0,
    /** Таймаут чтения ответа, сек. */
    val timeoutSec: Int = 300,
)

@Serializable
enum class ProviderKind {
    /** RouterAI: https://routerai.ru/api/v1, поддержка :online и plugins. */
    ROUTER_AI,

    /** Универсальный OpenAI-совместимый (Ollama, LM Studio, vLLM...). */
    OPENAI_COMPATIBLE,
}

/** Категория задачи, определяет какие модели показывать в чате. */
@Serializable
enum class ModelCategory {
    /** Текстовые модели: чат, код, инструменты. */
    TEXT,

    /** Генерация изображений. */
    IMAGE,

    /** Генерация видео. */
    VIDEO,

    /** Генерация речи (TTS). */
    SPEECH,
}

/** Эвристическая классификация модели по её id (пользователь может поправить через ⚙). */
fun guessCategory(modelId: String): ModelCategory {
    val s = modelId.lowercase()
    return when {
        listOf("video", "sora", "veo", "kling", "runway", "pika", "luma").any { it in s } -> ModelCategory.VIDEO
        listOf("tts", "speech", "audio", "voice", "transcribe", "whisper", "voxtral").any { it in s } -> ModelCategory.SPEECH
        listOf(
            "image", "recraft", "flux", "dall", "stable", "sd3", "sdxl",
            "imagen", "kandinsky", "banana", "seedream", "ideogram", "photon",
        ).any { it in s } -> ModelCategory.IMAGE
        else -> ModelCategory.TEXT
    }
}

/** Модель, доступная у провайдера. */
@Serializable
data class ModelInfo(
    val id: String,
    val providerId: String,
    val displayName: String,
    val category: ModelCategory = ModelCategory.TEXT,
    val supportsStreaming: Boolean = true,
    val supportsTools: Boolean = true,
    /** Отображение в списке выбора: цена выхода за 1М токенов (₽), null = не показывать. */
    val pricePerMillion: Double? = null,
    /** Цена входа (промпт) за 1М токенов (₽). */
    val priceInPerMillion: Double? = null,
    /** Пиктограмма (emoji) для списка выбора. */
    val badge: String = "",
    /** Бесплатная модель — показывает значок «FREE». */
    val isFree: Boolean = false,
    /** Переопределение temperature для модели (null = глобальная). */
    val temperature: Double? = null,
    /** Переопределение max_tokens для модели (null = глобальный). */
    val maxTokens: Int? = null,
    /** Переопределение top_p для модели (null = глобальный). */
    val topP: Double? = null,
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
    /** Data-URL картинок (data:image/jpeg;base64,…) для мультимодальных моделей. */
    val images: List<String> = emptyList(),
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
