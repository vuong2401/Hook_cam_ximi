// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.camexifspoofer.model.WatermarkLocationDetail
import io.github.camexifspoofer.model.WatermarkLocationMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToLong

data class ResolvedWatermarkLocation(
    val shortAddress: String,
    val fullAddress: String,
    val dmsCoords: String,
    val source: String = "DMS"
) {
    fun pickAddress(detail: WatermarkLocationDetail): String =
        if (detail == WatermarkLocationDetail.SHORT) shortAddress else fullAddress
}

/**
 * Zero-blocking 4-tier international watermark location resolver:
 * 0. Spatial RAM Cache (LRU 16, TTL 30m, 50m FULL / 250m SHORT) + Persistent Disk Cache (24h, max 10, epoch-synced)
 * 1. Google Maps via android.location.Geocoder (explicit vi_VN / en locale; auto-bypasses CN Metok)
 * 2. ArcGIS World Geocoder (free, no key; street + 2-tier 2025 Vietnam admin accuracy)
 * 3. OpenStreetMap Nominatim reverse geocoding (zoom=18 & strict Vietnam ISO3166-2-lvl4/state validation)
 * 4. BigDataCloud Free Reverse Geocode (fast admin-level safety net)
 * 5. Offline DMS coordinates fallback (guarantees zero UI freeze and zero CJK leakage)
 *
 * Security rule: Never log raw lat/lng, URLs with coordinates, or real street addresses.
 */
object LocationResolver {
    private const val TAG = "CamExifSpoofer"
    private const val CACHE_FILE_NAME = "camexif_location_cache.json"
    private const val CACHE_SCHEMA_VERSION = 3
    private const val MAX_DISK_CACHE_BYTES = 262_144L

    private const val MAX_RAM_ENTRIES = 16
    private const val MAX_DISK_ENTRIES = 10
    private const val RAM_TTL_MS = 30 * 60_000L
    private const val DISK_TTL_MS = 24 * 60 * 60_000L

    private const val HIT_RADIUS_FULL_M = 50.0
    private const val HIT_RADIUS_SHORT_M = 120.0
    private const val HIT_RADIUS_FULL_FAST_M = 35.0
    private const val HIT_RADIUS_SHORT_FAST_M = 80.0
    private const val FALLBACK_RADIUS_FULL_M = 90.0
    private const val FALLBACK_RADIUS_SHORT_M = 350.0
    private const val FLIGHT_STEP_FULL_M = 50.0
    private const val FLIGHT_STEP_SHORT_M = 90.0
    private const val FAST_SPEED_THRESHOLD_MPS = 5.0f

    private const val BG_WAIT_TIMEOUT_MS = 2200L
    private const val GMS_TIMEOUT_MS = 1300L
    private const val HTTP_CONNECT_TIMEOUT_MS = 1000
    private const val HTTP_READ_TIMEOUT_MS = 1200
    private const val NETWORK_MIN_REMAINING_BUDGET_MS = 450L
    private const val METOK_SKIP_DURATION_MS = 10 * 60_000L
    private const val GMS_TIMEOUT_SKIP_DURATION_MS = 3 * 60_000L
    private const val GMS_CONSECUTIVE_TIMEOUT_THRESHOLD = 2
    private const val NEGATIVE_RETRY_BACKOFF_MS = 5_000L
    private const val PROVIDER_429_BACKOFF_MS = 10_000L

    private const val OUTDOOR_ACCURACY_THRESHOLD_M = 35f
    private const val OUTDOOR_COOLDOWN_MS = 2_000L
    private const val INDOOR_COOLDOWN_MS = 12_000L
    private const val PASSIVE_MIN_ANTI_SPAM_MS = 1_000L
    private const val LARGE_JUMP_BYPASS_COOLDOWN_M = 100.0
    private const val OUTDOOR_MIN_DIST_SHORT_M = 100.0
    private const val INDOOR_MIN_DIST_FULL_M = 150.0
    private const val INDOOR_MIN_DIST_SHORT_M = 250.0

    private const val PARSED_PROVIDER = "camexif_parsed"
    private const val LOCATION_TIE_WINDOW_MS = 15_000L
    private const val SAME_PROVIDER_GROSS_DEGRADE_WINDOW_MS = 5_000L
    private const val MAX_LAST_KNOWN_AGE_MS = 300_000L
    private const val DEFAULT_FRESH_MAX_AGE_MS = 180_000L

    private const val USER_AGENT = "CamExifSpoofer/2.0 (https://github.com/vuong2401/Hook_cam_ximi)"

