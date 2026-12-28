// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import io.github.camexifspoofer.CamExifApp

enum class ColorSpec(val key: String) {
    SPEC_2021(CamExifApp.COLOR_SPEC_2021),
    SPEC_2025(CamExifApp.COLOR_SPEC_2025);

    companion object {
        fun fromKey(raw: String?): ColorSpec =
            entries.firstOrNull { it.key == raw } ?: SPEC_2021
    }
}

enum class PaletteStyle(val key: String) {
    TONAL_SPOT(CamExifApp.PALETTE_TONAL_SPOT),
    EXPRESSIVE(CamExifApp.PALETTE_EXPRESSIVE);

    companion object {
        fun fromKey(raw: String?): PaletteStyle =
            entries.firstOrNull { it.key == raw } ?: TONAL_SPOT
    }
}

data class ThemePalette(
    @ColorInt val seed: Int,
    val isDark: Boolean,
    val colorSpec: ColorSpec,
    val paletteStyle: PaletteStyle,
    @ColorInt val primary: Int,
    @ColorInt val onPrimary: Int,
    @ColorInt val primaryContainer: Int,
    @ColorInt val onPrimaryContainer: Int,
    @ColorInt val secondary: Int,
    @ColorInt val onSecondary: Int,
    @ColorInt val secondaryContainer: Int,
    @ColorInt val onSecondaryContainer: Int,
    @ColorInt val surface: Int,
    @ColorInt val surfaceContainer: Int,
    @ColorInt val surfaceContainerHigh: Int,
    @ColorInt val surfaceContainerHighest: Int,
    @ColorInt val onSurface: Int,
    @ColorInt val onSurfaceVariant: Int,
    @ColorInt val outline: Int,
    @ColorInt val outlineVariant: Int,
    @ColorInt val statusActiveBg: Int,
    @ColorInt val statusActiveFg: Int,
    @ColorInt val statusInactiveBg: Int,
    @ColorInt val statusInactiveFg: Int
)

object ThemeColorEngine {

    @ColorInt
    const val LEICA_RED_SEED: Int = 0xFFD32F2F.toInt()

    fun supportsDynamicColor(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun resolve(context: Context): ThemePalette {
        val prefs = CamExifApp.getUiPrefs(context)
        val dynamicEnabled = prefs.getBoolean(CamExifApp.KEY_DYNAMIC_COLOR, false) && supportsDynamicColor()
        val colorSpec = ColorSpec.fromKey(prefs.getString(CamExifApp.KEY_COLOR_SPEC, CamExifApp.COLOR_SPEC_2021))
        val paletteStyle = PaletteStyle.fromKey(prefs.getString(CamExifApp.KEY_PALETTE_STYLE, CamExifApp.PALETTE_TONAL_SPOT))
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val seed = resolveSeedColor(context, dynamicEnabled)
        return generatePalette(seed, isDark, colorSpec, paletteStyle)
    }

    @ColorInt
    private fun resolveSeedColor(context: Context, dynamicEnabled: Boolean): Int {
        if (dynamicEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val accent = ContextCompat.getColor(context, android.R.color.system_accent1_500)
                if (Color.alpha(accent) > 0) return accent
            }
        }
        return LEICA_RED_SEED
    }

