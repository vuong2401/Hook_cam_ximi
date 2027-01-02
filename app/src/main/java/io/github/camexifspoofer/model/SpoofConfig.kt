// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import android.content.SharedPreferences
import android.location.Location
import android.os.SystemClock
import kotlin.math.abs

enum class TagMode(val value: Int) {
    KEEP(0),
    CUSTOM(1),
    REMOVE(2);

    companion object {
        fun fromInt(v: Int): TagMode = entries.firstOrNull { it.value == v } ?: KEEP
    }
}

enum class WatermarkLocationMode(val key: String) {
    DEFAULT_ROM("DEFAULT_ROM"), // Giữ mặc định ROM (không can thiệp)
    AUTO_VI("AUTO_VI"),         // Tự động Tiếng Việt (GMS -> Nominatim -> DMS)
    AUTO_EN("AUTO_EN"),         // Tự động Tiếng Anh (GMS -> Nominatim -> DMS)
    DMS_COORDS("DMS_COORDS"),   // Chỉ in tọa độ quốc tế (20°57'54"N  105°45'24"E)
    CUSTOM("CUSTOM");           // Tự nhập tên địa điểm tùy ý

    companion object {
        fun fromKey(key: String?): WatermarkLocationMode =
            entries.firstOrNull { it.key == key } ?: AUTO_VI
    }
}

enum class WatermarkLocationDetail(val key: String) {
    SHORT("SHORT"), // Gọn (Phường/Xã, Tỉnh): "Như Quỳnh, Hưng Yên", "Phường 1, Tp. Hồ Chí Minh"
    FULL("FULL");   // Chi tiết đầy đủ: "XX5W+WQ4, QL5, Như Quỳnh, Hưng Yên, Việt Nam"

    companion object {
        fun fromKey(key: String?): WatermarkLocationDetail =
            entries.firstOrNull { it.key == key } ?: FULL
    }
}

enum class WatermarkFocalMode(val key: String) {
    PHYSICAL("PHYSICAL"),               // Tiêu cự vật lý của lens (mặc định cho Máy ảnh, vd 90mm)
    EQUIVALENT_35MM("EQUIVALENT_35MM"); // Tiêu cự quy đổi 35mm (vd 71mm)

    companion object {
        fun fromKey(key: String?): WatermarkFocalMode =
            entries.firstOrNull { it.key == key } ?: PHYSICAL
    }
}

data class SpoofedGpsPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?
)

