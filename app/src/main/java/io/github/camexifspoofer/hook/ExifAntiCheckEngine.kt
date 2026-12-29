// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import io.github.camexifspoofer.model.FocalCalcMode
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.LensCatalogRepository
import io.github.camexifspoofer.model.LensSpec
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
        stripGpsFromJson: (JSONObject) -> Boolean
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
        // Preserve XiaomiProduct synced to clean watermark name by default so HyperOS Gallery (micamedit)
        // retains non-destructive Leica watermark editing & UltraHDR compatibility.
        // When deviceSpoofEnabled is OFF (and stripXiaomiTags is OFF), keep native XiaomiProduct untouched.
        val wmName = cfg.effectiveWatermarkDeviceName()
        if (cfg.stripXiaomiTags) {
            removeTag("XiaomiProduct")
            removeTag("themeCustomize")
            removeTag("MakerNote")
            removeTag("XiaomiComment")
        } else if (cfg.deviceSpoofEnabled) {
            val productName = wmName.ifBlank { cleanModel }
            if (productName.isNotEmpty()) {
                setTag("XiaomiProduct", productName)
            }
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

        // ==================== 4. Primary Optical Overrides + Smart Lens Auto-Matcher ====================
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

        val targetFocal35 = userForcedFocal35 ?: origFocal35
        val targetFNumber = userForcedFNumber ?: origFNumber
        val cameraBody = LensCatalogRepository.resolveCameraBody(cleanMake, cleanModel)

        val hasManualLensOverride = cfg.extLensMake.isNotBlank() || cfg.extLensModel.isNotBlank()
        val matchedLens = if (cfg.extAutoFlagshipLens && !hasManualLensOverride && cameraBody != null && targetFocal35 != null) {
            LensCatalogRepository.resolveFlagshipLens(
                make = cleanMake,
                model = cleanModel,
                targetFocal35 = targetFocal35,
                targetFNumber = targetFNumber,
                clampFNumberWhenSlower = (userForcedFNumber == null && cfg.extSyncAperture)
            )
        } else {
            null
        }

        var finalFocal35: Int? = targetFocal35
        var finalPhysicalFocalMm: Double? = origFocalMm
        var finalFNumber: Double? = targetFNumber
        val finalExposureSec: Double? = userForcedExposureSec ?: origExposureSec
        val finalIso: Int? = userForcedIso ?: origIso
        var matchedLensMaxAperture: Double? = null

        if (matchedLens != null) {
            setTag("LensMake", matchedLens.lens.lensMake)
            setTag("LensModel", matchedLens.lens.lensModel)
            if (cfg.extLensSpec.isBlank()) {
                setTag("LensSpecification", matchedLens.lens.toExifLensSpecification())
            }
            matchedLensMaxAperture = matchedLens.effectiveMaxAperture
            if (cfg.extSyncFocal || userForcedFocal35 != null) {
                finalPhysicalFocalMm = matchedLens.physicalFocalMm
                finalFocal35 = matchedLens.focal35mm
            }
            if (matchedLens.clampedFNumber != null && userForcedFNumber == null && cfg.extSyncAperture) {
                finalFNumber = matchedLens.clampedFNumber
            }
        } else {
            // Non-auto-lens focal length computation (Camera body crop or Smartphone dynamic ratio)
            if (userForcedFocal35 != null) {
                finalFocal35 = userForcedFocal35
                finalPhysicalFocalMm = if (cameraBody != null &&
                    cfg.focalCalcMode == FocalCalcMode.AUTO_PHONE &&
                    cfg.extSyncFocal
                ) {
                    FocalLengthCalculator.computePhysicalFocalForCrop(
                        userForcedFocal35,
                        cameraBody.sensorFormat.cropFactor
                    )
                } else {
                    FocalLengthCalculator.computePhysicalFocalMm(
                        focal35mm = userForcedFocal35,
                        mode = cfg.focalCalcMode,
                        origPhysicalMm = origFocalMm,
                        origFocal35mm = origFocal35
                    )
                }
            } else if (cameraBody != null && cfg.extSyncFocal && origFocal35 != null) {
                // Dedicated camera preset with default Tab 2 focal & Auto-Lens OFF: still convert physical focal to body sensor crop
                finalFocal35 = origFocal35
                finalPhysicalFocalMm = FocalLengthCalculator.computePhysicalFocalForCrop(
                    origFocal35,
                    cameraBody.sensorFormat.cropFactor
                )
            }
        }

        // Write primary optical overrides & Group 3 Physical Anti-Check Auto-Sync
        if (finalFocal35 != null && (userForcedFocal35 != null || matchedLens != null || (cameraBody != null && cfg.extSyncFocal))) {
            setTag("FocalLengthIn35mmFilm", finalFocal35.toString())
            if (finalPhysicalFocalMm != null && finalPhysicalFocalMm > 0.0) {
                setTag("FocalLength", FocalLengthCalculator.toExifRational(finalPhysicalFocalMm))
            }
        }

        val manualMaxAperture = parsePositiveAperture(cfg.extMaxAperture)

        if (finalFNumber != null && finalFNumber > 0.0) {
            if (userForcedFNumber != null || (matchedLens?.clampedFNumber != null && finalFNumber != origFNumber)) {
                setTag("FNumber", formatCleanDecimal(finalFNumber))
            }
            if (cfg.extSyncAperture || userForcedFNumber != null || matchedLens != null) {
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
        }
        if (finalExposureSec != null && finalExposureSec > 0.0 && (cfg.extSyncShutter || userForcedExposureSec != null)) {
            val tv = -(ln(finalExposureSec) / ln(2.0))
            setTag("ShutterSpeedValue", formatRational(tv, signed = true))
        }

        if (userForcedIso != null) {
            val isoStr = userForcedIso.toString()
            setTag("PhotographicSensitivity", isoStr)
            setTag("ISOSpeedRatings", isoStr)
            setTag("SensitivityType", "3")
            setTag("ISOSpeed", isoStr)
            setTag("RecommendedExposureIndex", isoStr)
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

        // ==================== 5. Tab 3 Manual Overrides (Groups 1, 2, 4) ====================
        // Group 1: Lens & Body (manual text overrides take highest priority when non-blank)
        cfg.extLensMake.trim().takeIf { it.isNotEmpty() }?.let { setTag("LensMake", it) }
        cfg.extLensModel.trim().takeIf { it.isNotEmpty() }?.let { setTag("LensModel", it) }
        cfg.extLensSpec.trim().takeIf { it.isNotEmpty() }?.let { rawSpec ->
            LensSpec.parseCustomLensSpecToExif(rawSpec)?.let { formattedSpec ->
                setTag("LensSpecification", formattedSpec)
            }
        }
        cfg.extLensSerial.trim().takeIf { it.isNotEmpty() }?.let { setTag("LensSerialNumber", it) }
        cfg.extBodySerial.trim().takeIf { it.isNotEmpty() }?.let { setTag("BodySerialNumber", it) }
        cfg.extSoftware.trim().takeIf { it.isNotEmpty() }?.let { setTag("Software", it) }

        // Group 2: Author, Copyright & Description
        cfg.extArtist.trim().takeIf { it.isNotEmpty() }?.let { setTag("Artist", it) }
        cfg.extCopyright.trim().takeIf { it.isNotEmpty() }?.let { setTag("Copyright", it) }
        cfg.extCameraOwner.trim().takeIf { it.isNotEmpty() }?.let { setTag("CameraOwnerName", it) }
        cfg.extImageDescription.trim().takeIf { it.isNotEmpty() }?.let { setTag("ImageDescription", it) }
        cfg.extUserComment.trim().takeIf { it.isNotEmpty() }?.let { setTag("UserComment", it) }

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
                    setTag = ::setTag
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
        setTag: (String, String) -> Unit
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
    }

    private fun syncDateTimeAndSubSec(
        getTag: (String) -> String?,
        setTag: (String, String) -> Unit
    ) {
        val baseDt = listOf(
            getTag("DateTimeOriginal"),
            getTag("DateTimeDigitized"),
            getTag("DateTime")
        ).firstNotNullOfOrNull { raw ->
            raw?.trim()?.takeIf { DATETIME_REGEX.matches(it) }?.replace('-', ':')
        }

        if (baseDt != null) {
            setTag("DateTime", baseDt)
            setTag("DateTimeOriginal", baseDt)
            setTag("DateTimeDigitized", baseDt)

            val baseSubSec = listOf(
                getTag("SubSecTimeOriginal"),
                getTag("SubSecTimeDigitized"),
                getTag("SubSecTime")
            ).firstNotNullOfOrNull { raw ->
                raw?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            }
            if (baseSubSec != null) {
                setTag("SubSecTime", baseSubSec)
                setTag("SubSecTimeOriginal", baseSubSec)
                setTag("SubSecTimeDigitized", baseSubSec)
            }

            val baseOffset = listOf(
                getTag("OffsetTimeOriginal"),
                getTag("OffsetTimeDigitized"),
                getTag("OffsetTime")
            ).firstNotNullOfOrNull { raw ->
                raw?.trim()?.takeIf { OFFSET_REGEX.matches(it) }
            } ?: formatSystemTimezoneOffset()

            setTag("OffsetTime", baseOffset)
            setTag("OffsetTimeOriginal", baseOffset)
            setTag("OffsetTimeDigitized", baseOffset)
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
