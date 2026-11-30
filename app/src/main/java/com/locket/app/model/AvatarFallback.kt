package com.locket.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.text.Normalizer

/** One visual fallback for Compose and RemoteViews. No I/O or synthetic URL. */
internal object AvatarFallback {
    private val wordPattern = Regex("[\\p{L}\\p{M}\\u200C\\u200D]+")
    private val graphemePattern = Regex("\\X")
    private val letterPattern = Regex("\\p{L}")

    // Count user-visible Unicode grapheme clusters, not UTF-16 code units.
    // Preserve original case, script, combining marks and joiners.
    fun initials(name: String): String {
        val normalized = Normalizer.normalize(name, Normalizer.Form.NFC)
        val words = wordPattern.findAll(normalized)
            .map { word -> graphemePattern.findAll(word.value)
                .map { it.value }.filter { letterPattern.containsMatchIn(it) }
                .take(2).toList() }
            .filter { it.isNotEmpty() }.take(2).toList()
        return when {
            words.size >= 2 -> words.joinToString("") { it.first() }
            words.size == 1 -> words.first().take(2).joinToString("")
            else -> "?"
        }
    }

    fun bitmap(name: String, size: Int = 192, widget: Boolean = false): Bitmap {
        val side = size.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = side / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (widget) Color.rgb(145, 145, 145) else Color.rgb(30, 30, 30)
        canvas.drawCircle(center, center, center, paint)
        paint.color = if (widget) Color.WHITE else Color.rgb(148, 148, 148)
        paint.typeface = Typeface.create("sans-serif-rounded", Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = side * 0.32f
        val letters = initials(name)
        val width = paint.measureText(letters)
        if (width > side * 0.65f) paint.textSize *= side * 0.65f / width
        val metrics = paint.fontMetrics
        canvas.drawText(letters, center, center - (metrics.ascent + metrics.descent) / 2f, paint)
        return bitmap
    }
}