data class SpoofConfig(
    val enabled: Boolean = true,
    val deviceSpoofEnabled: Boolean = true,
    val make: String = "Apple Inc.",
    val model: String = "iPhone 18 Pro Max",
    val customWatermarkText: String = "",
    val stripXiaomiTags: Boolean = false,

    // Tab 2: GPS & Watermark Location Cluster
    val stripGps: Boolean = false,
    val watermarkLocationMode: String = WatermarkLocationMode.AUTO_VI.key,
    val watermarkLocationDetail: String = WatermarkLocationDetail.FULL.key,
    val customLocationText: String = "",
    val gpsSpoofEnabled: Boolean = false,
    val gpsLatitude: String = "",
    val gpsLongitude: String = "",
    val gpsAltitude: String = "",
    val gpsProcessingMethod: String = OPT_KEEP,
    val gpsSyncUtcTime: Boolean = true,
    val gpsZeroSpeed: Boolean = true,
    val locationCacheEpoch: Long = 0L,
    val configUpdatedAt: Long = 0L,

    // Tab 2: Primary Camera Optical Overrides & Watermark Spec Visibility
    val customOpticalEnabled: Boolean = false,
    val hideWatermarkExif: Boolean = false,
    val unlockMediaEditorWatermarks: Boolean = false,
    val appLanguage: String = "vi",
    val focalLength35mm: String = "",
    val focalCalcMode: FocalCalcMode = FocalCalcMode.AUTO_PHONE,
    val fNumber: String = "",
    val exposureTime: String = "",
    val iso: String = "",

    // Tab 3 - Group 1: Lens & Camera Body
    val extAutoFlagshipLens: Boolean = true,
    val extApplyFrontCamera: Boolean = false,
    val extWatermarkFocalMode: String = WatermarkFocalMode.PHYSICAL.key,
    val extLensMake: String = "",
    val extLensModel: String = "",
    val extLensSpec: String = "",
    val extLensSerial: String = "",
    val extBodySerial: String = "",
    val extSoftware: String = "",

    // Tab 3 - Group 2: Author, Copyright & Description
    val extArtist: String = "",
    val extCopyright: String = "",
    val extCameraOwner: String = "",
    val extImageDescription: String = "",
    val extUserComment: String = "",

    // Tab 3 - Group 3: Physical Anti-Check Auto-Sync
    val extSyncAperture: Boolean = true,
    val extSyncShutter: Boolean = true,
    val extSyncFocal: Boolean = true,
    val extSyncDigitalZoomReset: Boolean = true,
    val extSyncSensitivity: Boolean = true,
    val extSyncBrightness: Boolean = false,
    val extSyncDatetimeSubsec: Boolean = false,

    // Tab 3 - Group 4: Secondary Exposure & Lighting Tags (OPT_KEEP = pass-through sensor value)
    val extMaxAperture: String = "",
    val extExposureProgram: String = OPT_KEEP,
    val extExposureMode: String = OPT_KEEP,
    val extMeteringMode: String = OPT_KEEP,
    val extExposureComp: String = "",
    val extWhiteBalance: String = OPT_KEEP,
    val extLightSource: String = OPT_KEEP,
    val extFlash: String = OPT_KEEP,
    val extSceneCaptureType: String = OPT_KEEP,
    val extContrast: String = OPT_KEEP,
    val extSaturation: String = OPT_KEEP,
    val extSharpness: String = OPT_KEEP,
    val extDigitalZoom: String = "",
    val extColorSpace: String = OPT_KEEP,

    // Legacy TagMode.REMOVE preservation for migrated v2.0/v2.1 extended text tags
    val extRemoveLensMake: Boolean? = null,
    val extRemoveLensModel: Boolean? = null,
    val extRemoveSoftware: Boolean? = null,
    val extRemoveArtist: Boolean? = null,
    val extRemoveCopyright: Boolean? = null,
    val extRemoveUserComment: Boolean? = null
) {
    /**
     * Resolves clean watermark text (never prints brand separately and never duplicates brand prefix).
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

    /**
     * Returns the active spoofed watermark device name: when Device Spoofing is ON uses
     * [resolveWatermarkDeviceName], otherwise honors an explicit [customWatermarkText] override.
     */
    fun effectiveWatermarkDeviceName(): String = when {
        deviceSpoofEnabled -> resolveWatermarkDeviceName()
        customWatermarkText.isNotBlank() -> customWatermarkText.trim()
        else -> ""
    }

    fun resolvedWatermarkLocationMode(): WatermarkLocationMode =
        WatermarkLocationMode.fromKey(watermarkLocationMode)

    fun resolvedWatermarkLocationDetail(): WatermarkLocationDetail =
        WatermarkLocationDetail.fromKey(watermarkLocationDetail)

    fun resolvedWatermarkFocalMode(): WatermarkFocalMode =
        WatermarkFocalMode.fromKey(extWatermarkFocalMode)

    fun parseSpoofedGpsPoint(): SpoofedGpsPoint? {
        if (stripGps || !gpsSpoofEnabled) return null
        val lat = parseCoordinateDouble(gpsLatitude, maxAbs = 90.0) ?: return null
        val lng = parseCoordinateDouble(gpsLongitude, maxAbs = 180.0) ?: return null
        val alt = gpsAltitude.trim()
            .replace(',', '.')
            .takeIf { it.isNotEmpty() }
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && abs(it) <= 20_000.0 }
        return SpoofedGpsPoint(lat, lng, alt)
    }

    fun toSpoofedAndroidLocation(): Location? {
        val pt = parseSpoofedGpsPoint() ?: return null
        val providerName = when (gpsProcessingMethod) {
            "gps", "network", "fused" -> gpsProcessingMethod
            else -> "gps"
        }
        return Location(providerName).apply {
            latitude = pt.latitude
            longitude = pt.longitude
            pt.altitudeMeters?.let { altitude = it }
            if (gpsZeroSpeed) speed = 0f
            accuracy = 5f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = runCatching { SystemClock.elapsedRealtimeNanos() }.getOrDefault(0L)
        }
    }

    fun hasValidSpoofGps(): Boolean = parseSpoofedGpsPoint() != null

    fun withTab3Defaults(): SpoofConfig = copy(
        stripXiaomiTags = false,
        extAutoFlagshipLens = true,
        extApplyFrontCamera = false,
        extWatermarkFocalMode = WatermarkFocalMode.PHYSICAL.key,
        extLensMake = "",
        extLensModel = "",
        extLensSpec = "",
        extLensSerial = "",
        extBodySerial = "",
        extSoftware = "",
        extArtist = "",
        extCopyright = "",
        extCameraOwner = "",
        extImageDescription = "",
        extUserComment = "",
        extSyncAperture = true,
        extSyncShutter = true,
        extSyncFocal = true,
        extSyncDigitalZoomReset = true,
        extSyncSensitivity = true,
        extSyncBrightness = false,
        extSyncDatetimeSubsec = false,
        extMaxAperture = "",
        extExposureProgram = OPT_KEEP,
        extExposureMode = OPT_KEEP,
        extMeteringMode = OPT_KEEP,
        extExposureComp = "",
        extWhiteBalance = OPT_KEEP,
        extLightSource = OPT_KEEP,
        extFlash = OPT_KEEP,
        extSceneCaptureType = OPT_KEEP,
        extContrast = OPT_KEEP,
        extSaturation = OPT_KEEP,
        extSharpness = OPT_KEEP,
        extDigitalZoom = "",
        extColorSpace = OPT_KEEP,
        extRemoveLensMake = false,
        extRemoveLensModel = false,
        extRemoveSoftware = false,
        extRemoveArtist = false,
        extRemoveCopyright = false,
        extRemoveUserComment = false
    )

    fun saveTo(prefs: SharedPreferences) {
        val editor = prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putBoolean(KEY_DEVICE_SPOOF_ENABLED, deviceSpoofEnabled)
            .putString(KEY_MAKE, make)
            .putString(KEY_MODEL, model)
            .putString(KEY_CUSTOM_WM_TEXT, customWatermarkText)
            .putBoolean(KEY_STRIP_XIAOMI, stripXiaomiTags)
            .putBoolean(KEY_STRIP_GPS, stripGps)
            .putString(KEY_WM_LOC_MODE, watermarkLocationMode)
            .putString(KEY_WM_LOC_DETAIL, watermarkLocationDetail)
            .putString(KEY_CUSTOM_LOC_TEXT, customLocationText)
            .putBoolean(KEY_GPS_SPOOF_ENABLED, gpsSpoofEnabled)
            .putString(KEY_GPS_LATITUDE, gpsLatitude)
            .putString(KEY_GPS_LONGITUDE, gpsLongitude)
            .putString(KEY_GPS_ALTITUDE, gpsAltitude)
            .putString(KEY_GPS_PROCESSING_METHOD, gpsProcessingMethod)
            .putBoolean(KEY_GPS_SYNC_UTC_TIME, gpsSyncUtcTime)
            .putBoolean(KEY_GPS_ZERO_SPEED, gpsZeroSpeed)
            .apply {
                if (locationCacheEpoch > 0L) {
                    putLong(KEY_LOCATION_CACHE_EPOCH, locationCacheEpoch)
                }
                val updatedAt = if (configUpdatedAt > 0L) configUpdatedAt else System.currentTimeMillis()
                putLong(KEY_CONFIG_UPDATED_AT, updatedAt)
            }
            .putBoolean(KEY_CUSTOM_OPTICAL, customOpticalEnabled)
            .putBoolean(KEY_HIDE_WM_EXIF, hideWatermarkExif)
            .putBoolean(KEY_UNLOCK_MEDIA_EDITOR_WM, unlockMediaEditorWatermarks)
            .putString(KEY_APP_LANGUAGE, appLanguage.ifBlank { "vi" })
            .putString(KEY_FOCAL_35MM, focalLength35mm)
            .putString(KEY_FOCAL_CALC_MODE, focalCalcMode.key)
            .putString(KEY_FNUMBER, fNumber)
            .putString(KEY_EXPOSURE, exposureTime)
            .putString(KEY_ISO, iso)
            .putBoolean(KEY_EXT_AUTO_FLAGSHIP_LENS, extAutoFlagshipLens)
            .putBoolean(KEY_EXT_APPLY_FRONT_CAMERA, extApplyFrontCamera)
            .putString(KEY_EXT_WATERMARK_FOCAL_MODE, extWatermarkFocalMode)
            .putString(KEY_EXT_LENS_MAKE, extLensMake)
            .putString(KEY_EXT_LENS_MODEL, extLensModel)
            .putString(KEY_EXT_LENS_SPEC, extLensSpec)
            .putString(KEY_EXT_LENS_SERIAL, extLensSerial)
            .putString(KEY_EXT_BODY_SERIAL, extBodySerial)
            .putString(KEY_EXT_SOFTWARE, extSoftware)
            .putString(KEY_EXT_ARTIST, extArtist)
            .putString(KEY_EXT_COPYRIGHT, extCopyright)
            .putString(KEY_EXT_CAMERA_OWNER, extCameraOwner)
            .putString(KEY_EXT_IMAGE_DESCRIPTION, extImageDescription)
            .putString(KEY_EXT_USER_COMMENT, extUserComment)
            .putBoolean(KEY_EXT_SYNC_APERTURE, extSyncAperture)
            .putBoolean(KEY_EXT_SYNC_SHUTTER, extSyncShutter)
            .putBoolean(KEY_EXT_SYNC_FOCAL, extSyncFocal)
            .putBoolean(KEY_EXT_SYNC_DIGITAL_ZOOM_RESET, extSyncDigitalZoomReset)
            .putBoolean(KEY_EXT_SYNC_SENSITIVITY, extSyncSensitivity)
            .putBoolean(KEY_EXT_SYNC_BRIGHTNESS, extSyncBrightness)
            .putBoolean(KEY_EXT_SYNC_DATETIME_SUBSEC, extSyncDatetimeSubsec)
            .putString(KEY_EXT_MAX_APERTURE, extMaxAperture)
            .putString(KEY_EXT_EXPOSURE_PROGRAM, extExposureProgram)
            .putString(KEY_EXT_EXPOSURE_MODE, extExposureMode)
            .putString(KEY_EXT_METERING_MODE, extMeteringMode)
            .putString(KEY_EXT_EXPOSURE_COMP, extExposureComp)
            .putString(KEY_EXT_WHITE_BALANCE, extWhiteBalance)
            .putString(KEY_EXT_LIGHT_SOURCE, extLightSource)
            .putString(KEY_EXT_FLASH, extFlash)
            .putString(KEY_EXT_SCENE_CAPTURE_TYPE, extSceneCaptureType)
            .putString(KEY_EXT_CONTRAST, extContrast)
            .putString(KEY_EXT_SATURATION, extSaturation)
            .putString(KEY_EXT_SHARPNESS, extSharpness)
            .putString(KEY_EXT_DIGITAL_ZOOM, extDigitalZoom)
            .putString(KEY_EXT_COLOR_SPACE, extColorSpace)

        saveMigratedRemoveFlag(prefs, editor, extLensMake, extRemoveLensMake, KEY_EXT_LENS_MAKE, KEY_EXT_LENS_MAKE_REMOVE, LEGACY_LENS_MAKE_MODE)
        saveMigratedRemoveFlag(prefs, editor, extLensModel, extRemoveLensModel, KEY_EXT_LENS_MODEL, KEY_EXT_LENS_MODEL_REMOVE, LEGACY_LENS_MODEL_MODE)
        saveMigratedRemoveFlag(prefs, editor, extSoftware, extRemoveSoftware, KEY_EXT_SOFTWARE, KEY_EXT_SOFTWARE_REMOVE, LEGACY_SOFTWARE_MODE)
        saveMigratedRemoveFlag(prefs, editor, extArtist, extRemoveArtist, KEY_EXT_ARTIST, KEY_EXT_ARTIST_REMOVE, LEGACY_ARTIST_MODE)
        saveMigratedRemoveFlag(prefs, editor, extCopyright, extRemoveCopyright, KEY_EXT_COPYRIGHT, KEY_EXT_COPYRIGHT_REMOVE, LEGACY_COPYRIGHT_MODE)
        saveMigratedRemoveFlag(prefs, editor, extUserComment, extRemoveUserComment, KEY_EXT_USER_COMMENT, KEY_EXT_USER_COMMENT_REMOVE, LEGACY_USER_COMMENT_MODE)
        editor.commit()
    }

    companion object {
        const val MAX_ISO = 65535
        const val OPT_KEEP = "KEEP"

        fun parseClampedIso(raw: String): Int? =
            raw.trim().toLongOrNull()?.takeIf { it > 0L }?.coerceAtMost(MAX_ISO.toLong())?.toInt()

        fun parseCoordinateDouble(raw: String, maxAbs: Double): Double? {
            val cleaned = raw.trim().replace(',', '.')
            if (cleaned.isEmpty()) return null
            val v = cleaned.toDoubleOrNull() ?: return null
            if (!v.isFinite() || abs(v) > maxAbs) return null
            return v
        }

        fun parseLatLngPair(raw: String): Pair<String, String>? {
            val trimmed = raw.trim()
            if (!trimmed.contains(',')) return null
            val parts = trimmed.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size != 2) return null
            val lat = parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= 90.0 } ?: return null
            val lng = parts[1].toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= 180.0 } ?: return null
            return lat.toString() to lng.toString()
        }

        fun computeDeviceNameTextScale(deviceName: String): Float {
            val trimmed = deviceName.trim()
            if (trimmed.isEmpty()) return 1.0f

            // Uppercase characters are ~1.22x wider than lowercase (e.g. "HASSELBLAD 907X & CFV 100C")
            val effectiveLen = trimmed.sumOf { ch ->
                when {
                    ch.isWhitespace() -> 0.55
                    ch.isUpperCase() -> 1.22
                    else -> 1.0
                }
            }.toFloat()

            return when {
                effectiveLen <= 17f -> 1.0f
                effectiveLen <= 21f -> 0.96f
                effectiveLen <= 25f -> 0.90f
                else -> (23.2f / effectiveLen).coerceIn(0.75f, 0.86f)
            }
        }

        fun computeLocationTextScale(text: String, hideWatermarkExif: Boolean): Float {
            val isTwoLines = text.contains('\n')
            return when {
                hideWatermarkExif && !isTwoLines -> 1.10f
                hideWatermarkExif && isTwoLines -> 1.02f
                !hideWatermarkExif && isTwoLines -> 0.84f
                else -> 1.00f
            }
        }

        const val KEY_ENABLED = "enabled"
        const val KEY_DEVICE_SPOOF_ENABLED = "device_spoof_enabled"
        const val KEY_MAKE = "make"
        const val KEY_MODEL = "model"
        const val KEY_CUSTOM_WM_TEXT = "custom_wm_text"
        const val KEY_STRIP_XIAOMI = "strip_xiaomi_tags"

        // Tab 2 GPS & Location
        const val KEY_STRIP_GPS = "strip_gps"
        const val KEY_WM_LOC_MODE = "watermark_location_mode"
        const val KEY_WM_LOC_DETAIL = "watermark_location_detail"
        const val KEY_CUSTOM_LOC_TEXT = "custom_location_text"
        const val KEY_GPS_SPOOF_ENABLED = "gps_spoof_enabled"
        const val KEY_GPS_LATITUDE = "gps_latitude"
        const val KEY_GPS_LONGITUDE = "gps_longitude"
        const val KEY_GPS_ALTITUDE = "gps_altitude"
        const val KEY_GPS_PROCESSING_METHOD = "gps_processing_method"
        const val KEY_GPS_SYNC_UTC_TIME = "gps_sync_utc_time"
        const val KEY_GPS_ZERO_SPEED = "gps_zero_speed"
        const val KEY_LOCATION_CACHE_EPOCH = "location_cache_epoch"
        const val KEY_CONFIG_UPDATED_AT = "config_updated_at"

        // Tab 2 Optical & Gallery Editor Watermark Unlock
        const val KEY_CUSTOM_OPTICAL = "custom_optical_enabled"
        const val KEY_HIDE_WM_EXIF = "hide_watermark_exif"
        const val KEY_UNLOCK_MEDIA_EDITOR_WM = "unlock_media_editor_wm"
        const val KEY_APP_LANGUAGE = "app_language"
        const val KEY_FOCAL_35MM = "focal_35mm"
        const val KEY_FOCAL_CALC_MODE = "focal_calc_mode"
        const val KEY_FNUMBER = "fnumber"
        const val KEY_EXPOSURE = "exposure_time"
        const val KEY_ISO = "iso"

        // Native Hardware Camera Profile Cache (JSON)
        const val KEY_HW_CAMERA_PROFILE_JSON = "hw_camera_profile_json"

        // Tab 3 Group 1: Lens & Body
        const val KEY_EXT_AUTO_FLAGSHIP_LENS = "ext_auto_flagship_lens"
        const val KEY_EXT_APPLY_FRONT_CAMERA = "ext_apply_front_camera"
        const val KEY_EXT_WATERMARK_FOCAL_MODE = "ext_watermark_focal_mode"
        const val KEY_EXT_LENS_MAKE = "ext_lens_make"
        const val KEY_EXT_LENS_MODEL = "ext_lens_model"
        const val KEY_EXT_LENS_SPEC = "ext_lens_spec"
        const val KEY_EXT_LENS_SERIAL = "ext_lens_serial"
        const val KEY_EXT_BODY_SERIAL = "ext_body_serial"
        const val KEY_EXT_SOFTWARE = "ext_software"

        // Tab 3 Group 2: Author & Copyright
        const val KEY_EXT_ARTIST = "ext_artist"
        const val KEY_EXT_COPYRIGHT = "ext_copyright"
        const val KEY_EXT_CAMERA_OWNER = "ext_camera_owner"
        const val KEY_EXT_IMAGE_DESCRIPTION = "ext_image_description"
        const val KEY_EXT_USER_COMMENT = "ext_user_comment"

        // Tab 3 Group 3: Auto-Sync Anti-Check
        const val KEY_EXT_SYNC_APERTURE = "ext_sync_aperture"
        const val KEY_EXT_SYNC_SHUTTER = "ext_sync_shutter"
        const val KEY_EXT_SYNC_FOCAL = "ext_sync_focal"
        const val KEY_EXT_SYNC_DIGITAL_ZOOM_RESET = "ext_sync_digital_zoom_reset"
        const val KEY_EXT_SYNC_SENSITIVITY = "ext_sync_sensitivity"
        const val KEY_EXT_SYNC_BRIGHTNESS = "ext_sync_brightness"
        const val KEY_EXT_SYNC_DATETIME_SUBSEC = "ext_sync_datetime_subsec"

        // Tab 3 Group 4: Secondary Capture & Lighting
        const val KEY_EXT_MAX_APERTURE = "ext_max_aperture"
        const val KEY_EXT_EXPOSURE_PROGRAM = "ext_exposure_program"
        const val KEY_EXT_EXPOSURE_MODE = "ext_exposure_mode"
        const val KEY_EXT_METERING_MODE = "ext_metering_mode"
        const val KEY_EXT_EXPOSURE_COMP = "ext_exposure_comp"
        const val KEY_EXT_WHITE_BALANCE = "ext_white_balance"
        const val KEY_EXT_LIGHT_SOURCE = "ext_light_source"
        const val KEY_EXT_FLASH = "ext_flash"
        const val KEY_EXT_SCENE_CAPTURE_TYPE = "ext_scene_capture_type"
        const val KEY_EXT_CONTRAST = "ext_contrast"
        const val KEY_EXT_SATURATION = "ext_saturation"
        const val KEY_EXT_SHARPNESS = "ext_sharpness"
        const val KEY_EXT_DIGITAL_ZOOM = "ext_digital_zoom"
        const val KEY_EXT_COLOR_SPACE = "ext_color_space"

        // Legacy v2.0/v2.1 extended tag keys (for seamless migration)
        const val KEY_EXT_LENS_MAKE_REMOVE = "ext_lens_make_remove"
        const val KEY_EXT_LENS_MODEL_REMOVE = "ext_lens_model_remove"
        const val KEY_EXT_SOFTWARE_REMOVE = "ext_software_remove"
        const val KEY_EXT_ARTIST_REMOVE = "ext_artist_remove"
        const val KEY_EXT_COPYRIGHT_REMOVE = "ext_copyright_remove"
        const val KEY_EXT_USER_COMMENT_REMOVE = "ext_user_comment_remove"

        private const val LEGACY_SOFTWARE_MODE = "software_mode"
        private const val LEGACY_SOFTWARE_VAL = "software_val"
        private const val LEGACY_LENS_MAKE_MODE = "lens_make_mode"
        private const val LEGACY_LENS_MAKE_VAL = "lens_make_val"
        private const val LEGACY_LENS_MODEL_MODE = "lens_model_mode"
        private const val LEGACY_LENS_MODEL_VAL = "lens_model_val"
        private const val LEGACY_ARTIST_MODE = "artist_mode"
        private const val LEGACY_ARTIST_VAL = "artist_val"
        private const val LEGACY_COPYRIGHT_MODE = "copyright_mode"
        private const val LEGACY_COPYRIGHT_VAL = "copyright_val"
        private const val LEGACY_USER_COMMENT_MODE = "user_comment_mode"
        private const val LEGACY_USER_COMMENT_VAL = "user_comment_val"

        private fun readMigratedText(
            prefs: SharedPreferences,
            newKey: String,
            legacyModeKey: String,
            legacyValKey: String
        ): String {
            if (prefs.contains(newKey)) {
                return prefs.getString(newKey, "").orEmpty()
            }
            val legacyMode = TagMode.fromInt(prefs.getInt(legacyModeKey, 0))
            return if (legacyMode == TagMode.CUSTOM) {
                prefs.getString(legacyValKey, "").orEmpty()
            } else {
                ""
            }
        }

        private fun readMigratedRemoveFlag(
            prefs: SharedPreferences,
            newKey: String,
            removeKey: String,
            legacyModeKey: String,
            resolvedText: String
        ): Boolean {
            if (resolvedText.isNotBlank()) return false
            if (prefs.contains(removeKey)) {
                return prefs.getBoolean(removeKey, false)
            }
            if (!prefs.contains(newKey)) {
                return TagMode.fromInt(prefs.getInt(legacyModeKey, 0)) == TagMode.REMOVE
            }
            return false
        }

        private fun saveMigratedRemoveFlag(
            prefs: SharedPreferences,
            editor: SharedPreferences.Editor,
            textValue: String,
            removeFlag: Boolean?,
            newKey: String,
            removeKey: String,
            legacyModeKey: String
        ) {
            when {
                textValue.isNotBlank() -> editor.putBoolean(removeKey, false)
                removeFlag != null -> editor.putBoolean(removeKey, removeFlag)
                !prefs.contains(removeKey) && !prefs.contains(newKey) -> {
                    val legacyRemoved = TagMode.fromInt(prefs.getInt(legacyModeKey, 0)) == TagMode.REMOVE
                    editor.putBoolean(removeKey, legacyRemoved)
                }
            }
        }

        fun fromPrefs(prefs: SharedPreferences): SpoofConfig {
            val extLensMake = readMigratedText(prefs, KEY_EXT_LENS_MAKE, LEGACY_LENS_MAKE_MODE, LEGACY_LENS_MAKE_VAL)
            val extLensModel = readMigratedText(prefs, KEY_EXT_LENS_MODEL, LEGACY_LENS_MODEL_MODE, LEGACY_LENS_MODEL_VAL)
            val extSoftware = readMigratedText(prefs, KEY_EXT_SOFTWARE, LEGACY_SOFTWARE_MODE, LEGACY_SOFTWARE_VAL)
            val extArtist = readMigratedText(prefs, KEY_EXT_ARTIST, LEGACY_ARTIST_MODE, LEGACY_ARTIST_VAL)
            val extCopyright = readMigratedText(prefs, KEY_EXT_COPYRIGHT, LEGACY_COPYRIGHT_MODE, LEGACY_COPYRIGHT_VAL)
            val extUserComment = readMigratedText(prefs, KEY_EXT_USER_COMMENT, LEGACY_USER_COMMENT_MODE, LEGACY_USER_COMMENT_VAL)

            return SpoofConfig(
                enabled = prefs.getBoolean(KEY_ENABLED, true),
                deviceSpoofEnabled = prefs.getBoolean(KEY_DEVICE_SPOOF_ENABLED, true),
                make = prefs.getString(KEY_MAKE, "Apple Inc.").orEmpty(),
                model = prefs.getString(KEY_MODEL, "iPhone 18 Pro Max").orEmpty(),
                customWatermarkText = prefs.getString(KEY_CUSTOM_WM_TEXT, "").orEmpty(),
                stripXiaomiTags = prefs.getBoolean(KEY_STRIP_XIAOMI, false),
                stripGps = prefs.getBoolean(KEY_STRIP_GPS, false),
                watermarkLocationMode = WatermarkLocationMode.fromKey(
                    prefs.getString(KEY_WM_LOC_MODE, WatermarkLocationMode.AUTO_VI.key)
                ).key,
                watermarkLocationDetail = WatermarkLocationDetail.fromKey(
                    prefs.getString(KEY_WM_LOC_DETAIL, WatermarkLocationDetail.FULL.key)
                ).key,
                customLocationText = prefs.getString(KEY_CUSTOM_LOC_TEXT, "").orEmpty(),
                gpsSpoofEnabled = prefs.getBoolean(KEY_GPS_SPOOF_ENABLED, false),
                gpsLatitude = prefs.getString(KEY_GPS_LATITUDE, "").orEmpty(),
                gpsLongitude = prefs.getString(KEY_GPS_LONGITUDE, "").orEmpty(),
                gpsAltitude = prefs.getString(KEY_GPS_ALTITUDE, "").orEmpty(),
                gpsProcessingMethod = prefs.getString(KEY_GPS_PROCESSING_METHOD, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                gpsSyncUtcTime = prefs.getBoolean(KEY_GPS_SYNC_UTC_TIME, true),
                gpsZeroSpeed = prefs.getBoolean(KEY_GPS_ZERO_SPEED, true),
                locationCacheEpoch = prefs.getLong(KEY_LOCATION_CACHE_EPOCH, 0L),
                configUpdatedAt = prefs.getLong(KEY_CONFIG_UPDATED_AT, 0L),
                customOpticalEnabled = prefs.getBoolean(KEY_CUSTOM_OPTICAL, false),
                hideWatermarkExif = prefs.getBoolean(KEY_HIDE_WM_EXIF, false),
                unlockMediaEditorWatermarks = prefs.getBoolean(KEY_UNLOCK_MEDIA_EDITOR_WM, false),
                appLanguage = prefs.getString(KEY_APP_LANGUAGE, "vi").orEmpty().ifBlank { "vi" },
                focalLength35mm = prefs.getString(KEY_FOCAL_35MM, "").orEmpty(),
                focalCalcMode = FocalCalcMode.fromKey(prefs.getString(KEY_FOCAL_CALC_MODE, null)),
                fNumber = prefs.getString(KEY_FNUMBER, "").orEmpty(),
                exposureTime = prefs.getString(KEY_EXPOSURE, "").orEmpty(),
                iso = prefs.getString(KEY_ISO, "").orEmpty(),
                extAutoFlagshipLens = prefs.getBoolean(KEY_EXT_AUTO_FLAGSHIP_LENS, true),
                extApplyFrontCamera = prefs.getBoolean(KEY_EXT_APPLY_FRONT_CAMERA, false),
                extWatermarkFocalMode = WatermarkFocalMode.fromKey(
                    prefs.getString(KEY_EXT_WATERMARK_FOCAL_MODE, WatermarkFocalMode.PHYSICAL.key)
                ).key,
                extLensMake = extLensMake,
                extLensModel = extLensModel,
                extLensSpec = prefs.getString(KEY_EXT_LENS_SPEC, "").orEmpty(),
                extLensSerial = prefs.getString(KEY_EXT_LENS_SERIAL, "").orEmpty(),
                extBodySerial = prefs.getString(KEY_EXT_BODY_SERIAL, "").orEmpty(),
                extSoftware = extSoftware,
                extArtist = extArtist,
                extCopyright = extCopyright,
                extCameraOwner = prefs.getString(KEY_EXT_CAMERA_OWNER, "").orEmpty(),
                extImageDescription = prefs.getString(KEY_EXT_IMAGE_DESCRIPTION, "").orEmpty(),
                extUserComment = extUserComment,
                extSyncAperture = prefs.getBoolean(KEY_EXT_SYNC_APERTURE, true),
                extSyncShutter = prefs.getBoolean(KEY_EXT_SYNC_SHUTTER, true),
                extSyncFocal = prefs.getBoolean(KEY_EXT_SYNC_FOCAL, true),
                extSyncDigitalZoomReset = prefs.getBoolean(KEY_EXT_SYNC_DIGITAL_ZOOM_RESET, true),
                extSyncSensitivity = prefs.getBoolean(KEY_EXT_SYNC_SENSITIVITY, true),
                extSyncBrightness = prefs.getBoolean(KEY_EXT_SYNC_BRIGHTNESS, false),
                extSyncDatetimeSubsec = prefs.getBoolean(KEY_EXT_SYNC_DATETIME_SUBSEC, false),
                extMaxAperture = prefs.getString(KEY_EXT_MAX_APERTURE, "").orEmpty(),
                extExposureProgram = prefs.getString(KEY_EXT_EXPOSURE_PROGRAM, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extExposureMode = prefs.getString(KEY_EXT_EXPOSURE_MODE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extMeteringMode = prefs.getString(KEY_EXT_METERING_MODE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extExposureComp = prefs.getString(KEY_EXT_EXPOSURE_COMP, "").orEmpty(),
                extWhiteBalance = prefs.getString(KEY_EXT_WHITE_BALANCE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extLightSource = prefs.getString(KEY_EXT_LIGHT_SOURCE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extFlash = prefs.getString(KEY_EXT_FLASH, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extSceneCaptureType = prefs.getString(KEY_EXT_SCENE_CAPTURE_TYPE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extContrast = prefs.getString(KEY_EXT_CONTRAST, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extSaturation = prefs.getString(KEY_EXT_SATURATION, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extSharpness = prefs.getString(KEY_EXT_SHARPNESS, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extDigitalZoom = prefs.getString(KEY_EXT_DIGITAL_ZOOM, "").orEmpty(),
                extColorSpace = prefs.getString(KEY_EXT_COLOR_SPACE, OPT_KEEP).orEmpty().ifBlank { OPT_KEEP },
                extRemoveLensMake = readMigratedRemoveFlag(prefs, KEY_EXT_LENS_MAKE, KEY_EXT_LENS_MAKE_REMOVE, LEGACY_LENS_MAKE_MODE, extLensMake),
                extRemoveLensModel = readMigratedRemoveFlag(prefs, KEY_EXT_LENS_MODEL, KEY_EXT_LENS_MODEL_REMOVE, LEGACY_LENS_MODEL_MODE, extLensModel),
                extRemoveSoftware = readMigratedRemoveFlag(prefs, KEY_EXT_SOFTWARE, KEY_EXT_SOFTWARE_REMOVE, LEGACY_SOFTWARE_MODE, extSoftware),
                extRemoveArtist = readMigratedRemoveFlag(prefs, KEY_EXT_ARTIST, KEY_EXT_ARTIST_REMOVE, LEGACY_ARTIST_MODE, extArtist),
                extRemoveCopyright = readMigratedRemoveFlag(prefs, KEY_EXT_COPYRIGHT, KEY_EXT_COPYRIGHT_REMOVE, LEGACY_COPYRIGHT_MODE, extCopyright),
                extRemoveUserComment = readMigratedRemoveFlag(prefs, KEY_EXT_USER_COMMENT, KEY_EXT_USER_COMMENT_REMOVE, LEGACY_USER_COMMENT_MODE, extUserComment)
            )
        }
    }
}
