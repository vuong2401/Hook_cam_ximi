// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class DevicePreset(
    val category: String,
    val label: String,
    val make: String,
    val model: String,
    val watermarkText: String = "",
    val isCustom: Boolean = false
) {
    val bodySpec: CameraBodySpec?
        get() = LensCatalogRepository.resolveCameraBody(make, model)

    val sensorFormat: SensorFormat
        get() = bodySpec?.sensorFormat ?: SensorFormat.PHONE

    val mount: CameraMount
        get() = bodySpec?.mount ?: CameraMount.NONE
}

enum class DeviceGroup {
    CUSTOM,
    PHONE,
    CAMERA
}

object PresetRepository {
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

    private val PHONE_CATEGORIES = setOf(
        "Apple", "Samsung", "Xiaomi", "HUAWEI", "HONOR",
        "OPPO", "OnePlus", "realme", "vivo", "iQOO"
    )

    val builtInPresets: List<DevicePreset> = listOf(
        DevicePreset("Apple", "iPhone Duo", "Apple", "iPhone Duo", "iPhone Duo"),
        DevicePreset("Apple", "iPhone 18 Pro Max", "Apple", "iPhone 18 Pro Max", "iPhone 18 Pro Max"),
        DevicePreset("Apple", "iPhone 7 Plus", "Apple", "iPhone 7 Plus", "iPhone 7 Plus"),

        DevicePreset("Samsung", "Samsung Galaxy Z TriFold", "samsung", "SM-D639B", "Samsung Galaxy Z TriFold"),
        DevicePreset("Samsung", "Samsung Galaxy Z Fold8 Ultra", "samsung", "SM-F976B", "Samsung Galaxy Z Fold8 Ultra"),
        DevicePreset("Samsung", "Samsung Galaxy S26 Ultra", "samsung", "SM-S948B", "Samsung Galaxy S26 Ultra"),
        DevicePreset("Samsung", "Samsung Galaxy Z Flip8", "samsung", "SM-F776B", "Samsung Galaxy Z Flip8"),

        DevicePreset("Xiaomi", "Xiaomi 18 Fold", "Xiaomi", "Xiaomi 18 Fold", "Xiaomi 18 Fold"),
        DevicePreset("Xiaomi", "Xiaomi 18 Pro Max", "Xiaomi", "Xiaomi 18 Pro Max", "Xiaomi 18 Pro Max"),
        DevicePreset("Xiaomi", "Xiaomi 17 Ultra by Leica", "Xiaomi", "Xiaomi 17 Ultra by Leica", "Xiaomi 17 Ultra by Leica"),
        DevicePreset("Xiaomi", "Xiaomi 18", "Xiaomi", "Xiaomi 18", "Xiaomi 18"),

        DevicePreset("HUAWEI", "HUAWEI Mate XT 2", "HUAWEI", "LAP-AL10", "HUAWEI Mate XT 2"),
        DevicePreset("HUAWEI", "HUAWEI Mate X8", "HUAWEI", "SKY-AL00", "HUAWEI Mate X8"),
        DevicePreset("HUAWEI", "HUAWEI Mate 90 Pro Max", "HUAWEI", "CMM-AL10", "HUAWEI Mate 90 Pro Max"),
        DevicePreset("HUAWEI", "HUAWEI Pura 90 Pro Max", "HUAWEI", "SCA-AL00", "HUAWEI Pura 90 Pro Max"),
        DevicePreset("HUAWEI", "HUAWEI Pura X View", "HUAWEI", "VOL-AL00", "HUAWEI Pura X View"),

        DevicePreset("HONOR", "HONOR Magic V6", "HONOR", "PNM-N49", "HONOR Magic V6"),
        DevicePreset("HONOR", "HONOR Magic 9 Pro Max", "HONOR", "WKL-AN20", "HONOR Magic 9 Pro Max"),

        DevicePreset("OPPO", "OPPO Find N6", "OPPO", "OPPO Find N6", "OPPO Find N6"),
        DevicePreset("OPPO", "OPPO Find X10 Pro Max", "OPPO", "OPPO Find X10 Pro Max", "OPPO Find X10 Pro Max"),
        DevicePreset("OPPO", "OPPO Find X9 Ultra", "OPPO", "OPPO Find X9 Ultra", "OPPO Find X9 Ultra"),

        DevicePreset("OnePlus", "OnePlus 16", "OnePlus", "OnePlus 16", "OnePlus 16"),

        DevicePreset("realme", "realme GT 8 Pro", "realme", "realme GT 8 Pro", "realme GT 8 Pro"),

        DevicePreset("vivo", "vivo X Fold6", "vivo", "vivo X Fold6", "vivo X Fold6"),
        DevicePreset("vivo", "vivo X500 Pro Max", "vivo", "vivo X500 Pro Max", "vivo X500 Pro Max"),
        DevicePreset("vivo", "vivo X300 Ultra", "vivo", "vivo X300 Ultra", "vivo X300 Ultra"),

        // iQOO devices write real EXIF Make = "vivo".
        DevicePreset("iQOO", "iQOO 16", "vivo", "iQOO 16", "iQOO 16"),
        DevicePreset("iQOO", "iQOO 15 Ultra", "vivo", "iQOO 15 Ultra", "iQOO 15 Ultra"),

        // EXIF Make invariant: Leica M uses "Leica Camera AG" while SL/Q/D-Lux use "LEICA CAMERA AG".
        DevicePreset("Leica", "Leica M EV1", "Leica Camera AG", "LEICA M EV1", "LEICA M EV1"),
        DevicePreset("Leica", "Leica M11-D", "Leica Camera AG", "LEICA M11-D", "LEICA M11-D"),
        DevicePreset("Leica", "Leica M11-P", "Leica Camera AG", "LEICA M11-P", "LEICA M11-P"),
        DevicePreset("Leica", "Leica M11 Monochrom", "Leica Camera AG", "LEICA M11 Monochrom", "LEICA M11 Monochrom"),
        DevicePreset("Leica", "Leica M11", "Leica Camera AG", "LEICA M11", "LEICA M11"),
        DevicePreset("Leica", "Leica M10-R", "Leica Camera AG", "LEICA M10-R", "LEICA M10-R"),
        DevicePreset("Leica", "Leica M10-P", "Leica Camera AG", "LEICA M10-P", "LEICA M10-P"),
        DevicePreset("Leica", "Leica M10 Monochrom", "Leica Camera AG", "LEICA M10 MONOCHROM", "LEICA M10 MONOCHROM"),
        DevicePreset("Leica", "Leica M10", "Leica Camera AG", "LEICA M10", "LEICA M10"),
        DevicePreset("Leica", "Leica SL3-P", "LEICA CAMERA AG", "LEICA SL3-P", "LEICA SL3-P"),
        DevicePreset("Leica", "Leica SL3", "LEICA CAMERA AG", "LEICA SL3", "LEICA SL3"),
        DevicePreset("Leica", "Leica SL3-S", "LEICA CAMERA AG", "LEICA SL3-S", "LEICA SL3-S"),
        DevicePreset("Leica", "Leica SL2", "LEICA CAMERA AG", "LEICA SL2", "LEICA SL2"),
        DevicePreset("Leica", "Leica SL2-S", "LEICA CAMERA AG", "LEICA SL2-S", "LEICA SL2-S"),
        DevicePreset("Leica", "Leica SL (Typ 601)", "LEICA CAMERA AG", "LEICA SL (Typ 601)", "LEICA SL"),
        DevicePreset("Leica", "Leica Q3 43 Monochrom", "LEICA CAMERA AG", "LEICA Q3 43 MONO", "LEICA Q3 43 Monochrom"),
        DevicePreset("Leica", "Leica Q3 Monochrom", "LEICA CAMERA AG", "LEICA Q3 MONO", "LEICA Q3 Monochrom"),
        DevicePreset("Leica", "Leica Q3 43", "LEICA CAMERA AG", "LEICA Q3 43", "LEICA Q3 43"),
        DevicePreset("Leica", "Leica Q3", "LEICA CAMERA AG", "LEICA Q3", "LEICA Q3"),
        DevicePreset("Leica", "Leica Q2 Monochrom", "LEICA CAMERA AG", "LEICA Q2 MONO", "LEICA Q2 Monochrom"),
        DevicePreset("Leica", "Leica Q2", "LEICA CAMERA AG", "LEICA Q2", "LEICA Q2"),
        DevicePreset("Leica", "Leica Q (Typ 116)", "LEICA CAMERA AG", "LEICA Q (Typ 116)", "LEICA Q"),
        DevicePreset("Leica", "Leica D-Lux 8", "LEICA CAMERA AG", "LEICA D-Lux 8", "LEICA D-LUX 8"),
        DevicePreset("Leica", "Leica D-Lux 7", "LEICA CAMERA AG", "LEICA D-LUX 7", "LEICA D-LUX 7"),
        DevicePreset("Leica", "Leica D-Lux (Typ 109)", "LEICA CAMERA AG", "LEICA D-LUX (Typ 109)", "LEICA D-LUX"),

        DevicePreset("Hasselblad", "Hasselblad 907X & CFV 100C", "Hasselblad", "CFV 100C/907X", "HASSELBLAD 907X & CFV 100C"),
        DevicePreset("Hasselblad", "Hasselblad 907X & CFV II 50C", "Hasselblad", "CFV II 50C/907X", "HASSELBLAD 907X & CFV II 50C"),
        DevicePreset("Hasselblad", "Hasselblad X2D II 100C", "Hasselblad", "X2D II 100C", "HASSELBLAD X2D II 100C"),
        DevicePreset("Hasselblad", "Hasselblad X2D 100C", "Hasselblad", "X2D 100C", "HASSELBLAD X2D 100C"),
        DevicePreset("Hasselblad", "Hasselblad X1D II 50C", "Hasselblad", "X1D II 50C", "HASSELBLAD X1D II 50C"),

        DevicePreset("Sony", "Sony α1 II", "SONY", "ILCE-1M2", "SONY α1 II"),
        DevicePreset("Sony", "Sony α1", "SONY", "ILCE-1", "SONY α1"),
        DevicePreset("Sony", "Sony α9 III", "SONY", "ILCE-9M3", "SONY α9 III"),
        DevicePreset("Sony", "Sony α9 II", "SONY", "ILCE-9M2", "SONY α9 II"),
        DevicePreset("Sony", "Sony α9", "SONY", "ILCE-9", "SONY α9"),
        DevicePreset("Sony", "Sony RX1R III", "SONY", "DSC-RX1RM3", "SONY RX1R III"),
        DevicePreset("Sony", "Sony RX1R II", "SONY", "DSC-RX1RM2", "SONY RX1R II"),
        DevicePreset("Sony", "Sony RX1R", "SONY", "DSC-RX1R", "SONY RX1R"),
        DevicePreset("Sony", "Sony FX5", "SONY", "ILME-FX5", "SONY FX5"),
        DevicePreset("Sony", "Sony FX3A", "SONY", "ILME-FX3A", "SONY FX3A"),
        DevicePreset("Sony", "Sony FX3", "SONY", "ILME-FX3", "SONY FX3"),
        DevicePreset("Sony", "Sony FX2", "SONY", "ILME-FX2", "SONY FX2"),
        DevicePreset("Sony", "Sony FX30", "SONY", "ILME-FX30", "SONY FX30"),
        DevicePreset("Sony", "Sony α7R VI", "SONY", "ILCE-7RM6", "SONY α7R VI"),
        DevicePreset("Sony", "Sony α7R V", "SONY", "ILCE-7RM5", "SONY α7R V"),
        DevicePreset("Sony", "Sony α7R IV", "SONY", "ILCE-7RM4", "SONY α7R IV"),
        DevicePreset("Sony", "Sony α7S III", "SONY", "ILCE-7SM3", "SONY α7S III"),
        DevicePreset("Sony", "Sony α7S II", "SONY", "ILCE-7SM2", "SONY α7S II"),
        DevicePreset("Sony", "Sony α7S", "SONY", "ILCE-7S", "SONY α7S"),
        DevicePreset("Sony", "Sony α7 V", "SONY", "ILCE-7M5", "SONY α7 V"),
        DevicePreset("Sony", "Sony α7 IV", "SONY", "ILCE-7M4", "SONY α7 IV"),
        DevicePreset("Sony", "Sony α7 III", "SONY", "ILCE-7M3", "SONY α7 III"),
        DevicePreset("Sony", "Sony α7CR", "SONY", "ILCE-7CR", "SONY α7CR"),
        DevicePreset("Sony", "Sony α7C II", "SONY", "ILCE-7CM2", "SONY α7C II"),
        DevicePreset("Sony", "Sony α7C", "SONY", "ILCE-7C", "SONY α7C"),
        DevicePreset("Sony", "Sony ZV-E1", "SONY", "ZV-E1", "SONY ZV-E1"),
        DevicePreset("Sony", "Sony α6700", "SONY", "ILCE-6700", "SONY α6700"),
        DevicePreset("Sony", "Sony α6600", "SONY", "ILCE-6600", "SONY α6600"),
        DevicePreset("Sony", "Sony α6500", "SONY", "ILCE-6500", "SONY α6500"),
        DevicePreset("Sony", "Sony ZV-E10 II", "SONY", "ZV-E10M2", "SONY ZV-E10 II"),

        DevicePreset("Canon", "Canon EOS R1", "Canon", "Canon EOS R1", "Canon EOS R1"),
        DevicePreset("Canon", "Canon EOS R3", "Canon", "Canon EOS R3", "Canon EOS R3"),
        DevicePreset("Canon", "Canon EOS R5 Mark II", "Canon", "Canon EOS R5m2", "Canon EOS R5 Mark II"),
        DevicePreset("Canon", "Canon EOS R5", "Canon", "Canon EOS R5", "Canon EOS R5"),
        DevicePreset("Canon", "Canon EOS R6 Mark III", "Canon", "Canon EOS R6 Mark III", "Canon EOS R6 Mark III"),
        DevicePreset("Canon", "Canon EOS R6 V", "Canon", "Canon EOS R6 V", "Canon EOS R6 V"),
        DevicePreset("Canon", "Canon EOS R6 Mark II", "Canon", "Canon EOS R6m2", "Canon EOS R6 Mark II"),
        DevicePreset("Canon", "Canon EOS R6", "Canon", "Canon EOS R6", "Canon EOS R6"),
        DevicePreset("Canon", "Canon EOS R8 Mark II", "Canon", "Canon EOS R8 Mark II", "Canon EOS R8 Mark II"),
        DevicePreset("Canon", "Canon EOS R8", "Canon", "Canon EOS R8", "Canon EOS R8"),
        DevicePreset("Canon", "Canon EOS R7", "Canon", "Canon EOS R7", "Canon EOS R7"),
        DevicePreset("Canon", "Canon EOS R50 V", "Canon", "Canon EOS R50 V", "Canon EOS R50 V"),

        DevicePreset("Nikon", "Nikon Z9", "NIKON CORPORATION", "NIKON Z 9", "Nikon Z9"),
        DevicePreset("Nikon", "Nikon Z8", "NIKON CORPORATION", "NIKON Z 8", "Nikon Z8"),
        DevicePreset("Nikon", "Nikon Z7II", "NIKON CORPORATION", "NIKON Z 7_2", "Nikon Z7II"),
        DevicePreset("Nikon", "Nikon Z7", "NIKON CORPORATION", "NIKON Z 7", "Nikon Z7"),
        DevicePreset("Nikon", "Nikon ZR", "NIKON CORPORATION", "NIKON ZR", "Nikon ZR"),
        DevicePreset("Nikon", "Nikon Z6III", "NIKON CORPORATION", "NIKON Z6_3", "Nikon Z6III"),
        DevicePreset("Nikon", "Nikon Z6II", "NIKON CORPORATION", "NIKON Z 6_2", "Nikon Z6II"),
        DevicePreset("Nikon", "Nikon Z6", "NIKON CORPORATION", "NIKON Z 6", "Nikon Z6"),
        DevicePreset("Nikon", "Nikon Zf", "NIKON CORPORATION", "NIKON Z f", "Nikon Zf"),
        DevicePreset("Nikon", "Nikon Z5II", "NIKON CORPORATION", "NIKON Z5_2", "Nikon Z5II"),
        DevicePreset("Nikon", "Nikon Z5", "NIKON CORPORATION", "NIKON Z 5", "Nikon Z5"),
        DevicePreset("Nikon", "Nikon Z50II", "NIKON CORPORATION", "NIKON Z50_2", "Nikon Z50II"),

        DevicePreset("Fujifilm", "Fujifilm GFX100 II", "FUJIFILM", "GFX100 II", "FUJIFILM GFX100 II"),
        DevicePreset("Fujifilm", "Fujifilm GFX100", "FUJIFILM", "GFX100", "FUJIFILM GFX100"),
        DevicePreset("Fujifilm", "Fujifilm GFX100RF", "FUJIFILM", "GFX100RF", "FUJIFILM GFX100RF"),
        DevicePreset("Fujifilm", "Fujifilm GFX100S II", "FUJIFILM", "GFX100S II", "FUJIFILM GFX100S II"),
        DevicePreset("Fujifilm", "Fujifilm GFX100S", "FUJIFILM", "GFX100S", "FUJIFILM GFX100S"),
        DevicePreset("Fujifilm", "Fujifilm GFX50S II", "FUJIFILM", "GFX50S II", "FUJIFILM GFX50S II"),
        DevicePreset("Fujifilm", "Fujifilm GFX50S", "FUJIFILM", "GFX 50S", "FUJIFILM GFX50S"),
        DevicePreset("Fujifilm", "Fujifilm X-H2S", "FUJIFILM", "X-H2S", "FUJIFILM X-H2S"),
        DevicePreset("Fujifilm", "Fujifilm X-H2", "FUJIFILM", "X-H2", "FUJIFILM X-H2"),
        DevicePreset("Fujifilm", "Fujifilm X-H1", "FUJIFILM", "X-H1", "FUJIFILM X-H1"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro3", "FUJIFILM", "X-Pro3", "FUJIFILM X-Pro3"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro2", "FUJIFILM", "X-Pro2", "FUJIFILM X-Pro2"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro1", "FUJIFILM", "X-Pro1", "FUJIFILM X-Pro1"),
        DevicePreset("Fujifilm", "Fujifilm X-T6", "FUJIFILM", "X-T6", "FUJIFILM X-T6"),
        DevicePreset("Fujifilm", "Fujifilm X-T5", "FUJIFILM", "X-T5", "FUJIFILM X-T5"),
        DevicePreset("Fujifilm", "Fujifilm X-T4", "FUJIFILM", "X-T4", "FUJIFILM X-T4"),
        DevicePreset("Fujifilm", "Fujifilm X100VI", "FUJIFILM", "X100VI", "FUJIFILM X100VI"),
        DevicePreset("Fujifilm", "Fujifilm X100V", "FUJIFILM", "X100V", "FUJIFILM X100V"),
        DevicePreset("Fujifilm", "Fujifilm X100F", "FUJIFILM", "X100F", "FUJIFILM X100F"),
        DevicePreset("Fujifilm", "Fujifilm X-E5", "FUJIFILM", "X-E5", "FUJIFILM X-E5"),
        DevicePreset("Fujifilm", "Fujifilm X-E4", "FUJIFILM", "X-E4", "FUJIFILM X-E4"),
        DevicePreset("Fujifilm", "Fujifilm X-E3", "FUJIFILM", "X-E3", "FUJIFILM X-E3"),
        DevicePreset("Fujifilm", "Fujifilm X-T50", "FUJIFILM", "X-T50", "FUJIFILM X-T50"),
        DevicePreset("Fujifilm", "Fujifilm X-T30 III", "FUJIFILM", "X-T30 III", "FUJIFILM X-T30 III"),
        DevicePreset("Fujifilm", "Fujifilm X-T30 II", "FUJIFILM", "X-T30 II", "FUJIFILM X-T30 II"),
        DevicePreset("Fujifilm", "Fujifilm X-S20", "FUJIFILM", "X-S20", "FUJIFILM X-S20"),
        DevicePreset("Fujifilm", "Fujifilm X-S10", "FUJIFILM", "X-S10", "FUJIFILM X-S10"),
        DevicePreset("Fujifilm", "Fujifilm X-M5", "FUJIFILM", "X-M5", "FUJIFILM X-M5"),
        DevicePreset("Fujifilm", "Fujifilm X half", "FUJIFILM", "X-HF1", "FUJIFILM X half"),

        DevicePreset("Ricoh", "Ricoh GR IV Monochrome", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV Monochrome", "RICOH GR IV Monochrome"),
        DevicePreset("Ricoh", "Ricoh GR IV HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV HDF", "RICOH GR IV HDF"),
        DevicePreset("Ricoh", "Ricoh GR IV", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV", "RICOH GR IV"),
        DevicePreset("Ricoh", "Ricoh GR III HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR III HDF", "RICOH GR III HDF"),
        DevicePreset("Ricoh", "Ricoh GR III", "RICOH IMAGING COMPANY, LTD.", "RICOH GR III", "RICOH GR III"),
        DevicePreset("Ricoh", "Ricoh GR II", "RICOH IMAGING COMPANY, LTD.", "GR II", "RICOH GR II"),
        DevicePreset("Ricoh", "Ricoh GR IIIx HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IIIx HDF", "RICOH GR IIIx HDF"),
        DevicePreset("Ricoh", "Ricoh GR IIIx", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IIIx", "RICOH GR IIIx"),

        DevicePreset("Panasonic", "LUMIX S1H", "Panasonic", "DC-S1H", "LUMIX S1H"),
        DevicePreset("Panasonic", "LUMIX S1RII", "Panasonic", "DC-S1RM2", "LUMIX S1RII"),
        DevicePreset("Panasonic", "LUMIX S1R", "Panasonic", "DC-S1R", "LUMIX S1R"),
        DevicePreset("Panasonic", "LUMIX S1II", "Panasonic", "DC-S1M2", "LUMIX S1II"),
        DevicePreset("Panasonic", "LUMIX S1IIE", "Panasonic", "DC-S1M2ES", "LUMIX S1IIE"),
        DevicePreset("Panasonic", "LUMIX S1", "Panasonic", "DC-S1", "LUMIX S1"),
        DevicePreset("Panasonic", "LUMIX S5IIX", "Panasonic", "DC-S5M2X", "LUMIX S5IIX"),
        DevicePreset("Panasonic", "LUMIX S5II", "Panasonic", "DC-S5M2", "LUMIX S5II"),
        DevicePreset("Panasonic", "LUMIX S5", "Panasonic", "DC-S5", "LUMIX S5"),
        DevicePreset("Panasonic", "LUMIX S9", "Panasonic", "DC-S9", "LUMIX S9"),
        DevicePreset("Panasonic", "LUMIX GH7", "Panasonic", "DC-GH7", "LUMIX GH7"),
        DevicePreset("Panasonic", "LUMIX GH6", "Panasonic", "DC-GH6", "LUMIX GH6"),
        DevicePreset("Panasonic", "LUMIX GH5M2", "Panasonic", "DC-GH5M2", "LUMIX GH5M2"),
        DevicePreset("Panasonic", "LUMIX G9II", "Panasonic", "DC-G9M2", "LUMIX G9II"),
        DevicePreset("Panasonic", "LUMIX G9", "Panasonic", "DC-G9", "LUMIX G9"),
        DevicePreset("Panasonic", "LUMIX L10", "Panasonic", "DC-L10", "LUMIX L10")
    )

    fun loadCustomPresets(prefs: SharedPreferences): List<DevicePreset> {
        val raw = prefs.getString(KEY_CUSTOM_PRESETS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        DevicePreset(
                            category = "Tự tạo",
                            label = obj.optString("label"),
                            make = obj.optString("make"),
                            model = obj.optString("model"),
                            watermarkText = obj.optString("wm", ""),
                            isCustom = true
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveCustomPreset(prefs: SharedPreferences, preset: DevicePreset) {
        val current = loadCustomPresets(prefs).filterNot { it.label == preset.label }.toMutableList()
        current.add(0, preset.copy(category = "Tự tạo", isCustom = true))
        persistCustomPresets(prefs, current)
    }

    fun deleteCustomPreset(prefs: SharedPreferences, label: String) {
        val current = loadCustomPresets(prefs).filterNot { it.label == label }
        persistCustomPresets(prefs, current)
    }

    private fun persistCustomPresets(prefs: SharedPreferences, list: List<DevicePreset>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("label", p.label)
                    put("make", p.make)
                    put("model", p.model)
                    put("wm", p.watermarkText)
                }
            )
        }
        prefs.edit().putString(KEY_CUSTOM_PRESETS, arr.toString()).apply()
    }

    fun allPresets(prefs: SharedPreferences): List<DevicePreset> =
        loadCustomPresets(prefs) + builtInPresets

    fun resolveGroup(preset: DevicePreset): DeviceGroup = when {
        preset.isCustom || preset.category == "Tự tạo" -> DeviceGroup.CUSTOM
        preset.category in PHONE_CATEGORIES -> DeviceGroup.PHONE
        else -> DeviceGroup.CAMERA
    }

    fun groupsWithPresets(prefs: SharedPreferences): Map<DeviceGroup, List<DevicePreset>> {
        val grouped = allPresets(prefs).groupBy { resolveGroup(it) }
        return buildMap {
            grouped[DeviceGroup.CUSTOM]?.takeIf { it.isNotEmpty() }?.let { put(DeviceGroup.CUSTOM, it) }
            grouped[DeviceGroup.PHONE]?.takeIf { it.isNotEmpty() }?.let { put(DeviceGroup.PHONE, it) }
            grouped[DeviceGroup.CAMERA]?.takeIf { it.isNotEmpty() }?.let { put(DeviceGroup.CAMERA, it) }
        }
    }
}
