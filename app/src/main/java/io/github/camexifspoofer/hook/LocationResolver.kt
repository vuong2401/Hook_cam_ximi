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
import java.util.concurrent.atomic.AtomicBoolean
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
 * Zero-blocking 3-tier international watermark location resolver:
 * 0. Spatial RAM Cache (LRU 16, TTL 30m, 50m FULL / 250m SHORT) + Persistent Disk Cache (24h, max 10)
 * 1. Google Maps via android.location.Geocoder (explicit vi_VN / en locale; auto-bypasses CN Metok)
 * 2. OpenStreetMap Nominatim reverse geocoding (zoom=18 & strict accept-language)
 * 3. Offline DMS coordinates fallback (guarantees zero UI freeze and zero CJK leakage)
 *
 * Security rule: Never log raw lat/lng, URLs with coordinates, or real street addresses.
 */
object LocationResolver {
    private const val TAG = "CamExifSpoofer"
    private const val CACHE_FILE_NAME = "camexif_location_cache.json"
    private const val MAX_DISK_CACHE_BYTES = 262_144L

    private const val MAX_RAM_ENTRIES = 16
    private const val MAX_DISK_ENTRIES = 10
    private const val RAM_TTL_MS = 30 * 60_000L
    private const val DISK_TTL_MS = 24 * 60 * 60_000L

    private const val HIT_RADIUS_FULL_M = 50.0
    private const val HIT_RADIUS_SHORT_M = 250.0
    private const val FALLBACK_RADIUS_FULL_M = 250.0
    private const val FALLBACK_RADIUS_SHORT_M = 1500.0
    private const val FLIGHT_STEP_FULL_M = 50.0
    private const val FLIGHT_STEP_SHORT_M = 200.0

    private const val BG_WAIT_TIMEOUT_MS = 1500L
    private const val GMS_TIMEOUT_MS = 650L
    private const val NOMINATIM_CONNECT_TIMEOUT_MS = 1000
    private const val NOMINATIM_READ_TIMEOUT_MS = 1200
    private const val METOK_SKIP_DURATION_MS = 10 * 60_000L
    private const val NEGATIVE_RETRY_BACKOFF_MS = 5_000L
    private const val NOMINATIM_429_BACKOFF_MS = 10_000L

    private const val OUTDOOR_ACCURACY_THRESHOLD_M = 35f
    private const val OUTDOOR_COOLDOWN_MS = 4_000L
    private const val INDOOR_COOLDOWN_MS = 12_000L
    private const val INDOOR_MIN_DIST_FULL_M = 150.0
    private const val INDOOR_MIN_DIST_SHORT_M = 250.0

    private const val USER_AGENT = "CamExifSpoofer/2.0 (https://github.com/vuong2401/Hook_cam_ximi)"

