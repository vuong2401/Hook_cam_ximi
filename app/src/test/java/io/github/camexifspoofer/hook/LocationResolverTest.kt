// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.location.Location
import io.github.camexifspoofer.model.WatermarkLocationDetail
import io.github.camexifspoofer.model.WatermarkLocationMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocationResolverTest {

    private class TestLocation(
        private val prov: String?,
        private val lat: Double,
        private val lng: Double,
        private val timeMs: Long = 0L,
        private val elapsedNanos: Long = 0L,
        private val acc: Float? = null,
        private val spd: Float? = null
    ) : Location(prov) {
        override fun getProvider(): String? = prov
        override fun getLatitude(): Double = lat
        override fun getLongitude(): Double = lng
        override fun getTime(): Long = timeMs
        override fun getElapsedRealtimeNanos(): Long = elapsedNanos
        override fun hasAccuracy(): Boolean = acc != null
        override fun getAccuracy(): Float = acc ?: 0f
        override fun hasSpeed(): Boolean = spd != null
        override fun getSpeed(): Float = spd ?: 0f
    }

    private var fakeElapsedMs = 1_000_000L
    private var fakeWallMs = 1_750_000_000_000L

    @Before
    fun setUp() {
        LocationResolver.resetForTest()
        LocationResolver.elapsedRealtimeMsProvider = { fakeElapsedMs }
        LocationResolver.elapsedRealtimeNanosProvider = { fakeElapsedMs * 1_000_000L }
        LocationResolver.wallClockMsProvider = { fakeWallMs }
    }

    @After
    fun tearDown() {
        LocationResolver.resetForTest()
    }

    @Test
    fun resolveCacheHitAlwaysRefreshesDmsCoordsToCurrentLocation() {
        val baseLat = 21.028500
        val baseLng = 105.854200
        val oldDms = LocationResolver.formatDms(baseLat, baseLng)
        LocationResolver.putSpatialEntry(
            lat = baseLat,
            lng = baseLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            result = ResolvedWatermarkLocation(
                shortAddress = "Hoàn Kiếm, Hà Nội",
                fullAddress = "Đinh Tiên Hoàng, Hoàn Kiếm, Hà Nội, Việt Nam",
                dmsCoords = oldDms,
                source = "ArcGIS"
            ),
            fromDisk = false
        )

        // Move ~22m north (~1.6s at 50 km/h) -> still inside 35m fast hit radius,
        // but DMS coordinates must reflect the current position, never the cached origin.
        val movedLat = baseLat + 0.00020
        val movedLng = baseLng + 0.00015
        val expectedDms = LocationResolver.formatDms(movedLat, movedLng)
        assertNotEquals(oldDms, expectedDms)

        val movingLoc = TestLocation(
            prov = "gps",
            lat = movedLat,
            lng = movedLng,
            timeMs = fakeWallMs,
            elapsedNanos = fakeElapsedMs * 1_000_000L,
            acc = 6f,
            spd = 13.89f // 50 km/h
        )
        val resolved = LocationResolver.resolve(
            context = null,
            location = movingLoc,
            mode = WatermarkLocationMode.AUTO_VI,
            detail = WatermarkLocationDetail.FULL
        )
        assertEquals("ArcGIS", resolved.source)
        assertEquals("Hoàn Kiếm, Hà Nội", resolved.shortAddress)
        assertEquals(expectedDms, resolved.dmsCoords)
    }

    @Test
    fun movingAt50KmhShrinksHitRadiusAndDisablesStaleFallback() {
        val slowLoc = TestLocation("gps", 21.0285, 105.8542, spd = 2.0f)
        val fastLoc = TestLocation("gps", 21.0285, 105.8542, spd = 13.89f) // 50 km/h
        val noSpeedLoc = TestLocation("gps", 21.0285, 105.8542, spd = null)

        assertFalse(LocationResolver.isMovingFast(slowLoc))
        assertFalse(LocationResolver.isMovingFast(noSpeedLoc))
        assertTrue(LocationResolver.isMovingFast(fastLoc))

        assertEquals(50.0, LocationResolver.hitRadiusMeters(WatermarkLocationDetail.FULL, false), 0.01)
        assertEquals(120.0, LocationResolver.hitRadiusMeters(WatermarkLocationDetail.SHORT, false), 0.01)
        assertEquals(35.0, LocationResolver.hitRadiusMeters(WatermarkLocationDetail.FULL, true), 0.01)
        assertEquals(80.0, LocationResolver.hitRadiusMeters(WatermarkLocationDetail.SHORT, true), 0.01)

        assertEquals(90.0, LocationResolver.fallbackRadiusMeters(WatermarkLocationDetail.FULL, false), 0.01)
        assertEquals(350.0, LocationResolver.fallbackRadiusMeters(WatermarkLocationDetail.SHORT, false), 0.01)
        assertEquals(0.0, LocationResolver.fallbackRadiusMeters(WatermarkLocationDetail.FULL, true), 0.01)
        assertEquals(0.0, LocationResolver.fallbackRadiusMeters(WatermarkLocationDetail.SHORT, true), 0.01)

        val originLat = 21.0285
        val originLng = 105.8542
        LocationResolver.putSpatialEntry(
            lat = originLat,
            lng = originLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            result = ResolvedWatermarkLocation(
                shortAddress = "Hoàn Kiếm, Hà Nội",
                fullAddress = "Phố Cổ, Hoàn Kiếm, Hà Nội",
                dmsCoords = LocationResolver.formatDms(originLat, originLng),
                source = "ArcGIS"
            ),
            fromDisk = false
        )

        // ~67m away: stationary uses fallback WITH fresh DMS; 50 km/h refuses stale fallback -> raw DMS.
        val targetLat = originLat + 0.00060
        val targetLng = originLng
        val targetDms = LocationResolver.formatDms(targetLat, targetLng)

        val stationaryFallback = LocationResolver.findFallbackOrDms(
            lat = targetLat,
            lng = targetLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            dms = targetDms,
            movingFast = false
        )
        assertEquals("ArcGIS", stationaryFallback.source)
        assertEquals("Hoàn Kiếm, Hà Nội", stationaryFallback.shortAddress)
        assertEquals(targetDms, stationaryFallback.dmsCoords)

        val fastFallback = LocationResolver.findFallbackOrDms(
            lat = targetLat,
            lng = targetLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            dms = targetDms,
            movingFast = true
        )
        assertEquals("DMS", fastFallback.source)
        assertEquals(targetDms, fastFallback.fullAddress)
        assertEquals(targetDms, fastFallback.dmsCoords)

        // Beyond 90m FULL fallback even when stationary -> returns raw DMS.
        val farLat = originLat + 0.0012 // ~133m
        val farDms = LocationResolver.formatDms(farLat, originLng)
        val farFallback = LocationResolver.findFallbackOrDms(
            lat = farLat,
            lng = originLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            dms = farDms,
            movingFast = false
        )
        assertEquals("DMS", farFallback.source)
        assertEquals(farDms, farFallback.dmsCoords)
    }

    @Test
    fun ramSpatialEntryAlwaysPreferredOverCloserStaleDiskEntry() {
        val baseLat = 10.7769
        val baseLng = 106.7009

        // Closer disk entry (~5m away)
        LocationResolver.putSpatialEntry(
            lat = baseLat + 0.00004,
            lng = baseLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            result = ResolvedWatermarkLocation(
                shortAddress = "Old Disk Ward, Tp. Hồ Chí Minh",
                fullAddress = "Old Disk Street, Tp. Hồ Chí Minh",
                dmsCoords = LocationResolver.formatDms(baseLat + 0.00004, baseLng),
                source = "BigDataCloud"
            ),
            fromDisk = true
        )
        // Slightly farther live RAM entry (~25m away)
        LocationResolver.putSpatialEntry(
            lat = baseLat + 0.00022,
            lng = baseLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            result = ResolvedWatermarkLocation(
                shortAddress = "Bến Nghé, Tp. Hồ Chí Minh",
                fullAddress = "Đồng Khởi, Bến Nghé, Tp. Hồ Chí Minh",
                dmsCoords = LocationResolver.formatDms(baseLat + 0.00022, baseLng),
                source = "ArcGIS"
            ),
            fromDisk = false
        )

        val curDms = LocationResolver.formatDms(baseLat, baseLng)
        val fallback = LocationResolver.findFallbackOrDms(
            lat = baseLat,
            lng = baseLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            dms = curDms,
            movingFast = false
        )
        assertEquals("ArcGIS", fallback.source)
        assertEquals("Bến Nghé, Tp. Hồ Chí Minh", fallback.shortAddress)
        assertEquals(curDms, fallback.dmsCoords)

        val resolved = LocationResolver.resolve(
            context = null,
            location = TestLocation("gps", baseLat, baseLng, timeMs = fakeWallMs, elapsedNanos = fakeElapsedMs * 1_000_000L),
            mode = WatermarkLocationMode.AUTO_VI,
            detail = WatermarkLocationDetail.FULL
        )
        assertEquals("ArcGIS", resolved.source)
        assertEquals(curDms, resolved.dmsCoords)
    }

    @Test
    fun selectFresherLocationBlocksParsedPoisoningAndNetworkShadowing() {
        val nowNanos = fakeElapsedMs * 1_000_000L
        val realGps = TestLocation(
            prov = "gps",
            lat = 21.0285,
            lng = 105.8542,
            timeMs = fakeWallMs - 2_000L,
            elapsedNanos = nowNanos - 2_000_000_000L,
            acc = 5f,
            spd = 13.9f
        )
        val parsed = TestLocation(
            prov = "camexif_parsed",
            lat = 20.9000,
            lng = 105.7000,
            timeMs = 0L,
            elapsedNanos = 0L
        )
        // camexif_parsed must never overwrite a real fix; real fix always overwrites parsed
        assertSame(realGps, LocationResolver.selectFresherLocation(realGps, parsed))
        assertSame(realGps, LocationResolver.selectFresherLocation(parsed, realGps))

        // Invalid / zero coordinates are rejected
        val zeroLoc = TestLocation("gps", 0.0, 0.0, timeMs = fakeWallMs, elapsedNanos = nowNanos)
        assertSame(realGps, LocationResolver.selectFresherLocation(realGps, zeroLoc))
        assertNull(LocationResolver.selectFresherLocation(zeroLoc, null))

        // Network fix 3s newer than GPS is still inside 15s tie window -> GPS wins (no shadowing)
        val newerNetwork = TestLocation(
            prov = "network",
            lat = 21.0200,
            lng = 105.8500,
            timeMs = fakeWallMs + 1_000L,
            elapsedNanos = nowNanos + 1_000_000_000L,
            acc = 20f
        )
        assertSame(realGps, LocationResolver.selectFresherLocation(realGps, newerNetwork))
        assertSame(realGps, LocationResolver.selectFresherLocation(newerNetwork, realGps))

        // Monotonic elapsedRealtimeNanos beats spoofed/mutated wall-clock time (Li6/f;->l defense)
        val olderMutatedWall = TestLocation(
            prov = "gps",
            lat = 21.0100,
            lng = 105.8400,
            timeMs = fakeWallMs + 60_000L,
            elapsedNanos = nowNanos - 30_000_000_000L,
            acc = 5f
        )
        assertSame(realGps, LocationResolver.selectFresherLocation(olderMutatedWall, realGps))

        // Driving at 50 km/h on same provider ("gps"): newer fix wins despite minor accuracy jitter
        val nextGpsTick = TestLocation(
            prov = "gps",
            lat = 21.0287,
            lng = 105.8542,
            timeMs = fakeWallMs,
            elapsedNanos = nowNanos,
            acc = 12f,
            spd = 13.9f
        )
        assertSame(nextGpsTick, LocationResolver.selectFresherLocation(realGps, nextGpsTick))

        // Gross accuracy degradation (> 100m vs <= 25m within 5s on same provider) keeps accurate fix
        val degradedGps = TestLocation(
            prov = "gps",
            lat = 21.0290,
            lng = 105.8542,
            timeMs = fakeWallMs,
            elapsedNanos = nowNanos,
            acc = 150f
        )
        assertSame(realGps, LocationResolver.selectFresherLocation(realGps, degradedGps))

        // Beyond 15s tie window, genuinely fresher fix wins even across providers
        val muchNewerNetwork = TestLocation(
            prov = "network",
            lat = 21.0400,
            lng = 105.8600,
            timeMs = fakeWallMs + 25_000L,
            elapsedNanos = nowNanos + 25_000_000_000L,
            acc = 25f
        )
        assertSame(muchNewerNetwork, LocationResolver.selectFresherLocation(realGps, muchNewerNetwork))
    }

    @Test
    fun selectBestLastKnownSkipsStaleFusedAndPicksFreshGps() {
        val nowNanos = fakeElapsedMs * 1_000_000L
        val staleFused = TestLocation(
            prov = "fused",
            lat = 20.8000,
            lng = 105.5000,
            timeMs = fakeWallMs - 3_600_000L, // 1 hour old
            elapsedNanos = nowNanos - 3_600_000_000_000L,
            acc = 5f
        )
        val freshGps = TestLocation(
            prov = "gps",
            lat = 21.0285,
            lng = 105.8542,
            timeMs = fakeWallMs - 3_000L,
            elapsedNanos = nowNanos - 3_000_000_000L,
            acc = 8f
        )
        val freshNetwork = TestLocation(
            prov = "network",
            lat = 21.0250,
            lng = 105.8500,
            timeMs = fakeWallMs - 1_000L,
            elapsedNanos = nowNanos - 1_000_000_000L,
            acc = 30f
        )

        val picked = LocationResolver.selectBestLastKnown(
            listOf(staleFused, freshGps, freshNetwork),
            maxAgeMs = 300_000L
        )
        assertSame(freshGps, picked)

        // All stale -> returns null
        assertNull(LocationResolver.selectBestLastKnown(listOf(staleFused), maxAgeMs = 300_000L))

        // Parsed location is never fresh; wall-clock fallback works when elapsedRealtimeNanos == 0
        val parsed = TestLocation("camexif_parsed", 21.0285, 105.8542, timeMs = fakeWallMs)
        assertFalse(LocationResolver.isLocationFresh(parsed))
        val wallOnlyFresh = TestLocation("gps", 21.0285, 105.8542, timeMs = fakeWallMs - 10_000L, elapsedNanos = 0L)
        assertTrue(LocationResolver.isLocationFresh(wallOnlyFresh, 180_000L))
    }

    @Test
    fun evaluatePassiveTriggerBypassesCooldownOnLargeJumpAndFastSpeed() {
        val originLat = 21.0285
        val originLng = 105.8542
        val prev = LocationResolver.PassiveTriggerState(
            lat = originLat,
            lng = originLng,
            lang = "vi",
            detail = WatermarkLocationDetail.FULL,
            elapsedMs = 10_000L
        )

        // In-car / poor accuracy (12s cooldown): 111m jump at +1.5s bypasses 12s cooldown!
        assertTrue(
            LocationResolver.evaluatePassiveTrigger(
                prev = prev,
                lat = originLat + 0.0010, // ~111m
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.FULL,
                nowElapsed = 11_500L,
                isGoodGps = false,
                movingFast = false
            )
        )

        // Anti-spam guard (< 1.0s) still blocks even on large jump
        assertFalse(
            LocationResolver.evaluatePassiveTrigger(
                prev = prev,
                lat = originLat + 0.0020, // ~222m
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.FULL,
                nowElapsed = 10_500L,
                isGoodGps = true,
                movingFast = true
            )
        )

        // Moving 50 km/h (movingFast=true), outdoor FULL (minDist=50m): 55m at +1.2s triggers!
        assertTrue(
            LocationResolver.evaluatePassiveTrigger(
                prev = prev,
                lat = originLat + 0.0005, // ~55.6m
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.FULL,
                nowElapsed = 11_200L,
                isGoodGps = true,
                movingFast = true
            )
        )

        // Stationary outdoor FULL: 55m at +1.2s waits for 2s cooldown, then triggers at +2.1s
        assertFalse(
            LocationResolver.evaluatePassiveTrigger(
                prev = prev,
                lat = originLat + 0.0005,
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.FULL,
                nowElapsed = 11_200L,
                isGoodGps = true,
                movingFast = false
            )
        )
        assertTrue(
            LocationResolver.evaluatePassiveTrigger(
                prev = prev,
                lat = originLat + 0.0005,
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.FULL,
                nowElapsed = 12_100L,
                isGoodGps = true,
                movingFast = false
            )
        )

        // Outdoor SHORT triggers at 100m (previously stuck at 250m)
        val prevShort = prev.copy(detail = WatermarkLocationDetail.SHORT)
        assertTrue(
            LocationResolver.evaluatePassiveTrigger(
                prev = prevShort,
                lat = originLat + 0.00095, // ~105.7m
                lng = originLng,
                lang = "vi",
                detail = WatermarkLocationDetail.SHORT,
                nowElapsed = 12_500L,
                isGoodGps = true,
                movingFast = false
            )
        )
    }

    @Test
    fun distanceVietnamBoundsAndAddressFormattingWorkAsExpected() {
        val distLat = LocationResolver.approxDistanceMeters(21.000, 105.800, 21.001, 105.800)
        assertTrue(distLat in 110.0..112.5)

        // Antimeridian wraparound
        val distDateLine = LocationResolver.approxDistanceMeters(0.0, 179.999, 0.0, -179.999)
        assertTrue(distDateLine in 220.0..225.0)

        assertTrue(LocationResolver.isInVietnamBounds(21.0285, 105.8542)) // Hanoi
        assertTrue(LocationResolver.isInVietnamBounds(10.7769, 106.7009)) // HCMC
        assertFalse(LocationResolver.isInVietnamBounds(35.6762, 139.6503)) // Tokyo
        assertFalse(LocationResolver.isInVietnamBounds(51.5074, -0.1278)) // London

        val dms = LocationResolver.formatDms(21.0285, 105.8542)
        assertNotNull(LocationResolver.parseDmsToLocation(dms))
        assertNull(LocationResolver.parseDmsToLocation("95°0'0\"N 105°0'0\"E"))
        assertNull(LocationResolver.parseDmsToLocation("invalid text"))

        assertEquals(
            "Phường Bến Nghé, Tp. Hồ Chí Minh",
            LocationResolver.extractShortAddressFromFull(
                full = "12 Đồng Khởi, Phường Bến Nghé, Thành phố Hồ Chí Minh, Việt Nam",
                countryCode = "VN"
            )
        )

        val wrapped = LocationResolver.wrapLocationToTwoLines(
            "12 Đồng Khởi, Phường Bến Nghé, Tp. Hồ Chí Minh, Việt Nam"
        )
        assertEquals(2, wrapped.split('\n').size)
    }

    @Test
    fun stripPostalCodesFromFullAddressRemovesVietnamAndInternationalZipCodesSafely() {
        // Vietnam 5- and 6-digit trailing postal codes (with and without explicit postalCode)
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội 100000, Việt Nam"
            )
        )
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội 100000, Việt Nam",
                postalCode = "100000"
            )
        )
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội 10000, Việt Nam"
            )
        )
        assertEquals(
            "12 Đồng Khởi, Bến Nghé, Thành phố Hồ Chí Minh, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "12 Đồng Khởi, Bến Nghé, Thành phố Hồ Chí Minh 700000, Việt Nam"
            )
        )

        // Standalone comma-separated postal segments, hyphens, and parentheses
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội, 100000, Việt Nam"
            )
        )
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội, (100000), Việt Nam"
            )
        )
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội - 100000, Việt Nam"
            )
        )
        assertEquals(
            "10 Hàng Bông, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Hàng Bông, Hoàn Kiếm, Hà Nội (100000), Việt Nam"
            )
        )

        // International formats: US, US ZIP+4, Japan, Germany/France, UK, Australia, Singapore
        assertEquals(
            "1600 Amphitheatre Pkwy, Mountain View, CA, USA",
            LocationResolver.stripPostalCodesFromFullAddress(
                "1600 Amphitheatre Pkwy, Mountain View, CA 94043, USA"
            )
        )
        assertEquals(
            "1600 Amphitheatre Pkwy, Mountain View, CA, USA",
            LocationResolver.stripPostalCodesFromFullAddress(
                "1600 Amphitheatre Pkwy, Mountain View, CA 94043-1351, USA"
            )
        )
        assertEquals(
            "1-1 Chiyoda, Chiyoda-ku, Tokyo, Japan",
            LocationResolver.stripPostalCodesFromFullAddress(
                "1-1 Chiyoda, Chiyoda-ku, Tokyo 100-0001, Japan"
            )
        )
        assertEquals(
            "1-1 Chiyoda, Chiyoda-ku, Tokyo, Japan",
            LocationResolver.stripPostalCodesFromFullAddress(
                "〒100-0001, 1-1 Chiyoda, Chiyoda-ku, Tokyo, Japan"
            )
        )
        assertEquals(
            "1-1 Chiyoda, Chiyoda-ku, Tokyo, Japan",
            LocationResolver.stripPostalCodesFromFullAddress(
                "1-1 Chiyoda, 〒100-0001 Chiyoda-ku, Tokyo, Japan"
            )
        )
        assertEquals(
            "Am Leitz-Park 5, Wetzlar, Germany",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Am Leitz-Park 5, 35578 Wetzlar, Germany"
            )
        )
        assertEquals(
            "Wetzlar, Hesse, Germany",
            LocationResolver.stripPostalCodesFromFullAddress(
                "35578 Wetzlar, Hesse, Germany",
                postalCode = "35578"
            )
        )
        assertEquals(
            "221B Baker St, London, UK",
            LocationResolver.stripPostalCodesFromFullAddress(
                "221B Baker St, London NW1 6XE, UK",
                postalCode = "NW1 6XE"
            )
        )
        assertEquals(
            "221B Baker St, London, UK",
            LocationResolver.stripPostalCodesFromFullAddress(
                "221B Baker St, London, NW1 6XE, UK",
                postalCode = "NW1 6XE"
            )
        )
        assertEquals(
            "Sydney Opera House, Sydney NSW, Australia",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Sydney Opera House, Sydney NSW 2000, Australia",
                postalCode = "2000"
            )
        )
        assertEquals(
            "Sydney Opera House, Sydney, Australia",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Sydney Opera House, Sydney NSW 2000, Australia",
                postalCode = "NSW 2000"
            )
        )
        assertEquals(
            "10 Bayfront Ave, Singapore",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Bayfront Ave, Singapore 018956"
            )
        )
        assertEquals(
            "10 Bayfront Ave, Singapore",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10 Bayfront Ave, Singapore 018956, Singapore"
            )
        )

        // Preservation: 5-digit house numbers, wards, districts, highways, 4-digit building names
        assertEquals(
            "10000 Đường Láng, Đống Đa, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10000 Đường Láng, Đống Đa, Hà Nội 100000, Việt Nam"
            )
        )
        assertEquals(
            "10000 Đường Láng, Đống Đa, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "10000 Đường Láng, Đống Đa, Hà Nội 10000, Việt Nam",
                postalCode = "10000",
                subThoroughfare = "10000"
            )
        )
        assertEquals(
            "Quốc lộ 1A, Phường 12, Quận 10, Thành phố Hồ Chí Minh, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Quốc lộ 1A, Phường 12, Quận 10, Thành phố Hồ Chí Minh 700000, Việt Nam"
            )
        )
        assertEquals(
            "Tòa nhà 1900, Khu 2000, Hoàn Kiếm, Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Tòa nhà 1900, Khu 2000, Hoàn Kiếm, Hà Nội 100000, Việt Nam"
            )
        )

        // Collapse adjacent duplicate segments created after postal removal
        assertEquals(
            "Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Hà Nội, Hà Nội 100000, Việt Nam"
            )
        )
        assertEquals(
            "Hà Nội, Việt Nam",
            LocationResolver.stripPostalCodesFromFullAddress(
                "Hà Nội, 100000, Hà Nội, Việt Nam"
            )
        )

        // Regression checks on extractShortAddressFromFull
        assertEquals(
            "Hoàn Kiếm, Hà Nội",
            LocationResolver.extractShortAddressFromFull(
                full = "10 Hàng Bông, Hoàn Kiếm, Hà Nội - 100000, Việt Nam",
                countryCode = "VN"
            )
        )
        assertEquals(
            "Hà Nội",
            LocationResolver.extractShortAddressFromFull(
                full = "10000 Xuân Thủy, Hà Nội 100000, Việt Nam",
                countryCode = "VN"
            )
        )
        assertEquals(
            "Wetzlar, Hesse",
            LocationResolver.extractShortAddressFromFull(
                full = "Am Leitz-Park 5, 35578 Wetzlar, Germany",
                countryName = "Germany",
                adminArea = "Hesse",
                thoroughfare = "Am Leitz-Park"
            )
        )
        assertEquals(
            "Mountain View, CA",
            LocationResolver.extractShortAddressFromFull(
                full = "1600 Amphitheatre Pkwy, Mountain View, CA 94043-1351, USA",
                countryName = "USA",
                postalCode = "94043-1351",
                thoroughfare = "Amphitheatre Pkwy",
                subThoroughfare = "1600"
            )
        )
    }
}
