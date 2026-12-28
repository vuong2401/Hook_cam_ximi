// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.location.Location
import android.util.Log
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.round

class CamExifModule : XposedModule() {

    companion object {
        private const val TAG = "CamExifSpoofer"
        private const val TARGET_PKG = "com.android.camera"
        private const val CACHE_PREF_NAME = "cam_exif_dex_cache"

        private val DMS_PAIR_REGEX = Regex(
            """\d+°\s*\d+['′]\s*\d+(?:\.\d+)?["″]\s*[NS][\s,;]+\d+°\s*\d+['′]\s*\d+(?:\.\d+)?["″]\s*[EW]"""
        )
        private val DMS_SINGLE_REGEX = Regex(
            """\d+°\s*\d+['′]\s*\d+(?:\.\d+)?["″]\s*[NSEW]"""
        )
        private val DUP_SHOT_ON_REGEX = Regex(
            """^(?:SHOT\s+ON\s+)+""",
            RegexOption.IGNORE_CASE
        )

        private val GPS_EXIF_TAGS = listOf(
            "GPSVersionID",
            "GPSLatitude", "GPSLatitudeRef",
            "GPSLongitude", "GPSLongitudeRef",
            "GPSAltitude", "GPSAltitudeRef",
            "GPSTimeStamp", "GPSDateStamp",
            "GPSSatellites", "GPSStatus", "GPSMeasureMode", "GPSDOP",
            "GPSSpeedRef", "GPSSpeed",
            "GPSTrackRef", "GPSTrack",
            "GPSImgDirectionRef", "GPSImgDirection",
            "GPSMapDatum",
            "GPSDestLatitudeRef", "GPSDestLatitude",
            "GPSDestLongitudeRef", "GPSDestLongitude",
            "GPSDestBearingRef", "GPSDestBearing",
            "GPSDestDistanceRef", "GPSDestDistance",
            "GPSProcessingMethod", "GPSAreaInformation",
            "GPSDifferential", "GPSHPositioningError"
        )
    }

