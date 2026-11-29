package ru.lumen.aigent.ui.chat

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.ui.MainViewModel

private val IMG_RE = Regex("""!\[[^\]]*]\((https?://[^)\s]+)\)""")
private val URL_RE = Regex("""https?://\S+\.(?:png|jpe?g|gif|webp|bmp)(?:\?\S*)?""", RegexOption.IGNORE_CASE)

/** Собирает URL картинок: markdown-разметка + отдельные ссылки + «ответ — просто URL». */
private fun extractImages(text: String): Pair<String, List<String>> {
    val urls = mutableListOf<String>()
    IMG_RE.findAll(text).forEach { urls += it.groupValues[1] }
    URL_RE.findAll(text).forEach { if (it.value !in urls) urls += it.value }
    // Весь ответ — одна ссылка без расширения (часто у RouterAI-медиа)
    val trimmed = text.trim()
    if (urls.isEmpty() && trimmed.startsWith("http") && !trimmed.contains(' ') && !trimmed.contains('\n')) {
        urls += trimmed
    }
    val cleaned = IMG_RE.replace(text) { "" }.trim()
    return cleaned to urls
}

@Composable
fun ChatScreen(vm: MainViewModel, onOpenProviders: () -> Unit = {}) {
    val chatText by vm.chatText.collectAsState()
    val toolLog by vm.toolLog.collectAsState()
    val error by vm.error.collectAsState()
    val busy by vm.busy.collectAsState()
    val history by vm.history.collectAsState()
    val category by vm.chatCategory.collectAsState()
    val settings by vm.settings.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var input by remember { mutableStateOf("") }
    var showModelPicker by remember { mutableStateOf(false) }
    var showChatSettings by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var correctingId by remember { mutableStateOf<Long?>(null) }
    var correctionText by remember { mutableStateOf("") }
    // Правка своего сообщения
    var editingId by remember { mutableStateOf<Long?>(null) }
    var editText by remember { mutableStateOf("") }
    // Просмотр картинки на весь экран
    var viewerUrl by remember { mutableStateOf<String?>(null) }
    // Поиск по сообщениям чата
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchIndex by remember { mutableStateOf(0) }
    // Вложения
    var attachedImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var attachedFileText by remember { mutableStateOf<String?>(null) }
    var attachedFileName by remember { mutableStateOf<String?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                if (mime.startsWith("image/")) {
                    ImageAttachment.toDataUrl(context, uri)?.let { attachedImages = attachedImages + it }
                } else {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    attachedFileName = uri.lastPathSegment ?: "file"
                    attachedFileText = bytes.toString(Charsets.UTF_8).take(6000)
                }
            }
        }
    }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { vm.loadConversations() }
    LaunchedEffect(history.size, chatText) {
        if (history.isNotEmpty()) listState.animateScrollToItem(history.size - 1)
    }

    val matches = remember(searchQuery, history) {
        if (searchQuery.isBlank()) emptyList()
        else history.withIndex().filter { it.value.content.contains(searchQuery, ignoreCase = true) }.map { it.index }
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        // --- Панель: категория ---
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = category == ModelCategory.TEXT, onClick = { vm.switchCategory(ModelCategory.TEXT) }, label = { Text("💬 Текст") })
            FilterChip(selected = category == ModelCategory.IMAGE, onClick = { vm.switchCategory(ModelCategory.IMAGE) }, label = { Text("🖼") })
            FilterChip(selected = category == ModelCategory.VIDEO, onClick = { vm.switchCategory(ModelCategory.VIDEO) }, label = { Text("🎬") })
            FilterChip(selected = category == ModelCategory.SPEECH, onClick = { vm.switchCategory(ModelCategory.SPEECH) }, label = { Text("🗣") })
        }

        // --- Строка модели + действия ---
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showModelPicker = true }, modifier = Modifier.weight(1f)) {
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
            IconButton(onClick = { showSearch = !showSearch; if (!showSearch) searchQuery = "" }) {
                Icon(Icons.Default.Search, contentDescription = "Поиск по чату")
            }
            IconButton(onClick = { showChatSettings = true }) {
                Icon(Icons.Default.Tune, contentDescription = "Настройки чата")
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Ещё")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("📋 Скопировать чат") },
                        onClick = {
                            clipboard.setText(AnnotatedString(vm.exportCurrentChat()))
                            menuOpen = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("📤 Экспорт в Markdown") },
                        onClick = {
                            saveMarkdown(context, vm.currentConversation()?.title ?: "chat", vm.exportCurrentChat())
                            menuOpen = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("♻️ Повторить ответ") },
                        onClick = { vm.regenerateLast(); menuOpen = false },
                    )
                    DropdownMenuItem(
                        text = { Text("🧹 Очистить историю") },
                        onClick = { vm.clearCurrentChat(); menuOpen = false },
                    )
                }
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

        // --- Поиск по сообщениям ---
        if (showSearch) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it; searchIndex = 0 },
                    placeholder = { Text("Найти в этом чате…") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                if (searchQuery.isNotBlank()) {
                    Text(
                        "${if (matches.isEmpty()) 0 else searchIndex + 1}/${matches.size}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    TextButton(onClick = {
                        if (matches.isNotEmpty()) {
                            searchIndex = (searchIndex + 1) % matches.size
                        }
                    }) { Text("▼") }
                    TextButton(onClick = {
                        if (matches.isNotEmpty()) {
                            searchIndex = (searchIndex - 1 + matches.size) % matches.size
                        }
                    }) { Text("▲") }
                }
                IconButton(onClick = { showSearch = false; searchQuery = "" }) {
                    Icon(Icons.Default.Close, contentDescription = "Закрыть поиск")
                }
            }
            LaunchedEffect(searchIndex, matches) {
                matches.getOrNull(searchIndex)?.let {
                    listState.animateScrollToItem(it)
                }
            }
        }

        // --- Лента сообщений ---
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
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
            items(history, key = { it.id }) { msg ->
                val attached = remember(msg.imagesJson) {
                    msg.imagesJson?.let { runCatching { Json.decodeFromString<List<String>>(it) }.getOrNull() } ?: emptyList()
                }
                if (msg.role == "assistant") {
                    AssistantMessage(
                        content = msg.content,
                        tokensIn = msg.tokensIn,
                        tokensOut = msg.tokensOut,
                        costRub = msg.costRub,
                        onRate = { vm.rateMessage(msg.id, it) },
                        onCorrect = { correctingId = msg.id },
                        onBranch = { vm.branchFrom(msg.id) },
                        onImageClick = { viewerUrl = it },
                    )
                } else {
                    UserMessage(
                        content = msg.content,
                        images = attached,
                        onEdit = { editingId = msg.id; editText = msg.content },
                        onImageClick = { viewerUrl = it },
                    )
                }
            }
            if (chatText.isNotEmpty()) {
                item {
                    if (category == ModelCategory.TEXT) MarkdownText(markdown = chatText)
                    else AssistantMessage(content = chatText, onRate = {}, onCorrect = {}, onBranch = {}, onImageClick = { viewerUrl = it })
                }
            }
            if (toolLog.isNotEmpty()) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp)) { toolLog.forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }
                    }
                }
            }
            error?.let { err ->
                item { Text("⚠️ $err", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        }

        // --- Вложения (превью) ---
        if (attachedImages.isNotEmpty() || attachedFileText != null) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                attachedImages.forEach { img ->
                    Card(Modifier.padding(end = 6.dp)) {
                        coil.compose.AsyncImage(
                            model = img,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.height(48.dp).padding(4.dp),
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
        Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                if (busy) {
                    vm.stopGeneration()
                } else {
                    val text = buildString {
                        append(input)
                        attachedFileText?.let { f -> append("\n\n[Файл: ").append(attachedFileName).append("]\n").append(f) }
                    }
                    vm.sendWithAttachments(text, attachedImages)
                    input = ""
                    attachedImages = emptyList()
                    attachedFileText = null
                    attachedFileName = null
                }
            }) {
                if (busy) Icon(Icons.Default.Stop, contentDescription = "Остановить генерацию")
                else Icon(Icons.Default.Send, contentDescription = "Отправить")
            }
        }
    }

    // --- Диалог: настройки чата ---
    if (showChatSettings) {
        val conv = vm.currentConversation()
        if (conv == null) {
            AlertDialog(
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
                onReset = { vm.saveChatSettings(null, null, null, null, null); showChatSettings = false },
                onClear = { vm.clearCurrentChat(); showChatSettings = false },
                onDismiss = { showChatSettings = false },
            )
        }
    }

    // --- Диалог: правка своего сообщения ---
    editingId?.let { msgId ->
        AlertDialog(
            onDismissRequest = { editingId = null },
            title = { Text("✏️ Правка сообщения") },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editText.isNotBlank()) vm.editAndResend(msgId, editText)
                        editingId = null
                    },
                    enabled = editText.isNotBlank(),
                ) { Text("Сохранить и ответить заново") }
            },
            dismissButton = { TextButton(onClick = { editingId = null }) { Text("Отмена") } },
        )
    }

    // --- Диалог правки ответа (дневник обучения) ---
    correctingId?.let { msgId ->
        AlertDialog(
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
            dismissButton = { TextButton(onClick = { correctingId = null }) { Text("Отмена") } },
        )
    }

    // --- Просмотр картинки на весь экран ---
    viewerUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { viewerUrl = null },
            title = { Text("🖼 Изображение", maxLines = 1) },
            text = {
                coil.compose.AsyncImage(
                    model = url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveImageToGallery(context, url)
                    viewerUrl = null
                }) { Text("💾 Сохранить в галерею") }
            },
            dismissButton = { TextButton(onClick = { viewerUrl = null }) { Text("Закрыть") } },
        )
    }
}

