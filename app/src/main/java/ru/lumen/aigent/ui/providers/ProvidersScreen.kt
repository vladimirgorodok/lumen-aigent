package ru.lumen.aigent.ui.providers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.lumen.aigent.data.provider.LlmClient
import ru.lumen.aigent.domain.model.ProviderKind
import ru.lumen.aigent.ui.MainViewModel

@Composable
fun ProvidersScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(ProviderKind.ROUTER_AI) }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
    ) {
        // --- Существующие провайдеры ---
        item { SectionTitle("Провайдеры") }
        items(settings.providers) { p ->
            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text(p.baseUrl, style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = {
                            scope.launch {
                                runCatching { LlmClient(p.baseUrl, vm.getApiKey(p.id)).listModels() }
                                    .onSuccess { list ->
                                        models = list
                                        status = "Загружено моделей: ${list.size}"
                                        // Сохраняем как текстовые модели этого провайдера
                                        vm.saveModels(
                                            list.map { id ->
                                                ru.lumen.aigent.domain.model.ModelInfo(
                                                    id = id,
                                                    providerId = p.id,
                                                    displayName = id.substringAfterLast('/'),
                                                )
                                            }
                                        )
                                    }
                                    .onFailure { status = "Ошибка: ${it.message}" }
                            }
                        }) { Text("Загрузить модели") }
                        TextButton(onClick = { vm.setDefault(p.id, settings.defaultModelId) }) {
                            Text(if (settings.defaultProviderId == p.id) "★ По умолчанию" else "Сделать основным")
                        }
                        TextButton(onClick = { vm.removeProvider(p.id) }) { Text("Удалить") }
                    }
                }
            }
        }
        if (models.isNotEmpty()) {
            item { SectionTitle("Модели (первые 20)") }
            items(models.take(20)) { m ->
                TextButton(onClick = {
                    vm.setDefault(settings.defaultProviderId, m)
                    status = "Выбрана модель: $m"
                }) { Text(if (m == settings.defaultModelId) "★ $m" else m) }
            }
        }

        // --- Добавление нового ---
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

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}