    private val CJK_REGEX = Regex("[\\u4E00-\\u9FFF\\u3400-\\u4DBF]")
    private val VI_DIACRITIC_REGEX = Regex(
        "[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ" +
            "ÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]"
    )
    private val DMS_FULL_REGEX = Regex(
        """(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([NS])[\s,;]+(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([EW])"""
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

    private data class PassiveTriggerState(
        val lat: Double,
        val lng: Double,
        val lang: String,
        val detail: WatermarkLocationDetail,
        val elapsedMs: Long
    )

    private val cacheLock = Any()
    private val spatialCache = LinkedHashMap<String, SpatialCacheEntry>(32, 0.75f, true)
    private val inFlightRequests = ConcurrentHashMap<String, CompletableFuture<ResolvedWatermarkLocation?>>()
    private val negativeBackoffUntil = ConcurrentHashMap<String, Long>()

    private val appContextRef = AtomicReference<Context?>(null)
    private val appCacheDirRef = AtomicReference<File?>(null)
    private val diskLoadStarted = AtomicBoolean(false)
    private val diskLoadFuture = AtomicReference<CompletableFuture<Unit>?>(null)
    private val diskFlushPending = AtomicBoolean(false)
    private val diskWriteLock = Any()
    @Volatile
    private var lastSavedJsonPayload: String = ""

    private val isCameraForeground = AtomicBoolean(false)
    private val passiveTriggerLock = Any()
    private var lastPassiveTrigger: PassiveTriggerState? = null

    private val skipGmsForCjkUntilElapsed = AtomicLong(0L)
    private val skipGmsForViUntilElapsed = AtomicLong(0L)
    private val nominatimRateLimitedUntilElapsed = AtomicLong(0L)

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

            val hit = findBestSpatialEntry(
                lat = lat,
                lng = lng,
                lang = lang,
                detail = detail,
                maxRadiusMeters = hitRadiusMeters(detail),
                allowDiskStale = false
            )
            if (hit != null) return@execute

            synchronized(passiveTriggerLock) {
                lastPassiveTrigger = PassiveTriggerState(
                    lat = lat,
                    lng = lng,
                    lang = lang,
                    detail = detail,
                    elapsedMs = SystemClock.elapsedRealtime()
                )
            }
            val dms = formatDms(lat, lng)
            startOrJoinSingleFlight(
                context = ctx,
                lat = lat,
                lng = lng,
                mode = mode,
                detail = detail,
                dms = dms,
                requireForeground = true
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
        if (requireForeground && !isCameraForeground.get()) return
        if (mode != WatermarkLocationMode.AUTO_VI && mode != WatermarkLocationMode.AUTO_EN) return
        if (!isValidCoordinate(lat, lng)) return

        rememberContext(context)
        initDiskCacheAsync(context)

        val lang = langForMode(mode)
        val hit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadiusMeters(detail),
            allowDiskStale = false
        )
        if (hit != null) return

        startOrJoinSingleFlight(
            context = appContextRef.get() ?: context,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            dms = formatDms(lat, lng),
            requireForeground = requireForeground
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
        val existingHit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadiusMeters(detail),
            allowDiskStale = false
        )
        if (existingHit != null) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val isGoodGps = location.hasAccuracy() && location.accuracy <= OUTDOOR_ACCURACY_THRESHOLD_M
        val minDist = when {
            detail == WatermarkLocationDetail.SHORT -> INDOOR_MIN_DIST_SHORT_M
            isGoodGps -> HIT_RADIUS_FULL_M
            else -> INDOOR_MIN_DIST_FULL_M
        }
        val minCooldown = if (isGoodGps) OUTDOOR_COOLDOWN_MS else INDOOR_COOLDOWN_MS

        synchronized(passiveTriggerLock) {
            val prev = lastPassiveTrigger
            if (prev != null && prev.lang == lang && prev.detail == detail) {
                val elapsed = nowElapsed - prev.elapsedMs
                if (elapsed in 0L until minCooldown) return
                val dist = approxDistanceMeters(lat, lng, prev.lat, prev.lng)
                if (dist < minDist) return
            }
            lastPassiveTrigger = PassiveTriggerState(lat, lng, lang, detail, nowElapsed)
        }

        prewarmAsync(
            context = appContextRef.get() ?: context,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            requireForeground = true
        )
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
        val mainLooper = Looper.getMainLooper()
        val isMainThread = mainLooper != null && Looper.myLooper() == mainLooper
        if (!isMainThread) {
            waitForDiskCacheLoadBriefly()
        }

        // Branch 1: Instant Spatial RAM / Disk Cache lookup (< 0.1ms), zero network & zero Metok
        val hit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = hitRadiusMeters(detail),
            allowDiskStale = true
        )
        if (hit != null) {
            if (hit.needsBackgroundRefresh && isCameraForeground.get()) {
                prewarmAsync(
                    context = appContextRef.get() ?: context,
                    lat = lat,
                    lng = lng,
                    mode = mode,
                    detail = detail,
                    requireForeground = true
                )
            }
            return hit.entry.result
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
                requireForeground = false
            )
            return findFallbackOrDms(lat, lng, lang, detail, dms)
        }

        // Branch 2b: Background thread -> join/start Single-Flight with bounded 1500ms wait
        val flightKey = buildFlightKey(lat, lng, lang, detail)
        val nowElapsed = SystemClock.elapsedRealtime()
        val backoffUntil = negativeBackoffUntil[flightKey] ?: 0L
        if (nowElapsed < backoffUntil && !inFlightRequests.containsKey(flightKey)) {
            return findFallbackOrDms(lat, lng, lang, detail, dms)
        }

        val future = startOrJoinSingleFlight(
            context = effectiveCtx,
            lat = lat,
            lng = lng,
            mode = mode,
            detail = detail,
            dms = dms,
            requireForeground = false
        )
        val resolved = runCatching { future.get(BG_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
        if (resolved != null) {
            return resolved
        }

        return findFallbackOrDms(lat, lng, lang, detail, dms)
    }

    private fun startOrJoinSingleFlight(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        dms: String,
        requireForeground: Boolean
    ): CompletableFuture<ResolvedWatermarkLocation?> {
        val lang = langForMode(mode)
        val flightKey = buildFlightKey(lat, lng, lang, detail)
        inFlightRequests[flightKey]?.let { return it }

        val nowElapsed = SystemClock.elapsedRealtime()
        val backoffUntil = negativeBackoffUntil[flightKey] ?: 0L
        if (nowElapsed < backoffUntil) {
            return CompletableFuture.completedFuture(null)
        }

        val created = CompletableFuture<ResolvedWatermarkLocation?>()
        val existing = inFlightRequests.putIfAbsent(flightKey, created)
        if (existing != null) return existing

        locationExecutor.execute {
            try {
                if (requireForeground && !isCameraForeground.get()) {
                    created.complete(null)
                    return@execute
                }

                // Re-check cache in case a neighboring bucket resolved milliseconds earlier
                val freshHit = findBestSpatialEntry(
                    lat = lat,
                    lng = lng,
                    lang = lang,
                    detail = detail,
                    maxRadiusMeters = hitRadiusMeters(detail),
                    allowDiskStale = false
                )
                if (freshHit != null) {
                    created.complete(freshHit.entry.result)
                    return@execute
                }

                val effectiveCtx = appContextRef.get() ?: context
                val resolved = fetchFromNetworkTiers(effectiveCtx, lat, lng, mode, detail, dms)
                if (resolved != null) {
                    negativeBackoffUntil.remove(flightKey)
                    putSpatialEntry(lat, lng, lang, detail, resolved)
                    logResolved(mode, detail, resolved)
                } else {
                    negativeBackoffUntil[flightKey] = SystemClock.elapsedRealtime() + NEGATIVE_RETRY_BACKOFF_MS
                }
                created.complete(resolved)
            } catch (_: Throwable) {
                negativeBackoffUntil[flightKey] = SystemClock.elapsedRealtime() + NEGATIVE_RETRY_BACKOFF_MS
                created.complete(null)
            } finally {
                inFlightRequests.remove(flightKey, created)
            }
        }
        return created
    }

    private fun fetchFromNetworkTiers(
        context: Context?,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        dms: String
    ): ResolvedWatermarkLocation? {
        // Tier 1: Google Maps via android.location.Geocoder (auto-skipped for cooldown when CN Metok detected)
        if (context != null && shouldTryGmsGeocoder(mode)) {
            resolveViaGmsGeocoder(context, lat, lng, mode, detail, dms)?.let { return it }
        }

        // Tier 2: OpenStreetMap Nominatim international fallback
        return resolveViaNominatim(lat, lng, mode, dms)
    }

    private fun shouldTryGmsGeocoder(mode: WatermarkLocationMode): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < skipGmsForCjkUntilElapsed.get()) return false
        if (mode == WatermarkLocationMode.AUTO_VI && now < skipGmsForViUntilElapsed.get()) return false
        return true
    }

    private fun findFallbackOrDms(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        dms: String
    ): ResolvedWatermarkLocation {
        val fallbackHit = findBestSpatialEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            maxRadiusMeters = fallbackRadiusMeters(detail),
            allowDiskStale = true
        )
        return fallbackHit?.entry?.result ?: ResolvedWatermarkLocation(dms, dms, dms, "DMS")
    }

    private fun pickBestLastKnownLocation(context: Context): Location? {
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
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
            if (loc != null && isValidCoordinate(loc.latitude, loc.longitude)) {
                return loc
            }
        }
        return null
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

    private fun hitRadiusMeters(detail: WatermarkLocationDetail): Double =
        if (detail == WatermarkLocationDetail.SHORT) HIT_RADIUS_SHORT_M else HIT_RADIUS_FULL_M

    private fun fallbackRadiusMeters(detail: WatermarkLocationDetail): Double =
        if (detail == WatermarkLocationDetail.SHORT) FALLBACK_RADIUS_SHORT_M else FALLBACK_RADIUS_FULL_M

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

    private fun approxDistanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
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
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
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

                val needsRefresh = entry.fromDisk && (nowWall - entry.savedWallMs) > RAM_TTL_MS
                if (!allowDiskStale && needsRefresh) continue

                val dist = approxDistanceMeters(lat, lng, entry.lat, entry.lng)
                if (dist <= maxRadiusMeters && dist < bestDist) {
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

    private fun putSpatialEntry(
        lat: Double,
        lng: Double,
        lang: String,
        detail: WatermarkLocationDetail,
        result: ResolvedWatermarkLocation
    ) {
        if (result.source == "DMS") return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val key = buildCacheEntryKey(lat, lng, lang, detail)
        val entry = SpatialCacheEntry(
            lat = lat,
            lng = lng,
            lang = lang,
            detail = detail,
            result = result,
            savedWallMs = nowWall,
            savedElapsedMs = nowElapsed,
            fromDisk = false
        )
        synchronized(cacheLock) {
            spatialCache[key] = entry
            while (spatialCache.size > MAX_RAM_ENTRIES) {
                val eldestKey = spatialCache.entries.iterator().next().key
                spatialCache.remove(eldestKey)
            }
        }
        scheduleDiskCacheSave()
    }

    private fun loadDiskCacheInternal(dir: File) {
        val file = File(dir, CACHE_FILE_NAME)
        if (!file.exists() || !file.isFile) return
        val len = file.length()
        if (len <= 0L || len > MAX_DISK_CACHE_BYTES) return

        val raw = file.readText(Charsets.UTF_8)
        if (raw.isBlank()) return
        val root = JSONObject(raw)
        val arr = root.optJSONArray("entries") ?: return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()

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
            val shortAddr = obj.optString("short", "").trim()
            val fullAddr = obj.optString("full", "").trim()
            val dms = obj.optString("dms", "").trim().ifEmpty { formatDms(lat, lng) }
            val source = obj.optString("source", "").trim()
            if (shortAddr.isEmpty() || fullAddr.isEmpty() || (source != "GMS" && source != "Nominatim")) continue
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
            for ((key, entry) in parsed) {
                if (!spatialCache.containsKey(key)) {
                    spatialCache[key] = entry
                }
            }
            while (spatialCache.size > MAX_RAM_ENTRIES) {
                val eldestKey = spatialCache.entries.iterator().next().key
                spatialCache.remove(eldestKey)
            }
        }
    }

    private fun scheduleDiskCacheSave() {
        val dir = appCacheDirRef.get() ?: return
        if (!diskFlushPending.compareAndSet(false, true)) return

        locationExecutor.execute {
            synchronized(diskWriteLock) {
                diskFlushPending.set(false)
                runCatching {
                    val nowWall = System.currentTimeMillis()
                    val nowElapsed = SystemClock.elapsedRealtime()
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
                        put("v", 1)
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
        detail: WatermarkLocationDetail,
        dms: String
    ): ResolvedWatermarkLocation? {
        return runCatching {
            if (!Geocoder.isPresent()) return null
            val locale = if (mode == WatermarkLocationMode.AUTO_EN) Locale.ENGLISH else Locale("vi", "VN")
            val geocoder = Geocoder(context, locale)
            val address = fetchFirstAddress(geocoder, lat, lng) ?: return null

            val full = extractFullGmsAddress(address)
            if (full.isBlank()) return null
            if (containsCjk(full)) {
                skipGmsForCjkUntilElapsed.set(SystemClock.elapsedRealtime() + METOK_SKIP_DURATION_MS)
                return null
            }

            val ward = address.subLocality?.trim()?.takeIf { it.isNotBlank() }
            val district = address.subAdminArea?.trim()?.takeIf { it.isNotBlank() }
                ?: address.locality?.trim()?.takeIf { it.isNotBlank() }
                ?: ward
            val city = address.adminArea?.trim()?.takeIf { it.isNotBlank() }
                ?: address.locality?.trim()?.takeIf { it.isNotBlank() }
            val short = listOfNotNull(district, city)
                .distinct()
                .joinToString(", ")
                .ifBlank { full }

            if (containsCjk(short)) {
                skipGmsForCjkUntilElapsed.set(SystemClock.elapsedRealtime() + METOK_SKIP_DURATION_MS)
                return null
            }

            // Reject CN ROM / Baidu / Metok transliterated unaccented Latin (e.g. "Ha Noi, Viet Nam") in AUTO_VI
            if (mode == WatermarkLocationMode.AUTO_VI &&
                (!hasVietnameseDiacritics(full) || !hasVietnameseDiacritics(short))
            ) {
                skipGmsForViUntilElapsed.set(SystemClock.elapsedRealtime() + METOK_SKIP_DURATION_MS)
                return null
            }

            // Reject brief 1-2 segment results (missing street/district) when FULL detail is selected
            if (detail == WatermarkLocationDetail.FULL && full.count { it == ',' } < 2) {
                return null
            }

            ResolvedWatermarkLocation(
                shortAddress = short,
                fullAddress = full,
                dmsCoords = dms,
                source = "GMS"
            )
        }.getOrNull()
    }

    private fun fetchFirstAddress(geocoder: Geocoder, lat: Double, lng: Double): Address? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            var resolved: Address? = null
            val latch = CountDownLatch(1)
            geocoder.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) {
                    resolved = addresses.firstOrNull()
                    latch.countDown()
                }

                override fun onError(errorMessage: String?) {
                    latch.countDown()
                }
            })
            latch.await(GMS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            return resolved
        }

        val future = locationExecutor.submit<Address?> {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
        }
        return runCatching { future.get(GMS_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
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

    private fun resolveViaNominatim(
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String
    ): ResolvedWatermarkLocation? {
        if (SystemClock.elapsedRealtime() < nominatimRateLimitedUntilElapsed.get()) {
            return null
        }
        var conn: HttpURLConnection? = null
        return try {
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
                connectTimeout = NOMINATIM_CONNECT_TIMEOUT_MS
                readTimeout = NOMINATIM_READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Language", acceptLang)
            }
            val code = conn.responseCode
            if (code == 429) {
                nominatimRateLimitedUntilElapsed.set(SystemClock.elapsedRealtime() + NOMINATIM_429_BACKOFF_MS)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) return null

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.isBlank()) return null

            val json = JSONObject(body)
            val addrObj = json.optJSONObject("address")
            val full: String
            val short: String
            if (addrObj != null) {
                val houseNumber = addrObj.optNonBlank("house_number")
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
                val country = addrObj.optNonBlank("country")

                full = listOfNotNull(streetPart, ward, district, city, country)
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { json.optNonBlank("display_name").orEmpty() }
                short = listOfNotNull(district ?: ward, city)
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { full }
            } else {
                full = json.optNonBlank("display_name").orEmpty()
                short = full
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

    private fun JSONObject.optNonBlank(key: String): String? =
        optString(key, "").trim().takeIf { it.isNotBlank() }
}
