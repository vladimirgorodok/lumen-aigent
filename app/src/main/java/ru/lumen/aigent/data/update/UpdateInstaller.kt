package ru.lumen.aigent.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Скачивание APK обновления и открытие системного установщика.
 * Файл кладётся во внешний кэш (доступен через FileProvider).
 */
object UpdateInstaller {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * Скачивает APK по ссылке, возвращает File. Затем вызывающий
     * передаёт его в [install].
     */
    suspend fun download(context: Context, apkUrl: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.externalCacheDir ?: context.cacheDir, "updates").apply { mkdirs() }
        // Чистим старые загрузки
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "lumen-aigent-update.apk")
        val req = Request.Builder().url(apkUrl).build()
        http.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code}" }
            resp.body?.byteStream()?.use { input -> out.outputStream().use { input.copyTo(it) } }
                ?: throw IllegalStateException("Пустой ответ")
        }
        out
    }

    /** Открывает системный установщик для скачанного APK. */
    fun install(context: Context, apk: File) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
