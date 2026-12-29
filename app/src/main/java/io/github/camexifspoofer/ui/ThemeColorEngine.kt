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

/**
 * Stripe-inspired 60-30-10 Color Engine:
 * - 60% Cool Neutral Canvas (`surface`) — clean, un-tinted slate canvas (#F6F9FC / #0B0E14).
 * - 30% Crisp Structural Surfaces & Hairlines (`surfaceContainer`, `surfaceContainerHigh`,
 *   `secondaryContainer`, `outlineVariant`) — zero muddy red/pink bleed on cards or containers.
 * - 10%Focused Brand Accent (`primary`) — reserved strictly for primary CTAs, active switches,
 *   active sliders, focused input borders, and selected indicators.
 */
object ThemeColorEngine {

    @ColorInt
    const val LEICA_RED_SEED: Int = 0xFFD32F2F.toInt()

    private const val SLATE_HUE: Float = 214f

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
        val baseSat = seedHsl[1].coerceIn(0.42f, 0.92f)

        val is2025 = colorSpec == ColorSpec.SPEC_2025
        val isExpressive = paletteStyle == PaletteStyle.EXPRESSIVE

        // 10% Accent Hue
        val primaryHue = if (isExpressive) wrapHue(baseHue + 6f) else baseHue
        val primarySat = when {
            isExpressive && is2025 -> (baseSat * 1.12f).coerceIn(0.60f, 0.92f)
            isExpressive -> (baseSat * 1.04f).coerceIn(0.54f, 0.88f)
            is2025 -> (baseSat * 1.02f).coerceIn(0.50f, 0.86f)
            else -> (baseSat * 0.94f).coerceIn(0.46f, 0.80f)
        }

        // 60% & 30% Cool Slate Structural Neutral (subtle seed harmony only in Expressive mode)
        val neutralHue = if (isExpressive) blendHueTowards(SLATE_HUE, baseHue, 0.14f) else SLATE_HUE
        val neutralSat = if (is2025) 0.24f else 0.18f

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
            // Light mode: 60% #F6F9FC slate canvas, 30% pure white cards + crisp #E3E8EE hairlines, 10% accent
            primary = hsl(primaryHue, primarySat, if (is2025) 0.44f else 0.42f)
            primaryContainer = hsl(primaryHue, (primarySat * 0.65f).coerceIn(0.28f, 0.72f), 0.95f)

            secondary = hsl(neutralHue, 0.20f, 0.34f)
            secondaryContainer = hsl(neutralHue, neutralSat, if (is2025) 0.935f else 0.945f)

            surface = hsl(neutralHue, 0.32f, if (is2025) 0.972f else 0.976f)
            surfaceContainer = Color.WHITE
            surfaceContainerHigh = hsl(neutralHue, 0.26f, if (is2025) 0.952f else 0.958f)
            surfaceContainerHighest = hsl(neutralHue, 0.22f, 0.915f)

            onSurface = hsl(neutralHue, 0.52f, 0.12f)        // Stripe deep navy-ink (#0A2540 feel)
            onSurfaceVariant = hsl(neutralHue, 0.20f, 0.35f) // Muted slate (#425466 feel)
            outline = hsl(neutralHue, 0.15f, 0.56f)
            outlineVariant = hsl(neutralHue, 0.22f, if (is2025) 0.885f else 0.90f)
        } else {
            // Dark mode: 60% deep obsidian-slate (#0B0E14), 30% crisp elevated slate cards (#121721), 10% accent
            primary = hsl(
                primaryHue,
                (primarySat * if (is2025) 1.02f else 0.92f).coerceIn(0.52f, 0.90f),
                if (is2025) 0.68f else 0.71f
            )
            primaryContainer = hsl(primaryHue, (primarySat * 0.52f).coerceIn(0.24f, 0.58f), 0.17f)

            secondary = hsl(neutralHue, 0.18f, 0.70f)
            secondaryContainer = hsl(neutralHue, 0.22f, if (is2025) 0.175f else 0.165f)

            surface = hsl(neutralHue, 0.28f, if (is2025) 0.058f else 0.062f)
            surfaceContainer = hsl(neutralHue, 0.25f, if (is2025) 0.098f else 0.095f)
            surfaceContainerHigh = hsl(neutralHue, 0.24f, if (is2025) 0.135f else 0.128f)
            surfaceContainerHighest = hsl(neutralHue, 0.22f, 0.175f)

            onSurface = hsl(neutralHue, 0.25f, 0.96f)
            onSurfaceVariant = hsl(neutralHue, 0.16f, 0.67f)
            outline = hsl(neutralHue, 0.15f, 0.44f)
            outlineVariant = hsl(neutralHue, 0.20f, if (is2025) 0.195f else 0.18f)
        }

        val onPrimary = bestOnColor(primary, primaryHue, isDark)
        val onPrimaryContainer = bestOnContainerColor(primaryContainer, primaryHue, isDark)
        val onSecondary = bestOnColor(secondary, neutralHue, isDark)
        val onSecondaryContainer = bestOnContainerColor(secondaryContainer, neutralHue, isDark)

        val statusActiveBg = if (!isDark) 0xFFECFDF3.toInt() else 0xFF0F291E.toInt()
        val statusActiveFg = if (!isDark) 0xFF067647.toInt() else 0xFF6EE7B7.toInt()
        val statusInactiveBg = if (!isDark) 0xFFFEF3F2.toInt() else 0xFF2C1518.toInt()
        val statusInactiveFg = if (!isDark) 0xFFB42318.toInt() else 0xFFFDA29B.toInt()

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
        val darkInk = hsl(hue, 0.35f, 0.10f)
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
        val candidate = if (!isDark) hsl(hue, 0.45f, 0.14f) else hsl(hue, 0.35f, 0.93f)
        if (ColorUtils.calculateContrast(candidate, bg) >= 4.5) return candidate
        val white = Color.WHITE
        val black = 0xFF0A2540.toInt()
        return if (ColorUtils.calculateContrast(white, bg) >= ColorUtils.calculateContrast(black, bg)) white else black
    }

    private fun blendHueTowards(fromHue: Float, toHue: Float, fraction: Float): Float {
        var diff = (toHue - fromHue) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return wrapHue(fromHue + diff * fraction.coerceIn(0f, 1f))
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
