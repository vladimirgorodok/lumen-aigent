package ru.lumen.aigent.data.build

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.lumen.aigent.data.settings.SettingsRepository
import java.io.File

/** Результат запуска сборки: что сделано и где искать APK. */
data class BuildResult(
    val ok: Boolean,
    val engine: String,      // "Termux" | "Cloud" | "нет"
    val message: String,
    /** Куда положен готовый APK (Termux) или ссылка (облако). */
    val apkLocation: String = "",
    /** Проект (файлы) — чтобы UI показал/сохранил. */
    val projectFiles: Map<String, String> = emptyMap(),
    val projectName: String = "",
)

/**
 * Оркестратор: генерирует проект и запускает сборку тем движком,
 * который доступен. AUTO: Termux, если установлен, иначе облако.
 */
class BuildService(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
) {

    /** Доступен ли Termux. */
    fun termuxAvailable(pkg: String): Boolean = TermuxRunner.isInstalled(context, pkg)

    /**
     * Главная точка входа: собрать APK по спецификации.
     */
    suspend fun build(spec: ProjectGenerator.Spec): BuildResult = withContext(Dispatchers.IO) {
        val bs: BuildSettings = settingsRepo.settings.value.build
        val projectName = ProjectGenerator.projectDirName(spec.appName)
        val files = ProjectGenerator.files(
            ProjectGenerator.Spec(
                appName = spec.appName,
                packageName = spec.packageName,
                title = spec.title,
                subtitle = spec.subtitle,
                counter = spec.counter,
                compileSdk = bs.compileSdk,
                minSdk = spec.minSdk,
                targetSdk = bs.compileSdk,
            )
        )
        val engine = when (bs.mode) {
            BuildMode.TERMUX -> "Termux"
            BuildMode.CLOUD -> "Cloud"
            BuildMode.AUTO -> if (termuxAvailable(bs.termuxPackage)) "Termux" else "Cloud"
        }
        when (engine) {
            "Termux" -> buildWithTermux(bs, projectName, files)
            else -> buildWithCloud(bs, projectName, files, spec)
        }
    }

    // ---------------- Termux ----------------

    private fun buildWithTermux(
        bs: BuildSettings,
        projectName: String,
        files: Map<String, String>,
    ): BuildResult {
        if (!termuxAvailable(bs.termuxPackage)) {
            return BuildResult(false, "Termux", "Termux (${bs.termuxPackage}) не установлен.", projectFiles = files, projectName = projectName)
        }
        // 1) ZIP проекта в Downloads
        val zipUri = TermuxRunner.exportZipToDownloads(context, projectName, files)
        val zipShared = "/sdcard/Download/LumenBuilds/$projectName.zip"

        // 2) bootstrap-скрипт рядом
        val script = TermuxRunner.bootstrapScript(projectName, zipShared, bs.compileSdk, bs.buildToolsVersion)
        val scriptUri = writeTextToDownloads(TermuxRunner.scriptFileName(projectName), script, "text/x-shellscript")
        val scriptShared = "/sdcard/Download/LumenBuilds/${TermuxRunner.scriptFileName(projectName)}"

        // 3) команда в Termux
        val err = TermuxRunner.launchBootstrap(context, bs.termuxPackage, scriptShared)
        return if (err == null) {
            BuildResult(
                ok = true,
                engine = "Termux",
                message = "Сборка запущена в Termux. Он скачает Android SDK (cmdline-tools с dl.google.com, " +
                    "build-tools;${bs.buildToolsVersion}, platforms;android-${bs.compileSdk}) и соберёт APK.\n" +
                    "Готовый файл появится: Download/LumenBuilds/$projectName-debug.apk",
                apkLocation = "Download/LumenBuilds/$projectName-debug.apk",
                projectFiles = files,
                projectName = projectName,
            )
        } else {
            BuildResult(false, "Termux", err, projectFiles = files, projectName = projectName)
        }
    }

    private fun writeTextToDownloads(name: String, content: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/LumenBuilds")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Не удалось записать $name")
        resolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }

    // ---------------- Cloud ----------------

    private suspend fun buildWithCloud(
        bs: BuildSettings,
        projectName: String,
        files: Map<String, String>,
        spec: ProjectGenerator.Spec,
    ): BuildResult {
        val token = settingsRepo.getApiKey("github")
        if (token.isBlank()) {
            return BuildResult(
                false, "Cloud",
                "Нет GitHub-токена для облачной сборки. Добавьте его в настройках (ключ «github») " +
                    "или установите Termux для локальной сборки.",
                projectFiles = files, projectName = projectName,
            )
        }
        val owner = runCatching { CloudBuilder(token).whoami() }.getOrElse {
            return BuildResult(false, "Cloud", "GitHub-токен недействителен: ${it.message}", projectFiles = files, projectName = projectName)
        }
        val repoName = bs.githubRepo.substringAfterLast('/').ifBlank { "lumen-apk-builder" }
        val repo = if (bs.githubRepo.contains('/')) bs.githubRepo else "$owner/$repoName"

        val cb = CloudBuilder(token)
        cb.ensureRepo(owner, repoName)
        // Workflow + .gitignore в корень репозитория
        val fullFiles = files + mapOf(
            ".github/workflows/${bs.githubWorkflow}" to CloudBuilder.workflowYaml,
            ".gitignore" to "build/\n.gradle/\n",
        )
        cb.commitProject(repo, bs.githubRef, fullFiles, "Сборка APK: $projectName")
        cb.dispatch(repo, bs.githubWorkflow, bs.githubRef)
        return BuildResult(
            ok = true,
            engine = "Cloud",
            message = "Сборка запущена в GitHub Actions (репозиторий $repo). " +
                "CI на раннере сам скачает Android SDK и соберёт APK. " +
                "Готовый артефакт: https://github.com/$repo/actions",
            apkLocation = "https://github.com/$repo/actions",
            projectFiles = files,
            projectName = projectName,
        )
    }

    /** Сохраняет проект в filesDir (для просмотра/ручной сборки). */
    fun saveProjectLocally(projectName: String, files: Map<String, String>): File {
        val dir = File(context.filesDir, "projects/$projectName").apply { mkdirs() }
        files.forEach { (path, content) ->
            File(dir, path).apply { parentFile?.mkdirs() }.writeText(content)
        }
        return dir
    }
}
