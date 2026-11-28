package ru.lumen.aigent.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import ru.lumen.aigent.domain.model.ModelCategory
import ru.lumen.aigent.domain.model.ModelInfo

/** Метка модели для списков: бейдж + имя + FREE/цена (вход→выход ₽/1М). */
fun modelLabel(m: ModelInfo): String = buildString {
    if (m.badge.isNotBlank()) append("${m.badge} ")
    append(m.displayName)
    if (m.isFree) append(" · FREE")
    when {
        m.priceInPerMillion != null && m.pricePerMillion != null ->
            append(" · ₽${fmt(m.priceInPerMillion)}→${fmt(m.pricePerMillion)}/М")
        m.pricePerMillion != null -> append(" · ₽${fmt(m.pricePerMillion)}/М")
    }
}

private fun fmt(v: Double): String =
    if (v >= 100) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)

/**
 * Диалог выбора модели с поиском — на сотни моделей.
 */
@Composable
fun ModelPickerDialog(
    models: List<ModelInfo>,
    selectedId: String?,
    onSelect: (ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, models) {
        if (query.isBlank()) models
        else models.filter {
            it.displayName.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (query.isBlank()) "Модели (${models.size})" else "Найдено: ${filtered.size}") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Поиск…") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp),
                ) {
                    if (filtered.isEmpty()) {
                        item { Text("Ничего не найдено", style = MaterialTheme.typography.bodySmall) }
                    }
                    items(filtered) { m ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(m) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(
                                (if (m.id == selectedId) "★ " else "") + modelLabel(m),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

/**
 * Диалог настройки модели: пиктограмма, цена, «бесплатная», категория.
 */
@Composable
fun ModelEditDialog(
    model: ModelInfo,
    onSave: (ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var badge by remember { mutableStateOf(model.badge) }
    var price by remember { mutableStateOf(model.pricePerMillion?.toString() ?: "") }
    var free by remember { mutableStateOf(model.isFree) }
    var category by remember { mutableStateOf(model.category) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(model.displayName, maxLines = 2) },
        text = {
            Column {
                OutlinedTextField(
                    value = badge,
                    onValueChange = { badge = it },
                    label = { Text("Пиктограмма (emoji)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("Цена ₽/1М токенов (пусто — скрыть)") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    Text("Бесплатная", modifier = Modifier.weight(1f))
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
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    model.copy(
                        badge = badge,
                        pricePerMillion = price.toDoubleOrNull(),
                        isFree = free,
                        category = category,
                    )
                )
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

fun categoryLabel(c: ModelCategory): String = when (c) {
    ModelCategory.TEXT -> "текст"
    ModelCategory.IMAGE -> "изобр."
    ModelCategory.VIDEO -> "видео"
    ModelCategory.SPEECH -> "речь"
}
