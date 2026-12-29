// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class SensorFormat(val key: String, val cropFactor: Double, val displayLabel: String) {
    MEDIUM_FORMAT("MEDIUM_FORMAT", 0.79, "Medium Format (0.79x)"),
    FULL_FRAME("FULL_FRAME", 1.0, "Full-Frame (1.0x)"),
    APSC_15("APSC_15", 1.5, "APS-C (1.5x)"),
    APSC_16("APSC_16", 1.6, "APS-C (1.6x)"),
    MFT("MFT", 2.0, "Micro Four Thirds (2.0x)"),
    DLUX_FT("DLUX_FT", 2.2, "Four Thirds Multi-Aspect (2.2x)"),
    HALF_FRAME_1INCH("HALF_FRAME_1INCH", 2.96, "1-inch Half-Frame (2.96x)"),
    PHONE("PHONE", 0.0, "Smartphone");
}

enum class CameraMount(val displayLabel: String) {
    NONE("Phone"),
    FIXED_LENS("Fixed Lens"),
    LEICA_M("Leica M"),
    LEICA_SL("Leica SL / L"),
    HASSELBLAD_XCD("Hasselblad XCD"),
    SONY_FE("Sony FE"),
    SONY_E_APSC("Sony E (APS-C)"),
    CANON_RF("Canon RF"),
    CANON_RFS("Canon RF / RF-S"),
    NIKON_Z("Nikon Z"),
    NIKON_Z_DX("Nikon Z (DX)"),
    FUJI_GF("Fujifilm G"),
    FUJI_X("Fujifilm X"),
    LUMIX_L("Lumix L-Mount"),
    LUMIX_MFT("Micro Four Thirds");
}

data class LensSpec(
    val lensMake: String,
    val lensModel: String,
    val minFocal: Double,
    val maxFocal: Double,
    val maxApertureAtMin: Double,
    val maxApertureAtMax: Double = maxApertureAtMin,
    val priceTier: Int = 100,
    val fixedFocal35Override: Int? = null
) {
    val isPrime: Boolean
        get() = abs(maxFocal - minFocal) < 1e-3

    fun maxApertureAt(focalMm: Double): Double {
        if (isPrime || abs(maxApertureAtMax - maxApertureAtMin) < 1e-3) {
            return maxApertureAtMin
        }
        val span = (maxFocal - minFocal).coerceAtLeast(1e-3)
        val t = ((focalMm - minFocal) / span).coerceIn(0.0, 1.0)
        val raw = maxApertureAtMin + t * (maxApertureAtMax - maxApertureAtMin)
        return (raw * 100.0).roundToLong() / 100.0
    }

    /**
     * Formats EXIF 0xA432 LensSpecification as 4 comma-separated unsigned rationals
     * required by MiuiExifInterface / AndroidX ExifInterface.
     */
    fun toExifLensSpecification(): String {
        return listOf(minFocal, maxFocal, maxApertureAtMin, maxApertureAtMax)
            .joinToString(",") { toUnsignedRational(it) }
    }

    companion object {
        fun toUnsignedRational(value: Double): String {
            val safe = value.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            val scaled = (safe * 100.0).roundToLong()
            if (scaled <= 0L) return "0/1"
            val g = gcd(scaled, 100L)
            return "${scaled / g}/${100L / g}"
        }

        fun parseCustomLensSpecToExif(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val tokens = trimmed.split(Regex("""[\s,;]+""")).filter { it.isNotEmpty() }
            if (tokens.size != 4) return null
            val rationals = tokens.map { token ->
                if (token.contains('/')) {
                    val parts = token.split('/')
                    if (parts.size != 2) return null
                    val n = parts[0].trim().toLongOrNull() ?: return null
                    val d = parts[1].trim().toLongOrNull() ?: return null
                    if (n < 0L || d <= 0L) return null
                    "$n/$d"
                } else {
                    val v = token.toDoubleOrNull() ?: return null
                    if (!v.isFinite() || v < 0.0) return null
                    toUnsignedRational(v)
                }
            }
            return rationals.joinToString(",")
        }

        private fun gcd(a: Long, b: Long): Long {
            var x = abs(a)
            var y = abs(b)
            while (y != 0L) {
                val t = x % y
                x = y
                y = t
            }
            return if (x == 0L) 1L else x
        }
    }
}

data class CameraBodySpec(
    val sensorFormat: SensorFormat,
    val mount: CameraMount,
    val fixedLens: LensSpec? = null
)

data class MatchedLensResult(
    val body: CameraBodySpec,
    val lens: LensSpec,
    val physicalFocalMm: Double,
    val focal35mm: Int,
    val effectiveMaxAperture: Double,
    val clampedFNumber: Double?,
    val digitalCropRatio: Double? = null,
    val fNumberWasClamped: Boolean = false
)

object LensCatalogRepository {

    private val PHONE_BRANDS = setOf(
        "apple", "apple inc.", "samsung", "xiaomi", "redmi", "poco",
        "huawei", "honor", "oppo", "oneplus", "realme", "vivo", "iqoo",
        "google", "motorola", "nothing", "asus", "meizu", "nubia", "zte"
    )

    // ==================== Fixed-Lens Camera Definitions ====================

