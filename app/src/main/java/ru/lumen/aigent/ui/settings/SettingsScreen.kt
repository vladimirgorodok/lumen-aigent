package ru.lumen.aigent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    val settings by vm.settings.collectAsState()
    val updateInfo by vm.updateInfo.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var systemPrompt by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
    var searchKey by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var importResult by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
    ) {
        // Верхний бар
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack) { Text("←") }
            Text("Настройки", style = MaterialTheme.typography.titleMedium)
        }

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
        val updateStatus by vm.updateStatus.collectAsState()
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
            Button(
                onClick = { vm.downloadAndInstallUpdate() },
                modifier = Modifier.padding(top = 4.dp),
                enabled = updateStatus == null,
            ) {
                Text(if (updateStatus != null) updateStatus!! else "⬇️ Скачать и установить v${u.version}")
            }
        }

        // --- Конфигуратор моделей ---
        Text("Модели: отображение в чате", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Настройка ⚙ перенесена на экран «Провайдеры»: поиск, фильтры по категориям, ⚙ у каждой модели.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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

        // --- Параметры генерации (глобальные значения по умолчанию) ---
        Text("⚙️ Параметры генерации", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Значения по умолчанию. Переопределяются: ⚙ у модели → настройки чата (🎛 в верхнем баре чата).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val gen = settings.generation
        var tempText by remember(gen.temperature) { mutableStateOf(gen.temperature?.toString() ?: "") }
        var maxTokText by remember(gen.maxTokens) { mutableStateOf(gen.maxTokens?.toString() ?: "") }
        var topPText by remember(gen.topP) { mutableStateOf(gen.topP?.toString() ?: "") }
        OutlinedTextField(
            value = tempText,
            onValueChange = { tempText = it },
            label = { Text("Temperature (0.0–2.0, пусто = сервер)") },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true,
        )
        OutlinedTextField(
            value = maxTokText,
            onValueChange = { maxTokText = it },
            label = { Text("Max tokens (пусто = без лимита)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        OutlinedTextField(
            value = topPText,
            onValueChange = { topPText = it },
            label = { Text("Top-p (пусто = сервер)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        TextButton(onClick = {
            vm.setGeneration(
                ru.lumen.aigent.data.settings.GenerationSettings(
                    temperature = tempText.toDoubleOrNull(),
                    maxTokens = maxTokText.toIntOrNull()?.takeIf { it > 0 },
                    topP = topPText.toDoubleOrNull(),
                )
            )
        }) { Text("Сохранить параметры") }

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

        // --- Сборка APK агентом ---
        Text("🔨 Сборка APK агентом", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            "Когда вы просите агента «создай APK», он генерирует проект и собирает его: " +
                "локально в Termux (если он установлен) или в облаке GitHub Actions. " +
                "Пакеты Android SDK (cmdline-tools, build-tools, platforms) тянутся автоматически.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val termuxOk = remember(settings.build.termuxPackage) { vm.termuxAvailable() }
        Row(Modifier.padding(vertical = 6.dp)) {
            ru.lumen.aigent.data.build.BuildMode.values().forEach { mode ->
                val label = when (mode) {
                    ru.lumen.aigent.data.build.BuildMode.AUTO -> "Авто"
                    ru.lumen.aigent.data.build.BuildMode.TERMUX -> "Termux"
                    ru.lumen.aigent.data.build.BuildMode.CLOUD -> "Облако"
                }
                FilterChip(
                    selected = settings.build.mode == mode,
                    onClick = { vm.setBuildMode(mode) },
                    label = { Text(label) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Text(
            if (termuxOk) "✅ Termux найден — локальная сборка доступна."
            else "ℹ️ Termux не найден — авто-режим соберёт в облаке.",
            style = MaterialTheme.typography.bodySmall,
            color = if (termuxOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var ghRepo by remember(settings.build.githubRepo) { mutableStateOf(settings.build.githubRepo) }
        OutlinedTextField(
            value = ghRepo,
            onValueChange = { ghRepo = it },
            label = { Text("GitHub-репозиторий для сборки (owner/repo)") },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true,
        )
        var ghToken by remember { mutableStateOf("") }
        OutlinedTextField(
            value = ghToken,
            onValueChange = { ghToken = it },
            label = { Text("GitHub-токен (для облачной сборки, scope repo+workflow)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Устанавливать APK автоматически", modifier = Modifier.weight(1f))
            Switch(checked = settings.build.autoInstall, onCheckedChange = { vm.setBuildAutoInstall(it) })
        }
        TextButton(onClick = {
            vm.setBuildGithubRepo(ghRepo)
            if (ghToken.isNotBlank()) { vm.setGithubToken(ghToken); ghToken = "" }
        }) { Text("Сохранить настройки сборки") }

        val lastBuild by vm.lastBuild.collectAsState()
        lastBuild?.let { b ->
            Card(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Text("Последняя сборка: ${b.engine} — ${if (b.ok) "✅ запущена" else "⚠️ ошибка"}",
                        style = MaterialTheme.typography.titleSmall)
                    Text(b.message, style = MaterialTheme.typography.bodySmall, maxLines = 6)
                    if (b.projectFiles.isNotEmpty()) {
                        TextButton(onClick = {
                            runCatching {
                                ru.lumen.aigent.data.build.TermuxRunner.exportZipToDownloads(
                                    context, b.projectName, b.projectFiles,
                                )
                            }
                        }) { Text("📦 Сохранить проект в Downloads") }
                    }
                }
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
