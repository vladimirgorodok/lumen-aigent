package ru.lumen.aigent.data.build

import kotlinx.serialization.Serializable

/** Где собирать APK. AUTO: Termux, если есть, иначе облако. */
@Serializable
enum class BuildMode { AUTO, TERMUX, CLOUD }

/** Настройки сборки APK агентом. */
@Serializable
data class BuildSettings(
    val mode: BuildMode = BuildMode.AUTO,
    /** Пакет Termux (обычно com.termux). */
    val termuxPackage: String = "com.termux",
    /** Репозиторий облачной сборки: "owner/repo" (пусто — использовать репо обновлений). */
    val githubRepo: String = "",
    /** Имя workflow-файла для облачной сборки. */
    val githubWorkflow: String = "build-apk.yml",
    /** Ветка облачной сборки. */
    val githubRef: String = "main",
    /** compileSdk/targetSdk для генерируемых проектов. */
    val compileSdk: Int = 34,
    /** Версия build-tools (для sdkmanager). */
    val buildToolsVersion: String = "34.0.0",
    /** Устанавливать собранный APK автоматически. */
    val autoInstall: Boolean = true,
)
