package ru.lumen.aigent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import ru.lumen.aigent.data.db.AppDatabase
import ru.lumen.aigent.data.settings.SettingsRepository
import ru.lumen.aigent.data.skills.SkillRepository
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
            val vm: MainViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
                factory = MainViewModel.Factory(settingsRepo, skillsRepo, db, applicationContext)
            )
            val settings by vm.settings.collectAsState()
            LumenTheme(themeMode = settings.themeMode) {
                AppRoot(vm)
            }
        }
    }
}

@Composable
fun AppRoot(vm: MainViewModel) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentRoute == "chat",
                    onClick = { nav.navigate("chat") { launchSingleTop = true } },
                    icon = { Icon(Icons.Default.Chat, null) },
                    label = { Text("Чат") },
                )
                NavigationBarItem(
                    selected = currentRoute == "providers",
                    onClick = { nav.navigate("providers") { launchSingleTop = true } },
                    icon = { Icon(Icons.Default.Extension, null) },
                    label = { Text("Провайдеры") },
                )
                NavigationBarItem(
                    selected = currentRoute == "settings",
                    onClick = { nav.navigate("settings") { launchSingleTop = true } },
                    icon = { Icon(Icons.Default.Settings, null) },
                    label = { Text("Настройки") },
                )
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "chat",
            modifier = Modifier.padding(padding),
        ) {
            composable("chat") { ChatScreen(vm) }
            composable("providers") { ProvidersScreen(vm) }
            composable("settings") { SettingsScreen(vm) }
        }
    }
}
