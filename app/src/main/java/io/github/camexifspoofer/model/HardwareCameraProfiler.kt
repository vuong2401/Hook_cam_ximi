// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import android.content.Context
import android.content.SharedPreferences
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class PhysicalLensBand(
    val cameraId: String,
    val role: String,               // ULTRA_WIDE, MAIN, TELE_1, TELE_2, CONTINUOUS_ZOOM_TELE, FRONT
    val minPhysicalFocal: Double,   // mm
    val maxPhysicalFocal: Double,   // mm
    val nativeCropFactor: Double,   // 43.2666 / diagonalMm
    val minFocal35: Double,         // mm (35mm-eq)
    val maxFocal35: Double,         // mm (35mm-eq)
    val minAperture: Double,        // widest aperture (e.g. 1.42, 1.67, 1.69, 1.8, 2.39)
    val maxAperture: Double,        // narrowest aperture (e.g. 2.96, 4.0, or equal to minAperture if fixed)
    val isVariableAperture: Boolean,
    val isContinuousZoom: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("cameraId", cameraId)
        put("role", role)
        put("minPhysicalFocal", minPhysicalFocal)
        put("maxPhysicalFocal", maxPhysicalFocal)
        put("nativeCropFactor", nativeCropFactor)
        put("minFocal35", minFocal35)
        put("maxFocal35", maxFocal35)
        put("minAperture", minAperture)
        put("maxAperture", maxAperture)
        put("isVariableAperture", isVariableAperture)
        put("isContinuousZoom", isContinuousZoom)
    }

    fun formatFocal35Label(): String {
        val lo = minFocal35.roundToInt().coerceAtLeast(1)
        val hi = maxFocal35.roundToInt().coerceAtLeast(lo)
        return if (isContinuousZoom && hi - lo >= 2) "${lo}–${hi}mm" else "${lo}mm"
    }

    fun formatPhysicalFocalLabel(): String {
        val lo = formatCompactDecimal(minPhysicalFocal)
        val hi = formatCompactDecimal(maxPhysicalFocal)
        return if (isContinuousZoom && abs(maxPhysicalFocal - minPhysicalFocal) >= 0.4) {
            "${lo}–${hi}mm"
        } else {
            "${lo}mm"
        }
    }

    fun formatApertureLabel(): String {
        val lo = formatCompactDecimal(minAperture)
        val hi = formatCompactDecimal(maxAperture)
        return if (isVariableAperture && abs(maxAperture - minAperture) >= 0.05) {
            "f/$lo–f/$hi"
        } else {
            "f/$lo"
        }
    }

    companion object {
        const val ROLE_ULTRA_WIDE = "ULTRA_WIDE"
        const val ROLE_MAIN = "MAIN"
        const val ROLE_TELE_1 = "TELE_1"
        const val ROLE_TELE_2 = "TELE_2"
        const val ROLE_CONTINUOUS_ZOOM_TELE = "CONTINUOUS_ZOOM_TELE"
        const val ROLE_FRONT = "FRONT"

        fun fromJson(obj: JSONObject): PhysicalLensBand? {
            val id = obj.optString("cameraId", "").trim()
            val role = obj.optString("role", "").trim()
            val minPhys = obj.optDouble("minPhysicalFocal", Double.NaN)
            val maxPhys = obj.optDouble("maxPhysicalFocal", minPhys)
            val crop = obj.optDouble("nativeCropFactor", Double.NaN)
            val min35 = obj.optDouble("minFocal35", Double.NaN)
            val max35 = obj.optDouble("maxFocal35", min35)
            val minAp = obj.optDouble("minAperture", Double.NaN)
            val maxAp = obj.optDouble("maxAperture", minAp)
            if (id.isEmpty() || role.isEmpty() ||
                !minPhys.isFinite() || minPhys <= 0.0 ||
                !crop.isFinite() || crop <= 0.0 ||
                !min35.isFinite() || min35 <= 0.0 ||
                !minAp.isFinite() || minAp <= 0.0
            ) {
                return null
            }
            val safeMaxPhys = if (maxPhys.isFinite() && maxPhys >= minPhys) maxPhys else minPhys
            val safeMax35 = if (max35.isFinite() && max35 >= min35) max35 else min35
            val safeMaxAp = if (maxAp.isFinite() && maxAp >= minAp) maxAp else minAp
            return PhysicalLensBand(
                cameraId = id,
                role = role,
                minPhysicalFocal = minPhys,
                maxPhysicalFocal = safeMaxPhys,
                nativeCropFactor = crop,
                minFocal35 = min35,
                maxFocal35 = safeMax35,
                minAperture = minAp,
                maxAperture = safeMaxAp,
                isVariableAperture = obj.optBoolean("isVariableAperture", safeMaxAp - minAp > 0.08),
                isContinuousZoom = obj.optBoolean("isContinuousZoom", safeMaxPhys - minPhys > 0.5)
            )
        }

        private fun formatCompactDecimal(v: Double): String {
            val rounded = (v * 100.0).roundToLong() / 100.0
            return String.format(Locale.US, "%.2f", rounded)
                .trimEnd('0')
                .trimEnd('.')
        }
    }
}

