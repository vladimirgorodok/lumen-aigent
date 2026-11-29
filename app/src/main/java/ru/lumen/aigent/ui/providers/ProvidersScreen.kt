package ru.lumen.aigent.ui.providers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.domain.model.ProviderKind
import ru.lumen.aigent.ui.MainViewModel
import ru.lumen.aigent.ui.components.ModelEditDialog
import ru.lumen.aigent.ui.components.categoryLabel

@Composable
fun ProvidersScreen(vm: MainViewModel, onBack: () -> Unit = {}) {
    val settings by vm.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ProviderKind.ROUTER_AI) }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf<ModelCategory?>(null) }
    var editingModelId by remember { mutableStateOf<String?>(null) }
    var editingProviderId by remember { mutableStateOf<String?>(null) }

    // Модели активного (основного) провайдера
    val activeProvider = settings.providers.firstOrNull { it.id == settings.defaultProviderId }
    val allModels = settings.models.filter { it.providerId == activeProvider?.id }
    val filteredModels = remember(allModels, searchQuery, categoryFilter) {
        allModels.filter { m ->
            (categoryFilter == null || m.category == categoryFilter) &&
                (searchQuery.isBlank() ||
                    m.displayName.contains(searchQuery, ignoreCase = true) ||
                    m.id.contains(searchQuery, ignoreCase = true))
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Верхний бар
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            TextButton(onClick = onBack) { Text("←") }
            Text("Провайдеры и модели", style = MaterialTheme.typography.titleMedium)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        ) {
            // --- Провайдеры ---
            item { SectionTitle("Провайдеры") }
            items(settings.providers.sortedBy { it.order }, key = { it.id }) { p ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "${p.icon} ${p.name}".trim(),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(p.baseUrl, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching { LlmClient(p.baseUrl, vm.getApiKey(p.id), p.timeoutSec.toLong()).listModelsDetailed() }
                                        .onSuccess { list ->
                                            status = "Загружено моделей: ${list.size}"
                                            vm.saveModels(list.map { it.copy(providerId = p.id) })
                                        }
                                        .onFailure { status = "Ошибка: ${it.message}" }
                                }
                            }) { Text("Загрузить модели") }
                            TextButton(onClick = { vm.setDefault(p.id, settings.defaultModelId) }) {
                                Text(if (settings.defaultProviderId == p.id) "★ По умолчанию" else "Сделать основным")
                            }
                            TextButton(onClick = { editingProviderId = p.id }) { Text("⚙") }
                            TextButton(onClick = { vm.removeProvider(p.id) }) { Text("Удалить") }
                        }
                        Row {
                            TextButton(onClick = { vm.moveProvider(p.id, up = true) }) { Text("↑ выше") }
                            TextButton(onClick = { vm.moveProvider(p.id, up = false) }) { Text("↓ ниже") }
                            Text("приоритет: ${p.order}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }

            // --- Модели: поиск + фильтры ---
            if (allModels.isNotEmpty()) {
                item {
                    SectionTitle("Модели (${allModels.size})")
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Поиск модели…") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Row(Modifier.padding(vertical = 8.dp)) {
                        FilterChip(
                            selected = categoryFilter == null,
                            onClick = { categoryFilter = null },
                            label = { Text("Все") },
                        )
                        ModelCategory.values().forEach { cat ->
                            FilterChip(
                                selected = categoryFilter == cat,
                                onClick = { categoryFilter = if (categoryFilter == cat) null else cat },
                                label = { Text(categoryLabel(cat)) },
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                    Text(
                        "Показано: ${filteredModels.size}. Тап — выбрать; ⚙ — настроить.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(filteredModels, key = { it.id }) { m ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    ) {
                        TextButton(
                            onClick = {
                                vm.setDefault(activeProvider!!.id, m.id)
                                status = "Основная модель: ${m.displayName}"
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                buildString {
                                    if (m.id == settings.defaultModelId) append("★ ")
                                    append(ru.lumen.aigent.ui.components.modelLabel(m))
                                },
                                maxLines = 1,
                            )
                        }
                        TextButton(onClick = { editingModelId = m.id }) { Text("⚙") }
                    }
                }
            } else {
                item {
                    Text(
                        "Модели не загружены. Нажмите «Загрузить модели» у провайдера.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // --- Добавление провайдера ---
            item { SectionTitle("Добавить провайдера") }
            item {
                Column {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text("Название") }, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.padding(vertical = 8.dp)) {
                        FilterChip(
                            selected = kind == ProviderKind.ROUTER_AI,
                            onClick = { kind = ProviderKind.ROUTER_AI },
                            label = { Text("RouterAI") },
                        )
                        FilterChip(
                            selected = kind == ProviderKind.OPENAI_COMPATIBLE,
                            onClick = { kind = ProviderKind.OPENAI_COMPATIBLE },
                            label = { Text("OpenAI-совместимый") },
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    OutlinedTextField(
                        value = baseUrl, onValueChange = { baseUrl = it },
                        label = { Text("Base URL (пусто = по умолчанию)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey, onValueChange = { apiKey = it },
                        label = { Text("API-ключ") }, modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (name.isNotBlank()) {
                                vm.addProvider(name, kind, baseUrl, apiKey)
                                name = ""; baseUrl = ""; apiKey = ""
                                status = "Провайдер добавлен"
                            }
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("Добавить") }
                    if (status.isNotEmpty()) {
                        Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }

    // Диалог настройки модели
    editingModelId?.let { mid ->
        allModels.firstOrNull { it.id == mid }?.let { model ->
            ModelEditDialog(
                model = model,
                onSave = { updated ->
                    vm.updateModelInfo(updated)
                    editingModelId = null
                },
                onDismiss = { editingModelId = null },
            )
        }
    }

    // Диалог настройки провайдера
    editingProviderId?.let { pid ->
        settings.providers.firstOrNull { it.id == pid }?.let { p ->
            ProviderEditDialog(
                provider = p,
                onSave = { updated ->
                    vm.updateProvider(updated)
                    editingProviderId = null
                },
                onDismiss = { editingProviderId = null },
            )
        }
    }
}

/**
 * Диалог настройки провайдера: название, emoji-иконка, base URL, таймаут.
 */
@Composable
private fun ProviderEditDialog(
    provider: ru.lumen.aigent.domain.model.Provider,
    onSave: (ru.lumen.aigent.domain.model.Provider) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(provider.name) }
    var icon by remember { mutableStateOf(provider.icon) }
    var baseUrl by remember { mutableStateOf(provider.baseUrl) }
    var timeout by remember { mutableStateOf(provider.timeoutSec.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("⚙ ${provider.name}") },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Название") }, singleLine = true,
                )
                OutlinedTextField(
                    value = icon, onValueChange = { icon = it },
                    label = { Text("Иконка (emoji)") }, singleLine = true,
                )
                OutlinedTextField(
                    value = baseUrl, onValueChange = { baseUrl = it },
                    label = { Text("Base URL") }, singleLine = true,
                )
                OutlinedTextField(
                    value = timeout, onValueChange = { timeout = it },
                    label = { Text("Таймаут ответа, сек") }, singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    provider.copy(
                        name = name.ifBlank { provider.name },
                        icon = icon,
                        baseUrl = baseUrl.ifBlank { provider.baseUrl },
                        timeoutSec = timeout.toIntOrNull()?.takeIf { it in 10..3600 } ?: provider.timeoutSec,
                    )
                )
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}
