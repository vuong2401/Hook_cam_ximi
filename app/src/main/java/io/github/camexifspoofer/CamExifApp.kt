package io.github.camexifspoofer

import android.app.Application
import android.content.SharedPreferences
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import io.github.camexifspoofer.model.SpoofConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList

class CamExifApp : Application() {

    companion object {
        private const val TAG = "CamExifApp"
        const val PREF_NAME = "cam_exif_config"
        const val UI_PREF_NAME = "cam_exif_ui_prefs"
        const val KEY_THEME_MODE = "theme_mode"

        const val THEME_SYSTEM = 0
        const val THEME_DARK = 1
        const val THEME_LIGHT = 2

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

        fun applyThemeMode(mode: Int) {
            val nightMode = when (mode) {
                THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
            AppCompatDelegate.setDefaultNightMode(nightMode)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val uiPrefs = getSharedPreferences(UI_PREF_NAME, MODE_PRIVATE)
        applyThemeMode(uiPrefs.getInt(KEY_THEME_MODE, THEME_SYSTEM))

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

    private fun syncLocalToRemote(service: XposedService) {
        try {
            val dpCtx = createDeviceProtectedStorageContext()
            val local = dpCtx.getSharedPreferences(PREF_NAME, MODE_PRIVATE)
            val remote = service.getRemotePreferences(PREF_NAME)
            if (!remote.contains(SpoofConfig.KEY_ENABLED) && local.contains(SpoofConfig.KEY_ENABLED)) {
                val cfg = SpoofConfig.fromPrefs(local)
                cfg.saveTo(remote)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Skip initial local->remote sync", t)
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
}