data class DeviceCameraProfile(
    val fingerprint: String,
    val source: String,
    val scannedAtMs: Long,
    val rearBands: List<PhysicalLensBand>,
    val frontCameraIds: List<String> = emptyList(),
    val frontBands: List<PhysicalLensBand> = emptyList()
) {
    fun isValidForCurrentDevice(): Boolean =
        fingerprint == Build.FINGERPRINT && rearBands.isNotEmpty()

    /**
     * Finds the physical rear lens band responsible for a given 35mm-equivalent focal length.
     * Supports single-camera phones, deep in-sensor zoom on Main (ISZ), dual-tele, and continuous optical zoom.
     */
    fun findBandForFocal35(focal35: Double): PhysicalLensBand? {
        if (rearBands.isEmpty() || !focal35.isFinite() || focal35 <= 0.0) return null
        if (rearBands.size == 1) return rearBands[0]

        // 1. Direct match inside any band's native range (especially continuous optical zoom tele)
        val inRange = rearBands.filter { band ->
            focal35 in (band.minFocal35 - 1.2)..(band.maxFocal35 + 1.2)
        }
        if (inRange.isNotEmpty()) {
            return inRange.minByOrNull { band ->
                val center = (band.minFocal35 + band.maxFocal35) / 2.0
                abs(focal35 - center)
            }
        }

        // 2. Step-down selection for digital/in-sensor zoom between physical lenses
        // (e.g., 46mm 2x ISZ uses MAIN 23mm, 105mm deep crop uses MAIN or TELE_1 <= 105mm)
        val belowOrEqual = rearBands.lastOrNull { it.minFocal35 <= focal35 + 1.0 }
        return belowOrEqual ?: rearBands.first()
    }

    /**
     * Finds the physical rear lens band matching a reported physical focal length (mm) and optional aperture.
     */
    fun findBandForPhysical(physicalFocalMm: Double, fNumber: Double? = null): PhysicalLensBand? {
        if (rearBands.isEmpty() || !physicalFocalMm.isFinite() || physicalFocalMm <= 0.0) return null
        if (rearBands.size == 1) return rearBands[0]

        return rearBands.minWithOrNull(
            compareBy<PhysicalLensBand> { band ->
                when {
                    physicalFocalMm in (band.minPhysicalFocal - 0.12)..(band.maxPhysicalFocal + 0.12) -> 0.0
                    physicalFocalMm < band.minPhysicalFocal -> band.minPhysicalFocal - physicalFocalMm
                    else -> physicalFocalMm - band.maxPhysicalFocal
                }
            }.thenBy { band ->
                if (fNumber != null && fNumber > 0.0) {
                    when {
                        fNumber in (band.minAperture - 0.08)..(band.maxAperture + 0.08) -> 0.0
                        fNumber < band.minAperture -> band.minAperture - fNumber
                        else -> fNumber - band.maxAperture
                    }
                } else {
                    0.0
                }
            }
        )
    }

    /**
     * Heuristic fallback when live CameraManager facing wasn't observed:
     * returns true only if physical focal & aperture match a known front band and do NOT match any rear band.
     */
    fun isLikelyFrontCamera(physicalFocalMm: Double?, fNumber: Double?): Boolean {
        if (frontBands.isEmpty() || physicalFocalMm == null || physicalFocalMm <= 0.0) return false
        val matchesFront = frontBands.any { fb ->
            val focalOk = physicalFocalMm in (fb.minPhysicalFocal - 0.12)..(fb.maxPhysicalFocal + 0.12)
            val apOk = fNumber == null || fNumber <= 0.0 ||
                fNumber in (fb.minAperture - 0.08)..(fb.maxAperture + 0.08)
            focalOk && apOk
        }
        if (!matchesFront) return false

        val matchesRear = rearBands.any { rb ->
            val focalOk = physicalFocalMm in (rb.minPhysicalFocal - 0.15)..(rb.maxPhysicalFocal + 0.15)
            val apOk = fNumber == null || fNumber <= 0.0 ||
                fNumber in (rb.minAperture - 0.10)..(rb.maxAperture + 0.10)
            focalOk && apOk
        }
        return !matchesRear
    }

    fun toJsonString(): String = JSONObject().apply {
        put("fingerprint", fingerprint)
        put("source", source)
        put("scannedAtMs", scannedAtMs)
        put("rearBands", JSONArray().apply { rearBands.forEach { put(it.toJson()) } })
        put("frontCameraIds", JSONArray().apply { frontCameraIds.forEach { put(it) } })
        put("frontBands", JSONArray().apply { frontBands.forEach { put(it.toJson()) } })
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): DeviceCameraProfile? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val fp = obj.optString("fingerprint", "")
                val source = obj.optString("source", "CAMERA2")
                val scannedAt = obj.optLong("scannedAtMs", 0L)
                val rearArr = obj.optJSONArray("rearBands") ?: JSONArray()
                val rearList = ArrayList<PhysicalLensBand>(rearArr.length())
                for (i in 0 until rearArr.length()) {
                    rearArr.optJSONObject(i)?.let { PhysicalLensBand.fromJson(it) }?.let(rearList::add)
                }
                val frontIdsArr = obj.optJSONArray("frontCameraIds") ?: JSONArray()
                val frontIds = ArrayList<String>(frontIdsArr.length())
                for (i in 0 until frontIdsArr.length()) {
                    frontIdsArr.optString(i).takeIf { it.isNotBlank() }?.let(frontIds::add)
                }
                val frontArr = obj.optJSONArray("frontBands") ?: JSONArray()
                val frontList = ArrayList<PhysicalLensBand>(frontArr.length())
                for (i in 0 until frontArr.length()) {
                    frontArr.optJSONObject(i)?.let { PhysicalLensBand.fromJson(it) }?.let(frontList::add)
                }
                if (rearList.isEmpty()) return null
                DeviceCameraProfile(
                    fingerprint = fp,
                    source = source,
                    scannedAtMs = scannedAt,
                    rearBands = rearList,
                    frontCameraIds = frontIds.distinct(),
                    frontBands = frontList
                )
            }.getOrNull()
        }
    }
}

