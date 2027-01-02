// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import io.github.camexifspoofer.model.SpoofConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList

class CamExifApp : Application() {

    companion object {
        private const val TAG = "CamExifApp"
        const val PREF_NAME = "cam_exif_config"
        const val CACHE_PREF_NAME = "cam_exif_dex_cache"
        const val UI_PREF_NAME = "cam_exif_ui_prefs"

        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_FLOATING_NAV = "floating_nav"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_COLOR_SPEC = "color_spec"
        const val KEY_PALETTE_STYLE = "palette_style"
        const val KEY_LANGUAGE = "app_language"

        // Liquid Glass & Custom Background preferences
        const val KEY_LIQUID_GLASS_ENABLED = "liquid_glass_enabled"
        const val KEY_GLASS_OPACITY = "glass_opacity"
        const val KEY_GLASS_BLUR_DP = "glass_blur_dp"
        const val KEY_CUSTOM_BG_ENABLED = "custom_bg_enabled"
        const val KEY_BG_BLUR_DP = "bg_blur_dp"
        const val KEY_BG_DIM_ALPHA = "bg_dim_alpha"

        const val CUSTOM_BG_FILE_NAME = "custom_bg.jpg"
        const val CUSTOM_BG_SOURCE_FILE_NAME = "custom_bg_source.jpg"
        const val DEFAULT_GLASS_OPACITY = 55
        const val DEFAULT_GLASS_BLUR_DP = 18
        const val DEFAULT_BG_BLUR_DP = 6
        const val DEFAULT_BG_DIM_ALPHA = 45

        const val THEME_SYSTEM = 0
        const val THEME_DARK = 1
        const val THEME_LIGHT = 2

        const val LANG_VI = "vi"
        const val LANG_EN = "en"

        const val COLOR_SPEC_2021 = "2021"
        const val COLOR_SPEC_2025 = "2025"

        const val PALETTE_TONAL_SPOT = "TONAL_SPOT"
        const val PALETTE_EXPRESSIVE = "EXPRESSIVE"

        @Volatile
        var xposedService: XposedService? = null
            private set

        private val listeners = CopyOnWriteArrayList<(XposedService?) -> Unit>()

        fun addServiceListener(listener: (XposedService?) -> Unit) {
            listeners.add(listener)
            listener(xposedService)
        }

        fun removeServiceListener(listener: (XposedService?) -> Unit) {
            listeners.remove(listener)
        }

        fun getUiPrefs(context: Context): SharedPreferences {
            return context.createDeviceProtectedStorageContext()
                .getSharedPreferences(UI_PREF_NAME, MODE_PRIVATE)
        }

        fun applyThemeMode(mode: Int) {
            val nightMode = when (mode) {
                THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }

        fun applyLanguage(langTag: String) {
            val normalized = if (langTag.equals(LANG_EN, ignoreCase = true)) LANG_EN else LANG_VI
            val target = LocaleListCompat.forLanguageTags(normalized)
            val current = AppCompatDelegate.getApplicationLocales()
            if (current.toLanguageTags() != target.toLanguageTags()) {
                AppCompatDelegate.setApplicationLocales(target)
            }
        }

        internal fun shouldPushLocalToRemote(
            localHasEnabled: Boolean,
            remoteHasEnabled: Boolean,
            remoteHasDeviceSpoof: Boolean,
            localUpdatedAt: Long,
            remoteUpdatedAt: Long,
            localEpoch: Long,
            remoteEpoch: Long
        ): Boolean {
            if (!localHasEnabled) return false
            if (!remoteHasEnabled || !remoteHasDeviceSpoof) return true
            val localTs = maxOf(localUpdatedAt, localEpoch)
            val remoteTs = maxOf(remoteUpdatedAt, remoteEpoch)
            return localTs > remoteTs
        }
    }

    override fun onCreate() {
        super.onCreate()
        val dpUiPrefs = getUiPrefs(this)
        migrateLegacyUiPrefsIfNeeded(dpUiPrefs)

        applyThemeMode(dpUiPrefs.getInt(KEY_THEME_MODE, THEME_SYSTEM))
        val savedLang = dpUiPrefs.getString(KEY_LANGUAGE, null)
        if (!savedLang.isNullOrBlank()) {
            applyLanguage(savedLang)
        }

        try {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service: XposedService) {
                    xposedService = service
                    Log.i(TAG, "XposedService bound: API ${service.apiVersion}")
                    syncLocalToRemote(service)
                    listeners.forEach { it(service) }
                }

                override fun onServiceDied(service: XposedService) {
                    if (xposedService === service) {
                        xposedService = null
                    }
                    Log.w(TAG, "XposedService died")
                    listeners.forEach { it(null) }
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to register XposedService listener", t)
        }
    }

    private fun migrateLegacyUiPrefsIfNeeded(dpUiPrefs: SharedPreferences) {
        if (dpUiPrefs.contains(KEY_THEME_MODE)) return
        runCatching {
            val legacy = getSharedPreferences(UI_PREF_NAME, MODE_PRIVATE)
            if (legacy.contains(KEY_THEME_MODE)) {
                dpUiPrefs.edit()
                    .putInt(KEY_THEME_MODE, legacy.getInt(KEY_THEME_MODE, THEME_SYSTEM))
                    .apply()
            }
        }
    }

    private fun syncLocalToRemote(service: XposedService) {
        try {
            val dpCtx = createDeviceProtectedStorageContext()
            val local = dpCtx.getSharedPreferences(PREF_NAME, MODE_PRIVATE)
            val remote = service.getRemotePreferences(PREF_NAME)
            val localHasEnabled = local.contains(SpoofConfig.KEY_ENABLED)
            val remoteHasEnabled = remote.contains(SpoofConfig.KEY_ENABLED)
            val remoteHasDeviceSpoof = remote.contains(SpoofConfig.KEY_DEVICE_SPOOF_ENABLED)
            val localUpdatedAt = local.getLong(SpoofConfig.KEY_CONFIG_UPDATED_AT, 0L)
            val remoteUpdatedAt = remote.getLong(SpoofConfig.KEY_CONFIG_UPDATED_AT, 0L)
            val localEpoch = local.getLong(SpoofConfig.KEY_LOCATION_CACHE_EPOCH, 0L)
            val remoteEpoch = remote.getLong(SpoofConfig.KEY_LOCATION_CACHE_EPOCH, 0L)
            val needsLocalToRemote = shouldPushLocalToRemote(
                localHasEnabled = localHasEnabled,
                remoteHasEnabled = remoteHasEnabled,
                remoteHasDeviceSpoof = remoteHasDeviceSpoof,
                localUpdatedAt = localUpdatedAt,
                remoteUpdatedAt = remoteUpdatedAt,
                localEpoch = localEpoch,
                remoteEpoch = remoteEpoch
            )
            if (needsLocalToRemote) {
                val cfg = SpoofConfig.fromPrefs(local)
                cfg.saveTo(remote)
                if (!local.contains(SpoofConfig.KEY_DEVICE_SPOOF_ENABLED)) {
                    cfg.saveTo(local)
                }
            } else if (!remoteHasDeviceSpoof && remoteHasEnabled) {
                val cfg = SpoofConfig.fromPrefs(remote)
                cfg.saveTo(remote)
                if (!localHasEnabled) {
                    cfg.saveTo(local)
                }
            }
            if (!remote.contains(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON) &&
                local.contains(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON)
            ) {
                val hwJson = local.getString(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON, null)
                if (!hwJson.isNullOrBlank()) {
                    remote.edit().putString(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON, hwJson).commit()
                }
            }
            val uiLang = getUiPrefs(this).getString(KEY_LANGUAGE, LANG_VI) ?: LANG_VI
            val normalizedLang = if (uiLang.equals(LANG_EN, ignoreCase = true)) LANG_EN else LANG_VI
            if (remote.getString(SpoofConfig.KEY_APP_LANGUAGE, null) != normalizedLang) {
                remote.edit().putString(SpoofConfig.KEY_APP_LANGUAGE, normalizedLang).commit()
            }
            if (local.getString(SpoofConfig.KEY_APP_LANGUAGE, null) != normalizedLang) {
                local.edit().putString(SpoofConfig.KEY_APP_LANGUAGE, normalizedLang).commit()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Skip initial local->remote sync", t)
        }
    }

    fun syncLanguageToConfigPrefs(langTag: String) {
        val normalized = if (langTag.equals(LANG_EN, ignoreCase = true)) LANG_EN else LANG_VI
        runCatching {
            createDeviceProtectedStorageContext()
                .getSharedPreferences(PREF_NAME, MODE_PRIVATE)
                .edit()
                .putString(SpoofConfig.KEY_APP_LANGUAGE, normalized)
                .commit()
        }
        xposedService?.let { svc ->
            runCatching {
                svc.getRemotePreferences(PREF_NAME)
                    .edit()
                    .putString(SpoofConfig.KEY_APP_LANGUAGE, normalized)
                    .commit()
            }
        }
    }

    fun getActivePrefs(): SharedPreferences {
        xposedService?.let { svc ->
            try {
                return svc.getRemotePreferences(PREF_NAME)
            } catch (_: Throwable) {
            }
        }
        return createDeviceProtectedStorageContext().getSharedPreferences(PREF_NAME, MODE_PRIVATE)
    }

    fun clearDexKitCache(): Boolean {
        var cleared = false
        xposedService?.let { svc ->
            runCatching {
                svc.getRemotePreferences(CACHE_PREF_NAME).edit().clear().commit()
                cleared = true
            }
        }
        runCatching {
            createDeviceProtectedStorageContext()
                .getSharedPreferences(CACHE_PREF_NAME, MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            cleared = true
        }
        return cleared
    }
}
