package com.aistudio.snoredetector.afkwd.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.sp

/**
 * A word that is wider than its whole line gets a hyphen where the language allows one, instead of
 * being cut at any letter. That happens with long words in the largest fonts on small screens.
 */
private fun TextStyle.hyphenated() = copy(hyphens = Hyphens.Auto)

val Typography: Typography = Typography().run {
    copy(
        titleLarge = titleLarge.hyphenated(),
        titleMedium = titleMedium.hyphenated(),
        bodyLarge = TextStyle(
            fontFamily = FontFamily.Default,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.5.sp
        ).hyphenated(),
        bodyMedium = bodyMedium.hyphenated(),
        bodySmall = bodySmall.hyphenated(),
        headlineSmall = headlineSmall.hyphenated(), // dialog titles
        labelLarge = labelLarge.hyphenated() // buttons and chips
    )
}
