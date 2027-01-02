// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.hardware.camera2.CameraCharacteristics
import io.github.camexifspoofer.model.DeviceCameraProfile
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.LensSpec
import io.github.camexifspoofer.model.OpticsResolver
import io.github.camexifspoofer.model.SpoofConfig
import org.json.JSONObject
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToLong

object ExifAntiCheckEngine {

    private val registeredExifClasses: MutableSet<Class<*>> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val OFFSET_REGEX = Regex("""^[+-]\d{2}:\d{2}$""")
    private val DATETIME_REGEX = Regex("""^\d{4}[-:]\d{2}[-:]\d{2}\s+\d{2}:\d{2}:\d{2}$""")

    val GPS_EXIF_TAGS = listOf(
        "GPSVersionID",
        "GPSLatitude", "GPSLatitudeRef",
        "GPSLongitude", "GPSLongitudeRef",
        "GPSAltitude", "GPSAltitudeRef",
        "GPSTimeStamp", "GPSDateStamp",
        "GPSSatellites", "GPSStatus", "GPSMeasureMode", "GPSDOP",
        "GPSSpeedRef", "GPSSpeed",
        "GPSTrackRef", "GPSTrack",
        "GPSImgDirectionRef", "GPSImgDirection",
        "GPSMapDatum",
        "GPSDestLatitudeRef", "GPSDestLatitude",
        "GPSDestLongitudeRef", "GPSDestLongitude",
        "GPSDestBearingRef", "GPSDestBearing",
        "GPSDestDistanceRef", "GPSDestDistance",
        "GPSProcessingMethod", "GPSAreaInformation",
        "GPSDifferential", "GPSHPositioningError"
    )

    val SPOOF_STRIP_AUX_GPS_TAGS = listOf(
        "GPSTrack", "GPSTrackRef",
        "GPSImgDirection", "GPSImgDirectionRef",
        "GPSDOP", "GPSHPositioningError",
        "GPSDestBearing", "GPSDestBearingRef",
        "GPSDestDistance", "GPSDestDistanceRef"
    )

    private val ALLOWED_EXPOSURE_PROGRAMS = setOf("1", "2", "3", "4")
    private val ALLOWED_EXPOSURE_MODES = setOf("0", "1", "2")
    private val ALLOWED_METERING_MODES = setOf("1", "2", "3", "5")
    private val ALLOWED_WHITE_BALANCES = setOf("0", "1")
    private val ALLOWED_LIGHT_SOURCES = setOf("0", "1", "3", "4", "10", "11", "21")
    private val ALLOWED_FLASH_VALUES = setOf("1", "16", "24", "32")
    private val ALLOWED_SCENE_TYPES = setOf("0", "1", "2", "3")
    private val ALLOWED_TONE_VALUES = setOf("0", "1", "2")
    private val ALLOWED_COLOR_SPACES = setOf("1", "65535")
    private val ALLOWED_GPS_METHODS = setOf("network", "gps", "fused")

