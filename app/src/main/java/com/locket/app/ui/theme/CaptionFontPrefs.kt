package com.locket.app.ui.theme

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.res.ResourcesCompat
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.locket.app.R

/** Fixed local rendering policy. The Locket wire schema has no verified font selector. */
internal enum class CaptionFontStyle(val label: String, val res: Int?, val size: Int, val weight: FontWeight) {
    DEFAULT("Theo giao diện", null, 17, FontWeight.Bold),
    FIXED_NUNITO("Nunito", R.font.nunito_variable, 17, FontWeight.Bold),
    GASOEK("Gasoek One", R.font.gasoek_one, 24, FontWeight.Normal),
    MODAK("Modak", R.font.modak, 30, FontWeight.Normal),
    MARKER("Permanent Marker", R.font.permanent_marker, 20, FontWeight.Normal),
    DOTO("Doto Black", R.font.doto_variable, 24, FontWeight.Black)
}

/** Built-in presets have a stable style independent of the main UI font.
 * Unknown decorative captions retain the original Nunito look, including Vietnamese.
 * These are local visual assignments, not claims about the server's font mapping.
 */
internal fun decorativeCaptionFont(kind: String?, text: String): CaptionFontStyle {
    if (kind != "static_content") return CaptionFontStyle.DEFAULT
    return when (text.trim().lowercase(java.util.Locale.ROOT)) {
        "party time!", "ootd" -> CaptionFontStyle.GASOEK
        "good morning" -> CaptionFontStyle.MODAK
        "goodnight" -> CaptionFontStyle.DOTO
        "miss you" -> CaptionFontStyle.MARKER
        else -> CaptionFontStyle.FIXED_NUNITO
    }
}

@OptIn(ExperimentalTextApi::class)
private val DotoFamily = FontFamily(Font(R.font.doto_variable, weight = FontWeight.Black,
    variationSettings = FontVariation.Settings(FontVariation.weight(900))))

private val staticFamilies = CaptionFontStyle.entries.filter { it.res != null && it != CaptionFontStyle.DOTO && it != CaptionFontStyle.FIXED_NUNITO }
    .associateWith { FontFamily(Font(checkNotNull(it.res))) }

@Composable
internal fun captionFontFamily(style: CaptionFontStyle): FontFamily = when (style) {
    CaptionFontStyle.DEFAULT -> LocketFontFamily
    CaptionFontStyle.FIXED_NUNITO -> fontFamilyFor(FontStyle.NUNITO)
    CaptionFontStyle.DOTO -> DotoFamily
    else -> checkNotNull(staticFamilies[style])
}

internal object CaptionFonts {
    fun typeface(context: Context, style: CaptionFontStyle): Typeface {
        val res = style.res ?: return FontStylePrefs.widgetTypeface(context, bold = true)
        val face = ResourcesCompat.getFont(context, res) ?: return FontStylePrefs.widgetTypeface(context, bold = true)
        return when (style) {
            CaptionFontStyle.DOTO -> if (Build.VERSION.SDK_INT >= 28) Typeface.create(face, 900, false) else face
            CaptionFontStyle.FIXED_NUNITO -> if (Build.VERSION.SDK_INT >= 28) Typeface.create(face, 700, false)
                else Typeface.create(face, Typeface.BOLD)
            else -> face
        }
    }
}
