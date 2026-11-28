package ru.lumen.aigent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.ui.MainViewModel

@Composable
fun ChatScreen(vm: MainViewModel) {
    val chatText by vm.chatText.collectAsState()
    val toolLog by vm.toolLog.collectAsState()
    val error by vm.error.collectAsState()
    val busy by vm.busy.collectAsState()
    val history by vm.history.collectAsState()
    val category by vm.chatCategory.collectAsState()
    val settings by vm.settings.collectAsState()
    val conversations by vm.conversations.collectAsState()

    var input by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var correctingId by remember { mutableStateOf<Long?>(null) }
    var correctionText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { vm.loadConversations() }
    LaunchedEffect(history.size, chatText) {
        if (history.isNotEmpty()) listState.animateScrollToItem(history.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // --- Панель: категория + выбор модели ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = category == ModelCategory.TEXT,
                onClick = { vm.switchCategory(ModelCategory.TEXT) },
                label = { Text("💬 Текст") },
            )
            FilterChip(
                selected = category == ModelCategory.IMAGE,
                onClick = { vm.switchCategory(ModelCategory.IMAGE) },
                label = { Text("🖼 Картинки") },
            )
            FilterChip(
                selected = category == ModelCategory.VIDEO,
                onClick = { vm.switchCategory(ModelCategory.VIDEO) },
                label = { Text("🎬 Видео") },
            )
            IconButton(onClick = { showHistory = !showHistory }) {
                Icon(Icons.Default.History, contentDescription = "История")
            }
        }

        // --- Выбор модели с отображением цены/бейджа ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                TextButton(onClick = { showModelPicker = true }) {
                    val currentModel = if (category == ModelCategory.TEXT) settings.defaultModelId else settings.defaultMediaModelId
                    val info = vm.modelsForChat(category).firstOrNull { it.id == currentModel }
                    Text(
                        when {
                            info == null -> "Выбрать модель ▾"
                            else -> buildString {
                                if (info.badge.isNotBlank()) append("${info.badge} ")
                                append(info.displayName)
                                if (info.isFree) append(" · FREE")
                                info.pricePerMillion?.let { append(" · ₽${it}/М") }
                            }
                        }
                    )
                }
                DropdownMenu(expanded = showModelPicker, onDismissRequest = { showModelPicker = false }) {
                    val models = vm.modelsForChat(category)
                    if (models.isEmpty()) {
                        DropdownMenuItem(text = { Text("Нет моделей этой категории — настройте в «Провайдерах»") }, onClick = {})
                    }
                    models.forEach { m ->
                        DropdownMenuItem(
                            text = {
                                Text(buildString {
                                    if (m.badge.isNotBlank()) append("${m.badge} ")
                                    append(m.displayName)
                                    if (m.isFree) append(" · FREE")
                                    m.pricePerMillion?.let { append(" · ₽$it/М") }
                                })
                            },
                            onClick = {
                                if (category == ModelCategory.TEXT) vm.setDefault(settings.defaultProviderId, m.id)
                                else vm.setDefaultMediaModel(m.id)
                                showModelPicker = false
                            },
                        )
                    }
                }
            }
        }

        // --- История диалогов (раскрывающаяся) ---
        if (showHistory) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Column(Modifier.padding(8.dp)) {
                    if (conversations.isEmpty()) Text("Диалогов пока нет", style = MaterialTheme.typography.bodySmall)
                    conversations.take(10).forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.openConversation(c.id); showHistory = false }) {
                                Text(c.title, maxLines = 1)
                            }
                            TextButton(onClick = { vm.deleteConversation(c.id) }) { Text("✕") }
                        }
                    }
                }
            }
        }

        // --- Лента сообщений ---
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (history.isEmpty() && chatText.isEmpty()) {
                item {
                    Text(
                        "Начните диалог. Модели настраиваются во вкладке «Провайдеры».",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(history) { msg ->
                if (msg.role == "assistant") {
                    Column {
                        MarkdownText(markdown = msg.content)
                        // Обратная связь для дневника обучения
                        Row {
                            TextButton(
                                onClick = { vm.rateMessage(msg.id, 1) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("👍") }
                            TextButton(
                                onClick = { vm.rateMessage(msg.id, -1) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("👎") }
                            TextButton(
                                onClick = { correctingId = msg.id },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("✏️ Исправить") }
                        }
                    }
                } else {
                    MessageBubble(role = msg.role, text = msg.content)
                }
            }
            if (chatText.isNotEmpty()) {
                item {
                    if (category == ModelCategory.TEXT) MarkdownText(markdown = chatText)
                    else MessageBubble(role = "ASSISTANT", text = chatText)
                }
            }
            if (toolLog.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp)) {
                            toolLog.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            error?.let { err ->
                item {
                    Text("⚠️ $err", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // --- Ввод ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { vm.newConversation() }) {
                Icon(Icons.Default.Add, contentDescription = "Новый диалог")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (category == ModelCategory.TEXT) "Сообщение…" else "Опишите, что сгенерировать…") },
                maxLines = 4,
            )
            IconButton(onClick = { vm.send(input); input = "" }, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
                else Icon(Icons.Default.Send, contentDescription = "Отправить")
            }
        }
    }

    // Диалог правки ответа (для дневника обучения)
    correctingId?.let { msgId ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { correctingId = null },
            title = { Text("Как надо было ответить?") },
            text = {
                OutlinedTextField(
                    value = correctionText,
                    onValueChange = { correctionText = it },
                    minLines = 4,
                    placeholder = { Text("Ваш вариант ответа — агент учтёт это в обучении") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (correctionText.isNotBlank()) vm.correctMessage(msgId, correctionText)
                        correctionText = ""
                        correctingId = null
                    },
                    enabled = correctionText.isNotBlank(),
                ) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { correctingId = null }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun MessageBubble(role: String, text: String) {
    val isUser = role == "user"
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Text(
            text = text.ifBlank { "…" },
            modifier = Modifier
                .background(
                    color = if (isUser) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(
                        topStart = 16.dp, topEnd = 16.dp,
                        bottomEnd = if (isUser) 4.dp else 16.dp,
                        bottomStart = if (isUser) 16.dp else 4.dp,
                    ),
                )
                .padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