/** Сообщение пользователя: справа, с картинками и кнопкой правки. */
@Composable
private fun UserMessage(content: String, images: List<String>, onEdit: () -> Unit, onImageClick: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        images.forEach { img ->
            coil.compose.AsyncImage(
                model = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .fillMaxWidth(0.5f)
                    .height(140.dp)
                    .clickable { onImageClick(img) },
            )
        }
        if (content.isNotBlank()) TextBubble(text = content, isUser = true)
        TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text("✏️", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Ответ ассистента: слева, с картинками и панелью действий. */
@Composable
private fun AssistantMessage(
    content: String,
    tokensIn: Int = 0,
    tokensOut: Int = 0,
    costRub: Double = 0.0,
    onRate: (Int) -> Unit,
    onCorrect: () -> Unit,
    onBranch: () -> Unit,
    onImageClick: (String) -> Unit,
) {
    val (text, images) = remember(content) { extractImages(content) }
    Column(modifier = Modifier.fillMaxWidth()) {
        images.forEach { url ->
            coil.compose.AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier
                    .padding(vertical = 4.dp)
                    .fillMaxWidth()
                    .clickable { onImageClick(url) },
            )
        }
        if (text.isNotBlank()) MarkdownText(markdown = text)
        Row {
            TextButton(onClick = { onRate(1) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("👍") }
            TextButton(onClick = { onRate(-1) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("👎") }
            TextButton(onClick = onCorrect, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("✏️") }
            TextButton(onClick = onBranch, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("🌿 ветка") }
        }
        if (tokensIn > 0 || tokensOut > 0) {
            Text(
                text = buildString {
                    append("↑").append(tokensIn).append(" ↓").append(tokensOut).append(" токенов")
                    if (costRub > 0.0) append(" · ≈ ₽").append(String.format("%.4f", costRub))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun TextBubble(text: String, isUser: Boolean) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            text = text.ifBlank { "…" },
            modifier = Modifier
                .background(
                    color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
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

/** Сохраняет Markdown-текст в Downloads через MediaStore. */
private fun saveMarkdown(context: android.content.Context, name: String, content: String) {
    runCatching {
        val safe = name.replace(Regex("[^\\w\\-а-яА-ЯёЁ ]"), "_").take(40).trim().ifBlank { "chat" }
        val fileName = "$safe-${System.currentTimeMillis()}.md"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/markdown")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Downloads.RELATIVE_PATH, "Download")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
    }
}

/** Сохраняет картинку из URL в галерею (скачивает и кладёт в MediaStore Images). */
private fun saveImageToGallery(context: android.content.Context, url: String) {
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
        runCatching {
            val bytes = java.net.URL(url).openStream().use { it.readBytes() }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "lumen-${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Lumen")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        }
    }
}