/**
 * 3-Tier Native Hardware Camera Profiler:
 * Tier 1: CameraManager (cameraIdList + physicalCameraIds + common HyperOS physical IDs)
 * Tier 2: Root `su -c "dumpsys media.camera"` & In-Process MiuiCamera discovery
 * Tier 3: Live telemetry enrichment from CameraManager.openCamera()
 */
object HardwareCameraProfiler {

    private const val TAG = "CamExifHwProfiler"
    private const val FULL_FRAME_DIAGONAL_MM = 43.266615

    const val SOURCE_CAMERA2 = "CAMERA2"
    const val SOURCE_ROOT_DUMPSYS = "ROOT_DUMPSYS"
    const val SOURCE_CAMERA2_AND_ROOT = "CAMERA2+ROOT"
    const val SOURCE_IN_PROCESS = "IN_PROCESS_CAMERA2"

    // Common Xiaomi / HyperOS physical rear/front camera IDs that may be hidden from non-privileged cameraIdList
    private val PROBE_HYPEROS_IDS = listOf(
        "0", "1", "2", "3", "4", "5",
        "20", "21", "22", "23", "24", "25", "26", "27", "28", "29"
    )

    private val DUMPSYS_DEVICE_HEADER_REGEX = Regex(
        """(?i)^\s*(?:==\s*)?(?:Camera\s+HAL\s+device\s+device@[\d.]+/\w+/(\d+)|Device\s+(\d+)\s+static\s+(?:info|information)|Camera\s+(\d+)\s+static\s+(?:info|information)|Camera\s+ID\s*[:=]\s*(\d+))"""
    )
    private val FLOAT_REGEX = Regex("""[-+]?\d+(?:\.\d+)?""")

    @Volatile
    private var inMemoryProfile: DeviceCameraProfile? = null

