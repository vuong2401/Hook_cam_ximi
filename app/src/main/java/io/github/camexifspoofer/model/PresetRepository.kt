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
        // Phones
        DevicePreset("Điện thoại", "iPhone 18 Pro Max", "Apple Inc.", "iPhone 18 Pro Max"),
        DevicePreset("Điện thoại", "Xiaomi 17 Ultra by Leica", "Xiaomi", "Xiaomi 17 Ultra by Leica"),
        DevicePreset("Điện thoại", "Xiaomi 18 Pro Max", "Xiaomi", "Xiaomi 18 Pro Max"),
        DevicePreset("Điện thoại", "OPPO Find X9 Ultra", "OPPO", "OPPO Find X9 Ultra"),
        DevicePreset("Điện thoại", "OPPO Find X10 Pro Max", "OPPO", "OPPO Find X10 Pro Max"),
        DevicePreset("Điện thoại", "vivo X300 Ultra", "vivo", "vivo X300 Ultra"),
        DevicePreset("Điện thoại", "vivo X500 Pro Max", "vivo", "vivo X500 Pro Max"),
        DevicePreset("Điện thoại", "HUAWEI Pura 90 Pro Max", "HUAWEI", "HUAWEI Pura 90 Pro Max"),
        DevicePreset("Điện thoại", "HUAWEI Mate 90 Pro Max", "HUAWEI", "HUAWEI Mate 90 Pro Max"),

        // Leica (Full lineup)
        DevicePreset("Leica", "Leica M11", "Leica Camera AG", "LEICA M11"),
        DevicePreset("Leica", "Leica M11-P", "Leica Camera AG", "LEICA M11-P"),
        DevicePreset("Leica", "Leica M11 Monochrom", "Leica Camera AG", "LEICA M11 MONOCHROM"),
        DevicePreset("Leica", "Leica M11-D", "Leica Camera AG", "LEICA M11-D"),
        DevicePreset("Leica", "Leica M10-R", "Leica Camera AG", "LEICA M10-R"),
        DevicePreset("Leica", "Leica M10-P", "Leica Camera AG", "LEICA M10-P"),
        DevicePreset("Leica", "Leica M10 Monochrom", "Leica Camera AG", "LEICA M10 MONOCHROM"),
        DevicePreset("Leica", "Leica Q3", "Leica Camera AG", "LEICA Q3"),
        DevicePreset("Leica", "Leica Q3 43", "Leica Camera AG", "LEICA Q3 43"),
        DevicePreset("Leica", "Leica Q2", "Leica Camera AG", "LEICA Q2"),
        DevicePreset("Leica", "Leica Q2 Monochrom", "Leica Camera AG", "LEICA Q2 MONOCHROM"),
        DevicePreset("Leica", "Leica SL3", "Leica Camera AG", "LEICA SL3"),
        DevicePreset("Leica", "Leica SL2-S", "Leica Camera AG", "LEICA SL2-S"),
        DevicePreset("Leica", "Leica SL2", "Leica Camera AG", "LEICA SL2"),
        DevicePreset("Leica", "Leica D-Lux 8", "Leica Camera AG", "LEICA D-LUX 8"),

        // Hasselblad
        DevicePreset("Hasselblad", "Hasselblad X2D 100C", "Hasselblad", "X2D 100C", "Hasselblad X2D 100C"),
        DevicePreset("Hasselblad", "Hasselblad 907X 100C", "Hasselblad", "907X 100C", "Hasselblad 907X 100C"),
        DevicePreset("Hasselblad", "Hasselblad X1D II 50C", "Hasselblad", "X1D II 50C", "Hasselblad X1D II 50C"),

        // Sony
        DevicePreset("Sony", "Sony A7R V (ILCE-7RM5)", "SONY", "ILCE-7RM5", "Sony A7R V"),
        DevicePreset("Sony", "Sony A1 II (ILCE-1M2)", "SONY", "ILCE-1M2", "Sony A1 II"),
        DevicePreset("Sony", "Sony A9 III (ILCE-9M3)", "SONY", "ILCE-9M3", "Sony A9 III"),
        DevicePreset("Sony", "Sony A7 IV (ILCE-7M4)", "SONY", "ILCE-7M4", "Sony A7 IV"),

        // Nikon
        DevicePreset("Nikon", "Nikon Z9", "NIKON CORPORATION", "NIKON Z 9", "Nikon Z9"),
        DevicePreset("Nikon", "Nikon Z8", "NIKON CORPORATION", "NIKON Z 8", "Nikon Z8"),
        DevicePreset("Nikon", "Nikon Zf", "NIKON CORPORATION", "NIKON Z f", "Nikon Zf"),
        DevicePreset("Nikon", "Nikon Z6III", "NIKON CORPORATION", "NIKON Z 6_3", "Nikon Z6III"),

        // Canon
        DevicePreset("Canon", "Canon EOS R5 Mark II", "Canon", "Canon EOS R5 Mark II"),
        DevicePreset("Canon", "Canon EOS R1", "Canon", "Canon EOS R1"),
        DevicePreset("Canon", "Canon EOS R6 Mark II", "Canon", "Canon EOS R6 Mark II"),

        // Fujifilm
        DevicePreset("Fujifilm", "Fujifilm GFX 100 II", "FUJIFILM", "GFX100 II", "Fujifilm GFX 100 II"),
        DevicePreset("Fujifilm", "Fujifilm X100VI", "FUJIFILM", "X100VI", "Fujifilm X100VI"),
        DevicePreset("Fujifilm", "Fujifilm X-T5", "FUJIFILM", "X-T5", "Fujifilm X-T5"),
        DevicePreset("Fujifilm", "Fujifilm X-Pro3", "FUJIFILM", "X-Pro3", "Fujifilm X-Pro3")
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
