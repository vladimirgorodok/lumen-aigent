package ru.lumen.aigent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.lumen.aigent.data.settings.ExternalSearchEngine
import ru.lumen.aigent.ui.MainViewModel

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    var systemPrompt by remember(settings.systemPrompt) { mutableStateOf(settings.systemPrompt) }
    var searchKey by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
    ) {
        // --- Тема ---
        Text("Тема", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.padding(vertical = 6.dp)) {
            ru.lumen.aigent.data.settings.ThemeMode.values().forEach { mode ->
                val label = when (mode) {
                    ru.lumen.aigent.data.settings.ThemeMode.SYSTEM -> "Системная"
                    ru.lumen.aigent.data.settings.ThemeMode.DARK -> "Тёмная"
                    ru.lumen.aigent.data.settings.ThemeMode.LIGHT -> "Светлая"
                }
                FilterChip(
                    selected = settings.themeMode == mode,
                    onClick = { vm.setThemeMode(mode) },
                    label = { Text(label) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }

        // --- Системный промпт ---
        Text("Системный промпт", style = MaterialTheme.typography.titleMedium)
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
            Text(
                "Навыков нет. Они появятся после установки (файлы skills/<id>/skill.json).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        skills.forEach { skill ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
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
