package io.github.camexifspoofer

import android.app.Application
import android.content.SharedPreferences
import android.util.Log
import io.github.camexifspoofer.model.SpoofConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList

class CamExifApp : Application() {

    companion object {
        private const val TAG = "CamExifApp"
        const val PREF_NAME = "cam_exif_config"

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
    }

    override fun onCreate() {
        super.onCreate()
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
