package ru.lumen.aigent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import ru.lumen.aigent.data.settings.ExternalSearchEngine
import ru.lumen.aigent.data.settings.ThemeMode
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.ui.MainViewModel

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    val updateInfo by vm.updateInfo.collectAsState()
    var systemPrompt by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
    var searchKey by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var importResult by remember { mutableStateOf("") }
    var editingModelId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
    ) {
        // --- Тема ---
        Text("Тема", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.padding(vertical = 6.dp)) {
            ThemeMode.values().forEach { mode ->
                val label = when (mode) {
                    ThemeMode.SYSTEM -> "Системная"; ThemeMode.DARK -> "Тёмная"; ThemeMode.LIGHT -> "Светлая"
                }
                FilterChip(
                    selected = settings.themeMode == mode,
                    onClick = { vm.setThemeMode(mode) },
                    label = { Text(label) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }

        // --- Обновления ---
        Text("Обновления", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.checkUpdates() }) { Text("Проверить обновления") }
            updateInfo?.let { u ->
                Text("Доступна v${u.version} ✓", color = MaterialTheme.colorScheme.primary)
            }
        }
        updateInfo?.let { u ->
            if (u.releaseNotes.isNotBlank()) {
                Text(u.releaseNotes.take(300), style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "APK: ${u.apkUrl.take(60)}…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // --- Конфигуратор моделей ---
        Text("Модели: отображение в чате", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        if (settings.models.isEmpty()) {
            Text(
                "Модели появятся после настройки провайдера (кнопка «Проверить» подтягивает список).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        settings.models.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    buildString {
                        if (m.badge.isNotBlank()) append("${m.badge} ")
                        append(m.displayName)
                        append(" · ${categoryLabel(m.category)}")
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { editingModelId = m.id }) { Text("⚙") }
            }
        }
        editingModelId?.let { modelId ->
            val model = settings.models.firstOrNull { it.id == modelId }
            if (model != null) {
                AlertDialog(
                    onDismissRequest = { editingModelId = null },
                    title = { Text(model.displayName) },
                    text = {
                        var badge by remember { mutableStateOf(model.badge) }
                        var price by remember { mutableStateOf(model.pricePerMillion?.toString() ?: "") }
                        var free by remember { mutableStateOf(model.isFree) }
                        var category by remember { mutableStateOf(model.category) }
                        Column {
                            OutlinedTextField(value = badge, onValueChange = { badge = it }, label = { Text("Пиктограмма (emoji)") })
                            OutlinedTextField(
                                value = price, onValueChange = { price = it },
                                label = { Text("Цена ₽/1М токенов (пусто — скрыть)") },
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Бесплатная", Modifier.weight(1f))
                                Switch(checked = free, onCheckedChange = { free = it })
                            }
                            Text("Категория", style = MaterialTheme.typography.bodySmall)
                            Row {
                                ModelCategory.values().forEach { cat ->
                                    FilterChip(
                                        selected = category == cat,
                                        onClick = { category = cat },
                                        label = { Text(categoryLabel(cat)) },
                                        modifier = Modifier.padding(end = 4.dp),
                                    )
                                }
                            }
                            TextButton(onClick = {
                                vm.updateModelDisplay(
                                    modelId = modelId,
                                    badge = badge,
                                    price = price.toDoubleOrNull(),
                                    isFree = free,
                                )
                                // Смена категории: пересохраняем модель целиком
                                if (category != model.category) {
                                    vm.saveModels(
                                        settings.models.filter { it.id != modelId } +
                                            model.copy(category = category, badge = badge, pricePerMillion = price.toDoubleOrNull(), isFree = free)
                                    )
                                }
                                editingModelId = null
                            }) { Text("Сохранить") }
                        }
                    },
                    confirmButton = {},
                    dismissButton = { TextButton(onClick = { editingModelId = null }) { Text("Закрыть") } },
                )
            }
        }

        // --- Импорт/экспорт (навыки + провайдеры) ---
        Text("Импорт (навыки или провайдеры, JSON)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(
            value = importText,
            onValueChange = { importText = it },
            label = { Text("Вставьте JSON сюда") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        Row {
            TextButton(onClick = {
                val n = vm.importSkillsFromJson(importText)
                importResult = if (n > 0) "Навыков импортировано: $n" else "Навыков в JSON не найдено"
            }) { Text("Импорт навыков") }
            TextButton(onClick = {
                val n = vm.importProviders(importText)
                importResult = if (n > 0) "Провайдеров импортировано: $n" else "Провайдеров в JSON не найдено"
            }) { Text("Импорт провайдеров") }
            TextButton(onClick = {
                importResult = vm.exportProviders(withKeys = false).take(500)
            }) { Text("Экспорт провайдеров") }
        }
        if (importResult.isNotBlank()) {
            Text(importResult, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        // --- Обучение LumenAI ---
        Text("🧠 Обучение LumenAI", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        val stats by vm.learningStats.collectAsState()
        val proposals by vm.proposals.collectAsState()
        val reflecting by vm.reflecting.collectAsState()
        val reflectionMessage by vm.reflectionMessage.collectAsState()

        LaunchedEffect(Unit) { vm.loadLearning() }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Записывать эпизоды чатов в дневник", modifier = Modifier.weight(1f))
            Switch(checked = settings.learningEnabled, onCheckedChange = { vm.setLearningEnabled(it) })
        }
        Text(
            "Эпизодов: ${stats.first} (оценено: ${stats.second}). Оценивайте ответы 👍/👎/✏️ в чате — из них растёт навык и датасет.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.runReflection() }, enabled = !reflecting) {
                Text(if (reflecting) "Анализирую…" else "Запустить рефлексию")
            }
            reflectionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        proposals.forEach { p ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Text(
                        if (p.type == "skill") "🧩 Навык: ${p.title}" else "📝 Правка промпта",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(p.content.take(250), style = MaterialTheme.typography.bodySmall, maxLines = 6)
                    Row {
                        TextButton(onClick = { vm.acceptProposal(p.id) }) { Text("✓ Принять") }
                        TextButton(onClick = { vm.rejectProposal(p.id) }) { Text("✕ Отклонить") }
                    }
                }
            }
        }

        // --- Системный промпт ---
        Text("Системный промпт", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(
            value = systemPrompt,
            onValueChange = { systemPrompt = it },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            minLines = 3,
        )
        TextButton(onClick = { vm.setSystemPrompt(systemPrompt) }) { Text("Сохранить промпт") }

        // --- Навыки ---
        Text("Навыки (skills)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        val skills = vm.listSkills()
        if (skills.isEmpty()) {
            Text("Навыков нет — импортируйте JSON выше.", style = MaterialTheme.typography.bodySmall)
        }
        skills.forEach { skill ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(skill.name, style = MaterialTheme.typography.bodyMedium)
                    Text(skill.description, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = skill.id in settings.enabledSkills,
                    onCheckedChange = { vm.toggleSkill(skill.id, it) },
                )
            }
        }

        // --- Поиск ---
        Text("Веб-поиск", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Через RouterAI (плагин web)", modifier = Modifier.weight(1f))
            Switch(checked = settings.search.routerAiOnline, onCheckedChange = { vm.setRouterAiSearch(it) })
        }
        Text("Внешний поисковый API", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(vertical = 6.dp)) {
            ExternalSearchEngine.values().forEach { engine ->
                FilterChip(
                    selected = settings.search.externalEngine == engine,
                    onClick = { vm.setExternalEngine(engine, searchKey) },
                    label = { Text(engine.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        if (settings.search.externalEngine != ExternalSearchEngine.NONE) {
            OutlinedTextField(
                value = searchKey,
                onValueChange = { searchKey = it },
                label = { Text("Ключ ${settings.search.externalEngine.name}") },
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = { vm.setExternalEngine(settings.search.externalEngine, searchKey) }) {
                Text("Сохранить ключ")
            }
        }
    }
}

private fun categoryLabel(c: ModelCategory): String = when (c) {
    ModelCategory.TEXT -> "текст"
    ModelCategory.IMAGE -> "изображения"
    ModelCategory.VIDEO -> "видео"
    ModelCategory.SPEECH -> "речь"
}