    private data class RawCameraEntry(
        val cameraId: String,
        val facing: Int,
        val focalLengths: List<Double>,
        val apertures: List<Double>,
        val sensorWidthMm: Double,
        val sensorHeightMm: Double,
        val physicalChildIds: Set<String>,
        val isLogicalMultiCamera: Boolean,
        val fromRootDumpsys: Boolean
    )

    fun getRuntimeProfile(): DeviceCameraProfile? = inMemoryProfile

    fun setRuntimeProfile(profile: DeviceCameraProfile?) {
        if (profile != null) {
            inMemoryProfile = profile
        }
    }

    fun loadCachedProfile(prefs: SharedPreferences?): DeviceCameraProfile? {
        if (prefs == null) return inMemoryProfile
        val raw = runCatching { prefs.getString(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON, null) }.getOrNull()
        val parsed = DeviceCameraProfile.fromJsonString(raw)
        if (parsed != null && parsed.isValidForCurrentDevice()) {
            inMemoryProfile = parsed
            return parsed
        }
        return inMemoryProfile?.takeIf { it.isValidForCurrentDevice() }
    }

    fun saveCachedProfile(prefs: SharedPreferences, profile: DeviceCameraProfile) {
        inMemoryProfile = profile
        runCatching {
            prefs.edit()
                .putString(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON, profile.toJsonString())
                .commit()
        }
    }

    /**
     * Full scan combining Tier 1 (Camera2) and optional Tier 2 (Root dumpsys media.camera).
     * Never throws; safe to run on a background thread.
     */
    fun scanFull(context: Context, allowRoot: Boolean = true): DeviceCameraProfile {
        val cam2Entries = collectCamera2Entries(context)
        val rootEntries = if (allowRoot) collectRootDumpsysEntries() else emptyList()

        val source = when {
            rootEntries.isNotEmpty() && cam2Entries.isNotEmpty() -> SOURCE_CAMERA2_AND_ROOT
            rootEntries.isNotEmpty() -> SOURCE_ROOT_DUMPSYS
            else -> SOURCE_CAMERA2
        }

        val profile = buildProfileFromEntries(cam2Entries + rootEntries, source)
        if (profile.rearBands.isNotEmpty()) {
            inMemoryProfile = profile
        }
        return profile
    }

    /**
     * Tier 1 / Tier 2b fast scan using Android CameraManager (runs in-process inside MiuiCamera
     * where HyperOS grants full visibility to hidden physical camera IDs without needing su).
     */
    fun scanViaCamera2(context: Context, sourceLabel: String = SOURCE_CAMERA2): DeviceCameraProfile {
        val entries = collectCamera2Entries(context)
        val profile = buildProfileFromEntries(entries, sourceLabel)
        if (profile.rearBands.isNotEmpty()) {
            val existing = inMemoryProfile
            if (existing == null || !existing.isValidForCurrentDevice() ||
                profile.rearBands.size >= existing.rearBands.size
            ) {
                inMemoryProfile = profile
            }
        }
        return profile
    }

    /**
     * Tier 3 incremental enrichment when CameraManager.openCamera(id, ...) is observed in-process.
     */
    fun recordObservedCamera(
        cameraId: String,
        characteristics: CameraCharacteristics
    ): Int? {
        val facing = runCatching { characteristics.get(CameraCharacteristics.LENS_FACING) }.getOrNull()
        val existing = inMemoryProfile
        if (existing != null && existing.isValidForCurrentDevice()) {
            val alreadyKnown = existing.rearBands.any { it.cameraId == cameraId } ||
                existing.frontCameraIds.contains(cameraId)
            if (alreadyKnown) return facing
        }
        val entry = extractCamera2Entry(cameraId, characteristics) ?: return facing
        if (entry.isLogicalMultiCamera && entry.physicalChildIds.size >= 2) return facing

        if (entry.facing == CameraCharacteristics.LENS_FACING_FRONT) {
            val current = inMemoryProfile
            if (current != null && !current.frontCameraIds.contains(cameraId)) {
                val band = toPhysicalBand(entry, PhysicalLensBand.ROLE_FRONT)
                inMemoryProfile = current.copy(
                    frontCameraIds = (current.frontCameraIds + cameraId).distinct(),
                    frontBands = if (band != null) deduplicateBands(current.frontBands + band) else current.frontBands
                )
            }
            return facing
        }

        if (entry.facing == CameraCharacteristics.LENS_FACING_BACK) {
            val current = inMemoryProfile
            val newBand = toPhysicalBand(entry, PhysicalLensBand.ROLE_MAIN) ?: return facing
            val mergedRear = assignRolesAndSort(
                (current?.rearBands.orEmpty() + newBand)
            )
            inMemoryProfile = DeviceCameraProfile(
                fingerprint = Build.FINGERPRINT,
                source = current?.source ?: SOURCE_IN_PROCESS,
                scannedAtMs = System.currentTimeMillis(),
                rearBands = mergedRear,
                frontCameraIds = current?.frontCameraIds.orEmpty(),
                frontBands = current?.frontBands.orEmpty()
            )
        }
        return facing
    }