    private val CJK_REGEX = Regex("[\\u4E00-\\u9FFF\\u3400-\\u4DBF]")
    private val VI_DIACRITIC_REGEX = Regex(
        "[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ" +
            "ÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]"
    )
    private val DMS_FULL_REGEX = Regex(
        """(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([NS])[\s,;]+(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([EW])"""
    )
    private val PLUS_CODE_ONLY_REGEX = Regex(
        "^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3}$",
        RegexOption.IGNORE_CASE
    )
    private val LEADING_PLUS_CODE_REGEX = Regex(
        "^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3}\\s+",
        RegexOption.IGNORE_CASE
    )
    private val PURE_POSTAL_STRICT_REGEX = Regex(
        "^(?:\\d{5,6}|\\d{5}-\\d{4}|(?:〒\\s*)?\\d{3}-\\d{4})$"
    )
    private val PURE_4_DIGIT_POSTAL_REGEX = Regex("^\\d{4}$")
    private val TRAILING_POSTAL_REGEX = Regex(
        "(?:\\s*[-–—]\\s*|\\s+)(?:\\((?:〒\\s*)?(?:\\d{5,6}|\\d{5}-\\d{4}|\\d{3}-\\d{4})\\)|(?:〒\\s*)?(?:\\d{5,6}|\\d{5}-\\d{4}|\\d{3}-\\d{4}))$"
    )
    private val LEADING_JP_POSTAL_REGEX = Regex("^〒\\s*\\d{3}-\\d{4}\\s*")
    private val LEADING_ADMIN_POSTAL_REGEX = Regex(
        "^(?:\\d{5,6}|\\d{5}-\\d{4}|\\d{3}-\\d{4})\\s+(?=[\\p{L}])"
    )
    private val VIETNAM_COUNTRY_REGEX = Regex(
        "^(?:việt\\s*nam|viet\\s*nam|vietnam)$",
        RegexOption.IGNORE_CASE
    )
    private val VN_HCMC_PROVINCE_REGEX = Regex(
        "^(?:(?:thành\\s+phố\\s+|tp\\.?\\s*)?hồ\\s+chí\\s+minh|tp\\.?\\s*hcm)$",
        RegexOption.IGNORE_CASE
    )
    private val VN_PROVINCE_PREFIX_REGEX = Regex(
        "^(?:tỉnh\\s+|thành\\s+phố\\s+|tp\\.\\s*|tp\\s+)",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_WARD_PREFIX_REGEX = Regex(
        "^(?:phường\\s+|xã\\s+|thị\\s+trấn\\s+|tt\\.\\s*|đặc\\s+khu\\s+|ward\\s+|commune\\s+|township\\s+)",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_OLD_DISTRICT_PREFIX_REGEX = Regex(
        "^(?:quận\\s+|q\\.\\s*|huyện\\s+|h\\.\\s*|thị\\s+xã\\s+|tx\\.\\s*)",
        RegexOption.IGNORE_CASE
    )
    private val EXPLICIT_PHO_PREFIX_REGEX = Regex(
        "^(?:phố\\s+|p\\.\\s*)",
        RegexOption.IGNORE_CASE
    )
    private val HAMLET_OR_SUBWARD_PREFIX_REGEX = Regex(
        "^(?:" +
            "thôn\\s+|xóm\\s+|ấp\\s+|khóm\\s+|" +
            "khu\\s+phố\\s+|kp\\.?\\s*\\d+|" +
            "tổ\\s+dân\\s+phố\\s+|tdp\\.?\\s*|tổ\\s+\\d+|" +
            "tiểu\\s+khu\\s+|cụm\\s+\\d+|đội\\s+\\d+|" +
            "khu\\s+đô\\s+thị\\s+|kđt\\s+|khu\\s+công\\s+nghiệp\\s+|kcn\\s+" +
            ")",
        RegexOption.IGNORE_CASE
    )
    private val STREET_OR_HIGHWAY_REGEX = Regex(
        "^(?:" +
            "\\d+[\\p{L}\\d/.-]*\\s+|" +
            "số\\s+\\d|" +
            "đường(?:\\s+|$)|đ\\.\\s*|" +
            "ngõ\\s+|ngách\\s+|hẻm\\s+|kiệt\\s+|" +
            "quốc\\s+lộ\\s+|tỉnh\\s+lộ\\s+|cao\\s+tốc\\s+|đại\\s+lộ\\s+|" +
            "(?:ql|đt|dt|tl|ct|ah)\\.?\\s*\\d+[\\p{L}\\d\\-]*$|" +
            "(?:ql|đt|dt|tl|ct|ah)\\.?\\s*\\d+\\s+|" +
            "unnamed\\s+road|đường\\s+không\\s+tên" +
            ")",
        RegexOption.IGNORE_CASE
    )

    private data class GmsAttempt(
        val result: ResolvedWatermarkLocation,
        val isBrief: Boolean
    )

    private data class SpatialCacheEntry(
        val lat: Double,
        val lng: Double,
        val lang: String,
        val detail: WatermarkLocationDetail,
        val result: ResolvedWatermarkLocation,
        val savedWallMs: Long,
        val savedElapsedMs: Long,
        val fromDisk: Boolean
    )

    private data class SpatialLookupHit(
        val entry: SpatialCacheEntry,
        val needsBackgroundRefresh: Boolean
    )

    internal data class PassiveTriggerState(
        val lat: Double,
        val lng: Double,
        val lang: String,
        val detail: WatermarkLocationDetail,
        val elapsedMs: Long
    )

    private data class InFlightEntry(
        val future: CompletableFuture<ResolvedWatermarkLocation?>,
        val requireForeground: AtomicBoolean,
        val epoch: Long
    )

    @Volatile
    internal var elapsedRealtimeMsProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
    }
    @Volatile
    internal var elapsedRealtimeNanosProvider: () -> Long = {
        runCatching { SystemClock.elapsedRealtimeNanos() }.getOrDefault(0L)
    }
    @Volatile
    internal var wallClockMsProvider: () -> Long = { System.currentTimeMillis() }

    private val cacheLock = Any()
    private val spatialCache = LinkedHashMap<String, SpatialCacheEntry>(32, 0.75f, true)
    private val inFlightRequests = ConcurrentHashMap<String, InFlightEntry>()
    private val negativeBackoffUntil = ConcurrentHashMap<String, Long>()

    private val appContextRef = AtomicReference<Context?>(null)
    private val appCacheDirRef = AtomicReference<File?>(null)
    private val diskLoadStarted = AtomicBoolean(false)
    private val diskLoadFuture = AtomicReference<CompletableFuture<Unit>?>(null)
    private val diskFlushPending = AtomicBoolean(false)
    private val diskWriteLock = Any()
    @Volatile
    private var lastSavedJsonPayload: String = ""
    @Volatile
    private var lastSavedEpoch: Long = -1L
    private val loadedDiskEpoch = AtomicLong(-1L)

    private val isCameraForeground = AtomicBoolean(false)
    private val passiveTriggerLock = Any()
    private var lastPassiveTrigger: PassiveTriggerState? = null

    private val skipGmsForCjkUntilElapsed = AtomicLong(0L)
    private val skipGmsForViUntilElapsed = AtomicLong(0L)
    private val skipGmsForTimeoutUntilElapsed = AtomicLong(0L)
    private val gmsConsecutiveTimeouts = AtomicInteger(0)
    private val arcGisRateLimitedUntilElapsed = AtomicLong(0L)
    private val nominatimRateLimitedUntilElapsed = AtomicLong(0L)
    private val bigDataCloudRateLimitedUntilElapsed = AtomicLong(0L)
    private val activeCacheEpoch = AtomicLong(-1L)

    private val locationExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "CamExifLocWorker").apply { isDaemon = true }
    }

    fun containsCjk(text: String?): Boolean =
        !text.isNullOrBlank() && CJK_REGEX.containsMatchIn(text)

    fun hasVietnameseDiacritics(text: String?): Boolean =
        !text.isNullOrBlank() && VI_DIACRITIC_REGEX.containsMatchIn(text)

    fun formatDms(location: Location): String =
        formatDms(location.latitude, location.longitude)

    fun formatDms(lat: Double, lng: Double): String {
        if (!lat.isFinite() || !lng.isFinite()) return ""
        val latDir = if (lat >= 0.0) "N" else "S"
        val lngDir = if (lng >= 0.0) "E" else "W"
        return "${formatDmsPart(lat)}$latDir  ${formatDmsPart(lng)}$lngDir"
    }

    private fun formatDmsPart(degrees: Double): String {
        var totalSec = (abs(degrees) * 3600.0).roundToLong().coerceAtLeast(0L)
        val deg = (totalSec / 3600L).toInt()
        totalSec %= 3600L
        val min = (totalSec / 60L).toInt()
        val sec = (totalSec % 60L).toInt()
        return "$deg°$min'$sec\""
    }

    fun parseDmsToLocation(dmsText: String?): Location? {
        if (dmsText.isNullOrBlank()) return null
        val match = DMS_FULL_REGEX.find(dmsText) ?: return null
        val g = match.groupValues
        val latDeg = g[1].toDoubleOrNull() ?: return null
        val latMin = g[2].toDoubleOrNull() ?: return null
        val latSec = g[3].toDoubleOrNull() ?: return null
        val latSign = if (g[4] == "S") -1.0 else 1.0
        val lngDeg = g[5].toDoubleOrNull() ?: return null
        val lngMin = g[6].toDoubleOrNull() ?: return null
        val lngSec = g[7].toDoubleOrNull() ?: return null
        val lngSign = if (g[8] == "W") -1.0 else 1.0

        val lat = latSign * (latDeg + latMin / 60.0 + latSec / 3600.0)
        val lng = lngSign * (lngDeg + lngMin / 60.0 + lngSec / 3600.0)
        if (!lat.isFinite() || !lng.isFinite() || abs(lat) > 90.0 || abs(lng) > 180.0) {
            return null
        }
        return Location("camexif_parsed").apply {
            latitude = lat
            longitude = lng
        }
    }

    fun setCameraForeground(foreground: Boolean) {
        isCameraForeground.set(foreground)
    }

    /**
     * Synchronizes with [SpoofConfig.locationCacheEpoch]. When the user taps "Save & Apply"
     * in CamExifSpoofer, the epoch bumps and this immediately wipes stale RAM/Disk entries
     * and resets provider backoff timers so the next geocode fetches fresh results.
     */
    fun syncCacheEpoch(context: Context?, epoch: Long) {
        rememberContext(context)
        if (epoch <= 0L) return
        val prev = activeCacheEpoch.get()
        if (prev == epoch) return
        if (!activeCacheEpoch.compareAndSet(prev, epoch)) return
        val diskDone = diskLoadFuture.get()?.isDone == true
        val diskEpoch = loadedDiskEpoch.get()
        // Only perform an active clear when transitioning from a previous live epoch in this process,
        // OR when disk cache already finished loading from a different/unknown epoch.
        // If disk load is still in flight, loadDiskCacheInternal() validates against activeCacheEpoch itself.
        val shouldClear = prev > 0L || (diskDone && diskEpoch != epoch)
        if (!shouldClear) return
        synchronized(cacheLock) {
            spatialCache.clear()
        }
        inFlightRequests.clear()
        negativeBackoffUntil.clear()
        skipGmsForCjkUntilElapsed.set(0L)
        skipGmsForViUntilElapsed.set(0L)
        skipGmsForTimeoutUntilElapsed.set(0L)
        gmsConsecutiveTimeouts.set(0)
        arcGisRateLimitedUntilElapsed.set(0L)
        nominatimRateLimitedUntilElapsed.set(0L)
        bigDataCloudRateLimitedUntilElapsed.set(0L)
        loadedDiskEpoch.set(-1L)
        synchronized(passiveTriggerLock) {
            lastPassiveTrigger = null
        }
        val clearedEpoch = epoch
        val dir = appCacheDirRef.get()
        if (dir != null) {
            locationExecutor.execute {
                synchronized(diskWriteLock) {
                    if (lastSavedEpoch < clearedEpoch) {
                        runCatching { File(dir, CACHE_FILE_NAME).delete() }
                        runCatching { File(dir, "$CACHE_FILE_NAME.tmp").delete() }
                        lastSavedJsonPayload = ""
                    }
                }
            }
        } else {
            lastSavedJsonPayload = ""
        }
    }

    internal fun resetForTest() {
        synchronized(cacheLock) {
            spatialCache.clear()
        }
        inFlightRequests.clear()
        negativeBackoffUntil.clear()
        skipGmsForCjkUntilElapsed.set(0L)
        skipGmsForViUntilElapsed.set(0L)
        skipGmsForTimeoutUntilElapsed.set(0L)
        gmsConsecutiveTimeouts.set(0)
        arcGisRateLimitedUntilElapsed.set(0L)
        nominatimRateLimitedUntilElapsed.set(0L)
        bigDataCloudRateLimitedUntilElapsed.set(0L)
        activeCacheEpoch.set(-1L)
        loadedDiskEpoch.set(-1L)
        diskLoadStarted.set(false)
        diskLoadFuture.set(null)
        diskFlushPending.set(false)
        lastSavedJsonPayload = ""
        lastSavedEpoch = -1L
        isCameraForeground.set(false)
        synchronized(passiveTriggerLock) {
            lastPassiveTrigger = null
        }
        elapsedRealtimeMsProvider = { runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L) }
        elapsedRealtimeNanosProvider = { runCatching { SystemClock.elapsedRealtimeNanos() }.getOrDefault(0L) }
        wallClockMsProvider = { System.currentTimeMillis() }
    }

    fun initDiskCacheAsync(context: Context?) {
        rememberContext(context)
        val dir = appCacheDirRef.get() ?: return
        if (!diskLoadStarted.compareAndSet(false, true)) return

        val future = CompletableFuture<Unit>()
        diskLoadFuture.set(future)
        locationExecutor.execute {
            try {
                loadDiskCacheInternal(dir)
            } catch (_: Throwable) {
            } finally {
                future.complete(Unit)
            }
        }
    }

    fun prewarmFromLastKnownAsync(
        context: Context?,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail = WatermarkLocationDetail.FULL
    ) {
        if (!isCameraForeground.get()) return
        if (mode != WatermarkLocationMode.AUTO_VI && mode != WatermarkLocationMode.AUTO_EN) return
        rememberContext(context)
        initDiskCacheAsync(context)

        locationExecutor.execute {
            if (!isCameraForeground.get()) return@execute
            waitForDiskCacheLoadBriefly()
            if (!isCameraForeground.get()) return@execute

            val ctx = appContextRef.get() ?: context ?: return@execute
            val loc = pickBestLastKnownLocation(ctx) ?: return@execute
            val lat = loc.latitude
            val lng = loc.longitude
            val lang = langForMode(mode)
            val movingFast = isMovingFast(loc)

            val hit = findBestSpatialEntry(
                lat = lat,
                lng = lng,
                lang = lang,
                detail = detail,
                maxRadiusMeters = hitRadiusMeters(detail, movingFast),
                allowDiskStale = false
            )
            if (hit != null) return@execute

            val dms = formatDms(lat, lng)
            startOrJoinSingleFlight(
                context = ctx,
                lat = lat,
                lng = lng,
                mode = mode,
                detail = detail,
                dms = dms,
                requireForeground = true,
                movingFast = movingFast
            )
        }
    }

    fun prewarmAsync(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail = WatermarkLocationDetail.FULL,
        requireForeground: Boolean = true
    ) {
        prewarmAsyncInternal(
            context = context,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            requireForeground = requireForeground,
            movingFast = false
        )
    }

    private fun prewarmAsyncInternal(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        requireForeground: Boolean,
        movingFast: Boolean
    ): CompletableFuture<ResolvedWatermarkLocation?>? {
        if (requireForeground && !isCameraForeground.get()) return null
        if (mode != WatermarkLocationMode.AUTO_VI && mode != WatermarkLocationMode.AUTO_EN) return null
        if (!isValidCoordinate(lat, lng)) return null

        rememberContext(context)
        initDiskCacheAsync(context)

        val lang = langForMode(mode)
        val hit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadiusMeters(detail, movingFast),
            allowDiskStale = false
        )
        if (hit != null) return null

        return startOrJoinSingleFlight(
            context = appContextRef.get() ?: context,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            dms = formatDms(lat, lng),
            requireForeground = requireForeground,
            movingFast = movingFast
        )
    }

    fun onPassiveLocationUpdate(
        context: Context?,
        location: Location,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail = WatermarkLocationDetail.FULL
    ) {
        if (!isCameraForeground.get()) return
        if (mode != WatermarkLocationMode.AUTO_VI && mode != WatermarkLocationMode.AUTO_EN) return
        val lat = location.latitude
        val lng = location.longitude
        if (!isValidCoordinate(lat, lng)) return

        rememberContext(context)
        initDiskCacheAsync(context)

        val lang = langForMode(mode)
        val movingFast = isMovingFast(location)
        val existingHit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadiusMeters(detail, movingFast),
            allowDiskStale = false
        )
        if (existingHit != null) return

        val nowElapsed = elapsedRealtimeMsProvider()
        val isGoodGps = location.hasAccuracy() &&
            location.accuracy.isFinite() &&
            location.accuracy > 0f &&
            location.accuracy <= OUTDOOR_ACCURACY_THRESHOLD_M

        val triggerState = PassiveTriggerState(lat, lng, lang, detail, nowElapsed)
        synchronized(passiveTriggerLock) {
            if (!evaluatePassiveTrigger(
                    prev = lastPassiveTrigger,
                    lat = lat,
                    lng = lng,
                    lang = lang,
                    detail = detail,
                    nowElapsed = nowElapsed,
                    isGoodGps = isGoodGps,
                    movingFast = movingFast
                )
            ) {
                return
            }
            lastPassiveTrigger = triggerState
        }

        val future = prewarmAsyncInternal(
            context = appContextRef.get() ?: context,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            requireForeground = true,
            movingFast = movingFast
        )
        if (future == null) {
            clearPassiveTriggerIfMatches(triggerState)
            return
        }
        future.whenComplete { res, err ->
            if (res == null || err != null) {
                clearPassiveTriggerIfMatches(triggerState)
            }
        }
    }

    internal fun evaluatePassiveTrigger(
        prev: PassiveTriggerState?,
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        nowElapsed: Long,
        isGoodGps: Boolean,
        movingFast: Boolean
    ): Boolean {
        if (prev == null || prev.lang != lang || prev.detail != detail) return true

        val elapsed = nowElapsed - prev.elapsedMs
        val dist = approxDistanceMeters(lat, lng, prev.lat, prev.lng)
        val minDist = when {
            detail == WatermarkLocationDetail.SHORT && isGoodGps -> OUTDOOR_MIN_DIST_SHORT_M
            detail == WatermarkLocationDetail.SHORT -> INDOOR_MIN_DIST_SHORT_M
            isGoodGps -> HIT_RADIUS_FULL_M
            else -> INDOOR_MIN_DIST_FULL_M
        }
        val minCooldown = if (isGoodGps) OUTDOOR_COOLDOWN_MS else INDOOR_COOLDOWN_MS

        val isLargeJump = dist >= LARGE_JUMP_BYPASS_COOLDOWN_M || (movingFast && dist >= minDist)
        if (isLargeJump) {
            return elapsed !in 0L until PASSIVE_MIN_ANTI_SPAM_MS
        }

        if (elapsed in 0L until minCooldown) return false
        return dist >= minDist
    }

    private fun clearPassiveTriggerIfMatches(expected: PassiveTriggerState) {
        synchronized(passiveTriggerLock) {
            if (lastPassiveTrigger == expected) {
                lastPassiveTrigger = null
            }
        }
    }

    fun resolve(
        context: Context?,
        location: Location,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail = WatermarkLocationDetail.FULL
    ): ResolvedWatermarkLocation {
        rememberContext(context)
        initDiskCacheAsync(context)

        val lat = location.latitude
        val lng = location.longitude
        val dms = formatDms(lat, lng)
        if (!isValidCoordinate(lat, lng)) {
            return ResolvedWatermarkLocation(dms, dms, dms, "DMS")
        }
        if (mode == WatermarkLocationMode.DMS_COORDS) {
            return ResolvedWatermarkLocation(dms, dms, dms, "DMS")
        }

        val lang = langForMode(mode)
        val movingFast = isMovingFast(location)
        val hitRadius = hitRadiusMeters(detail, movingFast)
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        val isMainThread = mainLooper != null && runCatching { Looper.myLooper() }.getOrNull() == mainLooper
        if (!isMainThread) {
            waitForDiskCacheLoadBriefly()
        }

        // Branch 1: Instant Spatial RAM / Disk Cache lookup (< 0.1ms), zero network & zero Metok
        // Disallow 24h stale disk entries on BG thread (capture) so photos resolve fresh locations.
        val hit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadius,
            allowDiskStale = isMainThread
        )
        if (hit != null) {
            if (hit.needsBackgroundRefresh && isCameraForeground.get()) {
                prewarmAsyncInternal(
                    context = appContextRef.get() ?: context,
                    lat = lat,
                    lng = lng,
                    mode = mode,
                    detail = detail,
                    requireForeground = true,
                    movingFast = movingFast
                )
            }
            return hit.entry.result.copy(dmsCoords = dms)
        }

        val effectiveCtx = appContextRef.get() ?: context

        // Branch 2a: Main Thread NEVER blocks (0ms) -> dispatch Single-Flight and return nearest fallback or DMS
        if (isMainThread) {
            startOrJoinSingleFlight(
                context = effectiveCtx,
                lat = lat,
                lng = lng,
                mode = mode,
                detail = detail,
                dms = dms,
                requireForeground = false,
                movingFast = movingFast
            )
            return findFallbackOrDms(lat, lng, lang, detail, dms, movingFast)
        }

        // Branch 2b: Background thread -> join/start Single-Flight with bounded 2200ms wait
        val flightKey = buildFlightKey(lat, lng, lang, detail)
        val nowElapsed = elapsedRealtimeMsProvider()
        val backoffUntil = negativeBackoffUntil[flightKey] ?: 0L
        val currentEpoch = activeCacheEpoch.get()
        val activeFlight = inFlightRequests[flightKey]?.takeIf { it.epoch == currentEpoch }
        if (nowElapsed < backoffUntil && activeFlight == null) {
            return findFallbackOrDms(lat, lng, lang, detail, dms, movingFast)
        }

        val future = startOrJoinSingleFlight(
            context = effectiveCtx,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            dms = dms,
            requireForeground = false,
            movingFast = movingFast
        )
        val resolved = runCatching { future.get(BG_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
        if (resolved != null) {
            return resolved.copy(dmsCoords = dms)
        }

        return findFallbackOrDms(lat, lng, lang, detail, dms, movingFast)
    }

    private fun startOrJoinSingleFlight(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        dms: String,
        requireForeground: Boolean,
        movingFast: Boolean = false
    ): CompletableFuture<ResolvedWatermarkLocation?> {
        val lang = langForMode(mode)
        val flightKey = buildFlightKey(lat, lng, lang, detail)
        val currentEpoch = activeCacheEpoch.get()

        val existingEntry = inFlightRequests[flightKey]
        if (existingEntry != null) {
            if (existingEntry.epoch == currentEpoch) {
                if (!requireForeground) {
                    existingEntry.requireForeground.set(false)
                }
                return existingEntry.future
            }
            inFlightRequests.remove(flightKey, existingEntry)
        }

        val nowElapsed = elapsedRealtimeMsProvider()
        val backoffUntil = negativeBackoffUntil[flightKey] ?: 0L
        if (nowElapsed < backoffUntil) {
            return CompletableFuture.completedFuture(null)
        }

        val createdFuture = CompletableFuture<ResolvedWatermarkLocation?>()
        val createdEntry = InFlightEntry(
            future = createdFuture,
            requireForeground = AtomicBoolean(requireForeground),
            epoch = currentEpoch
        )
        val raceExisting = inFlightRequests.putIfAbsent(flightKey, createdEntry)
        if (raceExisting != null) {
            if (raceExisting.epoch == currentEpoch) {
                if (!requireForeground) {
                    raceExisting.requireForeground.set(false)
                }
                return raceExisting.future
            }
            if (!inFlightRequests.replace(flightKey, raceExisting, createdEntry)) {
                inFlightRequests[flightKey]?.let { latest ->
                    if (latest.epoch == currentEpoch) {
                        if (!requireForeground) {
                            latest.requireForeground.set(false)
                        }
                        return latest.future
                    }
                }
            }
        }

        val deadlineElapsedMs = elapsedRealtimeMsProvider() + BG_WAIT_TIMEOUT_MS
        locationExecutor.execute {
            try {
                if (createdEntry.requireForeground.get() && !isCameraForeground.get()) {
                    createdFuture.complete(null)
                    return@execute
                }

                // Re-check cache in case a neighboring bucket resolved milliseconds earlier
                val freshHit = findBestSpatialEntry(
                    lat = lat,
                    lng = lng,
                    lang = lang,
                    detail = detail,
                    maxRadiusMeters = hitRadiusMeters(detail, movingFast),
                    allowDiskStale = false
                )
                if (freshHit != null) {
                    createdFuture.complete(freshHit.entry.result.copy(dmsCoords = dms))
                    return@execute
                }

                val effectiveCtx = appContextRef.get() ?: context
                val resolved = fetchFromNetworkTiers(effectiveCtx, lat, lng, mode, dms, deadlineElapsedMs)
                val stillSameEpoch = activeCacheEpoch.get() == createdEntry.epoch
                if (resolved != null) {
                    if (stillSameEpoch) {
                        negativeBackoffUntil.remove(flightKey)
                        putSpatialEntry(lat, lng, lang, detail, resolved)
                        logResolved(mode, detail, resolved)
                    }
                } else if (stillSameEpoch) {
                    val failNow = elapsedRealtimeMsProvider()
                    negativeBackoffUntil[flightKey] = failNow + NEGATIVE_RETRY_BACKOFF_MS
                    pruneNegativeBackoff(failNow)
                }
                createdFuture.complete(if (stillSameEpoch) resolved else null)
            } catch (_: Throwable) {
                if (activeCacheEpoch.get() == createdEntry.epoch) {
                    val failNow = elapsedRealtimeMsProvider()
                    negativeBackoffUntil[flightKey] = failNow + NEGATIVE_RETRY_BACKOFF_MS
                    pruneNegativeBackoff(failNow)
                }
                createdFuture.complete(null)
            } finally {
                inFlightRequests.remove(flightKey, createdEntry)
            }
        }
        return createdFuture
    }

    private fun pruneNegativeBackoff(nowElapsed: Long) {
        if (negativeBackoffUntil.size <= 32) return
        val iter = negativeBackoffUntil.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value <= nowElapsed) {
                iter.remove()
            }
        }
    }

    private fun fetchFromNetworkTiers(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String,
        deadlineElapsedMs: Long
    ): ResolvedWatermarkLocation? {
        fun remainingMs(): Long = deadlineElapsedMs - elapsedRealtimeMsProvider()

        // Tier 1: Google Maps via android.location.Geocoder (auto-skipped on CN Metok or repeated timeouts)
        // Use the same quality gate for both SHORT and FULL so both modes always share the exact same provider.
        var briefGmsFallback: ResolvedWatermarkLocation? = null
        if (context != null && shouldTryGmsGeocoder(mode)) {
            val gmsBudget = remainingMs().coerceAtMost(GMS_TIMEOUT_MS)
            if (gmsBudget >= 300L) {
                val attempt = resolveViaGmsGeocoder(context, lat, lng, mode, dms, gmsBudget)
                if (attempt != null) {
                    if (!attempt.isBrief) return attempt.result
                    briefGmsFallback = attempt.result
                }
            }
        }

        // Tier 2: ArcGIS World Geocoder (street-level + accurate 2-tier 2025 Vietnam boundaries)
        var briefArcGisFallback: ResolvedWatermarkLocation? = null
        val remAfterGms = remainingMs()
        if (remAfterGms < NETWORK_MIN_REMAINING_BUDGET_MS && briefGmsFallback != null) {
            return briefGmsFallback
        }
        if (remAfterGms >= 300L) {
            val arcAttempt = resolveViaArcGis(lat, lng, mode, dms, remAfterGms)
            if (arcAttempt != null) {
                if (!arcAttempt.isBrief) return arcAttempt.result
                briefArcGisFallback = arcAttempt.result
            }
        }

        // Tier 3: OpenStreetMap Nominatim (strict Vietnam ISO3166-2-lvl4/state integrity validation)
        val remAfterArcGis = remainingMs()
        if (remAfterArcGis < NETWORK_MIN_REMAINING_BUDGET_MS &&
            (briefArcGisFallback != null || briefGmsFallback != null)
        ) {
            return briefArcGisFallback ?: briefGmsFallback
        }
        if (remAfterArcGis >= 300L) {
            resolveViaNominatim(lat, lng, mode, dms, remAfterArcGis)?.let { return it }
        }

        // Tier 4: BigDataCloud Free Reverse Geocode (fast admin-level safety net)
        val remAfterNom = remainingMs()
        if (remAfterNom < NETWORK_MIN_REMAINING_BUDGET_MS &&
            (briefArcGisFallback != null || briefGmsFallback != null)
        ) {
            return briefArcGisFallback ?: briefGmsFallback
        }
        if (remAfterNom >= 300L) {
            resolveViaBigDataCloud(lat, lng, mode, dms, remAfterNom)?.let { return it }
        }

        // Tier 5: Valid brief network result before degrading to raw DMS
        return briefArcGisFallback ?: briefGmsFallback
    }

    private fun shouldTryGmsGeocoder(mode: WatermarkLocationMode): Boolean {
        val now = elapsedRealtimeMsProvider()
        if (now < skipGmsForCjkUntilElapsed.get()) return false
        if (now < skipGmsForTimeoutUntilElapsed.get()) return false
        if (mode == WatermarkLocationMode.AUTO_VI && now < skipGmsForViUntilElapsed.get()) return false
        return true
    }

    private fun recordGmsTimeout() {
        if (gmsConsecutiveTimeouts.incrementAndGet() >= GMS_CONSECUTIVE_TIMEOUT_THRESHOLD) {
            skipGmsForTimeoutUntilElapsed.set(elapsedRealtimeMsProvider() + GMS_TIMEOUT_SKIP_DURATION_MS)
            gmsConsecutiveTimeouts.set(0)
        }
    }

    private fun computeHttpTimeouts(remainingBudgetMs: Long): Pair<Int, Int> {
        val connectMs = (remainingBudgetMs / 2L).toInt().coerceIn(250, HTTP_CONNECT_TIMEOUT_MS)
        val readMs = (remainingBudgetMs - 100L).toInt().coerceIn(300, HTTP_READ_TIMEOUT_MS)
        return connectMs to readMs
    }

    internal fun findFallbackOrDms(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        dms: String,
        movingFast: Boolean = false
    ): ResolvedWatermarkLocation {
        val radius = fallbackRadiusMeters(detail, movingFast)
        if (radius <= 0.0) {
            return ResolvedWatermarkLocation(dms, dms, dms, "DMS")
        }
        val fallbackHit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = radius,
            allowDiskStale = true
        )
        return fallbackHit?.entry?.result?.copy(dmsCoords = dms)
            ?: ResolvedWatermarkLocation(dms, dms, dms, "DMS")
    }

    fun isLocationFresh(loc: Location?, maxAgeMs: Long = DEFAULT_FRESH_MAX_AGE_MS): Boolean =
        isLocationFreshInternal(
            loc = loc,
            maxAgeMs = maxAgeMs,
            nowWallMs = wallClockMsProvider(),
            nowElapsedNanos = elapsedRealtimeNanosProvider()
        )

    internal fun isLocationFreshInternal(
        loc: Location?,
        maxAgeMs: Long,
        nowWallMs: Long,
        nowElapsedNanos: Long
    ): Boolean {
        if (loc == null || maxAgeMs <= 0L) return false
        if (!isValidCoordinate(loc.latitude, loc.longitude)) return false
        if (isParsedLocation(loc)) return false

        val locNanos = loc.elapsedRealtimeNanos
        if (locNanos > 0L && nowElapsedNanos > 0L) {
            val ageMs = (nowElapsedNanos - locNanos) / 1_000_000L
            return ageMs in -60_000L..maxAgeMs
        }
        val locTime = loc.time
        if (locTime > 0L) {
            val ageMs = nowWallMs - locTime
            return ageMs in -60_000L..maxAgeMs
        }
        return false
    }

    fun selectFresherLocation(current: Location?, candidate: Location?): Location? {
        val curValid = current != null && isValidCoordinate(current.latitude, current.longitude)
        val candValid = candidate != null && isValidCoordinate(candidate.latitude, candidate.longitude)
        if (!curValid && !candValid) return null
        if (!curValid) return candidate
        if (!candValid) return current

        val cur = current!!
        val cand = candidate!!
        val curParsed = isParsedLocation(cur)
        val candParsed = isParsedLocation(cand)
        if (!curParsed && candParsed) return cur
        if (curParsed && !candParsed) return cand

        val curNanos = cur.elapsedRealtimeNanos
        val candNanos = cand.elapsedRealtimeNanos
        val curTime = cur.time
        val candTime = cand.time

        val timeDiffMs: Long = when {
            curNanos > 0L && candNanos > 0L -> (candNanos - curNanos) / 1_000_000L
            curTime > 0L && candTime > 0L -> candTime - curTime
            (candNanos > 0L || candTime > 0L) && curNanos <= 0L && curTime <= 0L -> return cand
            (curNanos > 0L || curTime > 0L) && candNanos <= 0L && candTime <= 0L -> return cur
            else -> 0L
        }

        if (timeDiffMs > LOCATION_TIE_WINDOW_MS) return cand
        if (timeDiffMs < -LOCATION_TIE_WINDOW_MS) return cur

        val curProvider = cur.provider.orEmpty().lowercase(Locale.US)
        val candProvider = cand.provider.orEmpty().lowercase(Locale.US)
        val curIsGps = curProvider == "gps"
        val candIsGps = candProvider == "gps"
        val curIsLow = curProvider == "network" || curProvider == "passive"
        val candIsLow = candProvider == "network" || candProvider == "passive"

        if (candIsGps && curIsLow) return cand
        if (curIsGps && candIsLow) return cur

        if (curProvider == candProvider) {
            if (timeDiffMs > 0L) {
                val grosslyDegraded = hasValidAccuracy(cand) && hasValidAccuracy(cur) &&
                    cand.accuracy > 100f && cur.accuracy <= 25f &&
                    timeDiffMs <= SAME_PROVIDER_GROSS_DEGRADE_WINDOW_MS
                return if (grosslyDegraded) cur else cand
            }
            if (timeDiffMs < 0L) {
                val grosslyDegraded = hasValidAccuracy(cur) && hasValidAccuracy(cand) &&
                    cur.accuracy > 100f && cand.accuracy <= 25f &&
                    -timeDiffMs <= SAME_PROVIDER_GROSS_DEGRADE_WINDOW_MS
                return if (grosslyDegraded) cand else cur
            }
            return pickByAccuracyOrPreferCandidate(cur, cand)
        }

        val curHasAcc = hasValidAccuracy(cur)
        val candHasAcc = hasValidAccuracy(cand)
        if (curHasAcc && candHasAcc) {
            val accDiff = cur.accuracy - cand.accuracy
            if (accDiff > 0.5f) return cand
            if (accDiff < -0.5f) return cur
        } else if (candHasAcc) {
            return cand
        } else if (curHasAcc) {
            return cur
        }

        val curRank = providerRank(curProvider)
        val candRank = providerRank(candProvider)
        if (candRank != curRank) {
            return if (candRank > curRank) cand else cur
        }
        return if (timeDiffMs >= 0L) cand else cur
    }

    private fun isParsedLocation(loc: Location): Boolean =
        PARSED_PROVIDER.equals(loc.provider, ignoreCase = true)

    private fun hasValidAccuracy(loc: Location): Boolean =
        loc.hasAccuracy() && loc.accuracy.isFinite() && loc.accuracy > 0f

    private fun pickByAccuracyOrPreferCandidate(cur: Location, cand: Location): Location {
        val curHas = hasValidAccuracy(cur)
        val candHas = hasValidAccuracy(cand)
        if (curHas && candHas) {
            return if (cand.accuracy <= cur.accuracy) cand else cur
        }
        if (candHas) return cand
        if (curHas) return cur
        return cand
    }

    private fun providerRank(providerLower: String): Int = when (providerLower) {
        "gps" -> 3
        "fused" -> 2
        "network" -> 1
        "passive" -> 0
        else -> 0
    }

    fun pickBestLastKnownLocation(context: Context): Location? {
        val lm = runCatching {
            context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull() ?: return null

        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val candidates = ArrayList<Location>(providers.size)
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            if (loc != null) {
                candidates.add(loc)
            }
        }
        return selectBestLastKnown(candidates, MAX_LAST_KNOWN_AGE_MS)
    }

    internal fun selectBestLastKnown(
        candidates: Iterable<Location?>,
        maxAgeMs: Long = MAX_LAST_KNOWN_AGE_MS
    ): Location? {
        var best: Location? = null
        for (loc in candidates) {
            if (loc == null || !isValidCoordinate(loc.latitude, loc.longitude)) continue
            if (!isLocationFresh(loc, maxAgeMs)) continue
            best = selectFresherLocation(best, loc)
        }
        return best
    }

    private fun rememberContext(context: Context?) {
        if (context == null) return
        val appCtx = runCatching { context.applicationContext }.getOrNull() ?: context
        appContextRef.compareAndSet(null, appCtx)
        if (appCacheDirRef.get() == null) {
            runCatching { appCtx.cacheDir }.getOrNull()?.let { dir ->
                appCacheDirRef.compareAndSet(null, dir)
            }
        }
    }

    private fun waitForDiskCacheLoadBriefly() {
        val f = diskLoadFuture.get() ?: return
        if (!f.isDone) {
            runCatching { f.get(80L, TimeUnit.MILLISECONDS) }
        }
    }

    private fun isValidCoordinate(lat: Double, lng: Double): Boolean {
        return lat.isFinite() && lng.isFinite() &&
            abs(lat) <= 90.0 && abs(lng) <= 180.0 &&
            !(lat == 0.0 && lng == 0.0)
    }

    private fun langForMode(mode: WatermarkLocationMode): String =
        if (mode == WatermarkLocationMode.AUTO_EN) "en" else "vi"

    internal fun isMovingFast(location: Location): Boolean =
        location.hasSpeed() && location.speed.isFinite() && location.speed >= FAST_SPEED_THRESHOLD_MPS

    internal fun isInVietnamBounds(lat: Double, lng: Double): Boolean =
        lat in 8.0..24.0 && lng in 102.0..110.5

    internal fun hitRadiusMeters(detail: WatermarkLocationDetail, movingFast: Boolean = false): Double = when {
        movingFast && detail == WatermarkLocationDetail.SHORT -> HIT_RADIUS_SHORT_FAST_M
        movingFast -> HIT_RADIUS_FULL_FAST_M
        detail == WatermarkLocationDetail.SHORT -> HIT_RADIUS_SHORT_M
        else -> HIT_RADIUS_FULL_M
    }

    internal fun fallbackRadiusMeters(detail: WatermarkLocationDetail, movingFast: Boolean = false): Double {
        if (movingFast) return 0.0
        return if (detail == WatermarkLocationDetail.SHORT) FALLBACK_RADIUS_SHORT_M else FALLBACK_RADIUS_FULL_M
    }

    private fun buildCacheEntryKey(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail
    ): String {
        val latStr = String.format(Locale.US, "%.4f", lat)
        val lngStr = String.format(Locale.US, "%.4f", lng)
        return "${lang}_${detail.key}_${latStr}_${lngStr}"
    }

    private fun buildFlightKey(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail
    ): String {
        val stepMeters = if (detail == WatermarkLocationDetail.SHORT) FLIGHT_STEP_SHORT_M else FLIGHT_STEP_FULL_M
        val stepLat = stepMeters / 111_320.0
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        val stepLng = stepLat / cosLat
        val latBucket = round(lat / stepLat).toLong()
        val lngBucket = round(lng / stepLng).toLong()
        return "${lang}_${detail.key}_${latBucket}_${lngBucket}"
    }

    fun approxDistanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = (lat1 - lat2) * 111_320.0
        var rawDLng = lng1 - lng2
        if (rawDLng > 180.0) rawDLng -= 360.0 else if (rawDLng < -180.0) rawDLng += 360.0
        val dLng = rawDLng * 111_320.0 * cos(Math.toRadians((lat1 + lat2) * 0.5))
        return hypot(dLat, dLng)
    }

    private fun findBestSpatialEntry(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        maxRadiusMeters: Double,
        allowDiskStale: Boolean
    ): SpatialLookupHit? {
        val nowWall = wallClockMsProvider()
        val nowElapsed = elapsedRealtimeMsProvider()
        synchronized(cacheLock) {
            val iter = spatialCache.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next().value
                val valid = if (e.fromDisk) {
                    val ageWall = nowWall - e.savedWallMs
                    ageWall in -60_000L..DISK_TTL_MS
                } else {
                    val ageElapsed = nowElapsed - e.savedElapsedMs
                    ageElapsed in 0L..RAM_TTL_MS
                }
                if (!valid) {
                    iter.remove()
                }
            }

            var bestKey: String? = null
            var bestEntry: SpatialCacheEntry? = null
            var bestDist = Double.MAX_VALUE
            var bestNeedsRefresh = false

            for ((key, entry) in spatialCache) {
                if (entry.lang != lang) continue
                if (entry.detail != detail && entry.detail != WatermarkLocationDetail.FULL) continue

                // Any entry loaded from disk triggers a silent background refresh on fresh Camera launch
                // (e.g. after force-stop), while keeping Main Thread instant (0ms) on the first frame.
                val needsRefresh = entry.fromDisk
                if (!allowDiskStale && needsRefresh) continue

                val dist = approxDistanceMeters(lat, lng, entry.lat, entry.lng)
                if (dist > maxRadiusMeters) continue

                // Always prefer live RAM entries (!fromDisk) over stale disk entries (fromDisk)
                val isBetter = when {
                    bestEntry == null -> true
                    bestNeedsRefresh && !needsRefresh -> true
                    !bestNeedsRefresh && needsRefresh -> false
                    else -> dist < bestDist
                }
                if (isBetter) {
                    bestDist = dist
                    bestKey = key
                    bestEntry = entry
                    bestNeedsRefresh = needsRefresh
                }
            }

            if (bestKey != null && bestEntry != null) {
                // Touch LRU order
                spatialCache[bestKey]
                return SpatialLookupHit(bestEntry, bestNeedsRefresh)
            }
            return null
        }
    }

    internal fun putSpatialEntry(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        result: ResolvedWatermarkLocation,
        fromDisk: Boolean = false
    ) {
        if (result.source == "DMS") return
        val nowWall = wallClockMsProvider()
        val nowElapsed = elapsedRealtimeMsProvider()
        val key = buildCacheEntryKey(lat, lng, lang, detail)
        val entry = SpatialCacheEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            result = result,
            savedWallMs = nowWall,
            savedElapsedMs = nowElapsed,
            fromDisk = fromDisk
        )
        synchronized(cacheLock) {
            spatialCache[key] = entry
            while (spatialCache.size > MAX_RAM_ENTRIES) {
                val eldestKey = spatialCache.entries.iterator().next().key
                spatialCache.remove(eldestKey)
            }
        }
        if (!fromDisk) {
            scheduleDiskCacheSave()
        }
    }

    private fun loadDiskCacheInternal(dir: File) {
        val file = File(dir, CACHE_FILE_NAME)
        if (!file.exists() || !file.isFile) return
        val len = file.length()
        if (len <= 0L || len > MAX_DISK_CACHE_BYTES) return

        val raw = file.readText(Charsets.UTF_8)
        if (raw.isBlank()) return
        val root = JSONObject(raw)
        if (root.optInt("v", 0) != CACHE_SCHEMA_VERSION) {
            runCatching { file.delete() }
            return
        }
        val expectedEpoch = activeCacheEpoch.get()
        val fileEpoch = root.optLong("epoch", 0L)
        if (expectedEpoch > 0L && fileEpoch != expectedEpoch) {
            runCatching { file.delete() }
            return
        }
        val arr = root.optJSONArray("entries") ?: return
        val nowWall = wallClockMsProvider()
        val nowElapsed = elapsedRealtimeMsProvider()

        val parsed = ArrayList<Pair<String, SpatialCacheEntry>>(MAX_DISK_ENTRIES)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lng = obj.optDouble("lng", Double.NaN)
            if (!isValidCoordinate(lat, lng)) continue

            val ts = obj.optLong("ts", 0L)
            val ageWall = nowWall - ts
            if (ageWall < -60_000L || ageWall > DISK_TTL_MS) continue

            val lang = if (obj.optString("lang") == "en") "en" else "vi"
            val detail = WatermarkLocationDetail.fromKey(obj.optString("detail"))
            val shortAddr = stripPostalCodesFromFullAddress(obj.optString("short", "").trim())
            val fullAddr = stripPostalCodesFromFullAddress(obj.optString("full", "").trim())
            val dms = obj.optString("dms", "").trim().ifEmpty { formatDms(lat, lng) }
            val source = obj.optString("source", "").trim()
            if (shortAddr.isEmpty() || fullAddr.isEmpty() ||
                (source != "GMS" && source != "ArcGIS" && source != "Nominatim" && source != "BigDataCloud")
            ) continue
            if (containsCjk(shortAddr) || containsCjk(fullAddr)) continue

            val key = buildCacheEntryKey(lat, lng, lang, detail)
            val entry = SpatialCacheEntry(
                lat = lat,
                lng = lng,
                lang = lang,
                detail = detail,
                result = ResolvedWatermarkLocation(shortAddr, fullAddr, dms, source),
                savedWallMs = ts,
                savedElapsedMs = nowElapsed,
                fromDisk = true
            )
            parsed.add(key to entry)
        }
        if (parsed.isEmpty()) return

        synchronized(cacheLock) {
            val latestEpoch = activeCacheEpoch.get()
            if (latestEpoch > 0L && fileEpoch != latestEpoch) {
                runCatching { file.delete() }
                return
            }
            for ((key, entry) in parsed) {
                if (!spatialCache.containsKey(key)) {
                    spatialCache[key] = entry
                }
            }
            while (spatialCache.size > MAX_RAM_ENTRIES) {
                val eldestKey = spatialCache.entries.iterator().next().key
                spatialCache.remove(eldestKey)
            }
            loadedDiskEpoch.set(fileEpoch)
        }
    }

    private fun scheduleDiskCacheSave() {
        val dir = appCacheDirRef.get() ?: return
        if (!diskFlushPending.compareAndSet(false, true)) return

        locationExecutor.execute {
            synchronized(diskWriteLock) {
                diskFlushPending.set(false)
                runCatching {
                    val nowWall = wallClockMsProvider()
                    val nowElapsed = elapsedRealtimeMsProvider()
                    val saveEpoch = activeCacheEpoch.get().coerceAtLeast(0L)
                    val snapshot = synchronized(cacheLock) {
                        spatialCache.values
                            .filter { e ->
                                val valid = if (e.fromDisk) {
                                    (nowWall - e.savedWallMs) in -60_000L..DISK_TTL_MS
                                } else {
                                    (nowElapsed - e.savedElapsedMs) in 0L..RAM_TTL_MS
                                }
                                valid && e.result.source != "DMS"
                            }
                            .toList()
                            .takeLast(MAX_DISK_ENTRIES)
                    }
                    if (snapshot.isEmpty()) return@runCatching

                    val arr = JSONArray()
                    for (e in snapshot) {
                        arr.put(JSONObject().apply {
                            put("lat", e.lat)
                            put("lng", e.lng)
                            put("lang", e.lang)
                            put("detail", e.detail.key)
                            put("short", e.result.shortAddress)
                            put("full", e.result.fullAddress)
                            put("dms", e.result.dmsCoords)
                            put("source", e.result.source)
                            put("ts", e.savedWallMs)
                        })
                    }
                    val payload = JSONObject().apply {
                        put("v", CACHE_SCHEMA_VERSION)
                        put("epoch", saveEpoch)
                        put("entries", arr)
                    }.toString()

                    if (payload == lastSavedJsonPayload) return@runCatching
                    val targetFile = File(dir, CACHE_FILE_NAME)
                    val tmpFile = File(dir, "$CACHE_FILE_NAME.tmp")
                    tmpFile.writeText(payload, Charsets.UTF_8)
                    if (!tmpFile.renameTo(targetFile)) {
                        targetFile.writeText(payload, Charsets.UTF_8)
                        tmpFile.delete()
                    }
                    lastSavedJsonPayload = payload
                    lastSavedEpoch = saveEpoch
                }
            }
        }
    }

    private fun logResolved(
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        result: ResolvedWatermarkLocation
    ) {
        Log.i(
            TAG,
            "LocationResolver: mode=${mode.key} detail=${detail.key} source=${result.source} " +
                "shortLen=${result.shortAddress.length} fullLen=${result.fullAddress.length}"
        )
    }

    private fun resolveViaGmsGeocoder(
        context: Context,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String,
        timeoutMs: Long = GMS_TIMEOUT_MS
    ): GmsAttempt? {
        return runCatching {
            if (!Geocoder.isPresent()) return null
            val locale = if (mode == WatermarkLocationMode.AUTO_EN) Locale.ENGLISH else Locale("vi", "VN")
            val geocoder = Geocoder(context, locale)
            val address = fetchFirstAddress(geocoder, lat, lng, timeoutMs) ?: return null

            val rawFull = extractFullGmsAddress(address)
            val full = stripPostalCodesFromFullAddress(
                full = rawFull,
                postalCode = address.postalCode,
                subThoroughfare = address.subThoroughfare
            )
            if (full.isBlank()) return null
            if (containsCjk(full)) {
                skipGmsForCjkUntilElapsed.set(elapsedRealtimeMsProvider() + METOK_SKIP_DURATION_MS)
                return null
            }

            // Reject CN ROM / Baidu / Metok transliterated unaccented Latin (e.g. "Ha Noi, Viet Nam") in AUTO_VI.
            // Restrict to Vietnam bounding box so overseas addresses without Vietnamese diacritics do not falsely
            // blacklist GMS for 10 minutes.
            if (mode == WatermarkLocationMode.AUTO_VI && isInVietnamBounds(lat, lng) && !hasVietnameseDiacritics(full)) {
                skipGmsForViUntilElapsed.set(elapsedRealtimeMsProvider() + METOK_SKIP_DURATION_MS)
                return null
            }

            val short = extractShortAddressFromFull(
                full = full,
                countryName = address.countryName,
                countryCode = address.countryCode,
                postalCode = address.postalCode,
                adminArea = address.adminArea,
                subAdminArea = address.subAdminArea,
                locality = address.locality,
                subLocality = address.subLocality,
                thoroughfare = address.thoroughfare,
                subThoroughfare = address.subThoroughfare,
                featureName = address.featureName
            ).ifBlank { full }

            if (containsCjk(short)) {
                skipGmsForCjkUntilElapsed.set(elapsedRealtimeMsProvider() + METOK_SKIP_DURATION_MS)
                return null
            }

            GmsAttempt(
                result = ResolvedWatermarkLocation(
                    shortAddress = short,
                    fullAddress = full,
                    dmsCoords = dms,
                    source = "GMS"
                ),
                isBrief = full.count { it == ',' } < 2
            )
        }.getOrNull()
    }

    private fun fetchFirstAddress(
        geocoder: Geocoder,
        lat: Double,
        lng: Double,
        timeoutMs: Long = GMS_TIMEOUT_MS
    ): Address? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val resolvedRef = AtomicReference<Address?>(null)
            val latch = CountDownLatch(1)
            geocoder.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) {
                    resolvedRef.set(addresses.firstOrNull())
                    latch.countDown()
                }

                override fun onError(errorMessage: String?) {
                    latch.countDown()
                }
            })
            val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            if (!completed) {
                recordGmsTimeout()
                return null
            }
            gmsConsecutiveTimeouts.set(0)
            return resolvedRef.get()
        }

        val future = locationExecutor.submit<Address?> {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
        }
        return try {
            val addr = future.get(timeoutMs, TimeUnit.MILLISECONDS)
            gmsConsecutiveTimeouts.set(0)
            addr
        } catch (_: TimeoutException) {
            future.cancel(true)
            recordGmsTimeout()
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractFullGmsAddress(address: Address): String {
        val line0 = address.getAddressLine(0)?.trim().orEmpty()
        if (line0.isNotBlank()) return line0

        val maxIdx = address.maxAddressLineIndex
        if (maxIdx >= 0) {
            val joined = (0..maxIdx)
                .mapNotNull { idx -> address.getAddressLine(idx)?.trim()?.takeIf { it.isNotBlank() } }
                .distinct()
                .joinToString(", ")
            if (joined.isNotBlank()) return joined
        }

        val street = listOfNotNull(
            address.subThoroughfare?.trim()?.takeIf { it.isNotBlank() },
            address.thoroughfare?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString(" ").trim().takeIf { it.isNotBlank() }
            ?: address.featureName?.trim()?.takeIf { it.isNotBlank() }

        return listOfNotNull(
            street,
            address.subLocality?.trim()?.takeIf { it.isNotBlank() },
            address.subAdminArea?.trim()?.takeIf { it.isNotBlank() },
            address.locality?.trim()?.takeIf { it.isNotBlank() },
            address.adminArea?.trim()?.takeIf { it.isNotBlank() },
            address.countryName?.trim()?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(", ")
    }

    private fun resolveViaArcGis(
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String,
        remainingBudgetMs: Long = BG_WAIT_TIMEOUT_MS
    ): GmsAttempt? {
        if (elapsedRealtimeMsProvider() < arcGisRateLimitedUntilElapsed.get()) {
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            val (connTimeout, readTimeoutMs) = computeHttpTimeouts(remainingBudgetMs)
            val latStr = String.format(Locale.US, "%.6f", lat)
            val lngStr = String.format(Locale.US, "%.6f", lng)
            val langCode = if (mode == WatermarkLocationMode.AUTO_EN) "en" else "vi"
            val url = URL(
                "https://geocode.arcgis.com/arcgis/rest/services/World/GeocodeServer/reverseGeocode" +
                    "?location=$lngStr,$latStr&langCode=$langCode" +
                    "&featureTypes=PointAddress,StreetAddress,StreetName,Locality&f=json"
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connTimeout
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code == 429) {
                arcGisRateLimitedUntilElapsed.set(elapsedRealtimeMsProvider() + PROVIDER_429_BACKOFF_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.isBlank()) return null

            val root = JSONObject(body)
            val addr = root.optJSONObject("address") ?: return null
            val street = addr.optNonBlank("Address")
            val neighborhood = addr.optNonBlank("Neighborhood")
            val district = addr.optNonBlank("District")
            val city = addr.optNonBlank("City")
            val region = addr.optNonBlank("Region")
            val postal = addr.optNonBlank("Postal")
            val countryName = addr.optNonBlank("CntryName")
            val countryCode = addr.optNonBlank("CountryCode")

            if (region == null && city == null) return null
            val isVietnam = countryCode.equals("VNM", ignoreCase = true) ||
                countryCode.equals("VN", ignoreCase = true) ||
                (!countryName.isNullOrBlank() && VIETNAM_COUNTRY_REGEX.matches(countryName))

            val fullParts = ArrayList<String>(5)
            fun addUnique(v: String?) {
                val clean = v?.trim().orEmpty()
                if (clean.isEmpty()) return
                if (fullParts.none { it.equals(clean, ignoreCase = true) }) {
                    fullParts.add(clean)
                }
            }

            if (isVietnam) {
                addUnique(street)
                // In 2025 Vietnam ArcGIS data, City holds the updated 2-tier ward/commune (e.g. "Như Quỳnh",
                // "Hoàn Kiếm", "Xuân Hương-Đà Lạt") while Region holds the province/municipality.
                // Skip Neighborhood when City is already distinct from Region to avoid duplicate/legacy prefixes.
                val hasDistinctCity = !city.isNullOrBlank() &&
                    (region == null || !normalizeVietnamProvinceName(city).equals(normalizeVietnamProvinceName(region), ignoreCase = true))
                if (hasDistinctCity) {
                    addUnique(city)
                } else {
                    addUnique(neighborhood)
                    addUnique(district)
                    addUnique(city)
                }
                addUnique(region)
                addUnique(countryName)
            } else {
                addUnique(street)
                addUnique(district)
                addUnique(city)
                addUnique(region)
                addUnique(countryName)
            }

            val rawFull = fullParts.joinToString(", ")
            val full = stripPostalCodesFromFullAddress(
                full = rawFull,
                postalCode = postal
            )
            if (full.isBlank() || containsCjk(full)) return null
            if (mode == WatermarkLocationMode.AUTO_VI && isVietnam && !hasVietnameseDiacritics(full)) {
                return null
            }

            val short = extractShortAddressFromFull(
                full = full,
                countryName = countryName,
                countryCode = if (isVietnam) "VN" else countryCode,
                postalCode = postal,
                adminArea = region,
                subAdminArea = district,
                locality = city,
                subLocality = neighborhood,
                thoroughfare = street
            ).ifBlank { full }

            if (containsCjk(short)) return null

            // On Vietnam points where ArcGIS lacks the ward (City == Region, e.g. HCMC Cathedral),
            // mark as brief so Nominatim/BigDataCloud can supply the ward name first.
            val missingVnWard = isVietnam && !short.contains(',')
            GmsAttempt(
                result = ResolvedWatermarkLocation(
                    shortAddress = short,
                    fullAddress = full,
                    dmsCoords = dms,
                    source = "ArcGIS"
                ),
                isBrief = missingVnWard || full.count { it == ',' } < 2
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun resolveViaBigDataCloud(
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String,
        remainingBudgetMs: Long = BG_WAIT_TIMEOUT_MS
    ): ResolvedWatermarkLocation? {
        if (elapsedRealtimeMsProvider() < bigDataCloudRateLimitedUntilElapsed.get()) {
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            val (connTimeout, readTimeoutMs) = computeHttpTimeouts(remainingBudgetMs)
            val latStr = String.format(Locale.US, "%.6f", lat)
            val lngStr = String.format(Locale.US, "%.6f", lng)
            val lang = if (mode == WatermarkLocationMode.AUTO_EN) "en" else "vi"
            val url = URL(
                "https://api.bigdatacloud.net/data/reverse-geocode-client" +
                    "?latitude=$latStr&longitude=$lngStr&localityLanguage=$lang"
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connTimeout
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code == 429) {
                bigDataCloudRateLimitedUntilElapsed.set(elapsedRealtimeMsProvider() + PROVIDER_429_BACKOFF_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.isBlank()) return null

            val json = JSONObject(body)
            val locality = json.optNonBlank("locality")
            val city = json.optNonBlank("city")
            val subdiv = json.optNonBlank("principalSubdivision")
            val country = json.optNonBlank("countryName")
            val countryCode = json.optNonBlank("countryCode")
            val isVietnam = countryCode.equals("VN", ignoreCase = true) ||
                (!country.isNullOrBlank() && VIETNAM_COUNTRY_REGEX.matches(country))

            val rawProvince = subdiv ?: city
            if (rawProvince.isNullOrBlank() && locality.isNullOrBlank()) return null

            val fullParts = ArrayList<String>(4)
            fun addUnique(v: String?) {
                val clean = v?.trim().orEmpty()
                if (clean.isEmpty()) return
                if (fullParts.none { it.equals(clean, ignoreCase = true) }) {
                    fullParts.add(clean)
                }
            }
            addUnique(locality)
            if (city != null && subdiv != null && !city.equals(subdiv, ignoreCase = true)) {
                addUnique(city)
            }
            addUnique(rawProvince)
            addUnique(country)

            val postcode = json.optNonBlank("postcode")
            val rawFull = fullParts.joinToString(", ")
            val full = stripPostalCodesFromFullAddress(
                full = rawFull,
                postalCode = postcode
            )
            if (full.isBlank() || containsCjk(full)) return null

            val province = rawProvince?.let { if (isVietnam) normalizeVietnamProvinceName(it) else it }
            val ward = locality?.takeIf { cand ->
                val normCand = if (isVietnam) normalizeVietnamProvinceName(cand) else cand
                province == null || (!cand.equals(province, ignoreCase = true) && !normCand.equals(province, ignoreCase = true))
            } ?: city?.takeIf { cand ->
                val normCand = if (isVietnam) normalizeVietnamProvinceName(cand) else cand
                province == null || (!cand.equals(province, ignoreCase = true) && !normCand.equals(province, ignoreCase = true))
            }
            val cleanWard = ward?.let { cleanSegmentPostalAndPlusCode(it, postcode) }?.takeIf { it.isNotEmpty() }
            val cleanProvince = province?.let { cleanSegmentPostalAndPlusCode(it, postcode) }?.takeIf { it.isNotEmpty() }
            val short = joinDistinctIgnoreCase(cleanWard, cleanProvince).ifBlank { full }
            if (containsCjk(short)) return null

            ResolvedWatermarkLocation(
                shortAddress = short,
                fullAddress = full,
                dmsCoords = dms,
                source = "BigDataCloud"
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun resolveViaNominatim(
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String,
        remainingBudgetMs: Long = BG_WAIT_TIMEOUT_MS
    ): ResolvedWatermarkLocation? {
        if (elapsedRealtimeMsProvider() < nominatimRateLimitedUntilElapsed.get()) {
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
            val (connTimeout, readTimeoutMs) = computeHttpTimeouts(remainingBudgetMs)
            val latStr = String.format(Locale.US, "%.6f", lat)
            val lngStr = String.format(Locale.US, "%.6f", lng)
            val acceptLang = if (mode == WatermarkLocationMode.AUTO_EN) {
                "en,en-US;q=0.9"
            } else {
                "vi,vi-VN;q=0.9"
            }
            val encodedLang = URLEncoder.encode(acceptLang, "UTF-8")
            val url = URL(
                "https://nominatim.openstreetmap.org/reverse" +
                    "?format=jsonv2&lat=$latStr&lon=$lngStr&accept-language=$encodedLang&zoom=18&addressdetails=1"
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connTimeout
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Language", acceptLang)
            }
            val code = conn.responseCode
            if (code == 429) {
                nominatimRateLimitedUntilElapsed.set(elapsedRealtimeMsProvider() + PROVIDER_429_BACKOFF_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.isBlank()) return null

            val json = JSONObject(body)
            val addrObj = json.optJSONObject("address")
            val postcode = addrObj?.optNonBlank("postcode")
            val houseNumber = addrObj?.optNonBlank("house_number")
            val full: String
            val short: String
            if (addrObj != null) {
                val country = addrObj.optNonBlank("country")
                val countryCode = addrObj.optNonBlank("country_code")
                val isVietnam = countryCode.equals("vn", ignoreCase = true) ||
                    (!country.isNullOrBlank() && VIETNAM_COUNTRY_REGEX.matches(country))
                // Guard against broken OSM Vietnam province boundaries (missing admin_level=4):
                // valid VN responses (including all 6 centrally-governed cities) always carry ISO3166-2-lvl4,
                // state, or province; responses lacking all 3 hallucinate neighboring city/village nodes
                // (e.g. "QL5, Đồng Tỉnh, Thuận Thành, Việt Nam").
                if (isVietnam) {
                    val hasValidAdmin4 = addrObj.optNonBlank("ISO3166-2-lvl4") != null ||
                        addrObj.optNonBlank("state") != null ||
                        addrObj.optNonBlank("province") != null
                    if (!hasValidAdmin4) return null
                }

                val road = addrObj.optNonBlank("road")
                    ?: addrObj.optNonBlank("pedestrian")
                    ?: addrObj.optNonBlank("residential")
                    ?: addrObj.optNonBlank("footway")
                    ?: addrObj.optNonBlank("path")
                    ?: addrObj.optNonBlank("neighbourhood")
                val streetPart = listOfNotNull(houseNumber, road)
                    .joinToString(" ")
                    .trim()
                    .takeIf { it.isNotBlank() }
                val ward = addrObj.optNonBlank("quarter")
                    ?: addrObj.optNonBlank("suburb")
                    ?: addrObj.optNonBlank("neighbourhood")
                    ?: addrObj.optNonBlank("village")
                    ?: addrObj.optNonBlank("hamlet")
                val district = addrObj.optNonBlank("city_district")
                    ?: addrObj.optNonBlank("county")
                    ?: addrObj.optNonBlank("town")
                    ?: addrObj.optNonBlank("suburb")
                val city = addrObj.optNonBlank("city")
                    ?: addrObj.optNonBlank("province")
                    ?: addrObj.optNonBlank("state")

                val rawFull = listOfNotNull(streetPart, ward, district, city, country)
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { json.optNonBlank("display_name").orEmpty() }
                full = stripPostalCodesFromFullAddress(
                    full = rawFull,
                    postalCode = postcode,
                    subThoroughfare = houseNumber
                )
                short = extractShortAddressFromNominatim(addrObj, full, road)
                    .ifBlank { full }
            } else {
                val rawFull = json.optNonBlank("display_name").orEmpty()
                full = stripPostalCodesFromFullAddress(
                    full = rawFull,
                    postalCode = postcode,
                    subThoroughfare = houseNumber
                )
                short = extractShortAddressFromFull(full = full).ifBlank { full }
            }

            if (full.isBlank() || containsCjk(full) || containsCjk(short)) return null
            ResolvedWatermarkLocation(
                shortAddress = short,
                fullAddress = full,
                dmsCoords = dms,
                source = "Nominatim"
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun wrapLocationToTwoLines(address: String, maxSingleLineChars: Int = 30): String {
        val rawTrimmed = address.trim()
        if (rawTrimmed.isEmpty()) return ""
        if (rawTrimmed.contains('\n')) {
            return rawTrimmed.split('\n')
                .map { it.trim().replace(Regex("\\s+"), " ") }
                .filter { it.isNotEmpty() }
                .take(2)
                .joinToString("\n")
        }

        val clean = rawTrimmed.replace(Regex("\\s+"), " ")
        if (clean.length <= maxSingleLineChars) return clean

        val parts = clean.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) {
            // No commas: split at the space closest to the midpoint
            val mid = clean.length / 2
            val beforeMid = clean.lastIndexOf(' ', mid).takeIf { it > 8 }
            val afterMid = clean.indexOf(' ', mid).takeIf { it > 0 }
            val splitIdx = when {
                beforeMid != null && afterMid != null ->
                    if (mid - beforeMid <= afterMid - mid) beforeMid else afterMid
                else -> beforeMid ?: afterMid ?: return clean
            }
            return clean.substring(0, splitIdx).trim() + "\n" + clean.substring(splitIdx + 1).trim()
        }

        // Balance line lengths across comma-separated segments
        var bestSplit = 1
        var bestDiff = Int.MAX_VALUE
        for (i in 1 until parts.size) {
            val line1 = parts.subList(0, i).joinToString(", ") + ","
            val line2 = parts.subList(i, parts.size).joinToString(", ")
            val diff = abs(line1.length - line2.length)
            if (diff < bestDiff) {
                bestDiff = diff
                bestSplit = i
            }
        }
        val firstLine = parts.subList(0, bestSplit).joinToString(", ") + ","
        val secondLine = parts.subList(bestSplit, parts.size).joinToString(", ")
        return "$firstLine\n$secondLine"
    }

    internal fun normalizeVietnamProvinceName(raw: String): String {
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        if (trimmed.isEmpty()) return ""
        if (VN_HCMC_PROVINCE_REGEX.matches(trimmed)) {
            return "Tp. Hồ Chí Minh"
        }
        return trimmed.replaceFirst(VN_PROVINCE_PREFIX_REGEX, "").trim().ifBlank { trimmed }
    }

    internal fun extractShortAddressFromFull(
        full: String,
        countryName: String? = null,
        countryCode: String? = null,
        postalCode: String? = null,
        adminArea: String? = null,
        subAdminArea: String? = null,
        locality: String? = null,
        subLocality: String? = null,
        thoroughfare: String? = null,
        subThoroughfare: String? = null,
        featureName: String? = null
    ): String {
        val rawTrimmed = full.trim()
        if (rawTrimmed.isEmpty()) return ""

        val isVietnam = isVietnamCountry(countryName, countryCode, rawTrimmed)
        val rawParts = rawTrimmed.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        if (rawParts.isEmpty()) return rawTrimmed

        // 1. Drop trailing country / standalone postal segments
        while (rawParts.size > 1) {
            val tail = rawParts.last()
            val tailNoPostal = cleanSegmentPostalAndPlusCode(tail, postalCode)
            val isCountryTail = (!countryName.isNullOrBlank() &&
                (tail.equals(countryName.trim(), ignoreCase = true) ||
                    tailNoPostal.equals(countryName.trim(), ignoreCase = true))) ||
                VIETNAM_COUNTRY_REGEX.matches(tailNoPostal)
            if (isCountryTail || tailNoPostal.isEmpty()) {
                rawParts.removeAt(rawParts.lastIndex)
            } else {
                break
            }
        }

        // 2. Clean Plus Codes & postal codes from remaining segments and collapse adjacent duplicates
        val segments = ArrayList<String>(rawParts.size)
        for ((idx, part) in rawParts.withIndex()) {
            val cleaned = cleanSegmentPostalAndPlusCode(
                raw = part,
                postalCode = postalCode,
                isFirstSegment = idx == 0,
                subThoroughfare = subThoroughfare
            )
            if (cleaned.isEmpty()) continue
            if (segments.isEmpty() || !segments.last().equals(cleaned, ignoreCase = true)) {
                segments.add(cleaned)
            }
        }
        if (segments.isEmpty()) return rawTrimmed

        val adminHints = listOfNotNull(adminArea, subAdminArea, locality, subLocality)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        // 3. Identify province / top-level administrative segment (rightmost non-street segment)
        val provinceIdx = segments.indices.reversed().firstOrNull { idx ->
            val seg = segments[idx]
            !STREET_OR_HIGHWAY_REGEX.containsMatchIn(seg)
        } ?: segments.lastIndex
        val rawProvince = segments[provinceIdx]
        val province = if (isVietnam) normalizeVietnamProvinceName(rawProvince) else rawProvince

        fun isSameAsProvince(candidate: String): Boolean {
            val normCand = if (isVietnam) normalizeVietnamProvinceName(candidate) else candidate
            return candidate.equals(rawProvince, ignoreCase = true) ||
                candidate.equals(province, ignoreCase = true) ||
                normCand.equals(province, ignoreCase = true)
        }

        // 4. Filter clean administrative candidates before province
        val beforeProvince = segments.subList(0, provinceIdx)
        val tfTrimmed = thoroughfare?.trim().orEmpty()
        val adminCandidates = beforeProvince.filterIndexed { idx, seg ->
            if (isSameAsProvince(seg)) return@filterIndexed false
            // If an earlier segment was already the numbered street containing thoroughfare
            // (e.g. "10 Hàng Bông, Hàng Bông, Hà Nội"), the bare segment after it is the ward.
            val precededBySameStreet = tfTrimmed.isNotEmpty() &&
                seg.equals(tfTrimmed, ignoreCase = true) &&
                beforeProvince.subList(0, idx).any { prev ->
                    STREET_OR_HIGHWAY_REGEX.containsMatchIn(prev) &&
                        prev.contains(tfTrimmed, ignoreCase = true)
                }
            if (precededBySameStreet) return@filterIndexed true
            !isStreetOrPoiSegment(seg, thoroughfare, subThoroughfare, featureName, adminHints)
        }

        var ward: String? = null
        if (adminCandidates.isNotEmpty()) {
            if (isVietnam) {
                val rightmost = adminCandidates.last()
                val explicitWard = adminCandidates.lastOrNull { EXPLICIT_WARD_PREFIX_REGEX.containsMatchIn(it) }
                ward = when {
                    explicitWard != null -> explicitWard
                    EXPLICIT_OLD_DISTRICT_PREFIX_REGEX.containsMatchIn(rightmost) && adminCandidates.size >= 2 ->
                        adminCandidates.dropLast(1).lastOrNull {
                            !EXPLICIT_OLD_DISTRICT_PREFIX_REGEX.containsMatchIn(it)
                        } ?: rightmost
                    else -> rightmost
                }
            } else {
                ward = adminCandidates.last()
            }
        }

        // 5. Structured fallback if full had no ward (e.g. "XX5W+WQ4, Hưng Yên, Việt Nam")
        if (ward == null) {
            val structuredCandidates = if (isVietnam) {
                listOfNotNull(subLocality, locality, subAdminArea)
            } else {
                listOfNotNull(locality, subAdminArea, subLocality)
            }
            for (rawCand in structuredCandidates) {
                val cand = cleanSegmentPostalAndPlusCode(rawCand, postalCode)
                if (cand.isEmpty() || containsCjk(cand)) continue
                if (!countryName.isNullOrBlank() && cand.equals(countryName.trim(), ignoreCase = true)) continue
                if (VIETNAM_COUNTRY_REGEX.matches(cand)) continue
                if (isSameAsProvince(cand)) continue
                if (STREET_OR_HIGHWAY_REGEX.containsMatchIn(cand)) continue
                if (HAMLET_OR_SUBWARD_PREFIX_REGEX.containsMatchIn(cand)) continue
                if (!thoroughfare.isNullOrBlank() && cand.equals(thoroughfare.trim(), ignoreCase = true)) continue
                if (isVietnam && EXPLICIT_OLD_DISTRICT_PREFIX_REGEX.containsMatchIn(cand)) continue
                ward = cand
                break
            }
        }

        // 6. Keep "Phố ..." / "P. ..." segment if it was the only locality before province (e.g. "Phố Hàng Bông, Hà Nội")
        if (ward == null && isVietnam) {
            ward = beforeProvince.lastOrNull { seg ->
                !isSameAsProvince(seg) &&
                    EXPLICIT_PHO_PREFIX_REGEX.containsMatchIn(seg) &&
                    !STREET_OR_HIGHWAY_REGEX.containsMatchIn(seg) &&
                    !HAMLET_OR_SUBWARD_PREFIX_REGEX.containsMatchIn(seg)
            }
        }

        // 7. International city-only fallback: pair city with adminArea when distinct (e.g. "Wetzlar, Hesse")
        if (ward == null && !isVietnam) {
            val admin = adminArea?.trim()?.let { cleanSegmentPostalAndPlusCode(it, postalCode) }.orEmpty()
            if (admin.isNotEmpty() && !containsCjk(admin) && !isSameAsProvince(admin)) {
                return "$province, $admin"
            }
        }

        return joinDistinctIgnoreCase(ward, province).ifBlank { rawTrimmed }
    }

    internal fun extractShortAddressFromNominatim(
        addrObj: JSONObject,
        full: String,
        road: String? = null
    ): String {
        val country = addrObj.optNonBlank("country")
        val countryCode = addrObj.optNonBlank("country_code")
        val postalCode = addrObj.optNonBlank("postcode")
        val isVietnam = isVietnamCountry(country, countryCode, full)

        if (!isVietnam) {
            return extractShortAddressFromFull(
                full = full,
                countryName = country,
                countryCode = countryCode,
                postalCode = postalCode,
                adminArea = addrObj.optNonBlank("state") ?: addrObj.optNonBlank("province"),
                subAdminArea = addrObj.optNonBlank("city_district") ?: addrObj.optNonBlank("county"),
                locality = addrObj.optNonBlank("city") ?: addrObj.optNonBlank("town"),
                subLocality = addrObj.optNonBlank("suburb") ?: addrObj.optNonBlank("quarter"),
                thoroughfare = road,
                subThoroughfare = addrObj.optNonBlank("house_number")
            )
        }

        val rawProvince = listOfNotNull(
            addrObj.optNonBlank("province"),
            addrObj.optNonBlank("state"),
            addrObj.optNonBlank("city")
        ).firstOrNull { cand ->
            (country == null || !cand.equals(country, ignoreCase = true)) &&
                !VIETNAM_COUNTRY_REGEX.matches(cand)
        }

        val province = rawProvince?.let { normalizeVietnamProvinceName(it) }
        if (province.isNullOrBlank()) {
            return extractShortAddressFromFull(
                full = full,
                countryName = country,
                countryCode = countryCode,
                postalCode = postalCode,
                thoroughfare = road,
                subThoroughfare = addrObj.optNonBlank("house_number")
            )
        }

        fun isSameAsProvince(candidate: String): Boolean {
            val norm = normalizeVietnamProvinceName(candidate)
            return candidate.equals(rawProvince, ignoreCase = true) ||
                candidate.equals(province, ignoreCase = true) ||
                norm.equals(province, ignoreCase = true)
        }

        val wardKeys = listOf("suburb", "village", "town", "municipality", "quarter", "city_district")
        val wardCandidates = wardKeys.mapNotNull { key ->
            addrObj.optNonBlank(key)?.let { cleanSegmentPostalAndPlusCode(it, postalCode) }
                ?.takeIf { it.isNotEmpty() && !containsCjk(it) }
        }.filter { cand ->
            !isSameAsProvince(cand) &&
                !HAMLET_OR_SUBWARD_PREFIX_REGEX.containsMatchIn(cand) &&
                !STREET_OR_HIGHWAY_REGEX.containsMatchIn(cand) &&
                (road == null || !cand.equals(road, ignoreCase = true))
        }

        val ward = wardCandidates.firstOrNull { EXPLICIT_WARD_PREFIX_REGEX.containsMatchIn(it) }
            ?: wardCandidates.firstOrNull { !EXPLICIT_OLD_DISTRICT_PREFIX_REGEX.containsMatchIn(it) }
            ?: run {
                val fromFull = extractShortAddressFromFull(
                    full = full,
                    countryName = country,
                    countryCode = countryCode,
                    postalCode = postalCode,
                    adminArea = rawProvince,
                    thoroughfare = road,
                    subThoroughfare = addrObj.optNonBlank("house_number")
                )
                val parts = fromFull.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size >= 2 && !isSameAsProvince(parts.first())) parts.first() else null
            }
            ?: addrObj.optNonBlank("county")
                ?.let { cleanSegmentPostalAndPlusCode(it, postalCode) }
                ?.takeIf { it.isNotEmpty() && !containsCjk(it) && !isSameAsProvince(it) }

        return joinDistinctIgnoreCase(ward, province).ifBlank { full }
    }

    private fun isVietnamCountry(countryName: String?, countryCode: String?, full: String): Boolean {
        if (countryCode.equals("VN", ignoreCase = true)) return true
        if (!countryName.isNullOrBlank() && VIETNAM_COUNTRY_REGEX.matches(countryName.trim())) return true
        val lastNonPostal = full.split(',', '，')
            .map { stripPostalCodeFromSegment(it) }
            .lastOrNull { it.isNotEmpty() }
            .orEmpty()
        return VIETNAM_COUNTRY_REGEX.matches(lastNonPostal)
    }

    private fun isPurePostalSegment(seg: String, allow4Digit: Boolean): Boolean {
        if (seg.isEmpty()) return true
        val unwrapped = if (seg.startsWith("(") && seg.endsWith(")") && seg.length > 2) {
            seg.substring(1, seg.length - 1).trim()
        } else {
            seg
        }
        return PURE_POSTAL_STRICT_REGEX.matches(unwrapped) ||
            (allow4Digit && PURE_4_DIGIT_POSTAL_REGEX.matches(unwrapped))
    }

    private fun stripPostalCodeFromSegment(
        raw: String,
        postalCode: String? = null,
        isFirstSegment: Boolean = false,
        subThoroughfare: String? = null
    ): String {
        var s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return ""

        val pc = postalCode?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        if (pc.length >= 4) {
            if (s.equals(pc, ignoreCase = true) || s.equals("($pc)", ignoreCase = true)) return ""
            val escapedPc = Regex.escape(pc)
            s = s.replaceFirst(
                Regex("(?:\\s*[-–—]\\s*|\\s+)(?:\\($escapedPc\\)|$escapedPc)$", RegexOption.IGNORE_CASE),
                ""
            ).trim()
            if (s.isEmpty() || s.equals(pc, ignoreCase = true) || s.equals("($pc)", ignoreCase = true)) {
                return ""
            }
            val stf = subThoroughfare?.trim().orEmpty()
            val allowLeadingPc = !isFirstSegment || stf.isEmpty() || !stf.equals(pc, ignoreCase = true)
            if (allowLeadingPc) {
                val leadingPcRegex = if (isFirstSegment) {
                    Regex("^(?:\\($escapedPc\\)\\s*|$escapedPc\\s+)", RegexOption.IGNORE_CASE)
                } else {
                    Regex("^(?:\\($escapedPc\\)\\s*|$escapedPc(?:\\s*[-–—]\\s*|\\s+))", RegexOption.IGNORE_CASE)
                }
                s = s.replaceFirst(leadingPcRegex, "").trim()
            }
            if (s.isEmpty()) return ""
        }

        s = s.replaceFirst(LEADING_JP_POSTAL_REGEX, "").trim()
        if (isPurePostalSegment(s, allow4Digit = !isFirstSegment)) return ""

        s = s.replaceFirst(TRAILING_POSTAL_REGEX, "").trim()
        if (!isFirstSegment) {
            s = s.replaceFirst(LEADING_ADMIN_POSTAL_REGEX, "").trim()
        }
        if (isPurePostalSegment(s, allow4Digit = !isFirstSegment)) return ""

        return s
    }

    internal fun stripPostalCodesFromFullAddress(
        full: String,
        postalCode: String? = null,
        subThoroughfare: String? = null
    ): String {
        val rawTrimmed = full.trim()
        if (rawTrimmed.isEmpty()) return ""

        val rawParts = rawTrimmed.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }
        if (rawParts.isEmpty()) return ""

        val cleanedParts = ArrayList<String>(rawParts.size)
        for ((idx, part) in rawParts.withIndex()) {
            val cleaned = stripPostalCodeFromSegment(
                raw = part,
                postalCode = postalCode,
                isFirstSegment = idx == 0,
                subThoroughfare = subThoroughfare
            )
            if (cleaned.isEmpty()) continue
            if (cleanedParts.isEmpty() || !cleanedParts.last().equals(cleaned, ignoreCase = true)) {
                cleanedParts.add(cleaned)
            }
        }
        return cleanedParts.joinToString(", ")
    }

    private fun cleanSegmentPostalAndPlusCode(
        raw: String,
        postalCode: String?,
        isFirstSegment: Boolean = false,
        subThoroughfare: String? = null
    ): String {
        var s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty() || PLUS_CODE_ONLY_REGEX.matches(s)) return ""
        s = s.replaceFirst(LEADING_PLUS_CODE_REGEX, "").trim()
        if (s.isEmpty() || PLUS_CODE_ONLY_REGEX.matches(s)) return ""

        s = stripPostalCodeFromSegment(
            raw = s,
            postalCode = postalCode,
            isFirstSegment = isFirstSegment,
            subThoroughfare = subThoroughfare
        )
        if (s.isEmpty() || PLUS_CODE_ONLY_REGEX.matches(s)) {
            return ""
        }
        return s
    }

    private fun isStreetOrPoiSegment(
        seg: String,
        thoroughfare: String?,
        subThoroughfare: String?,
        featureName: String?,
        adminHints: Set<String>
    ): Boolean {
        if (STREET_OR_HIGHWAY_REGEX.containsMatchIn(seg)) return true
        if (HAMLET_OR_SUBWARD_PREFIX_REGEX.containsMatchIn(seg)) return true

        val isKnownAdmin = adminHints.any { it.equals(seg, ignoreCase = true) }
        val tf = thoroughfare?.trim().orEmpty()
        if (tf.isNotEmpty() && !isKnownAdmin) {
            if (seg.equals(tf, ignoreCase = true)) return true
            val stf = subThoroughfare?.trim().orEmpty()
            if (stf.isNotEmpty() &&
                (seg.equals("$stf $tf", ignoreCase = true) || seg.equals("$tf $stf", ignoreCase = true))
            ) {
                return true
            }
            if (tf.length >= 4 &&
                seg.any { it.isDigit() } &&
                seg.contains(tf, ignoreCase = true) &&
                !EXPLICIT_WARD_PREFIX_REGEX.containsMatchIn(seg)
            ) {
                return true
            }
        }

        val fn = featureName?.trim().orEmpty()
        if (fn.isNotEmpty() && seg.equals(fn, ignoreCase = true) && !isKnownAdmin) {
            return true
        }
        return false
    }

    private fun joinDistinctIgnoreCase(first: String?, second: String?): String {
        val parts = ArrayList<String>(2)
        for (raw in listOf(first, second)) {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) continue
            if (parts.none { it.equals(clean, ignoreCase = true) }) {
                parts.add(clean)
            }
        }
        return parts.joinToString(", ")
    }

    private fun JSONObject.optNonBlank(key: String): String? =
        optString(key, "").trim().takeIf { it.isNotBlank() }
}
