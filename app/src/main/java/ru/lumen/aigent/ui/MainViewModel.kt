package ru.lumen.aigent.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ru.lumen.aigent.domain.model.ChatMessage
import kotlinx.coroutines.launch
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.data.settings.AppSettings
import ru.lumen.aigent.data.settings.ExternalSearchEngine
import ru.lumen.aigent.data.settings.SettingsRepository
import ru.lumen.aigent.data.skills.SkillRepository
import ru.lumen.aigent.data.tools.WebSearchTool
import ru.lumen.aigent.domain.Agent
import ru.lumen.aigent.domain.AgentEvent
import ru.lumen.aigent.domain.model.ProviderKind

class MainViewModel(
    private val settingsRepo: SettingsRepository,
    private val skillsRepo: SkillRepository,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepo.settings

    // ---- Чат ----
    private val _chatText = MutableStateFlow("")
    val chatText: StateFlow<String> = _chatText

    private val _toolLog = MutableStateFlow<List<String>>(emptyList())
    val toolLog: StateFlow<List<String>> = _toolLog

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private var agent: Agent? = null

    /** История сообщений текущего диалога (для отображения в чате). */
    private val _history = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _history

    /** Ключ API провайдера из защищённого хранилища (для проверки соединения в UI). */
    fun getApiKey(providerId: String): String = settingsRepo.getApiKey(providerId)

    fun newConversation() {
        agent?.newConversation()
        _chatText.value = ""
        _toolLog.value = emptyList()
        _error.value = null
    }

    /** Отправляет сообщение пользователя агенту. */
    fun send(userText: String) {
        if (userText.isBlank() || _busy.value) return
        val s = settings.value
        if (s.defaultProviderId.isBlank() || s.defaultModelId.isBlank()) {
            _error.value = "Сначала настройте провайдера и модель в разделе «Провайдеры»"
            return
        }
        val provider = s.providers.firstOrNull { it.id == s.defaultProviderId } ?: run {
            _error.value = "Провайдер не найден"
            return
        }
        val apiKey = settingsRepo.getApiKey(provider.id)
        val client = LlmClient(provider.baseUrl, apiKey)

        // Внешний поиск — если задан движок и ключ; иначе, для RouterAI, поиск через плагин
        val externalSearch = s.search.externalEngine.takeIf {
            it != ExternalSearchEngine.NONE && settingsRepo.getApiKey("external_search").isNotBlank()
        }?.let {
            WebSearchTool(it, settingsRepo.getApiKey("external_search"), s.search.maxResults)
        }

        // Системный промпт + инструкции включённых навыков
        val skillInstructions = s.enabledSkills.mapNotNull { id ->
            skillsRepo.list().firstOrNull { it.id == id }?.instruction?.takeIf { it.isNotBlank() }
        }
        val effective = if (skillInstructions.isNotEmpty()) {
            s.copy(systemPrompt = (listOf(s.systemPrompt) + skillInstructions).joinToString("\n\n"))
        } else s

        agent = agent ?: Agent(client, effective, webSearchTool = null).also {
            // Для RouterAI-поиска передаём null-инструмент: поиск через плагин в LlmClient
            viewModelScope.launch {
                it.messages.collect { msgs -> _history.value = msgs }
            }
        }

        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try {
                agent!!.run(userText).collect { event ->
                    when (event) {
                        is AgentEvent.Delta -> _chatText.value += event.text
                        is AgentEvent.ToolPhase ->
                            _toolLog.value += "🔧 " + event.toolNames.joinToString(", ")
                        is AgentEvent.ToolResult ->
                            _toolLog.value += "→ ${event.toolName}: ${event.result.take(120)}"
                        is AgentEvent.Error -> _error.value = event.message
                        AgentEvent.Finished -> Unit
                    }
                }
            } finally {
                _busy.value = false
            }
        }
    }

    fun setInput(text: String) {
        // Используется UI для управления полем ввода
        input.value = text
    }
    val input = MutableStateFlow("")

    // ---- Провайдеры ----
    fun addProvider(name: String, kind: ProviderKind, baseUrl: String, apiKey: String) {
        val p = settingsRepo.addProvider(name, kind, baseUrl, apiKey)
        if (settings.value.defaultProviderId.isBlank()) {
            settingsRepo.update { it.copy(defaultProviderId = p.id) }
        }
    }

    fun removeProvider(id: String) = settingsRepo.removeProvider(id)

    fun setDefault(providerId: String, modelId: String) =
        settingsRepo.update { it.copy(defaultProviderId = providerId, defaultModelId = modelId) }

    fun setSystemPrompt(prompt: String) =
        settingsRepo.update { it.copy(systemPrompt = prompt) }

    fun setThemeMode(mode: ru.lumen.aigent.data.settings.ThemeMode) =
        settingsRepo.update { it.copy(themeMode = mode) }

    fun setRouterAiSearch(enabled: Boolean) =
        settingsRepo.update { it.copy(search = it.search.copy(routerAiOnline = enabled)) }

    fun setExternalEngine(engine: ExternalSearchEngine, apiKey: String) {
        settingsRepo.saveApiKey("external_search", apiKey)
        settingsRepo.update { it.copy(search = it.search.copy(externalEngine = engine)) }
    }

    fun toggleSkill(id: String, enabled: Boolean) =
        settingsRepo.update {
            it.copy(
                enabledSkills = if (enabled) it.enabledSkills + id else it.enabledSkills - id
            )
        }

    fun listSkills() = skillsRepo.list()
}
