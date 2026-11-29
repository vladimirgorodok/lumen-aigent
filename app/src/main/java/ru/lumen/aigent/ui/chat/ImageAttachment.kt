package ru.lumen.aigent.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Утилиты для вложений-картинок: чтение из Uri со сжатием до ~1280px, JPEG q80.
 * Уменьшает размер запроса к vision-моделям в разы.
 */
object ImageAttachment {

    /** Максимальная сторона после масштабирования. */
    private const val MAX_SIDE = 1280

    /** Качество JPEG (0–100). */
    private const val QUALITY = 80

    /**
     * Читает картинку из Uri, масштабирует и сжимает в JPEG,
     * возвращает data-URL (data:image/jpeg;base64,…) или null при ошибке.
     */
    fun toDataUrl(context: Context, uri: Uri): String? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return null

        // Определяем размеры без полной загрузки
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight)

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null

        // Дополнительно ограничиваем длинную сторону до MAX_SIDE
        val scaled = scaleDown(decoded)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()

        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        "data:image/jpeg;base64,$b64"
    }.getOrNull()

    /** Степень уменьшения при декодировании (степени двойки). */
    private fun computeSampleSize(w: Int, h: Int): Int {
        var sample = 1
        var maxSide = maxOf(w, h)
        while (maxSide / sample > MAX_SIDE * 2) sample *= 2
        return sample.coerceAtLeast(1)
    }

    /** Масштабирует bitmap так, чтобы длинная сторона была не больше MAX_SIDE. */
    private fun scaleDown(src: Bitmap): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= MAX_SIDE) return src
        val ratio = MAX_SIDE.toFloat() / maxSide
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}
