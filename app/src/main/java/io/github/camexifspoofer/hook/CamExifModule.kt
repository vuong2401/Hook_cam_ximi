package io.github.camexifspoofer.hook

import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONObject
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

class CamExifModule : XposedModule() {

    companion object {
        private const val TAG = "CamExifSpoofer"
        private const val TARGET_PKG = "com.android.camera"
        private const val CACHE_PREF_NAME = "cam_exif_dex_cache"
    }

    private val installed = AtomicBoolean(false)

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PKG) {
            runCatching { detach() }
            return
        }
        if (!installed.compareAndSet(false, true)) return

        val appInfo = param.applicationInfo
        val apkPath = appInfo.sourceDir
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val pmField = appInfo.javaClass.getField("longVersionCode")
                pmField.getLong(appInfo)
            }.getOrDefault(0L)
        } else 0L

        val cachePrefs = runCatching { getRemotePreferences(CACHE_PREF_NAME) }.getOrNull()
        val targets = DexResolver.resolve(apkPath, versionCode, param.classLoader, cachePrefs)

        installExifHooks(targets)
        installWatermarkHooks(targets)
        Log.i(TAG, "Hooks installed for $TARGET_PKG")
    }

    private fun readConfig(): SpoofConfig {
        val prefs: SharedPreferences = runCatching {
            getRemotePreferences(CamExifApp.PREF_NAME)
        }.getOrNull() ?: return SpoofConfig(enabled = false)
        return SpoofConfig.fromPrefs(prefs)
    }

    private fun installExifHooks(targets: ResolvedTargets) {
        val setAttr = targets.exifSetAttrMethod ?: return
        val removeAttr = targets.exifRemoveAttrMethod
        val getAttr = targets.exifGetAttrMethod

        val applyToExif: (Any) -> Unit = { exifObj ->
            val cfg = readConfig()
            if (cfg.enabled) {
                runCatching {
                    applyExifSpoof(exifObj, cfg, setAttr, removeAttr, getAttr)
                }.onFailure {
                    Log.e(TAG, "applyExifSpoof failed", it)
                }
            }
        }

        targets.exifSyncMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    chain.thisObject?.let(applyToExif)
                    chain.proceed()
                }
        }

        targets.exifWriteBytesMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    chain.thisObject?.let(applyToExif)
                    chain.proceed()
                }
        }
    }

    private fun installWatermarkHooks(targets: ResolvedTargets) {
        // 1. Watermark device name: J0(String deviceLogo, String deviceName, boolean ...)
        // Rule 3.3: Always clear deviceLogo and print only clean deviceName (no duplicate brand)
        targets.wmSetDeviceMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()
                    val cleanName = cfg.resolveWatermarkDeviceName()
                    if (cleanName.isEmpty()) return@intercept chain.proceed()

                    val newArgs = chain.args.toTypedArray()
                    if (newArgs.size >= 2) {
                        newArgs[0] = ""
                        newArgs[1] = cleanName
                    }
                    chain.proceed(newArgs)
                }
        }

        // 2. Watermark optical params (MixTextView): E0(int focal, int iso, String mixId, String speed, float aperture)
        targets.wmSetMixExifMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled || !cfg.customOpticalEnabled) return@intercept chain.proceed()
                    val newArgs = chain.args.toTypedArray()
                    if (newArgs.size >= 5) {
                        cfg.focalLength35mm.trim().toIntOrNull()?.let { newArgs[0] = it }
                        cfg.iso.trim().toIntOrNull()?.let { newArgs[1] = it }
                        cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                            newArgs[3] = formatSpeedForWatermark(raw)
                        }
                        cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toFloatOrNull()?.let {
                            newArgs[4] = it
                        }
                    }
                    chain.proceed(newArgs)
                }
        }

        // 3. Watermark optical params (Standard Leica view): v0(int focal, String speed, float aperture, int iso)
        targets.wmSetStdExifMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled || !cfg.customOpticalEnabled) return@intercept chain.proceed()
                    val newArgs = chain.args.toTypedArray()
                    if (newArgs.size >= 4) {
                        cfg.focalLength35mm.trim().toIntOrNull()?.let { newArgs[0] = it }
                        cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                            newArgs[1] = formatSpeedForWatermark(raw)
                        }
                        cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toFloatOrNull()?.let {
                            newArgs[2] = it
                        }
                        cfg.iso.trim().toIntOrNull()?.let { newArgs[3] = it }
                    }
                    chain.proceed(newArgs)
                }
        }
    }

    private fun applyExifSpoof(
        exifObj: Any,
        cfg: SpoofConfig,
        setAttr: Method,
        removeAttr: Method?,
        getAttr: Method?
    ) {
        fun setTag(tag: String, value: String) {
            runCatching { setAttr.invoke(exifObj, tag, value) }
        }

        fun removeTag(tag: String) {
            removeAttr?.let { runCatching { it.invoke(exifObj, tag) } }
        }

        fun applyOptionalTag(tag: String, mode: TagMode, value: String) {
            when (mode) {
                TagMode.KEEP -> Unit
                TagMode.CUSTOM -> if (value.isNotBlank()) setTag(tag, value.trim())
                TagMode.REMOVE -> removeTag(tag)
            }
        }

        // 1. Core Device Make & Model
        if (cfg.make.isNotBlank()) {
            setTag("Make", cfg.make.trim())
        }
        if (cfg.model.isNotBlank()) {
            setTag("Model", cfg.model.trim())
        }

        // 2. XiaomiProduct & Xiaomi tags (default: keep Leica + Gallery edit support)
        if (cfg.stripXiaomiTags) {
            removeTag("XiaomiProduct")
            removeTag("themeCustomize")
            removeTag("MakerNote")
            removeTag("XiaomiComment")
        } else {
            if (cfg.model.isNotBlank()) {
                setTag("XiaomiProduct", cfg.model.trim())
            }
        }

        // 3. Sync watermark name inside XiaomiAuxiliaryInfo (0x889E) while keeping Leica filterName/cvLensName
        val wmName = cfg.resolveWatermarkDeviceName()
        if (wmName.isNotEmpty() && getAttr != null) {
            val auxRaw = runCatching { getAttr.invoke(exifObj, "XiaomiAuxiliaryInfo") as? String }.getOrNull()
            if (!auxRaw.isNullOrBlank() && auxRaw.trim().startsWith("{")) {
                runCatching {
                    val json = JSONObject(auxRaw)
                    json.put("waterLogo", "")
                    json.put("waterName", wmName)
                    setTag("XiaomiAuxiliaryInfo", json.toString())
                }
            }
        }

        // 4. Optional Camera Optical Parameters (only when toggle is ON)
        if (cfg.customOpticalEnabled) {
            cfg.focalLength35mm.trim().toIntOrNull()?.let { f35 ->
                setTag("FocalLengthIn35mmFilm", f35.toString())
            }
            cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toDoubleOrNull()?.let { fNum ->
                setTag("FNumber", fNum.toString())
            }
            cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                parseExposureToSeconds(raw)?.let { sec ->
                    setTag("ExposureTime", sec)
                }
            }
            cfg.iso.trim().toIntOrNull()?.let { isoVal ->
                setTag("PhotographicSensitivity", isoVal.toString())
                setTag("ISOSpeedRatings", isoVal.toString())
            }
        }

        // 5. Optional GPS removal
        if (cfg.stripGps) {
            listOf(
                "GPSLatitude", "GPSLatitudeRef",
                "GPSLongitude", "GPSLongitudeRef",
                "GPSAltitude", "GPSAltitudeRef",
                "GPSTimeStamp", "GPSDateStamp",
                "GPSProcessingMethod"
            ).forEach(::removeTag)
        }

        // 6. Extended EXIF tags
        applyOptionalTag("Software", cfg.softwareMode, cfg.softwareValue)
        applyOptionalTag("LensMake", cfg.lensMakeMode, cfg.lensMakeValue)
        applyOptionalTag("LensModel", cfg.lensModelMode, cfg.lensModelValue)
        applyOptionalTag("Artist", cfg.artistMode, cfg.artistValue)
        applyOptionalTag("Copyright", cfg.copyrightMode, cfg.copyrightValue)
        applyOptionalTag("UserComment", cfg.userCommentMode, cfg.userCommentValue)
    }

    private fun formatSpeedForWatermark(raw: String): String {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
        return if (cleaned.isEmpty()) "" else "${cleaned}s"
    }

    private fun parseExposureToSeconds(raw: String): String? {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
        if (cleaned.contains("/")) {
            val parts = cleaned.split("/")
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull() ?: return null
                if (d != 0.0) return (n / d).toString()
            }
            return null
        }
        return cleaned.toDoubleOrNull()?.toString()
    }
}
