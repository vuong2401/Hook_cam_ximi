// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import java.util.Locale
import kotlin.math.roundToLong

enum class FocalCalcMode(val key: String, val label: String) {
    AUTO_PHONE("AUTO_PHONE", "Tự động (Smartphone)"),
    FULL_FRAME("FULL_FRAME", "Full-Frame (1.0x)"),
    APSC("APSC", "APS-C (1.5x)"),
    APSC_16("APSC_16", "APS-C Canon (1.6x)"),
    MFT("MFT", "Micro Four Thirds (2.0x)"),
    MEDIUM_FORMAT("MEDIUM_FORMAT", "Medium Format (0.79x)"),
    KEEP_NATIVE("KEEP_NATIVE", "Giữ ống kính gốc");

    companion object {
        fun fromKey(key: String?): FocalCalcMode =
            entries.firstOrNull { it.key == key } ?: AUTO_PHONE
    }
}

object FocalLengthCalculator {
    private const val ULTRA_WIDE_DIVISOR = 6.80
    private const val MAIN_WIDE_DIVISOR = 3.47432
    private const val TELE_DIVISOR = 4.38596
    private const val APSC_CROP = 1.5
    private const val APSC_16_CROP = 1.6
    private const val MFT_CROP = 2.0
    private const val MEDIUM_FORMAT_CROP = 0.79

    /**
     * Computes physical focal length (mm) from 35mm-equivalent focal length using
     * scanned native device hardware camera profile (or calibrated fallback bands / sensor crop factors).
     */
    fun computePhysicalFocalMm(
        focal35mm: Int,
        mode: FocalCalcMode,
        origPhysicalMm: Double? = null,
        origFocal35mm: Int? = null,
        profile: DeviceCameraProfile? = null
    ): Double? {
        if (focal35mm <= 0) return null
        val raw = when (mode) {
            FocalCalcMode.KEEP_NATIVE -> return null
            FocalCalcMode.AUTO_PHONE -> {
                val scannedBand = profile?.findBandForFocal35(focal35mm.toDouble())
                when {
                    scannedBand != null && scannedBand.nativeCropFactor > 0.0 -> {
                        focal35mm / scannedBand.nativeCropFactor
                    }
                    origPhysicalMm != null && origPhysicalMm > 0.0 &&
                        origFocal35mm != null && origFocal35mm > 0 -> {
                        focal35mm * (origPhysicalMm / origFocal35mm.toDouble())
                    }
                    else -> {
                        when {
                            focal35mm < 20 -> focal35mm / ULTRA_WIDE_DIVISOR
                            focal35mm <= 69 -> focal35mm / MAIN_WIDE_DIVISOR
                            else -> focal35mm / TELE_DIVISOR
                        }
                    }
                }
            }
            FocalCalcMode.FULL_FRAME -> focal35mm.toDouble()
            FocalCalcMode.APSC -> focal35mm / APSC_CROP
            FocalCalcMode.APSC_16 -> focal35mm / APSC_16_CROP
            FocalCalcMode.MFT -> focal35mm / MFT_CROP
            FocalCalcMode.MEDIUM_FORMAT -> focal35mm / MEDIUM_FORMAT_CROP
        }
        if (!raw.isFinite() || raw <= 0.0) return null
        return (raw * 100.0).roundToLong() / 100.0
    }

    fun computePhysicalFocalForCrop(focal35mm: Int, cropFactor: Double): Double? {
        if (focal35mm <= 0 || !cropFactor.isFinite() || cropFactor <= 0.0) return null
        val raw = focal35mm / cropFactor
        if (!raw.isFinite() || raw <= 0.0) return null
        return (raw * 100.0).roundToLong() / 100.0
    }

    fun formatFocalMm(mm: Double): String {
        val trimmed = String.format(Locale.US, "%.2f", mm)
            .trimEnd('0')
            .trimEnd('.')
        return "${trimmed}mm"
    }

    fun toExifRational(mm: Double): String {
        val scaled = (mm * 100.0).roundToLong().coerceAtLeast(1L)
        return "$scaled/100"
    }

    fun buildPreviewText(focal35Input: String, mode: FocalCalcMode): String {
        val f35 = focal35Input.trim().toIntOrNull()?.takeIf { it > 0 }
            ?: return if (mode == FocalCalcMode.KEEP_NATIVE) {
                "EXIF dự kiến: Giữ ống kính thật (chưa nhập tiêu cự 35mm)"
            } else {
                "EXIF dự kiến: Giữ nguyên (nhập tiêu cự 35mm để tự tính)"
            }

        val physicalMm = computePhysicalFocalMm(f35, mode)
        return if (physicalMm == null) {
            "EXIF dự kiến: Giữ ống kính thật (Equivalent focal length ${f35}mm)"
        } else {
            "EXIF dự kiến: ${formatFocalMm(physicalMm)} (Equivalent focal length ${f35}mm)"
        }
    }
}