    private val FIXED_LEICA_Q_28 = LensSpec(
        lensMake = "LEICA CAMERA AG",
        lensModel = "SUMMILUX 1:1.7/28 ASPH.",
        minFocal = 28.0,
        maxFocal = 28.0,
        maxApertureAtMin = 1.7,
        priceTier = 650,
        fixedFocal35Override = 28
    )

    private val FIXED_LEICA_Q3_43 = LensSpec(
        lensMake = "LEICA CAMERA AG",
        lensModel = "APO-SUMMICRON 1:2/43 ASPH.",
        minFocal = 43.0,
        maxFocal = 43.0,
        maxApertureAtMin = 2.0,
        priceTier = 700,
        fixedFocal35Override = 43
    )

    private val FIXED_LEICA_DLUX = LensSpec(
        lensMake = "LEICA CAMERA AG",
        lensModel = "DC VARIO-SUMMILUX 1:1.7-2.8/10.9-34 ASPH.",
        minFocal = 10.9,
        maxFocal = 34.0,
        maxApertureAtMin = 1.7,
        maxApertureAtMax = 2.8,
        priceTier = 180
    )

    private val FIXED_SONY_RX1R = LensSpec(
        lensMake = "ZEISS",
        lensModel = "ZEISS Sonnar T* 35mm F2",
        minFocal = 35.0,
        maxFocal = 35.0,
        maxApertureAtMin = 2.0,
        priceTier = 500,
        fixedFocal35Override = 35
    )

    private val FIXED_FUJI_GFX100RF = LensSpec(
        lensMake = "FUJIFILM",
        lensModel = "GF35mmF4",
        minFocal = 35.0,
        maxFocal = 35.0,
        maxApertureAtMin = 4.0,
        priceTier = 550,
        fixedFocal35Override = 28
    )

    private val FIXED_FUJI_X100 = LensSpec(
        lensMake = "FUJIFILM",
        lensModel = "FUJINON 23mm F2",
        minFocal = 23.0,
        maxFocal = 23.0,
        maxApertureAtMin = 2.0,
        priceTier = 200,
        fixedFocal35Override = 35
    )

    private val FIXED_FUJI_XHALF = LensSpec(
        lensMake = "FUJIFILM",
        lensModel = "FUJINON 10.8mm F2.8",
        minFocal = 10.8,
        maxFocal = 10.8,
        maxApertureAtMin = 2.8,
        priceTier = 120,
        fixedFocal35Override = 32
    )

    private val FIXED_RICOH_GR_28 = LensSpec(
        lensMake = "RICOH IMAGING COMPANY, LTD.",
        lensModel = "GR LENS 18.3mm F2.8",
        minFocal = 18.3,
        maxFocal = 18.3,
        maxApertureAtMin = 2.8,
        priceTier = 150,
        fixedFocal35Override = 28
    )

    private val FIXED_RICOH_GR_40 = LensSpec(
        lensMake = "RICOH IMAGING COMPANY, LTD.",
        lensModel = "GR LENS 26.1mm F2.8",
        minFocal = 26.1,
        maxFocal = 26.1,
        maxApertureAtMin = 2.8,
        priceTier = 155,
        fixedFocal35Override = 40
    )

    // ==================== Interchangeable Flagship Lens Catalogs ====================

