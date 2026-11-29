package ru.lumen.aigent.ui.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.ui.MainViewModel

@Composable
fun ChatScreen(vm: MainViewModel, onOpenProviders: () -> Unit = {}) {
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
    var showChatSettings by remember { mutableStateOf(false) }
    var correctingId by remember { mutableStateOf<Long?>(null) }
    var correctionText by remember { mutableStateOf("") }
    // Вложения: data-URL картинок и имена файлов (файлы читаются текстом)
    var attachedImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var attachedFileText by remember { mutableStateOf<String?>(null) }
    var attachedFileName by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                if (mime.startsWith("image/")) {
                    val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    attachedImages = attachedImages + "data:$mime;base64,$b64"
                } else {
                    attachedFileName = uri.lastPathSegment ?: "file"
                    attachedFileText = bytes.toString(java.nio.charset.StandardCharsets.UTF_8).take(6000)
                }
            }
        }
    }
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
                label = { Text("🖼") },
            )
            FilterChip(
                selected = category == ModelCategory.VIDEO,
                onClick = { vm.switchCategory(ModelCategory.VIDEO) },
                label = { Text("🎬") },
            )
            FilterChip(
                selected = category == ModelCategory.SPEECH,
                onClick = { vm.switchCategory(ModelCategory.SPEECH) },
                label = { Text("🗣") },
            )
        }

        // --- Выбор модели с поиском (диалог на сотни моделей) ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { showModelPicker = true },
                modifier = Modifier.weight(1f),
            ) {
                val currentModel = if (category == ModelCategory.TEXT) settings.defaultModelId else settings.defaultMediaModelId
                val info = vm.modelsForChat(category).firstOrNull { it.id == currentModel }
                Text(
                    when {
                        info == null -> "Выбрать модель (${vm.modelsForChat(category).size}) ▾"
                        else -> ru.lumen.aigent.ui.components.modelLabel(info) + " ▾"
                    },
                    maxLines = 1,
                )
            }
            IconButton(onClick = { showChatSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = "Настройки чата")
            }
        }
        if (showModelPicker) {
            ru.lumen.aigent.ui.components.ModelPickerDialog(
                models = vm.modelsForChat(category),
                selectedId = if (category == ModelCategory.TEXT) settings.defaultModelId else settings.defaultMediaModelId,
                onSelect = { m ->
                    if (category == ModelCategory.TEXT) vm.setDefault(settings.defaultProviderId, m.id)
                    else vm.setDefaultMediaModel(m.id)
                    showModelPicker = false
                },
                onDismiss = { showModelPicker = false },
            )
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

        // --- Вложения (превью) ---
        if (attachedImages.isNotEmpty() || attachedFileText != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                attachedImages.forEach { img ->
                    Card(Modifier.padding(end = 6.dp)) {
                        coil.compose.AsyncImage(
                            model = img,
                            contentDescription = null,
                            modifier = Modifier.padding(6.dp).fillMaxWidth(0.2f),
                        )
                    }
                }
                attachedFileName?.let { fname ->
                    Text("📎 $fname", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                TextButton(onClick = { attachedImages = emptyList(); attachedFileText = null; attachedFileName = null }) {
                    Text("✕ Убрать")
                }
            }
        }

        // --- Ввод ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // ⊕ — прикрепить картинку или файл
            IconButton(onClick = { filePicker.launch("*/*") }) {
                Icon(Icons.Default.AddCircleOutline, contentDescription = "Прикрепить файл или картинку")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (category == ModelCategory.TEXT) "Сообщение…" else "Опишите, что сгенерировать…") },
                maxLines = 4,
            )
            IconButton(onClick = {
                val text = buildString {
                    append(input)
                    attachedFileText?.let { f -> append("\n\n[Файл: ").append(attachedFileName).append("]\n").append(f) }
                }
                vm.sendWithAttachments(text, attachedImages)
                input = ""
                attachedImages = emptyList()
                attachedFileText = null
                attachedFileName = null
            }, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
                else Icon(Icons.Default.Send, contentDescription = "Отправить")
            }
        }
    }

    // Диалог настроек отдельного чата
    if (showChatSettings) {
        val conv = vm.currentConversation()
        if (conv == null) {
            // Чат ещё не создан — объясняем
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showChatSettings = false },
                title = { Text("🎛 Настройки чата") },
                text = { Text("Чат ещё не создан. Отправьте первое сообщение — после этого можно настроить модель, промпт и параметры для этого диалога.") },
                confirmButton = { TextButton(onClick = { showChatSettings = false }) { Text("Понятно") } },
            )
        } else {
            ru.lumen.aigent.ui.components.ChatSettingsDialog(
                conv = conv,
                settings = settings,
                onSave = { p, t, mt, pid, mid ->
                    vm.saveChatSettings(p, t, mt, pid, mid)
                    showChatSettings = false
                },
                onReset = {
                    vm.saveChatSettings(null, null, null, null, null)
                    showChatSettings = false
                },
                onDismiss = { showChatSettings = false },
            )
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
