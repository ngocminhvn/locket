package com.locket.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.locket.app.R

// Nunito is bundled locally (SIL OFL 1.1); minSdk 26 supports variable fonts.
@OptIn(ExperimentalTextApi::class)
private val NunitoFamily = FontFamily(
    (200..900 step 100).map { weight ->
        Font(
            resId = R.font.nunito_variable,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight))
        )
    }
)

@OptIn(ExperimentalTextApi::class)
private val InterFamily = FontFamily(
    (100..900 step 100).map { weight ->
        Font(R.font.inter_variable, weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    }
)

private val SunghyunFamily = FontFamily(
    Font(R.font.sunghyun_regular, FontWeight.Normal),
    Font(R.font.sunghyun_medium, FontWeight.Medium),
    Font(R.font.sunghyun_semibold, FontWeight.SemiBold),
    Font(R.font.sunghyun_bold, FontWeight.Bold)
)

internal fun fontFamilyFor(style: FontStyle): FontFamily = when (style) {
    FontStyle.ANDROID -> FontFamily.SansSerif
    FontStyle.IOS -> SunghyunFamily
    FontStyle.INTER -> InterFamily
    FontStyle.NUNITO -> NunitoFamily
}

internal val LocalLocketFontStyle = staticCompositionLocalOf { FontStyle.NUNITO }
internal val LocketFontFamily: FontFamily
    @Composable get() = fontFamilyFor(LocalLocketFontStyle.current)

private val DefaultTypography = Typography()

internal fun locketTypography(family: FontFamily) = DefaultTypography.run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        displayMedium = displayMedium.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        displaySmall = displaySmall.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        headlineLarge = headlineLarge.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        headlineMedium = headlineMedium.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontFamily = family, fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = family, fontWeight = FontWeight.Medium),
        bodyMedium = bodyMedium.copy(fontFamily = family, fontWeight = FontWeight.Medium),
        bodySmall = bodySmall.copy(fontFamily = family, fontWeight = FontWeight.Medium),
        labelLarge = labelLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
        labelSmall = labelSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold)
    )
}
