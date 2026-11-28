package ru.lumen.aigent.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.lumen.aigent.BuildConfig
import ru.lumen.aigent.data.db.AppDatabase
import ru.lumen.aigent.data.db.ConversationEntity
import ru.lumen.aigent.data.db.MessageEntity
import ru.lumen.aigent.data.media.MediaClient
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.data.settings.AppSettings
import ru.lumen.aigent.data.settings.ExternalSearchEngine
import ru.lumen.aigent.data.settings.ProviderImportExport
import ru.lumen.aigent.data.settings.SettingsRepository
import ru.lumen.aigent.data.settings.ThemeMode
import ru.lumen.aigent.data.skills.SkillRepository
import ru.lumen.aigent.data.tools.ToolRegistry
import ru.lumen.aigent.data.tools.WebSearchTool
import ru.lumen.aigent.data.update.UpdateChecker
import ru.lumen.aigent.domain.Agent
import ru.lumen.aigent.domain.AgentEvent
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.domain.model.ProviderKind

class MainViewModel(
    private val settingsRepo: SettingsRepository,
    private val skillsRepo: SkillRepository,
    private val db: AppDatabase,
    private val appContext: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepo.settings
    private val json = Json { ignoreUnknownKeys = true }

    // ---- Чат ----
    private val _chatText = MutableStateFlow("")
    val chatText: StateFlow<String> = _chatText

    private val _toolLog = MutableStateFlow<List<String>>(emptyList())
    val toolLog: StateFlow<List<String>> = _toolLog

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** Категория активного чата: TEXT или медиа (IMAGE/VIDEO/SPEECH). */
    private val _chatCategory = MutableStateFlow(ModelCategory.TEXT)
    val chatCategory: StateFlow<ModelCategory> = _chatCategory

    // ---- История (Room) ----
    private val _conversations = MutableStateFlow<List<ConversationEntity>>(emptyList())
    val conversations: StateFlow<List<ConversationEntity>> = _conversations

    private var currentConversationId: Long = 0

    // ---- Агент ----
    private var agent: Agent? = null

    private val _history = MutableStateFlow<List<MessageEntity>>(emptyList())
    val history: StateFlow<List<MessageEntity>> = _history

    /** Текстовые модели выбранного провайдера (для обычного чата). */
    fun textModels(): List<ru.lumen.aigent.domain.model.ModelInfo> =
        settings.value.models.filter { it.category == ModelCategory.TEXT }

    /** Медиа-модели (image/video/speech). */
    fun mediaModels(): List<ru.lumen.aigent.domain.model.ModelInfo> =
        settings.value.models.filter { it.category != ModelCategory.TEXT }

    /** Модели выбранной категории с настройками отображения. */
    fun modelsForChat(category: ModelCategory): List<ru.lumen.aigent.domain.model.ModelInfo> =
        settings.value.models.filter { it.category == category }

    fun switchCategory(category: ModelCategory) {
        _chatCategory.value = category
        newConversation()
    }

    // ---- Диалоги ----

    fun loadConversations() {
        viewModelScope.launch { _conversations.value = db.chatDao().conversations() }
    }

    fun openConversation(id: Long) {
        viewModelScope.launch {
            currentConversationId = id
            _history.value = db.chatDao().messages(id)
        }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            db.chatDao().deleteConversation(id)
            loadConversations()
        }
    }

    fun newConversation() {
        agent?.newConversation()
        currentConversationId = 0
        _history.value = emptyList()
        _chatText.value = ""
        _toolLog.value = emptyList()
        _error.value = null
    }

    /** Отправка сообщения пользователя. Для TEXT — цикл агента, для медиа — генерация. */
    fun send(userText: String) {
        if (userText.isBlank() || _busy.value) return
        if (_chatCategory.value == ModelCategory.TEXT) sendText(userText) else sendMedia(userText)
    }

    private fun sendText(userText: String) {
        val s = settings.value
        if (s.defaultProviderId.isBlank() || s.defaultModelId.isBlank()) {
            _error.value = "Сначала настройте провайдера и модель в разделе «Провайдеры»"
            return
        }
        val provider = s.providers.firstOrNull { it.id == s.defaultProviderId } ?: run {
            _error.value = "Провайдер не найден"; return
        }
        val apiKey = settingsRepo.getApiKey(provider.id)
        val client = LlmClient(provider.baseUrl, apiKey)

        val externalSearch = s.search.externalEngine.takeIf {
            it != ExternalSearchEngine.NONE && settingsRepo.getApiKey("external_search").isNotBlank()
        }?.let { WebSearchTool(it, settingsRepo.getApiKey("external_search"), s.search.maxResults) }

        val registry = ToolRegistry(appContext, externalSearch)

        val skillInstructions = s.enabledSkills.mapNotNull { id ->
            skillsRepo.list().firstOrNull { it.id == id }?.instruction?.takeIf { it.isNotBlank() }
        }
        val effective = if (skillInstructions.isNotEmpty()) {
            s.copy(systemPrompt = (listOf(s.systemPrompt) + skillInstructions).joinToString("\n\n"))
        } else s

        val ag = agent ?: Agent(client, effective, registry).also { agent = it }

        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                // Сохраняем сообщение пользователя
                ensureConversation(userText)
                persistMessage("user", userText)

                ag.run(userText).collect { event ->
                    when (event) {
                        is AgentEvent.Delta -> _chatText.value += event.text
                        is AgentEvent.ToolPhase ->
                            _toolLog.value += "🔧 " + event.toolNames.joinToString(", ")
                        is AgentEvent.ToolResult ->
                            _toolLog.value += "→ ${event.toolName}: ${event.result.take(120)}"
                        is AgentEvent.Error -> _error.value = event.message
                        is AgentEvent.Finished -> {
                            persistMessage("assistant", _chatText.value)
                        }
                    }
                }
                // Перезагружаем историю из БД после завершения
                _history.value = db.chatDao().messages(currentConversationId)
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _busy.value = false
            }
        }
    }

    /** Медиа-генерация: создаёт задачу, поллит до готовности. */
    private fun sendMedia(userText: String) {
        val s = settings.value
        val modelId = s.defaultMediaModelId.ifBlank {
            mediaModels().firstOrNull()?.id ?: run { _error.value = "Нет медиа-модели"; return }
        }
        val provider = s.providers.firstOrNull { it.id == s.defaultProviderId } ?: run {
            _error.value = "Провайдер не найден"; return
        }
        val category = mediaModels().firstOrNull { it.id == modelId }?.category ?: ModelCategory.IMAGE

        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                ensureConversation(userText)
                persistMessage("user", userText)
                _chatText.value = "⏳ Генерация ${category.name.lowercase()}…"

                val client = MediaClient(provider.baseUrl, settingsRepo.getApiKey(provider.id))
                val pollUrl = client.create(category, modelId, userText)
                var result: String? = null
                repeat(60) { // до ~5 минут
                    result = client.poll(pollUrl)
                    if (result != null) return@repeat
                    kotlinx.coroutines.delay(5000)
                }
                _chatText.value = result ?: "⏱️ Таймаут генерации"
                persistMessage("assistant", _chatText.value)
                _history.value = db.chatDao().messages(currentConversationId)
            } catch (e: Exception) {
                _error.value = e.message
                _chatText.value = ""
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun ensureConversation(firstMessage: String) {
        if (currentConversationId == 0L) {
            val s = settings.value
            currentConversationId = db.chatDao().insertConversation(
                ConversationEntity(
                    title = firstMessage.take(40),
                    providerId = s.defaultProviderId,
                    modelId = if (_chatCategory.value == ModelCategory.TEXT) s.defaultModelId else s.defaultMediaModelId,
                )
            )
            loadConversations()
        }
    }

    private suspend fun persistMessage(role: String, content: String) {
        if (content.isBlank() || currentConversationId == 0L) return
        db.chatDao().insertMessage(
            MessageEntity(conversationId = currentConversationId, role = role, content = content)
        )
        db.chatDao().touchConversation(currentConversationId, System.currentTimeMillis(), "")
    }

    // ---- Провайдеры ----
    fun addProvider(name: String, kind: ProviderKind, baseUrl: String, apiKey: String) {
        val p = settingsRepo.addProvider(name, kind, baseUrl, apiKey)
        if (settings.value.defaultProviderId.isBlank()) {
            settingsRepo.update { it.copy(defaultProviderId = p.id) }
        }
    }

    fun removeProvider(id: String) = settingsRepo.removeProvider(id)

    /** Ключ API провайдера из защищённого хранилища (для проверки соединения в UI). */
    fun getApiKey(providerId: String): String = settingsRepo.getApiKey(providerId)

    fun setDefault(providerId: String, modelId: String) =
        settingsRepo.update { it.copy(defaultProviderId = providerId, defaultModelId = modelId) }

    fun setDefaultMediaModel(modelId: String) =
        settingsRepo.update { it.copy(defaultMediaModelId = modelId) }

    /** Сохраняет модели провайдера с настройками отображения. */
    fun saveModels(models: List<ru.lumen.aigent.domain.model.ModelInfo>) =
        settingsRepo.update { it.copy(models = (it.models.filterNot { m -> m.providerId == models.firstOrNull()?.providerId }) + models) }

    /** Обновляет отображение одной модели (бейдж/цена/бесплатная). */
    fun updateModelDisplay(modelId: String, badge: String?, price: Double?, isFree: Boolean?) =
        settingsRepo.update { s ->
            s.copy(models = s.models.map { m ->
                if (m.id == modelId) m.copy(
                    badge = badge ?: m.badge,
                    pricePerMillion = price ?: m.pricePerMillion,
                    isFree = isFree ?: m.isFree,
                ) else m
            })
        }

    /** Импорт провайдеров из JSON. Ключи из файла сохраняются в защищённое хранилище. */
    fun importProviders(text: String): Int {
        val list = ProviderImportExport.parse(text)
        if (list.isEmpty()) return 0
        list.forEach { exp ->
            val p = settingsRepo.addProvider(exp.name, exp.kind, exp.baseUrl, exp.apiKey)
            if (exp.apiKey.isNotBlank() && settings.value.defaultProviderId.isBlank()) {
                settingsRepo.update { it.copy(defaultProviderId = p.id) }
            }
        }
        return list.size
    }

    fun exportProviders(withKeys: Boolean): String =
        ProviderImportExport.export(settings.value.providers, withKeys) { settingsRepo.getApiKey(it) }

    // ---- Навыки ----
    fun listSkills() = skillsRepo.list()

    fun importSkillsFromJson(text: String): Int = skillsRepo.importFromJson(text).size

    fun importSkillsFromUrl(url: String, onResult: (Int, String?) -> Unit) {
        viewModelScope.launch {
            runCatching { skillsRepo.importFromUrl(url) }
                .onSuccess { onResult(it.size, null) }
                .onFailure { onResult(0, it.message) }
        }
    }

    fun toggleSkill(id: String, enabled: Boolean) =
        settingsRepo.update {
            it.copy(enabledSkills = if (enabled) it.enabledSkills + id else it.enabledSkills - id)
        }

    // ---- Настройки ----
    fun setSystemPrompt(prompt: String) = settingsRepo.update { it.copy(systemPrompt = prompt) }
    fun setThemeMode(mode: ThemeMode) = settingsRepo.update { it.copy(themeMode = mode) }
    fun setRouterAiSearch(enabled: Boolean) =
        settingsRepo.update { it.copy(search = it.search.copy(routerAiOnline = enabled)) }

    fun setExternalEngine(engine: ExternalSearchEngine, apiKey: String) {
        settingsRepo.saveApiKey("external_search", apiKey)
        settingsRepo.update { it.copy(search = it.search.copy(externalEngine = engine)) }
    }

    // ---- Обновления ----
    private val _updateInfo = MutableStateFlow<ru.lumen.aigent.data.update.UpdateInfo?>(null)
    val updateInfo: StateFlow<ru.lumen.aigent.data.update.UpdateInfo?> = _updateInfo

    fun checkUpdates() {
        val repo = settings.value.updateRepo
        viewModelScope.launch {
            _updateInfo.value = UpdateChecker(repo).check(BuildConfig.VERSION_NAME)
        }
    }

    class Factory(
        private val settingsRepo: SettingsRepository,
        private val skillsRepo: SkillRepository,
        private val db: AppDatabase,
        private val context: Context,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MainViewModel(settingsRepo, skillsRepo, db, context) as T
    }
}
