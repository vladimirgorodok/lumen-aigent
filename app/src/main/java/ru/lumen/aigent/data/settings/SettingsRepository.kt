package ru.lumen.aigent.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lumen.aigent.domain.model.Provider
import ru.lumen.aigent.domain.model.ProviderKind

private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

/** Настройки веб-поиска. */
@Serializable
data class SearchSettings(
    /** Способ поиска: через RouterAI, отдельный API или оба. */
    val routerAiOnline: Boolean = true,
    /** Ключ SerpApi/Brave/Tavily (пусто — не используется). */
    val externalApiKeyRef: String = "",
    /** Какой внешний сервис используется. */
    val externalEngine: ExternalSearchEngine = ExternalSearchEngine.NONE,
    val maxResults: Int = 5,
)

@Serializable
enum class ExternalSearchEngine { NONE, SERPAPI, BRAVE, TAVILY }

/**
 * Параметры генерации по умолчанию (переопределяются моделью ⚙ и настройками чата).
 * null = параметр не отправляется в API (серверный дефолт).
 */
@Serializable
data class GenerationSettings(
    val temperature: Double? = 0.7,
    val maxTokens: Int? = null,
    val topP: Double? = null,
)

/** Режим темы оформления. */
@Serializable
enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Общие настройки приложения. */
@Serializable
data class AppSettings(
    val providers: List<Provider> = emptyList(),
    val defaultProviderId: String = "",
    val defaultModelId: String = "",
    /** Модели с настройками отображения (цена, бейдж, категория). */
    val models: List<ru.lumen.aigent.domain.model.ModelInfo> = emptyList(),
    /** Модель по умолчанию для мультимодальных задач (image/video/speech). */
    val defaultMediaModelId: String = "",
    val systemPrompt: String = "Ты — полезный ассистент по разработке приложений. Отвечай кратко и по делу.",
    val search: SearchSettings = SearchSettings(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Дневник обучения: агент записывает эпизоды чатов для рефлексии/датасета. */
    val learningEnabled: Boolean = true,
    /** Время последней «рефлексии» (мс). */
    val lastReflectionAt: Long = 0,
    /** Включённые навыки (id). */
    val enabledSkills: List<String> = emptyList(),
    /** Репозиторий обновлений: owner/repo для проверки GitHub Releases. */
    val updateRepo: String = "vladimirgorodok/lumen-aigent",
    /** Параметры генерации по умолчанию (temperature/max_tokens/top_p). */
    val generation: GenerationSettings = GenerationSettings(),
    /** Сборка APK агентом: Termux (локально) или GitHub Actions (облако). */
    val build: ru.lumen.aigent.data.build.BuildSettings = ru.lumen.aigent.data.build.BuildSettings(),
)

/**
 * Хранилище настроек (DataStore-style через SharedPreferences + JSON)
 * и ключей API (EncryptedSharedPreferences).
 */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("lumen_settings", Context.MODE_PRIVATE)

    private val securePrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "lumen_secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings

    private fun loadSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(updated)).apply()
        _settings.value = updated
    }

    /** Сохраняет ключ API провайдера в зашифрованное хранилище. */
    fun saveApiKey(providerId: String, apiKey: String) {
        securePrefs.edit().putString(keyFor(providerId), apiKey).apply()
    }

    fun getApiKey(providerId: String): String =
        securePrefs.getString(keyFor(providerId), "").orEmpty()

    fun deleteApiKey(providerId: String) {
        securePrefs.edit().remove(keyFor(providerId)).apply()
    }

    /** Добавляет провайдера с пресетом под его тип. */
    fun addProvider(name: String, kind: ProviderKind, baseUrl: String, apiKey: String): Provider {
        val id = "p_${System.currentTimeMillis()}"
        val provider = Provider(
            id = id,
            name = name,
            kind = kind,
            baseUrl = baseUrl.ifBlank { defaultBaseUrl(kind) },
            apiKeyRef = keyFor(id),
        )
        saveApiKey(id, apiKey)
        update { it.copy(providers = it.providers + provider) }
        return provider
    }

    fun removeProvider(providerId: String) {
        deleteApiKey(providerId)
        update { it.copy(providers = it.providers.filterNot { p -> p.id == providerId }) }
    }

    private fun keyFor(providerId: String) = "api_key_$providerId"

    companion object {
        private const val KEY_SETTINGS = "settings_json"

        fun defaultBaseUrl(kind: ProviderKind): String = when (kind) {
            ProviderKind.ROUTER_AI -> "https://routerai.ru/api/v1"
            ProviderKind.OPENAI_COMPATIBLE -> "http://10.0.2.2:11434/v1" // Ollama на хосте из эмулятора
        }
    }
}
