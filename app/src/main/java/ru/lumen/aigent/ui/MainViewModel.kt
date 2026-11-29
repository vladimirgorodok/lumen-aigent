package ru.lumen.aigent.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.lumen.aigent.BuildConfig
import ru.lumen.aigent.data.build.BuildResult
import ru.lumen.aigent.data.build.BuildService
import ru.lumen.aigent.data.build.ProjectGenerator
import ru.lumen.aigent.data.db.AppDatabase
import ru.lumen.aigent.data.db.ConversationEntity
import ru.lumen.aigent.data.db.LearningEpisodeEntity
import ru.lumen.aigent.data.db.LearningProposalEntity
import ru.lumen.aigent.data.db.MessageEntity
import ru.lumen.aigent.domain.learning.LearningManager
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
import ru.lumen.aigent.domain.model.ChatMessage
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.domain.model.ProviderKind
import ru.lumen.aigent.domain.model.Role

class MainViewModel(
    private val settingsRepo: SettingsRepository,
    private val skillsRepo: SkillRepository,
    private val db: AppDatabase,
    private val appContext: Context,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepo.settings
    private val json = Json { ignoreUnknownKeys = true }

    /** Сервис сборки APK (Termux/облако). */
    private val buildService = BuildService(appContext, settingsRepo)

    // ---- Сборка APK ----
    private val _lastBuild = MutableStateFlow<BuildResult?>(null)
    val lastBuild: StateFlow<BuildResult?> = _lastBuild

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

    /** Название текущего диалога (для верхнего бара). */
    private val _currentTitle = MutableStateFlow("Новый чат")
    val currentTitle: StateFlow<String> = _currentTitle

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
            _currentTitle.value = db.chatDao().conversations().firstOrNull { it.id == id }?.title ?: "Чат"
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
        _currentTitle.value = "Новый чат"
    }

    /** Отправка с вложениями: картинки (data-URL) уходят как vision-части. */
    fun sendWithAttachments(userText: String, images: List<String>) {
        if (images.isEmpty()) { send(userText); return }
        if (userText.isBlank() || _busy.value) return
        pendingImages = images
        send(userText)
    }

    private var pendingImages: List<String> = emptyList()

    /** Задача текущей генерации — для стоп-кнопки. */
    private var generationJob: kotlinx.coroutines.Job? = null

    /** Прерывает текущую генерацию. */
    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        _busy.value = false
        // Сохраняем то, что успело прийти
        if (_chatText.value.isNotBlank()) {
            val partial = _chatText.value
            _chatText.value = ""
            viewModelScope.launch {
                if (currentConversationId != 0L) {
                    persistMessage("assistant", partial)
                    _history.value = db.chatDao().messages(currentConversationId)
                }
            }
        }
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
        val client = LlmClient(provider.baseUrl, apiKey, provider.timeoutSec.toLong())

        val images = pendingImages
        pendingImages = emptyList()

        val externalSearch = s.search.externalEngine.takeIf {
            it != ExternalSearchEngine.NONE && settingsRepo.getApiKey("external_search").isNotBlank()
        }?.let { WebSearchTool(it, settingsRepo.getApiKey("external_search"), s.search.maxResults) }

        val registry = ToolRegistry(appContext, externalSearch, provider.timeoutSec.toLong())

        // Инструмент сборки APK: агент генерирует проект и запускает сборку
        registry.buildCallback = { appName, packageName, description, counter ->
            val bs = settings.value.build
            val spec = ProjectGenerator.Spec(
                appName = appName.ifBlank { "MyApp" },
                packageName = packageName,
                title = appName.ifBlank { "MyApp" },
                subtitle = description,
                counter = counter,
                compileSdk = bs.compileSdk,
                targetSdk = bs.compileSdk,
            )
            val result = buildService.build(spec)
            // Сохраняем проект локально, чтобы его можно было посмотреть/собрать вручную
            runCatching { buildService.saveProjectLocally(result.projectName, result.projectFiles) }
            _lastBuild.value = result
            if (result.ok) {
                "Сборка запущена (${result.engine}).\n${result.message}\nИсходники проекта сохранены на устройстве."
            } else {
                "Не удалось запустить сборку (${result.engine}): ${result.message}"
            }
        }

        // Настройки текущего чата (если уже сохранён) имеют приоритет
        val conv = conversations.value.firstOrNull { it.id == currentConversationId }
        val chatPrompt = conv?.systemPrompt
        val chatModel = conv?.modelId?.takeIf { it.isNotBlank() }

        // Эффективный системный промпт: чат → глобальный (+ навыки)
        val basePrompt = chatPrompt ?: s.systemPrompt
        val skillInstructions = s.enabledSkills.mapNotNull { id ->
            skillsRepo.list().firstOrNull { it.id == id }?.instruction?.takeIf { it.isNotBlank() }
        }
        val effectivePrompt = if (skillInstructions.isNotEmpty()) {
            (listOf(basePrompt) + skillInstructions).joinToString("\n\n")
        } else basePrompt

        // Возможности сборки: объясняем агенту, что у него есть инструмент build_android_apk
        val buildPrompt = """
            У тебя есть инструмент build_android_apk: он создаёт Android-проект и собирает APK.
            Когда просят «создай приложение», «сделай APK», «собери APK» — ВЫЗЫВАЙ этот инструмент,
            а не отвечай, что не можешь. Сборка идёт либо локально в Termux, либо в облаке GitHub Actions —
            Android SDK (cmdline-tools с dl.google.com, build-tools, platforms) скачивается автоматически.
            Не пиши «нет Android SDK/Gradle» — среда сборки настраивается инструментом.
        """.trimIndent()

        val effective = s.copy(systemPrompt = (effectivePrompt + "\n\n" + buildPrompt))

        // Эффективные параметры генерации: чат → модель → глобальные
        val modelInfo = s.models.firstOrNull { it.id == (chatModel ?: s.defaultModelId) }
        val gen = LlmClient.GenParams(
            temperature = conv?.temperature
                ?: modelInfo?.temperature
                ?: s.generation.temperature,
            maxTokens = conv?.maxTokens
                ?: modelInfo?.maxTokens
                ?: s.generation.maxTokens,
            topP = modelInfo?.topP ?: s.generation.topP,
        )

        // История прошлых ходов из БД → агент помнит контекст диалога
        // (system/tool не восстанавливаем, только текст user/assistant)
        val priorHistory = if (currentConversationId != 0L) {
            _history.value.mapNotNull { m ->
                when (m.role) {
                    "user" -> ChatMessage(role = Role.USER, content = m.content)
                    "assistant" -> ChatMessage(role = Role.ASSISTANT, content = m.content)
                    else -> null
                }
            }
        } else emptyList()

        // Новая модель/настройки — пересоздаём агента (он фиксирует systemPrompt при создании)
        agent = Agent(
            client, effective, registry,
            modelOverride = chatModel, gen = gen,
            initialHistory = priorHistory,
        )
        val ag = agent!!

        _busy.value = true
        _error.value = null
        _chatText.value = "" // чистим стриминг-пузырь от прошлого ответа — иначе «двойной ответ»
        generationJob = viewModelScope.launch {
            try {
                // Сохраняем сообщение пользователя (с вложениями-картинками для отображения)
                ensureConversation(userText)
                val userMsgId = persistMessage("user", userText, images)
                var assistantMsgId = 0L
                var streamed = ""
                var usageIn = 0
                var usageOut = 0

                ag.runWithImages(userText, images).collect { event ->
                    when (event) {
                        is AgentEvent.Delta -> {
                            streamed += event.text
                            _chatText.value = streamed
                        }
                        is AgentEvent.ToolPhase ->
                            _toolLog.value += "🔧 " + event.toolNames.joinToString(", ")
                        is AgentEvent.ToolResult ->
                            _toolLog.value += "→ ${event.toolName}: ${event.result.take(120)}"
                        is AgentEvent.Usage -> {
                            // Токены приходят за каждый проход — суммируем по ходу
                            usageIn += event.promptTokens
                            usageOut += event.completionTokens
                        }
                        is AgentEvent.Error -> _error.value = event.message
                        AgentEvent.Finished -> Unit
                    }
                }

                // Стоимость = токены × цена модели (₽/1М)
                val cost = estimateCost(s.models.firstOrNull { it.id == (chatModel ?: s.defaultModelId) }, usageIn, usageOut)

                // Сохраняем финальный ответ и сразу чистим стриминг-пузырь:
                // сообщение уже в history — иначе UI покажет текст дважды
                if (streamed.isNotBlank()) {
                    assistantMsgId = persistMessage("assistant", streamed, tokensIn = usageIn, tokensOut = usageOut, cost = cost)
                    _chatText.value = ""
                }

                // Дневник обучения: агент записывает эпизод (если включено)
                if (settings.value.learningEnabled && assistantMsgId > 0) {
                    db.learningDao().insertEpisode(
                        LearningEpisodeEntity(
                            conversationId = currentConversationId,
                            userMessageId = userMsgId,
                            assistantMessageId = assistantMsgId,
                            userText = userText,
                            assistantText = streamed,
                        )
                    )
                    _learningStats.value = learningStats()
                }

                // Перезагружаем историю из БД после завершения
                _history.value = db.chatDao().messages(currentConversationId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Прерывание пользователем — не ошибка
            } catch (e: Exception) {
                _error.value = e.message
            } finally {
                _busy.value = false
            }
        }
    }

    /** Стоимость в ₽ по токенам и ценам модели (₽/1М токенов). */
    private fun estimateCost(model: ru.lumen.aigent.domain.model.ModelInfo?, tokensIn: Int, tokensOut: Int): Double {
        if (model == null) return 0.0
        val inCost = (model.priceInPerMillion ?: 0.0) * tokensIn / 1_000_000.0
        val outCost = (model.pricePerMillion ?: 0.0) * tokensOut / 1_000_000.0
        return inCost + outCost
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
            _currentTitle.value = firstMessage.take(40)
            loadConversations()
        }
    }

    /** Сохраняет настройки отдельного чата (промпт, temperature, max_tokens, модель). */
    fun saveChatSettings(
        systemPrompt: String?,
        temperature: Double?,
        maxTokens: Int?,
        providerId: String?,
        modelId: String?,
    ) {
        val cid = currentConversationId
        if (cid == 0L) {
            _error.value = "Сначала отправьте сообщение — чат будет создан"
            return
        }
        viewModelScope.launch {
            db.chatDao().updateChatSettings(
                cid, systemPrompt?.takeIf { it.isNotBlank() },
                temperature, maxTokens,
                providerId ?: settings.value.defaultProviderId,
                modelId ?: settings.value.defaultModelId,
            )
            _history.value = db.chatDao().messages(cid)
            _conversations.value = db.chatDao().conversations()
        }
    }

    /** Сущность текущего чата (для диалога настроек). */
    fun currentConversation(): ConversationEntity? =
        conversations.value.firstOrNull { it.id == currentConversationId }

    // ---- Действия над сообщениями и чатами (v0.6.0) ----

    /** Правка своего сообщения с повторным ответом: всё после него удаляется и запрос повторяется. */
    fun editAndResend(messageId: Long, newText: String) {
        if (newText.isBlank() || _busy.value) return
        viewModelScope.launch {
            val msg = db.chatDao().messageById(messageId) ?: return@launch
            currentConversationId = msg.conversationId
            db.chatDao().deleteMessagesFrom(msg.conversationId, msg.createdAt)
            _history.value = db.chatDao().messages(msg.conversationId)
            send(newText)
        }
    }

    /** Повторная генерация: удаляет последний ответ и спрашивает модель снова. */
    fun regenerateLast() {
        if (_busy.value) return
        val cid = currentConversationId
        if (cid == 0L) return
        viewModelScope.launch {
            val msgs = db.chatDao().messages(cid)
            val lastUser = msgs.lastOrNull { it.role == "user" } ?: return@launch
            // Удаляем всё, начиная с последнего ответа ассистента (после последнего user)
            db.chatDao().deleteMessagesFrom(cid, lastUser.createdAt + 1)
            _history.value = db.chatDao().messages(cid)
            send(lastUser.content)
        }
    }

    /** Ветка: копирует чат до указанного сообщения включительно в новый диалог. */
    fun branchFrom(messageId: Long) {
        viewModelScope.launch {
            val msg = db.chatDao().messageById(messageId) ?: return@launch
            val all = db.chatDao().conversations()
            val conv = all.firstOrNull { it.id == msg.conversationId } ?: return@launch
            val msgs = db.chatDao().messages(conv.id).filter { it.createdAt <= msg.createdAt }
            val newId = db.chatDao().insertConversation(
                ConversationEntity(
                    title = (conv.title.ifBlank { "Чат" }) + " · ветка",
                    providerId = conv.providerId,
                    modelId = conv.modelId,
                    systemPrompt = conv.systemPrompt,
                    temperature = conv.temperature,
                    maxTokens = conv.maxTokens,
                )
            )
            msgs.forEach { m ->
                db.chatDao().insertMessage(
                    MessageEntity(
                        conversationId = newId, role = m.role, content = m.content,
                        toolCallId = m.toolCallId, toolCallsJson = m.toolCallsJson,
                        createdAt = m.createdAt,
                    )
                )
            }
            loadConversations()
            openConversation(newId)
        }
    }

    /** Очищает историю текущего чата, сохраняя сам чат и его настройки. */
    fun clearCurrentChat() {
        val cid = currentConversationId
        if (cid == 0L) return
        viewModelScope.launch {
            db.chatDao().clearMessages(cid)
            agent?.newConversation()
            _history.value = emptyList()
            _chatText.value = ""
            _toolLog.value = emptyList()
            _error.value = null
        }
    }

    /** Закрепляет/открепляет чат (закреплённые сверху списка). */
    fun togglePinned(cid: Long, pinned: Boolean) {
        viewModelScope.launch {
            db.chatDao().setPinned(cid, pinned)
            loadConversations()
        }
    }

    /** Экспорт текущего чата в Markdown. */
    fun exportCurrentChat(): String {
        val conv = currentConversation()
        val sb = StringBuilder()
        sb.appendLine("# ${conv?.title ?: "Чат"}").appendLine()
        conv?.let {
            if (it.modelId.isNotBlank()) sb.appendLine("_Модель: ${it.modelId}_").appendLine()
            it.systemPrompt?.let { p -> sb.appendLine("_Системный промпт: ${p}_").appendLine() }
        }
        _history.value.forEach { m ->
            val who = if (m.role == "user") "Вы" else "Ассистент"
            sb.appendLine("## $who").appendLine().appendLine(m.content).appendLine()
        }
        return sb.toString()
    }

    private suspend fun persistMessage(
        role: String,
        content: String,
        images: List<String> = emptyList(),
        tokensIn: Int = 0,
        tokensOut: Int = 0,
        cost: Double = 0.0,
    ): Long {
        if (content.isBlank() || currentConversationId == 0L) return 0
        val imagesJson = images.takeIf { it.isNotEmpty() }
            ?.let { runCatching { json.encodeToString(it) }.getOrNull() }
        val id = db.chatDao().insertMessage(
            MessageEntity(
                conversationId = currentConversationId, role = role, content = content,
                imagesJson = imagesJson, tokensIn = tokensIn, tokensOut = tokensOut, costRub = cost,
            )
        )
        db.chatDao().touchConversation(currentConversationId, System.currentTimeMillis(), "")
        return id
    }

    // ---- Обучение (Этап A: дневник + рефлексия) ----

    private val learningManager = LearningManager(db)

    /** Статистика дневника: всего эпизодов / с оценкой. */
    private suspend fun learningStats(): Pair<Int, Int> =
        db.learningDao().count() to db.learningDao().ratedCount()

    private val _learningStats = MutableStateFlow(0 to 0)
    val learningStats: StateFlow<Pair<Int, Int>> = _learningStats

    /** Предложения рефлексии, ожидающие решения. */
    private val _proposals = MutableStateFlow<List<LearningProposalEntity>>(emptyList())
    val proposals: StateFlow<List<LearningProposalEntity>> = _proposals

    private val _reflecting = MutableStateFlow(false)
    val reflecting: StateFlow<Boolean> = _reflecting

    private val _reflectionMessage = MutableStateFlow<String?>(null)
    val reflectionMessage: StateFlow<String?> = _reflectionMessage

    fun loadLearning() {
        viewModelScope.launch {
            _learningStats.value = learningStats()
            _proposals.value = db.learningDao().pendingProposals()
        }
    }

    fun setLearningEnabled(enabled: Boolean) =
        settingsRepo.update { it.copy(learningEnabled = enabled) }

    /** Оценка ответа (👍/👎) — обновляет или создаёт эпизод. */
    fun rateMessage(assistantMessageId: Long, rating: Int) {
        viewModelScope.launch {
            val dao = db.learningDao()
            if (dao.episodeByAssistantMessage(assistantMessageId) != null) {
                dao.rate(assistantMessageId, rating)
            } else {
                addEpisodeForMessage(assistantMessageId) { userText, assistantText, cid, uid, aid ->
                    LearningEpisodeEntity(
                        conversationId = cid,
                        userMessageId = uid,
                        assistantMessageId = aid,
                        userText = userText,
                        assistantText = assistantText,
                        rating = rating,
                    )
                }
            }
            _learningStats.value = learningStats()
        }
    }

    /** Правка пользователя: «как надо было ответить». */
    fun correctMessage(assistantMessageId: Long, correction: String) {
        viewModelScope.launch {
            val dao = db.learningDao()
            if (dao.episodeByAssistantMessage(assistantMessageId) != null) {
                dao.correct(assistantMessageId, correction)
            } else {
                addEpisodeForMessage(assistantMessageId) { userText, assistantText, cid, uid, aid ->
                    LearningEpisodeEntity(
                        conversationId = cid,
                        userMessageId = uid,
                        assistantMessageId = aid,
                        userText = userText,
                        assistantText = assistantText,
                        rating = 1,
                        correction = correction,
                    )
                }
            }
            _learningStats.value = learningStats()
        }
    }

    /** Создаёт эпизод по сообщению из истории (если агента-автозаписи не было). */
    private suspend fun addEpisodeForMessage(
        assistantMessageId: Long,
        build: (userText: String, assistantText: String, cid: Long, uid: Long, aid: Long) -> LearningEpisodeEntity,
    ) {
        val msgs = db.chatDao().messages(currentConversationId)
        val idx = msgs.indexOfFirst { it.id == assistantMessageId }
        if (idx <= 0) return
        val userMsg = msgs.subList(0, idx).lastOrNull { it.role == "user" } ?: return
        val assistantMsg = msgs[idx]
        db.learningDao().insertEpisode(
            build(userMsg.content, assistantMsg.content, currentConversationId, userMsg.id, assistantMsg.id)
        )
    }

    /** Запускает рефлексию: анализ эпизодов → предложения навыков и правок промпта. */
    fun runReflection() {
        val s = settings.value
        val provider = s.providers.firstOrNull { it.id == s.defaultProviderId }
        if (provider == null || s.defaultModelId.isBlank()) {
            _reflectionMessage.value = "Нужен настроенный провайдер и модель"
            return
        }
        _reflecting.value = true
        _reflectionMessage.value = null
        viewModelScope.launch {
            try {
                val proposals = learningManager.reflect(
                    baseUrl = provider.baseUrl,
                    apiKey = settingsRepo.getApiKey(provider.id),
                    model = s.defaultModelId,
                    systemPrompt = s.systemPrompt,
                )
                _proposals.value = db.learningDao().pendingProposals()
                settingsRepo.update { it.copy(lastReflectionAt = System.currentTimeMillis()) }
                _reflectionMessage.value = "Предложений: ${proposals.size}"
            } catch (e: Exception) {
                _reflectionMessage.value = "Ошибка рефлексии: ${e.message}"
            } finally {
                _reflecting.value = false
            }
        }
    }

    /** Принять предложение: навык устанавливается, промпт-дополнение добавляется. */
    fun acceptProposal(proposalId: Long) {
        viewModelScope.launch {
            val p = _proposals.value.firstOrNull { it.id == proposalId } ?: return@launch
            when (p.type) {
                "skill" -> skillsRepo.install(
                    ru.lumen.aigent.data.skills.Skill(
                        id = "auto_${System.currentTimeMillis()}",
                        name = p.title,
                        description = "Предложено самообучением",
                        instruction = p.content,
                    )
                )
                "prompt" -> settingsRepo.update {
                    it.copy(systemPrompt = (it.systemPrompt + "\n\n" + p.content).trim())
                }
            }
            db.learningDao().setProposalStatus(proposalId, "accepted")
            _proposals.value = db.learningDao().pendingProposals()
        }
    }

    fun rejectProposal(proposalId: Long) {
        viewModelScope.launch {
            db.learningDao().setProposalStatus(proposalId, "rejected")
            _proposals.value = db.learningDao().pendingProposals()
        }
    }

    // ---- Провайдеры ----
    fun addProvider(name: String, kind: ProviderKind, baseUrl: String, apiKey: String) {
        val p = settingsRepo.addProvider(name, kind, baseUrl, apiKey)
        if (settings.value.defaultProviderId.isBlank()) {
            settingsRepo.update { it.copy(defaultProviderId = p.id) }
        }
    }

    fun removeProvider(id: String) = settingsRepo.removeProvider(id)

    /** Обновляет провайдера (название, иконка, URL, таймаут…). */
    fun updateProvider(p: ru.lumen.aigent.domain.model.Provider) =
        settingsRepo.update { s -> s.copy(providers = s.providers.map { if (it.id == p.id) p else it }) }

    /** Меняет позицию провайдера в списке (= приоритет). */
    fun moveProvider(id: String, up: Boolean) = settingsRepo.update { s ->
        val list = s.providers.sortedBy { it.order }.toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx == -1) return@update s
        val target = if (up) idx - 1 else idx + 1
        if (target !in list.indices) return@update s
        val tmp = list[idx]; list[idx] = list[target]; list[target] = tmp
        s.copy(providers = list.mapIndexed { i, p -> p.copy(order = i) })
    }

    /** Ключ API провайдера из защищённого хранилища (для проверки соединения в UI). */
    fun getApiKey(providerId: String): String = settingsRepo.getApiKey(providerId)

    fun setDefault(providerId: String, modelId: String) =
        settingsRepo.update { it.copy(defaultProviderId = providerId, defaultModelId = modelId) }

    fun setDefaultMediaModel(modelId: String) =
        settingsRepo.update { it.copy(defaultMediaModelId = modelId) }

    // ---- Параметры генерации ----
    fun setGeneration(gen: ru.lumen.aigent.data.settings.GenerationSettings) =
        settingsRepo.update { it.copy(generation = gen) }

    /** Сохраняет модели провайдера (полный список после загрузки с сервера). */
    fun saveModels(models: List<ru.lumen.aigent.domain.model.ModelInfo>) {
        if (models.isEmpty()) return
        val pid = models.first().providerId
        settingsRepo.update { s ->
            // Сохраняем пользовательские настройки уже известных моделей этого провайдера
            val known = s.models.filter { it.providerId == pid }.associateBy { it.id }
            val merged = models.map { m ->
                val old = known[m.id]
                if (old != null) m.copy(
                    category = old.category,          // категория, исправленная пользователем, важнее
                    badge = old.badge,
                    pricePerMillion = old.pricePerMillion,
                    isFree = old.isFree,
                    temperature = old.temperature,    // переопределения генерации тоже сохраняются
                    maxTokens = old.maxTokens,
                    topP = old.topP,
                ) else m
            }
            s.copy(models = s.models.filterNot { it.providerId == pid } + merged)
        }
    }

    /** Обновляет одну модель (из ⚙-диалога). */
    fun updateModelInfo(updated: ru.lumen.aigent.domain.model.ModelInfo) =
        settingsRepo.update { s ->
            s.copy(models = s.models.map { if (it.id == updated.id && it.providerId == updated.providerId) updated else it })
        }
    // (старый updateModelDisplay удалён — заменён на updateModelInfo)

    /** Импорт провайдеров из JSON. Ключи из файла сохраняются в защищённое хранилище. */
    fun importProviders(text: String): Int {
        val list = ProviderImportExport.parse(text)
        if (list.isEmpty()) return 0
        list.forEach { exp ->
            val p = settingsRepo.addProvider(exp.name, exp.kind, exp.baseUrl, exp.apiKey)
            // Переносим новые поля (иконка, порядок, таймаут)
            settingsRepo.update { s ->
                s.copy(providers = s.providers.map {
                    if (it.id == p.id) it.copy(icon = exp.icon, order = exp.order, timeoutSec = exp.timeoutSec) else it
                })
            }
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

    // ---- Сборка APK ----
    fun setBuildMode(mode: ru.lumen.aigent.data.build.BuildMode) =
        settingsRepo.update { it.copy(build = it.build.copy(mode = mode)) }

    fun setBuildGithubRepo(repo: String) =
        settingsRepo.update { it.copy(build = it.build.copy(githubRepo = repo.trim())) }

    fun setGithubToken(token: String) = settingsRepo.saveApiKey("github", token.trim())

    fun githubToken(): String = settingsRepo.getApiKey("github")

    fun setBuildTermuxPackage(pkg: String) =
        settingsRepo.update { it.copy(build = it.build.copy(termuxPackage = pkg.trim().ifBlank { "com.termux" })) }

    fun setBuildAutoInstall(enabled: Boolean) =
        settingsRepo.update { it.copy(build = it.build.copy(autoInstall = enabled)) }

    /** Доступен ли Termux для локальной сборки. */
    fun termuxAvailable(): Boolean = buildService.termuxAvailable(settings.value.build.termuxPackage)

    // ---- Обновления ----
    private val _updateInfo = MutableStateFlow<ru.lumen.aigent.data.update.UpdateInfo?>(null)
    val updateInfo: StateFlow<ru.lumen.aigent.data.update.UpdateInfo?> = _updateInfo

    /** Состояние загрузки обновления: null — не качаем, иначе текст статуса. */
    private val _updateStatus = MutableStateFlow<String?>(null)
    val updateStatus: StateFlow<String?> = _updateStatus

    fun checkUpdates() {
        val repo = settings.value.updateRepo
        viewModelScope.launch {
            _updateInfo.value = UpdateChecker(repo).check(BuildConfig.VERSION_NAME)
        }
    }

    /** Скачивает APK обновления и открывает системный установщик. */
    fun downloadAndInstallUpdate() {
        val info = _updateInfo.value ?: return
        _updateStatus.value = "Скачиваю обновление…"
        viewModelScope.launch {
            try {
                val apk = ru.lumen.aigent.data.update.UpdateInstaller.download(appContext, info.apkUrl)
                _updateStatus.value = "Открываю установщик…"
                ru.lumen.aigent.data.update.UpdateInstaller.install(appContext, apk)
                _updateStatus.value = null
            } catch (e: Exception) {
                _updateStatus.value = "Ошибка загрузки: ${e.message}"
            }
        }
    }

    fun clearUpdateStatus() { _updateStatus.value = null }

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
