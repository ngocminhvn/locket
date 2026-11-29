package com.locket.app.ui.screens

internal enum class CaptionKind { TEXT, REVIEW, LOCATION, WEATHER, TIME, MUSIC, LINK, STREAK, PARTY, OOTD, MISS, MORNING, NIGHT, FEELING_CUTE, COFFEE_TIME, CINEMA_TIME, DATING_TIME, LOCKET_TIME, SHOPPING_TIME }

/* Selected decorative preset data adapted from locketlam, commit 1cc48f80.
 * https://github.com/leanhminh2104/locketlam/blob/1cc48f80a3ad59e1ecbecacbd5358af6f03b55b5/locketlam/caption_presets.json
 * MIT License
 * 
 * Copyright (c) 2026 LAMDev x DaLyMMO.com
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
internal data class DecorativePreset(val id: String, val text: String, val emoji: String, val colors: List<String>, val textColor: String) {
    val label: String get() = "$emoji $text"
}

internal val additionalDecorativePresets = linkedMapOf(
    CaptionKind.FEELING_CUTE to DecorativePreset("caption:feeling_cute", "Feeling Cute", "🌷", listOf("#F8BBD0", "#E91E63"), "#FFFFFFE5"),
    CaptionKind.COFFEE_TIME to DecorativePreset("caption:coffee_time", "Coffee Time!", "☕", listOf("#4E342E", "#8D6E63"), "#FFFFFFE6"),
    CaptionKind.CINEMA_TIME to DecorativePreset("caption:cinema_time", "Cinema Time!", "🎬", listOf("#1A237E", "#455A64"), "#FFFFFFE6"),
    CaptionKind.DATING_TIME to DecorativePreset("caption:dating_time", "Dating Time!", "💕", listOf("#E91E63", "#F44336"), "#FFFFFFE6"),
    CaptionKind.LOCKET_TIME to DecorativePreset("caption:locket_time", "Locket Time!", "📷", listOf("#ECEFF1", "#B3E5FC"), "#000000E6"),
    CaptionKind.SHOPPING_TIME to DecorativePreset("caption:shopping_time", "Shopping Time!", "🛍️", listOf("#B3E5FC", "#FFFFFF"), "#000000E6")
)