    private val LEICA_M_LENSES = listOf(
        LensSpec("Leica Camera AG", "Super-Elmar-M 1:3.4/18 ASPH.", 18.0, 18.0, 3.4, priceTier = 430),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.4/21 ASPH.", 21.0, 21.0, 1.4, priceTier = 920),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.4/24 ASPH.", 24.0, 24.0, 1.4, priceTier = 890),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.4/28 ASPH.", 28.0, 28.0, 1.4, priceTier = 830),
        LensSpec("Leica Camera AG", "APO-Summicron-M 1:2/35 ASPH.", 35.0, 35.0, 2.0, priceTier = 910),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.4/35 ASPH.", 35.0, 35.0, 1.4, priceTier = 660),
        LensSpec("Leica Camera AG", "Noctilux-M 1:0.95/50 ASPH.", 50.0, 50.0, 0.95, priceTier = 1300),
        LensSpec("Leica Camera AG", "APO-Summicron-M 1:2/50 ASPH.", 50.0, 50.0, 2.0, priceTier = 950),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.4/50 ASPH.", 50.0, 50.0, 1.4, priceTier = 520),
        LensSpec("Leica Camera AG", "Noctilux-M 1:1.25/75 ASPH.", 75.0, 75.0, 1.25, priceTier = 1450),
        LensSpec("Leica Camera AG", "APO-Summicron-M 1:2/75 ASPH.", 75.0, 75.0, 2.0, priceTier = 530),
        LensSpec("Leica Camera AG", "Summilux-M 1:1.5/90 ASPH.", 90.0, 90.0, 1.5, priceTier = 1420),
        LensSpec("Leica Camera AG", "APO-Summicron-M 1:2/90 ASPH.", 90.0, 90.0, 2.0, priceTier = 610),
        LensSpec("Leica Camera AG", "APO-Telyt-M 1:3.4/135 ASPH.", 135.0, 135.0, 3.4, priceTier = 490)
    )

    private val LEICA_SL_LENSES = listOf(
        LensSpec("LEICA CAMERA AG", "Super-Vario-Elmarit-SL 1:2.8/14-24 ASPH.", 14.0, 24.0, 2.8, 2.8, priceTier = 300),
        LensSpec("LEICA CAMERA AG", "Super-Vario-Elmar-SL 1:3.5-4.5/16-35 ASPH.", 16.0, 35.0, 3.5, 4.5, priceTier = 580),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/21 ASPH.", 21.0, 21.0, 2.0, priceTier = 570),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/24 ASPH.", 24.0, 24.0, 2.0, priceTier = 560),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/28 ASPH.", 28.0, 28.0, 2.0, priceTier = 560),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/35 ASPH.", 35.0, 35.0, 2.0, priceTier = 560),
        LensSpec("LEICA CAMERA AG", "Summilux-SL 1:1.4/50 ASPH.", 50.0, 50.0, 1.4, priceTier = 690),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/50 ASPH.", 50.0, 50.0, 2.0, priceTier = 550),
        LensSpec("LEICA CAMERA AG", "Vario-Elmarit-SL 1:2.8/24-70 ASPH.", 24.0, 70.0, 2.8, 2.8, priceTier = 320),
        LensSpec("LEICA CAMERA AG", "Vario-Elmarit-SL 1:2.8-4/24-90 ASPH.", 24.0, 90.0, 2.8, 4.0, priceTier = 590),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/75 ASPH.", 75.0, 75.0, 2.0, priceTier = 560),
        LensSpec("LEICA CAMERA AG", "APO-Summicron-SL 1:2/90 ASPH.", 90.0, 90.0, 2.0, priceTier = 580),
        LensSpec("LEICA CAMERA AG", "APO-Vario-Elmarit-SL 1:2.8/70-200 ASPH.", 70.0, 200.0, 2.8, 2.8, priceTier = 360),
        LensSpec("LEICA CAMERA AG", "APO-Vario-Elmarit-SL 1:2.8-4/90-280", 90.0, 280.0, 2.8, 4.0, priceTier = 720)
    )

    private val HASSELBLAD_XCD_LENSES = listOf(
        LensSpec("Hasselblad", "XCD 4/21", 21.0, 21.0, 4.0, priceTier = 410),
        LensSpec("Hasselblad", "XCD 2,5/25V", 25.0, 25.0, 2.5, priceTier = 430),
        LensSpec("Hasselblad", "XCD 3,5/30", 30.0, 30.0, 3.5, priceTier = 440),
        LensSpec("Hasselblad", "XCD 2,5/38V", 38.0, 38.0, 2.5, priceTier = 430),
        LensSpec("Hasselblad", "XCD 3,2-4,5/20-35E", 20.0, 35.0, 3.2, 4.5, priceTier = 620),
        LensSpec("Hasselblad", "XCD 2,5/55V", 55.0, 55.0, 2.5, priceTier = 430),
        LensSpec("Hasselblad", "XCD 2,8-4/35-100E", 35.0, 100.0, 2.8, 4.0, priceTier = 540),
        LensSpec("Hasselblad", "XCD 1,9/80", 80.0, 80.0, 1.9, priceTier = 560),
        LensSpec("Hasselblad", "XCD 2,5/90V", 90.0, 90.0, 2.5, priceTier = 460),
        LensSpec("Hasselblad", "XCD 2,8/135", 135.0, 135.0, 2.8, priceTier = 490),
        LensSpec("Hasselblad", "XCD 2,8/135 + 1.7x", 230.0, 230.0, 4.8, priceTier = 540)
    )

    private val SONY_FE_LENSES = listOf(
        LensSpec("SONY", "FE 14mm F1.8 GM", 14.0, 14.0, 1.8, priceTier = 360),
        LensSpec("SONY", "FE 16-35mm F2.8 GM II", 16.0, 35.0, 2.8, 2.8, priceTier = 430),
        LensSpec("SONY", "FE 24mm F1.4 GM", 24.0, 24.0, 1.4, priceTier = 350),
        LensSpec("SONY", "FE 35mm F1.4 GM", 35.0, 35.0, 1.4, priceTier = 360),
        LensSpec("SONY", "FE 50mm F1.2 GM", 50.0, 50.0, 1.2, priceTier = 480),
        LensSpec("SONY", "FE 28-70mm F2 GM", 28.0, 70.0, 2.0, 2.0, priceTier = 560),
        LensSpec("SONY", "FE 24-70mm F2.8 GM II", 24.0, 70.0, 2.8, 2.8, priceTier = 440),
        LensSpec("SONY", "FE 50-150mm F2 GM", 50.0, 150.0, 2.0, 2.0, priceTier = 620),
        LensSpec("SONY", "FE 85mm F1.4 GM II", 85.0, 85.0, 1.4, priceTier = 420),
        LensSpec("SONY", "FE 135mm F1.8 GM", 135.0, 135.0, 1.8, priceTier = 450),
        LensSpec("SONY", "FE 70-200mm F2.8 GM OSS II", 70.0, 200.0, 2.8, 2.8, priceTier = 520),
        LensSpec("SONY", "FE 300mm F2.8 GM OSS", 300.0, 300.0, 2.8, priceTier = 950),
        LensSpec("SONY", "FE 400mm F2.8 GM OSS", 400.0, 400.0, 2.8, priceTier = 1280)
    )

    private val SONY_E_APSC_LENSES = listOf(
        LensSpec("SONY", "E 11mm F1.8", 11.0, 11.0, 1.8, priceTier = 160),
        LensSpec("SONY", "E 15mm F1.4 G", 15.0, 15.0, 1.4, priceTier = 240),
        LensSpec("SONY", "E 16-55mm F2.8 G", 16.0, 55.0, 2.8, 2.8, priceTier = 310)
    ) + SONY_FE_LENSES

    private val CANON_RF_LENSES = listOf(
        LensSpec("Canon", "RF14-35mm F4 L IS USM", 14.0, 35.0, 4.0, 4.0, priceTier = 290),
        LensSpec("Canon", "RF15-35mm F2.8 L IS USM", 15.0, 35.0, 2.8, 2.8, priceTier = 440),
        LensSpec("Canon", "RF24mm F1.4 L VCM", 24.0, 24.0, 1.4, priceTier = 380),
        LensSpec("Canon", "RF35mm F1.4 L VCM", 35.0, 35.0, 1.4, priceTier = 380),
        LensSpec("Canon", "RF50mm F1.2 L USM", 50.0, 50.0, 1.2, priceTier = 480),
        LensSpec("Canon", "RF28-70mm F2 L USM", 28.0, 70.0, 2.0, 2.0, priceTier = 580),
        LensSpec("Canon", "RF24-70mm F2.8 L IS USM", 24.0, 70.0, 2.8, 2.8, priceTier = 440),
        LensSpec("Canon", "RF85mm F1.2 L USM DS", 85.0, 85.0, 1.2, priceTier = 590),
        LensSpec("Canon", "RF135mm F1.8 L IS USM", 135.0, 135.0, 1.8, priceTier = 450),
        LensSpec("Canon", "RF70-200mm F2.8 L IS USM Z", 70.0, 200.0, 2.8, 2.8, priceTier = 560),
        LensSpec("Canon", "RF100-300mm F2.8 L IS USM", 100.0, 300.0, 2.8, 2.8, priceTier = 1150),
        LensSpec("Canon", "RF400mm F2.8 L IS USM", 400.0, 400.0, 2.8, priceTier = 1320)
    )

    private val NIKON_Z_LENSES = listOf(
        LensSpec("NIKON", "NIKKOR Z 14-24mm f/2.8 S", 14.0, 24.0, 2.8, 2.8, priceTier = 460),
        LensSpec("NIKON", "NIKKOR Z 20mm f/1.8 S", 20.0, 20.0, 1.8, priceTier = 280),
        LensSpec("NIKON", "NIKKOR Z 24mm f/1.8 S", 24.0, 24.0, 1.8, priceTier = 270),
        LensSpec("NIKON", "NIKKOR Z 35mm f/1.2 S", 35.0, 35.0, 1.2, priceTier = 550),
        LensSpec("NIKON", "NIKKOR Z 50mm f/1.2 S", 50.0, 50.0, 1.2, priceTier = 460),
        LensSpec("NIKON", "NIKKOR Z 58mm f/0.95 S Noct", 58.0, 58.0, 0.95, priceTier = 1100),
        LensSpec("NIKON", "NIKKOR Z 24-70mm f/2.8 S", 24.0, 70.0, 2.8, 2.8, priceTier = 440),
        LensSpec("NIKON", "NIKKOR Z 85mm f/1.2 S", 85.0, 85.0, 1.2, priceTier = 550),
        LensSpec("NIKON", "NIKKOR Z 135mm f/1.8 S Plena", 135.0, 135.0, 1.8, priceTier = 510),
        LensSpec("NIKON", "NIKKOR Z 70-200mm f/2.8 VR S", 70.0, 200.0, 2.8, 2.8, priceTier = 500),
        LensSpec("NIKON", "NIKKOR Z 400mm f/2.8 TC VR S", 400.0, 400.0, 2.8, priceTier = 1400),
        LensSpec("NIKON", "NIKKOR Z 600mm f/4 TC VR S", 600.0, 600.0, 4.0, priceTier = 1550)
    )

    private val FUJI_GF_LENSES = listOf(
        LensSpec("FUJIFILM", "GF23mmF4 R LM WR", 23.0, 23.0, 4.0, priceTier = 470),
        LensSpec("FUJIFILM", "GF30mmF3.5 R WR", 30.0, 30.0, 3.5, priceTier = 360),
        LensSpec("FUJIFILM", "GF20-35mmF4 R WR", 20.0, 35.0, 4.0, 4.0, priceTier = 460),
        LensSpec("FUJIFILM", "GF45mmF2.8 R WR", 45.0, 45.0, 2.8, priceTier = 360),
        LensSpec("FUJIFILM", "GF55mmF1.7 R WR", 55.0, 55.0, 1.7, priceTier = 480),
        LensSpec("FUJIFILM", "GF32-64mmF4 R LM WR", 32.0, 64.0, 4.0, 4.0, priceTier = 440),
        LensSpec("FUJIFILM", "GF80mmF1.7 R WR", 80.0, 80.0, 1.7, priceTier = 480),
        LensSpec("FUJIFILM", "GF110mmF2 R LM WR", 110.0, 110.0, 2.0, priceTier = 540),
        LensSpec("FUJIFILM", "GF45-100mmF4 R LM OIS WR", 45.0, 100.0, 4.0, 4.0, priceTier = 450),
        LensSpec("FUJIFILM", "GF250mmF4 R LM OIS WR", 250.0, 250.0, 4.0, priceTier = 620),
        LensSpec("FUJIFILM", "GF500mmF5.6 R LM OIS WR", 500.0, 500.0, 5.6, priceTier = 700)
    )

    private val FUJI_X_LENSES = listOf(
        LensSpec("FUJIFILM", "XF8-16mmF2.8 R LM WR", 8.0, 16.0, 2.8, 2.8, priceTier = 390),
        LensSpec("FUJIFILM", "XF16mmF1.4 R WR", 16.0, 16.0, 1.4, priceTier = 280),
        LensSpec("FUJIFILM", "XF18mmF1.4 R LM WR", 18.0, 18.0, 1.4, priceTier = 310),
        LensSpec("FUJIFILM", "XF23mmF1.4 R LM WR", 23.0, 23.0, 1.4, priceTier = 320),
        LensSpec("FUJIFILM", "XF33mmF1.4 R LM WR", 33.0, 33.0, 1.4, priceTier = 330),
        LensSpec("FUJIFILM", "XF16-55mmF2.8 R LM WR II", 16.0, 55.0, 2.8, 2.8, priceTier = 350),
        LensSpec("FUJIFILM", "XF50mmF1.0 R WR", 50.0, 50.0, 1.0, priceTier = 460),
        LensSpec("FUJIFILM", "XF56mmF1.2 R WR", 56.0, 56.0, 1.2, priceTier = 340),
        LensSpec("FUJIFILM", "XF90mmF2 R LM WR", 90.0, 90.0, 2.0, priceTier = 300),
        LensSpec("FUJIFILM", "XF50-140mmF2.8 R LM OIS WR", 50.0, 140.0, 2.8, 2.8, priceTier = 410),
        LensSpec("FUJIFILM", "XF200mmF2 R LM OIS WR", 200.0, 200.0, 2.0, priceTier = 920)
    )

    private val LUMIX_L_LENSES = listOf(
        LensSpec("Panasonic", "LUMIX S PRO 16-35mm F4", 16.0, 35.0, 4.0, 4.0, priceTier = 320),
        LensSpec("Panasonic", "LUMIX S 18mm F1.8", 18.0, 18.0, 1.8, priceTier = 240),
        LensSpec("Panasonic", "LUMIX S 24mm F1.8", 24.0, 24.0, 1.8, priceTier = 240),
        LensSpec("Panasonic", "LUMIX S 35mm F1.8", 35.0, 35.0, 1.8, priceTier = 230),
        LensSpec("Panasonic", "LUMIX S PRO 50mm F1.4", 50.0, 50.0, 1.4, priceTier = 520),
        LensSpec("Panasonic", "LUMIX S PRO 24-70mm F2.8", 24.0, 70.0, 2.8, 2.8, priceTier = 450),
        LensSpec("Panasonic", "LUMIX S 85mm F1.8", 85.0, 85.0, 1.8, priceTier = 220),
        LensSpec("Panasonic", "LUMIX S 100mm F2.8 MACRO", 100.0, 100.0, 2.8, priceTier = 340),
        LensSpec("Panasonic", "LUMIX S PRO 70-200mm F2.8 O.I.S.", 70.0, 200.0, 2.8, 2.8, priceTier = 500)
    )

    private val LUMIX_MFT_LENSES = listOf(
        LensSpec("LEICA", "LEICA DG VARIO-ELMARIT 8-18mm / F2.8-4.0 ASPH.", 8.0, 18.0, 2.8, 4.0, priceTier = 280),
        LensSpec("LEICA", "LEICA DG SUMMILUX 12mm / F1.4 ASPH.", 12.0, 12.0, 1.4, priceTier = 340),
        LensSpec("LEICA", "LEICA DG VARIO-SUMMILUX 10-25mm / F1.7 ASPH.", 10.0, 25.0, 1.7, 1.7, priceTier = 460),
        LensSpec("LEICA", "LEICA DG SUMMILUX 25mm / F1.4 II", 25.0, 25.0, 1.4, priceTier = 220),
        LensSpec("LEICA", "LEICA DG NOCTICRON 42.5mm / F1.2 ASPH.", 42.5, 42.5, 1.2, priceTier = 420),
        LensSpec("LEICA", "LEICA DG VARIO-SUMMILUX 25-50mm / F1.7 ASPH.", 25.0, 50.0, 1.7, 1.7, priceTier = 470),
        LensSpec("LEICA", "LEICA DG ELMARIT 200mm / F2.8 / POWER O.I.S.", 200.0, 200.0, 2.8, priceTier = 560)
    )

    fun catalogForMount(mount: CameraMount): List<LensSpec> = when (mount) {
        CameraMount.LEICA_M -> LEICA_M_LENSES
        CameraMount.LEICA_SL -> LEICA_SL_LENSES
        CameraMount.HASSELBLAD_XCD -> HASSELBLAD_XCD_LENSES
        CameraMount.SONY_FE -> SONY_FE_LENSES
        CameraMount.SONY_E_APSC -> SONY_E_APSC_LENSES
        CameraMount.CANON_RF, CameraMount.CANON_RFS -> CANON_RF_LENSES
        CameraMount.NIKON_Z, CameraMount.NIKON_Z_DX -> NIKON_Z_LENSES
        CameraMount.FUJI_GF -> FUJI_GF_LENSES
        CameraMount.FUJI_X -> FUJI_X_LENSES
        CameraMount.LUMIX_L -> LUMIX_L_LENSES
        CameraMount.LUMIX_MFT -> LUMIX_MFT_LENSES
        CameraMount.NONE, CameraMount.FIXED_LENS -> emptyList()
    }

    /**
     * Resolves dedicated camera body metadata (sensor format, mount, optional fixed lens)
     * from EXIF Make & Model. Returns null for smartphones or unrecognized devices.
     */
    fun resolveCameraBody(make: String, model: String): CameraBodySpec? {
        val mk = make.trim().lowercase()
        val md = model.trim()
        val mdu = md.uppercase()
        if (mk.isEmpty() && md.isEmpty()) return null

        // Explicit smartphone exclusion (including Xiaomi 17 Ultra by Leica, etc.)
        if (mk in PHONE_BRANDS ||
            mdu.startsWith("IPHONE") ||
            mdu.startsWith("SM-") ||
            mdu.contains("GALAXY") ||
            mdu.contains("XIAOMI") ||
            mdu.contains("REDMI") ||
            mdu.contains("POCO") ||
            mdu.contains("HUAWEI") ||
            mdu.contains("HONOR") ||
            mdu.contains("OPPO") ||
            mdu.contains("ONEPLUS") ||
            mdu.contains("REALME") ||
            mdu.contains("VIVO") ||
            mdu.contains("IQOO") ||
            mdu.contains("PIXEL")
        ) {
            return null
        }

        // 1. Leica
        if (mk.contains("leica") || mdu.startsWith("LEICA ")) {
            return when {
                mdu.contains("Q3 43") -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.FIXED_LENS, FIXED_LEICA_Q3_43)
                mdu.contains("LEICA Q") || Regex("""\bQ[23]?\b""").containsMatchIn(mdu) ->
                    CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.FIXED_LENS, FIXED_LEICA_Q_28)
                mdu.contains("D-LUX") -> CameraBodySpec(SensorFormat.DLUX_FT, CameraMount.FIXED_LENS, FIXED_LEICA_DLUX)
                mdu.contains("SL") -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.LEICA_SL)
                else -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.LEICA_M)
            }
        }

        // 2. Hasselblad
        if (mk.contains("hasselblad") || mdu.contains("CFV") || mdu.contains("X2D") || mdu.contains("X1D") || mdu.contains("907X")) {
            return CameraBodySpec(SensorFormat.MEDIUM_FORMAT, CameraMount.HASSELBLAD_XCD)
        }

        // 3. Sony
        if (mk == "sony" || mdu.startsWith("ILCE-") || mdu.startsWith("ILME-") || mdu.startsWith("DSC-RX1") || mdu.startsWith("ZV-E")) {
            return when {
                mdu.contains("RX1") -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.FIXED_LENS, FIXED_SONY_RX1R)
                mdu.startsWith("ILCE-6") || mdu.startsWith("ILCE-5") || mdu.contains("FX30") || mdu.contains("ZV-E10") ->
                    CameraBodySpec(SensorFormat.APSC_15, CameraMount.SONY_E_APSC)
                else -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.SONY_FE)
            }
        }

        // 4. Canon
        if (mk.contains("canon") || mdu.contains("EOS R")) {
            return when {
                Regex("""\bR(7|10|50|100)\b""").containsMatchIn(mdu) ->
                    CameraBodySpec(SensorFormat.APSC_16, CameraMount.CANON_RFS)
                else -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.CANON_RF)
            }
        }

        // 5. Nikon
        if (mk.contains("nikon") || mdu.startsWith("NIKON Z")) {
            return when {
                Regex("""Z\s*(30|50|FC)""").containsMatchIn(mdu) ->
                    CameraBodySpec(SensorFormat.APSC_15, CameraMount.NIKON_Z_DX)
                else -> CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.NIKON_Z)
            }
        }

        // 6. Fujifilm
        if (mk.contains("fujifilm") || mdu.startsWith("GFX") || mdu.startsWith("X-") || mdu.startsWith("X100")) {
            return when {
                mdu.contains("GFX100RF") -> CameraBodySpec(SensorFormat.MEDIUM_FORMAT, CameraMount.FIXED_LENS, FIXED_FUJI_GFX100RF)
                mdu.contains("GFX") -> CameraBodySpec(SensorFormat.MEDIUM_FORMAT, CameraMount.FUJI_GF)
                mdu.contains("X100") -> CameraBodySpec(SensorFormat.APSC_15, CameraMount.FIXED_LENS, FIXED_FUJI_X100)
                mdu.contains("X-HF1") || mdu.contains("X HALF") ->
                    CameraBodySpec(SensorFormat.HALF_FRAME_1INCH, CameraMount.FIXED_LENS, FIXED_FUJI_XHALF)
                else -> CameraBodySpec(SensorFormat.APSC_15, CameraMount.FUJI_X)
            }
        }

        // 7. Ricoh
        if (mk.contains("ricoh") || mdu.contains("RICOH GR") || mdu == "GR II" || mdu == "GR III" || mdu == "GR IV") {
            return if (mdu.contains("IIIX") || mdu.contains("IVX")) {
                CameraBodySpec(SensorFormat.APSC_15, CameraMount.FIXED_LENS, FIXED_RICOH_GR_40)
            } else {
                CameraBodySpec(SensorFormat.APSC_15, CameraMount.FIXED_LENS, FIXED_RICOH_GR_28)
            }
        }

        // 8. Panasonic Lumix
        if (mk.contains("panasonic") || mk.contains("lumix") || mdu.startsWith("DC-S") || mdu.startsWith("DC-G") || mdu.startsWith("DC-L")) {
            return if (mdu.startsWith("DC-G") || mdu.startsWith("DC-L") || mdu.contains("GH") || mdu.contains("G9")) {
                CameraBodySpec(SensorFormat.MFT, CameraMount.LUMIX_MFT)
            } else {
                CameraBodySpec(SensorFormat.FULL_FRAME, CameraMount.LUMIX_L)
            }
        }

        return null
    }

    /**
     * Smart Lens Auto-Matcher:
     * Selects the highest-tier native flagship lens matching mount, sensor crop,
     * physical focal length, and mechanical max aperture constraint.
     */
    fun resolveFlagshipLens(
        make: String,
        model: String,
        targetFocal35: Int,
        targetFNumber: Double?,
        clampFNumberWhenSlower: Boolean
    ): MatchedLensResult? {
        val body = resolveCameraBody(make, model) ?: return null
        val crop = body.sensorFormat.cropFactor.takeIf { it > 0.0 } ?: return null
        val safeFocal35 = targetFocal35.takeIf { it > 0 } ?: 50
        val desiredPhysical = safeFocal35 / crop

        // 1. Fixed-lens camera bodies (Lock native physical focal + manufacturer-accurate Digital Crop)
        body.fixedLens?.let { fixed ->
            val resolvedPhysical = if (fixed.isPrime) {
                fixed.minFocal
            } else {
                ((desiredPhysical.coerceIn(fixed.minFocal, fixed.maxFocal)) * 10.0).roundToLong() / 10.0
            }
            val baseFocal35 = if (fixed.isPrime) {
                fixed.fixedFocal35Override ?: (fixed.minFocal * crop).roundToInt().coerceAtLeast(1)
            } else {
                (fixed.maxFocal * crop).roundToInt().coerceAtLeast(1)
            }
            val (resolved35, digitalCrop) = if (fixed.isPrime) {
                if (safeFocal35 <= baseFocal35) {
                    baseFocal35 to 1.0
                } else {
                    val ratio = ((safeFocal35.toDouble() / baseFocal35.toDouble()) * 100.0).roundToLong() / 100.0
                    safeFocal35 to ratio.coerceAtLeast(1.0)
                }
            } else {
                if (safeFocal35 > baseFocal35) {
                    val ratio = ((safeFocal35.toDouble() / baseFocal35.toDouble()) * 100.0).roundToLong() / 100.0
                    safeFocal35 to ratio.coerceAtLeast(1.0)
                } else {
                    (resolvedPhysical * crop).roundToInt().coerceAtLeast(1) to 1.0
                }
            }
            val effMaxAp = fixed.maxApertureAt(resolvedPhysical)
            val wasClamped = clampFNumberWhenSlower && targetFNumber != null && targetFNumber < effMaxAp
            val clampedF = targetFNumber?.let { fn ->
                if (wasClamped) max(fn, effMaxAp) else fn
            }
            return MatchedLensResult(
                body = body,
                lens = fixed,
                physicalFocalMm = resolvedPhysical,
                focal35mm = resolved35,
                effectiveMaxAperture = effMaxAp,
                clampedFNumber = clampedF,
                digitalCropRatio = digitalCrop,
                fNumberWasClamped = wasClamped
            )
        }

        // 2. Interchangeable-lens camera bodies (3-tier Zero-Clamp Aperture-First scoring)
        val catalog = catalogForMount(body.mount)
        if (catalog.isEmpty()) return null

        data class ScoredCandidate(
            val lens: LensSpec,
            val candidateFocalMm: Double,
            val effectiveMaxAperture: Double,
            val focalRelError: Double,
            val isNearClassicPrime: Boolean,
            val isCoveringZoom: Boolean
        )

        val inRangeCandidates = catalog.mapNotNull { lens ->
            if (lens.isPrime) {
                val relErr = abs(lens.minFocal - desiredPhysical) / desiredPhysical.coerceAtLeast(1.0)
                if (relErr <= 0.155) {
                    ScoredCandidate(
                        lens = lens,
                        candidateFocalMm = lens.minFocal,
                        effectiveMaxAperture = lens.maxApertureAtMin,
                        focalRelError = relErr,
                        isNearClassicPrime = relErr <= 0.055,
                        isCoveringZoom = false
                    )
                } else {
                    null
                }
            } else {
                if (desiredPhysical in (lens.minFocal - 0.5)..(lens.maxFocal + 0.5)) {
                    val clampedFocal = ((desiredPhysical.coerceIn(lens.minFocal, lens.maxFocal)) * 10.0).roundToLong() / 10.0
                    ScoredCandidate(
                        lens = lens,
                        candidateFocalMm = clampedFocal,
                        effectiveMaxAperture = lens.maxApertureAt(clampedFocal),
                        focalRelError = abs(clampedFocal - desiredPhysical) / desiredPhysical.coerceAtLeast(1.0),
                        isNearClassicPrime = false,
                        isCoveringZoom = true
                    )
                } else {
                    null
                }
            }
        }

        // Fallback if extreme focal length (e.g. 10mm or 600mm+) falls outside +-15%: pick closest focal distance
        val candidatePool = if (inRangeCandidates.isNotEmpty()) {
            inRangeCandidates
        } else {
            val minDist = catalog.minOfOrNull { lens ->
                val f = if (lens.isPrime) lens.minFocal else desiredPhysical.coerceIn(lens.minFocal, lens.maxFocal)
                abs(f - desiredPhysical)
            } ?: return null
            catalog.mapNotNull { lens ->
                val f = if (lens.isPrime) {
                    lens.minFocal
                } else {
                    ((desiredPhysical.coerceIn(lens.minFocal, lens.maxFocal)) * 10.0).roundToLong() / 10.0
                }
                if (abs(f - desiredPhysical) <= minDist + 2.0) {
                    ScoredCandidate(
                        lens = lens,
                        candidateFocalMm = f,
                        effectiveMaxAperture = lens.maxApertureAt(f),
                        focalRelError = abs(f - desiredPhysical) / desiredPhysical.coerceAtLeast(1.0),
                        isNearClassicPrime = lens.isPrime && (abs(f - desiredPhysical) / desiredPhysical.coerceAtLeast(1.0)) <= 0.055,
                        isCoveringZoom = !lens.isPrime
                    )
                } else {
                    null
                }
            }
        }

        if (candidatePool.isEmpty()) return null

        val chosen = if (targetFNumber != null && targetFNumber > 0.0) {
            // Tier 1: Zero-Clamp Aperture-First (lens.maxAperture <= liveFNumber + 0.05)
            val apertureCompatible = candidatePool.filter {
                it.effectiveMaxAperture <= targetFNumber + 0.05
            }
            if (apertureCompatible.isNotEmpty()) {
                val nearPrimes = apertureCompatible.filter { it.isNearClassicPrime }
                val coveringZooms = apertureCompatible.filter { it.isCoveringZoom }
                when {
                    // Classic prime focal length (<= 5% delta): prioritize flagship Prime with highest priceTier
                    nearPrimes.isNotEmpty() -> {
                        nearPrimes.maxWithOrNull(
                            compareBy<ScoredCandidate> { it.lens.priceTier }
                                .thenBy { -it.focalRelError }
                                .thenBy { -it.effectiveMaxAperture }
                        )!!
                    }
                    // Intermediate / continuous-zoom focal length: prioritize fast flagship Zoom covering the focal
                    coveringZooms.isNotEmpty() -> {
                        coveringZooms.maxWithOrNull(
                            compareBy<ScoredCandidate> { it.lens.priceTier }
                                .thenBy { -it.effectiveMaxAperture }
                                .thenBy { -it.focalRelError }
                        )!!
                    }
                    // Prime-only mount (e.g. Leica M) at intermediate focal: nearest Prime within +-15%
                    else -> {
                        apertureCompatible.maxWithOrNull(
                            compareBy<ScoredCandidate> { -it.focalRelError }
                                .thenBy { it.lens.priceTier }
                                .thenBy { -it.effectiveMaxAperture }
                        )!!
                    }
                }
            } else {
                // Tier 2: Safe physical fallback when no real lens in mount is fast enough (e.g. deep crop f/1.69 at 105mm)
                candidatePool.minWithOrNull(
                    compareBy<ScoredCandidate> { it.effectiveMaxAperture }
                        .thenByDescending { it.lens.priceTier }
                        .thenBy { it.focalRelError }
                )!!
            }
        } else {
            val nearPrimes = candidatePool.filter { it.isNearClassicPrime }
            val pool = nearPrimes.ifEmpty { candidatePool }
            pool.maxWithOrNull(
                compareBy<ScoredCandidate> { if (it.isNearClassicPrime) 2 else if (it.isCoveringZoom) 1 else 0 }
                    .thenBy { it.lens.priceTier }
                    .thenBy { -it.focalRelError }
                    .thenBy { -it.effectiveMaxAperture }
            )!!
        }

        val resolved35 = (chosen.candidateFocalMm * crop).roundToInt().coerceAtLeast(1)
        val wasClamped = clampFNumberWhenSlower && targetFNumber != null && targetFNumber < chosen.effectiveMaxAperture
        val clampedF = targetFNumber?.let { fn ->
            if (wasClamped) max(fn, chosen.effectiveMaxAperture) else fn
        }

        return MatchedLensResult(
            body = body,
            lens = chosen.lens,
            physicalFocalMm = chosen.candidateFocalMm,
            focal35mm = resolved35,
            effectiveMaxAperture = chosen.effectiveMaxAperture,
            clampedFNumber = clampedF,
            digitalCropRatio = null,
            fNumberWasClamped = wasClamped
        )
    }
}