    /**
     * Dynamically registers standard EXIF 2.32 tag 0xA435 (LensSerialNumber, ASCII) into
     * MiuiExifInterface's ExifIFD tag maps if missing so setAttribute("LensSerialNumber", ...) succeeds.
     */
    private fun ensureLensSerialTagRegistered(exifCls: Class<*>) {
        if (!registeredExifClasses.add(exifCls)) return
        runCatching {
            var sampleTag: Any? = null
            val writingMaps = ArrayList<MutableMap<Any?, Any?>>()
            val readingMaps = ArrayList<MutableMap<Any?, Any?>>()

            for (f in exifCls.declaredFields) {
                if (!Modifier.isStatic(f.modifiers)) continue
                val type = f.type
                if (!type.isArray) continue
                val comp = type.componentType ?: continue
                if (!MutableMap::class.java.isAssignableFrom(comp)) continue
                f.isAccessible = true
                val arr = f.get(null) as? Array<*> ?: continue
                for (elem in arr) {
                    @Suppress("UNCHECKED_CAST")
                    val map = elem as? MutableMap<Any?, Any?> ?: continue
                    val lensModelByStr = map["LensModel"]
                    if (lensModelByStr != null) {
                        sampleTag = lensModelByStr
                        if (!map.containsKey("LensSerialNumber")) {
                            writingMaps.add(map)
                        }
                    }
                    val lensModelByNum = map[0xA434]
                    if (lensModelByNum != null) {
                        if (sampleTag == null) sampleTag = lensModelByNum
                        if (!map.containsKey(0xA435)) {
                            readingMaps.add(map)
                        }
                    }
                }
            }

            val proto = sampleTag ?: return
            val ctor = proto.javaClass.getDeclaredConstructor(
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val lensSerialTag = ctor.newInstance("LensSerialNumber", 0xA435, 2) // 2 = ASCII
            writingMaps.forEach { it["LensSerialNumber"] = lensSerialTag }
            readingMaps.forEach { it[0xA435] = lensSerialTag }
        }
    }

    fun apply(
        exifObj: Any,
        cfg: SpoofConfig,
        setAttr: Method,
        removeAttr: Method?,
        getAttr: Method?,
        stripGpsFromJson: (JSONObject) -> Boolean,
        hardwareProfile: DeviceCameraProfile? = null,
        liveFacing: Int? = null
    ) {
        ensureLensSerialTagRegistered(exifObj.javaClass)

        fun setTag(tag: String, value: String) {
            runCatching { setAttr.invoke(exifObj, tag, value) }
        }

        fun removeTag(tag: String) {
            if (removeAttr != null) {
                runCatching { removeAttr.invoke(exifObj, tag) }
            } else {
                runCatching { setAttr.invoke(exifObj, tag, null) }
            }
        }

        fun getTag(tag: String): String? {
            if (getAttr == null) return null
            return runCatching { getAttr.invoke(exifObj, tag) as? String }.getOrNull()
        }

        // ==================== 0. Snapshot Real Sensor EXIF ====================
        val origFocalMm = parseExifRationalOrDouble(getTag("FocalLength"))?.takeIf { it > 0.0 }
        val origFocal35 = getTag("FocalLengthIn35mmFilm")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val origFNumber = parseExifRationalOrDouble(getTag("FNumber"))?.takeIf { it > 0.0 }
        val origMaxApertureApex = parseExifRationalOrDouble(getTag("MaxApertureValue"))?.takeIf { it >= 0.0 }
        val origExposureSec = parseExifRationalOrDouble(getTag("ExposureTime"))?.takeIf { it > 0.0 }
        val origIso = (getTag("PhotographicSensitivity") ?: getTag("ISOSpeedRatings"))
            ?.trim()?.toIntOrNull()?.takeIf { it > 0 }

        // ==================== 1. Core Device Make & Model ====================
        val cleanMake = if (cfg.deviceSpoofEnabled) cfg.make.trim() else ""
        val cleanModel = if (cfg.deviceSpoofEnabled) cfg.model.trim() else ""
        if (cfg.deviceSpoofEnabled) {
            if (cleanMake.isNotEmpty()) {
                setTag("Make", cleanMake)
            }
            if (cleanModel.isNotEmpty()) {
                setTag("Model", cleanModel)
            }
        }

        // ==================== 2. XiaomiProduct (0x9A00 / XiaomiModel) & micamedit Safety ====================
        // Always keep XiaomiProduct synced strictly to cleanModel so HyperOS Gallery Details displays
        // the exact EXIF Model (never custom watermark text). Custom watermark device names for
        // micamedit editing are carried via XiaomiAuxiliaryInfo (0x889E -> waterName) and read by
        // MediaEditorWatermarkHook.
        val wmName = cfg.effectiveWatermarkDeviceName()
        if (cfg.stripXiaomiTags) {
            removeTag("XiaomiProduct")
            removeTag("themeCustomize")
            removeTag("MakerNote")
            removeTag("XiaomiComment")
        } else if (cfg.deviceSpoofEnabled && cleanModel.isNotEmpty()) {
            setTag("XiaomiProduct", cleanModel)
        }

        // ==================== 3. XiaomiAuxiliaryInfo (0x889E) Sync ====================
        if ((wmName.isNotEmpty() || cfg.stripGps) && getAttr != null) {
            val auxRaw = getTag("XiaomiAuxiliaryInfo")
            if (!auxRaw.isNullOrBlank() && auxRaw.trim().startsWith("{")) {
                runCatching {
                    val json = JSONObject(auxRaw)
                    var changed = false
                    if (wmName.isNotEmpty()) {
                        json.put("waterLogo", "")
                        json.put("waterName", wmName)
                        changed = true
                    }
                    if (cfg.stripGps && stripGpsFromJson(json)) {
                        changed = true
                    }
                    if (changed) {
                        setTag("XiaomiAuxiliaryInfo", json.toString())
                    }
                }
            }
        }

        // ==================== 4. Primary Optical Overrides + Unified OpticsResolver ====================
        val userForcedFocal35 = if (cfg.customOpticalEnabled) {
            cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 }
        } else {
            null
        }
        val userForcedFNumber = if (cfg.customOpticalEnabled) {
            parsePositiveAperture(cfg.fNumber)
        } else {
            null
        }
        val userForcedExposureSec = if (cfg.customOpticalEnabled) {
            parseExposureSeconds(cfg.exposureTime)
        } else {
            null
        }
        val userForcedIso = if (cfg.customOpticalEnabled) {
            SpoofConfig.parseClampedIso(cfg.iso)
        } else {
            null
        }

        val isFrontCamera = when (liveFacing) {
            CameraCharacteristics.LENS_FACING_FRONT -> true
            CameraCharacteristics.LENS_FACING_BACK -> false
            else -> hardwareProfile?.isLikelyFrontCamera(origFocalMm, origFNumber) == true
        }

        val resolvedOptics = OpticsResolver.resolve(
            cfg = cfg,
            profile = hardwareProfile,
            isFrontCamera = isFrontCamera,
            liveFocal35 = origFocal35,
            livePhysicalFocalMm = origFocalMm,
            liveFNumber = origFNumber,
            userForcedFocal35 = userForcedFocal35,
            userForcedFNumber = userForcedFNumber
        )

        val finalFocal35: Int? = resolvedOptics.equivalentFocal35
        val finalPhysicalFocalMm: Double? = resolvedOptics.physicalFocalMm
        val finalFNumber: Double? = resolvedOptics.finalFNumber
        val finalExposureSec: Double? = userForcedExposureSec ?: origExposureSec
        val finalIso: Int? = (userForcedIso ?: origIso)?.coerceIn(1, SpoofConfig.MAX_ISO)
        val matchedLensMaxAperture: Double? = resolvedOptics.maxAperture

        if (resolvedOptics.matchedLens != null) {
            resolvedOptics.lensMake?.let { setTag("LensMake", it) }
            resolvedOptics.lensModel?.let { setTag("LensModel", it) }
            if (cfg.extLensSpec.isBlank()) {
                resolvedOptics.lensSpecExif?.let { setTag("LensSpecification", it) }
            }
        }

        // Write primary optical overrides & Group 3 Physical Anti-Check Auto-Sync
        if (finalFocal35 != null && resolvedOptics.shouldWriteFocalTags) {
            setTag("FocalLengthIn35mmFilm", finalFocal35.toString())
            if (finalPhysicalFocalMm != null && finalPhysicalFocalMm > 0.0) {
                setTag("FocalLength", FocalLengthCalculator.toExifRational(finalPhysicalFocalMm))
            }
        }

        val manualMaxAperture = parsePositiveAperture(cfg.extMaxAperture)
        val hasApertureOverride = userForcedFNumber != null ||
            resolvedOptics.shouldWriteFNumberTag ||
            resolvedOptics.fNumberWasClamped ||
            resolvedOptics.matchedLens != null

        if (finalFNumber != null && finalFNumber > 0.0) {
            if (resolvedOptics.shouldWriteFNumberTag ||
                (resolvedOptics.fNumberWasClamped && (origFNumber == null || abs(finalFNumber - origFNumber) > 1e-3))
            ) {
                setTag("FNumber", formatCleanDecimal(finalFNumber))
            }
            if (hasApertureOverride && (cfg.extSyncAperture || userForcedFNumber != null)) {
                val av = apertureToApex(finalFNumber)
                setTag("ApertureValue", formatRational(av, signed = false))

                if (manualMaxAperture == null) {
                    when {
                        matchedLensMaxAperture != null -> {
                            val maxAv = apertureToApex(matchedLensMaxAperture)
                            setTag("MaxApertureValue", formatRational(maxAv, signed = false))
                        }
                        origMaxApertureApex == null || origMaxApertureApex > av -> {
                            setTag("MaxApertureValue", formatRational(av, signed = false))
                        }
                    }
                }
            }
        }

        if (manualMaxAperture != null) {
            val manualMaxAv = apertureToApex(manualMaxAperture)
            setTag("MaxApertureValue", formatRational(manualMaxAv, signed = false))
        }

        if (userForcedExposureSec != null) {
            setTag("ExposureTime", userForcedExposureSec.toString())
            if (cfg.extSyncShutter) {
                // APEX Tv = -log2(t); negative for long exposures > 1s -> MUST be written as signed SRATIONAL
                val tv = -(ln(userForcedExposureSec) / ln(2.0))
                if (tv.isFinite()) {
                    setTag("ShutterSpeedValue", formatRational(tv, signed = true))
                }
            }
        }

        if (userForcedIso != null) {
            val isoStr = userForcedIso.coerceIn(1, SpoofConfig.MAX_ISO).toString()
            setTag("PhotographicSensitivity", isoStr)
            setTag("ISOSpeedRatings", isoStr)
            if (cfg.extSyncSensitivity) {
                setTag("SensitivityType", "3")
                setTag("ISOSpeed", isoStr)
                setTag("RecommendedExposureIndex", isoStr)
            }
        }

        // Group 3: DigitalZoomRatio Anti-Check (manual Group 4 input overrides below if non-blank)
        if (cfg.extDigitalZoom.isBlank()) {
            resolvedOptics.digitalZoomRatio?.let { dz ->
                if (dz.isFinite() && dz > 0.0) {
                    setTag("DigitalZoomRatio", formatRational(dz, signed = false, scale = 100L))
                }
            }
        }

        // Group 3: Optional BrightnessValue sync: Bv = Av + Tv - log2(ISO / 3.125)
        if (cfg.extSyncBrightness &&
            finalFNumber != null && finalFNumber > 0.0 &&
            finalExposureSec != null && finalExposureSec > 0.0 &&
            finalIso != null && finalIso > 0
        ) {
            val avRaw = 2.0 * (ln(finalFNumber) / ln(2.0))
            val tvRaw = -(ln(finalExposureSec) / ln(2.0))
            val svRaw = ln(finalIso.toDouble() / 3.125) / ln(2.0)
            val bv = avRaw + tvRaw - svRaw
            if (bv.isFinite()) {
                setTag("BrightnessValue", formatRational(bv, signed = true, scale = 100L))
            }
        }

        // Group 3: DateTime / SubSecTime / OffsetTime consistency sync
        if (cfg.extSyncDatetimeSubsec) {
            syncDateTimeAndSubSec(
                getTag = ::getTag,
                setTag = ::setTag
            )
        }

        fun applyExtTextTag(tag: String, value: String, removeIfBlank: Boolean) {
            val trimmed = value.trim()
            when {
                trimmed.isNotEmpty() -> setTag(tag, trimmed)
                removeIfBlank -> removeTag(tag)
            }
        }

        // ==================== 5. Tab 3 Manual Overrides (Groups 1, 2, 4) ====================
        // Group 1: Lens & Body (manual text overrides take highest priority when non-blank)
        applyExtTextTag("LensMake", cfg.extLensMake, cfg.extRemoveLensMake == true)
        applyExtTextTag("LensModel", cfg.extLensModel, cfg.extRemoveLensModel == true)
        cfg.extLensSpec.trim().takeIf { it.isNotEmpty() }?.let { rawSpec ->
            LensSpec.parseCustomLensSpecToExif(rawSpec)?.let { formattedSpec ->
                setTag("LensSpecification", formattedSpec)
            }
        }
        cfg.extLensSerial.trim().takeIf { it.isNotEmpty() }?.let { setTag("LensSerialNumber", it) }
        cfg.extBodySerial.trim().takeIf { it.isNotEmpty() }?.let { setTag("BodySerialNumber", it) }
        applyExtTextTag("Software", cfg.extSoftware, cfg.extRemoveSoftware == true)

        // Group 2: Author, Copyright & Description
        applyExtTextTag("Artist", cfg.extArtist, cfg.extRemoveArtist == true)
        applyExtTextTag("Copyright", cfg.extCopyright, cfg.extRemoveCopyright == true)
        cfg.extCameraOwner.trim().takeIf { it.isNotEmpty() }?.let { setTag("CameraOwnerName", it) }
        cfg.extImageDescription.trim().takeIf { it.isNotEmpty() }?.let { setTag("ImageDescription", it) }
        applyExtTextTag("UserComment", cfg.extUserComment, cfg.extRemoveUserComment == true)

        // Group 4: Secondary Exposure & Lighting Tags
        if (cfg.extExposureProgram in ALLOWED_EXPOSURE_PROGRAMS) {
            setTag("ExposureProgram", cfg.extExposureProgram)
        }
        if (cfg.extExposureMode in ALLOWED_EXPOSURE_MODES) {
            setTag("ExposureMode", cfg.extExposureMode)
        }
        if (cfg.extMeteringMode in ALLOWED_METERING_MODES) {
            setTag("MeteringMode", cfg.extMeteringMode)
        }
        parseExposureCompEv(cfg.extExposureComp)?.let { ev ->
            setTag("ExposureBiasValue", formatRational(ev, signed = true, scale = 100L))
        }
        if (cfg.extWhiteBalance in ALLOWED_WHITE_BALANCES) {
            setTag("WhiteBalance", cfg.extWhiteBalance)
        }
        if (cfg.extLightSource in ALLOWED_LIGHT_SOURCES) {
            setTag("LightSource", cfg.extLightSource)
        }
        if (cfg.extFlash in ALLOWED_FLASH_VALUES) {
            setTag("Flash", cfg.extFlash)
        }
        if (cfg.extSceneCaptureType in ALLOWED_SCENE_TYPES) {
            setTag("SceneCaptureType", cfg.extSceneCaptureType)
        }
        if (cfg.extContrast in ALLOWED_TONE_VALUES) {
            setTag("Contrast", cfg.extContrast)
        }
        if (cfg.extSaturation in ALLOWED_TONE_VALUES) {
            setTag("Saturation", cfg.extSaturation)
        }
        if (cfg.extSharpness in ALLOWED_TONE_VALUES) {
            setTag("Sharpness", cfg.extSharpness)
        }
        parseDigitalZoom(cfg.extDigitalZoom)?.let { zoom ->
            setTag("DigitalZoomRatio", formatRational(zoom, signed = false, scale = 100L))
        }
        if (cfg.extColorSpace in ALLOWED_COLOR_SPACES) {
            setTag("ColorSpace", cfg.extColorSpace)
        }

        // ==================== 6. Tab 2 GPS Cluster (Strip vs Custom Spoof vs Native) ====================
        if (cfg.stripGps) {
            GPS_EXIF_TAGS.forEach(::removeTag)
        } else {
            val spoofGps = cfg.parseSpoofedGpsPoint()
            if (spoofGps != null) {
                applySpoofedGpsTags(
                    spoofGps = spoofGps,
                    cfg = cfg,
                    getTag = ::getTag,
                    setTag = ::setTag,
                    removeTag = ::removeTag
                )
            } else if (cfg.gpsProcessingMethod in ALLOWED_GPS_METHODS && !getTag("GPSLatitude").isNullOrBlank()) {
                setTag("GPSProcessingMethod", cfg.gpsProcessingMethod)
            }
        }
    }

