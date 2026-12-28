// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import android.content.SharedPreferences

enum class TagMode(val value: Int) {
    KEEP(0),
    CUSTOM(1),
    REMOVE(2);

    companion object {
        fun fromInt(v: Int): TagMode = entries.firstOrNull { it.value == v } ?: KEEP
    }
}

data class SpoofConfig(
    val enabled: Boolean = true,
    val make: String = "Apple Inc.",
    val model: String = "iPhone 18 Pro Max",
    val customWatermarkText: String = "",
    val stripXiaomiTags: Boolean = false,
    val stripGps: Boolean = false,
    val customOpticalEnabled: Boolean = false,
    val focalLength35mm: String = "",
    val focalCalcMode: FocalCalcMode = FocalCalcMode.AUTO_PHONE,
    val fNumber: String = "",
    val exposureTime: String = "",
    val iso: String = "",
    val softwareMode: TagMode = TagMode.KEEP,
    val softwareValue: String = "",
    val lensMakeMode: TagMode = TagMode.KEEP,
    val lensMakeValue: String = "",
    val lensModelMode: TagMode = TagMode.KEEP,
    val lensModelValue: String = "",
    val artistMode: TagMode = TagMode.KEEP,
    val artistValue: String = "",
    val copyrightMode: TagMode = TagMode.KEEP,
    val copyrightValue: String = "",
    val userCommentMode: TagMode = TagMode.KEEP,
    val userCommentValue: String = ""
) {
    /**
     * Resolves clean watermark text (never prints brand separately and never duplicates brand prefix).
     * Example:
     * - Make="Apple Inc.", Model="iPhone 18 Pro Max" -> "iPhone 18 Pro Max"
     * - Make="vivo", Model="vivo X300 Ultra" -> "vivo X300 Ultra"
     * - Make="vivo", Model="vivo vivo X300 Ultra" -> "vivo X300 Ultra"
     */
    fun resolveWatermarkDeviceName(): String {
        val override = customWatermarkText.trim()
        if (override.isNotEmpty()) return override

        val rawModel = model.trim()
        if (rawModel.isEmpty()) return ""

        val brand = make.trim()
        if (brand.isNotEmpty()) {
            val brandFirstWord = brand.split(Regex("\\s+")).firstOrNull().orEmpty()
            if (brandFirstWord.isNotEmpty()) {
                val dupPattern = Regex(
                    "^(${Regex.escape(brandFirstWord)}\\s+){2,}",
                    RegexOption.IGNORE_CASE
                )
                if (dupPattern.containsMatchIn(rawModel)) {
                    return rawModel.replaceFirst(dupPattern, "$brandFirstWord ").trim()
                }
            }
        }
        return rawModel
    }

    fun saveTo(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_MAKE, make)
            .putString(KEY_MODEL, model)
            .putString(KEY_CUSTOM_WM_TEXT, customWatermarkText)
            .putBoolean(KEY_STRIP_XIAOMI, stripXiaomiTags)
            .putBoolean(KEY_STRIP_GPS, stripGps)
            .putBoolean(KEY_CUSTOM_OPTICAL, customOpticalEnabled)
            .putString(KEY_FOCAL_35MM, focalLength35mm)
            .putString(KEY_FOCAL_CALC_MODE, focalCalcMode.key)
            .putString(KEY_FNUMBER, fNumber)
            .putString(KEY_EXPOSURE, exposureTime)
            .putString(KEY_ISO, iso)
            .putInt(KEY_SOFTWARE_MODE, softwareMode.value)
            .putString(KEY_SOFTWARE_VAL, softwareValue)
            .putInt(KEY_LENS_MAKE_MODE, lensMakeMode.value)
            .putString(KEY_LENS_MAKE_VAL, lensMakeValue)
            .putInt(KEY_LENS_MODEL_MODE, lensModelMode.value)
            .putString(KEY_LENS_MODEL_VAL, lensModelValue)
            .putInt(KEY_ARTIST_MODE, artistMode.value)
            .putString(KEY_ARTIST_VAL, artistValue)
            .putInt(KEY_COPYRIGHT_MODE, copyrightMode.value)
            .putString(KEY_COPYRIGHT_VAL, copyrightValue)
            .putInt(KEY_USER_COMMENT_MODE, userCommentMode.value)
            .putString(KEY_USER_COMMENT_VAL, userCommentValue)
            .commit()
    }

    companion object {
        const val MAX_ISO = 65535

        fun parseClampedIso(raw: String): Int? =
            raw.trim().toLongOrNull()?.takeIf { it > 0L }?.coerceAtMost(MAX_ISO.toLong())?.toInt()

        const val KEY_ENABLED = "enabled"
        const val KEY_MAKE = "make"
        const val KEY_MODEL = "model"
        const val KEY_CUSTOM_WM_TEXT = "custom_wm_text"
        const val KEY_STRIP_XIAOMI = "strip_xiaomi_tags"
        const val KEY_STRIP_GPS = "strip_gps"
        const val KEY_CUSTOM_OPTICAL = "custom_optical_enabled"
        const val KEY_FOCAL_35MM = "focal_35mm"
        const val KEY_FOCAL_CALC_MODE = "focal_calc_mode"
        const val KEY_FNUMBER = "fnumber"
        const val KEY_EXPOSURE = "exposure_time"
        const val KEY_ISO = "iso"

        const val KEY_SOFTWARE_MODE = "software_mode"
        const val KEY_SOFTWARE_VAL = "software_val"
        const val KEY_LENS_MAKE_MODE = "lens_make_mode"
        const val KEY_LENS_MAKE_VAL = "lens_make_val"
        const val KEY_LENS_MODEL_MODE = "lens_model_mode"
        const val KEY_LENS_MODEL_VAL = "lens_model_val"
        const val KEY_ARTIST_MODE = "artist_mode"
        const val KEY_ARTIST_VAL = "artist_val"
        const val KEY_COPYRIGHT_MODE = "copyright_mode"
        const val KEY_COPYRIGHT_VAL = "copyright_val"
        const val KEY_USER_COMMENT_MODE = "user_comment_mode"
        const val KEY_USER_COMMENT_VAL = "user_comment_val"

        fun fromPrefs(prefs: SharedPreferences): SpoofConfig {
            return SpoofConfig(
                enabled = prefs.getBoolean(KEY_ENABLED, true),
                make = prefs.getString(KEY_MAKE, "Apple Inc.").orEmpty(),
                model = prefs.getString(KEY_MODEL, "iPhone 18 Pro Max").orEmpty(),
                customWatermarkText = prefs.getString(KEY_CUSTOM_WM_TEXT, "").orEmpty(),
                stripXiaomiTags = prefs.getBoolean(KEY_STRIP_XIAOMI, false),
                stripGps = prefs.getBoolean(KEY_STRIP_GPS, false),
                customOpticalEnabled = prefs.getBoolean(KEY_CUSTOM_OPTICAL, false),
                focalLength35mm = prefs.getString(KEY_FOCAL_35MM, "").orEmpty(),
                focalCalcMode = FocalCalcMode.fromKey(prefs.getString(KEY_FOCAL_CALC_MODE, null)),
                fNumber = prefs.getString(KEY_FNUMBER, "").orEmpty(),
                exposureTime = prefs.getString(KEY_EXPOSURE, "").orEmpty(),
                iso = prefs.getString(KEY_ISO, "").orEmpty(),
                softwareMode = TagMode.fromInt(prefs.getInt(KEY_SOFTWARE_MODE, 0)),
                softwareValue = prefs.getString(KEY_SOFTWARE_VAL, "").orEmpty(),
                lensMakeMode = TagMode.fromInt(prefs.getInt(KEY_LENS_MAKE_MODE, 0)),
                lensMakeValue = prefs.getString(KEY_LENS_MAKE_VAL, "").orEmpty(),
                lensModelMode = TagMode.fromInt(prefs.getInt(KEY_LENS_MODEL_MODE, 0)),
                lensModelValue = prefs.getString(KEY_LENS_MODEL_VAL, "").orEmpty(),
                artistMode = TagMode.fromInt(prefs.getInt(KEY_ARTIST_MODE, 0)),
                artistValue = prefs.getString(KEY_ARTIST_VAL, "").orEmpty(),
                copyrightMode = TagMode.fromInt(prefs.getInt(KEY_COPYRIGHT_MODE, 0)),
                copyrightValue = prefs.getString(KEY_COPYRIGHT_VAL, "").orEmpty(),
                userCommentMode = TagMode.fromInt(prefs.getInt(KEY_USER_COMMENT_MODE, 0)),
                userCommentValue = prefs.getString(KEY_USER_COMMENT_VAL, "").orEmpty()
            )
        }
    }
}
