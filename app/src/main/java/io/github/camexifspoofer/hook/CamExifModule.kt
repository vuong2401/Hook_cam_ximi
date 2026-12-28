// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.location.Location
import android.util.Log
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.camexifspoofer.model.WatermarkLocationMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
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
    private val appContextRef = AtomicReference<Context?>(null)
    private val lastKnownLocation = AtomicReference<Location?>(null)
    private val baseModelTextScaleMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())
    private val baseDecorTextSizeMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())
    private val disabledByHideExifSet: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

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
        runCatching { installWatermarkLocationHooks(targets) }
            .onFailure { Log.w(TAG, "installWatermarkLocationHooks failed", it) }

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
                "locNorm=${targets.wmLocUtilGetNormalAddrMethod != null}, locGeo=${targets.wmGeocoderUpdateMethod != null}, " +
                "locSet=${targets.wmSetLocationMethod != null}, locLegacy=${targets.wmLegacyGeocoderGetMethod != null}, " +
                "exifSw=${targets.wmExifSwitchMethod != null}, exifView=${targets.wmExifViewUpdateMethod != null}, " +
                "textScale=${targets.wmTextScaleField != null}, " +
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

    private data class LocationReplacement(
        val displayText: String,
        val shortAddress: String,
        val fullAddress: String,
        val dmsCoords: String,
        val customMode: Boolean,
        val dmsMode: Boolean
    )

    private fun recordContext(ctx: Any?) {
        when (ctx) {
            is Application -> appContextRef.compareAndSet(null, ctx)
            is Context -> {
                val appCtx = runCatching { ctx.applicationContext }.getOrNull() ?: ctx
                appContextRef.compareAndSet(null, appCtx)
            }
        }
    }

    private fun resolveAppContext(candidate: Any? = null): Context? {
        recordContext(candidate)
        appContextRef.get()?.let { return it }
        val app = runCatching {
            val atCls = Class.forName("android.app.ActivityThread")
            atCls.getDeclaredMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()
        if (app != null) {
            recordContext(app)
        }
        return appContextRef.get()
    }

    private fun recordLocation(loc: Location?) {
        if (loc == null) return
        val lat = loc.latitude
        val lng = loc.longitude
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) return
        lastKnownLocation.set(Location(loc))
    }

    private fun shouldSpoofWatermarkLocation(cfg: SpoofConfig): Boolean {
        return cfg.enabled &&
            !cfg.stripGps &&
            cfg.resolvedWatermarkLocationMode() != WatermarkLocationMode.DEFAULT_ROM
    }

    private fun resolveLocationReplacement(
        cfg: SpoofConfig,
        ctxCandidate: Any? = null,
        locCandidate: Location? = null,
        fallbackLatlng: String? = null,
        fallbackAddr: String? = null
    ): LocationReplacement? {
        val mode = cfg.resolvedWatermarkLocationMode()
        if (mode == WatermarkLocationMode.DEFAULT_ROM) return null

        recordContext(ctxCandidate)
        recordLocation(locCandidate)
        LocationResolver.parseDmsToLocation(fallbackLatlng)?.let(::recordLocation)

        if (mode == WatermarkLocationMode.CUSTOM) {
            val custom = cfg.customLocationText.trim()
            val loc = locCandidate ?: lastKnownLocation.get()
            val dms = (loc?.let { LocationResolver.formatDms(it) }
                ?: fallbackLatlng?.trim()?.takeIf { !LocationResolver.containsCjk(it) }).orEmpty()
            if (custom.isNotEmpty()) {
                return LocationReplacement(
                    displayText = custom,
                    shortAddress = custom,
                    fullAddress = custom,
                    dmsCoords = dms,
                    customMode = true,
                    dmsMode = false
                )
            }
            if (dms.isNotEmpty() && (loc != null || LocationResolver.containsCjk(fallbackAddr))) {
                return LocationReplacement(
                    displayText = dms,
                    shortAddress = dms,
                    fullAddress = dms,
                    dmsCoords = dms,
                    customMode = false,
                    dmsMode = true
                )
            }
            return null
        }

        val loc = locCandidate ?: lastKnownLocation.get()
        if (mode == WatermarkLocationMode.DMS_COORDS) {
            val dms = (loc?.let { LocationResolver.formatDms(it) }
                ?: fallbackLatlng?.trim()?.takeIf { !LocationResolver.containsCjk(it) }).orEmpty()
            if (dms.isEmpty()) return null
            return LocationReplacement(
                displayText = dms,
                shortAddress = dms,
                fullAddress = dms,
                dmsCoords = dms,
                customMode = false,
                dmsMode = true
            )
        }

        if (loc == null) return null
        val ctx = resolveAppContext(ctxCandidate)
        val detail = cfg.resolvedWatermarkLocationDetail()
        val resolved = LocationResolver.resolve(ctx, loc, mode, detail)
        val chosen = resolved.pickAddress(detail).ifBlank { resolved.dmsCoords }
        if (chosen.isEmpty()) return null
        return LocationReplacement(
            displayText = chosen,
            shortAddress = resolved.shortAddress.ifBlank { chosen },
            fullAddress = resolved.fullAddress.ifBlank { chosen },
            dmsCoords = resolved.dmsCoords,
            customMode = false,
            dmsMode = false
        )
    }

    private fun installCloudWaterHooks(targets: ResolvedTargets) {
        // 1. Block writing coordinates/addresses into WmUserConfig (LO5/d;->i) when stripGps=true,
        //    and capture Location/Context when !stripGps.
        targets.wmSaveLocUserConfigMethod?.let { m ->
            tryHook(m) { chain ->
                recordContext(chain.args.firstOrNull { it is Context || it is Application })
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                if (!cfg.stripGps) {
                    val locArg = chain.args.firstOrNull { it is Location } as? Location
                    recordLocation(locArg)
                    if (shouldSpoofWatermarkLocation(cfg) && locArg == null) {
                        val isSupport = chain.args.getOrNull(1) as? Boolean ?: false
                        val cachedLoc = lastKnownLocation.get()
                        if (isSupport && cachedLoc != null) {
                            val locIdx = m.parameterTypes.indexOfFirst { it == Location::class.java }
                            if (locIdx >= 0) {
                                val newArgs = chain.args.toTypedArray()
                                newArgs[locIdx] = Location(cachedLoc)
                                return@tryHook chain.proceed(newArgs)
                            }
                        }
                    }
                    return@tryHook chain.proceed()
                }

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

        // 2. Sanitize/rewrite userConfig.json inside the CLOUD_WATER zip payload generated by watermark.a->J()[B
        // Must be hooked before wmRenderEntryMethods so tryHook registers this ZIP interceptor.
        targets.wmCloudZipMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                        }
                    } else {
                        chain.thisObject?.let { wmObj ->
                            runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                        }
                    }
                } else {
                    chain.thisObject?.let { wmObj ->
                        runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                    }
                }
                val ret = chain.proceed()
                if (cfg.enabled && ret is ByteArray &&
                    (cfg.stripGps || cfg.hideWatermarkExif || shouldSpoofWatermarkLocation(cfg))
                ) {
                    return@tryHook processCloudWaterZipBytes(ret, cfg)
                }
                ret
            }
        }

        // 3. Defense-in-depth: sanitize/rewrite APP5 CLOUD_WATER segment bytes on Lyf/d;->h([B)V before JPEG write
        targets.cloudWaterSetBytesMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled ||
                    (!cfg.stripGps && !cfg.hideWatermarkExif && !shouldSpoofWatermarkLocation(cfg))
                ) {
                    return@tryHook chain.proceed()
                }

                val raw = chain.args.getOrNull(0) as? ByteArray ?: return@tryHook chain.proceed()
                val processed = processCloudWaterZipBytes(raw, cfg)
                if (processed !== raw) {
                    val newArgs = chain.args.toTypedArray()
                    newArgs[0] = processed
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

    private fun processCloudWaterZipBytes(rawZip: ByteArray, cfg: SpoofConfig): ByteArray {
        if (!isZipBytes(rawZip)) return rawZip
        val stripGps = cfg.stripGps
        val hideExif = cfg.hideWatermarkExif
        val spoofLoc = !stripGps && shouldSpoofWatermarkLocation(cfg)
        if (!stripGps && !hideExif && !spoofLoc) return rawZip

        return runCatching {
            var modified = false
            val baos = ByteArrayOutputStream(rawZip.size + 256)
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
                                    var cur = rawStr
                                    var entryChanged = false
                                    val locPatched = when {
                                        stripGps -> sanitizeCloudWaterUserConfigJson(cur)
                                        spoofLoc -> rewriteCloudWaterLocationJson(cur, cfg)
                                        else -> null
                                    }
                                    if (locPatched != null) {
                                        cur = locPatched
                                        entryChanged = true
                                    }
                                    if (hideExif) {
                                        val exifPatched = applyHideExifToCloudWaterJson(cur)
                                        if (exifPatched != null) {
                                            cur = exifPatched
                                            entryChanged = true
                                        }
                                    }
                                    if (entryChanged) cur else null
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
                Log.d(
                    TAG,
                    "Patched CLOUD_WATER userConfig.json (stripGps=$stripGps, hideExif=$hideExif, locMode=${cfg.watermarkLocationMode})"
                )
                baos.toByteArray()
            } else {
                rawZip
            }
        }.getOrElse { t ->
            Log.w(TAG, "Failed to process CLOUD_WATER zip payload", t)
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

    private fun applyHideExifToCloudWaterJson(rawJson: String): String? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return null
        val json = JSONObject(trimmed)
        var changed = false

        if (!json.has("exif_switch") || json.optBoolean("exif_switch", true)) {
            json.put("exif_switch", false)
            changed = true
        }

        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            if (key.startsWith("mix_text_type_option_")) {
                val optVal = json.optString(key, "")
                if (optVal.equals("exif", ignoreCase = true) ||
                    optVal.startsWith("exif_", ignoreCase = true)
                ) {
                    json.put(key, "off")
                    changed = true
                }
            }
        }
        return if (changed) json.toString() else null
    }

    private fun rewriteCloudWaterLocationJson(rawJson: String, cfg: SpoofConfig): String? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return null
        val json = JSONObject(trimmed)
        var changed = false

        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }

        val locOpt = json.optString("location_option", "")
        val latlngStr = json.optString("location_data_latlng", "")
        val addrStr = json.optString("location_data_address", "")
        val completeStr = json.optString("location_data_complete_address", "")
        val lastTagStr = json.optString("last_tag_address", "")

        LocationResolver.parseDmsToLocation(latlngStr)?.let(::recordLocation)

        val mixLocActive = keys.any {
            it.startsWith("mix_text_type_option_") &&
                json.optString(it, "").startsWith("location", ignoreCase = true)
        }
        val locationDisplayOff = locOpt == "location_off" ||
            (locOpt.isEmpty() && latlngStr.isEmpty() && addrStr.isEmpty() && completeStr.isEmpty())

        if (locationDisplayOff && !mixLocActive) {
            for (k in listOf("location_data_address", "location_data_complete_address", "last_tag_address")) {
                if (json.has(k) && LocationResolver.containsCjk(json.optString(k, ""))) {
                    json.put(k, "")
                    changed = true
                }
            }
            return if (changed) json.toString() else null
        }

        val replacement = resolveLocationReplacement(
            cfg = cfg,
            ctxCandidate = null,
            locCandidate = null,
            fallbackLatlng = latlngStr,
            fallbackAddr = addrStr.ifEmpty { completeStr }.ifEmpty { lastTagStr }
        )

        if (replacement != null) {
            fun putIfDifferent(key: String, value: String) {
                if (!json.has(key) || json.optString(key) != value) {
                    json.put(key, value)
                    changed = true
                }
            }

            if (replacement.dmsMode) {
                putIfDifferent("location_data_latlng", replacement.dmsCoords)
                putIfDifferent("location_data_address", replacement.dmsCoords)
                putIfDifferent("location_data_complete_address", replacement.dmsCoords)
                if (json.has("last_tag_address") && lastTagStr.isNotEmpty()) {
                    putIfDifferent("last_tag_address", replacement.dmsCoords)
                }
                if (locOpt.isNotEmpty() && locOpt != "location_off" && locOpt != "location_latlng") {
                    json.put("location_option", "location_latlng")
                    changed = true
                }
                for (key in keys) {
                    if (key.startsWith("mix_text_type_option_") &&
                        json.optString(key, "").startsWith("location_address", ignoreCase = true)
                    ) {
                        json.put(key, "location_latlng")
                        changed = true
                    }
                }
            } else if (replacement.customMode) {
                if (replacement.dmsCoords.isNotEmpty()) {
                    putIfDifferent("location_data_latlng", replacement.dmsCoords)
                } else if (LocationResolver.containsCjk(latlngStr)) {
                    putIfDifferent("location_data_latlng", replacement.displayText)
                }
                putIfDifferent("location_data_address", replacement.displayText)
                putIfDifferent("location_data_complete_address", replacement.displayText)
                if (json.has("last_tag_address") && lastTagStr.isNotEmpty()) {
                    putIfDifferent("last_tag_address", replacement.displayText)
                }
                if (locOpt == "location_latlng" || locOpt == "location_latlng_switch") {
                    json.put("location_option", "location_address")
                    changed = true
                }
                for (key in keys) {
                    if (key.startsWith("mix_text_type_option_") &&
                        json.optString(key, "").startsWith("location_latlng", ignoreCase = true)
                    ) {
                        json.put(key, "location_address")
                        changed = true
                    }
                }
            } else {
                if (replacement.dmsCoords.isNotEmpty()) {
                    putIfDifferent("location_data_latlng", replacement.dmsCoords)
                }
                putIfDifferent("location_data_address", replacement.displayText)
                putIfDifferent("location_data_complete_address", replacement.displayText)
                if (json.has("last_tag_address") && lastTagStr.isNotEmpty()) {
                    putIfDifferent("last_tag_address", replacement.displayText)
                }
            }
        } else {
            val safeFallback = latlngStr.trim().takeIf { it.isNotEmpty() && !LocationResolver.containsCjk(it) }.orEmpty()
            for (k in listOf("location_data_address", "location_data_complete_address", "last_tag_address")) {
                val cur = json.optString(k, "")
                if (cur.isNotEmpty() && LocationResolver.containsCjk(cur)) {
                    json.put(k, safeFallback)
                    changed = true
                }
            }
        }

        for (key in keys) {
            if (key == "location_option" ||
                key == "location_data_latlng" ||
                key == "location_data_address" ||
                key == "location_data_complete_address" ||
                key == "last_tag_address" ||
                key.startsWith("mix_text_type_option_") ||
                !isLocationOrGpsKey(key)
            ) {
                continue
            }
            val v = json.opt(key)
            if (v is String && LocationResolver.containsCjk(v)) {
                json.put(key, replacement?.displayText.orEmpty())
                changed = true
            }
        }

        return if (changed) json.toString() else null
    }

    private fun installWatermarkHooks(targets: ResolvedTargets) {
        // 1. Watermark device name: J0(String deviceLogo, String deviceName, boolean ...)
        targets.wmSetDeviceMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                    }
                    return@tryHook chain.proceed()
                }
                val cleanName = cfg.resolveWatermarkDeviceName()
                if (cleanName.isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                } else {
                    chain.thisObject?.let { wmObj ->
                        runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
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
                val modelView = chain.thisObject
                if (!cfg.enabled) {
                    modelView?.let { runCatching { restoreModelTextScaleIfTracked(it, targets) } }
                    return@tryHook chain.proceed()
                }
                val cleanName = cfg.resolveWatermarkDeviceName()
                if (cleanName.isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                    modelView?.let { runCatching { sanitizeWatermarkTree(it, targets, cfg) } }
                }
                if (cleanName.isEmpty()) {
                    modelView?.let { runCatching { restoreModelTextScaleIfTracked(it, targets) } }
                    return@tryHook chain.proceed()
                }

                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) {
                    newArgs[0] = ""
                    newArgs[1] = cleanName
                }
                val ret = chain.proceed(newArgs)

                if (modelView != null &&
                    (targets.wmModelCls?.isInstance(modelView) == true || extractViewId(modelView, targets) == "model")
                ) {
                    stripLeadingSpaceAndMargin(modelView, cleanName, targets)
                    applyDeviceNameTextScale(modelView, cleanName, targets)
                }
                ret
            }
        }

        // 2a. Keep user font_scale slider in sync as the base scale without compounding
        targets.wmSaveFontScaleMethod?.let { m ->
            tryHook(m) { chain ->
                val newBase = (chain.args.getOrNull(0) as? Float)?.takeIf { it > 0f && it.isFinite() }
                val ret = chain.proceed()
                if (newBase != null) {
                    runCatching { updateTrackedModelBaseScale(newBase, targets) }
                }
                val cfg = readConfig()
                if (cfg.enabled) {
                    val cleanName = cfg.resolveWatermarkDeviceName()
                    if (cleanName.isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                        }
                    }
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
                if (cfg.enabled) {
                    if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                        }
                    } else {
                        chain.thisObject?.let { wmObj ->
                            runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                        }
                    }
                } else {
                    chain.thisObject?.let { wmObj ->
                        runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                    }
                }
                val ret = chain.proceed()
                if (cfg.enabled && ret is ByteArray &&
                    (cfg.stripGps || cfg.hideWatermarkExif || shouldSpoofWatermarkLocation(cfg))
                ) {
                    return@tryHook processCloudWaterZipBytes(ret, cfg)
                }
                ret
            }
        }

        // 3b. Enforce in-memory Exif node disable right after restoreFromUserConfig / saveExifSwitch
        targets.wmExifSwitchMethod?.let { m ->
            tryHook(m) { chain ->
                val ret = chain.proceed()
                val cfg = readConfig()
                if (cfg.enabled && cfg.hideWatermarkExif) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                ret
            }
        }

        // 3c. Block initial/runtime Exif string population on WmExifView.o(int, String, float, int)
        targets.wmExifViewUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (cfg.enabled && cfg.hideWatermarkExif) {
                    chain.thisObject?.let { viewObj ->
                        runCatching { disableAndClearExifNode(viewObj, targets) }
                    }
                    return@tryHook null
                }
                chain.proceed()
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
                if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                if (cfg.hideWatermarkExif) return@tryHook null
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
                if (cfg.resolveWatermarkDeviceName().isNotEmpty() || cfg.stripGps || cfg.hideWatermarkExif) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg) }
                    }
                }
                if (cfg.hideWatermarkExif) return@tryHook null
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

        // 9b. Optional Collage / Decoration text item (LDs/c;->e(LCs/a;)V) auto-scale for DEVICE_NAME
        targets.wmDecorTextUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val decorItem = chain.thisObject
                if (decorItem != null) {
                    val cfg = readConfig()
                    val cleanName = if (cfg.enabled) cfg.resolveWatermarkDeviceName() else ""
                    runCatching {
                        applyDecorDeviceNameScale(decorItem, chain.args.getOrNull(0), cfg.enabled, cleanName)
                    }
                }
                chain.proceed()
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

    private fun interceptTwoArgLocationSetter(chain: XposedInterface.Chain): Any? {
        val ctxArg = chain.args.getOrNull(0)
        recordContext(ctxArg)
        val cfg = readConfig()
        if (!cfg.enabled) return chain.proceed()

        val newArgs = chain.args.toTypedArray()
        if (cfg.stripGps) {
            if (newArgs.size >= 3) {
                newArgs[1] = ""
                newArgs[2] = ""
            }
            return chain.proceed(newArgs)
        }

        if (!shouldSpoofWatermarkLocation(cfg) || newArgs.size < 3) {
            return chain.proceed()
        }
        val rawLatlng = (newArgs[1] as? String).orEmpty()
        val rawAddr = (newArgs[2] as? String).orEmpty()
        if (rawLatlng.isBlank() && rawAddr.isBlank()) {
            return chain.proceed()
        }

        val replacement = resolveLocationReplacement(cfg, ctxArg, null, rawLatlng, rawAddr)
        if (replacement != null) {
            newArgs[1] = when {
                replacement.customMode -> replacement.displayText
                replacement.dmsMode -> replacement.dmsCoords
                else -> replacement.dmsCoords.ifEmpty { rawLatlng }
            }
            newArgs[2] = replacement.displayText
            return chain.proceed(newArgs)
        }

        var scrubbed = false
        if (LocationResolver.containsCjk(rawLatlng)) {
            newArgs[1] = ""
            scrubbed = true
        }
        if (LocationResolver.containsCjk(rawAddr)) {
            newArgs[2] = ""
            scrubbed = true
        }
        return if (scrubbed) chain.proceed(newArgs) else chain.proceed()
    }

    private fun installWatermarkLocationHooks(targets: ResolvedTargets) {
        // 1. WatermarkGeocoder (Lu5/c;->i(Location, Z, String, Z)V): runs on background thread
        targets.wmGeocoderUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val locArg = chain.args.firstOrNull { it is Location } as? Location
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                val thisObj = chain.thisObject
                if (cfg.stripGps) {
                    if (thisObj != null && populateKnownLu5cFields(thisObj, null, "", "", "", emptyList())) {
                        return@tryHook null
                    }
                    return@tryHook chain.proceed()
                }

                recordLocation(locArg)
                if (!shouldSpoofWatermarkLocation(cfg) || locArg == null) {
                    return@tryHook chain.proceed()
                }

                val replacement = resolveLocationReplacement(cfg, null, locArg)
                if (replacement != null && thisObj != null) {
                    val dms = replacement.dmsCoords.ifEmpty { LocationResolver.formatDms(locArg) }
                    val tagList = listOf(replacement.displayText, replacement.shortAddress, replacement.fullAddress)
                        .filter { it.isNotBlank() && !LocationResolver.containsCjk(it) }
                        .distinct()
                    if (populateKnownLu5cFields(
                            obj = thisObj,
                            loc = locArg,
                            dms = dms,
                            simpleAddr = replacement.displayText,
                            completeAddr = replacement.displayText,
                            tagList = tagList
                        )
                    ) {
                        return@tryHook null
                    }
                }

                val ret = chain.proceed()
                if (thisObj != null) {
                    scrubOrReplaceCjkFieldsOnObject(thisObj, replacement?.displayText.orEmpty())
                }
                ret
            }
        }

        // 2. LocationUtil.d(Context, Location, String) -> String
        targets.wmLocUtilGetNormalAddrMethod?.let { m ->
            tryHook(m) { chain ->
                val ctxArg = chain.args.firstOrNull { it is Context || it is Application }
                val locArg = chain.args.firstOrNull { it is Location } as? Location
                interceptAddressReturn(chain, ctxArg, locArg, parseRetDms = false)
            }
        }

        // 3. LocationUtil.e(boolean, a, Location) -> String (tag location)
        targets.wmLocUtilGetTagAddrMethod?.let { m ->
            tryHook(m) { chain ->
                val locArg = chain.args.firstOrNull { it is Location } as? Location
                interceptAddressReturn(chain, null, locArg, parseRetDms = false)
            }
        }

        // 4. LocationUtil.c() -> String (DMS coordinates)
        targets.wmLocUtilGetLatlngMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                if (cfg.stripGps) return@tryHook ""

                val origRet = chain.proceed() as? String
                LocationResolver.parseDmsToLocation(origRet)?.let(::recordLocation)
                if (shouldSpoofWatermarkLocation(cfg) && !origRet.isNullOrEmpty() && LocationResolver.containsCjk(origRet)) {
                    return@tryHook lastKnownLocation.get()?.let { LocationResolver.formatDms(it) }.orEmpty()
                }
                origRet
            }
        }

        // 5. LocationUtil.h(Location) -> LocationPrepareData (LO5/d$a)
        targets.wmLocUtilPrepareMethod?.let { m ->
            tryHook(m) { chain ->
                val locArg = chain.args.firstOrNull { it is Location } as? Location
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                val ret = chain.proceed() ?: return@tryHook null
                if (cfg.stripGps) {
                    runCatching { patchLocationPrepareData(ret, active = false, latlng = "", address = "") }
                    return@tryHook ret
                }

                recordLocation(locArg)
                if (!shouldSpoofWatermarkLocation(cfg)) return@tryHook ret

                val (hasLoc, curLatlng, curAddr) = readLocationPrepareData(ret)
                LocationResolver.parseDmsToLocation(curLatlng)?.let(::recordLocation)
                if (!hasLoc && curLatlng.isEmpty() && curAddr.isEmpty() && locArg == null) {
                    return@tryHook ret
                }

                val replacement = resolveLocationReplacement(cfg, null, locArg, curLatlng, curAddr)
                if (replacement != null) {
                    val newLatlng = when {
                        replacement.customMode -> replacement.displayText
                        else -> replacement.dmsCoords.ifEmpty { curLatlng }
                    }
                    runCatching { patchLocationPrepareData(ret, active = true, latlng = newLatlng, address = replacement.displayText) }
                } else if (LocationResolver.containsCjk(curAddr) || LocationResolver.containsCjk(curLatlng)) {
                    val safeLatlng = curLatlng.takeIf { !LocationResolver.containsCjk(it) }.orEmpty()
                    runCatching { patchLocationPrepareData(ret, active = hasLoc, latlng = safeLatlng, address = safeLatlng) }
                }
                ret
            }
        }

        // 6. com.xiaomi.cam.watermark.a;->A0(Context, String latlng, String address)V
        targets.wmSetLocationMethod?.let { m ->
            tryHook(m) { chain -> interceptTwoArgLocationSetter(chain) }
        }

        // 7. com.xiaomi.cam.watermark.a;->F0(Context, String latlng, String address, String mixTextId)V
        targets.wmSetMixLocationMethod?.let { m ->
            tryHook(m) { chain -> interceptTwoArgLocationSetter(chain) }
        }

        // 8. com.xiaomi.cam.watermark.a;->z0(Context, String tagAddress)V
        targets.wmSetTagLocationMethod?.let { m ->
            tryHook(m) { chain ->
                val ctxArg = chain.args.getOrNull(0)
                recordContext(ctxArg)
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                val newArgs = chain.args.toTypedArray()
                if (cfg.stripGps) {
                    if (newArgs.size >= 2) {
                        newArgs[1] = ""
                    }
                    return@tryHook chain.proceed(newArgs)
                }

                if (!shouldSpoofWatermarkLocation(cfg) || newArgs.size < 2) {
                    return@tryHook chain.proceed()
                }
                val rawAddr = (newArgs[1] as? String).orEmpty()
                if (rawAddr.isBlank()) return@tryHook chain.proceed()

                val replacement = resolveLocationReplacement(cfg, ctxArg, null, null, rawAddr)
                if (replacement != null) {
                    newArgs[1] = replacement.displayText
                    return@tryHook chain.proceed(newArgs)
                }
                if (LocationResolver.containsCjk(rawAddr)) {
                    newArgs[1] = ""
                    return@tryHook chain.proceed(newArgs)
                }
                chain.proceed()
            }
        }

        // 9. Legacy / non-Leica GeocoderManager (LM1/f;->a(Location)V)
        targets.wmLegacyGeocoderUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val locArg = chain.args.firstOrNull { it is Location } as? Location
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()

                val listFields = m.declaringClass.declaredFields.filter {
                    Modifier.isStatic(it.modifiers) && MutableList::class.java.isAssignableFrom(it.type)
                }
                if (cfg.stripGps) {
                    if (listFields.isNotEmpty() && m.returnType == Void.TYPE) {
                        updateStaticStringLists(listFields, emptyList())
                        return@tryHook null
                    }
                    return@tryHook chain.proceed()
                }

                recordLocation(locArg)
                if (!shouldSpoofWatermarkLocation(cfg) || locArg == null) {
                    return@tryHook chain.proceed()
                }

                val replacement = resolveLocationReplacement(cfg, null, locArg)
                if (replacement != null && listFields.isNotEmpty() && m.returnType == Void.TYPE) {
                    val items = listOf(replacement.displayText, replacement.shortAddress, replacement.fullAddress)
                        .filter { it.isNotBlank() && !LocationResolver.containsCjk(it) }
                        .distinct()
                    updateStaticStringLists(listFields, items)
                    return@tryHook null
                }

                val ret = chain.proceed()
                if (listFields.isNotEmpty()) {
                    scrubStaticStringLists(listFields, replacement?.displayText.orEmpty())
                }
                ret
            }
        }

        // 10. Legacy / non-Leica GeocoderManager (LM1/f;->b(int, int, String)String)
        targets.wmLegacyGeocoderGetMethod?.let { m ->
            tryHook(m) { chain ->
                interceptAddressReturn(chain, null, null, parseRetDms = true)
            }
        }
    }

    private fun interceptAddressReturn(
        chain: XposedInterface.Chain,
        ctxArg: Any?,
        locArg: Location?,
        parseRetDms: Boolean
    ): Any? {
        recordContext(ctxArg)
        val cfg = readConfig()
        if (!cfg.enabled) return chain.proceed()
        if (cfg.stripGps) return ""

        recordLocation(locArg)
        if (!shouldSpoofWatermarkLocation(cfg)) return chain.proceed()

        val origRet = chain.proceed() as? String
        if (parseRetDms) {
            LocationResolver.parseDmsToLocation(origRet)?.let(::recordLocation)
        }
        if (locArg == null && lastKnownLocation.get() == null && origRet.isNullOrEmpty()) {
            return ""
        }
        val replacement = resolveLocationReplacement(
            cfg = cfg,
            ctxCandidate = ctxArg,
            locCandidate = locArg,
            fallbackLatlng = if (parseRetDms) origRet else null,
            fallbackAddr = origRet
        )
        return when {
            replacement != null -> replacement.displayText
            !origRet.isNullOrEmpty() && LocationResolver.containsCjk(origRet) -> ""
            else -> origRet
        }
    }

    private fun populateKnownLu5cFields(
        obj: Any,
        loc: Location?,
        dms: String,
        simpleAddr: String,
        completeAddr: String,
        tagList: List<String>
    ): Boolean {
        val cls = obj.javaClass
        return runCatching {
            val fLatlng = cls.getDeclaredField("f")
            val fSimple = cls.getDeclaredField("h")
            val fComplete = cls.getDeclaredField("i")
            val fLoc = cls.getDeclaredField("k")
            if (fLatlng.type != String::class.java ||
                fSimple.type != String::class.java ||
                fComplete.type != String::class.java ||
                fLoc.type != Location::class.java
            ) {
                return@runCatching false
            }
            fLatlng.isAccessible = true
            fSimple.isAccessible = true
            fComplete.isAccessible = true
            fLoc.isAccessible = true
            fLatlng.set(obj, dms)
            fSimple.set(obj, simpleAddr)
            fComplete.set(obj, completeAddr)
            fLoc.set(obj, loc?.let { Location(it) })

            runCatching {
                val fList = cls.getDeclaredField("e")
                if (MutableList::class.java.isAssignableFrom(fList.type)) {
                    fList.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val existing = fList.get(obj) as? MutableList<String>
                    if (existing != null) {
                        synchronized(existing) {
                            existing.clear()
                            existing.addAll(tagList)
                        }
                    } else {
                        fList.set(obj, ArrayList(tagList))
                    }
                }
            }
            runCatching {
                val fTime = cls.getDeclaredField("l")
                if (fTime.type == Long::class.javaPrimitiveType) {
                    fTime.isAccessible = true
                    fTime.setLong(obj, if (loc != null) System.currentTimeMillis() else 0L)
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun scrubOrReplaceCjkFieldsOnObject(obj: Any, replacementText: String) {
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                runCatching {
                    f.isAccessible = true
                    when (val v = f.get(obj)) {
                        is String -> if (LocationResolver.containsCjk(v)) {
                            f.set(obj, replacementText)
                        }
                        is MutableList<*> -> {
                            @Suppress("UNCHECKED_CAST")
                            val list = v as? MutableList<Any?> ?: return@runCatching
                            synchronized(list) {
                                val updated = list.mapNotNull { item ->
                                    val s = item as? String
                                    when {
                                        s == null -> item
                                        LocationResolver.containsCjk(s) -> replacementText.takeIf { it.isNotEmpty() }
                                        else -> s
                                    }
                                }.distinct()
                                list.clear()
                                list.addAll(updated)
                            }
                        }
                    }
                }
            }
            cls = cls.superclass
        }
    }

    private fun readLocationPrepareData(dataObj: Any): Triple<Boolean, String, String> {
        var active = false
        val strValues = ArrayList<String>(2)
        for (f in dataObj.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            runCatching {
                f.isAccessible = true
                when (f.type) {
                    Boolean::class.javaPrimitiveType -> active = f.getBoolean(dataObj)
                    String::class.java -> strValues.add((f.get(dataObj) as? String).orEmpty())
                }
            }
        }
        val first = strValues.getOrNull(0).orEmpty()
        val second = strValues.getOrNull(1).orEmpty()
        return if (!containsDmsCoords(first) && containsDmsCoords(second)) {
            Triple(active, second, first)
        } else {
            Triple(active, first, second)
        }
    }

    private fun patchLocationPrepareData(
        dataObj: Any,
        active: Boolean,
        latlng: String,
        address: String
    ) {
        val strFields = dataObj.javaClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == String::class.java
        }
        for (f in dataObj.javaClass.declaredFields) {
            if (!Modifier.isStatic(f.modifiers) && f.type == Boolean::class.javaPrimitiveType) {
                runCatching {
                    f.isAccessible = true
                    f.setBoolean(dataObj, active)
                }
            }
        }
        if (strFields.size >= 2) {
            val f0 = strFields[0].apply { isAccessible = true }
            val f1 = strFields[1].apply { isAccessible = true }
            val s0 = (f0.get(dataObj) as? String).orEmpty()
            val s1 = (f1.get(dataObj) as? String).orEmpty()
            if (!containsDmsCoords(s0) && containsDmsCoords(s1)) {
                f0.set(dataObj, address)
                f1.set(dataObj, latlng)
            } else {
                f0.set(dataObj, latlng)
                f1.set(dataObj, address)
            }
        } else if (strFields.size == 1) {
            strFields[0].isAccessible = true
            strFields[0].set(dataObj, address)
        }
    }

    private fun updateStaticStringLists(fields: List<java.lang.reflect.Field>, items: List<String>) {
        for (f in fields) {
            runCatching {
                f.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val existing = f.get(null) as? MutableList<String>
                if (existing != null) {
                    synchronized(existing) {
                        existing.clear()
                        existing.addAll(items)
                    }
                } else {
                    f.set(null, ArrayList(items))
                }
            }
        }
    }

    private fun scrubStaticStringLists(fields: List<java.lang.reflect.Field>, fallback: String) {
        for (f in fields) {
            runCatching {
                f.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                val existing = f.get(null) as? MutableList<String> ?: return@runCatching
                synchronized(existing) {
                    val cleaned = existing.mapNotNull { s ->
                        if (LocationResolver.containsCjk(s)) fallback.takeIf { it.isNotEmpty() } else s
                    }.distinct()
                    existing.clear()
                    existing.addAll(cleaned)
                }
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
                val thisObj = chain.thisObject
                if (!cfg.enabled) {
                    if (thisObj != null &&
                        (targets.wmModelCls?.isInstance(thisObj) == true || extractViewId(thisObj, targets) == "model")
                    ) {
                        runCatching { restoreModelTextScaleIfTracked(thisObj, targets) }
                    }
                    return@tryHook chain.proceed()
                }

                if (cfg.hideWatermarkExif && thisObj != null && isActiveWatermarkExifNode(thisObj, targets)) {
                    runCatching { disableAndClearExifNode(thisObj, targets) }
                    return@tryHook null
                }

                val cleanName = cfg.resolveWatermarkDeviceName()
                var appliedModelScale: Float? = null
                if (thisObj != null &&
                    (targets.wmModelCls?.isInstance(thisObj) == true || extractViewId(thisObj, targets) == "model")
                ) {
                    appliedModelScale = if (cleanName.isNotEmpty()) {
                        applyDeviceNameTextScale(thisObj, cleanName, targets)
                    } else {
                        restoreModelTextScaleIfTracked(thisObj, targets)
                        null
                    }
                }

                val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                val beforeLen = jsonArr?.length() ?: -1
                val ret = chain.proceed()

                if (jsonArr != null && beforeLen >= 0 && jsonArr.length() > beforeLen) {
                    for (idx in (jsonArr.length() - 1) downTo beforeLen) {
                        val item = jsonArr.optJSONObject(idx) ?: continue
                        val itemId = item.optString("id")
                        if (cfg.hideWatermarkExif && isSerializedExifItem(item)) {
                            jsonArr.remove(idx)
                            continue
                        }
                        if (itemId == "model" && cleanName.isNotEmpty()) {
                            item.put("text", cleanName)
                            item.put("margin_left", "0.0dp")
                            val scaleToWrite = appliedModelScale
                                ?: SpoofConfig.computeDeviceNameTextScale(cleanName)
                            item.put("scale", scaleToWrite.toDouble())
                        } else if (itemId == "exif" && cfg.customOpticalEnabled) {
                            val rawText = item.optString("text")
                            if (rawText.isNotEmpty()) {
                                item.put("text", patchExifTemplateText(rawText, cfg))
                            }
                        }
                        if (cfg.stripGps) {
                            if (sanitizeSerializedWatermarkItem(item) == 2) {
                                jsonArr.remove(idx)
                            }
                        } else if (shouldSpoofWatermarkLocation(cfg) &&
                            (itemId == "location" || itemId.startsWith("location_"))
                        ) {
                            val rawText = item.optString("text")
                            if (rawText.isNotBlank()) {
                                val rep = resolveLocationReplacement(
                                    cfg = cfg,
                                    ctxCandidate = null,
                                    locCandidate = null,
                                    fallbackLatlng = rawText,
                                    fallbackAddr = rawText
                                )
                                if (rep != null) {
                                    item.put("text", rep.displayText)
                                } else if (LocationResolver.containsCjk(rawText)) {
                                    item.put("text", "")
                                }
                            }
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
                        if (cfg.hideWatermarkExif && isActiveWatermarkExifNode(elem, targets)) {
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
                } else if (cfg.enabled) {
                    chain.args.filterIsInstance<Location>().forEach(::recordLocation)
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
                val spoofLoc = shouldSpoofWatermarkLocation(cfg)
                if (cleanName.isEmpty() && !cfg.stripGps && !cfg.hideWatermarkExif && !spoofLoc) {
                    return@tryHook chain.proceed()
                }

                var modified = false
                val newArgs = chain.args.toTypedArray()
                for (i in newArgs.indices) {
                    when (val arg = newArgs[i]) {
                        is String -> {
                            val updated = runCatching {
                                sanitizeMiviHalJson(arg, cleanName, cfg)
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
                                    sanitizeMiviHalJson(str, cleanName, cfg)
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
                    is String -> runCatching { sanitizeMiviHalJson(ret, cleanName, cfg) }.getOrDefault(ret)
                    is ByteArray -> {
                        val firstChar = firstNonWhitespaceByte(ret)
                        if (firstChar == '{'.code.toByte() || firstChar == '['.code.toByte()) {
                            val str = String(ret, Charsets.UTF_8)
                            val updated = runCatching {
                                sanitizeMiviHalJson(str, cleanName, cfg)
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

    private fun sanitizeMiviHalJson(raw: String, cleanName: String, cfg: SpoofConfig): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return raw

        val stripGps = cfg.stripGps
        val hideExif = cfg.hideWatermarkExif
        val spoofLoc = shouldSpoofWatermarkLocation(cfg)
        val hasWatermarkMeta = raw.contains("watermark_type") || raw.contains("cloud_json_name")
        val maybeHasLocOrGps = (stripGps || spoofLoc) && (
            raw.contains("location", ignoreCase = true) ||
                raw.contains("address", ignoreCase = true) ||
                raw.contains("gps", ignoreCase = true) ||
                raw.contains("latitude", ignoreCase = true) ||
                raw.contains("longitude", ignoreCase = true) ||
                containsDmsCoords(raw)
            )
        val maybeHasExif = hideExif && (
            raw.contains("exif", ignoreCase = true) ||
                raw.contains("@{focal}")
            )
        if (!hasWatermarkMeta && !maybeHasLocOrGps && !maybeHasExif) return raw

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
            if (hideExif && stripWatermarkExifFromJsonObject(json)) {
                changed = true
            }
            if (stripGps && stripGpsFromJsonObject(json)) {
                changed = true
            } else if (!stripGps && spoofLoc && rewriteLocationInMiviJsonObject(json, cfg)) {
                changed = true
            }
            return if (changed) json.toString() else raw
        }

        val arr = JSONArray(trimmed)
        var arrChanged = false
        if (hideExif && stripWatermarkExifFromJsonArray(arr)) {
            arrChanged = true
        }
        if (stripGps && stripGpsFromJsonArray(arr)) {
            arrChanged = true
        }
        return if (arrChanged) arr.toString() else raw
    }

    private fun stripWatermarkExifFromJsonObject(json: JSONObject): Boolean {
        var changed = false
        if (json.has("exif_switch") && json.optBoolean("exif_switch", true)) {
            json.put("exif_switch", false)
            changed = true
        }
        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            val value = json.opt(key) ?: continue
            if (key.startsWith("mix_text_type_option_") && value is String) {
                if (value.equals("exif", ignoreCase = true) || value.startsWith("exif_", ignoreCase = true)) {
                    json.put(key, "off")
                    changed = true
                }
                continue
            }
            when (value) {
                is JSONObject -> if (stripWatermarkExifFromJsonObject(value)) changed = true
                is JSONArray -> if (stripWatermarkExifFromJsonArray(value)) changed = true
            }
        }
        return changed
    }

    private fun stripWatermarkExifFromJsonArray(arr: JSONArray): Boolean {
        var changed = false
        for (idx in (arr.length() - 1) downTo 0) {
            when (val elem = arr.opt(idx)) {
                is JSONObject -> {
                    if (isSerializedExifItem(elem)) {
                        arr.remove(idx)
                        changed = true
                    } else if (stripWatermarkExifFromJsonObject(elem)) {
                        changed = true
                    }
                }
                is JSONArray -> if (stripWatermarkExifFromJsonArray(elem)) changed = true
            }
        }
        return changed
    }

    private fun isSerializedExifItem(item: JSONObject): Boolean {
        val id = item.optString("id")
        if (id.equals("exif", ignoreCase = true) || id.startsWith("exif_", ignoreCase = true)) {
            return true
        }
        val optType = item.optString("setting_optional_type")
        if (optType.equals("type_exif", ignoreCase = true)) {
            return true
        }
        val rawText = item.optString("text")
        if (rawText.startsWith("@exif=", ignoreCase = true) ||
            rawText.contains("@{focal}") ||
            rawText.contains("@{aperture}") ||
            rawText.contains("@{speed}") ||
            rawText.contains("@{iso}")
        ) {
            return true
        }
        return false
    }

    private fun rewriteLocationInMiviJsonObject(json: JSONObject, cfg: SpoofConfig): Boolean {
        var changed = false
        var cachedLatlng: String? = null
        var cachedAddr: String? = null
        var resolved: LocationReplacement? = null
        var attempted = false

        fun getReplacement(): LocationReplacement? {
            if (!attempted) {
                attempted = true
                resolved = resolveLocationReplacement(
                    cfg = cfg,
                    ctxCandidate = null,
                    locCandidate = null,
                    fallbackLatlng = cachedLatlng,
                    fallbackAddr = cachedAddr
                )
            }
            return resolved
        }

        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            val v = json.opt(key)
            if (v is String && (key == "location_data_latlng" || key == "locationLatlng")) {
                cachedLatlng = v
                LocationResolver.parseDmsToLocation(v)?.let(::recordLocation)
            } else if (v is String && (key == "location_data_address" || key == "locationAddress")) {
                cachedAddr = v
            }
        }

        for (key in keys) {
            when (val value = json.opt(key)) {
                is JSONObject -> if (rewriteLocationInMiviJsonObject(value, cfg)) changed = true
                is JSONArray -> {
                    for (idx in 0 until value.length()) {
                        val elem = value.optJSONObject(idx) ?: continue
                        if (rewriteLocationInMiviJsonObject(elem, cfg)) changed = true
                    }
                }
                is String -> {
                    if (value.isEmpty() ||
                        key == "location_option" ||
                        key.startsWith("mix_text_type_option_") ||
                        value.startsWith("location_", ignoreCase = true)
                    ) {
                        continue
                    }
                    val isLocTextField = key == "location_data_address" ||
                        key == "location_data_complete_address" ||
                        key == "last_tag_address" ||
                        key == "locationAddress" ||
                        (isLocationOrGpsKey(key) && LocationResolver.containsCjk(value))
                    if (isLocTextField) {
                        val rep = getReplacement()
                        if (rep != null) {
                            if (rep.displayText != value) {
                                json.put(key, rep.displayText)
                                changed = true
                            }
                        } else if (LocationResolver.containsCjk(value)) {
                            json.put(key, "")
                            changed = true
                        }
                    } else if ((key == "location_data_latlng" || key == "locationLatlng") && value.isNotEmpty()) {
                        val rep = getReplacement()
                        if (rep != null && rep.customMode && rep.displayText != value) {
                            json.put(key, rep.displayText)
                            changed = true
                        } else if (LocationResolver.containsCjk(value)) {
                            json.put(key, "")
                            changed = true
                        }
                    }
                }
            }
        }
        return changed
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
                    if (v != null) {
                        val trimmed = v.trim()
                        if (v != trimmed && trimmed.equals(cleanName, ignoreCase = true)) {
                            f.set(modelView, trimmed)
                        }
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

    private fun resolveModelScaleField(modelView: Any, targets: ResolvedTargets): Field? {
        targets.wmTextScaleField?.takeIf { it.declaringClass.isInstance(modelView) }?.let { return it }
        val textBase = targets.wmTextBaseCls ?: modelView.javaClass.superclass ?: return null
        if (textBase == Any::class.java || isFrameworkClassName(textBase.name)) return null
        val floatFields = textBase.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == Float::class.javaPrimitiveType
        }.onEach { it.isAccessible = true }
        return floatFields.firstOrNull { it.name == "r" }
            ?: floatFields.firstOrNull { f ->
                val v = runCatching { f.getFloat(modelView) }.getOrDefault(0f)
                v in 0.25f..2.5f
            }
    }

    /**
     * Scales WmModelView textSize/scale safely via WeakHashMap<Any, Float> so repeated captures
     * never compound-shrink the text, and switching back to a short name restores 100% base size.
     */
    private fun applyDeviceNameTextScale(modelView: Any, cleanName: String, targets: ResolvedTargets): Float? {
        val scaleField = resolveModelScaleField(modelView, targets) ?: return null
        return runCatching {
            scaleField.isAccessible = true
            val currentScale = scaleField.getFloat(modelView)
            val baseScale = synchronized(baseModelTextScaleMap) {
                baseModelTextScaleMap.getOrPut(modelView) {
                    currentScale.takeIf { it > 0f && it.isFinite() } ?: 1.0f
                }
            }
            val factor = if (cleanName.isNotEmpty()) {
                SpoofConfig.computeDeviceNameTextScale(cleanName)
            } else {
                1.0f
            }
            val targetScale = baseScale * factor
            if (abs(currentScale - targetScale) > 1e-4f) {
                scaleField.setFloat(modelView, targetScale)
            }
            targetScale
        }.getOrNull()
    }

    private fun restoreModelTextScaleIfTracked(modelView: Any, targets: ResolvedTargets) {
        val baseScale = synchronized(baseModelTextScaleMap) {
            baseModelTextScaleMap[modelView]
        } ?: return
        val scaleField = resolveModelScaleField(modelView, targets) ?: return
        runCatching {
            scaleField.isAccessible = true
            if (abs(scaleField.getFloat(modelView) - baseScale) > 1e-4f) {
                scaleField.setFloat(modelView, baseScale)
            }
        }
    }

    private fun updateTrackedModelBaseScale(newBase: Float, targets: ResolvedTargets) {
        val snapshot = synchronized(baseModelTextScaleMap) {
            baseModelTextScaleMap.keys.toList()
        }
        for (modelView in snapshot) {
            val scaleField = resolveModelScaleField(modelView, targets) ?: continue
            val currentVal = runCatching {
                scaleField.isAccessible = true
                scaleField.getFloat(modelView)
            }.getOrNull() ?: continue
            if (abs(currentVal - newBase) < 1e-4f) {
                synchronized(baseModelTextScaleMap) {
                    baseModelTextScaleMap[modelView] = newBase
                }
            }
        }
    }

    private fun applyDecorDeviceNameScale(
        decorItem: Any,
        bean: Any?,
        enabled: Boolean,
        cleanName: String
    ) {
        val itemCls = decorItem.javaClass
        val placeholdersField = itemCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && it.type == Array<String>::class.java
        }?.apply { isAccessible = true } ?: return
        @Suppress("UNCHECKED_CAST")
        val placeholders = placeholdersField.get(decorItem) as? Array<String> ?: return
        if (placeholders.none { it == "DEVICE_NAME" }) return

        if (enabled && cleanName.isNotEmpty() && bean != null) {
            runCatching {
                val fDev = bean.javaClass.getDeclaredField("b")
                if (fDev.type == String::class.java) {
                    fDev.isAccessible = true
                    fDev.set(bean, cleanName)
                }
            }
        }

        val textSizeField = runCatching {
            itemCls.getDeclaredField("x").takeIf { it.type == Float::class.javaPrimitiveType }
        }.getOrNull()?.apply { isAccessible = true } ?: return

        val curSize = textSizeField.getFloat(decorItem)
        if ((curSize <= 0f || !curSize.isFinite()) && !baseDecorTextSizeMap.containsKey(decorItem)) {
            return
        }
        val baseSize = synchronized(baseDecorTextSizeMap) {
            baseDecorTextSizeMap.getOrPut(decorItem) { curSize }
        }
        val factor = if (enabled && cleanName.isNotEmpty()) {
            SpoofConfig.computeDeviceNameTextScale(cleanName)
        } else {
            1.0f
        }
        val targetSize = baseSize * factor
        if (abs(curSize - targetSize) > 1e-3f) {
            textSizeField.setFloat(decorItem, targetSize)
        }
    }

    private fun isActiveWatermarkExifNode(node: Any, targets: ResolvedTargets): Boolean {
        if (!shouldTraverseObject(node)) return false
        if (targets.wmCls?.isInstance(node) == true) return false
        if (targets.wmModelCls?.isInstance(node) == true) return false

        if (targets.wmExifViewCls?.isInstance(node) == true) return true

        val nodeId = extractAnyNodeId(node, targets)
        if (nodeId.equals("exif", ignoreCase = true) || nodeId.startsWith("exif_", ignoreCase = true)) {
            return true
        }

        // Container or leaf view tagged with setting_optional_type = "type_exif"
        if (hasDeclaredStringFieldEquals(node, "type_exif")) {
            return true
        }

        // WmMixTextView (Lvs/l) currently configured as "exif"
        if (isMixTextViewInExifMode(node, targets)) {
            return true
        }
        return false
    }

    private fun isMixTextViewInExifMode(node: Any, targets: ResolvedTargets): Boolean {
        val isMixCls = targets.wmMixTextViewCls?.isInstance(node) == true
        val nodeId = extractAnyNodeId(node, targets)
        if (!isMixCls && !nodeId.startsWith("mix_text_", ignoreCase = true)) return false

        val cls = targets.wmMixTextViewCls?.takeIf { it.isInstance(node) } ?: node.javaClass
        if (cls == Any::class.java || isFrameworkClassName(cls.name)) return false

        val fieldA = runCatching {
            cls.getDeclaredField("A").takeIf { it.type == String::class.java }?.apply { isAccessible = true }
        }.getOrNull()
        if (fieldA != null) {
            val mode = (runCatching { fieldA.get(node) as? String }.getOrNull()).orEmpty()
            return mode.equals("exif", ignoreCase = true)
        }

        for (f in cls.declaredFields) {
            if (Modifier.isStatic(f.modifiers) || f.type != String::class.java) continue
            val v = runCatching {
                f.isAccessible = true
                f.get(node) as? String
            }.getOrNull()
            if (v != null && v.equals("exif", ignoreCase = true)) return true
        }
        return false
    }

    private fun extractAnyNodeId(node: Any, targets: ResolvedTargets): String {
        val baseId = extractViewId(node, targets)
        if (baseId.isNotEmpty()) return baseId
        return runCatching {
            val m = node.javaClass.methods.firstOrNull {
                it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == String::class.java
            }
            (m?.invoke(node) as? String).orEmpty()
        }.getOrDefault("").ifEmpty {
            readDeclaredStringField(node, node.javaClass, "b")
        }
    }

    private fun hasDeclaredStringFieldEquals(node: Any, expected: String): Boolean {
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type != String::class.java) continue
                val v = runCatching {
                    f.isAccessible = true
                    f.get(node) as? String
                }.getOrNull()
                if (v != null && v.equals(expected, ignoreCase = true)) return true
            }
            cls = cls.superclass
        }
        return false
    }

    private fun readWatermarkNodeEnabled(node: Any): Boolean? {
        runCatching {
            val getter = node.javaClass.methods.firstOrNull {
                it.name == "p1" && it.parameterTypes.isEmpty() && it.returnType == Boolean::class.javaPrimitiveType
            }
            if (getter != null) {
                return getter.invoke(node) as? Boolean
            }
        }
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val fieldName = if (cls.simpleName == "h") "p" else "d"
            val f = runCatching {
                cls.getDeclaredField(fieldName).takeIf { it.type == Boolean::class.javaPrimitiveType }
            }.getOrNull()
            if (f != null) {
                return runCatching {
                    f.isAccessible = true
                    f.getBoolean(node)
                }.getOrNull()
            }
            cls = cls.superclass
        }
        return null
    }

    private fun setWatermarkNodeEnabled(node: Any, enabled: Boolean) {
        val invoked = runCatching {
            var cls: Class<*>? = node.javaClass
            var setter: Method? = null
            while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
                val candidates = cls.declaredMethods.filter {
                    !Modifier.isStatic(it.modifiers) &&
                        !Modifier.isAbstract(it.modifiers) &&
                        it.returnType == Void.TYPE &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == Boolean::class.javaPrimitiveType
                }
                setter = candidates.firstOrNull { it.name == "d" } ?: candidates.singleOrNull()
                if (setter != null) break
                cls = cls.superclass
            }
            if (setter != null) {
                setter.isAccessible = true
                setter.invoke(node, enabled)
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!invoked) {
            var cls: Class<*>? = node.javaClass
            while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
                for (fname in listOf("d", "p")) {
                    val f = runCatching {
                        cls.getDeclaredField(fname).takeIf { it.type == Boolean::class.javaPrimitiveType }
                    }.getOrNull()
                    if (f != null) {
                        runCatching {
                            f.isAccessible = true
                            f.setBoolean(node, enabled)
                        }
                        return
                    }
                }
                cls = cls.superclass
            }
        }
    }

    private fun clearExifTextOnNode(node: Any, targets: ResolvedTargets) {
        val textBase = targets.wmTextBaseCls ?: return
        if (!textBase.isInstance(node)) return
        val setter = textBase.declaredMethods.singleOrNull {
            !Modifier.isStatic(it.modifiers) &&
                !Modifier.isAbstract(it.modifiers) &&
                it.returnType == Void.TYPE &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == String::class.java
        }
        if (setter != null) {
            runCatching {
                setter.isAccessible = true
                setter.invoke(node, "")
            }
            return
        }
        runCatching {
            val f = textBase.getDeclaredField("p")
            if (f.type == String::class.java) {
                f.isAccessible = true
                f.set(node, "")
            }
        }
    }

    private fun disableAndClearExifNode(node: Any, targets: ResolvedTargets) {
        val wasEnabled = readWatermarkNodeEnabled(node)
        if (wasEnabled == true) {
            disabledByHideExifSet.add(node)
        }
        setWatermarkNodeEnabled(node, false)
        clearExifTextOnNode(node, targets)
    }

    private fun restoreWatermarkOverridesIfNeeded(root: Any, targets: ResolvedTargets, cfg: SpoofConfig) {
        val restoreExif = !cfg.enabled || !cfg.hideWatermarkExif
        val restoreScale = !cfg.enabled || cfg.resolveWatermarkDeviceName().isEmpty()

        if (restoreExif) {
            val trackedDisabled = synchronized(disabledByHideExifSet) {
                disabledByHideExifSet.toList()
            }
            for (node in trackedDisabled) {
                runCatching { setWatermarkNodeEnabled(node, true) }
                disabledByHideExifSet.remove(node)
            }
        }

        if (restoreScale) {
            val trackedModels = synchronized(baseModelTextScaleMap) {
                baseModelTextScaleMap.keys.toList()
            }
            for (modelView in trackedModels) {
                restoreModelTextScaleIfTracked(modelView, targets)
            }
            if (targets.wmModelCls?.isInstance(root) == true) {
                restoreModelTextScaleIfTracked(root, targets)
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
        val cleanName = cfg.resolveWatermarkDeviceName()
        val stripLogo = cleanName.isNotEmpty()
        val stripGps = cfg.stripGps
        val hideExif = cfg.hideWatermarkExif

        if (!hideExif || !stripLogo) {
            restoreWatermarkOverridesIfNeeded(root, targets, cfg)
        }

        val enableIcon = targets.wmEnableIconMethod
        if (stripLogo && enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
            runCatching { enableIcon.invoke(root, "mi_logo", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "mi_logo_switch", "mi_logo", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo", false) }
        }

        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        val candidateMixContainers = ArrayList<Pair<String, Any>>()
        val disabledMixExifIds = HashSet<String>()
        visited.add(root)
        queue.addLast(root to 0)

        var removedLogoCount = 0
        var removedGpsCount = 0

        while (queue.isNotEmpty() && visited.size < 800) {
            val (curr, depth) = queue.removeFirst()
            if (depth > 14) continue

            if (targets.wmModelCls?.isInstance(curr) == true || extractViewId(curr, targets) == "model") {
                if (cleanName.isNotEmpty()) {
                    stripLeadingSpaceAndMargin(curr, cleanName, targets)
                    applyDeviceNameTextScale(curr, cleanName, targets)
                } else {
                    restoreModelTextScaleIfTracked(curr, targets)
                }
            }

            if (hideExif) {
                val anyId = extractAnyNodeId(curr, targets)
                if (anyId.startsWith("mix_text_", ignoreCase = true) &&
                    targets.wmMixTextViewCls?.isInstance(curr) != true
                ) {
                    candidateMixContainers.add(anyId to curr)
                }
                if (isActiveWatermarkExifNode(curr, targets)) {
                    disableAndClearExifNode(curr, targets)
                    if (anyId.startsWith("mix_text_", ignoreCase = true)) {
                        disabledMixExifIds.add(anyId)
                    }
                }
            }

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

        if (hideExif && disabledMixExifIds.isNotEmpty()) {
            for ((cid, container) in candidateMixContainers) {
                if (cid in disabledMixExifIds) {
                    disableAndClearExifNode(container, targets)
                }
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
