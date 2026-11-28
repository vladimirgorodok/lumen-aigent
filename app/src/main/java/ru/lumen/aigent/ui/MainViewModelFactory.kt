package ru.lumen.aigent.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import ru.lumen.aigent.data.settings.SettingsRepository
import ru.lumen.aigent.data.skills.SkillRepository

class MainViewModelFactory(
    private val settingsRepo: SettingsRepository,
    private val skillsRepo: SkillRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        MainViewModel(settingsRepo, skillsRepo) as T
}
