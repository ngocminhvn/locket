package com.locket.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class DecorativeCaptionFontTest {
    @Test fun fixedPresetsHaveStableTypography() {
        assertEquals(CaptionFontStyle.GASOEK, decorativeCaptionFont("static_content", "Party Time!"))
        assertEquals(CaptionFontStyle.GASOEK, decorativeCaptionFont("static_content", "OOTD"))
        assertEquals(CaptionFontStyle.MODAK, decorativeCaptionFont("static_content", "Good morning"))
        assertEquals(CaptionFontStyle.DOTO, decorativeCaptionFont("static_content", "Goodnight"))
        assertEquals(CaptionFontStyle.MARKER, decorativeCaptionFont("static_content", "Miss you"))
        assertEquals(CaptionFontStyle.FIXED_NUNITO, decorativeCaptionFont("static_content", "Tiếng Việt"))
        assertEquals(CaptionFontStyle.DEFAULT, decorativeCaptionFont("standard", "Party Time!"))
    }
}
