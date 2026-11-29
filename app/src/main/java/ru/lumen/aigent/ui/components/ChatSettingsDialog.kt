package ru.lumen.aigent.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ru.lumen.aigent.data.db.ConversationEntity
import ru.lumen.aigent.data.settings.AppSettings
import ru.lumen.aigent.domain.model.ModelInfo
import ru.lumen.aigent.domain.model.Provider

/**
 * Настройки отдельного чата: свой провайдер/модель, системный промпт,
 * temperature, max_tokens. Пустые поля = наследуют глобальные/модельные значения.
 */
@Composable
fun ChatSettingsDialog(
    conv: ConversationEntity,
    settings: AppSettings,
    onSave: (systemPrompt: String?, temperature: Double?, maxTokens: Int?, providerId: String, modelId: String) -> Unit,
    onReset: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var prompt by remember { mutableStateOf(conv.systemPrompt ?: "") }
    var temperature by remember { mutableStateOf(conv.temperature?.toString() ?: "") }
    var maxTokens by remember { mutableStateOf(conv.maxTokens?.toString() ?: "") }
    var providerId by remember { mutableStateOf(conv.providerId.ifBlank { settings.defaultProviderId }) }
    var modelId by remember { mutableStateOf(conv.modelId.ifBlank { settings.defaultModelId }) }

    val provider = settings.providers.firstOrNull { it.id == providerId }
    val models: List<ModelInfo> = settings.models.filter { it.providerId == providerId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🎛 Настройки чата") },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(max = 480.dp)
            ) {
                Text(
                    "Действуют только в этом диалоге. Пустые поля — наследуют глобальные.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("Провайдер", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                Row {
                    settings.providers.sortedBy { it.order }.forEach { p ->
                        FilterChip(
                            selected = providerId == p.id,
                            onClick = {
                                providerId = p.id
                                // при смене провайдера сбрасываем модель на его первую текстовую
                                modelId = settings.models.firstOrNull { it.providerId == p.id }?.id ?: ""
                            },
                            label = { Text("${p.icon} ${p.name}".trim()) },
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }

                Text("Модель", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                if (models.isEmpty()) {
                    Text(
                        "У провайдера нет загруженных моделей",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        (models.firstOrNull { it.id == modelId }?.let { modelLabel(it) } ?: "выберите ниже"),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                    models.take(12).forEach { m ->
                        FilterChip(
                            selected = modelId == m.id,
                            onClick = { modelId = m.id },
                            label = { Text(modelLabel(m), maxLines = 1) },
                            modifier = Modifier.padding(end = 6.dp, bottom = 4.dp),
                        )
                    }
                    if (models.size > 12) {
                        Text("…и ещё ${models.size - 12} — выберите основную на экране «Провайдеры»", style = MaterialTheme.typography.bodySmall)
                    }
                }

                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Системный промпт (пусто = глобальный)") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    minLines = 2,
                )
                OutlinedTextField(
                    value = temperature,
                    onValueChange = { temperature = it },
                    label = { Text("Temperature (пусто = из модели/глобальная)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = maxTokens,
                    onValueChange = { maxTokens = it },
                    label = { Text("Max tokens (пусто = из модели/глобальный)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    prompt.takeIf { it.isNotBlank() },
                    temperature.toDoubleOrNull(),
                    maxTokens.toIntOrNull()?.takeIf { it > 0 },
                    providerId,
                    modelId,
                )
            }) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) { Text("🧹 Очистить") }
                TextButton(onClick = onReset) { Text("Сбросить") }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}