    private fun applySpoofedGpsTags(
        spoofGps: io.github.camexifspoofer.model.SpoofedGpsPoint,
        cfg: SpoofConfig,
        getTag: (String) -> String?,
        setTag: (String, String) -> Unit,
        removeTag: (String) -> Unit
    ) {
        val lat = spoofGps.latitude
        val lng = spoofGps.longitude
        setTag("GPSLatitudeRef", if (lat >= 0.0) "N" else "S")
        setTag("GPSLatitude", toExifGpsDmsRational(lat))
        setTag("GPSLongitudeRef", if (lng >= 0.0) "E" else "W")
        setTag("GPSLongitude", toExifGpsDmsRational(lng))

        val alt = spoofGps.altitudeMeters
        if (alt != null) {
            setTag("GPSAltitudeRef", if (alt < 0.0) "1" else "0")
            setTag("GPSAltitude", formatRational(abs(alt), signed = false, scale = 100L))
        } else {
            setTag("GPSAltitudeRef", "0")
            setTag("GPSAltitude", "0/1")
        }

        val method = cfg.gpsProcessingMethod
        if (method in ALLOWED_GPS_METHODS) {
            setTag("GPSProcessingMethod", method)
        } else if (getTag("GPSProcessingMethod").isNullOrBlank()) {
            setTag("GPSProcessingMethod", "network")
        }

        if (cfg.gpsZeroSpeed) {
            setTag("GPSSpeedRef", "K")
            setTag("GPSSpeed", "0/1")
        }

        if (cfg.gpsSyncUtcTime) {
            computeSyncedUtcDateTime(getTag)?.let { (dateStamp, timeStamp) ->
                setTag("GPSDateStamp", dateStamp)
                setTag("GPSTimeStamp", timeStamp)
            }
        }

        // Remove residual moving-sensor GPS tags (track/bearing/heading/DOP/error)
        // so spoofed static coordinates do not conflict with live sensor metadata.
        SPOOF_STRIP_AUX_GPS_TAGS.forEach(removeTag)
    }