    // ==================== Tier 1: CameraManager Collector ====================

    private fun collectCamera2Entries(context: Context): List<RawCameraEntry> {
        val cm = runCatching { context.getSystemService(CameraManager::class.java) }.getOrNull()
            ?: return emptyList()

        val candidateIds = linkedSetOf<String>()
        runCatching { cm.cameraIdList.forEach { candidateIds.add(it) } }

        val discoveredPhysical = linkedSetOf<String>()
        val entriesById = linkedMapOf<String, RawCameraEntry>()

        fun inspectId(id: String) {
            if (entriesById.containsKey(id)) return
            val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: return
            val entry = extractCamera2Entry(id, chars) ?: return
            entriesById[id] = entry
            discoveredPhysical.addAll(entry.physicalChildIds)
        }

        candidateIds.forEach(::inspectId)
        discoveredPhysical.forEach(::inspectId)
        PROBE_HYPEROS_IDS.forEach(::inspectId)

        return entriesById.values.toList()
    }

    private fun extractCamera2Entry(
        cameraId: String,
        chars: CameraCharacteristics
    ): RawCameraEntry? {
        val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: return null
        if (facing != CameraCharacteristics.LENS_FACING_BACK &&
            facing != CameraCharacteristics.LENS_FACING_FRONT
        ) {
            return null
        }

        val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.map { it.toDouble() }
            ?.filter { it.isFinite() && it > 0.1 && it < 500.0 }
            ?.sorted()
            .orEmpty()
        val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.map { it.toDouble() }
            ?.filter { it.isFinite() && it > 0.5 && it <= 32.0 }
            ?.sorted()
            .orEmpty()
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val w = sensorSize?.width?.toDouble() ?: 0.0
        val h = sensorSize?.height?.toDouble() ?: 0.0
        if (focals.isEmpty() || apertures.isEmpty() || w <= 0.5 || h <= 0.5) {
            return null
        }

        val physIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { chars.physicalCameraIds.orEmpty() }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        val isLogical = physIds.size >= 2 || (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                caps != null &&
                caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
            )

        return RawCameraEntry(
            cameraId = cameraId,
            facing = facing,
            focalLengths = focals,
            apertures = apertures,
            sensorWidthMm = w,
            sensorHeightMm = h,
            physicalChildIds = physIds,
            isLogicalMultiCamera = isLogical,
            fromRootDumpsys = false
        )
    }

    // ==================== Tier 2: Root `dumpsys media.camera` Parser ====================

