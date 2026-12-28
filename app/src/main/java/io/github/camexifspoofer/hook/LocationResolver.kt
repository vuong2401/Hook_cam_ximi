// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import android.util.Log
import android.util.LruCache
import io.github.camexifspoofer.model.WatermarkLocationDetail
import io.github.camexifspoofer.model.WatermarkLocationMode
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

data class ResolvedWatermarkLocation(
    val shortAddress: String,
    val fullAddress: String,
    val dmsCoords: String
) {
    fun pickAddress(detail: WatermarkLocationDetail): String =
        if (detail == WatermarkLocationDetail.SHORT) shortAddress else fullAddress
}

/**
 * 3-tier international watermark location resolver:
 * 1. Google Maps via android.location.Geocoder (with explicit vi_VN / en locale)
 * 2. OpenStreetMap Nominatim reverse geocoding (triggered when CN ROM locks Geocoder to CJK)
 * 3. Offline DMS coordinates fallback (guarantees zero CJK leakage)
 *
 * Security rule: Never log raw lat/lng or real street addresses.
 */
object LocationResolver {
    private const val TAG = "CamExifSpoofer"
    private const val GMS_TIMEOUT_MS = 1500L
    private const val NOMINATIM_CONNECT_TIMEOUT_MS = 1500
    private const val NOMINATIM_READ_TIMEOUT_MS = 2000
    private const val NOMINATIM_FUTURE_TIMEOUT_MS = 3800L
    private const val USER_AGENT = "CamExifSpoofer/2.0"

    private val CJK_REGEX = Regex("[\\u4E00-\\u9FFF\\u3400-\\u4DBF]")
    private val DMS_FULL_REGEX = Regex(
        """(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([NS])[\s,;]+(\d+)°\s*(\d+)['′]\s*(\d+(?:\.\d+)?)["″]\s*([EW])"""
    )

    private val ramCache = LruCache<String, ResolvedWatermarkLocation>(32)
    private val ioExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "CamExifLocWorker").apply { isDaemon = true }
    }

    fun containsCjk(text: String?): Boolean =
        !text.isNullOrBlank() && CJK_REGEX.containsMatchIn(text)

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

    fun resolve(
        context: Context?,
        location: Location,
        mode: WatermarkLocationMode
    ): ResolvedWatermarkLocation {
        val lat = location.latitude
        val lng = location.longitude
        val dms = formatDms(lat, lng)
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) {
            return ResolvedWatermarkLocation(dms, dms, dms)
        }
        if (mode == WatermarkLocationMode.DMS_COORDS) {
            return ResolvedWatermarkLocation(dms, dms, dms)
        }

        val lang = if (mode == WatermarkLocationMode.AUTO_EN) "en" else "vi"
        val cacheKey = "${String.format(Locale.US, "%.4f", lat)}_${String.format(Locale.US, "%.4f", lng)}_$lang"
        synchronized(ramCache) {
            ramCache.get(cacheKey)?.let { return it }
        }

        // Tier 1: Google Maps via android.location.Geocoder
        val gmsResult = if (context != null) {
            resolveViaGmsGeocoder(context, lat, lng, mode, dms)
        } else {
            null
        }
        if (gmsResult != null) {
            synchronized(ramCache) { ramCache.put(cacheKey, gmsResult) }
            Log.i(TAG, "Watermark location resolved via GMS (lang=$lang)")
            return gmsResult
        }

        // Tier 2: OpenStreetMap Nominatim international fallback
        val nominatimResult = resolveViaNominatim(lat, lng, lang, dms)
        if (nominatimResult != null) {
            synchronized(ramCache) { ramCache.put(cacheKey, nominatimResult) }
            Log.i(TAG, "Fallback to Nominatim (CN Geocoder returned CJK or empty, lang=$lang)")
            return nominatimResult
        }

        // Tier 3: Offline DMS fallback (never leak CJK)
        Log.i(TAG, "Watermark location offline fallback to DMS coords")
        return ResolvedWatermarkLocation(dms, dms, dms)
    }

    private fun resolveViaGmsGeocoder(
        context: Context,
        lat: Double,
        lng: Double,
        mode: WatermarkLocationMode,
        dms: String
    ): ResolvedWatermarkLocation? {
        return runCatching {
            if (!Geocoder.isPresent()) return null
            val locale = if (mode == WatermarkLocationMode.AUTO_EN) Locale.ENGLISH else Locale("vi", "VN")
            val geocoder = Geocoder(context, locale)
            val address = fetchFirstAddress(geocoder, lat, lng) ?: return null

            val full = extractFullGmsAddress(address)
            if (full.isBlank() || containsCjk(full)) return null

            val district = address.subAdminArea?.trim()?.takeIf { it.isNotBlank() }
                ?: address.locality?.trim()?.takeIf { it.isNotBlank() }
                ?: address.subLocality?.trim()?.takeIf { it.isNotBlank() }
            val city = address.adminArea?.trim()?.takeIf { it.isNotBlank() }
                ?: address.locality?.trim()?.takeIf { it.isNotBlank() }
            val short = listOfNotNull(district, city)
                .distinct()
                .joinToString(", ")
                .ifBlank { full }

            if (containsCjk(short)) return null
            ResolvedWatermarkLocation(shortAddress = short, fullAddress = full, dmsCoords = dms)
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

        val future = ioExecutor.submit<Address?> {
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
        lang: String,
        dms: String
    ): ResolvedWatermarkLocation? {
        val future = ioExecutor.submit<ResolvedWatermarkLocation?> {
            var conn: HttpURLConnection? = null
            try {
                val latStr = String.format(Locale.US, "%.6f", lat)
                val lngStr = String.format(Locale.US, "%.6f", lng)
                val url = URL(
                    "https://nominatim.openstreetmap.org/reverse" +
                        "?format=jsonv2&lat=$latStr&lon=$lngStr&accept-language=$lang&addressdetails=1"
                )
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = NOMINATIM_CONNECT_TIMEOUT_MS
                    readTimeout = NOMINATIM_READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@submit null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (body.isBlank()) return@submit null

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
                    val streetPart = listOfNotNull(houseNumber, road)
                        .joinToString(" ")
                        .trim()
                        .takeIf { it.isNotBlank() }
                    val district = addrObj.optNonBlank("suburb")
                        ?: addrObj.optNonBlank("city_district")
                        ?: addrObj.optNonBlank("quarter")
                        ?: addrObj.optNonBlank("town")
                        ?: addrObj.optNonBlank("county")
                    val city = addrObj.optNonBlank("city")
                        ?: addrObj.optNonBlank("state")
                        ?: addrObj.optNonBlank("province")
                    val country = addrObj.optNonBlank("country")

                    full = listOfNotNull(streetPart, district, city, country)
                        .distinct()
                        .joinToString(", ")
                        .ifBlank { json.optNonBlank("display_name").orEmpty() }
                    short = listOfNotNull(district, city)
                        .distinct()
                        .joinToString(", ")
                        .ifBlank { full }
                } else {
                    full = json.optNonBlank("display_name").orEmpty()
                    short = full
                }

                if (full.isBlank() || containsCjk(full) || containsCjk(short)) return@submit null
                ResolvedWatermarkLocation(shortAddress = short, fullAddress = full, dmsCoords = dms)
            } catch (_: Throwable) {
                null
            } finally {
                conn?.disconnect()
            }
        }

        return runCatching { future.get(NOMINATIM_FUTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private fun JSONObject.optNonBlank(key: String): String? =
        optString(key, "").trim().takeIf { it.isNotBlank() }
}
