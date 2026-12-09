package com.example.avsync

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils

/** كل ألوان الواجهة بتتحسب من لونين بس: الخلفية + لون التطبيق (Accent). */
class ThemeColors(
    val bg: Int,
    val surface: Int,
    val chip: Int,
    val text: Int,
    val muted: Int,
    val accent: Int,
    val onAccent: Int,
    val dark: Boolean
) {
    companion object {
        val DEFAULT_BG: Int = 0xFF0F0F14.toInt()
        val DEFAULT_ACCENT: Int = 0xFF7C5CFF.toInt()

        fun from(bgIn: Int, accentIn: Int): ThemeColors {
            val bg = bgIn or 0xFF000000.toInt()
            val accent = accentIn or 0xFF000000.toInt()
            val dark = ColorUtils.calculateLuminance(bg) < 0.4
            val surface = if (dark) ColorUtils.blendARGB(bg, Color.WHITE, 0.07f)
            else ColorUtils.blendARGB(bg, Color.WHITE, 0.75f)
            val chip = if (dark) ColorUtils.blendARGB(bg, Color.WHITE, 0.14f)
            else ColorUtils.blendARGB(bg, Color.BLACK, 0.07f)
            val text = if (dark) 0xFFEDEDF3.toInt() else 0xFF14141A.toInt()
            val muted = ColorUtils.blendARGB(text, bg, 0.45f)
            val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) 0xFF111111.toInt() else Color.WHITE
            return ThemeColors(bg, surface, chip, text, muted, accent, onAccent, dark)
        }
    }
}

object Palette {
    val accents = listOf(
        0xFF7C5CFF.toInt(), // بنفسجي
        0xFF2F80ED.toInt(), // أزرق
        0xFF14B8A6.toInt(), // تركواز
        0xFF22C55E.toInt(), // أخضر
        0xFFF59E0B.toInt(), // كهرماني
        0xFFFF6B35.toInt(), // برتقالي
        0xFFFF4D8D.toInt(), // وردي
        0xFFEF4444.toInt()  // أحمر
    )
    val backgrounds = listOf(
        0xFF0F0F14.toInt(), // داكن
        0xFF000000.toInt(), // أسود
        0xFF111C2E.toInt(), // ليلي
        0xFF1C1424.toInt(), // بنفسجي غامق
        0xFFF4F5F9.toInt(), // فاتح
        0xFFFFF6E9.toInt()  // دافئ
    )
}

fun shapeOf(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
        if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

fun rippleOf(content: Drawable, rippleColor: Int): Drawable =
    RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)