    private val installed = AtomicBoolean(false)
    private val hookedMethodKeys = ConcurrentHashMap.newKeySet<String>()

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PKG) {
            runCatching { detach() }
            return
        }
        if (!installed.compareAndSet(false, true)) return

        val apkPath = param.applicationInfo.sourceDir
        val identity = runCatching { DexResolver.readApkIdentity(apkPath, TARGET_PKG) }
            .getOrElse { ApkIdentity(0L, "", "") }
        val cachePrefs = runCatching { getRemotePreferences(CACHE_PREF_NAME) }.getOrNull()
        val targets = runCatching {
            DexResolver.resolve(apkPath, identity, param.classLoader, cachePrefs)
        }.getOrElse { t ->
            Log.e(TAG, "DexResolver.resolve failed", t)
            ResolvedTargets(
                null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null,
                emptyList(), emptyList(), emptyList(), null
            )
        }

        runCatching { installExifHooks(targets) }
            .onFailure { Log.e(TAG, "installExifHooks failed", it) }
        runCatching { installCloudWaterHooks(targets) }
            .onFailure { Log.w(TAG, "installCloudWaterHooks failed", it) }
        runCatching { installWatermarkHooks(targets) }
            .onFailure { Log.w(TAG, "installWatermarkHooks failed", it) }

        Thread({
            runCatching {
                val extra = DexResolver.resolveExtraWatermarkAndHalTargets(
                    apkPath,
                    identity,
                    param.classLoader,
                    cachePrefs,
                    targets
                )
                installMiviHalHooks(extra.miviHalMethods)
                installElementSerializeHooks(extra.wmSubSerializeMethods, targets)
                installCanvasDrawHooks(extra.wmSubCanvasDrawMethods, targets)
                installLocationSetterHooks(extra.wmSubLocationMethods)
                installStringLocationHooks(extra.wmStringLocationMethods)
            }.onFailure {
                Log.w(TAG, "Extra watermark init skipped", it)
            }
        }, "CamExifExtraInit").start()

        Log.i(
            TAG,
            "Hooks installed for $TARGET_PKG (fp=${identity.fingerprint}, " +
                "exifSet=${targets.exifSetAttrMethod != null}, exifWrite=${targets.exifWriteBytesMethod != null}, " +
                "exifSync=${targets.exifSyncMethod != null}, icon=${targets.wmEnableIconMethod != null}, " +
                "textSer=${targets.wmTextSerializeMethod != null}, imgSer=${targets.wmImgSerializeMethod != null}, " +
                "nativeLoad=${targets.wmNativeImgLoadMethod != null}, classicWm=${targets.wmClassicTextMethod != null}, " +
                "cloudLoc=${targets.wmSaveLocUserConfigMethod != null}, cloudZip=${targets.wmCloudZipMethod != null}, " +
                "cloudSeg=${targets.cloudWaterSetBytesMethod != null}, " +
                "renderEntries=${targets.wmRenderEntryMethods.size}, canvasDraw=${targets.wmCanvasDrawMethods.size}, " +
                "wmLoc=${targets.wmLocationMethods.size})"
        )
    }

    private fun methodKey(m: Method): String {
        val params = m.parameterTypes.joinToString(",") { it.name }
        return "${m.declaringClass.name}#${m.name}($params)"
    }

    private fun tryHook(m: Method, callback: (XposedInterface.Chain) -> Any?): Boolean {
        if (Modifier.isAbstract(m.modifiers) || Modifier.isNative(m.modifiers)) return false
        if (!hookedMethodKeys.add(methodKey(m))) return false
        return runCatching {
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain -> callback(chain) }
            true
        }.onFailure {
            hookedMethodKeys.remove(methodKey(m))
            Log.w(TAG, "Failed to hook ${methodKey(m)}", it)
        }.getOrDefault(false)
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
            tryHook(m) { chain ->
                chain.thisObject?.let(applyToExif)
                chain.proceed()
            }
        }

        targets.exifWriteBytesMethod?.let { m ->
            tryHook(m) { chain ->
                chain.thisObject?.let(applyToExif)
                chain.proceed()
            }
        }
    }

    private fun installCloudWaterHooks(targets: ResolvedTargets) {
        // 1. Block writing cached coordinates/addresses into WmUserConfig (LO5/d;->i) when stripGps=true
        targets.wmSaveLocUserConfigMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled || !cfg.stripGps) return@tryHook chain.proceed()

                val paramTypes = m.parameterTypes
                val newArgs = chain.args.toTypedArray()
                for (idx in newArgs.indices) {
                    val pType = paramTypes.getOrNull(idx)
                    when {
                        pType == Boolean::class.javaPrimitiveType || newArgs[idx] is Boolean -> newArgs[idx] = false
                        pType == Location::class.java || newArgs[idx] is Location -> newArgs[idx] = null
                        pType == String::class.java || newArgs[idx] is String -> newArgs[idx] = ""
                    }
                }
                chain.proceed(newArgs)
            }
        }

        // 2. Sanitize userConfig.json inside the CLOUD_WATER zip payload generated by watermark.a->J()[B
        // Must be hooked before wmRenderEntryMethods so tryHook registers this ZIP-sanitizing interceptor.
        targets.wmCloudZipMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled && (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps)) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                val ret = chain.proceed()
                if (cfg.enabled && cfg.stripGps && ret is ByteArray) {
                    return@tryHook sanitizeCloudWaterZipBytes(ret)
                }
                ret
            }
        }

        // 3. Defense-in-depth: sanitize APP5 CLOUD_WATER segment bytes on Lyf/d;->h([B)V before JPEG write
        targets.cloudWaterSetBytesMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled || !cfg.stripGps) return@tryHook chain.proceed()

                val raw = chain.args.getOrNull(0) as? ByteArray ?: return@tryHook chain.proceed()
                val sanitized = sanitizeCloudWaterZipBytes(raw)
                if (sanitized !== raw) {
                    val newArgs = chain.args.toTypedArray()
                    newArgs[0] = sanitized
                    return@tryHook chain.proceed(newArgs)
                }
                chain.proceed()
            }
        }
    }

    private fun isZipBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
    }

    private fun sanitizeCloudWaterZipBytes(rawZip: ByteArray): ByteArray {
        if (!isZipBytes(rawZip)) return rawZip
        return runCatching {
            var modified = false
            val baos = ByteArrayOutputStream(rawZip.size + 128)
            ZipInputStream(ByteArrayInputStream(rawZip)).use { zis ->
                ZipOutputStream(baos).use { zos ->
                    val scratch = ByteArray(4096)
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val entryName = entry.name
                        val outEntry = ZipEntry(entryName)
                        if (entry.time != -1L) {
                            outEntry.time = entry.time
                        }
                        zos.putNextEntry(outEntry)
                        if (!entry.isDirectory) {
                            val entryBytes = readCurrentZipEntryBytes(zis, scratch)
                            val isUserConfig = entryName == "userConfig.json" ||
                                entryName.endsWith("/userConfig.json")
                            if (isUserConfig) {
                                val rawStr = String(entryBytes, Charsets.UTF_8)
                                val updatedStr = runCatching {
                                    sanitizeCloudWaterUserConfigJson(rawStr)
                                }.getOrNull()
                                if (updatedStr != null) {
                                    zos.write(updatedStr.toByteArray(Charsets.UTF_8))
                                    modified = true
                                } else {
                                    zos.write(entryBytes)
                                }
                            } else {
                                zos.write(entryBytes)
                            }
                        }
                        zos.closeEntry()
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                    zos.finish()
                }
            }
            if (modified) {
                Log.d(TAG, "Sanitized CLOUD_WATER userConfig.json GPS fields (stripGps=true)")
                baos.toByteArray()
            } else {
                rawZip
            }
        }.getOrElse { t ->
            Log.w(TAG, "Failed to sanitize CLOUD_WATER zip payload", t)
            rawZip
        }
    }

    private fun readCurrentZipEntryBytes(zis: ZipInputStream, scratch: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val n = zis.read(scratch)
            if (n < 0) break
            if (n > 0) out.write(scratch, 0, n)
        }
        return out.toByteArray()
    }

    private fun sanitizeCloudWaterUserConfigJson(rawJson: String): String? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return null
        val json = JSONObject(trimmed)
        var changed = false

        fun forceString(key: String, target: String) {
            if (!json.has(key) || json.optString(key) != target) {
                json.put(key, target)
                changed = true
            }
        }

        forceString("location_data_latlng", "")
        forceString("location_data_address", "")
        forceString("location_data_complete_address", "")
        forceString("location_option", "location_off")

        if (json.has("last_tag_address") && json.optString("last_tag_address").isNotEmpty()) {
            json.put("last_tag_address", "")
            changed = true
        }

        val curLayout = json.optString("key_layout", "")
        if (curLayout.isEmpty() || curLayout == "layout" || curLayout.startsWith("layout_loc")) {
            if (curLayout != "layout_loc_off" || !json.has("key_layout")) {
                json.put("key_layout", "layout_loc_off")
                changed = true
            }
        }

        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            if (key.startsWith("mix_text_type_option_")) {
                val optVal = json.optString(key, "")
                if (optVal.startsWith("location", ignoreCase = true)) {
                    json.put(key, "off")
                    changed = true
                }
            } else {
                val v = json.opt(key)
                if (v is String && v.isNotEmpty() && containsDmsCoords(v)) {
                    json.put(key, stripDmsCoords(v))
                    changed = true
                }
            }
        }

        return if (changed) json.toString() else null
    }

    private fun installWatermarkHooks(targets: ResolvedTargets) {
        // 1. Watermark device name: J0(String deviceLogo, String deviceName, boolean ...)
        targets.wmSetDeviceMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                val cleanName = cfg.resolveWatermarkDeviceName()
                if (cleanName.isNotEmpty() || cfg.stripGps) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                if (cleanName.isEmpty()) return@tryHook chain.proceed()

                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) {
                    newArgs[0] = ""
                    newArgs[1] = cleanName
                }
                chain.proceed(newArgs)
            }
        }

        // 2. WmModelView.o(String logo, String name, boolean isCN, boolean upper)
        targets.wmModelUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                val cleanName = cfg.resolveWatermarkDeviceName()
                val modelView = chain.thisObject
                if (cleanName.isNotEmpty() || cfg.stripGps) {
                    modelView?.let { runCatching { sanitizeWatermarkTree(it, targets, cfg) } }
                }
                if (cleanName.isEmpty()) return@tryHook chain.proceed()

                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) {
                    newArgs[0] = ""
                    newArgs[1] = cleanName
                }
                val ret = chain.proceed(newArgs)

                if (modelView != null && extractViewId(modelView, targets) == "model") {
                    stripLeadingSpaceAndMargin(modelView, cleanName, targets)
                }
                ret
            }
        }

        // 2b. Clean serialized model text, optional EXIF template, and GPS nodes in vs.o.e(JSONArray, ...)
        targets.wmTextSerializeMethod?.let { m ->
            installElementSerializeHooks(listOf(m), targets)
        }

        // 3. Sanitize watermark layout tree right before any render/export method on watermark.a
        targets.wmRenderEntryMethods.forEach { renderMethod ->
            tryHook(renderMethod) { chain ->
                val cfg = readConfig()
                if (cfg.enabled && (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps)) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                val ret = chain.proceed()
                if (cfg.enabled && cfg.stripGps && ret is ByteArray) {
                    return@tryHook sanitizeCloudWaterZipBytes(ret)
                }
                ret
            }
        }

        // 4. Force mi_logo / location icon switch off when configured
        targets.wmEnableIconMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    val a0 = (chain.args.getOrNull(0) as? String).orEmpty()
                    val a1 = (chain.args.getOrNull(1) as? String).orEmpty()
                    val curEnabled = chain.args.getOrNull(2) as? Boolean
                    val disableLogo = cfg.resolveWatermarkDeviceName().isNotEmpty() &&
                        (isMiLogoKey(a0) || isMiLogoKey(a1))
                    val disableGps = cfg.stripGps && (isLocationOrGpsKey(a0) || isLocationOrGpsKey(a1))
                    if (curEnabled == true && (disableLogo || disableGps)) {
                        val newArgs = chain.args.toTypedArray()
                        if (newArgs.size >= 3) {
                            newArgs[2] = false
                        }
                        return@tryHook chain.proceed(newArgs)
                    }
                }
                chain.proceed()
            }
        }

        // 5. Skip MIVI JSON serialization for Xiaomi graphic logo (vs.g, id="logo") while keeping Leica intact
        targets.wmImgSerializeMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    val viewObj = chain.thisObject
                    if (viewObj != null) {
                        if (cfg.resolveWatermarkDeviceName().isNotEmpty() && isXiaomiLogoElement(viewObj, targets)) {
                            return@tryHook null
                        }
                        if (cfg.stripGps && isRemovableGpsNode(viewObj, targets)) {
                            return@tryHook null
                        }
                    }
                }
                chain.proceed()
            }
        }

        // 6. Block loading native_device_logo drawable on LDs/b;->f(Context, String)
        targets.wmNativeImgLoadMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                    val pathArg = (chain.args.getOrNull(1) as? String).orEmpty()
                    if (isXiaomiLogoPath(pathArg)) {
                        chain.thisObject?.let(::clearCachedGraphics)
                        return@tryHook null
                    }
                    val elem = chain.thisObject
                    if (elem != null && isXiaomiLogoElement(elem, targets)) {
                        clearCachedGraphics(elem)
                        return@tryHook null
                    }
                }
                chain.proceed()
            }
        }

        // 7. Safety net on Canvas draw methods of watermark render elements
        installCanvasDrawHooks(targets.wmCanvasDrawMethods, targets)

        // 8. Watermark optical params (MixTextView): E0(int focal, int iso, String mixId, String speed, float aperture)
        targets.wmSetMixExifMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                if (!cfg.customOpticalEnabled) return@tryHook chain.proceed()
                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 5) {
                    cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 }?.let { newArgs[0] = it }
                    SpoofConfig.parseClampedIso(cfg.iso)?.let { newArgs[1] = it }
                    cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                        formatSpeedForWatermark(raw).takeIf { it.isNotEmpty() }?.let { newArgs[3] = it }
                    }
                    cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toFloatOrNull()
                        ?.takeIf { it > 0f && it.isFinite() }
                        ?.let { newArgs[4] = it }
                }
                chain.proceed(newArgs)
            }
        }

        // 9. Watermark optical params (Standard Leica view): v0(int focal, String speed, float aperture, int iso)
        targets.wmSetStdExifMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                if (!cfg.customOpticalEnabled) return@tryHook chain.proceed()
                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 4) {
                    cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 }?.let { newArgs[0] = it }
                    cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                        formatSpeedForWatermark(raw).takeIf { it.isNotEmpty() }?.let { newArgs[1] = it }
                    }
                    cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toFloatOrNull()
                        ?.takeIf { it > 0f && it.isFinite() }
                        ?.let { newArgs[2] = it }
                    SpoofConfig.parseClampedIso(cfg.iso)?.let { newArgs[3] = it }
                }
                chain.proceed(newArgs)
            }
        }

        // 10. Intercept android.location.Location setters on com.xiaomi.cam.watermark.a
        installLocationSetterHooks(targets.wmLocationMethods)

        // 11. Classic non-Leica text watermark (e.g. "SHOT ON REDMI ..." / custom watermark text)
        targets.wmClassicTextMethod?.let { m ->
            tryHook(m) { chain ->
                val ret = chain.proceed()
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook ret
                val cleanName = cfg.resolveWatermarkDeviceName()
                if (cleanName.isEmpty()) return@tryHook ret
                cleanClassicWatermarkName(cleanName)
            }
        }
    }

    private fun cleanClassicWatermarkName(rawName: String): String {
        val trimmed = rawName.trim()
        return if (DUP_SHOT_ON_REGEX.containsMatchIn(trimmed)) {
            trimmed.replaceFirst(DUP_SHOT_ON_REGEX, "").trim().ifEmpty { trimmed }
        } else {
            trimmed
        }
    }

    private fun installElementSerializeHooks(methods: List<Method>, targets: ResolvedTargets) {
        for (m in methods) {
            if (m == targets.wmImgSerializeMethod) continue
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                val beforeLen = jsonArr?.length() ?: -1
                val ret = chain.proceed()

                if (jsonArr != null && beforeLen >= 0 && jsonArr.length() > beforeLen) {
                    val cleanName = cfg.resolveWatermarkDeviceName()
                    for (idx in (jsonArr.length() - 1) downTo beforeLen) {
                        val item = jsonArr.optJSONObject(idx) ?: continue
                        val itemId = item.optString("id")
                        if (itemId == "model" && cleanName.isNotEmpty()) {
                            item.put("text", cleanName)
                            item.put("margin_left", "0.0dp")
                        } else if (itemId == "exif" && cfg.customOpticalEnabled) {
                            val rawText = item.optString("text")
                            if (rawText.isNotEmpty()) {
                                item.put("text", patchExifTemplateText(rawText, cfg))
                            }
                        }
                        if (cfg.stripGps && sanitizeSerializedWatermarkItem(item) == 2) {
                            jsonArr.remove(idx)
                        }
                    }
                }
                ret
            }
        }
    }

    private fun installCanvasDrawHooks(methods: List<Method>, targets: ResolvedTargets) {
        for (drawMethod in methods) {
            tryHook(drawMethod) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    val elem = chain.thisObject
                    if (elem != null) {
                        if (cfg.resolveWatermarkDeviceName().isNotEmpty() && isXiaomiLogoElement(elem, targets)) {
                            return@tryHook null
                        }
                        if (cfg.stripGps) {
                            if (isRemovableGpsNode(elem, targets)) {
                                return@tryHook null
                            }
                            runCatching { stripDmsFieldsOnObject(elem) }
                        }
                    }
                }
                chain.proceed()
            }
        }
    }

    private fun installLocationSetterHooks(methods: List<Method>) {
        for (m in methods) {
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled && cfg.stripGps) {
                    if (m.returnType == Void.TYPE &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == Location::class.java
                    ) {
                        return@tryHook null
                    }
                }
                val ret = chain.proceed()
                if (cfg.enabled && cfg.stripGps) {
                    chain.thisObject?.let { runCatching { stripDmsFieldsOnObject(it) } }
                    if (ret is String && containsDmsCoords(ret)) {
                        return@tryHook stripDmsCoords(ret)
                    }
                }
                ret
            }
        }
    }

    private fun installStringLocationHooks(methods: List<Method>) {
        for (m in methods) {
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled || !cfg.stripGps) return@tryHook chain.proceed()

                val args = chain.args
                val hasLocKey = args.any { it is String && isLocationOrGpsKey(it) }
                var modified = false
                val newArgs = args.toTypedArray()

                for (i in newArgs.indices) {
                    val arg = newArgs[i]
                    if (arg is String && arg.isNotEmpty() && !isAssetOrFilePath(arg)) {
                        if (containsDmsCoords(arg)) {
                            val stripped = stripDmsCoords(arg)
                            if (stripped != arg) {
                                newArgs[i] = stripped
                                modified = true
                            }
                        } else if (hasLocKey && !isLocationOrGpsKey(arg)) {
                            newArgs[i] = ""
                            modified = true
                        }
                    } else if (hasLocKey && arg is Boolean && arg) {
                        newArgs[i] = false
                        modified = true
                    }
                }

                val ret = if (modified) chain.proceed(newArgs) else chain.proceed()
                if (ret is String && containsDmsCoords(ret)) {
                    return@tryHook stripDmsCoords(ret)
                }
                ret
            }
        }
    }

    private fun installMiviHalHooks(methods: List<Method>) {
        var count = 0
        for (m in methods) {
            val hooked = tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                val cleanName = cfg.resolveWatermarkDeviceName()
                if (cleanName.isEmpty() && !cfg.stripGps) return@tryHook chain.proceed()

                var modified = false
                val newArgs = chain.args.toTypedArray()
                for (i in newArgs.indices) {
                    when (val arg = newArgs[i]) {
                        is String -> {
                            val updated = runCatching {
                                sanitizeMiviHalJson(arg, cleanName, cfg.stripGps)
                            }.getOrDefault(arg)
                            if (updated != arg) {
                                newArgs[i] = updated
                                modified = true
                            }
                        }
                        is ByteArray -> {
                            val firstChar = firstNonWhitespaceByte(arg)
                            if (firstChar == '{'.code.toByte() || firstChar == '['.code.toByte()) {
                                val str = String(arg, Charsets.UTF_8)
                                val updated = runCatching {
                                    sanitizeMiviHalJson(str, cleanName, cfg.stripGps)
                                }.getOrDefault(str)
                                if (updated != str) {
                                    newArgs[i] = updated.toByteArray(Charsets.UTF_8)
                                    modified = true
                                }
                            }
                        }
                    }
                }

                val ret = if (modified) chain.proceed(newArgs) else chain.proceed()
                when (ret) {
                    is String -> runCatching { sanitizeMiviHalJson(ret, cleanName, cfg.stripGps) }.getOrDefault(ret)
                    is ByteArray -> {
                        val firstChar = firstNonWhitespaceByte(ret)
                        if (firstChar == '{'.code.toByte() || firstChar == '['.code.toByte()) {
                            val str = String(ret, Charsets.UTF_8)
                            val updated = runCatching {
                                sanitizeMiviHalJson(str, cleanName, cfg.stripGps)
                            }.getOrDefault(str)
                            if (updated != str) updated.toByteArray(Charsets.UTF_8) else ret
                        } else {
                            ret
                        }
                    }
                    else -> ret
                }
            }
            if (hooked) count++
        }
        if (count > 0) {
            Log.i(TAG, "Installed $count MIVI HAL watermark metadata hook(s)")
        }
    }

    private fun firstNonWhitespaceByte(bytes: ByteArray): Byte {
        for (b in bytes) {
            if (b != ' '.code.toByte() && b != '\t'.code.toByte() &&
                b != '\n'.code.toByte() && b != '\r'.code.toByte()
            ) {
                return b
            }
        }
        return 0
    }

    private fun sanitizeMiviHalJson(raw: String, cleanName: String, stripGps: Boolean): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return raw

        val hasWatermarkMeta = raw.contains("watermark_type") || raw.contains("cloud_json_name")
        val maybeHasGps = stripGps && (
            raw.contains("location", ignoreCase = true) ||
                raw.contains("gps", ignoreCase = true) ||
                raw.contains("latitude", ignoreCase = true) ||
                raw.contains("longitude", ignoreCase = true) ||
                containsDmsCoords(raw)
            )
        if (!hasWatermarkMeta && !maybeHasGps) return raw

        if (trimmed.startsWith("{")) {
            val json = JSONObject(trimmed)
            var changed = false
            if (cleanName.isNotEmpty() && hasWatermarkMeta) {
                if (json.has("logo") && json.optString("logo") != "") {
                    json.put("logo", "")
                    changed = true
                }
                if (json.has("name") && json.optString("name") != cleanName) {
                    json.put("name", cleanName)
                    changed = true
                }
                if (json.has("brand") && json.optString("brand") != cleanName) {
                    json.put("brand", cleanName)
                    changed = true
                }
            }
            if (stripGps && stripGpsFromJsonObject(json)) {
                changed = true
            }
            return if (changed) json.toString() else raw
        }

        val arr = JSONArray(trimmed)
        val changed = stripGps && stripGpsFromJsonArray(arr)
        return if (changed) arr.toString() else raw
    }

    /** Returns 0 if unchanged, 1 if modified in place, 2 if the entire item should be removed. */
    private fun sanitizeSerializedWatermarkItem(item: JSONObject): Int {
        val id = item.optString("id")
        if (isLocationOrGpsKey(id)) return 2

        var modified = false
        val rawText = item.optString("text")
        if (rawText.isNotEmpty() && containsDmsCoords(rawText)) {
            val stripped = stripDmsCoords(rawText)
            if (stripped.isEmpty()) return 2
            if (stripped != rawText) {
                item.put("text", stripped)
                modified = true
            }
        }
        if (stripGpsFromJsonObject(item)) {
            modified = true
        }
        return if (modified) 1 else 0
    }

    private fun stripGpsFromJsonObject(json: JSONObject): Boolean {
        var changed = false
        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            val value = json.opt(key) ?: continue
            if (isLocationOrGpsKey(key)) {
                when (value) {
                    is Boolean -> if (value) {
                        json.put(key, false)
                        changed = true
                    }
                    is String -> if (value.isNotEmpty()) {
                        json.put(key, "")
                        changed = true
                    }
                    else -> {
                        json.remove(key)
                        changed = true
                    }
                }
                continue
            }

            when (value) {
                is JSONObject -> if (stripGpsFromJsonObject(value)) changed = true
                is JSONArray -> if (stripGpsFromJsonArray(value)) changed = true
                is String -> {
                    val vTrim = value.trim()
                    if (vTrim.startsWith("{")) {
                        val nestedChanged = runCatching {
                            val nested = JSONObject(vTrim)
                            if (stripGpsFromJsonObject(nested)) {
                                json.put(key, nested.toString())
                                true
                            } else false
                        }.getOrDefault(false)
                        if (nestedChanged) changed = true
                    } else if (vTrim.startsWith("[")) {
                        val nestedChanged = runCatching {
                            val nested = JSONArray(vTrim)
                            if (stripGpsFromJsonArray(nested)) {
                                json.put(key, nested.toString())
                                true
                            } else false
                        }.getOrDefault(false)
                        if (nestedChanged) changed = true
                    } else if (containsDmsCoords(value)) {
                        json.put(key, stripDmsCoords(value))
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    private fun stripGpsFromJsonArray(arr: JSONArray): Boolean {
        var changed = false
        for (idx in (arr.length() - 1) downTo 0) {
            when (val elem = arr.opt(idx)) {
                is JSONObject -> {
                    when (sanitizeSerializedWatermarkItem(elem)) {
                        2 -> {
                            arr.remove(idx)
                            changed = true
                        }
                        1 -> changed = true
                    }
                }
                is JSONArray -> if (stripGpsFromJsonArray(elem)) changed = true
                is String -> if (containsDmsCoords(elem)) {
                    val stripped = stripDmsCoords(elem)
                    if (stripped.isEmpty()) arr.remove(idx) else arr.put(idx, stripped)
                    changed = true
                }
            }
        }
        return changed
    }

    private fun stripLeadingSpaceAndMargin(modelView: Any, cleanName: String, targets: ResolvedTargets) {
        val textBase = targets.wmTextBaseCls ?: modelView.javaClass.superclass
        if (textBase != null && textBase != Any::class.java && !isFrameworkClassName(textBase.name)) {
            for (f in textBase.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type != String::class.java) continue
                runCatching {
                    f.isAccessible = true
                    val v = f.get(modelView) as? String
                    if (v != null && v != cleanName && v.trim() == cleanName) {
                        f.set(modelView, cleanName)
                    }
                }
            }
        }

        targets.wmBaseCls?.let { baseCls ->
            runCatching {
                val f = baseCls.getDeclaredField("e")
                if (f.type == Float::class.javaPrimitiveType) {
                    f.isAccessible = true
                    if (f.getFloat(modelView) > 0f) {
                        f.setFloat(modelView, 0f)
                    }
                }
            }
        }
    }

    private fun patchExifTemplateText(rawText: String, cfg: SpoofConfig): String {
        var result = rawText
        cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 }?.let { f35 ->
            result = result.replace("@{focal}", f35.toString())
        }
        cfg.fNumber.trim().removePrefix("f/").removePrefix("F/")
            .takeIf { it.toFloatOrNull()?.let { f -> f > 0f && f.isFinite() } == true }
            ?.let { ap ->
                result = result.replace("@{aperture}", ap)
            }
        cfg.exposureTime.trim().removeSuffix("s").removeSuffix("S").takeIf { it.isNotEmpty() }?.let { sp ->
            result = result.replace("@{speed}", sp)
        }
        SpoofConfig.parseClampedIso(cfg.iso)?.let { isoVal ->
            result = result.replace("@{iso}", isoVal.toString())
        }
        return result
    }

    /**
     * Proactively disables mi_logo / location switches and removes Xiaomi logo or GPS location
     * leaf nodes from parent container lists/arrays before layout measurement & rendering.
     */
    private fun sanitizeWatermarkTree(root: Any, targets: ResolvedTargets, cfg: SpoofConfig) {
        val stripLogo = cfg.resolveWatermarkDeviceName().isNotEmpty()
        val stripGps = cfg.stripGps
        val enableIcon = targets.wmEnableIconMethod
        if (stripLogo && enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
            runCatching { enableIcon.invoke(root, "mi_logo", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "mi_logo_switch", "mi_logo", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo", false) }
        }

        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        visited.add(root)
        queue.addLast(root to 0)

        var removedLogoCount = 0
        var removedGpsCount = 0

        while (queue.isNotEmpty() && visited.size < 800) {
            val (curr, depth) = queue.removeFirst()
            if (depth > 14) continue

            val currId = if (stripGps) extractViewId(curr, targets) else ""
            val currIsLocNode = stripGps && isLocationOrGpsKey(currId)

            var cls: Class<*>? = curr.javaClass
            while (cls != null && cls != Any::class.java) {
                val clsName = cls.name
                if (isFrameworkClassName(clsName)) break

                for (field in cls.declaredFields) {
                    if (Modifier.isStatic(field.modifiers) || field.type.isPrimitive) continue

                    if (stripGps && field.type == Location::class.java) {
                        runCatching {
                            field.isAccessible = true
                            if (field.get(curr) != null) {
                                field.set(curr, null)
                            }
                        }
                        continue
                    }

                    val value = runCatching {
                        field.isAccessible = true
                        field.get(curr)
                    }.getOrNull() ?: continue

                    if (value is String) {
                        if (stripGps && value.isNotEmpty()) {
                            if (currIsLocNode && value != currId && !isAssetOrFilePath(value)) {
                                runCatching { field.set(curr, "") }
                            } else if (containsDmsCoords(value) && value != currId) {
                                val stripped = stripDmsCoords(value)
                                if (stripped != value) {
                                    runCatching { field.set(curr, stripped) }
                                }
                            }
                        }
                        continue
                    }

                    when (value) {
                        is List<*> -> {
                            val matching = value.filterNotNull().filter { elem ->
                                shouldRemoveTreeNode(elem, targets, stripLogo, stripGps)
                            }
                            if (matching.isNotEmpty()) {
                                matching.forEach { elem ->
                                    clearCachedGraphics(elem)
                                    if (stripGps && isRemovableGpsNode(elem, targets)) {
                                        clearGpsLeafFields(elem, targets)
                                        removedGpsCount++
                                    } else {
                                        removedLogoCount++
                                    }
                                }
                                var mutated = false
                                if (value is MutableList<*>) {
                                    mutated = runCatching {
                                        val iter = value.iterator()
                                        var anyRemoved = false
                                        while (iter.hasNext()) {
                                            val e = iter.next()
                                            if (e != null && shouldRemoveTreeNode(e, targets, stripLogo, stripGps)) {
                                                iter.remove()
                                                anyRemoved = true
                                            }
                                        }
                                        anyRemoved
                                    }.getOrDefault(false)
                                }
                                if (!mutated) {
                                    val filtered = ArrayList(value.filter { elem ->
                                        elem == null || !shouldRemoveTreeNode(elem, targets, stripLogo, stripGps)
                                    })
                                    runCatching { field.set(curr, filtered) }
                                }
                                if (stripLogo && enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
                                    val parentId = currId.ifEmpty { extractViewId(curr, targets) }
                                    if (parentId.isNotEmpty()) {
                                        runCatching { enableIcon.invoke(root, parentId, "mi_logo_switch", false) }
                                        runCatching { enableIcon.invoke(root, parentId, "mi_logo", false) }
                                    }
                                }
                            }
                            if (depth < 14) {
                                for (elem in value) {
                                    if (elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                        }
                        is MutableCollection<*> -> {
                            runCatching {
                                val iter = value.iterator()
                                while (iter.hasNext()) {
                                    val elem = iter.next()
                                    if (elem != null && shouldRemoveTreeNode(elem, targets, stripLogo, stripGps)) {
                                        clearCachedGraphics(elem)
                                        if (stripGps && isRemovableGpsNode(elem, targets)) {
                                            clearGpsLeafFields(elem, targets)
                                            removedGpsCount++
                                        } else {
                                            removedLogoCount++
                                        }
                                        iter.remove()
                                    }
                                }
                            }
                            if (depth < 14) {
                                for (elem in value) {
                                    if (elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                        }
                        is Map<*, *> -> {
                            if (depth < 14) {
                                for (elem in value.values) {
                                    if (elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                        if (shouldRemoveTreeNode(elem, targets, stripLogo, stripGps)) {
                                            clearCachedGraphics(elem)
                                            if (stripGps && isRemovableGpsNode(elem, targets)) {
                                                clearGpsLeafFields(elem, targets)
                                            }
                                        }
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                        }
                        else -> {
                            val valType = value.javaClass
                            if (valType.isArray && !valType.componentType!!.isPrimitive) {
                                val len = ReflectArray.getLength(value)
                                val kept = ArrayList<Any?>(len)
                                var arrayChanged = false
                                for (i in 0 until len) {
                                    val elem = ReflectArray.get(value, i)
                                    if (elem != null && shouldRemoveTreeNode(elem, targets, stripLogo, stripGps)) {
                                        clearCachedGraphics(elem)
                                        if (stripGps && isRemovableGpsNode(elem, targets)) {
                                            clearGpsLeafFields(elem, targets)
                                            removedGpsCount++
                                        } else {
                                            removedLogoCount++
                                        }
                                        arrayChanged = true
                                    } else {
                                        kept.add(elem)
                                        if (depth < 14 && elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                            queue.addLast(elem to (depth + 1))
                                        }
                                    }
                                }
                                if (arrayChanged) {
                                    runCatching {
                                        val newArr = ReflectArray.newInstance(valType.componentType!!, kept.size)
                                        for (i in kept.indices) {
                                            ReflectArray.set(newArr, i, kept[i])
                                        }
                                        field.set(curr, newArr)
                                    }
                                }
                            } else if (depth < 14 && shouldTraverseObject(value) && visited.add(value)) {
                                if (shouldRemoveTreeNode(value, targets, stripLogo, stripGps)) {
                                    clearCachedGraphics(value)
                                    if (stripGps && isRemovableGpsNode(value, targets)) {
                                        clearGpsLeafFields(value, targets)
                                    }
                                }
                                queue.addLast(value to (depth + 1))
                            }
                        }
                    }
                }
                cls = cls.superclass
            }
        }

        if (removedLogoCount > 0 || removedGpsCount > 0) {
            Log.i(TAG, "Sanitized watermark layout (logoRemoved=$removedLogoCount, gpsRemoved=$removedGpsCount)")
        }
    }

    private fun shouldRemoveTreeNode(
        elem: Any,
        targets: ResolvedTargets,
        stripLogo: Boolean,
        stripGps: Boolean
    ): Boolean {
        if (stripLogo && isRemovableXiaomiLogoNode(elem, targets)) return true
        if (stripGps && isRemovableGpsNode(elem, targets)) return true
        return false
    }

    private fun isRemovableGpsNode(elem: Any, targets: ResolvedTargets): Boolean {
        if (!shouldTraverseObject(elem)) return false
        if (targets.wmCls?.isInstance(elem) == true) return false
        if (targets.wmModelCls?.isInstance(elem) == true) return false
        if (isContainerWithChildViews(elem, targets)) return false

        val nodeId = extractViewId(elem, targets)
        if (isLocationOrGpsKey(nodeId)) return true

        val strings = collectStringFields(elem)
        if (strings.isEmpty()) return false
        return strings.any { str ->
            str != nodeId && containsDmsCoords(str) && stripDmsCoords(str).isEmpty()
        }
    }

    private fun clearGpsLeafFields(node: Any, targets: ResolvedTargets) {
        val nodeId = extractViewId(node, targets)
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                runCatching {
                    f.isAccessible = true
                    if (f.type == Location::class.java) {
                        f.set(node, null)
                    } else if (f.type == String::class.java) {
                        val v = f.get(node) as? String
                        if (!v.isNullOrEmpty() && v != nodeId && !isAssetOrFilePath(v)) {
                            f.set(node, "")
                        }
                    }
                }
            }
            cls = cls.superclass
        }
    }

    private fun stripDmsFieldsOnObject(obj: Any) {
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type == Location::class.java) {
                    runCatching {
                        f.isAccessible = true
                        if (f.get(obj) != null) f.set(obj, null)
                    }
                } else if (f.type == String::class.java) {
                    runCatching {
                        f.isAccessible = true
                        val v = f.get(obj) as? String
                        if (!v.isNullOrEmpty() && containsDmsCoords(v)) {
                            val stripped = stripDmsCoords(v)
                            if (stripped != v) f.set(obj, stripped)
                        }
                    }
                }
            }
            cls = cls.superclass
        }
    }

    private fun isRemovableXiaomiLogoNode(elem: Any, targets: ResolvedTargets): Boolean {
        if (!shouldTraverseObject(elem)) return false
        if (targets.wmCls?.isInstance(elem) == true) return false
        if (targets.wmModelCls?.isInstance(elem) == true) return false

        val isKnownImgLeaf = targets.wmImgCls?.isInstance(elem) == true ||
            targets.wmNativeCls?.isInstance(elem) == true

        // Never delete a container/group view that holds child views
        if (!isKnownImgLeaf && isContainerWithChildViews(elem, targets)) {
            return false
        }

        return isXiaomiLogoElement(elem, targets)
    }

    private fun isContainerWithChildViews(elem: Any, targets: ResolvedTargets): Boolean {
        var cls: Class<*>? = elem.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                val v = runCatching {
                    f.isAccessible = true
                    f.get(elem)
                }.getOrNull() ?: continue

                if (v is Collection<*> && v.isNotEmpty()) {
                    val hasChildView = v.any { item ->
                        item != null && (
                            targets.wmBaseCls?.isInstance(item) == true ||
                                targets.wmModelCls?.isInstance(item) == true ||
                                targets.wmImgCls?.isInstance(item) == true ||
                                shouldTraverseObject(item)
                            )
                    }
                    if (hasChildView) return true
                }
            }
            cls = cls.superclass
        }
        return false
    }

    private fun isXiaomiLogoElement(elem: Any, targets: ResolvedTargets): Boolean {
        if (targets.wmModelCls?.isInstance(elem) == true) return false

        // Case A: WmImageView (vs.g) — read only authoritative ID & image paths, ignoring WCG field g.C ("leica_p3.webp")
        if (targets.wmImgCls?.isInstance(elem) == true) {
            val viewId = extractViewId(elem, targets)
            val imgPath = invokeStringGetter(elem, targets.wmImgGetPathMethod, targets.wmImgCls, "n")
            val defPath = invokeStringGetter(elem, targets.wmImgGetDefaultPathMethod, targets.wmImgCls, "p")
            val altPath = readDeclaredStringField(elem, targets.wmImgCls, "o")

            if (viewId.contains("leica", ignoreCase = true) ||
                imgPath.contains("leica", ignoreCase = true) ||
                defPath.contains("leica", ignoreCase = true) ||
                altPath.contains("leica", ignoreCase = true)
            ) {
                return false
            }

            if (viewId.equals("src_image_view", ignoreCase = true) ||
                viewId.contains("signature", ignoreCase = true) ||
                viewId.contains("custom_icon", ignoreCase = true) ||
                viewId.contains("avatar", ignoreCase = true) ||
                viewId.contains("weather", ignoreCase = true) ||
                imgPath.contains("custom_icon", ignoreCase = true) ||
                imgPath.contains("signature", ignoreCase = true)
            ) {
                return false
            }

            return viewId.equals("logo", ignoreCase = true) ||
                isXiaomiLogoString(viewId) ||
                isXiaomiLogoPath(imgPath) ||
                isXiaomiLogoPath(defPath)
        }

        // Case B: Other image / native elements (e.g. Ds.b)
        val strings = collectStringFields(elem)
        if (strings.isEmpty()) return false
        if (strings.any { it.contains("leica", ignoreCase = true) }) return false

        val nodeId = extractViewId(elem, targets)
            .ifEmpty { readDeclaredStringField(elem, elem.javaClass.superclass, "b") }
        if (nodeId.equals("logo", ignoreCase = true)) return true

        return strings.any { isXiaomiLogoString(it) || isXiaomiLogoPath(it) }
    }

    private fun collectStringFields(elem: Any): List<String> {
        val result = ArrayList<String>(8)
        var cls: Class<*>? = elem.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type != String::class.java) continue
                val v = runCatching {
                    f.isAccessible = true
                    f.get(elem) as? String
                }.getOrNull()
                if (!v.isNullOrEmpty()) result.add(v)
            }
            cls = cls.superclass
        }
        return result
    }

    private fun invokeStringGetter(elem: Any, method: Method?, fieldCls: Class<*>?, fallbackField: String): String {
        if (method != null && method.declaringClass.isInstance(elem)) {
            val v = runCatching { method.invoke(elem) as? String }.getOrNull()
            if (!v.isNullOrEmpty()) return v
        }
        return readDeclaredStringField(elem, fieldCls, fallbackField)
    }

    private fun readDeclaredStringField(elem: Any, cls: Class<*>?, fieldName: String): String {
        if (cls == null || !cls.isInstance(elem)) return ""
        return runCatching {
            val f = cls.getDeclaredField(fieldName)
            f.isAccessible = true
            (f.get(elem) as? String).orEmpty()
        }.getOrDefault("")
    }

    private fun extractViewId(viewObj: Any, targets: ResolvedTargets): String {
        targets.wmBaseGetIdMethod?.let { m ->
            if (m.declaringClass.isInstance(viewObj)) {
                val id = runCatching { m.invoke(viewObj) as? String }.getOrNull()
                if (!id.isNullOrEmpty()) return id
            }
        }
        return readDeclaredStringField(viewObj, targets.wmBaseCls, "b")
    }

    private fun clearCachedGraphics(node: Any) {
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (Bitmap::class.java.isAssignableFrom(f.type) || Drawable::class.java.isAssignableFrom(f.type)) {
                    runCatching {
                        f.isAccessible = true
                        f.set(node, null)
                    }
                }
            }
            cls = cls.superclass
        }
    }

    private fun isMiLogoKey(raw: String): Boolean {
        if (raw.isEmpty() || raw.contains("leica", ignoreCase = true)) return false
        val s = raw.trim().lowercase()
        return s == "mi_logo" ||
            s == "mi_logo_switch" ||
            s == "device_logo" ||
            s == "device_logo_switch" ||
            s == "xiaomi_logo" ||
            s.contains("mi_logo") ||
            s.contains("native_device_logo")
    }

    private fun isXiaomiLogoString(raw: String): Boolean {
        if (raw.isEmpty() || raw.contains("leica", ignoreCase = true)) return false
        val s = raw.trim().lowercase()
        return s == "mi_logo" ||
            s == "mi_logo_switch" ||
            s == "native_device_logo" ||
            s == "device_logo" ||
            s == "xiaomi_logo" ||
            s.contains("native_device_logo") ||
            s.contains("mi_logo") ||
            s.contains("xiaomi_logo") ||
            s.endsWith("/device_logo.png") ||
            s.endsWith("/device_logo.webp") ||
            s.endsWith("/xiaomi.png") ||
            s.endsWith("/xiaomi.webp")
    }

    private fun isLocationOrGpsKey(raw: String): Boolean {
        if (raw.isEmpty()) return false
        val s = raw.trim().lowercase()
        if (s == "location_x" || s == "location_y") return false
        return s == "location" ||
            s == "gps" ||
            (s.contains("location") && !s.contains("alloc")) ||
            s.contains("gps") ||
            s == "latitude" ||
            s == "longitude"
    }

    private fun containsDmsCoords(raw: String): Boolean {
        return DMS_PAIR_REGEX.containsMatchIn(raw) || DMS_SINGLE_REGEX.containsMatchIn(raw)
    }

    private fun stripDmsCoords(raw: String): String {
        var cleaned = raw.replace(DMS_PAIR_REGEX, "")
        cleaned = cleaned.replace(DMS_SINGLE_REGEX, "")
        cleaned = cleaned.replace(Regex("""\s{2,}"""), " ").trim()
        cleaned = cleaned.trim('|', '·', ',', ';', '-', ' ').trim()
        return cleaned
    }

    private fun isAssetOrFilePath(raw: String): Boolean {
        val s = raw.trim().lowercase()
        return s.contains("/") ||
            s.endsWith(".png") ||
            s.endsWith(".webp") ||
            s.endsWith(".jpg") ||
            s.endsWith(".json") ||
            s.endsWith(".xml")
    }

    private fun isXiaomiLogoPath(raw: String): Boolean {
        if (raw.isEmpty() || raw.contains("leica", ignoreCase = true)) return false
        val s = raw.trim().lowercase()
        return s.contains("\${logo}") ||
            s.contains("xiaomi_black") ||
            s.contains("xiaomi_white") ||
            isXiaomiLogoString(s)
    }

    private fun shouldTraverseObject(obj: Any): Boolean {
        if (obj is CharSequence || obj is Number || obj is Boolean || obj is Enum<*> || obj is Class<*>) {
            return false
        }
        val name = obj.javaClass.name
        return !isFrameworkClassName(name)
    }

    private fun isFrameworkClassName(name: String): Boolean {
        return name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("kotlinx.") ||
            name.startsWith("android.") ||
            name.startsWith("androidx.") ||
            name.startsWith("dalvik.") ||
            name.startsWith("org.json.") ||
            name.startsWith("com.google.") ||
            name.startsWith("sun.") ||
            name.startsWith("jdk.") ||
            name.startsWith("io.reactivex.")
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
            if (removeAttr != null) {
                runCatching { removeAttr.invoke(exifObj, tag) }
            } else {
                runCatching { setAttr.invoke(exifObj, tag, null) }
            }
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
        val wmName = cfg.resolveWatermarkDeviceName()
        if (cfg.stripXiaomiTags) {
            removeTag("XiaomiProduct")
            removeTag("themeCustomize")
            removeTag("MakerNote")
            removeTag("XiaomiComment")
        } else {
            val productName = wmName.ifBlank { cfg.model.trim() }
            if (productName.isNotBlank()) {
                setTag("XiaomiProduct", productName)
            }
        }

        // 3. Sync watermark name & strip GPS inside XiaomiAuxiliaryInfo (0x889E) while keeping Leica filterName/cvLensName
        if ((wmName.isNotEmpty() || cfg.stripGps) && getAttr != null) {
            val auxRaw = runCatching { getAttr.invoke(exifObj, "XiaomiAuxiliaryInfo") as? String }.getOrNull()
            if (!auxRaw.isNullOrBlank() && auxRaw.trim().startsWith("{")) {
                runCatching {
                    val json = JSONObject(auxRaw)
                    var changed = false
                    if (wmName.isNotEmpty()) {
                        json.put("waterLogo", "")
                        json.put("waterName", wmName)
                        changed = true
                    }
                    if (cfg.stripGps && stripGpsFromJsonObject(json)) {
                        changed = true
                    }
                    if (changed) {
                        setTag("XiaomiAuxiliaryInfo", json.toString())
                    }
                }
            }
        }

        // 4. Optional Camera Optical Parameters (only when toggle is ON)
        if (cfg.customOpticalEnabled) {
            cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 }?.let { f35 ->
                setTag("FocalLengthIn35mmFilm", f35.toString())
                FocalLengthCalculator.computePhysicalFocalMm(f35, cfg.focalCalcMode)?.let { physicalMm ->
                    setTag("FocalLength", FocalLengthCalculator.toExifRational(physicalMm))
                }
            }
            cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").toDoubleOrNull()
                ?.takeIf { it > 0.0 && it.isFinite() }
                ?.let { fNum ->
                    setTag("FNumber", fNum.toString())
                    val apexAperture = 2.0 * (ln(fNum) / ln(2.0))
                    val safeApexAperture = apexAperture.coerceAtLeast(0.0)
                    val apexRational = formatRational(safeApexAperture, signed = false)
                    setTag("ApertureValue", apexRational)

                    val currentMaxRaw = getAttr?.let {
                        runCatching { it.invoke(exifObj, "MaxApertureValue") as? String }.getOrNull()
                    }
                    val currentMaxApex = parseExifRationalOrDouble(currentMaxRaw)
                    if (currentMaxApex == null || currentMaxApex > safeApexAperture) {
                        setTag("MaxApertureValue", apexRational)
                    }
                }
            cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                parseExposureToSeconds(raw)?.let { secStr ->
                    val sec = secStr.toDoubleOrNull()
                    if (sec != null && sec > 0.0 && sec.isFinite()) {
                        setTag("ExposureTime", secStr)
                        val apexShutter = -(ln(sec) / ln(2.0))
                        setTag("ShutterSpeedValue", formatRational(apexShutter, signed = true))
                    }
                }
            }
            SpoofConfig.parseClampedIso(cfg.iso)?.let { isoVal ->
                val isoStr = isoVal.toString()
                setTag("PhotographicSensitivity", isoStr)
                setTag("ISOSpeedRatings", isoStr)
                setTag("SensitivityType", "3")
                setTag("ISOSpeed", isoStr)
                setTag("RecommendedExposureIndex", isoStr)
            }
        }

        // 5. Complete EXIF GPS removal
        if (cfg.stripGps) {
            GPS_EXIF_TAGS.forEach(::removeTag)
        }

        // 6. Extended EXIF tags
        applyOptionalTag("Software", cfg.softwareMode, cfg.softwareValue)
        applyOptionalTag("LensMake", cfg.lensMakeMode, cfg.lensMakeValue)
        applyOptionalTag("LensModel", cfg.lensModelMode, cfg.lensModelValue)
        applyOptionalTag("Artist", cfg.artistMode, cfg.artistValue)
        applyOptionalTag("Copyright", cfg.copyrightMode, cfg.copyrightValue)
        applyOptionalTag("UserComment", cfg.userCommentMode, cfg.userCommentValue)
    }

    private fun formatRational(value: Double, signed: Boolean, scale: Long = 10000L): String {
        val clamped = if (signed) value else value.coerceAtLeast(0.0)
        val scaled = round(clamped * scale).toLong()
        if (scaled == 0L) return "0/1"
        val divisor = gcd(abs(scaled), scale)
        return "${scaled / divisor}/${scale / divisor}"
    }

    private fun gcd(a: Long, b: Long): Long {
        var x = a
        var y = b
        while (y != 0L) {
            val t = x % y
            x = y
            y = t
        }
        return if (x == 0L) 1L else x
    }

    private fun parseExifRationalOrDouble(raw: String?): Double? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.contains("/")) {
            val parts = s.split("/")
            if (parts.size == 2) {
                val n = parts[0].trim().toDoubleOrNull() ?: return null
                val d = parts[1].trim().toDoubleOrNull() ?: return null
                if (d != 0.0) {
                    return (n / d).takeIf { it.isFinite() }
                }
            }
            return null
        }
        return s.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun formatSpeedForWatermark(raw: String): String {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
        return if (cleaned.isEmpty()) "" else "${cleaned}s"
    }

    private fun parseExposureToSeconds(raw: String): String? {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
        return parseExifRationalOrDouble(cleaned)?.toString()
    }
}
