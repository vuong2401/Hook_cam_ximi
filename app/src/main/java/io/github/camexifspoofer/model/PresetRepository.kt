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
)

object PresetRepository {
    private const val KEY_CUSTOM_PRESETS = "custom_presets_json"

    val builtInPresets: List<DevicePreset> = listOf(
        // Điện thoại (giữ nguyên)
        DevicePreset("Điện thoại", "iPhone 18 Pro Max", "Apple Inc.", "iPhone 18 Pro Max"),
        DevicePreset("Điện thoại", "Xiaomi 17 Ultra by Leica", "Xiaomi", "Xiaomi 17 Ultra by Leica"),
        DevicePreset("Điện thoại", "Xiaomi 18 Pro Max", "Xiaomi", "Xiaomi 18 Pro Max"),
        DevicePreset("Điện thoại", "OPPO Find X9 Ultra", "OPPO", "OPPO Find X9 Ultra"),
        DevicePreset("Điện thoại", "OPPO Find X10 Pro Max", "OPPO", "OPPO Find X10 Pro Max"),
        DevicePreset("Điện thoại", "vivo X300 Ultra", "vivo", "vivo X300 Ultra"),
        DevicePreset("Điện thoại", "vivo X500 Pro Max", "vivo", "vivo X500 Pro Max"),
        DevicePreset("Điện thoại", "HUAWEI Pura 90 Pro Max", "HUAWEI", "HUAWEI Pura 90 Pro Max"),
        DevicePreset("Điện thoại", "HUAWEI Mate 90 Pro Max", "HUAWEI", "HUAWEI Mate 90 Pro Max"),

        // Leica (M-series: Make "Leica Camera AG" | Q / SL / D-Lux: Make "LEICA CAMERA AG")
        DevicePreset("Leica", "Leica M11", "Leica Camera AG", "LEICA M11", "LEICA M11"),
        DevicePreset("Leica", "Leica M11-P", "Leica Camera AG", "LEICA M11-P", "LEICA M11-P"),
        DevicePreset("Leica", "Leica M11 Monochrom", "Leica Camera AG", "LEICA M11 Monochrom", "LEICA M11 Monochrom"),
        DevicePreset("Leica", "Leica M11-D", "Leica Camera AG", "LEICA M11-D", "LEICA M11-D"),
        DevicePreset("Leica", "Leica M10-R", "Leica Camera AG", "LEICA M10-R", "LEICA M10-R"),
        DevicePreset("Leica", "Leica M10-P", "Leica Camera AG", "LEICA M10-P", "LEICA M10-P"),
        DevicePreset("Leica", "Leica M10 Monochrom", "Leica Camera AG", "LEICA M10 MONOCHROM", "LEICA M10 MONOCHROM"),
        DevicePreset("Leica", "Leica Q3", "LEICA CAMERA AG", "LEICA Q3", "LEICA Q3"),
        DevicePreset("Leica", "Leica Q3 43", "LEICA CAMERA AG", "LEICA Q3 43", "LEICA Q3 43"),
        DevicePreset("Leica", "Leica Q2", "LEICA CAMERA AG", "LEICA Q2", "LEICA Q2"),
        DevicePreset("Leica", "Leica Q2 Monochrom", "LEICA CAMERA AG", "LEICA Q2 MONO", "LEICA Q2 MONOCHROM"),
        DevicePreset("Leica", "Leica SL3", "LEICA CAMERA AG", "LEICA SL3", "LEICA SL3"),
        DevicePreset("Leica", "Leica SL2-S", "LEICA CAMERA AG", "LEICA SL2-S", "LEICA SL2-S"),
        DevicePreset("Leica", "Leica SL2", "LEICA CAMERA AG", "LEICA SL2", "LEICA SL2"),
        DevicePreset("Leica", "Leica D-Lux 8", "LEICA CAMERA AG", "LEICA D-Lux 8", "LEICA D-Lux 8"),

        // Hasselblad
        DevicePreset("Hasselblad", "Hasselblad X2D 100C", "Hasselblad", "Hasselblad X2D 100C", "HASSELBLAD X2D 100C"),
        DevicePreset("Hasselblad", "Hasselblad 907X & CFV 100C", "Hasselblad", "CFV 100C/907X", "HASSELBLAD 907X & CFV 100C"),
        DevicePreset("Hasselblad", "Hasselblad X1D II 50C", "Hasselblad", "X1D II 50C", "HASSELBLAD X1D II 50C"),

        // Sony (Flagship + Tầm trung 20–100tr)
        DevicePreset("Sony", "Sony α1 II (ILCE-1M2)", "SONY", "ILCE-1M2", "SONY α1 II"),
        DevicePreset("Sony", "Sony α9 III (ILCE-9M3)", "SONY", "ILCE-9M3", "SONY α9 III"),
        DevicePreset("Sony", "Sony α7R V (ILCE-7RM5)", "SONY", "ILCE-7RM5", "SONY α7R V"),
        DevicePreset("Sony", "Sony α7 V (ILCE-7M5)", "SONY", "ILCE-7M5", "SONY α7 V"),
        DevicePreset("Sony", "Sony α7CR (ILCE-7CR)", "SONY", "ILCE-7CR", "SONY α7CR"),
        DevicePreset("Sony", "Sony α7C II (ILCE-7CM2)", "SONY", "ILCE-7CM2", "SONY α7C II"),
        DevicePreset("Sony", "Sony α7 IV (ILCE-7M4)", "SONY", "ILCE-7M4", "SONY α7 IV"),
        DevicePreset("Sony", "Sony ZV-E1", "SONY", "ZV-E1", "SONY ZV-E1"),
        DevicePreset("Sony", "Sony α6700 (ILCE-6700)", "SONY", "ILCE-6700", "SONY α6700"),

        // Nikon (Flagship + Tầm trung 20–100tr)
        DevicePreset("Nikon", "Nikon Z9", "NIKON CORPORATION", "NIKON Z 9", "Nikon Z9"),
        DevicePreset("Nikon", "Nikon Z8", "NIKON CORPORATION", "NIKON Z 8", "Nikon Z8"),
        DevicePreset("Nikon", "Nikon Z7II", "NIKON CORPORATION", "NIKON Z 7_2", "Nikon Z7II"),
        DevicePreset("Nikon", "Nikon Z6III", "NIKON CORPORATION", "NIKON Z 6_3", "Nikon Z6III"),
        DevicePreset("Nikon", "Nikon Z6II", "NIKON CORPORATION", "NIKON Z 6_2", "Nikon Z6II"),
        DevicePreset("Nikon", "Nikon Z5II", "NIKON CORPORATION", "NIKON Z5_2", "Nikon Z5II"),
        DevicePreset("Nikon", "Nikon Zf", "NIKON CORPORATION", "NIKON Z f", "Nikon Zf"),
        DevicePreset("Nikon", "Nikon Z50II", "NIKON CORPORATION", "NIKON Z50_2", "Nikon Z50II"),
        DevicePreset("Nikon", "Nikon Zfc", "NIKON CORPORATION", "NIKON Z fc", "Nikon Zfc"),

        // Canon (Flagship + Tầm trung 20–100tr)
        DevicePreset("Canon", "Canon EOS R1", "Canon", "Canon EOS R1", "Canon EOS R1"),
        DevicePreset("Canon", "Canon EOS R5 Mark II", "Canon", "Canon EOS R5m2", "Canon EOS R5 Mark II"),
        DevicePreset("Canon", "Canon EOS R5", "Canon", "Canon EOS R5", "Canon EOS R5"),
        DevicePreset("Canon", "Canon EOS R6 Mark III", "Canon", "Canon EOS R6 Mark III", "Canon EOS R6 Mark III"),
        DevicePreset("Canon", "Canon EOS R6 Mark II", "Canon", "Canon EOS R6 Mark II", "Canon EOS R6 Mark II"),
        DevicePreset("Canon", "Canon EOS R7", "Canon", "Canon EOS R7", "Canon EOS R7"),
        DevicePreset("Canon", "Canon EOS R8", "Canon", "Canon EOS R8", "Canon EOS R8"),

        // Fujifilm (Flagship + Tầm trung 20–100tr)
        DevicePreset("Fujifilm", "Fujifilm GFX100 II", "FUJIFILM", "GFX100 II", "FUJIFILM GFX100 II"),
        DevicePreset("Fujifilm", "Fujifilm X100VI", "FUJIFILM", "X100VI", "FUJIFILM X100VI"),
        DevicePreset("Fujifilm", "Fujifilm X-H2", "FUJIFILM", "X-H2", "FUJIFILM X-H2"),
        DevicePreset("Fujifilm", "Fujifilm X-T5", "FUJIFILM", "X-T5", "FUJIFILM X-T5"),
        DevicePreset("Fujifilm", "Fujifilm X-T50", "FUJIFILM", "X-T50", "FUJIFILM X-T50"),
        DevicePreset("Fujifilm", "Fujifilm X-E5", "FUJIFILM", "X-E5", "FUJIFILM X-E5"),
        DevicePreset("Fujifilm", "Fujifilm X-S20", "FUJIFILM", "X-S20", "FUJIFILM X-S20"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro3", "FUJIFILM", "X-Pro3", "FUJIFILM X-Pro3"),
        DevicePreset("Fujifilm", "Fujifilm X-M5", "FUJIFILM", "X-M5", "FUJIFILM X-M5"),

        // Ricoh (Compact tầm trung 20–45tr)
        DevicePreset("Ricoh", "RICOH GR IV", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IV", "RICOH GR IV"),
        DevicePreset("Ricoh", "RICOH GR IIIx", "RICOH IMAGING COMPANY, LTD.", "RICOH GR IIIx", "RICOH GR IIIx"),
        DevicePreset("Ricoh", "RICOH GR III", "RICOH IMAGING COMPANY, LTD.", "RICOH GR III", "RICOH GR III"),

        // Panasonic Lumix (Mirrorless tầm trung 30–55tr)
        DevicePreset("Lumix", "Panasonic LUMIX S5IIX", "Panasonic", "DC-S5M2X", "LUMIX S5IIX"),
        DevicePreset("Lumix", "Panasonic LUMIX S5II", "Panasonic", "DC-S5M2", "LUMIX S5II"),
        DevicePreset("Lumix", "Panasonic LUMIX S9", "Panasonic", "DC-S9", "LUMIX S9")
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
}
