package com.example.ui.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min

/**
 * Picks high-contrast foreground color (#FFFFFF or #10002B) using WCAG 2.1 relative luminance.
 */
fun bestOnColor(
    background: Color,
    lightText: Color = Color.White,
    darkText: Color = Color(0xFF10002B),
): Color {
    val bgLum = background.luminance()
    val lightRatio = contrastRatio(bgLum, lightText.luminance())
    val darkRatio = contrastRatio(bgLum, darkText.luminance())
    return if (lightRatio >= darkRatio) lightText else darkText
}

fun contrastRatio(l1: Float, l2: Float): Float {
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}
