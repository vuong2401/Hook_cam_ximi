// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import io.github.camexifspoofer.model.SpoofConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifAntiCheckEngineTest {

    @Suppress("unused")
    private class FakeExifStore(initial: Map<String, String> = emptyMap()) {
        val tags: MutableMap<String, String> = LinkedHashMap(initial)

        fun setAttribute(tag: String, value: String?) {
            if (value == null) {
                tags.remove(tag)
            } else {
                tags[tag] = value
            }
        }

        fun removeAttribute(tag: String) {
            tags.remove(tag)
        }

        fun getAttribute(tag: String): String? = tags[tag]
    }

    private val setMethod = FakeExifStore::class.java.getDeclaredMethod(
        "setAttribute",
        String::class.java,
        String::class.java
    )
    private val removeMethod = FakeExifStore::class.java.getDeclaredMethod(
        "removeAttribute",
        String::class.java
    )
    private val getMethod = FakeExifStore::class.java.getDeclaredMethod(
        "getAttribute",
        String::class.java
    )

    @Test
    fun spoofGpsWritesCoordinatesAndStripsResidualMovingSensorAuxTags() {
        val initial = mutableMapOf(
            "DateTimeOriginal" to "2026:07:15 14:30:10",
            "OffsetTimeOriginal" to "+07:00",
            "SubSecTimeOriginal" to "122",
            "GPSLatitude" to "10/1,46/1,3684/100",
            "GPSLatitudeRef" to "N",
            "GPSLongitude" to "106/1,42/1,324/100",
            "GPSLongitudeRef" to "E"
        )
        for (auxTag in ExifAntiCheckEngine.SPOOF_STRIP_AUX_GPS_TAGS) {
            initial[auxTag] = "123/1"
        }

        val store = FakeExifStore(initial)
        val cfg = SpoofConfig(
            enabled = true,
            deviceSpoofEnabled = false,
            stripGps = false,
            gpsSpoofEnabled = true,
            gpsLatitude = "21.028511",
            gpsLongitude = "105.854167",
            gpsAltitude = "12.5",
            gpsProcessingMethod = "gps",
            gpsSyncUtcTime = true,
            gpsZeroSpeed = true
        )

        ExifAntiCheckEngine.apply(
            exifObj = store,
            cfg = cfg,
            setAttr = setMethod,
            removeAttr = removeMethod,
            getAttr = getMethod,
            stripGpsFromJson = { false }
        )

        assertEquals("N", store.tags["GPSLatitudeRef"])
        assertEquals("E", store.tags["GPSLongitudeRef"])
        assertNotNull(store.tags["GPSLatitude"])
        assertTrue(store.tags["GPSLatitude"]!!.startsWith("21/1,1/1,"))
        assertTrue(store.tags["GPSLongitude"]!!.startsWith("105/1,51/1,"))
        assertEquals("0", store.tags["GPSAltitudeRef"])
        assertEquals("25/2", store.tags["GPSAltitude"])
        assertEquals("gps", store.tags["GPSProcessingMethod"])
        assertEquals("K", store.tags["GPSSpeedRef"])
        assertEquals("0/1", store.tags["GPSSpeed"])
        // 14:30:10 +07:00 = 07:30:10 UTC, minus deterministic delay (122 % 4 = 2s) = 07:30:08 UTC
        assertEquals("2026:07:15", store.tags["GPSDateStamp"])
        assertEquals("07:30:08", store.tags["GPSTimeStamp"])

        for (auxTag in ExifAntiCheckEngine.SPOOF_STRIP_AUX_GPS_TAGS) {
            assertFalse("Expected $auxTag to be stripped", store.tags.containsKey(auxTag))
        }
    }

    @Test
    fun realGpsModePreservesNativeGpsAndAuxTags() {
        val store = FakeExifStore(
            mapOf(
                "GPSLatitude" to "21/1,1/1,4264/100",
                "GPSLatitudeRef" to "N",
                "GPSTrack" to "90/1",
                "GPSDOP" to "15/10"
            )
        )
        val cfg = SpoofConfig(
            enabled = true,
            deviceSpoofEnabled = false,
            stripGps = false,
            gpsSpoofEnabled = false
        )

        ExifAntiCheckEngine.apply(
            exifObj = store,
            cfg = cfg,
            setAttr = setMethod,
            removeAttr = removeMethod,
            getAttr = getMethod,
            stripGpsFromJson = { false }
        )

        assertEquals("21/1,1/1,4264/100", store.tags["GPSLatitude"])
        assertEquals("90/1", store.tags["GPSTrack"])
        assertEquals("15/10", store.tags["GPSDOP"])
    }

    @Test
    fun stripGpsRemovesAllGpsTagsEvenWhenSpoofGpsIsConfigured() {
        val initial = ExifAntiCheckEngine.GPS_EXIF_TAGS.associateWith { "1/1" }
        val store = FakeExifStore(initial)
        val cfg = SpoofConfig(
            enabled = true,
            deviceSpoofEnabled = false,
            stripGps = true,
            gpsSpoofEnabled = true,
            gpsLatitude = "21.028511",
            gpsLongitude = "105.854167"
        )

        ExifAntiCheckEngine.apply(
            exifObj = store,
            cfg = cfg,
            setAttr = setMethod,
            removeAttr = removeMethod,
            getAttr = getMethod,
            stripGpsFromJson = { false }
        )

        for (tag in ExifAntiCheckEngine.GPS_EXIF_TAGS) {
            assertNull("Expected $tag to be stripped", store.tags[tag])
        }
    }
}