    fun generatePalette(
        @ColorInt seed: Int,
        isDark: Boolean,
        colorSpec: ColorSpec,
        paletteStyle: PaletteStyle
    ): ThemePalette {
        val seedHsl = FloatArray(3)
        ColorUtils.colorToHSL(seed, seedHsl)
        val baseHue = seedHsl[0]
        val baseSat = seedHsl[1].coerceIn(0.35f, 0.92f)

        val is2025 = colorSpec == ColorSpec.SPEC_2025
        val isExpressive = paletteStyle == PaletteStyle.EXPRESSIVE

        // Expressive introduces richer chroma and a bold rotated secondary/tertiary accent
        // while keeping the seed identity recognizable; 2025 spec boosts chroma and tonal separation.
        val primaryHue = if (isExpressive) wrapHue(baseHue + 10f) else baseHue
        val secondaryHue = if (isExpressive) wrapHue(baseHue + 145f) else wrapHue(baseHue + 8f)
        val neutralHue = if (isExpressive) wrapHue(baseHue + 18f) else baseHue

        val primarySat = when {
            isExpressive && is2025 -> (baseSat * 1.18f).coerceIn(0.62f, 0.96f)
            isExpressive -> (baseSat * 1.08f).coerceIn(0.55f, 0.90f)
            is2025 -> (baseSat * 1.05f).coerceIn(0.50f, 0.88f)
            else -> (baseSat * 0.92f).coerceIn(0.42f, 0.78f)
        }

        val secondarySat = when {
            isExpressive && is2025 -> 0.56f
            isExpressive -> 0.44f
            is2025 -> 0.30f
            else -> 0.22f
        }

        val neutralSat = when {
            isExpressive && is2025 -> 0.14f
            isExpressive -> 0.10f
            is2025 -> 0.08f
            else -> 0.04f
        }

        val primary: Int
        val primaryContainer: Int
        val secondary: Int
        val secondaryContainer: Int
        val surface: Int
        val surfaceContainer: Int
        val surfaceContainerHigh: Int
        val surfaceContainerHighest: Int
        val onSurface: Int
        val onSurfaceVariant: Int
        val outline: Int
        val outlineVariant: Int

        if (!isDark) {
            // Light mode tokens
            primary = hsl(primaryHue, primarySat, if (is2025) 0.44f else 0.41f)
            primaryContainer = hsl(
                primaryHue,
                (primarySat * if (is2025) 0.92f else 0.72f).coerceIn(0.32f, 0.92f),
                if (is2025) 0.89f else 0.92f
            )
            secondary = hsl(secondaryHue, secondarySat, if (is2025) 0.42f else 0.40f)
            secondaryContainer = hsl(
                secondaryHue,
                (secondarySat * if (is2025) 1.15f else 0.95f).coerceIn(0.24f, 0.82f),
                if (isExpressive) 0.87f else if (is2025) 0.89f else 0.91f
            )

            surface = hsl(neutralHue, neutralSat, if (is2025) 0.955f else 0.96f)
            surfaceContainer = hsl(neutralHue, (neutralSat * 0.55f), 0.995f)
            surfaceContainerHigh = hsl(
                neutralHue,
                (neutralSat * if (is2025) 1.35f else 0.95f).coerceAtMost(0.24f),
                if (is2025) 0.93f else 0.945f
            )
            surfaceContainerHighest = hsl(neutralHue, (neutralSat * 1.3f).coerceAtMost(0.24f), 0.89f)

            onSurface = hsl(neutralHue, (neutralSat * 0.8f).coerceAtMost(0.14f), 0.10f)
            onSurfaceVariant = hsl(neutralHue, (neutralSat * 0.9f).coerceAtMost(0.16f), 0.34f)
            outline = hsl(neutralHue, (neutralSat * 0.9f).coerceAtMost(0.18f), 0.52f)
            outlineVariant = hsl(neutralHue, (neutralSat * 1.1f).coerceAtMost(0.20f), if (is2025) 0.82f else 0.85f)
        } else {
            // Dark mode tokens
            primary = hsl(
                primaryHue,
                (primarySat * if (is2025) 1.05f else 0.92f).coerceIn(0.48f, 0.94f),
                if (is2025) 0.72f else 0.76f
            )
            primaryContainer = hsl(
                primaryHue,
                (primarySat * if (is2025) 0.78f else 0.62f).coerceIn(0.32f, 0.80f),
                if (is2025) 0.25f else 0.22f
            )
            secondary = hsl(secondaryHue, (secondarySat * 1.1f).coerceAtMost(0.75f), if (is2025) 0.74f else 0.76f)
            secondaryContainer = hsl(
                secondaryHue,
                (secondarySat * if (is2025) 1.10f else 0.85f).coerceIn(0.24f, 0.70f),
                if (isExpressive) 0.27f else if (is2025) 0.24f else 0.22f
            )

            surface = hsl(neutralHue, (neutralSat * 1.15f).coerceAtMost(0.22f), if (is2025) 0.075f else 0.08f)
            surfaceContainer = hsl(neutralHue, (neutralSat * 1.25f).coerceAtMost(0.24f), if (is2025) 0.125f else 0.12f)
            surfaceContainerHigh = hsl(
                neutralHue,
                (neutralSat * if (is2025) 1.45f else 1.15f).coerceAtMost(0.28f),
                if (is2025) 0.175f else 0.16f
            )
            surfaceContainerHighest = hsl(neutralHue, (neutralSat * 1.45f).coerceAtMost(0.28f), 0.22f)

            onSurface = hsl(neutralHue, (neutralSat * 0.5f).coerceAtMost(0.10f), 0.94f)
            onSurfaceVariant = hsl(neutralHue, (neutralSat * 0.7f).coerceAtMost(0.14f), 0.72f)
            outline = hsl(neutralHue, (neutralSat * 0.8f).coerceAtMost(0.16f), 0.48f)
            outlineVariant = hsl(neutralHue, (neutralSat * 1.0f).coerceAtMost(0.20f), if (is2025) 0.25f else 0.22f)
        }

        val onPrimary = bestOnColor(primary, primaryHue, isDark)
        val onPrimaryContainer = bestOnContainerColor(primaryContainer, primaryHue, isDark)
        val onSecondary = bestOnColor(secondary, secondaryHue, isDark)
        val onSecondaryContainer = bestOnContainerColor(secondaryContainer, secondaryHue, isDark)

        val statusActiveBg = if (!isDark) 0xFFE6F4EA.toInt() else 0xFF132A1C.toInt()
        val statusActiveFg = if (!isDark) 0xFF137333.toInt() else 0xFF81C995.toInt()
        val statusInactiveBg = if (!isDark) 0xFFFCE8E6.toInt() else 0xFF311618.toInt()
        val statusInactiveFg = if (!isDark) 0xFFB3261E.toInt() else 0xFFF28B82.toInt()

        return ThemePalette(
            seed = seed,
            isDark = isDark,
            colorSpec = colorSpec,
            paletteStyle = paletteStyle,
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            surface = surface,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            onSurface = onSurface,
            onSurfaceVariant = onSurfaceVariant,
            outline = outline,
            outlineVariant = outlineVariant,
            statusActiveBg = statusActiveBg,
            statusActiveFg = statusActiveFg,
            statusInactiveBg = statusInactiveBg,
            statusInactiveFg = statusInactiveFg
        )
    }