    private fun collectRootDumpsysEntries(): List<RawCameraEntry> {
        val proc = runCatching {
            ProcessBuilder("su", "-c", "dumpsys media.camera")
                .redirectErrorStream(true)
                .start()
        }.getOrNull() ?: return emptyList()

        val result = ArrayList<RawCameraEntry>()
        var currentId: String? = null
        var facing: Int? = null
        var focals = emptyList<Double>()
        var apertures = emptyList<Double>()
        var sensorW = 0.0
        var sensorH = 0.0
        var physicalChildren = emptySet<String>()
        var isLogical = false
        var pendingTag: String? = null

        fun flushCurrent() {
            val id = currentId ?: return
            val f = facing
            if (f != null &&
                (f == CameraCharacteristics.LENS_FACING_BACK || f == CameraCharacteristics.LENS_FACING_FRONT) &&
                focals.isNotEmpty() &&
                apertures.isNotEmpty() &&
                sensorW > 0.5 &&
                sensorH > 0.5
            ) {
                result.add(
                    RawCameraEntry(
                        cameraId = id,
                        facing = f,
                        focalLengths = focals.sorted(),
                        apertures = apertures.sorted(),
                        sensorWidthMm = sensorW,
                        sensorHeightMm = sensorH,
                        physicalChildIds = physicalChildren,
                        isLogicalMultiCamera = isLogical || physicalChildren.size >= 2,
                        fromRootDumpsys = true
                    )
                )
            }
            currentId = null
            facing = null
            focals = emptyList()
            apertures = emptyList()
            sensorW = 0.0
            sensorH = 0.0
            physicalChildren = emptySet()
            isLogical = false
            pendingTag = null
        }

        fun extractFloats(text: String): List<Double> =
            FLOAT_REGEX.findAll(text).mapNotNull { it.value.toDoubleOrNull() }.toList()

        fun applyTagValue(tag: String, line: String) {
            when (tag) {
                "facing" -> {
                    val lower = line.lowercase(Locale.US)
                    facing = when {
                        lower.contains("front") -> CameraCharacteristics.LENS_FACING_FRONT
                        lower.contains("back") -> CameraCharacteristics.LENS_FACING_BACK
                        lower.contains("external") -> CameraCharacteristics.LENS_FACING_EXTERNAL
                        else -> {
                            val num = extractFloats(line).firstOrNull()?.toInt()
                            when (num) {
                                0 -> CameraCharacteristics.LENS_FACING_FRONT
                                1 -> CameraCharacteristics.LENS_FACING_BACK
                                2 -> CameraCharacteristics.LENS_FACING_EXTERNAL
                                else -> facing
                            }
                        }
                    }
                }
                "focal" -> {
                    val vals = extractFloats(line).filter { it > 0.1 && it < 500.0 }
                    if (vals.isNotEmpty()) focals = vals
                }
                "aperture" -> {
                    val vals = extractFloats(line).filter { it > 0.5 && it <= 32.0 }
                    if (vals.isNotEmpty()) apertures = vals
                }
                "sensor_size" -> {
                    val vals = extractFloats(line).filter { it > 0.5 && it < 100.0 }
                    if (vals.size >= 2) {
                        sensorW = vals[0]
                        sensorH = vals[1]
                    }
                }
                "physical_ids" -> {
                    val ids = Regex("""\b\d+\b""").findAll(line).map { it.value }.toSet()
                    if (ids.size >= 2) {
                        physicalChildren = ids
                        isLogical = true
                    }
                }
                "capabilities" -> {
                    if (line.contains("LOGICAL_MULTI_CAMERA", ignoreCase = true)) {
                        isLogical = true
                    }
                }
            }
        }

        try {
            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()

                    val headerMatch = DUMPSYS_DEVICE_HEADER_REGEX.find(line)
                    if (headerMatch != null) {
                        val id = (1..headerMatch.groupValues.lastIndex)
                            .firstNotNullOfOrNull { idx -> headerMatch.groupValues[idx].takeIf { it.isNotEmpty() } }
                        if (id != null) {
                            flushCurrent()
                            currentId = id
                        }
                        line = reader.readLine()
                        continue
                    }

                    if (currentId != null) {
                        if (pendingTag != null && trimmed.startsWith("[")) {
                            applyTagValue(pendingTag!!, trimmed)
                            pendingTag = null
                        } else {
                            pendingTag = null
                            val tag = when {
                                trimmed.contains("android.lens.facing", ignoreCase = true) -> "facing"
                                trimmed.contains("android.lens.info.availableFocalLengths", ignoreCase = true) -> "focal"
                                trimmed.contains("android.lens.info.availableApertures", ignoreCase = true) -> "aperture"
                                trimmed.contains("android.sensor.info.physicalSize", ignoreCase = true) -> "sensor_size"
                                trimmed.contains("android.logicalMultiCamera.physicalIds", ignoreCase = true) -> "physical_ids"
                                trimmed.contains("android.request.availableCapabilities", ignoreCase = true) -> "capabilities"
                                else -> null
                            }
                            if (tag != null) {
                                val bracketIdx = trimmed.indexOf('[')
                                if (bracketIdx >= 0) {
                                    applyTagValue(tag, trimmed.substring(bracketIdx))
                                } else {
                                    // Android dumpsys prints values on the next indented line: `[6.620000 ]`
                                    pendingTag = tag
                                }
                            }
                        }
                    }

                    line = reader.readLine()
                }
            }
            flushCurrent()
            proc.waitFor(6, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            Log.w(TAG, "Root dumpsys media.camera scan failed", t)
        } finally {
            runCatching { proc.destroy() }
        }