    private fun syncDateTimeAndSubSec(
        getTag: (String) -> String?,
        setTag: (String, String) -> Unit
    ) {
        fun setIfChanged(tag: String, value: String) {
            if (getTag(tag) != value) {
                setTag(tag, value)
            }
        }

        val baseDt = listOf(
            getTag("DateTimeOriginal"),
            getTag("DateTimeDigitized"),
            getTag("DateTime")
        ).firstNotNullOfOrNull { raw ->
            raw?.trim()?.takeIf { DATETIME_REGEX.matches(it) }?.replace('-', ':')
        }

        if (baseDt != null) {
            setIfChanged("DateTime", baseDt)
            setIfChanged("DateTimeOriginal", baseDt)
            setIfChanged("DateTimeDigitized", baseDt)

            val baseSubSec = listOf(
                getTag("SubSecTimeOriginal"),
                getTag("SubSecTimeDigitized"),
                getTag("SubSecTime")
            ).firstNotNullOfOrNull { raw ->
                raw?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            }
            if (baseSubSec != null) {
                setIfChanged("SubSecTime", baseSubSec)
                setIfChanged("SubSecTimeOriginal", baseSubSec)
                setIfChanged("SubSecTimeDigitized", baseSubSec)
            }

            val baseOffset = listOf(
                getTag("OffsetTimeOriginal"),
                getTag("OffsetTimeDigitized"),
                getTag("OffsetTime")
            ).firstNotNullOfOrNull { raw ->
                raw?.trim()?.takeIf { OFFSET_REGEX.matches(it) }
            } ?: formatSystemTimezoneOffset()

            setIfChanged("OffsetTime", baseOffset)
            setIfChanged("OffsetTimeOriginal", baseOffset)
            setIfChanged("OffsetTimeDigitized", baseOffset)
        }
    }

