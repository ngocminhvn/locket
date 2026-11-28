package com.locket.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.locket.app.model.Moment
import com.locket.app.model.CaptionOverlays
import com.locket.app.model.CaptionSymbol
import com.locket.app.model.captionSymbol
import kotlin.math.cos
import kotlin.math.sin

internal object WidgetCaptionRenderer {
    fun render(context: Context, moment: Moment, maxWidth: Float, widgetScale: Float): Bitmap? {
        val data = moment.overlay
        val type = data?.kind.orEmpty()
        val rating = data?.rating ?: 0f
        val review = type == "review" && rating > 0f
        val comment = data?.comment.orEmpty()
        val symbol = data?.iconData.orEmpty()
        val prefix = when (captionSymbol(type, data?.iconKind.orEmpty(), symbol)) {
            CaptionSymbol.LOCATION -> "📍"
            CaptionSymbol.CLOCK -> "◷"
            CaptionSymbol.FLAME -> "🔥"
            CaptionSymbol.SUN -> "☀"
            CaptionSymbol.MOON -> "☾"
            CaptionSymbol.PARTLY_CLOUDY -> "🌤"
            CaptionSymbol.SNOW -> "❄"
            CaptionSymbol.RAIN -> "☂"
            CaptionSymbol.THUNDER -> "⛈"
            CaptionSymbol.CLOUD -> "☁"
            CaptionSymbol.WIND -> "💨"
            CaptionSymbol.FOG -> "🌫"
            CaptionSymbol.SLEET -> "🌨"
            null -> if (data?.iconKind == "emoji") symbol else ""
        }
        val label = if (review) comment else listOf(prefix, data?.text.orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { CaptionOverlays.label(moment) }
        if (!review && label.isBlank()) return null
        val scale = context.resources.displayMetrics.density * widgetScale
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            this.color = 0xFFFFFFFF.toInt()
        }
        val limit = (maxWidth / widgetScale).coerceAtLeast(12f)
        val clipped = TextUtils.ellipsize(label, paint, (limit - 16f).coerceAtLeast(1f), TextUtils.TruncateAt.END).toString()
        val width = (if (review) maxOf(100f, paint.measureText(clipped) + 16f) else paint.measureText(clipped) + 16f).coerceIn(12f, limit)
        val height = if (review && comment.isNotBlank()) 38f else 24f
        val bitmap = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
        bitmap.density = context.resources.displayMetrics.densityDpi
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (review) 0xB3000000.toInt() else 0x66000000.toInt()
            if (type == "weather" && data != null && data.colors.size >= 2) {
                shader = LinearGradient(0f, 0f, 0f, height, data.colors.toIntArray(), null, Shader.TileMode.CLAMP)
            } else if (type == "weather" && data != null && data.colors.isNotEmpty()) color = data.colors.first()
        }
        canvas.drawRoundRect(0f, 0f, width, height, height / 2f, height / 2f, bg)
        if (type == "weather" && data != null) {
            val save = canvas.save()
            val clip = Path().apply { addRoundRect(RectF(0f, 0f, width, height), height / 2f, height / 2f, Path.Direction.CW) }
            canvas.clipPath(clip)
            val cover = data.cloudCover ?: 0f
            if (cover > 0f) {
                val cloud = Paint(Paint.ANTI_ALIAS_FLAG)
                for (i in 0..3) {
                    val x = width * (0.16f + i * 0.25f)
                    val y = height * (0.8f + (i % 2) * 0.12f)
                    val radius = height * 0.65f
                    cloud.shader = RadialGradient(x, y, radius, ((cover * 0.24f * 255).toInt() shl 24) or 0xFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                    canvas.drawCircle(x, y, radius, cloud)
                }
            }
            if (data.snow) {
                val snow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt(); textSize = 6f }
                for (i in 0..5) canvas.drawText("❄", width * (i + 0.5f) / 6f, if (i % 2 == 0) 6f else height - 1f, snow)
            }
            canvas.restoreToCount(save)
        }
        paint.textAlign = Paint.Align.CENTER
        if (review) {
            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = 0xFFFFC107.toInt()
            }
            repeat(5) { i ->
                val spacing = minOf(26f * 24f / 36f, (width - 13.33f).coerceAtLeast(1f) / 5f)
                val radiusOuter = spacing * 0.37f
                val cx = width / 2f + (i - 2) * spacing
                val cy = if (comment.isBlank()) height / 2f else 12f
                val points = List(10) { j ->
                    val angle = -Math.PI / 2 + j * Math.PI / 5
                    val radius = radiusOuter * if (j % 2 == 0) 1f else 0.49f
                    android.graphics.PointF(cx + (cos(angle) * radius).toFloat(), cy + (sin(angle) * radius).toFloat())
                }
                val path = Path().apply {
                    points.forEachIndexed { j, point ->
                        val previous = points[(j + 9) % 10]
                        val next = points[(j + 1) % 10]
                        val beforeX = point.x + (previous.x - point.x) * 0.20f
                        val beforeY = point.y + (previous.y - point.y) * 0.20f
                        val afterX = point.x + (next.x - point.x) * 0.20f
                        val afterY = point.y + (next.y - point.y) * 0.20f
                        if (j == 0) moveTo(beforeX, beforeY) else lineTo(beforeX, beforeY)
                        quadTo(point.x, point.y, afterX, afterY)
                    }
                    close()
                }
                val filled = (rating - i).coerceIn(0f, 1f)
                starPaint.style = Paint.Style.FILL
                starPaint.alpha = 97
                canvas.drawPath(path, starPaint)
                starPaint.alpha = 255
                if (filled > 0f) {
                    val save = canvas.save()
                    canvas.clipRect(cx - radiusOuter, cy - radiusOuter, cx - radiusOuter + 2f * radiusOuter * filled, cy + radiusOuter)
                    starPaint.style = Paint.Style.FILL
                    canvas.drawPath(path, starPaint)
                    canvas.restoreToCount(save)
                }
            }
            if (comment.isNotBlank()) canvas.drawText(clipped, width / 2f, 28f, paint)
        } else {
            canvas.drawText(clipped, width / 2f, height / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
        }
        return bitmap
    }
}
