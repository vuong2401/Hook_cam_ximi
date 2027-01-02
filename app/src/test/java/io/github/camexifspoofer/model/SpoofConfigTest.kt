// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.model

import android.content.SharedPreferences
import io.github.camexifspoofer.CamExifApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoofConfigTest {

    private class FakeSharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int =
            (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long =
            (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float =
            (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toMutableSet()
            }
            override fun putInt(key: String?, value: Int) = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long) = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float) = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean) = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?) = apply {
                if (key != null) pending[key] = null
            }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
                return true
            }

            override fun apply() {
                commit()
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
    }

    @Test
    fun parseSpoofedGpsPointValidatesBoundsAndStripPrecedence() {
        val valid = SpoofConfig(
            stripGps = false,
            gpsSpoofEnabled = true,
            gpsLatitude = "21,028511",
            gpsLongitude = "105.854167",
            gpsAltitude = "-5,5"
        )
        val pt = valid.parseSpoofedGpsPoint()
        assertNotNull(pt)
        assertEquals(21.028511, pt!!.latitude, 1e-6)
        assertEquals(105.854167, pt.longitude, 1e-6)
        assertEquals(-5.5, pt.altitudeMeters!!, 1e-6)
        assertTrue(valid.hasValidSpoofGps())

        // stripGps overrides gpsSpoofEnabled
        assertNull(valid.copy(stripGps = true).parseSpoofedGpsPoint())
        assertNull(valid.copy(gpsSpoofEnabled = false).parseSpoofedGpsPoint())

        // Out-of-range coordinates rejected
        assertNull(valid.copy(gpsLatitude = "91.0").parseSpoofedGpsPoint())
        assertNull(valid.copy(gpsLongitude = "-181.0").parseSpoofedGpsPoint())
        assertNull(valid.copy(gpsLatitude = "abc").parseSpoofedGpsPoint())
    }

    @Test
    fun saveAndLoadRoundTripPreservesConfigUpdatedAtAndEpoch() {
        val prefs = FakeSharedPreferences()
        val original = SpoofConfig(
            enabled = true,
            deviceSpoofEnabled = false,
            make = "Leica Camera AG",
            model = "LEICA M11",
            customWatermarkText = "LEICA M11-P",
            stripGps = false,
            watermarkLocationMode = WatermarkLocationMode.AUTO_EN.key,
            watermarkLocationDetail = WatermarkLocationDetail.SHORT.key,
            gpsSpoofEnabled = true,
            gpsLatitude = "35.6762",
            gpsLongitude = "139.6503",
            gpsAltitude = "40",
            locationCacheEpoch = 1_750_000_100_000L,
            configUpdatedAt = 1_750_000_200_000L,
            iso = "999999"
        )
        original.saveTo(prefs)

        val loaded = SpoofConfig.fromPrefs(prefs)
        assertEquals(true, loaded.enabled)
        assertEquals(false, loaded.deviceSpoofEnabled)
        assertEquals("Leica Camera AG", loaded.make)
        assertEquals("LEICA M11", loaded.model)
        assertEquals("LEICA M11-P", loaded.customWatermarkText)
        assertEquals(WatermarkLocationMode.AUTO_EN.key, loaded.watermarkLocationMode)
        assertEquals(WatermarkLocationDetail.SHORT.key, loaded.watermarkLocationDetail)
        assertEquals(true, loaded.gpsSpoofEnabled)
        assertEquals("35.6762", loaded.gpsLatitude)
        assertEquals("139.6503", loaded.gpsLongitude)
        assertEquals(1_750_000_100_000L, loaded.locationCacheEpoch)
        assertEquals(1_750_000_200_000L, loaded.configUpdatedAt)
        assertEquals("999999", loaded.iso)
        assertEquals(SpoofConfig.MAX_ISO, SpoofConfig.parseClampedIso(loaded.iso))
        assertEquals(null, SpoofConfig.parseClampedIso("0"))
    }

    @Test
    fun syncLocalToRemotePushesWheneverLocalTimestampIsNewer() {
        // Local has no config -> never push
        assertFalse(
            CamExifApp.shouldPushLocalToRemote(
                localHasEnabled = false,
                remoteHasEnabled = false,
                remoteHasDeviceSpoof = false,
                localUpdatedAt = 2000L,
                remoteUpdatedAt = 0L,
                localEpoch = 2000L,
                remoteEpoch = 0L
            )
        )

        // Remote missing core keys -> push
        assertTrue(
            CamExifApp.shouldPushLocalToRemote(
                localHasEnabled = true,
                remoteHasEnabled = true,
                remoteHasDeviceSpoof = false,
                localUpdatedAt = 1000L,
                remoteUpdatedAt = 1000L,
                localEpoch = 0L,
                remoteEpoch = 0L
            )
        )

        // User saved GPS spoof OFF while xposedService == null -> localUpdatedAt > remoteUpdatedAt -> push!
        assertTrue(
            CamExifApp.shouldPushLocalToRemote(
                localHasEnabled = true,
                remoteHasEnabled = true,
                remoteHasDeviceSpoof = true,
                localUpdatedAt = 2_000L,
                remoteUpdatedAt = 1_000L,
                localEpoch = 1_000L,
                remoteEpoch = 1_000L
            )
        )

        // Remote is newer or equal -> do not overwrite remote
        assertFalse(
            CamExifApp.shouldPushLocalToRemote(
                localHasEnabled = true,
                remoteHasEnabled = true,
                remoteHasDeviceSpoof = true,
                localUpdatedAt = 1_000L,
                remoteUpdatedAt = 2_000L,
                localEpoch = 1_000L,
                remoteEpoch = 1_000L
            )
        )

        // Epoch bump fallback when configUpdatedAt is still 0 on legacy remote
        assertTrue(
            CamExifApp.shouldPushLocalToRemote(
                localHasEnabled = true,
                remoteHasEnabled = true,
                remoteHasDeviceSpoof = true,
                localUpdatedAt = 0L,
                remoteUpdatedAt = 0L,
                localEpoch = 3_000L,
                remoteEpoch = 1_000L
            )
        )
    }

    @Test
    fun effectiveWatermarkDeviceNameRespectsDeviceSpoofToggle() {
        val spoofOn = SpoofConfig(
            deviceSpoofEnabled = true,
            make = "vivo",
            model = "vivo X300 Ultra",
            customWatermarkText = ""
        )
        assertEquals("vivo X300 Ultra", spoofOn.effectiveWatermarkDeviceName())

        val spoofOff = spoofOn.copy(deviceSpoofEnabled = false)
        assertEquals("", spoofOff.effectiveWatermarkDeviceName())

        val spoofOffCustomWm = spoofOff.copy(customWatermarkText = "Custom Label")
        assertEquals("Custom Label", spoofOffCustomWm.effectiveWatermarkDeviceName())
    }
}