    private fun computeSyncedUtcDateTime(getTag: (String) -> String?): Pair<String, String>? {
        val dtStr = (getTag("DateTimeOriginal") ?: getTag("DateTime"))
            ?.trim()
            ?.takeIf { DATETIME_REGEX.matches(it) }
            ?.replace('-', ':')
        val offsetStr = (getTag("OffsetTimeOriginal") ?: getTag("OffsetTime"))
            ?.trim()
            ?.takeIf { OFFSET_REGEX.matches(it) }
        val subSecStr = (getTag("SubSecTimeOriginal") ?: getTag("SubSecTime")).orEmpty().trim()
        // Deterministic 0..3s GPS fix lead time so Z() and f0() hooks always write the exact same second
        val deterministicLagSec = (subSecStr.filter { it.isDigit() }.take(3).toIntOrNull() ?: 2) % 4

        val epochMillis = if (dtStr != null) {
            val tz = if (offsetStr != null) {
                TimeZone.getTimeZone("GMT$offsetStr")
            } else {
                TimeZone.getDefault()
            }
            val parser = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                timeZone = tz
            }
            runCatching { parser.parse(dtStr)?.time }.getOrNull()
        } else {
            null
        } ?: System.currentTimeMillis()

        val adjustedUtcMillis = (epochMillis - deterministicLagSec * 1000L).coerceAtLeast(0L)
        val utcTz = TimeZone.getTimeZone("UTC")
        val dateFmt = SimpleDateFormat("yyyy:MM:dd", Locale.US).apply { timeZone = utcTz }
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = utcTz }
        val date = Date(adjustedUtcMillis)
        return dateFmt.format(date) to timeFmt.format(date)
    }

    private fun formatSystemTimezoneOffset(): String {
        val totalMin = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
        val sign = if (totalMin >= 0) "+" else "-"
        val absMin = abs(totalMin)
        return String.format(Locale.US, "%s%02d:%02d", sign, absMin / 60, absMin % 60)
    }

    fun toExifGpsDmsRational(coord: Double): String {
        var v = abs(coord)
        val deg = v.toLong()
        v = (v - deg) * 60.0
        val min = v.toLong()
        val secScaled = ((v - min) * 60.0 * 10_000_000.0).roundToLong().coerceAtLeast(0L)
        return "$deg/1,$min/1,$secScaled/10000000"
    }

    fun apertureToApex(fNumber: Double): Double {
        if (!fNumber.isFinite() || fNumber <= 0.0) return 0.0
        // ApertureValue / MaxApertureValue in EXIF 2.32 are URATIONAL (unsigned >= 0)
        return (2.0 * (ln(fNumber) / ln(2.0))).coerceAtLeast(0.0)
    }

    fun apexToFNumber(apex: Double): Double = 2.0.pow(apex / 2.0)

    fun parsePositiveAperture(raw: String): Double? {
        val cleaned = raw.trim()
            .removePrefix("f/")
            .removePrefix("F/")
            .replace(',', '.')
        if (cleaned.isEmpty()) return null
        return parseExifRationalOrDouble(cleaned)?.takeIf { it > 0.0 && it <= 128.0 }
    }

    fun parseExposureSeconds(raw: String): Double? {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S").replace(',', '.')
        if (cleaned.isEmpty()) return null
        return parseExifRationalOrDouble(cleaned)?.takeIf { it > 0.0 && it <= 3600.0 }
    }

    fun parseExposureCompEv(raw: String): Double? {
        val cleaned = raw.trim()
            .removeSuffix("EV")
            .removeSuffix("ev")
            .trim()
            .removePrefix("+")
            .replace(',', '.')
        if (cleaned.isEmpty()) return null
        return parseExifRationalOrDouble(cleaned)?.takeIf { abs(it) <= 15.0 }
    }

    fun parseDigitalZoom(raw: String): Double? {
        val cleaned = raw.trim().removeSuffix("x").removeSuffix("X").replace(',', '.')
        if (cleaned.isEmpty()) return null
        return parseExifRationalOrDouble(cleaned)?.takeIf { it >= 0.0 && it <= 200.0 }
    }

    fun formatCleanDecimal(value: Double): String {
        val rounded = (value * 100.0).roundToLong() / 100.0
        return String.format(Locale.US, "%.2f", rounded)
            .trimEnd('0')
            .trimEnd('.')
    }

    fun formatRational(value: Double, signed: Boolean, scale: Long = 10000L): String {
        val clamped = if (signed) value else value.coerceAtLeast(0.0)
        val scaled = round(clamped * scale).toLong()
        if (scaled == 0L) return "0/1"
        val divisor = gcd(abs(scaled), scale)
        return "${scaled / divisor}/${scale / divisor}"
    }

    fun parseExifRationalOrDouble(raw: String?): Double? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.contains("/")) {
            val parts = s.split("/")
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull() ?: return null
                if (d != 0.0) {
                    return (n / d).takeIf { it.isFinite() }
                }
            }
            return null
        }
        return s.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun gcd(a: Long, b: Long): Long {
        var x = a
        var y = b
        while (y != 0L) {
            val t = x % y
            x = y
            y = t
        }
        return if (x == 0L) 1L else x
    }
}
