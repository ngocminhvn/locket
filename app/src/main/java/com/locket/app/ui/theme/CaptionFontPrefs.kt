package com.locket.app.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.locket.app.R

/** Local display preference only. The Locket wire schema has no verified font selector. */
internal enum class CaptionFontStyle(val label: String, val res: Int?, val size: Int, val weight: FontWeight) {
    DEFAULT("Theo giao diện", null, 17, FontWeight.Bold),
    MODAK("Modak", R.font.modak, 30, FontWeight.Normal),
    MARKER("Permanent Marker", R.font.permanent_marker, 20, FontWeight.Normal),
    DOTO("Doto Black", R.font.doto_variable, 24, FontWeight.Black)
}

internal val LocalCaptionFontStyle = staticCompositionLocalOf { CaptionFontStyle.DEFAULT }

@OptIn(ExperimentalTextApi::class)
private val DotoFamily = FontFamily(Font(R.font.doto_variable, weight = FontWeight.Black,
    variationSettings = FontVariation.Settings(FontVariation.weight(900))))

private val staticFamilies = CaptionFontStyle.entries.filter { it.res != null && it != CaptionFontStyle.DOTO }
    .associateWith { FontFamily(Font(checkNotNull(it.res))) }

@Composable
internal fun captionFontFamily(style: CaptionFontStyle): FontFamily = when (style) {
    CaptionFontStyle.DEFAULT -> LocketFontFamily
    CaptionFontStyle.DOTO -> DotoFamily
    else -> checkNotNull(staticFamilies[style])
}

internal object CaptionFontPrefs {
    private const val KEY = "decorative_caption_font"
    fun get(context: Context): CaptionFontStyle {
        val name = FontStylePrefs.prefs(context).getString(KEY, CaptionFontStyle.DEFAULT.name)
        return CaptionFontStyle.entries.firstOrNull { it.name == name } ?: CaptionFontStyle.DEFAULT
    }

    fun set(context: Context, style: CaptionFontStyle) {
        FontStylePrefs.prefs(context).edit().putString(KEY, style.name).apply()
    }

    fun typeface(context: Context, style: CaptionFontStyle): Typeface {
        val res = style.res ?: return FontStylePrefs.widgetTypeface(context, bold = true)
        val face = ResourcesCompat.getFont(context, res) ?: return FontStylePrefs.widgetTypeface(context, bold = true)
        return if (style == CaptionFontStyle.DOTO && Build.VERSION.SDK_INT >= 28) Typeface.create(face, 900, false) else face
    }
}
