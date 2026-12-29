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
        // Apple (Make chuẩn iOS: "Apple" | Phân khúc: Duo -> Pro Max -> Classic)
        DevicePreset("Apple", "iPhone Duo", "Apple", "iPhone Duo", "iPhone Duo"),
        DevicePreset("Apple", "iPhone 18 Pro Max", "Apple", "iPhone 18 Pro Max", "iPhone 18 Pro Max"),
        DevicePreset("Apple", "iPhone 7 Plus", "Apple", "iPhone 7 Plus", "iPhone 7 Plus"),

        // Samsung (Make: "samsung" | Model: mã phần cứng Global | Phân khúc: TriFold -> Fold Ultra -> S Ultra -> Flip)
        DevicePreset("Samsung", "Samsung Galaxy Z TriFold", "samsung", "SM-D639B", "Samsung Galaxy Z TriFold"),
        DevicePreset("Samsung", "Samsung Galaxy Z Fold8 Ultra", "samsung", "SM-F976B", "Samsung Galaxy Z Fold8 Ultra"),
        DevicePreset("Samsung", "Samsung Galaxy S26 Ultra", "samsung", "SM-S948B", "Samsung Galaxy S26 Ultra"),
        DevicePreset("Samsung", "Samsung Galaxy Z Flip8", "samsung", "SM-F776B", "Samsung Galaxy Z Flip8"),

        // Xiaomi (Make: "Xiaomi" | Phân khúc: Fold -> Pro Max -> Ultra -> Standard)
        DevicePreset("Xiaomi", "Xiaomi 18 Fold", "Xiaomi", "Xiaomi 18 Fold", "Xiaomi 18 Fold"),
        DevicePreset("Xiaomi", "Xiaomi 18 Pro Max", "Xiaomi", "Xiaomi 18 Pro Max", "Xiaomi 18 Pro Max"),
        DevicePreset("Xiaomi", "Xiaomi 17 Ultra by Leica", "Xiaomi", "Xiaomi 17 Ultra by Leica", "Xiaomi 17 Ultra by Leica"),
        DevicePreset("Xiaomi", "Xiaomi 18", "Xiaomi", "Xiaomi 18", "Xiaomi 18"),

        // HUAWEI (Make: "HUAWEI" | Model: mã phần cứng HarmonyOS | Phân khúc: Mate XT -> Mate X -> Mate -> Pura -> Pura X)
        DevicePreset("HUAWEI", "HUAWEI Mate XT 2", "HUAWEI", "LAP-AL10", "HUAWEI Mate XT 2"),
        DevicePreset("HUAWEI", "HUAWEI Mate X8", "HUAWEI", "SKY-AL00", "HUAWEI Mate X8"),
        DevicePreset("HUAWEI", "HUAWEI Mate 90 Pro Max", "HUAWEI", "CMM-AL10", "HUAWEI Mate 90 Pro Max"),
        DevicePreset("HUAWEI", "HUAWEI Pura 90 Pro Max", "HUAWEI", "SCA-AL00", "HUAWEI Pura 90 Pro Max"),
        DevicePreset("HUAWEI", "HUAWEI Pura X View", "HUAWEI", "VOL-AL00", "HUAWEI Pura X View"),

        // HONOR (Make: "HONOR" | Model: mã phần cứng MagicOS | Phân khúc: Magic V -> Magic Pro Max)
        DevicePreset("HONOR", "HONOR Magic V6", "HONOR", "PNM-N49", "HONOR Magic V6"),
        DevicePreset("HONOR", "HONOR Magic 9 Pro Max", "HONOR", "WKL-AN20", "HONOR Magic 9 Pro Max"),

        // OPPO (Make: "OPPO" | Phân khúc: Find N -> Find X10 -> Find X9)
        DevicePreset("OPPO", "OPPO Find N6", "OPPO", "OPPO Find N6", "OPPO Find N6"),
        DevicePreset("OPPO", "OPPO Find X10 Pro Max", "OPPO", "OPPO Find X10 Pro Max", "OPPO Find X10 Pro Max"),
        DevicePreset("OPPO", "OPPO Find X9 Ultra", "OPPO", "OPPO Find X9 Ultra", "OPPO Find X9 Ultra"),

        // OnePlus (Make: "OnePlus")
        DevicePreset("OnePlus", "OnePlus 16", "OnePlus", "OnePlus 16", "OnePlus 16"),

        // realme (Make: "realme" | Model chuẩn EXIF: "realme GT 8 Pro")
        DevicePreset("realme", "realme GT 8 Pro", "realme", "realme GT 8 Pro", "realme GT 8 Pro"),

        // vivo (Make: "vivo" | Phân khúc: X Fold -> X500 -> X300)
        DevicePreset("vivo", "vivo X Fold6", "vivo", "vivo X Fold6", "vivo X Fold6"),
        DevicePreset("vivo", "vivo X500 Pro Max", "vivo", "vivo X500 Pro Max", "vivo X500 Pro Max"),
        DevicePreset("vivo", "vivo X300 Ultra", "vivo", "vivo X300 Ultra", "vivo X300 Ultra"),

        // iQOO (Make thực tế trên máy: "vivo" | Model & Watermark: "iQOO ...")
        DevicePreset("iQOO", "iQOO 16", "vivo", "iQOO 16", "iQOO 16"),
        DevicePreset("iQOO", "iQOO 15 Ultra", "vivo", "iQOO 15 Ultra", "iQOO 15 Ultra"),

        // Leica (Phân khúc: M -> SL -> Q -> D-Lux | M: "Leica Camera AG", SL/Q/D-Lux: "LEICA CAMERA AG")
        // -- Dòng M (3 đời: M11/M EV1 -> M10 -> M Typ 240)
        DevicePreset("Leica", "Leica M EV1", "Leica Camera AG", "LEICA M EV1", "LEICA M EV1"),
        DevicePreset("Leica", "Leica M11-D", "Leica Camera AG", "LEICA M11-D", "LEICA M11-D"), // inferred EXIF
        DevicePreset("Leica", "Leica M11-P", "Leica Camera AG", "LEICA M11-P", "LEICA M11-P"),
        DevicePreset("Leica", "Leica M11 Monochrom", "Leica Camera AG", "LEICA M11 Monochrom", "LEICA M11 Monochrom"),
        DevicePreset("Leica", "Leica M11", "Leica Camera AG", "LEICA M11", "LEICA M11"),
        DevicePreset("Leica", "Leica M10-R", "Leica Camera AG", "LEICA M10-R", "LEICA M10-R"),
        DevicePreset("Leica", "Leica M10-P", "Leica Camera AG", "LEICA M10-P", "LEICA M10-P"),
        DevicePreset("Leica", "Leica M10 Monochrom", "Leica Camera AG", "LEICA M10 MONOCHROM", "LEICA M10 MONOCHROM"),
        DevicePreset("Leica", "Leica M10", "Leica Camera AG", "LEICA M10", "LEICA M10"),
        // -- Dòng SL (3 đời: SL3 -> SL2 -> SL Typ 601)
        DevicePreset("Leica", "Leica SL3-P", "LEICA CAMERA AG", "LEICA SL3-P", "LEICA SL3-P"),
        DevicePreset("Leica", "Leica SL3", "LEICA CAMERA AG", "LEICA SL3", "LEICA SL3"),
        DevicePreset("Leica", "Leica SL3-S", "LEICA CAMERA AG", "LEICA SL3-S", "LEICA SL3-S"),
        DevicePreset("Leica", "Leica SL2", "LEICA CAMERA AG", "LEICA SL2", "LEICA SL2"),
        DevicePreset("Leica", "Leica SL2-S", "LEICA CAMERA AG", "LEICA SL2-S", "LEICA SL2-S"),
        DevicePreset("Leica", "Leica SL (Typ 601)", "LEICA CAMERA AG", "LEICA SL (Typ 601)", "LEICA SL"),
        // -- Dòng Q (3 đời: Q3 -> Q2 -> Q Typ 116)
        DevicePreset("Leica", "Leica Q3 43 Monochrom", "LEICA CAMERA AG", "LEICA Q3 43 MONO", "LEICA Q3 43 Monochrom"), // inferred EXIF
        DevicePreset("Leica", "Leica Q3 Monochrom", "LEICA CAMERA AG", "LEICA Q3 MONO", "LEICA Q3 Monochrom"), // inferred EXIF
        DevicePreset("Leica", "Leica Q3 43", "LEICA CAMERA AG", "LEICA Q3 43", "LEICA Q3 43"),
        DevicePreset("Leica", "Leica Q3", "LEICA CAMERA AG", "LEICA Q3", "LEICA Q3"),
        DevicePreset("Leica", "Leica Q2 Monochrom", "LEICA CAMERA AG", "LEICA Q2 MONO", "LEICA Q2 Monochrom"),
        DevicePreset("Leica", "Leica Q2", "LEICA CAMERA AG", "LEICA Q2", "LEICA Q2"),
        DevicePreset("Leica", "Leica Q (Typ 116)", "LEICA CAMERA AG", "LEICA Q (Typ 116)", "LEICA Q"),
        // -- Dòng D-Lux (3 đời: D-Lux 8 -> D-Lux 7 -> D-Lux Typ 109)
        DevicePreset("Leica", "Leica D-Lux 8", "LEICA CAMERA AG", "LEICA D-Lux 8", "LEICA D-LUX 8"),
        DevicePreset("Leica", "Leica D-Lux 7", "LEICA CAMERA AG", "LEICA D-LUX 7", "LEICA D-LUX 7"),
        DevicePreset("Leica", "Leica D-Lux (Typ 109)", "LEICA CAMERA AG", "LEICA D-LUX (Typ 109)", "LEICA D-LUX"),

        // Hasselblad (Phân khúc: 907X & CFV -> X-Series | Make: "Hasselblad")
        // -- Dòng 907X & CFV (2 đời)
        DevicePreset("Hasselblad", "Hasselblad 907X & CFV 100C", "Hasselblad", "CFV 100C/907X", "HASSELBLAD 907X & CFV 100C"),
        DevicePreset("Hasselblad", "Hasselblad 907X & CFV II 50C", "Hasselblad", "CFV II 50C/907X", "HASSELBLAD 907X & CFV II 50C"),
        // -- Dòng X (3 đời mới nhất: X2D II 100C -> X2D 100C -> X1D II 50C)
        DevicePreset("Hasselblad", "Hasselblad X2D II 100C", "Hasselblad", "X2D II 100C", "HASSELBLAD X2D II 100C"),
        DevicePreset("Hasselblad", "Hasselblad X2D 100C", "Hasselblad", "X2D 100C", "HASSELBLAD X2D 100C"),
        DevicePreset("Hasselblad", "Hasselblad X1D II 50C", "Hasselblad", "X1D II 50C", "HASSELBLAD X1D II 50C"),

        // Sony (Phân khúc: α1 -> α9 -> RX1R -> FX -> α7R -> α7S -> α7 -> α7C -> ZV-E1 -> α6xxx -> ZV-E10)
        // -- Dòng α1 (2 đời)
        DevicePreset("Sony", "Sony α1 II", "SONY", "ILCE-1M2", "SONY α1 II"),
        DevicePreset("Sony", "Sony α1", "SONY", "ILCE-1", "SONY α1"),
        // -- Dòng α9 (3 đời)
        DevicePreset("Sony", "Sony α9 III", "SONY", "ILCE-9M3", "SONY α9 III"),
        DevicePreset("Sony", "Sony α9 II", "SONY", "ILCE-9M2", "SONY α9 II"),
        DevicePreset("Sony", "Sony α9", "SONY", "ILCE-9", "SONY α9"),
        // -- Dòng RX1R (3 đời)
        DevicePreset("Sony", "Sony RX1R III", "SONY", "DSC-RX1RM3", "SONY RX1R III"),
        DevicePreset("Sony", "Sony RX1R II", "SONY", "DSC-RX1RM2", "SONY RX1R II"),
        DevicePreset("Sony", "Sony RX1R", "SONY", "DSC-RX1R", "SONY RX1R"),
        // -- Dòng Cinema Line FX compact (FX5 -> FX3A/FX3 -> FX2 -> FX30)
        DevicePreset("Sony", "Sony FX5", "SONY", "ILME-FX5", "SONY FX5"), // inferred EXIF
        DevicePreset("Sony", "Sony FX3A", "SONY", "ILME-FX3A", "SONY FX3A"),
        DevicePreset("Sony", "Sony FX3", "SONY", "ILME-FX3", "SONY FX3"),
        DevicePreset("Sony", "Sony FX2", "SONY", "ILME-FX2", "SONY FX2"),
        DevicePreset("Sony", "Sony FX30", "SONY", "ILME-FX30", "SONY FX30"),
        // -- Dòng α7R (3 đời mới nhất: VI -> V -> IV)
        DevicePreset("Sony", "Sony α7R VI", "SONY", "ILCE-7RM6", "SONY α7R VI"),
        DevicePreset("Sony", "Sony α7R V", "SONY", "ILCE-7RM5", "SONY α7R V"),
        DevicePreset("Sony", "Sony α7R IV", "SONY", "ILCE-7RM4", "SONY α7R IV"),
        // -- Dòng α7S (3 đời: III -> II -> I)
        DevicePreset("Sony", "Sony α7S III", "SONY", "ILCE-7SM3", "SONY α7S III"),
        DevicePreset("Sony", "Sony α7S II", "SONY", "ILCE-7SM2", "SONY α7S II"),
        DevicePreset("Sony", "Sony α7S", "SONY", "ILCE-7S", "SONY α7S"),
        // -- Dòng α7 (3 đời mới nhất: V -> IV -> III)
        DevicePreset("Sony", "Sony α7 V", "SONY", "ILCE-7M5", "SONY α7 V"),
        DevicePreset("Sony", "Sony α7 IV", "SONY", "ILCE-7M4", "SONY α7 IV"),
        DevicePreset("Sony", "Sony α7 III", "SONY", "ILCE-7M3", "SONY α7 III"),
        // -- Dòng α7C (α7CR -> α7C II -> α7C)
        DevicePreset("Sony", "Sony α7CR", "SONY", "ILCE-7CR", "SONY α7CR"),
        DevicePreset("Sony", "Sony α7C II", "SONY", "ILCE-7CM2", "SONY α7C II"),
        DevicePreset("Sony", "Sony α7C", "SONY", "ILCE-7C", "SONY α7C"),
        // -- Dòng ZV-E1 (1 đời)
        DevicePreset("Sony", "Sony ZV-E1", "SONY", "ZV-E1", "SONY ZV-E1"),
        // -- Dòng α6xxx Flagship APS-C (3 đời >= 20tr: α6700 -> α6600 -> α6500)
        DevicePreset("Sony", "Sony α6700", "SONY", "ILCE-6700", "SONY α6700"),
        DevicePreset("Sony", "Sony α6600", "SONY", "ILCE-6600", "SONY α6600"),
        DevicePreset("Sony", "Sony α6500", "SONY", "ILCE-6500", "SONY α6500"),
        // -- Dòng ZV-E10 (Chỉ giữ đời II >= 20tr; bỏ ZV-E10 đời 1 < 20tr)
        DevicePreset("Sony", "Sony ZV-E10 II", "SONY", "ZV-E10M2", "SONY ZV-E10 II"),

        // Canon (Phân khúc: R1 -> R3 -> R5 -> R6 -> R8 -> R7 -> R50 V)
        // -- Dòng EOS R1 (1 đời)
        DevicePreset("Canon", "Canon EOS R1", "Canon", "Canon EOS R1", "Canon EOS R1"),
        // -- Dòng EOS R3 (1 đời)
        DevicePreset("Canon", "Canon EOS R3", "Canon", "Canon EOS R3", "Canon EOS R3"),
        // -- Dòng EOS R5 (2 đời)
        DevicePreset("Canon", "Canon EOS R5 Mark II", "Canon", "Canon EOS R5m2", "Canon EOS R5 Mark II"),
        DevicePreset("Canon", "Canon EOS R5", "Canon", "Canon EOS R5", "Canon EOS R5"),
        // -- Dòng EOS R6 (3 đời + biến thể video R6 V)
        DevicePreset("Canon", "Canon EOS R6 Mark III", "Canon", "Canon EOS R6 Mark III", "Canon EOS R6 Mark III"),
        DevicePreset("Canon", "Canon EOS R6 V", "Canon", "Canon EOS R6 V", "Canon EOS R6 V"), // inferred EXIF
        DevicePreset("Canon", "Canon EOS R6 Mark II", "Canon", "Canon EOS R6m2", "Canon EOS R6 Mark II"),
        DevicePreset("Canon", "Canon EOS R6", "Canon", "Canon EOS R6", "Canon EOS R6"),
        // -- Dòng EOS R8 (2 đời)
        DevicePreset("Canon", "Canon EOS R8 Mark II", "Canon", "Canon EOS R8 Mark II", "Canon EOS R8 Mark II"), // inferred EXIF
        DevicePreset("Canon", "Canon EOS R8", "Canon", "Canon EOS R8", "Canon EOS R8"),
        // -- Dòng EOS R7 (1 đời)
        DevicePreset("Canon", "Canon EOS R7", "Canon", "Canon EOS R7", "Canon EOS R7"),
        // -- Dòng EOS R50 V (Chỉ giữ R50 V >= 20tr; bỏ EOS R50 < 20tr)
        DevicePreset("Canon", "Canon EOS R50 V", "Canon", "Canon EOS R50 V", "Canon EOS R50 V"), // inferred EXIF

        // Nikon (Phân khúc: Z9 -> Z8 -> Z7 -> ZR -> Z6 -> Zf -> Z5 -> Z50 | Lưu ý dấu cách sau Z)
        // -- Dòng Z9 (1 đời)
        DevicePreset("Nikon", "Nikon Z9", "NIKON CORPORATION", "NIKON Z 9", "Nikon Z9"),
        // -- Dòng Z8 (1 đời)
        DevicePreset("Nikon", "Nikon Z8", "NIKON CORPORATION", "NIKON Z 8", "Nikon Z8"),
        // -- Dòng Z7 (2 đời)
        DevicePreset("Nikon", "Nikon Z7II", "NIKON CORPORATION", "NIKON Z 7_2", "Nikon Z7II"),
        DevicePreset("Nikon", "Nikon Z7", "NIKON CORPORATION", "NIKON Z 7", "Nikon Z7"),
        // -- Dòng ZR (1 đời)
        DevicePreset("Nikon", "Nikon ZR", "NIKON CORPORATION", "NIKON ZR", "Nikon ZR"),
        // -- Dòng Z6 (3 đời: Z6III không cách sau Z; Z6II & Z6 có cách sau Z)
        DevicePreset("Nikon", "Nikon Z6III", "NIKON CORPORATION", "NIKON Z6_3", "Nikon Z6III"),
        DevicePreset("Nikon", "Nikon Z6II", "NIKON CORPORATION", "NIKON Z 6_2", "Nikon Z6II"),
        DevicePreset("Nikon", "Nikon Z6", "NIKON CORPORATION", "NIKON Z 6", "Nikon Z6"),
        // -- Dòng Zf (1 đời)
        DevicePreset("Nikon", "Nikon Zf", "NIKON CORPORATION", "NIKON Z f", "Nikon Zf"),
        // -- Dòng Z5 (2 đời: Z5II không cách sau Z; Z5 có cách sau Z)
        DevicePreset("Nikon", "Nikon Z5II", "NIKON CORPORATION", "NIKON Z5_2", "Nikon Z5II"),
        DevicePreset("Nikon", "Nikon Z5", "NIKON CORPORATION", "NIKON Z 5", "Nikon Z5"),
        // -- Dòng Z50 (Chỉ giữ Z50II >= 20tr; bỏ Z50 đời 1 < 20tr)
        DevicePreset("Nikon", "Nikon Z50II", "NIKON CORPORATION", "NIKON Z50_2", "Nikon Z50II"),

        // Fujifilm (Phân khúc: GFX100 -> GFX50S -> X-H -> X-Pro -> X-T -> X100 -> X-E -> X-Txx -> X-S -> X-M -> X half)
        // -- Dòng GFX100 (GFX100 II/I -> GFX100RF -> GFX100S II/I)
        DevicePreset("Fujifilm", "Fujifilm GFX100 II", "FUJIFILM", "GFX100 II", "FUJIFILM GFX100 II"),
        DevicePreset("Fujifilm", "Fujifilm GFX100", "FUJIFILM", "GFX100", "FUJIFILM GFX100"),
        DevicePreset("Fujifilm", "Fujifilm GFX100RF", "FUJIFILM", "GFX100RF", "FUJIFILM GFX100RF"),
        DevicePreset("Fujifilm", "Fujifilm GFX100S II", "FUJIFILM", "GFX100S II", "FUJIFILM GFX100S II"),
        DevicePreset("Fujifilm", "Fujifilm GFX100S", "FUJIFILM", "GFX100S", "FUJIFILM GFX100S"),
        // -- Dòng GFX50S (2 đời)
        DevicePreset("Fujifilm", "Fujifilm GFX50S II", "FUJIFILM", "GFX50S II", "FUJIFILM GFX50S II"),
        DevicePreset("Fujifilm", "Fujifilm GFX50S", "FUJIFILM", "GFX 50S", "FUJIFILM GFX50S"),
        // -- Dòng X-H (X-H2S -> X-H2 -> X-H1)
        DevicePreset("Fujifilm", "Fujifilm X-H2S", "FUJIFILM", "X-H2S", "FUJIFILM X-H2S"),
        DevicePreset("Fujifilm", "Fujifilm X-H2", "FUJIFILM", "X-H2", "FUJIFILM X-H2"),
        DevicePreset("Fujifilm", "Fujifilm X-H1", "FUJIFILM", "X-H1", "FUJIFILM X-H1"),
        // -- Dòng X-Pro (3 đời: X-Pro3 -> X-Pro2 -> X-Pro1)
        DevicePreset("Fujifilm", "Fujifilm X-Pro3", "FUJIFILM", "X-Pro3", "FUJIFILM X-Pro3"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro2", "FUJIFILM", "X-Pro2", "FUJIFILM X-Pro2"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro1", "FUJIFILM", "X-Pro1", "FUJIFILM X-Pro1"),
        // -- Dòng X-T một chữ số (3 đời mới nhất: X-T6 -> X-T5 -> X-T4)
        DevicePreset("Fujifilm", "Fujifilm X-T6", "FUJIFILM", "X-T6", "FUJIFILM X-T6"),
        DevicePreset("Fujifilm", "Fujifilm X-T5", "FUJIFILM", "X-T5", "FUJIFILM X-T5"),
        DevicePreset("Fujifilm", "Fujifilm X-T4", "FUJIFILM", "X-T4", "FUJIFILM X-T4"),
        // -- Dòng X100 (3 đời mới nhất: X100VI -> X100V -> X100F)
        DevicePreset("Fujifilm", "Fujifilm X100VI", "FUJIFILM", "X100VI", "FUJIFILM X100VI"),
        DevicePreset("Fujifilm", "Fujifilm X100V", "FUJIFILM", "X100V", "FUJIFILM X100V"),
        DevicePreset("Fujifilm", "Fujifilm X100F", "FUJIFILM", "X100F", "FUJIFILM X100F"),
        // -- Dòng X-E (3 đời mới nhất >= 20tr: X-E5 -> X-E4 -> X-E3)
        DevicePreset("Fujifilm", "Fujifilm X-E5", "FUJIFILM", "X-E5", "FUJIFILM X-E5"),
        DevicePreset("Fujifilm", "Fujifilm X-E4", "FUJIFILM", "X-E4", "FUJIFILM X-E4"),
        DevicePreset("Fujifilm", "Fujifilm X-E3", "FUJIFILM", "X-E3", "FUJIFILM X-E3"),
        // -- Dòng X-T hai chữ số (3 đời mới nhất >= 20tr: X-T50 -> X-T30 III -> X-T30 II)
        DevicePreset("Fujifilm", "Fujifilm X-T50", "FUJIFILM", "X-T50", "FUJIFILM X-T50"),
        DevicePreset("Fujifilm", "Fujifilm X-T30 III", "FUJIFILM", "X-T30 III", "FUJIFILM X-T30 III"),
        DevicePreset("Fujifilm", "Fujifilm X-T30 II", "FUJIFILM", "X-T30 II", "FUJIFILM X-T30 II"),
        // -- Dòng X-S (2 đời >= 20tr: X-S20 -> X-S10)
        DevicePreset("Fujifilm", "Fujifilm X-S20", "FUJIFILM", "X-S20", "FUJIFILM X-S20"),
        DevicePreset("Fujifilm", "Fujifilm X-S10", "FUJIFILM", "X-S10", "FUJIFILM X-S10"),
        // -- Dòng X-M (Chỉ giữ X-M5 >= 20tr; bỏ X-M1 < 20tr)
        DevicePreset("Fujifilm", "Fujifilm X-M5", "FUJIFILM", "X-M5", "FUJIFILM X-M5"),
        // -- Dòng X half (1 đời)
        DevicePreset("Fujifilm", "Fujifilm X half", "FUJIFILM", "X-HF1", "FUJIFILM X half"),

        // Ricoh (Phân khúc: GR 28mm -> GR x 40mm | Make: "RICOH IMAGING COMPANY, LTD.")
        // -- Dòng GR 28mm (3 đời: GR IV -> GR III -> GR II)
        DevicePreset("Ricoh", "Ricoh GR IV Monochrome", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV Monochrome", "RICOH GR IV Monochrome"),
        DevicePreset("Ricoh", "Ricoh GR IV HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV HDF", "RICOH GR IV HDF"), // inferred EXIF
        DevicePreset("Ricoh", "Ricoh GR IV", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV", "RICOH GR IV"),
        DevicePreset("Ricoh", "Ricoh GR III HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR III HDF", "RICOH GR III HDF"),
        DevicePreset("Ricoh", "Ricoh GR III", "RICOH IMAGING COMPANY, LTD.", "RICOH GR III", "RICOH GR III"),
        DevicePreset("Ricoh", "Ricoh GR II", "RICOH IMAGING COMPANY, LTD.", "GR II", "RICOH GR II"),
        // -- Dòng GR x 40mm (1 đời)
        DevicePreset("Ricoh", "Ricoh GR IIIx HDF", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IIIx HDF", "RICOH GR IIIx HDF"),
        DevicePreset("Ricoh", "Ricoh GR IIIx", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IIIx", "RICOH GR IIIx"),

        // Panasonic Lumix (Phân khúc: S1H -> S1R -> S1 -> S5 -> S9 -> GH -> G9 -> L10)
        // -- Dòng S1H (1 đời)
        DevicePreset("Panasonic", "LUMIX S1H", "Panasonic", "DC-S1H", "LUMIX S1H"),
        // -- Dòng S1R (2 đời)
        DevicePreset("Panasonic", "LUMIX S1RII", "Panasonic", "DC-S1RM2", "LUMIX S1RII"),
        DevicePreset("Panasonic", "LUMIX S1R", "Panasonic", "DC-S1R", "LUMIX S1R"),
        // -- Dòng S1 (2 đời + biến thể S1IIE)
        DevicePreset("Panasonic", "LUMIX S1II", "Panasonic", "DC-S1M2", "LUMIX S1II"),
        DevicePreset("Panasonic", "LUMIX S1IIE", "Panasonic", "DC-S1M2ES", "LUMIX S1IIE"),
        DevicePreset("Panasonic", "LUMIX S1", "Panasonic", "DC-S1", "LUMIX S1"),
        // -- Dòng S5 (2 đời + biến thể S5IIX)
        DevicePreset("Panasonic", "LUMIX S5IIX", "Panasonic", "DC-S5M2X", "LUMIX S5IIX"),
        DevicePreset("Panasonic", "LUMIX S5II", "Panasonic", "DC-S5M2", "LUMIX S5II"),
        DevicePreset("Panasonic", "LUMIX S5", "Panasonic", "DC-S5", "LUMIX S5"),
        // -- Dòng S9 (1 đời)
        DevicePreset("Panasonic", "LUMIX S9", "Panasonic", "DC-S9", "LUMIX S9"),
        // -- Dòng GH (3 đời mới nhất: GH7 -> GH6 -> GH5M2)
        DevicePreset("Panasonic", "LUMIX GH7", "Panasonic", "DC-GH7", "LUMIX GH7"),
        DevicePreset("Panasonic", "LUMIX GH6", "Panasonic", "DC-GH6", "LUMIX GH6"),
        DevicePreset("Panasonic", "LUMIX GH5M2", "Panasonic", "DC-GH5M2", "LUMIX GH5M2"),
        // -- Dòng G9 (2 đời)
        DevicePreset("Panasonic", "LUMIX G9II", "Panasonic", "DC-G9M2", "LUMIX G9II"),
        DevicePreset("Panasonic", "LUMIX G9", "Panasonic", "DC-G9", "LUMIX G9"),
        // -- Dòng L (1 đời)
        DevicePreset("Panasonic", "LUMIX L10", "Panasonic", "DC-L10", "LUMIX L10") // inferred EXIF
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
