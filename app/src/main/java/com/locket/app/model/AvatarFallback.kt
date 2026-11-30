package com.locket.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.util.Locale

/** One visual fallback for Compose and RemoteViews. No I/O or synthetic URL. */
internal object AvatarFallback {
    fun initials(name: String): String = name.trim().split(Regex("\\s+"))
        .filter { it.isNotBlank() }.take(2)
        .joinToString("") { it.take(1).uppercase(Locale.ROOT) }.ifBlank { "?" }

    fun bitmap(name: String, size: Int = 192): Bitmap {
        val side = size.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val center = side / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.rgb(30, 30, 30)
        canvas.drawCircle(center, center, center, paint)
        paint.color = Color.rgb(7, 7, 7)
        canvas.drawCircle(center, center, side * 0.464f, paint)
        paint.color = Color.rgb(30, 30, 30)
        canvas.drawCircle(center, center, side * 0.43f, paint)
        paint.color = Color.rgb(148, 148, 148)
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