    @ColorInt
    private fun bestOnColor(@ColorInt bg: Int, hue: Float, isDark: Boolean): Int {
        val white = Color.WHITE
        val darkInk = hsl(hue, 0.35f, 0.12f)
        val cWhite = ColorUtils.calculateContrast(white, bg)
        val cDark = ColorUtils.calculateContrast(darkInk, bg)
        return when {
            !isDark && cWhite >= 4.5 -> white
            cWhite >= cDark -> white
            else -> darkInk
        }
    }

    @ColorInt
    private fun bestOnContainerColor(@ColorInt bg: Int, hue: Float, isDark: Boolean): Int {
        val candidate = if (!isDark) hsl(hue, 0.55f, 0.16f) else hsl(hue, 0.65f, 0.90f)
        if (ColorUtils.calculateContrast(candidate, bg) >= 4.5) return candidate
        val white = Color.WHITE
        val black = 0xFF111318.toInt()
        return if (ColorUtils.calculateContrast(white, bg) >= ColorUtils.calculateContrast(black, bg)) white else black
    }

    @ColorInt
    private fun hsl(h: Float, s: Float, l: Float): Int {
        return ColorUtils.HSLToColor(floatArrayOf(wrapHue(h), s.coerceIn(0f, 1f), l.coerceIn(0f, 1f)))
    }

    private fun wrapHue(h: Float): Float {
        var v = h % 360f
        if (v < 0f) v += 360f
        return v
    }
}
