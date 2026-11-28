package ru.lumen.aigent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.lumen.aigent.data.db.AppDatabase
import ru.lumen.aigent.data.settings.SettingsRepository
import ru.lumen.aigent.data.skills.SkillRepository
import ru.lumen.aigent.ui.AppShell
import ru.lumen.aigent.ui.MainViewModel
import ru.lumen.aigent.ui.chat.ChatScreen
import ru.lumen.aigent.ui.providers.ProvidersScreen
import ru.lumen.aigent.ui.settings.SettingsScreen
import ru.lumen.aigent.ui.theme.LumenTheme

class MainActivity : ComponentActivity() {

    private val settingsRepo by lazy { SettingsRepository(this) }
    private val skillsRepo by lazy { SkillRepository(this) }
    private val db by lazy { AppDatabase.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: MainViewModel = viewModel(
                factory = MainViewModel.Factory(settingsRepo, skillsRepo, db, applicationContext)
            )
            val settings by vm.settings.collectAsState()
            LumenTheme(themeMode = settings.themeMode) {
                Surface(Modifier.fillMaxSize()) {
                    LumenApp(vm)
                }
            }
        }
    }
}

/** Экраны: чат (основной), провайдеры и настройки — поверх, как панели. */
@Composable
private fun LumenApp(vm: MainViewModel) {
    var overlay by remember { mutableStateOf<String?>(null) } // null | "providers" | "settings"

    when (overlay) {
        "providers" -> ProvidersScreen(vm, onBack = { overlay = null })
        "settings" -> SettingsScreen(vm, onBack = { overlay = null })
        else -> AppShell(
            vm = vm,
            onOpenSettings = { overlay = "settings" },
            onOpenProviders = { overlay = "providers" },
        ) {
            ChatScreen(vm, onOpenProviders = { overlay = "providers" })
        }
    }
}
