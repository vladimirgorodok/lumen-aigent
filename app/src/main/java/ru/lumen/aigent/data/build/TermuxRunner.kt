package ru.lumen.aigent.data.build

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Локальная сборка через Termux.
 *
 * Android с 10-й версии запрещает запуск бинарников из data-каталога приложения,
 * поэтому SDK/gradle/aapt2 нельзя исполнять внутри Lumen. Termux — единственная
 * разрешённая среда, где это работает. Схема:
 *   1) Lumen генерирует проект и упаковывает его в ZIP в общую папку (Downloads).
 *   2) В Termux уходит команда (RUN_COMMAND) на bootstrap-скрипт, который
 *      скачивает cmdline-tools с dl.google.com, ставит build-tools/platforms/tools,
 *      распаковывает проект и запускает Gradle.
 *   3) Готовый APK Termux кладёт обратно в Downloads; Lumen может его установить.
 */
object TermuxRunner {

    const val RUN_COMMAND_ACTION = "com.termux.RUN_COMMAND"
    const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"

    // Extras API Termux: https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent
    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"

    /** Установлен ли Termux. */
    fun isInstalled(context: Context, pkg: String = "com.termux"): Boolean =
        try {
            context.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    /** Есть ли у нас разрешение Termux на внешние команды (не обязательно, но помогает). */
    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /**
     * Пишет ZIP проекта в общую папку Downloads (MediaStore) и возвращает (uri, имя).
     * На Android 11+ это единственный путь без SAF, доступный и нам, и Termux.
     */
    fun exportZipToDownloads(context: Context, projectName: String, files: Map<String, String>): Uri {
        val fileName = "$projectName.zip"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/zip")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/LumenBuilds")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Не удалось создать файл в Downloads")
        resolver.openOutputStream(uri)?.use { out ->
            ZipOutputStream(out).use { zip ->
                files.forEach { (path, content) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Не удалось записать ZIP")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri
    }

    /**
     * Отправляет в Termux команду запустить bootstrap-скрипт.
     * Скрипт лежит в общей папке, доступной Termux.
     *
     * @return null при успехе, иначе текст ошибки для пользователя.
     */
    fun launchBootstrap(
        context: Context,
        termuxPackage: String,
        scriptPathInTermux: String,
        workDir: String = "/sdcard/Download/LumenBuilds",
    ): String? {
        if (!isInstalled(context, termuxPackage)) {
            return "Termux ($termuxPackage) не установлен"
        }
        val intent = Intent().apply {
            setClassName(termuxPackage, "com.termux.app.RunCommandService")
            action = RUN_COMMAND_ACTION
            putExtra(EXTRA_PATH, "/data/data/$termuxPackage/files/usr/bin/bash")
            putExtra(EXTRA_ARGUMENTS, arrayOf(scriptPathInTermux))
            putExtra(EXTRA_WORKDIR, workDir)
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, "0")
        }
        return try {
            context.startService(intent)
            null
        } catch (e: Exception) {
            "Не удалось запустить Termux: ${e.message}. Разрешите Termux «выполнение внешних команд» " +
                "(allow-external-apps=true в ~/.termux/termux.properties)."
        }
    }

    /**
     * Содержимое bootstrap-скрипта для Termux: скачивает SDK и собирает проект.
     * Все URL — официальные: dl.google.com (SDK) и services.gradle.org (Gradle).
     */
    fun bootstrapScript(
        projectName: String,
        zipPathInTermux: String,
        compileSdk: Int,
        buildTools: String,
    ): String = buildString {
        appendLine("#!/data/data/com.termux/files/usr/bin/bash")
        appendLine("set -e")
        appendLine("# --- Lumen AIgent: локальная сборка Android APK в Termux ---")
        appendLine("export PREFIX=/data/data/com.termux/files/usr")
        appendLine("export HOME=/data/data/com.termux/files/home")
        appendLine("export ANDROID_HOME=\$HOME/android-sdk")
        appendLine("export PATH=\$PATH:\$ANDROID_HOME/cmdline-tools/latest/bin:\$ANDROID_HOME/platform-tools")
        appendLine("export JAVA_HOME=\${JAVA_HOME:-\$PREFIX/opt/openjdk-17}")
        appendLine("mkdir -p \"\$ANDROID_HOME\"")
        appendLine("cd \"\$HOME\"")
        appendLine()
        appendLine("# 1) Java (если не установлена)")
        appendLine("if [ ! -d \"\$JAVA_HOME\" ]; then")
        appendLine("  pkg install -y openjdk-17 || true")
        appendLine("fi")
        appendLine()
        appendLine("# 2) Command-line tools (скачиваем с dl.google.com)")
        appendLine("if [ ! -d \"\$ANDROID_HOME/cmdline-tools/latest\" ]; then")
        appendLine("  echo 'Скачиваю Android command-line tools…'")
        appendLine("  curl -fLo cmdline-tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip")
        appendLine("  mkdir -p \"\$ANDROID_HOME/cmdline-tools\"")
        appendLine("  unzip -q cmdline-tools.zip -d \"\$ANDROID_HOME/cmdline-tools\"")
        appendLine("  if [ -d \"\$ANDROID_HOME/cmdline-tools/cmdline-tools\" ]; then")
        appendLine("    mv \"\$ANDROID_HOME/cmdline-tools/cmdline-tools\" \"\$ANDROID_HOME/cmdline-tools/latest\"")
        appendLine("  fi")
        appendLine("  rm -f cmdline-tools.zip")
        appendLine("fi")
        appendLine()
        appendLine("# 3) Пакеты SDK")
        appendLine("SDKM=\"\$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager\"")
        appendLine("yes | \"\$SDKM\" --licenses > /dev/null 2>&1 || true")
        appendLine("echo 'Ставлю platform-tools, build-tools;${buildTools}, platforms;android-${compileSdk}…'")
        appendLine("\"\$SDKM\" \"platform-tools\" \"build-tools;${buildTools}\" \"platforms;android-${compileSdk}\"")
        appendLine()
        appendLine("# 4) Распаковываем проект из общей папки")
        appendLine("WORK=\"\$HOME/lumen-builds/${projectName}\"")
        appendLine("rm -rf \"\$WORK\"; mkdir -p \"\$WORK\"")
        appendLine("unzip -q -o \"${zipPathInTermux}\" -d \"\$WORK\"")
        appendLine("cd \"\$WORK\"")
        appendLine()
        appendLine("# 5) Gradle (скачиваем дистрибутив с services.gradle.org)")
        appendLine("GRADLE_VER=8.7")
        appendLine("GRADLE_BIN=\"\$HOME/gradle-\$GRADLE_VER/bin/gradle\"")
        appendLine("if [ ! -x \"\$GRADLE_BIN\" ]; then")
        appendLine("  echo 'Скачиваю Gradle \$GRADLE_VER…'")
        appendLine("  curl -fLo gradle.zip https://services.gradle.org/distributions/gradle-\$GRADLE_VER-bin.zip")
        appendLine("  unzip -q gradle.zip -d \"\$HOME\"")
        appendLine("  rm -f gradle.zip")
        appendLine("fi")
        appendLine()
        appendLine("# 6) Сборка")
        appendLine("\"\$GRADLE_BIN\" assembleDebug --no-daemon")
        appendLine()
        appendLine("# 7) Кладём APK обратно в Downloads")
        appendLine("APK=\$(find app/build/outputs/apk -name '*.apk' | head -1)")
        appendLine("cp \"\$APK\" /sdcard/Download/LumenBuilds/${projectName}-debug.apk")
        appendLine("echo \"ГОТОВО: /sdcard/Download/LumenBuilds/${projectName}-debug.apk\"")
    }

    /** Куда кладём скрипт (в общей папке, чтобы Termux его видел). */
    fun scriptFileName(projectName: String) = "build-$projectName.sh"
}