        return result
    }

    // ==================== Profile Assembly, Deduplication & Role Assignment ====================

    private fun buildProfileFromEntries(
        rawEntries: List<RawCameraEntry>,
        source: String
    ): DeviceCameraProfile {
        if (rawEntries.isEmpty()) {
            return DeviceCameraProfile(
                fingerprint = Build.FINGERPRINT,
                source = source,
                scannedAtMs = System.currentTimeMillis(),
                rearBands = emptyList()
            )
        }

        // Merge duplicate IDs (prefer Camera2 characteristics if identical, or root if richer)
        val byId = linkedMapOf<String, RawCameraEntry>()
        for (entry in rawEntries) {
            val prev = byId[entry.cameraId]
            if (prev == null) {
                byId[entry.cameraId] = entry
            } else {
                byId[entry.cameraId] = prev.copy(
                    physicalChildIds = prev.physicalChildIds + entry.physicalChildIds,
                    isLogicalMultiCamera = prev.isLogicalMultiCamera || entry.isLogicalMultiCamera,
                    focalLengths = if (entry.focalLengths.size > prev.focalLengths.size) entry.focalLengths else prev.focalLengths,
                    apertures = if (entry.apertures.size > prev.apertures.size) entry.apertures else prev.apertures
                )
            }
        }

        val allIds = byId.keys
        val rearEntries = ArrayList<RawCameraEntry>()
        val frontEntries = ArrayList<RawCameraEntry>()
        val frontIds = linkedSetOf<String>()

        for (entry in byId.values) {
            if (entry.facing == CameraCharacteristics.LENS_FACING_FRONT) {
                frontIds.add(entry.cameraId)
                // Skip multi-camera front wrapper if physical children exist
                val coveredChildren = entry.physicalChildIds.count { it in allIds }
                if (!(entry.isLogicalMultiCamera && coveredChildren >= 2)) {
                    frontEntries.add(entry)
                }
                continue
            }

            if (entry.facing == CameraCharacteristics.LENS_FACING_BACK) {
                val coveredChildren = entry.physicalChildIds.count { it in allIds }
                // Skip logical multi-camera wrapper when its physical child cameras are already discovered
                if (entry.isLogicalMultiCamera && coveredChildren >= 2) {
                    continue
                }
                rearEntries.add(entry)
            }
        }

        // Fallback if all rear entries were filtered out (e.g. device only exposed logical ID 0)
        val effectiveRear = if (rearEntries.isNotEmpty()) {
            rearEntries
        } else {
            byId.values.filter { it.facing == CameraCharacteristics.LENS_FACING_BACK }
        }

        // Filter out non-physical multi-focal logical bundles when real physical cameras already exist
        val hasSingleFocalEntries = effectiveRear.any { it.focalLengths.size == 1 }
        val cleanedRear = effectiveRear.filterNot { entry ->
            if (!hasSingleFocalEntries || entry.focalLengths.size < 2) return@filterNot false
            val lo = entry.focalLengths.first()
            val hi = entry.focalLengths.last()
            // Logical bundle lists discrete focal lengths across UW + Main + Tele (ratio > 2.2x starting at wide)
            val crop = computeCropFactor(entry.sensorWidthMm, entry.sensorHeightMm)
            val min35 = lo * crop
            entry.isLogicalMultiCamera && (hi / lo) > 2.1 && min35 < 45.0
        }.ifEmpty { effectiveRear }

        val rawRearBands = cleanedRear.mapNotNull { toPhysicalBand(it, PhysicalLensBand.ROLE_MAIN) }
        val sortedRearBands = assignRolesAndSort(rawRearBands)
        val frontBands = deduplicateBands(
            frontEntries.mapNotNull { toPhysicalBand(it, PhysicalLensBand.ROLE_FRONT) }
        ).sortedBy { it.minFocal35 }

        return DeviceCameraProfile(
            fingerprint = Build.FINGERPRINT,
            source = source,
            scannedAtMs = System.currentTimeMillis(),
            rearBands = sortedRearBands,
            frontCameraIds = frontIds.toList(),
            frontBands = frontBands
        )
    }

    private fun computeCropFactor(sensorWidthMm: Double, sensorHeightMm: Double): Double {
        val diag = hypot(sensorWidthMm, sensorHeightMm)
        if (!diag.isFinite() || diag <= 0.1) return 3.5
        return FULL_FRAME_DIAGONAL_MM / diag
    }

    private fun toPhysicalBand(entry: RawCameraEntry, initialRole: String): PhysicalLensBand? {
        val minPhys = entry.focalLengths.minOrNull() ?: return null
        val maxPhys = entry.focalLengths.maxOrNull() ?: minPhys
        val minAp = entry.apertures.minOrNull() ?: return null
        val maxAp = entry.apertures.maxOrNull() ?: minAp
        val crop = computeCropFactor(entry.sensorWidthMm, entry.sensorHeightMm)
        if (!crop.isFinite() || crop <= 0.2 || crop > 25.0) return null

        val min35 = round2(minPhys * crop)
        val max35 = round2(maxPhys * crop)
        val isContinuousZoom = (maxPhys - minPhys) > 0.5 && (max35 - min35) >= 3.0
        val isVariableAperture = (maxAp - minAp) > 0.08

        return PhysicalLensBand(
            cameraId = entry.cameraId,
            role = initialRole,
            minPhysicalFocal = round2(minPhys),
            maxPhysicalFocal = round2(maxPhys),
            nativeCropFactor = round3(crop),
            minFocal35 = min35,
            maxFocal35 = max35,
            minAperture = round2(minAp),
            maxAperture = round2(maxAp),
            isVariableAperture = isVariableAperture,
            isContinuousZoom = isContinuousZoom
        )
    }

    private fun deduplicateBands(bands: List<PhysicalLensBand>): List<PhysicalLensBand> {
        if (bands.size <= 1) return bands
        val kept = ArrayList<PhysicalLensBand>(bands.size)
        for (band in bands) {
            val dupIdx = kept.indexOfFirst { existing ->
                abs(existing.minPhysicalFocal - band.minPhysicalFocal) <= 0.12 &&
                    abs(existing.maxPhysicalFocal - band.maxPhysicalFocal) <= 0.12 &&
                    abs(existing.minAperture - band.minAperture) <= 0.06 &&
                    abs(existing.maxAperture - band.maxAperture) <= 0.06 &&
                    abs(existing.nativeCropFactor - band.nativeCropFactor) <= 0.25
            }
            if (dupIdx < 0) {
                kept.add(band)
            } else {
                // Prefer physical HyperOS IDs (e.g. "20", "21") over logical "0" or keep lower numeric ID
                val prev = kept[dupIdx]
                val prevNum = prev.cameraId.toIntOrNull() ?: Int.MAX_VALUE
                val curNum = band.cameraId.toIntOrNull() ?: Int.MAX_VALUE
                if (prevNum == 0 && curNum >= 20) {
                    kept[dupIdx] = band
                }
            }
        }
        return kept
    }

    private fun assignRolesAndSort(bands: List<PhysicalLensBand>): List<PhysicalLensBand> {
        val unique = deduplicateBands(bands).sortedWith(
            compareBy<PhysicalLensBand> { it.minFocal35 }
                .thenBy { it.minAperture }
        )
        if (unique.isEmpty()) return emptyList()
        if (unique.size == 1) {
            return listOf(unique[0].copy(role = PhysicalLensBand.ROLE_MAIN))
        }

        // Identify MAIN band: closest to 24mm within [19.5..36.0mm], else first >= 19.5mm, else widest
        val mainCandidate = unique.filter { it.minFocal35 in 19.5..36.0 }
            .minByOrNull { abs(it.minFocal35 - 24.0) }
            ?: unique.firstOrNull { it.minFocal35 >= 19.5 }
            ?: unique.first()
        val mainIdx = unique.indexOf(mainCandidate)

        var teleCounter = 0
        return unique.mapIndexed { idx, band ->
            val role = when {
                idx == mainIdx -> PhysicalLensBand.ROLE_MAIN
                idx < mainIdx -> PhysicalLensBand.ROLE_ULTRA_WIDE
                band.isContinuousZoom -> PhysicalLensBand.ROLE_CONTINUOUS_ZOOM_TELE
                else -> {
                    teleCounter++
                    if (teleCounter == 1) PhysicalLensBand.ROLE_TELE_1
                    else if (teleCounter == 2) PhysicalLensBand.ROLE_TELE_2
                    else "TELE_$teleCounter"
                }
            }
            band.copy(role = role)
        }
    }

    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    private fun round3(v: Double): Double = (v * 1000.0).roundToLong() / 1000.0
}
