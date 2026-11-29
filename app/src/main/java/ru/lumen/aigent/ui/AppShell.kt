package ru.lumen.aigent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Каркас как в OpenChamber: верхний бар (☰ + название чата), выезжающая
 * боковая панель сессий поверх контента, чат — остальная площадь.
 */
@Composable
fun AppShell(
    vm: MainViewModel,
    onOpenSettings: () -> Unit,
    onOpenProviders: () -> Unit,
    content: @Composable () -> Unit,
) {
    val conversations by vm.conversations.collectAsState()
    val currentTitle by vm.currentTitle.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var drawerOpen by remember { mutableStateOf(false) }

    val filtered = conversations.filter {
        searchQuery.isBlank() || it.title.contains(searchQuery, ignoreCase = true)
    }

    Box(Modifier.fillMaxSize()) {
        // ─── Основная область ───
        Column(Modifier.fillMaxSize()) {
            // Верхний бар
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                IconButton(onClick = { drawerOpen = true }) {
                    Icon(Icons.Default.Menu, contentDescription = "Сессии")
                }
                Text(
                    text = currentTitle,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                IconButton(onClick = onOpenProviders) {
                    Icon(Icons.Default.Extension, contentDescription = "Провайдеры")
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "Настройки")
                }
            }

            // Чат
            Box(Modifier.weight(1f)) { content() }
        }

        // ─── Боковая панель поверх ───
        if (drawerOpen) {
            // затемнение
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
                    .clickable { drawerOpen = false },
            )
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Сессии", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.newConversation(); drawerOpen = false }) {
                        Icon(Icons.Default.Add, null)
                        Text("новый")
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Поисковые сессии") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                Spacer(Modifier.height(12.dp))

                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (filtered.isEmpty()) {
                        item { Text("Никаких чатов.", style = MaterialTheme.typography.bodySmall) }
                    }
                    items(filtered, key = { it.id }) { c ->
                        SwipeToDeleteRow(onDelete = { vm.deleteConversation(c.id) }) {
                            SessionRow(
                                title = c.title,
                                pinned = c.pinned,
                                onClick = { vm.openConversation(c.id); drawerOpen = false },
                                onTogglePin = { vm.togglePinned(c.id, !c.pinned) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteRow(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { v ->
            if (v == SwipeToDismissBoxValue.EndToStart) { onDelete(); true } else false
        }
    )
    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.error, RoundedCornerShape(12.dp))
                    .padding(end = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) { Text("Удалить", color = MaterialTheme.colorScheme.onError) }
        },
        enableDismissFromStartToEnd = false,
        content = { content() },
    )
}

@Composable
private fun SessionRow(title: String, pinned: Boolean, onClick: () -> Unit, onTogglePin: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                (if (pinned) "📌 " else "") + title.ifBlank { "Новый чат" },
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
            )
            IconButton(onClick = onTogglePin) {
                Text(if (pinned) "📌" else "📍", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
