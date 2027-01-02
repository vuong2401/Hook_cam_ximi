// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.DeviceCameraProfile
import io.github.camexifspoofer.model.HardwareCameraProfiler
import io.github.camexifspoofer.model.OpticsResolver
import io.github.camexifspoofer.model.ResolvedOptics
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.WatermarkLocationDetail
import io.github.camexifspoofer.model.WatermarkLocationMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

class CamExifModule : XposedModule() {

    companion object {
        private const val TAG = "CamExifSpoofer"
        private const val TARGET_PKG = "com.android.camera"
        private const val MEDIA_EDITOR_PKG = MediaEditorWatermarkHook.TARGET_PKG
        private const val CACHE_PREF_NAME = CamExifApp.CACHE_PREF_NAME
        private const val HIDDEN_EXIF_PLACEHOLDER = " "
        private const val CONFIG_CACHE_TTL_MS = 2_000L
        private const val LOCATION_REPLACEMENT_TTL_MS = 800L
        private const val SANITIZE_MEMO_TTL_MS = 120L
        private const val KEEP_EXISTING_VI_ADDR_MAX_DISTANCE_M = 250.0
        private const val NORMAL_LOC_STALE_PROBE_AGE_MS = 15_000L
        private const val NORMAL_LOC_PROBE_THROTTLE_MS = 3_000L
        private const val PARSED_LOCATION_PROVIDER = "camexif_parsed"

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
    }

    private data class CachedConfig(
        val config: SpoofConfig,
        val fetchedAtElapsedMs: Long
    )

    private data class SanitizeStamp(
        val configSig: String,
        val elapsedMs: Long,
        val wmNodeCount: Int
    )

    private data class CachedLocationReplacement(
        val key: String,
        val value: LocationReplacement,
        val elapsedMs: Long
    )

    private data class ResolvedAddressAnchor(
        val normalizedText: String,
        val lat: Double,
        val lng: Double
    )

    private class ClassFieldMeta(cls: Class<*>) {
        val nonPrimitiveFields: Array<Field>
        val stringFields: Array<Field>
        val floatFields: Array<Field>
        val intFields: Array<Field>
        val booleanFields: Array<Field>
        val listFields: Array<Field>
        val mutableListFields: Array<Field>
        val graphicFields: Array<Field>
        val locationFields: Array<Field>
        val byName: Map<String, Field>

        init {
            val nonPrim = ArrayList<Field>()
            val str = ArrayList<Field>()
            val flt = ArrayList<Field>()
            val ints = ArrayList<Field>()
            val bools = ArrayList<Field>()
            val lists = ArrayList<Field>()
            val mLists = ArrayList<Field>()
            val graphics = ArrayList<Field>()
            val locs = ArrayList<Field>()
            val map = HashMap<String, Field>()
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                runCatching { f.isAccessible = true }
                map[f.name] = f
                val t = f.type
                when {
                    t == Float::class.javaPrimitiveType -> flt.add(f)
                    t == Int::class.javaPrimitiveType -> ints.add(f)
                    t == Boolean::class.javaPrimitiveType -> bools.add(f)
                    t.isPrimitive -> Unit
                    else -> {
                        nonPrim.add(f)
                        when {
                            t == String::class.java -> str.add(f)
                            t == Location::class.java -> locs.add(f)
                            List::class.java.isAssignableFrom(t) -> {
                                lists.add(f)
                                if (MutableList::class.java.isAssignableFrom(t)) {
                                    mLists.add(f)
                                }
                            }
                            Bitmap::class.java.isAssignableFrom(t) || Drawable::class.java.isAssignableFrom(t) -> {
                                graphics.add(f)
                            }
                        }
                    }
                }
            }
            nonPrimitiveFields = nonPrim.toTypedArray()
            stringFields = str.toTypedArray()
            floatFields = flt.toTypedArray()
            intFields = ints.toTypedArray()
            booleanFields = bools.toTypedArray()
            listFields = lists.toTypedArray()
            mutableListFields = mLists.toTypedArray()
            graphicFields = graphics.toTypedArray()
            locationFields = locs.toTypedArray()
            byName = map
        }
    }

    private val installed = AtomicBoolean(false)
    private val hwProfileScanStarted = AtomicBoolean(false)
    private val hookedMethodKeys = ConcurrentHashMap.newKeySet<String>()
    private val classFieldCache = ConcurrentHashMap<Class<*>, ClassFieldMeta>()
    private val wmTextSetterCache = ConcurrentHashMap<Class<*>, java.util.Optional<Method>>()
    private val appContextRef = AtomicReference<Context?>(null)
    private val remotePrefsRef = AtomicReference<SharedPreferences?>(null)
    private val prefsChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        invalidateConfigCache()
    }
    private val lastKnownLocation = AtomicReference<Location?>(null)
    private val resolvedAddressGen = AtomicInteger(0)
    private val lastBestLastKnownProbeElapsedMs = AtomicLong(0L)
    @Volatile
    private var lastResolvedViAnchor: ResolvedAddressAnchor? = null
    @Volatile
    private var lastResolvedDisplayText: String = ""
    @Volatile
    private var normalLocRecordingDisabled: Boolean = false
    private val inNormalLocOnChangedThreadLocal = ThreadLocal<Boolean>()
    private val inNormalLocGetterThreadLocal = ThreadLocal<Boolean>()
    private val activeCameraActivities: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap()))
    @Volatile
    private var lastObservedCameraFacing: Int? = null
    @Volatile
    private var lastWmLiveFocal35: Int? = null
    @Volatile
    private var lastWmLiveFNumber: Double? = null
    @Volatile
    private var cachedConfig: CachedConfig? = null
    @Volatile
    private var cachedLocReplacement: CachedLocationReplacement? = null
    @Volatile
    private var cachedAllowedWmTargets: ResolvedTargets? = null
    @Volatile
    private var cachedAllowedWmPackages: Set<String> = emptySet()
    @Volatile
    private var cachedExcludedWmClasses: Set<Class<*>> = emptySet()
    @Volatile
    private var verifiedCloudZipKey: String = ""
    private val sanitizingThreadLocal = ThreadLocal<Boolean>()
    private val logoDisabledRoots: MutableMap<Any, Boolean> =
        Collections.synchronizedMap(WeakHashMap())
    private val sanitizedStampMap: MutableMap<Any, SanitizeStamp> =
        Collections.synchronizedMap(WeakHashMap())
    private val baseModelTextScaleMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())
    private val baseLocationScaleMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())
    private val baseDecorTextSizeMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())

    private fun fieldMeta(cls: Class<*>): ClassFieldMeta =
        classFieldCache.computeIfAbsent(cls) { ClassFieldMeta(it) }

    private fun getCachedAllowedWatermarkScope(targets: ResolvedTargets): Pair<Set<String>, Set<Class<*>>> {
        if (cachedAllowedWmTargets === targets) {
            return cachedAllowedWmPackages to cachedExcludedWmClasses
        }
        val pkgSet = linkedSetOf<String>()
        fun addPkg(cls: Class<*>?) {
            val pkg = cls?.name?.substringBeforeLast('.', "")
            if (!pkg.isNullOrEmpty()) {
                pkgSet.add(pkg)
            }
        }
        addPkg(targets.wmCls)
        addPkg(targets.wmBaseCls)
        addPkg(targets.wmTextBaseCls)
        addPkg(targets.wmImgCls)
        addPkg(targets.wmLayoutCls)
        addPkg(targets.wmNativeCls)
        addPkg(targets.wmDecorTextUpdateMethod?.declaringClass)
        addPkg(targets.wmDecorTextUpdateMethod?.parameterTypes?.firstOrNull())
        addPkg(targets.wmTextSerializeMethod?.parameterTypes?.getOrNull(1))
        addPkg(targets.wmLocationWrapMethod?.parameterTypes?.getOrNull(3))

        val excluded = linkedSetOf<Class<*>>()
        targets.wmGeocoderUpdateMethod?.declaringClass?.let(excluded::add)
        targets.wmSaveLocUserConfigMethod?.declaringClass?.let(excluded::add)
        targets.wmLegacyGeocoderUpdateMethod?.declaringClass?.let(excluded::add)
        targets.cloudWaterSetBytesMethod?.declaringClass?.let(excluded::add)
        targets.normalLocMgrCls?.let(excluded::add)

        cachedAllowedWmPackages = pkgSet
        cachedExcludedWmClasses = excluded
        cachedAllowedWmTargets = targets
        return pkgSet to excluded
    }

    private fun isKnownWatermarkLeafView(node: Any, targets: ResolvedTargets): Boolean {
        return targets.wmModelCls?.isInstance(node) == true ||
            targets.wmImgCls?.isInstance(node) == true ||
            targets.wmExifViewCls?.isInstance(node) == true ||
            targets.wmLocationViewCls?.isInstance(node) == true ||
            targets.wmMixTextViewCls?.isInstance(node) == true ||
            targets.wmNativeCls?.isInstance(node) == true
    }

    private fun sanitizeConfigSig(cfg: SpoofConfig): String {
        val wmName = cfg.effectiveWatermarkDeviceName()
        val loc = cfg.toSpoofedAndroidLocation() ?: lastKnownLocation.get()
        val latE4 = loc?.let { (it.latitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        val lngE4 = loc?.let { (it.longitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        return "${cfg.deviceSpoofEnabled}|$wmName|${cfg.stripGps}|${cfg.hideWatermarkExif}|" +
            "${cfg.watermarkLocationMode}|${cfg.watermarkLocationDetail}|${cfg.customLocationText}|" +
            "${cfg.gpsSpoofEnabled}|${cfg.gpsLatitude}|${cfg.gpsLongitude}|" +
            "${cfg.locationCacheEpoch}|$latE4|$lngE4|${resolvedAddressGen.get()}"
    }

    private fun invalidateWatermarkStamp(root: Any?) {
        if (root == null) return
        sanitizedStampMap.remove(root)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        when (param.packageName) {
            TARGET_PKG -> {
                if (!installed.compareAndSet(false, true)) return
            }
            MEDIA_EDITOR_PKG -> {
                if (!installed.compareAndSet(false, true)) return
                val cachePrefs = runCatching { getRemotePreferences(CACHE_PREF_NAME) }.getOrNull()
                runCatching {
                    MediaEditorWatermarkHook.install(
                        param = param,
                        cachePrefs = cachePrefs,
                        readConfig = ::readConfig,
                        tryHook = ::tryHook
                    )
                }.onFailure {
                    Log.e(TAG, "MediaEditorWatermarkHook.install failed", it)
                }
                return
            }
            else -> {
                runCatching { detach() }
                return
            }
        }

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
        runCatching { installNormalLocationManagerHooks(targets) }
            .onFailure { Log.w(TAG, "installNormalLocationManagerHooks failed", it) }
        runCatching { installLocationLifecycleAndPassiveHooks(param.classLoader) }
            .onFailure { Log.w(TAG, "installLocationLifecycleAndPassiveHooks failed", it) }
        runCatching { installCameraHardwareAndFacingHooks() }
            .onFailure { Log.w(TAG, "installCameraHardwareAndFacingHooks failed", it) }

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
                "normalLoc=${targets.normalLocStopGpsMethod != null}/${targets.normalLocGetCurrentMethod != null}, " +
                "exifSw=${targets.wmExifSwitchMethod != null}, exifView=${targets.wmExifViewUpdateMethod != null}, " +
                "locWrap=${targets.wmLocationWrapMethod != null}, mixLocWrap=${targets.wmMixLocationWrapMethod != null}, " +
                "textScale=${targets.wmTextScaleField != null}, " +
                "layoutSer=${targets.wmLayoutSerializeMethod != null}, preview=${targets.wmPreviewRenderMethod != null}, " +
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

    private fun invalidateConfigCache() {
        cachedConfig = null
        cachedLocReplacement = null
        verifiedCloudZipKey = ""
        lastResolvedViAnchor = null
        lastResolvedDisplayText = ""
        sanitizedStampMap.clear()
        logoDisabledRoots.clear()
        OpticsResolver.clearCache()
    }

    private fun getHardwareProfile(ctxCandidate: Any? = null): DeviceCameraProfile? {
        HardwareCameraProfiler.getRuntimeProfile()?.takeIf { it.isValidForCurrentDevice() }?.let { return it }
        val prefs = remotePrefsRef.get()
        HardwareCameraProfiler.loadCachedProfile(prefs)?.takeIf { it.isValidForCurrentDevice() }?.let { return it }
        val ctx = resolveAppContext(ctxCandidate)
        if (ctx != null) {
            ensureInProcessHardwareProfileAsync(ctx)
        }
        return HardwareCameraProfiler.getRuntimeProfile()
    }

    private fun ensureInProcessHardwareProfileAsync(ctx: Context?) {
        if (ctx == null) return
        if (!hwProfileScanStarted.compareAndSet(false, true)) return
        Thread({
            runCatching {
                val scanned = HardwareCameraProfiler.scanViaCamera2(
                    ctx,
                    HardwareCameraProfiler.SOURCE_IN_PROCESS
                )
                if (scanned.rearBands.isNotEmpty()) {
                    Log.i(
                        TAG,
                        "HardwareCameraProfiler in-process scan: ${scanned.rearBands.size} rear band(s), " +
                            "${scanned.frontCameraIds.size} front id(s)"
                    )
                }
            }.onFailure {
                Log.w(TAG, "In-process HardwareCameraProfiler scan skipped", it)
            }
        }, "CamExifHwScan").start()
    }

    private fun installCameraHardwareAndFacingHooks() {
        val cmCls = CameraManager::class.java
        cmCls.declaredMethods
            .filter { m ->
                m.name == "openCamera" &&
                    !Modifier.isAbstract(m.modifiers) &&
                    !Modifier.isNative(m.modifiers) &&
                    m.parameterTypes.firstOrNull() == String::class.java
            }
            .forEach { m ->
                tryHook(m) { chain ->
                    val cameraId = chain.args.getOrNull(0) as? String
                    val cm = chain.thisObject as? CameraManager
                    if (!cameraId.isNullOrBlank()) {
                        var facing: Int? = null
                        if (cm != null) {
                            runCatching {
                                val chars = cm.getCameraCharacteristics(cameraId)
                                facing = HardwareCameraProfiler.recordObservedCamera(cameraId, chars)
                                    ?: chars.get(CameraCharacteristics.LENS_FACING)
                            }
                        }
                        if (facing == null) {
                            val profile = HardwareCameraProfiler.getRuntimeProfile()
                            if (profile != null && profile.frontCameraIds.contains(cameraId)) {
                                facing = CameraCharacteristics.LENS_FACING_FRONT
                            }
                        }
                        if (facing != null) {
                            lastObservedCameraFacing = facing
                        }
                    }
                    chain.proceed()
                }
            }
    }

    private fun readConfig(): SpoofConfig {
        val now = SystemClock.elapsedRealtime()
        cachedConfig?.let { entry ->
            if ((now - entry.fetchedAtElapsedMs) in 0L..CONFIG_CACHE_TTL_MS) {
                return entry.config
            }
        }
        var prefs = remotePrefsRef.get()
        if (prefs == null) {
            prefs = runCatching {
                getRemotePreferences(CamExifApp.PREF_NAME)
            }.getOrNull()
            if (prefs != null && remotePrefsRef.compareAndSet(null, prefs)) {
                runCatching { prefs.registerOnSharedPreferenceChangeListener(prefsChangeListener) }
            }
        }
        if (prefs == null) return cachedConfig?.config ?: SpoofConfig(enabled = false)
        val fresh = SpoofConfig.fromPrefs(prefs)
        cachedConfig = CachedConfig(fresh, now)
        return fresh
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
        val dmsMode: Boolean,
        val isDmsFallback: Boolean = false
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

    private fun recordLocation(loc: Location?, isParsedFallback: Boolean = false) {
        if (loc == null) return
        val lat = loc.latitude
        val lng = loc.longitude
        if (!lat.isFinite() || !lng.isFinite() || (lat == 0.0 && lng == 0.0)) return

        val candidate = Location(loc).apply {
            if (isParsedFallback) {
                provider = PARSED_LOCATION_PROVIDER
                time = 0L
                elapsedRealtimeNanos = 0L
            }
        }
        val candidateIsParsed = isParsedFallback || candidate.provider == PARSED_LOCATION_PROVIDER

        while (true) {
            val prev = lastKnownLocation.get()
            if (candidateIsParsed && prev != null && prev.provider != PARSED_LOCATION_PROVIDER) {
                return
            }
            val chosen = LocationResolver.selectFresherLocation(prev, candidate) ?: return
            if (chosen === prev) return
            val copy = Location(chosen)
            if (lastKnownLocation.compareAndSet(prev, copy)) {
                if (prev == null ||
                    abs(prev.latitude - copy.latitude) > 0.0001 ||
                    abs(prev.longitude - copy.longitude) > 0.0001
                ) {
                    cachedLocReplacement = null
                    verifiedCloudZipKey = ""
                }
                return
            }
        }
    }

    private fun getFreshRealLastKnownLocation(): Location? {
        val loc = lastKnownLocation.get() ?: return null
        if (loc.provider == PARSED_LOCATION_PROVIDER) return null
        return loc.takeIf { LocationResolver.isLocationFresh(it) }
    }

    private fun shouldSpoofWatermarkLocation(cfg: SpoofConfig): Boolean {
        return cfg.enabled &&
            !cfg.stripGps &&
            (cfg.resolvedWatermarkLocationMode() != WatermarkLocationMode.DEFAULT_ROM || cfg.hasValidSpoofGps())
    }

    private fun effectiveWatermarkLocationMode(cfg: SpoofConfig): WatermarkLocationMode {
        val configured = cfg.resolvedWatermarkLocationMode()
        if (configured != WatermarkLocationMode.DEFAULT_ROM) return configured
        if (!cfg.hasValidSpoofGps()) return WatermarkLocationMode.DEFAULT_ROM
        val sysLang = java.util.Locale.getDefault().language
        return if (sysLang.equals("vi", ignoreCase = true)) {
            WatermarkLocationMode.AUTO_VI
        } else {
            WatermarkLocationMode.AUTO_EN
        }
    }

    private fun resolveLocationReplacement(
        cfg: SpoofConfig,
        ctxCandidate: Any? = null,
        locCandidate: Location? = null,
        fallbackLatlng: String? = null,
        fallbackAddr: String? = null
    ): LocationReplacement? {
        val mode = effectiveWatermarkLocationMode(cfg)
        if (mode == WatermarkLocationMode.DEFAULT_ROM) return null

        recordContext(ctxCandidate)
        LocationResolver.syncCacheEpoch(resolveAppContext(ctxCandidate), cfg.locationCacheEpoch)
        val spoofedLoc = cfg.toSpoofedAndroidLocation()
        if (spoofedLoc == null) {
            recordLocation(locCandidate)
            if (locCandidate == null && lastKnownLocation.get() == null) {
                LocationResolver.parseDmsToLocation(fallbackLatlng)?.let {
                    recordLocation(it, isParsedFallback = true)
                }
            }
        }

        val detail = cfg.resolvedWatermarkLocationDetail()
        val effectiveLoc = spoofedLoc ?: LocationResolver.selectFresherLocation(
            lastKnownLocation.get(),
            locCandidate
        )
        val latE4 = effectiveLoc?.let { (it.latitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        val lngE4 = effectiveLoc?.let { (it.longitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        val effectiveFallbackLatlng = when {
            spoofedLoc != null -> LocationResolver.formatDms(spoofedLoc)
            effectiveLoc != null && effectiveLoc.provider != PARSED_LOCATION_PROVIDER ->
                LocationResolver.formatDms(effectiveLoc)
            else -> fallbackLatlng
        }
        val effectiveFallbackAddr = if (spoofedLoc != null) null else fallbackAddr
        val cacheKey = "${cfg.locationCacheEpoch}|${mode.key}|${detail.key}|${cfg.customLocationText}|$latE4|$lngE4|" +
            "${effectiveFallbackLatlng.orEmpty()}|${effectiveFallbackAddr.orEmpty()}"
        val now = SystemClock.elapsedRealtime()
        cachedLocReplacement?.let { cached ->
            if (cached.key == cacheKey && (now - cached.elapsedMs) in 0L..LOCATION_REPLACEMENT_TTL_MS) {
                return cached.value
            }
        }

        val result = computeLocationReplacement(
            cfg,
            mode,
            detail,
            ctxCandidate,
            effectiveLoc,
            effectiveFallbackLatlng,
            effectiveFallbackAddr
        )
        if (result != null && !result.isDmsFallback) {
            cachedLocReplacement = CachedLocationReplacement(cacheKey, result, now)
        }
        return result
    }

    private fun computeLocationReplacement(
        cfg: SpoofConfig,
        mode: WatermarkLocationMode,
        detail: WatermarkLocationDetail,
        ctxCandidate: Any?,
        loc: Location?,
        fallbackLatlng: String?,
        fallbackAddr: String?
    ): LocationReplacement? {
        if (mode == WatermarkLocationMode.CUSTOM) {
            val custom = cfg.customLocationText.trim()
            val dms = (loc?.let { LocationResolver.formatDms(it) }
                ?: fallbackLatlng?.trim()?.takeIf { !LocationResolver.containsCjk(it) }).orEmpty()
            if (custom.isNotEmpty()) {
                val wrappedCustom = LocationResolver.wrapLocationToTwoLines(custom)
                return LocationReplacement(
                    displayText = wrappedCustom,
                    shortAddress = wrappedCustom,
                    fullAddress = wrappedCustom,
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
        val resolved = LocationResolver.resolve(ctx, loc, mode, detail)
        val chosen = resolved.pickAddress(detail).ifBlank { resolved.dmsCoords }
        if (chosen.isEmpty()) return null
        val wrappedFull = LocationResolver.wrapLocationToTwoLines(
            resolved.fullAddress.ifBlank { chosen }
        )
        val isDmsFallback = (chosen == resolved.dmsCoords)
        val display = when {
            isDmsFallback -> chosen
            detail == WatermarkLocationDetail.FULL -> wrappedFull
            else -> LocationResolver.wrapLocationToTwoLines(chosen)
        }
        if (!isDmsFallback && display.isNotBlank()) {
            if (display != lastResolvedDisplayText) {
                lastResolvedDisplayText = display
                resolvedAddressGen.incrementAndGet()
                verifiedCloudZipKey = ""
            }
            if (LocationResolver.hasVietnameseDiacritics(display)) {
                lastResolvedViAnchor = ResolvedAddressAnchor(
                    normalizedText = normalizeAddressForAnchor(display),
                    lat = loc.latitude,
                    lng = loc.longitude
                )
            }
        }
        return LocationReplacement(
            displayText = display,
            shortAddress = resolved.shortAddress.ifBlank { display },
            fullAddress = wrappedFull,
            dmsCoords = resolved.dmsCoords,
            customMode = false,
            dmsMode = false,
            isDmsFallback = isDmsFallback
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
                    val spoofedLoc = cfg.toSpoofedAndroidLocation()
                    val locArg = chain.args.firstOrNull { it is Location } as? Location
                    if (spoofedLoc == null) {
                        recordLocation(locArg)
                    }
                    val isSupport = chain.args.getOrNull(1) as? Boolean ?: false
                    val locIdx = m.parameterTypes.indexOfFirst { it == Location::class.java }
                    val strIdx = m.parameterTypes.indexOfFirst { it == String::class.java }
                    if (isSupport && (locIdx >= 0 || strIdx >= 0)) {
                        if (spoofedLoc != null) {
                            val newArgs = chain.args.toTypedArray()
                            if (locIdx >= 0) newArgs[locIdx] = Location(spoofedLoc)
                            if (strIdx >= 0) newArgs[strIdx] = LocationResolver.formatDms(spoofedLoc)
                            return@tryHook chain.proceed(newArgs)
                        }
                        val realCached = lastKnownLocation.get()
                            ?.takeIf { it.provider != PARSED_LOCATION_PROVIDER }
                        val bestLoc = LocationResolver.selectFresherLocation(realCached, locArg)
                        if (bestLoc != null) {
                            val newArgs = chain.args.toTypedArray()
                            var modified = false
                            if (locIdx >= 0 && (locArg == null || bestLoc !== locArg)) {
                                newArgs[locIdx] = Location(bestLoc)
                                modified = true
                            }
                            if (strIdx >= 0) {
                                val curStr = newArgs[strIdx] as? String
                                val freshDms = LocationResolver.formatDms(bestLoc)
                                if (freshDms.isNotEmpty() &&
                                    (curStr.isNullOrEmpty() || bestLoc !== locArg || freshDms != curStr)
                                ) {
                                    newArgs[strIdx] = freshDms
                                    modified = true
                                }
                            }
                            if (modified) {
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
                    if (cfg.effectiveWatermarkDeviceName().isNotEmpty() ||
                        cfg.stripGps ||
                        cfg.hideWatermarkExif ||
                        shouldSpoofWatermarkLocation(cfg)
                    ) {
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
                    (cfg.stripGps || shouldSpoofWatermarkLocation(cfg))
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
                    (!cfg.stripGps && !shouldSpoofWatermarkLocation(cfg))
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

    private fun cloudWaterConfigSig(cfg: SpoofConfig): String {
        val loc = cfg.toSpoofedAndroidLocation() ?: lastKnownLocation.get()
        val latE4 = loc?.let { (it.latitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        val lngE4 = loc?.let { (it.longitude * 10_000.0).roundToLong() } ?: Long.MIN_VALUE
        return "${cfg.stripGps}|${cfg.watermarkLocationMode}|${cfg.watermarkLocationDetail}|" +
            "${cfg.customLocationText}|${cfg.gpsSpoofEnabled}|${cfg.gpsLatitude}|${cfg.gpsLongitude}|" +
            "${cfg.locationCacheEpoch}|$latE4|$lngE4|${resolvedAddressGen.get()}"
    }

    private fun computeZipSignature(bytes: ByteArray, cfg: SpoofConfig): String {
        val crc = CRC32().apply { update(bytes) }.value
        return "${bytes.size}_${crc}_${cloudWaterConfigSig(cfg)}"
    }

    private fun processCloudWaterZipBytes(rawZip: ByteArray, cfg: SpoofConfig): ByteArray {
        if (!isZipBytes(rawZip)) return rawZip
        val stripGps = cfg.stripGps
        val spoofLoc = !stripGps && shouldSpoofWatermarkLocation(cfg)
        if (!stripGps && !spoofLoc) return rawZip

        val rawSig = computeZipSignature(rawZip, cfg)
        if (rawSig == verifiedCloudZipKey) return rawZip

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
                                    when {
                                        stripGps -> sanitizeCloudWaterUserConfigJson(rawStr)
                                        spoofLoc -> rewriteCloudWaterLocationJson(rawStr, cfg)
                                        else -> null
                                    }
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
                    "Patched CLOUD_WATER userConfig.json (stripGps=$stripGps, locMode=${cfg.watermarkLocationMode})"
                )
                val outBytes = baos.toByteArray()
                verifiedCloudZipKey = computeZipSignature(outBytes, cfg)
                outBytes
            } else {
                verifiedCloudZipKey = rawSig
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

    private fun normalizeAddressForAnchor(raw: String): String {
        return raw.trim().replace(Regex("""\s+"""), " ")
    }

    private fun shouldKeepExistingViAddress(
        existing: String,
        existingLatlng: String? = null,
        currentLoc: Location? = null
    ): Boolean {
        val t = existing.trim()
        if (t.isEmpty() ||
            !LocationResolver.hasVietnameseDiacritics(t) ||
            LocationResolver.containsCjk(t) ||
            containsDmsCoords(t)
        ) {
            return false
        }
        val cur = currentLoc ?: lastKnownLocation.get() ?: return false
        val anchor = lastResolvedViAnchor
        if (anchor != null && anchor.normalizedText == normalizeAddressForAnchor(t)) {
            val distM = LocationResolver.approxDistanceMeters(
                anchor.lat,
                anchor.lng,
                cur.latitude,
                cur.longitude
            )
            return distM.isFinite() && distM < KEEP_EXISTING_VI_ADDR_MAX_DISTANCE_M
        }
        // Moving fast (>= 18 km/h) with an unanchored previous Vietnamese string: do not retain stale text.
        if (cur.hasSpeed() && cur.speed >= 5.0f) {
            return false
        }
        val prev = LocationResolver.parseDmsToLocation(existingLatlng) ?: return false
        val distM = LocationResolver.approxDistanceMeters(
            prev.latitude,
            prev.longitude,
            cur.latitude,
            cur.longitude
        )
        return distM.isFinite() && distM < KEEP_EXISTING_VI_ADDR_MAX_DISTANCE_M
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
                val preserveViAddr = replacement.isDmsFallback &&
                    effectiveWatermarkLocationMode(cfg) == WatermarkLocationMode.AUTO_VI &&
                    !cfg.hasValidSpoofGps()
                if (!preserveViAddr) {
                    putIfDifferent("location_data_address", replacement.displayText)
                    putIfDifferent("location_data_complete_address", replacement.displayText)
                    if (json.has("last_tag_address") && lastTagStr.isNotEmpty()) {
                        putIfDifferent("last_tag_address", replacement.displayText)
                    }
                } else {
                    val currentLoc = lastKnownLocation.get()
                    if (!shouldKeepExistingViAddress(addrStr, latlngStr, currentLoc)) {
                        putIfDifferent("location_data_address", replacement.displayText)
                    }
                    if (!shouldKeepExistingViAddress(completeStr, latlngStr, currentLoc)) {
                        putIfDifferent("location_data_complete_address", replacement.displayText)
                    }
                    if (json.has("last_tag_address") &&
                        lastTagStr.isNotEmpty() &&
                        !shouldKeepExistingViAddress(lastTagStr, latlngStr, currentLoc)
                    ) {
                        putIfDifferent("last_tag_address", replacement.displayText)
                    }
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
                val wmObj = chain.thisObject
                if (!cfg.enabled) {
                    wmObj?.let {
                        invalidateWatermarkStamp(it)
                        runCatching { restoreWatermarkOverridesIfNeeded(it, targets, cfg) }
                    }
                    return@tryHook chain.proceed()
                }
                val cleanName = cfg.effectiveWatermarkDeviceName()
                val ret = if (cleanName.isNotEmpty()) {
                    val newArgs = chain.args.toTypedArray()
                    if (newArgs.size >= 2) {
                        newArgs[0] = ""
                        newArgs[1] = cleanName
                    }
                    chain.proceed(newArgs)
                } else {
                    chain.proceed()
                }
                if (wmObj != null) {
                    invalidateWatermarkStamp(wmObj)
                    if (cleanName.isNotEmpty() ||
                        cfg.stripGps ||
                        cfg.hideWatermarkExif ||
                        shouldSpoofWatermarkLocation(cfg)
                    ) {
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg, force = true) }
                    } else {
                        runCatching { restoreWatermarkOverridesIfNeeded(wmObj, targets, cfg) }
                    }
                }
                ret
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
                val cleanName = cfg.effectiveWatermarkDeviceName()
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
                    runCatching {
                        updateTrackedBaseScale(baseModelTextScaleMap, newBase, targets)
                        updateTrackedBaseScale(baseLocationScaleMap, newBase, targets)
                    }
                }
                val cfg = readConfig()
                if (cfg.enabled) {
                    val cleanName = cfg.effectiveWatermarkDeviceName()
                    if (cleanName.isNotEmpty() ||
                        cfg.stripGps ||
                        cfg.hideWatermarkExif ||
                        shouldSpoofWatermarkLocation(cfg)
                    ) {
                        chain.thisObject?.let { wmObj ->
                            invalidateWatermarkStamp(wmObj)
                            runCatching { sanitizeWatermarkTree(wmObj, targets, cfg, force = true) }
                        }
                    }
                }
                ret
            }
        }

        // 2b. Clean serialized model text, optional EXIF template, location wrap, and GPS nodes in vs.o.e(JSONArray, ...)
        targets.wmTextSerializeMethod?.let { m ->
            installElementSerializeHooks(listOf(m), targets)
        }

        // 3. Sanitize watermark layout tree right before any render/export method on watermark.a
        targets.wmRenderEntryMethods.forEach { renderMethod ->
            tryHook(renderMethod) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    if (cfg.effectiveWatermarkDeviceName().isNotEmpty() ||
                        cfg.stripGps ||
                        cfg.hideWatermarkExif ||
                        shouldSpoofWatermarkLocation(cfg)
                    ) {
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
                    (cfg.stripGps || shouldSpoofWatermarkLocation(cfg))
                ) {
                    return@tryHook processCloudWaterZipBytes(ret, cfg)
                }
                ret
            }
        }

        // 3b. Keep optical Exif node enabled while blanking only its rendered text on saveExifSwitch
        targets.wmExifSwitchMethod?.let { m ->
            tryHook(m) { chain ->
                val ret = chain.proceed()
                val cfg = readConfig()
                if (cfg.enabled && cfg.hideWatermarkExif) {
                    chain.thisObject?.let { wmObj ->
                        invalidateWatermarkStamp(wmObj)
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg, force = true) }
                    }
                }
                ret
            }
        }

        // 3c. Hide only the optical spec string on WmExifView.o(int, String, float, int) while preserving enabled state & location
        targets.wmExifViewUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val ret = chain.proceed()
                val cfg = readConfig()
                if (cfg.enabled && cfg.hideWatermarkExif) {
                    chain.thisObject?.let { viewObj ->
                        runCatching { writeWmTextValue(viewObj, targets, HIDDEN_EXIF_PLACEHOLDER) }
                    }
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
                    val disableLogo = cfg.effectiveWatermarkDeviceName().isNotEmpty() &&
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
                        if (cfg.effectiveWatermarkDeviceName().isNotEmpty() && isXiaomiLogoElement(viewObj, targets)) {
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
                if (cfg.enabled && cfg.effectiveWatermarkDeviceName().isNotEmpty()) {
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
                val newArgs = chain.args.toTypedArray()
                var modified = false
                if (newArgs.size >= 5) {
                    val rawFocal = (newArgs[0] as? Int)?.takeIf { it > 0 }
                    val rawAp = (newArgs[4] as? Float)?.takeIf { it > 0f && it.isFinite() }?.toDouble()
                    lastWmLiveFocal35 = rawFocal
                    lastWmLiveFNumber = rawAp

                    if (cfg.customOpticalEnabled) {
                        SpoofConfig.parseClampedIso(cfg.iso)?.let { newArgs[1] = it; modified = true }
                        cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                            formatSpeedForWatermark(raw).takeIf { it.isNotEmpty() }?.let { newArgs[3] = it; modified = true }
                        }
                    }

                    val resolved = resolveWatermarkOptics(cfg, rawFocal, rawAp)
                    resolved.watermarkFocalMm?.let { wmFocal ->
                        if (rawFocal == null || wmFocal != rawFocal) {
                            newArgs[0] = wmFocal
                            modified = true
                        }
                    }
                    resolved.finalFNumber?.let { finalAp ->
                        if (rawAp == null || abs(finalAp - rawAp) > 1e-3) {
                            newArgs[4] = finalAp.toFloat()
                            modified = true
                        }
                    }
                }
                val proceedRet = if (modified) chain.proceed(newArgs) else chain.proceed()
                if (cfg.effectiveWatermarkDeviceName().isNotEmpty() ||
                    cfg.stripGps ||
                    cfg.hideWatermarkExif ||
                    shouldSpoofWatermarkLocation(cfg)
                ) {
                    chain.thisObject?.let { wmObj ->
                        invalidateWatermarkStamp(wmObj)
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg, force = true) }
                    }
                }
                proceedRet
            }
        }

        // 9. Watermark optical params (Standard Leica view): v0(int focal, String speed, float aperture, int iso)
        targets.wmSetStdExifMethod?.let { m ->
            tryHook(m) { chain ->
                val cfg = readConfig()
                if (!cfg.enabled) return@tryHook chain.proceed()
                val newArgs = chain.args.toTypedArray()
                var modified = false
                if (newArgs.size >= 4) {
                    val rawFocal = (newArgs[0] as? Int)?.takeIf { it > 0 }
                    val rawAp = (newArgs[2] as? Float)?.takeIf { it > 0f && it.isFinite() }?.toDouble()
                    lastWmLiveFocal35 = rawFocal
                    lastWmLiveFNumber = rawAp

                    if (cfg.customOpticalEnabled) {
                        cfg.exposureTime.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                            formatSpeedForWatermark(raw).takeIf { it.isNotEmpty() }?.let { newArgs[1] = it; modified = true }
                        }
                        SpoofConfig.parseClampedIso(cfg.iso)?.let { newArgs[3] = it; modified = true }
                    }

                    val resolved = resolveWatermarkOptics(cfg, rawFocal, rawAp)
                    resolved.watermarkFocalMm?.let { wmFocal ->
                        if (rawFocal == null || wmFocal != rawFocal) {
                            newArgs[0] = wmFocal
                            modified = true
                        }
                    }
                    resolved.finalFNumber?.let { finalAp ->
                        if (rawAp == null || abs(finalAp - rawAp) > 1e-3) {
                            newArgs[2] = finalAp.toFloat()
                            modified = true
                        }
                    }
                }
                val proceedRet = if (modified) chain.proceed(newArgs) else chain.proceed()
                if (cfg.effectiveWatermarkDeviceName().isNotEmpty() ||
                    cfg.stripGps ||
                    cfg.hideWatermarkExif ||
                    shouldSpoofWatermarkLocation(cfg)
                ) {
                    chain.thisObject?.let { wmObj ->
                        invalidateWatermarkStamp(wmObj)
                        runCatching { sanitizeWatermarkTree(wmObj, targets, cfg, force = true) }
                    }
                }
                proceedRet
            }
        }

        // 9b. Optional Collage / Decoration text item (LDs/c;->e(LCs/a;)V) auto-scale for DEVICE_NAME
        targets.wmDecorTextUpdateMethod?.let { m ->
            tryHook(m) { chain ->
                val decorItem = chain.thisObject
                if (decorItem != null) {
                    val cfg = readConfig()
                    val cleanName = if (cfg.enabled) cfg.effectiveWatermarkDeviceName() else ""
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
                val cleanName = cfg.effectiveWatermarkDeviceName()
                if (cleanName.isEmpty()) return@tryHook ret
                cleanClassicWatermarkName(cleanName)
            }
        }
    }

    private fun interceptTwoArgLocationSetter(chain: XposedInterface.Chain): Any? {
        invalidateWatermarkStamp(chain.thisObject)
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
            if (newArgs.size >= 3) {
                val rawLatlng = (newArgs[1] as? String).orEmpty()
                val freshLoc = getFreshRealLastKnownLocation()
                if (rawLatlng.isNotBlank() && freshLoc != null) {
                    val freshDms = LocationResolver.formatDms(freshLoc)
                    if (freshDms.isNotEmpty() && freshDms != rawLatlng) {
                        newArgs[1] = freshDms
                        return chain.proceed(newArgs)
                    }
                }
            }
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

    /**
     * Hook handler for watermark.a;->F0(Context, String mixTextId, String latlng, String address)V.
     * Preserves newArgs[1] (mixTextId) and only rewrites newArgs[2] (latlng) and newArgs[3] (address).
     */
    private fun interceptMixLocationSetter(chain: XposedInterface.Chain): Any? {
        invalidateWatermarkStamp(chain.thisObject)
        val ctxArg = chain.args.getOrNull(0)
        recordContext(ctxArg)
        val cfg = readConfig()
        if (!cfg.enabled) return chain.proceed()

        val newArgs = chain.args.toTypedArray()
        if (newArgs.size < 4) return chain.proceed()
        if (cfg.stripGps) {
            newArgs[2] = ""
            newArgs[3] = ""
            return chain.proceed(newArgs)
        }

        val rawLatlng = (newArgs[2] as? String).orEmpty()
        val rawAddr = (newArgs[3] as? String).orEmpty()
        if (!shouldSpoofWatermarkLocation(cfg)) {
            val freshLoc = getFreshRealLastKnownLocation()
            if (rawLatlng.isNotBlank() && freshLoc != null) {
                val freshDms = LocationResolver.formatDms(freshLoc)
                if (freshDms.isNotEmpty() && freshDms != rawLatlng) {
                    newArgs[2] = freshDms
                    return chain.proceed(newArgs)
                }
            }
            return chain.proceed()
        }
        if (rawLatlng.isBlank() && rawAddr.isBlank()) {
            return chain.proceed()
        }

        val replacement = resolveLocationReplacement(cfg, ctxArg, null, rawLatlng, rawAddr)
        if (replacement != null) {
            newArgs[2] = when {
                replacement.customMode -> replacement.displayText
                replacement.dmsMode -> replacement.dmsCoords
                else -> replacement.dmsCoords.ifEmpty { rawLatlng }
            }
            newArgs[3] = replacement.displayText
            return chain.proceed(newArgs)
        }

        var scrubbed = false
        if (LocationResolver.containsCjk(rawLatlng)) {
            newArgs[2] = ""
            scrubbed = true
        }
        if (LocationResolver.containsCjk(rawAddr)) {
            newArgs[3] = ""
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

                val spoofedLoc = cfg.toSpoofedAndroidLocation()
                if (spoofedLoc == null) {
                    recordLocation(locArg)
                }
                val effectiveLoc = spoofedLoc ?: LocationResolver.selectFresherLocation(
                    lastKnownLocation.get(),
                    locArg
                )
                if (!shouldSpoofWatermarkLocation(cfg) || effectiveLoc == null) {
                    return@tryHook chain.proceed()
                }

                val replacement = resolveLocationReplacement(cfg, null, effectiveLoc)
                if (replacement != null && thisObj != null) {
                    val dms = replacement.dmsCoords.ifEmpty { LocationResolver.formatDms(effectiveLoc) }
                    val tagList = if (replacement.isDmsFallback) {
                        emptyList()
                    } else {
                        listOf(replacement.displayText, replacement.shortAddress, replacement.fullAddress)
                            .filter { it.isNotBlank() && !LocationResolver.containsCjk(it) }
                            .distinct()
                    }
                    if (populateKnownLu5cFields(
                            obj = thisObj,
                            loc = effectiveLoc,
                            dms = dms,
                            simpleAddr = replacement.displayText,
                            completeAddr = replacement.displayText,
                            tagList = tagList,
                            updateAddresses = !replacement.isDmsFallback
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

                val spoofedLoc = cfg.toSpoofedAndroidLocation()
                if (spoofedLoc != null) {
                    return@tryHook LocationResolver.formatDms(spoofedLoc)
                }

                val origRet = chain.proceed() as? String
                val freshLoc = getFreshRealLastKnownLocation()
                if (freshLoc != null && (!origRet.isNullOrEmpty() || !normalLocRecordingDisabled)) {
                    return@tryHook LocationResolver.formatDms(freshLoc)
                }
                if (lastKnownLocation.get() == null) {
                    LocationResolver.parseDmsToLocation(origRet)?.let {
                        recordLocation(it, isParsedFallback = true)
                    }
                }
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

                val spoofedLoc = cfg.toSpoofedAndroidLocation()
                if (spoofedLoc == null) {
                    recordLocation(locArg)
                }
                val (hasLoc, curLatlng, curAddr) = readLocationPrepareData(ret)
                val effectiveLoc = spoofedLoc ?: LocationResolver.selectFresherLocation(
                    lastKnownLocation.get(),
                    locArg
                )
                if (!shouldSpoofWatermarkLocation(cfg)) {
                    if (hasLoc && effectiveLoc != null && effectiveLoc.provider != PARSED_LOCATION_PROVIDER &&
                        LocationResolver.isLocationFresh(effectiveLoc)
                    ) {
                        val freshDms = LocationResolver.formatDms(effectiveLoc)
                        if (freshDms.isNotEmpty() && freshDms != curLatlng) {
                            runCatching { patchLocationPrepareData(ret, active = true, latlng = freshDms, address = curAddr) }
                        }
                    }
                    return@tryHook ret
                }

                if (!hasLoc && curLatlng.isEmpty() && curAddr.isEmpty() && effectiveLoc == null) {
                    return@tryHook ret
                }

                val replacement = resolveLocationReplacement(cfg, null, effectiveLoc, curLatlng, curAddr)
                if (replacement != null) {
                    val newLatlng = when {
                        replacement.customMode -> replacement.displayText
                        else -> replacement.dmsCoords.ifEmpty { curLatlng }
                    }
                    val keepExistingAddr = replacement.isDmsFallback &&
                        effectiveWatermarkLocationMode(cfg) == WatermarkLocationMode.AUTO_VI &&
                        spoofedLoc == null &&
                        shouldKeepExistingViAddress(curAddr, curLatlng, effectiveLoc)
                    val newAddr = if (keepExistingAddr) curAddr else replacement.displayText
                    runCatching { patchLocationPrepareData(ret, active = true, latlng = newLatlng, address = newAddr) }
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

        // 7. com.xiaomi.cam.watermark.a;->F0(Context, String mixTextId, String latlng, String address)V
        targets.wmSetMixLocationMethod?.let { m ->
            tryHook(m) { chain -> interceptMixLocationSetter(chain) }
        }

        // 8. com.xiaomi.cam.watermark.a;->z0(Context, String tagAddress)V
        targets.wmSetTagLocationMethod?.let { m ->
            tryHook(m) { chain ->
                invalidateWatermarkStamp(chain.thisObject)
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

                val spoofedLoc = cfg.toSpoofedAndroidLocation()
                if (spoofedLoc == null) {
                    recordLocation(locArg)
                }
                val effectiveLoc = spoofedLoc ?: locArg
                if (!shouldSpoofWatermarkLocation(cfg) || effectiveLoc == null) {
                    return@tryHook chain.proceed()
                }

                val replacement = resolveLocationReplacement(cfg, null, effectiveLoc)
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

        // 11. Preserve 2-line location wrapping, maxLines >= 2, and dynamic location scaling inside WmLocationView.q / WmMixTextView.q
        targets.wmLocationWrapMethod?.let { installLocationWrapHook(it, targets) }
        targets.wmMixLocationWrapMethod?.let { installLocationWrapHook(it, targets) }

        // 12. Promote active non-blank Location into the hidden-EXIF row in MIVI JSON layout & Preview rendering
        targets.wmLayoutSerializeMethod?.let { installLayoutSerializePromotionHook(it, targets) }
        targets.wmPreviewRenderMethod?.let { installPreviewRenderHook(it, targets) }
    }

    private fun installLocationWrapHook(m: Method, targets: ResolvedTargets) {
        tryHook(m) { chain ->
            val cfg = readConfig()
            val viewObj = chain.thisObject
            if (!cfg.enabled) {
                viewObj?.let { runCatching { restoreTrackedTextScale(it, baseLocationScaleMap, targets) } }
                return@tryHook chain.proceed()
            }
            if (cfg.stripGps) {
                if (viewObj == null || isActiveLocationNode(viewObj, targets)) {
                    viewObj?.let { runCatching { restoreTrackedTextScale(it, baseLocationScaleMap, targets) } }
                    return@tryHook ""
                }
                return@tryHook chain.proceed()
            }

            val ctxArg = chain.args.getOrNull(0)
            recordContext(ctxArg)
            val origText = chain.args.getOrNull(1) as? String ?: return@tryHook chain.proceed()
            val activeLocView = viewObj == null || isActiveLocationNode(viewObj, targets)
            if (!activeLocView) {
                return@tryHook chain.proceed()
            }
            var effectiveText = origText

            if (shouldSpoofWatermarkLocation(cfg) && origText.isNotBlank()) {
                val rep = resolveLocationReplacement(cfg, ctxArg, null, null, origText)
                effectiveText = when {
                    rep != null -> {
                        val keepExistingVi = rep.isDmsFallback &&
                            effectiveWatermarkLocationMode(cfg) == WatermarkLocationMode.AUTO_VI &&
                            !cfg.hasValidSpoofGps() &&
                            shouldKeepExistingViAddress(origText, null, null)
                        when {
                            keepExistingVi -> origText
                            !rep.customMode && !rep.dmsMode &&
                                viewObj != null && isLatlngOnlyLocationNode(viewObj, targets) ->
                                rep.dmsCoords.ifEmpty { rep.displayText }
                            else -> rep.displayText
                        }
                    }
                    LocationResolver.containsCjk(origText) -> ""
                    !origText.contains('\n') -> {
                        val mode = effectiveWatermarkLocationMode(cfg)
                        val detail = cfg.resolvedWatermarkLocationDetail()
                        if (mode == WatermarkLocationMode.CUSTOM || detail == WatermarkLocationDetail.FULL) {
                            LocationResolver.wrapLocationToTwoLines(origText)
                        } else origText
                    }
                    else -> origText
                }
            } else if (!shouldSpoofWatermarkLocation(cfg) && containsDmsCoords(origText)) {
                val freshLoc = getFreshRealLastKnownLocation()
                if (freshLoc != null) {
                    val freshDms = LocationResolver.formatDms(freshLoc)
                    if (freshDms.isNotEmpty()) {
                        effectiveText = freshDms
                    }
                }
            }

            if (effectiveText.contains('\n')) {
                val twoLine = LocationResolver.wrapLocationToTwoLines(effectiveText)
                val factor = SpoofConfig.computeLocationTextScale(twoLine, cfg.hideWatermarkExif)
                if (viewObj != null) {
                    runCatching {
                        ensureLocationMaxLines(viewObj, 2, targets)
                        if (abs(factor - 1.0f) > 1e-4f) {
                            applyTrackedTextScale(viewObj, baseLocationScaleMap, factor, targets)
                        } else {
                            restoreTrackedTextScale(viewObj, baseLocationScaleMap, targets)
                        }
                    }
                }
                return@tryHook twoLine
            }

            val result = if (effectiveText != origText) {
                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) newArgs[1] = effectiveText
                chain.proceed(newArgs)
            } else {
                chain.proceed()
            }
            if (viewObj != null) {
                val finalText = (result as? String).orEmpty()
                runCatching {
                    if (finalText.isNotBlank()) {
                        val factor = SpoofConfig.computeLocationTextScale(finalText, cfg.hideWatermarkExif)
                        if (finalText.contains('\n')) {
                            ensureLocationMaxLines(viewObj, 2, targets)
                        }
                        if (abs(factor - 1.0f) > 1e-4f) {
                            applyTrackedTextScale(viewObj, baseLocationScaleMap, factor, targets)
                        } else {
                            restoreTrackedTextScale(viewObj, baseLocationScaleMap, targets)
                        }
                    } else {
                        restoreTrackedTextScale(viewObj, baseLocationScaleMap, targets)
                    }
                }
            }
            result
        }
    }

    private fun isCameraActivityForeground(): Boolean {
        return activeCameraActivities.isNotEmpty()
    }

    private fun installNormalLocationManagerHooks(targets: ResolvedTargets) {
        // 1. Mark active Li6/f$a;->onLocationChanged(Location)V stack so we only block Li6/f;->k()
        //    when triggered by onLocationChanged in foreground (never blocking onPause/onStop).
        targets.normalLocListenerOnChangedMethod?.let { m ->
            tryHook(m) { chain ->
                val loc = chain.args.getOrNull(0) as? Location
                if (loc != null) {
                    runCatching { handlePassiveLocationUpdate(loc) }
                }
                val prevFlag = inNormalLocOnChangedThreadLocal.get() == true
                inNormalLocOnChangedThreadLocal.set(true)
                try {
                    chain.proceed()
                } finally {
                    if (prevFlag) {
                        inNormalLocOnChangedThreadLocal.set(true)
                    } else {
                        inNormalLocOnChangedThreadLocal.remove()
                    }
                }
            }
        }

        // 2. Prevent NormalLocationManager (Li6/f;->k()) from removing the GNSS listener immediately
        //    after the first network/gps fix while Camera is active in foreground.
        targets.normalLocStopGpsMethod?.let { m ->
            tryHook(m) { chain ->
                val fromOnChanged = inNormalLocOnChangedThreadLocal.get() == true
                if (fromOnChanged && isCameraActivityForeground()) {
                    val cfg = readConfig()
                    if (cfg.enabled && !cfg.stripGps && !cfg.hasValidSpoofGps()) {
                        return@tryHook null
                    }
                }
                chain.proceed()
            }
        }

        // 3. Prevent validateLocation (Li6/f;->l(Location)V) from mutating stale location timestamps
        //    to `now`, which otherwise causes Li6/f;->i() to reject genuinely fresher fixes.
        targets.normalLocValidateMethod?.let { m ->
            tryHook(m) { chain ->
                if (m.returnType == Void.TYPE) {
                    val cfg = readConfig()
                    if (cfg.enabled && !cfg.stripGps && !cfg.hasValidSpoofGps()) {
                        val loc = chain.args.firstOrNull { it is Location } as? Location
                        if (loc != null && abs(System.currentTimeMillis() - loc.time) > 60_000L) {
                            return@tryHook null
                        }
                    }
                }
                chain.proceed()
            }
        }

        // 4. Intercept NormalLocationManager.b() (getCurrentLocation) and c() (record-gated getter)
        //    so stale network fixes never shadow fresher GNSS fixes, and spoof/strip modes stay unified.
        targets.normalLocGetCurrentMethod?.let { m ->
            tryHook(m) { chain -> interceptNormalLocationGetter(chain, isRecordGated = false) }
        }
        targets.normalLocGetRecordMethod?.let { m ->
            tryHook(m) { chain -> interceptNormalLocationGetter(chain, isRecordGated = true) }
        }
    }

    private fun interceptNormalLocationGetter(
        chain: XposedInterface.Chain,
        isRecordGated: Boolean
    ): Any? {
        if (inNormalLocGetterThreadLocal.get() == true) {
            return chain.proceed()
        }
        val cfg = readConfig()
        if (!cfg.enabled) return chain.proceed()
        if (cfg.stripGps) return null

        val spoofedLoc = cfg.toSpoofedAndroidLocation()
        if (spoofedLoc != null) {
            return spoofedLoc
        }

        val thisObj = chain.thisObject
        val recordingDisabled = isNormalLocationRecordingDisabled(thisObj)
        if (isRecordGated) {
            normalLocRecordingDisabled = recordingDisabled
            if (recordingDisabled) {
                return null
            }
        }

        inNormalLocGetterThreadLocal.set(true)
        val orig = try {
            chain.proceed() as? Location
        } finally {
            inNormalLocGetterThreadLocal.remove()
        }
        if (isRecordGated && orig == null && recordingDisabled) {
            return null
        }

        var best = selectBestNormalLocation(thisObj, orig)
        if (best == null || !LocationResolver.isLocationFresh(best, NORMAL_LOC_STALE_PROBE_AGE_MS)) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val prevProbe = lastBestLastKnownProbeElapsedMs.get()
            if (nowElapsed - prevProbe >= NORMAL_LOC_PROBE_THROTTLE_MS &&
                lastBestLastKnownProbeElapsedMs.compareAndSet(prevProbe, nowElapsed)
            ) {
                val ctx = resolveAppContext()
                if (ctx != null) {
                    val probed = runCatching { LocationResolver.pickBestLastKnownLocation(ctx) }.getOrNull()
                    if (probed != null && probed.provider != PARSED_LOCATION_PROVIDER) {
                        best = LocationResolver.selectFresherLocation(best, probed)
                    }
                }
            }
        }
        if (best != null && best.provider != PARSED_LOCATION_PROVIDER) {
            recordLocation(best)
            return Location(best)
        }
        return orig
    }

    private fun isNormalLocationRecordingDisabled(mgrObj: Any?): Boolean {
        if (mgrObj == null) return false
        val meta = fieldMeta(mgrObj.javaClass)
        val flagField = meta.byName["b"]?.takeIf { it.type == Boolean::class.javaPrimitiveType }
            ?: meta.booleanFields.singleOrNull()
            ?: return false
        return runCatching { !flagField.getBoolean(mgrObj) }.getOrDefault(false)
    }

    private fun selectBestNormalLocation(mgrObj: Any?, orig: Location?): Location? {
        val realOrig = orig?.takeIf { it.provider != PARSED_LOCATION_PROVIDER }
        val realCached = lastKnownLocation.get()?.takeIf { it.provider != PARSED_LOCATION_PROVIDER }
        var best = LocationResolver.selectFresherLocation(realOrig, realCached)
        if (mgrObj == null) return best
        val meta = fieldMeta(mgrObj.javaClass)
        for (f in meta.locationFields) {
            val loc = runCatching { f.get(mgrObj) as? Location }.getOrNull()
            if (loc != null && loc.provider != PARSED_LOCATION_PROVIDER) {
                best = LocationResolver.selectFresherLocation(best, loc)
            }
        }
        for (f in meta.nonPrimitiveFields) {
            val fType = f.type
            if (!fType.isArray) continue
            val comp = fType.componentType ?: continue
            if (!LocationListener::class.java.isAssignableFrom(comp)) continue
            val arr = runCatching { f.get(mgrObj) }.getOrNull() ?: continue
            val len = runCatching { ReflectArray.getLength(arr) }.getOrDefault(0)
            for (idx in 0 until len) {
                val listener = runCatching { ReflectArray.get(arr, idx) }.getOrNull() ?: continue
                val lMeta = fieldMeta(listener.javaClass)
                for (lf in lMeta.locationFields) {
                    val loc = runCatching { lf.get(listener) as? Location }.getOrNull()
                    if (loc != null && loc.provider != PARSED_LOCATION_PROVIDER) {
                        best = LocationResolver.selectFresherLocation(best, loc)
                    }
                }
            }
        }
        return best
    }

    private fun installLocationLifecycleAndPassiveHooks(classLoader: ClassLoader) {
        val activityClasses = listOf(
            "com.android.camera.Camera",
            "com.xiaomi.camera.CameraActivity"
        ).mapNotNull { clsName ->
            runCatching { classLoader.loadClass(clsName) }.getOrNull()
        }

        fun isTrackedCameraActivity(obj: Any?): Boolean {
            return obj != null && activityClasses.any { it.isInstance(obj) }
        }

        val resumeMethods = linkedSetOf<Method>()
        val pauseMethods = linkedSetOf<Method>()
        val stopMethods = linkedSetOf<Method>()
        for (cls in activityClasses) {
            findLifecycleMethod(cls, "onResume")?.let(resumeMethods::add)
            findLifecycleMethod(cls, "onPause")?.let(pauseMethods::add)
            findLifecycleMethod(cls, "onStop")?.let(stopMethods::add)
        }

        for (m in resumeMethods) {
            tryHook(m) { chain ->
                val thisObj = chain.thisObject
                val tracked = isTrackedCameraActivity(thisObj)
                if (tracked && thisObj != null) {
                    activeCameraActivities.add(thisObj)
                    LocationResolver.setCameraForeground(true)
                    invalidateConfigCache()
                    recordContext(thisObj)
                }
                val ret = chain.proceed()
                if (tracked && thisObj != null) {
                    val ctx = resolveAppContext(thisObj)
                    val cfg = readConfig()
                    LocationResolver.syncCacheEpoch(ctx, cfg.locationCacheEpoch)
                    LocationResolver.initDiskCacheAsync(ctx)
                    ensureInProcessHardwareProfileAsync(ctx)
                    if (cfg.enabled && !cfg.stripGps) {
                        val mode = effectiveWatermarkLocationMode(cfg)
                        if (mode == WatermarkLocationMode.AUTO_VI || mode == WatermarkLocationMode.AUTO_EN) {
                            val spoofedLoc = cfg.toSpoofedAndroidLocation()
                            if (spoofedLoc != null) {
                                LocationResolver.prewarmAsync(
                                    context = ctx,
                                    lat = spoofedLoc.latitude,
                                    lng = spoofedLoc.longitude,
                                    mode = mode,
                                    detail = cfg.resolvedWatermarkLocationDetail(),
                                    requireForeground = true
                                )
                            } else {
                                LocationResolver.prewarmFromLastKnownAsync(
                                    context = ctx,
                                    mode = mode,
                                    detail = cfg.resolvedWatermarkLocationDetail()
                                )
                            }
                        }
                    }
                }
                ret
            }
        }

        for (m in pauseMethods) {
            tryHook(m) { chain ->
                val thisObj = chain.thisObject
                if (isTrackedCameraActivity(thisObj) && thisObj != null) {
                    activeCameraActivities.remove(thisObj)
                    if (activeCameraActivities.isEmpty()) {
                        LocationResolver.setCameraForeground(false)
                    }
                }
                chain.proceed()
            }
        }

        for (m in stopMethods) {
            tryHook(m) { chain ->
                val thisObj = chain.thisObject
                if (isTrackedCameraActivity(thisObj) && thisObj != null) {
                    activeCameraActivities.remove(thisObj)
                    if (activeCameraActivities.isEmpty()) {
                        LocationResolver.setCameraForeground(false)
                    }
                }
                chain.proceed()
            }
        }

        // Passive realtime GPS observation: piggyback on MiuiCamera's existing LocationListener
        // without opening a second GPS listener and without touching com.google.android.gms.
        for (m in LocationManager::class.java.declaredMethods) {
            if (m.name != "requestLocationUpdates") continue
            if (m.parameterTypes.none { it == LocationListener::class.java }) continue
            tryHook(m) { chain ->
                val listener = chain.args.firstOrNull { it is LocationListener } as? LocationListener
                if (listener != null) {
                    hookLocationListenerClass(listener.javaClass)
                }
                chain.proceed()
            }
        }
    }

    private fun findLifecycleMethod(startClass: Class<*>, methodName: String): Method? {
        var cls: Class<*>? = startClass
        while (cls != null && cls != Any::class.java) {
            val m = runCatching {
                cls.getDeclaredMethod(methodName).apply { isAccessible = true }
            }.getOrNull()
            if (m != null && !Modifier.isAbstract(m.modifiers) && !Modifier.isNative(m.modifiers)) {
                return m
            }
            cls = cls.superclass
        }
        return null
    }

    private fun hookLocationListenerClass(cls: Class<*>) {
        findDeclaredOrInheritedMethod(cls, "onLocationChanged", Location::class.java)?.let { m ->
            tryHook(m) { chain ->
                val loc = chain.args.getOrNull(0) as? Location
                if (loc != null) {
                    runCatching { handlePassiveLocationUpdate(loc) }
                }
                val prevFlag = inNormalLocOnChangedThreadLocal.get() == true
                inNormalLocOnChangedThreadLocal.set(true)
                try {
                    chain.proceed()
                } finally {
                    if (prevFlag) {
                        inNormalLocOnChangedThreadLocal.set(true)
                    } else {
                        inNormalLocOnChangedThreadLocal.remove()
                    }
                }
            }
        }
        findDeclaredOrInheritedMethod(cls, "onLocationChanged", List::class.java)?.let { m ->
            tryHook(m) { chain ->
                val list = chain.args.getOrNull(0) as? List<*>
                val loc = list?.lastOrNull() as? Location
                if (loc != null) {
                    runCatching { handlePassiveLocationUpdate(loc) }
                }
                val prevFlag = inNormalLocOnChangedThreadLocal.get() == true
                inNormalLocOnChangedThreadLocal.set(true)
                try {
                    chain.proceed()
                } finally {
                    if (prevFlag) {
                        inNormalLocOnChangedThreadLocal.set(true)
                    } else {
                        inNormalLocOnChangedThreadLocal.remove()
                    }
                }
            }
        }
    }

    private fun findDeclaredOrInheritedMethod(
        startClass: Class<*>,
        methodName: String,
        vararg paramTypes: Class<*>
    ): Method? {
        var cls: Class<*>? = startClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val m = runCatching {
                cls.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
            }.getOrNull()
            if (m != null && !Modifier.isAbstract(m.modifiers) && !Modifier.isNative(m.modifiers)) {
                return m
            }
            cls = cls.superclass
        }
        return null
    }

    private fun handlePassiveLocationUpdate(loc: Location) {
        normalLocRecordingDisabled = false
        val cfg = readConfig()
        if (!cfg.enabled || cfg.stripGps || cfg.hasValidSpoofGps()) return
        recordLocation(loc)
        val mode = effectiveWatermarkLocationMode(cfg)
        if (mode == WatermarkLocationMode.AUTO_VI || mode == WatermarkLocationMode.AUTO_EN) {
            LocationResolver.onPassiveLocationUpdate(
                context = resolveAppContext(),
                location = loc,
                mode = mode,
                detail = cfg.resolvedWatermarkLocationDetail()
            )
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

        val spoofedLoc = cfg.toSpoofedAndroidLocation()
        if (spoofedLoc == null) {
            recordLocation(locArg)
        }
        if (!shouldSpoofWatermarkLocation(cfg)) return chain.proceed()

        val effectiveLoc = spoofedLoc ?: locArg
        // Early return in beforeHookedMethod when a location is already known so ROM geocoder/Metok is skipped
        if (effectiveLoc != null || lastKnownLocation.get() != null) {
            val earlyReplacement = resolveLocationReplacement(
                cfg = cfg,
                ctxCandidate = ctxArg,
                locCandidate = effectiveLoc
            )
            if (earlyReplacement != null) {
                return earlyReplacement.displayText
            }
        }

        val origRet = chain.proceed() as? String
        if (parseRetDms && spoofedLoc == null && lastKnownLocation.get() == null) {
            LocationResolver.parseDmsToLocation(origRet)?.let {
                recordLocation(it, isParsedFallback = true)
            }
        }
        if (effectiveLoc == null && lastKnownLocation.get() == null && origRet.isNullOrEmpty()) {
            return ""
        }
        val replacement = resolveLocationReplacement(
            cfg = cfg,
            ctxCandidate = ctxArg,
            locCandidate = effectiveLoc,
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
        tagList: List<String>,
        updateAddresses: Boolean = true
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
            val nowMs = System.currentTimeMillis()
            fLatlng.isAccessible = true
            fSimple.isAccessible = true
            fComplete.isAccessible = true
            fLoc.isAccessible = true
            fLatlng.set(obj, dms)
            fLoc.set(obj, loc?.let { Location(it) })

            runCatching {
                val fLatlngTime = cls.getDeclaredField("g")
                fLatlngTime.isAccessible = true
                val latlngTs = if (loc != null) nowMs else 0L
                when (fLatlngTime.type) {
                    java.lang.Long::class.java -> fLatlngTime.set(obj, java.lang.Long.valueOf(latlngTs))
                    Long::class.javaPrimitiveType -> fLatlngTime.setLong(obj, latlngTs)
                }
            }

            if (updateAddresses) {
                fSimple.set(obj, simpleAddr)
                fComplete.set(obj, completeAddr)
            } else {
                // Do not freeze h/i with temporary DMS fallback so Lu5/c's scheduler retries once resolved.
                fSimple.set(obj, "")
                fComplete.set(obj, "")
            }

            runCatching {
                val fList = cls.getDeclaredField("e")
                if (MutableList::class.java.isAssignableFrom(fList.type)) {
                    fList.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    val existing = fList.get(obj) as? MutableList<String>
                    val targetList = if (updateAddresses) tagList else emptyList()
                    if (existing != null) {
                        synchronized(existing) {
                            existing.clear()
                            existing.addAll(targetList)
                        }
                    } else {
                        fList.set(obj, ArrayList(targetList))
                    }
                }
            }
            runCatching {
                val fTime = cls.getDeclaredField("l")
                if (fTime.type == Long::class.javaPrimitiveType) {
                    fTime.isAccessible = true
                    fTime.setLong(obj, if (loc != null && updateAddresses) nowMs else 0L)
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
                        runCatching { restoreTrackedTextScale(thisObj, baseModelTextScaleMap, targets) }
                    }
                    if (thisObj != null && isActiveLocationNode(thisObj, targets)) {
                        runCatching { restoreTrackedTextScale(thisObj, baseLocationScaleMap, targets) }
                    }
                    return@tryHook chain.proceed()
                }

                if (cfg.hideWatermarkExif && thisObj != null && isActiveWatermarkExifNode(thisObj, targets)) {
                    runCatching { writeWmTextValue(thisObj, targets, HIDDEN_EXIF_PLACEHOLDER) }
                }

                val cleanName = cfg.effectiveWatermarkDeviceName()
                var appliedModelScale: Float? = null
                if (thisObj != null &&
                    (targets.wmModelCls?.isInstance(thisObj) == true || extractViewId(thisObj, targets) == "model")
                ) {
                    appliedModelScale = if (cleanName.isNotEmpty()) {
                        applyTrackedTextScale(
                            thisObj,
                            baseModelTextScaleMap,
                            SpoofConfig.computeDeviceNameTextScale(cleanName),
                            targets
                        )
                    } else {
                        restoreTrackedTextScale(thisObj, baseModelTextScaleMap, targets)
                        null
                    }
                }

                val isLocNode = thisObj != null && isActiveLocationNode(thisObj, targets)
                var appliedLocScale: Float? = null
                if (thisObj != null && isLocNode) {
                    appliedLocScale = if (cfg.stripGps) {
                        restoreTrackedTextScale(thisObj, baseLocationScaleMap, targets)
                        null
                    } else {
                        syncLocationNodeWrapAndScale(thisObj, targets, cfg)
                    }
                }

                val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                val beforeLen = jsonArr?.length() ?: -1
                val ret = chain.proceed()

                if (jsonArr != null && beforeLen >= 0 && jsonArr.length() > beforeLen) {
                    for (idx in (jsonArr.length() - 1) downTo beforeLen) {
                        val item = jsonArr.optJSONObject(idx) ?: continue
                        val itemId = item.optString("id")
                        val isExifObj = isSerializedExifItem(item) ||
                            (thisObj != null && isActiveWatermarkExifNode(thisObj, targets))
                        if (cfg.hideWatermarkExif && isExifObj) {
                            item.put("text", HIDDEN_EXIF_PLACEHOLDER)
                            continue
                        }
                        if (itemId == "model" && cleanName.isNotEmpty()) {
                            item.put("text", cleanName)
                            item.put("margin_left", "0.0dp")
                            val scaleToWrite = appliedModelScale
                                ?: SpoofConfig.computeDeviceNameTextScale(cleanName)
                            item.put("scale", scaleToWrite.toDouble())
                        } else if (isExifObj) {
                            val rawText = item.optString("text")
                            if (rawText.contains("@{")) {
                                val patched = patchExifTemplateText(rawText, cfg)
                                if (patched != rawText) {
                                    item.put("text", patched)
                                }
                            }
                        }
                        if (cfg.stripGps) {
                            if (sanitizeSerializedWatermarkItem(item) == 2) {
                                jsonArr.remove(idx)
                            }
                        } else {
                            val itemIsLoc = isLocNode || itemId == "location" || itemId.startsWith("location_")
                            if (itemIsLoc) {
                                if (shouldSpoofWatermarkLocation(cfg)) {
                                    val rawText = item.optString("text")
                                    if (rawText.isNotBlank()) {
                                        val rep = resolveLocationReplacement(
                                            cfg = cfg,
                                            ctxCandidate = null,
                                            locCandidate = null,
                                            fallbackLatlng = rawText.takeIf { lastKnownLocation.get() == null },
                                            fallbackAddr = rawText
                                        )
                                        if (rep != null) {
                                            val newText = if (
                                                !rep.customMode &&
                                                !rep.dmsMode &&
                                                thisObj != null &&
                                                isLatlngOnlyLocationNode(thisObj, targets)
                                            ) {
                                                rep.dmsCoords.ifEmpty { rep.displayText }
                                            } else {
                                                rep.displayText
                                            }
                                            item.put("text", newText)
                                        } else if (LocationResolver.containsCjk(rawText)) {
                                            item.put("text", "")
                                        }
                                    }
                                } else {
                                    val rawText = item.optString("text")
                                    if (containsDmsCoords(rawText)) {
                                        val freshLoc = getFreshRealLastKnownLocation()
                                        if (freshLoc != null) {
                                            val freshDms = LocationResolver.formatDms(freshLoc)
                                            if (freshDms.isNotEmpty() && freshDms != rawText) {
                                                item.put("text", freshDms)
                                            }
                                        }
                                    }
                                }
                                val finalLocText = item.optString("text")
                                if (finalLocText.isNotBlank()) {
                                    val factor = SpoofConfig.computeLocationTextScale(finalLocText, cfg.hideWatermarkExif)
                                    val locScale = when {
                                        thisObj != null && abs(factor - 1.0f) > 1e-4f -> {
                                            if (finalLocText.contains('\n')) {
                                                ensureLocationMaxLines(thisObj, 2, targets)
                                            }
                                            applyTrackedTextScale(
                                                thisObj,
                                                baseLocationScaleMap,
                                                factor,
                                                targets
                                            )
                                        }
                                        else -> appliedLocScale
                                    }
                                    if (locScale != null) {
                                        item.put("scale", locScale.toDouble())
                                    }
                                }
                            }
                        }
                    }
                }
                ret
            }
        }
    }

    private fun installLayoutSerializePromotionHook(m: Method, targets: ResolvedTargets) {
        tryHook(m) { chain ->
            val cfg = readConfig()
            val layoutObj = chain.thisObject
            if (!cfg.enabled || !cfg.hideWatermarkExif || cfg.stripGps || layoutObj == null) {
                return@tryHook chain.proceed()
            }

            val exifIds = linkedSetOf<String>()
            val locIds = linkedSetOf<String>()
            val locScaleById = linkedMapOf<String, Float>()
            runCatching {
                for (child in readLayoutChildList(layoutObj)) {
                    if (child == null || !isWmElementEnabled(child)) continue
                    val cid = extractAnyNodeId(child, targets)
                    if (isActiveWatermarkExifNode(child, targets)) {
                        writeWmTextValue(child, targets, HIDDEN_EXIF_PLACEHOLDER)
                        if (cid.isNotEmpty()) exifIds.add(cid)
                    } else if (isActiveLocationNode(child, targets)) {
                        val appliedScale = syncLocationNodeWrapAndScale(child, targets, cfg)
                        if (cid.isNotEmpty()) {
                            locIds.add(cid)
                            if (appliedScale != null) {
                                locScaleById[cid] = appliedScale
                            }
                        }
                    }
                }
            }

            val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
            val beforeLen = jsonArr?.length() ?: -1
            val ret = chain.proceed()

            if (jsonArr != null && beforeLen >= 0 && jsonArr.length() > beforeLen &&
                exifIds.isNotEmpty() && locIds.isNotEmpty()
            ) {
                runCatching {
                    for (idx in beforeLen until jsonArr.length()) {
                        val layoutJson = jsonArr.optJSONObject(idx) ?: continue
                        if (!layoutJson.optString("orientation").equals("vertical", ignoreCase = true)) {
                            continue
                        }
                        val childViews = layoutJson.optJSONArray("childViews") ?: continue
                        promoteLocationInSerializedChildViews(
                            childViews = childViews,
                            exifIds = exifIds,
                            locIds = locIds,
                            locScaleById = locScaleById
                        )
                    }
                }
            }
            ret
        }
    }

    private fun installPreviewRenderHook(m: Method, targets: ResolvedTargets) {
        tryHook(m) { chain ->
            val cfg = readConfig()
            val elem = chain.args.getOrNull(4)

            if (elem != null) {
                if (!cfg.enabled) {
                    if (targets.wmModelCls?.isInstance(elem) == true || extractViewId(elem, targets) == "model") {
                        runCatching { restoreModelTextScaleIfTracked(elem, targets) }
                    }
                    if (isActiveLocationNode(elem, targets)) {
                        runCatching { restoreTrackedTextScale(elem, baseLocationScaleMap, targets) }
                    }
                } else {
                    val cleanName = cfg.effectiveWatermarkDeviceName()
                    if (targets.wmModelCls?.isInstance(elem) == true || extractViewId(elem, targets) == "model") {
                        runCatching {
                            if (cleanName.isNotEmpty()) {
                                stripLeadingSpaceAndMargin(elem, cleanName, targets)
                                applyDeviceNameTextScale(elem, cleanName, targets)
                            } else {
                                restoreModelTextScaleIfTracked(elem, targets)
                            }
                        }
                    }
                    if (cfg.hideWatermarkExif && isActiveWatermarkExifNode(elem, targets)) {
                        runCatching { writeWmTextValue(elem, targets, HIDDEN_EXIF_PLACEHOLDER) }
                    }
                    if (isActiveLocationNode(elem, targets)) {
                        runCatching {
                            if (cfg.stripGps) {
                                restoreTrackedTextScale(elem, baseLocationScaleMap, targets)
                            } else {
                                syncLocationNodeWrapAndScale(elem, targets, cfg)
                            }
                        }
                    }
                }
            }

            val ret = chain.proceed()
            if (cfg.enabled && cfg.hideWatermarkExif && !cfg.stripGps &&
                ret != null && elem != null &&
                targets.wmLayoutCls?.isInstance(elem) == true &&
                isVerticalLayout(elem)
            ) {
                runCatching {
                    val children = readLayoutChildList(elem)
                    val hasEnabledExifChild = children.any { child ->
                        child != null && isWmElementEnabled(child) && isActiveWatermarkExifNode(child, targets)
                    }
                    val activeLocText = children.firstNotNullOfOrNull { child ->
                        if (child != null && isWmElementEnabled(child) && isActiveLocationNode(child, targets)) {
                            readWmTextValue(child, targets).takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                    }
                    if (hasEnabledExifChild && activeLocText != null) {
                        val lyuChildren = readPreviewLayoutChildren(ret)
                        if (lyuChildren != null) {
                            var exifLyuIdx = -1
                            var locLyuIdx = -1
                            for (i in 0 until lyuChildren.size) {
                                val lyuNode = lyuChildren[i] ?: continue
                                val text = readPreviewText(lyuNode) ?: continue
                                if (exifLyuIdx < 0 && text == HIDDEN_EXIF_PLACEHOLDER) {
                                    exifLyuIdx = i
                                } else if (locLyuIdx < 0 && text == activeLocText) {
                                    locLyuIdx = i
                                }
                            }
                            if (exifLyuIdx >= 0 && locLyuIdx >= 0 && exifLyuIdx < locLyuIdx) {
                                copyPreviewMarginTop(lyuChildren[exifLyuIdx]!!, lyuChildren[locLyuIdx]!!)
                                lyuChildren.removeAt(exifLyuIdx)
                            }
                        }
                    }
                }
            }
            ret
        }
    }

    private fun installCanvasDrawHooks(methods: List<Method>, targets: ResolvedTargets) {
        for (drawMethod in methods) {
            tryHook(drawMethod) { chain ->
                val cfg = readConfig()
                if (cfg.enabled) {
                    val elem = chain.thisObject
                    if (elem != null) {
                        if (cfg.effectiveWatermarkDeviceName().isNotEmpty() && isXiaomiLogoElement(elem, targets)) {
                            return@tryHook null
                        }
                        if (cfg.hideWatermarkExif && isActiveWatermarkExifNode(elem, targets)) {
                            runCatching { writeWmTextValue(elem, targets, HIDDEN_EXIF_PLACEHOLDER) }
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
                invalidateWatermarkStamp(chain.thisObject)
                val cfg = readConfig()
                if (cfg.enabled && cfg.stripGps) {
                    if (m.returnType == Void.TYPE &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == Location::class.java
                    ) {
                        return@tryHook null
                    }
                } else if (cfg.enabled) {
                    val spoofedLoc = cfg.toSpoofedAndroidLocation()
                    if (spoofedLoc != null) {
                        val newArgs = chain.args.toTypedArray()
                        var replaced = false
                        for (i in newArgs.indices) {
                            if (newArgs[i] is Location || m.parameterTypes.getOrNull(i) == Location::class.java) {
                                newArgs[i] = Location(spoofedLoc)
                                replaced = true
                            }
                        }
                        if (replaced) {
                            return@tryHook chain.proceed(newArgs)
                        }
                    } else {
                        chain.args.filterIsInstance<Location>().forEach { recordLocation(it) }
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
                val cleanName = cfg.effectiveWatermarkDeviceName()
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
                    is JSONObject -> {
                        runCatching { sanitizeMiviHalJsonObjectIfRelevant(ret, cleanName, cfg) }
                        ret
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
            val changed = sanitizeMiviHalJsonObject(json, cleanName, cfg, hasWatermarkMeta)
            return if (changed) json.toString() else raw
        }

        val arr = JSONArray(trimmed)
        var arrChanged = false
        if (hideExif && stripWatermarkExifFromJsonArray(arr)) {
            arrChanged = true
        }
        if (stripGps && stripGpsFromJsonArray(arr)) {
            arrChanged = true
        } else if (hideExif && !stripGps && promoteLocationInMiviJsonArray(arr)) {
            arrChanged = true
        }
        return if (arrChanged) arr.toString() else raw
    }

    private fun sanitizeMiviHalJsonObjectIfRelevant(
        json: JSONObject,
        cleanName: String,
        cfg: SpoofConfig
    ): Boolean {
        val hasWatermarkMeta = json.has("watermark_type") || json.has("cloud_json_name")
        val hasLocOrExifTop = json.has("location_elements") ||
            json.has("location_data_latlng") ||
            json.has("location_data_address") ||
            json.has("location_latlng") ||
            json.has("location_address") ||
            json.has("childViews") ||
            json.has("exif")
        if (!hasWatermarkMeta && !hasLocOrExifTop) return false
        return sanitizeMiviHalJsonObject(json, cleanName, cfg, hasWatermarkMeta)
    }

    private fun sanitizeMiviHalJsonObject(
        json: JSONObject,
        cleanName: String,
        cfg: SpoofConfig,
        hasWatermarkMeta: Boolean
    ): Boolean {
        val stripGps = cfg.stripGps
        val hideExif = cfg.hideWatermarkExif
        val spoofLoc = shouldSpoofWatermarkLocation(cfg)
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
        if (hideExif && !stripGps && promoteLocationInMiviJsonObject(json)) {
            changed = true
        }
        return changed
    }

    private fun promoteLocationInMiviJsonObject(json: JSONObject): Boolean {
        var changed = false
        if (json.optString("orientation").equals("vertical", ignoreCase = true)) {
            val childViews = json.optJSONArray("childViews")
            if (childViews != null && promoteLocationInSerializedChildViews(childViews, emptySet(), emptySet(), emptyMap())) {
                changed = true
            }
        }
        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            when (val value = json.opt(key)) {
                is JSONObject -> if (promoteLocationInMiviJsonObject(value)) changed = true
                is JSONArray -> if (promoteLocationInMiviJsonArray(value)) changed = true
            }
        }
        return changed
    }

    private fun promoteLocationInMiviJsonArray(arr: JSONArray): Boolean {
        var changed = false
        for (idx in 0 until arr.length()) {
            when (val elem = arr.opt(idx)) {
                is JSONObject -> if (promoteLocationInMiviJsonObject(elem)) changed = true
                is JSONArray -> if (promoteLocationInMiviJsonArray(elem)) changed = true
            }
        }
        return changed
    }

    private fun promoteLocationInSerializedChildViews(
        childViews: JSONArray,
        exifIds: Set<String>,
        locIds: Set<String>,
        locScaleById: Map<String, Float>
    ): Boolean {
        var exifIdx = -1
        var locIdx = -1
        for (i in 0 until childViews.length()) {
            val item = childViews.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val text = item.optString("text")
            if (exifIdx < 0 &&
                (id in exifIds || isSerializedExifItem(item)) &&
                (text == HIDDEN_EXIF_PLACEHOLDER || isSerializedExifItem(item))
            ) {
                exifIdx = i
                continue
            }
            val matchesLocId = id in locIds || id == "location" || id.startsWith("location_")
            if (locIdx < 0 && matchesLocId && text.isNotBlank()) {
                locIdx = i
            }
        }
        if (exifIdx < 0 || locIdx < 0 || exifIdx >= locIdx) return false

        val exifItem = childViews.optJSONObject(exifIdx) ?: return false
        val locItem = childViews.optJSONObject(locIdx) ?: return false
        val exifMarginTop = exifItem.optString("margin_top")
        if (exifMarginTop.isNotEmpty()) {
            locItem.put("margin_top", exifMarginTop)
        } else if (locItem.has("margin_top")) {
            locItem.put("margin_top", "0.0dp")
        }
        val locId = locItem.optString("id")
        locScaleById[locId]?.let { scale ->
            locItem.put("scale", scale.toDouble())
        }
        childViews.remove(exifIdx)
        return true
    }

    private fun stripWatermarkExifFromJsonObject(json: JSONObject): Boolean {
        var changed = false
        val keys = ArrayList<String>()
        val iter = json.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        for (key in keys) {
            val value = json.opt(key) ?: continue
            when (value) {
                is JSONObject -> if (stripWatermarkExifFromJsonObject(value)) changed = true
                is JSONArray -> if (stripWatermarkExifFromJsonArray(value)) changed = true
            }
        }
        return changed
    }

    private fun stripWatermarkExifFromJsonArray(arr: JSONArray): Boolean {
        var changed = false
        for (idx in 0 until arr.length()) {
            when (val elem = arr.opt(idx)) {
                is JSONObject -> {
                    if (isSerializedExifItem(elem)) {
                        if (elem.optString("text") != HIDDEN_EXIF_PLACEHOLDER) {
                            elem.put("text", HIDDEN_EXIF_PLACEHOLDER)
                            changed = true
                        }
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
        val hasSpoofGps = cfg.hasValidSpoofGps()
        for (key in keys) {
            val v = json.opt(key)
            if (v is String && (key == "location_data_latlng" || key == "locationLatlng" || key == "location_latlng")) {
                cachedLatlng = v
            } else if (v is String && (key == "location_data_address" || key == "locationAddress" || key == "location_address")) {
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
                    val isLatlngField = key == "location_data_latlng" ||
                        key == "locationLatlng" ||
                        key == "location_latlng"
                    val isLocTextField = !isLatlngField && (
                        key == "location_data_address" ||
                            key == "location_data_complete_address" ||
                            key == "last_tag_address" ||
                            key == "locationAddress" ||
                            key == "location_address" ||
                            (isLocationOrGpsKey(key) && LocationResolver.containsCjk(value))
                        )
                    if (isLocTextField) {
                        val rep = getReplacement()
                        if (rep != null) {
                            val keepExistingValidAddr = rep.isDmsFallback &&
                                effectiveWatermarkLocationMode(cfg) == WatermarkLocationMode.AUTO_VI &&
                                !hasSpoofGps &&
                                shouldKeepExistingViAddress(value, cachedLatlng, lastKnownLocation.get())
                            if (!keepExistingValidAddr && rep.displayText != value) {
                                json.put(key, rep.displayText)
                                changed = true
                            }
                        } else if (LocationResolver.containsCjk(value)) {
                            json.put(key, "")
                            changed = true
                        }
                    } else if (isLatlngField && value.isNotEmpty()) {
                        val rep = getReplacement()
                        if (rep != null) {
                            val targetLatlng = when {
                                rep.customMode -> rep.displayText
                                rep.dmsCoords.isNotEmpty() -> rep.dmsCoords
                                else -> value
                            }
                            if (targetLatlng.isNotEmpty() && targetLatlng != value) {
                                json.put(key, targetLatlng)
                                changed = true
                            }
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
            for (f in fieldMeta(textBase).stringFields) {
                runCatching {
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
            val f = fieldMeta(baseCls).byName["e"] ?: return@let
            if (f.type == Float::class.javaPrimitiveType) {
                runCatching {
                    if (f.getFloat(modelView) > 0f) {
                        f.setFloat(modelView, 0f)
                    }
                }
            }
        }
    }

    private fun resolveTextScaleField(textView: Any, targets: ResolvedTargets): Field? {
        targets.wmTextScaleField?.takeIf { it.declaringClass.isInstance(textView) }?.let { return it }
        val textBase = targets.wmTextBaseCls ?: textView.javaClass.superclass ?: return null
        if (textBase == Any::class.java || isFrameworkClassName(textBase.name)) return null
        val meta = fieldMeta(textBase)
        meta.byName["r"]?.takeIf { it.type == Float::class.javaPrimitiveType }?.let { return it }
        return meta.floatFields.firstOrNull { f ->
            val v = runCatching { f.getFloat(textView) }.getOrDefault(0f)
            v in 0.25f..2.5f
        }
    }

    /**
     * Scales a WmTextView textScale safely via WeakHashMap<Any, Float> so repeated captures
     * never compound-shrink the text, and reverting to base text restores 100% original size.
     */
    private fun applyTrackedTextScale(
        textView: Any,
        scaleMap: MutableMap<Any, Float>,
        factor: Float,
        targets: ResolvedTargets
    ): Float? {
        val scaleField = resolveTextScaleField(textView, targets) ?: return null
        return runCatching {
            scaleField.isAccessible = true
            val currentScale = scaleField.getFloat(textView)
            val baseScale = synchronized(scaleMap) {
                scaleMap.getOrPut(textView) {
                    currentScale.takeIf { it > 0f && it.isFinite() } ?: 1.0f
                }
            }
            val targetScale = baseScale * factor
            if (abs(currentScale - targetScale) > 1e-4f) {
                scaleField.setFloat(textView, targetScale)
            }
            targetScale
        }.getOrNull()
    }

    private fun restoreTrackedTextScale(
        textView: Any,
        scaleMap: MutableMap<Any, Float>,
        targets: ResolvedTargets
    ) {
        val baseScale = synchronized(scaleMap) {
            scaleMap[textView]
        } ?: return
        val scaleField = resolveTextScaleField(textView, targets) ?: return
        runCatching {
            scaleField.isAccessible = true
            if (abs(scaleField.getFloat(textView) - baseScale) > 1e-4f) {
                scaleField.setFloat(textView, baseScale)
            }
        }
    }

    private fun updateTrackedBaseScale(
        scaleMap: MutableMap<Any, Float>,
        newBase: Float,
        targets: ResolvedTargets
    ) {
        val snapshot = synchronized(scaleMap) {
            scaleMap.keys.toList()
        }
        for (textView in snapshot) {
            val scaleField = resolveTextScaleField(textView, targets) ?: continue
            val currentVal = runCatching {
                scaleField.isAccessible = true
                scaleField.getFloat(textView)
            }.getOrNull() ?: continue
            if (abs(currentVal - newBase) < 1e-4f) {
                synchronized(scaleMap) {
                    scaleMap[textView] = newBase
                }
            }
        }
    }

    private fun applyDeviceNameTextScale(modelView: Any, cleanName: String, targets: ResolvedTargets): Float? {
        val factor = if (cleanName.isNotEmpty()) {
            SpoofConfig.computeDeviceNameTextScale(cleanName)
        } else {
            1.0f
        }
        return applyTrackedTextScale(modelView, baseModelTextScaleMap, factor, targets)
    }

    private fun restoreModelTextScaleIfTracked(modelView: Any, targets: ResolvedTargets) {
        restoreTrackedTextScale(modelView, baseModelTextScaleMap, targets)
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
        if (targets.wmCls?.isInstance(node) == true ||
            targets.wmModelCls?.isInstance(node) == true ||
            targets.wmImgCls?.isInstance(node) == true ||
            targets.wmNativeCls?.isInstance(node) == true ||
            targets.wmLayoutCls?.isInstance(node) == true ||
            targets.wmLocationViewCls?.isInstance(node) == true
        ) {
            return false
        }

        if (targets.wmExifViewCls?.isInstance(node) == true) return true
        if (targets.wmTextBaseCls != null && !targets.wmTextBaseCls.isInstance(node)) return false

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

        val meta = fieldMeta(cls)
        val fieldA = meta.byName["A"]?.takeIf { it.type == String::class.java }
        if (fieldA != null) {
            val mode = (runCatching { fieldA.get(node) as? String }.getOrNull()).orEmpty()
            return mode.equals("exif", ignoreCase = true)
        }

        for (f in meta.stringFields) {
            val v = runCatching { f.get(node) as? String }.getOrNull()
            if (v != null && v.equals("exif", ignoreCase = true)) return true
        }
        return false
    }

    private fun extractAnyNodeId(node: Any, targets: ResolvedTargets): String {
        if (targets.wmBaseCls?.isInstance(node) == true) {
            return extractViewId(node, targets)
        }
        val baseId = extractViewId(node, targets)
        if (baseId.isNotEmpty()) return baseId
        val cls = node.javaClass
        if (cls == Any::class.java || isFrameworkClassName(cls.name)) return ""
        val f = fieldMeta(cls).byName["b"] ?: return ""
        if (f.type != String::class.java) return ""
        return runCatching { (f.get(node) as? String).orEmpty() }.getOrDefault("")
    }

    private fun hasDeclaredStringFieldEquals(node: Any, expected: String): Boolean {
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in fieldMeta(cls).stringFields) {
                val v = runCatching { f.get(node) as? String }.getOrNull()
                if (v != null && v.equals(expected, ignoreCase = true)) return true
            }
            cls = cls.superclass
        }
        return false
    }

    private fun readWmTextValue(node: Any, targets: ResolvedTargets): String {
        val textBase = targets.wmTextBaseCls ?: return ""
        if (!textBase.isInstance(node)) return ""
        val f = fieldMeta(textBase).byName["p"] ?: return ""
        if (f.type != String::class.java) return ""
        return runCatching { (f.get(node) as? String).orEmpty() }.getOrDefault("")
    }

    private fun writeWmTextValue(node: Any, targets: ResolvedTargets, text: String) {
        val textBase = targets.wmTextBaseCls ?: return
        if (!textBase.isInstance(node)) return
        if (readWmTextValue(node, targets) == text) return
        val setter = wmTextSetterCache.computeIfAbsent(textBase) { cls ->
            java.util.Optional.ofNullable(
                cls.declaredMethods.singleOrNull {
                    !Modifier.isStatic(it.modifiers) &&
                        !Modifier.isAbstract(it.modifiers) &&
                        it.returnType == Void.TYPE &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == String::class.java
                }?.apply { isAccessible = true }
            )
        }.orElse(null)
        if (setter != null) {
            runCatching { setter.invoke(node, text) }
            return
        }
        val f = fieldMeta(textBase).byName["p"] ?: return
        if (f.type == String::class.java) {
            runCatching { f.set(node, text) }
        }
    }

    private fun isActiveLocationNode(node: Any, targets: ResolvedTargets): Boolean {
        if (!shouldTraverseObject(node)) return false
        if (targets.wmCls?.isInstance(node) == true ||
            targets.wmModelCls?.isInstance(node) == true ||
            targets.wmExifViewCls?.isInstance(node) == true ||
            targets.wmImgCls?.isInstance(node) == true ||
            targets.wmNativeCls?.isInstance(node) == true ||
            targets.wmLayoutCls?.isInstance(node) == true
        ) {
            return false
        }
        if (targets.wmLocationViewCls?.isInstance(node) == true) return true

        val cls = targets.wmMixTextViewCls?.takeIf { it.isInstance(node) }
        if (cls != null) {
            val fieldA = fieldMeta(cls).byName["A"]?.takeIf { it.type == String::class.java }
            val mixMode = (runCatching { fieldA?.get(node) as? String }.getOrNull()).orEmpty()
            return mixMode.startsWith("location", ignoreCase = true) &&
                !mixMode.equals("location_off", ignoreCase = true)
        }

        if (targets.wmTextBaseCls != null && !targets.wmTextBaseCls.isInstance(node)) return false
        val nodeId = extractViewId(node, targets)
        return (nodeId == "location" || nodeId.startsWith("location_")) &&
            !isContainerWithChildViews(node, targets)
    }

    private fun ensureLocationMaxLines(node: Any, minLines: Int, targets: ResolvedTargets) {
        val candidateNames = when {
            targets.wmLocationViewCls?.isInstance(node) == true -> listOf("E")
            targets.wmMixTextViewCls?.isInstance(node) == true -> listOf("I")
            else -> emptyList()
        }
        val meta = fieldMeta(node.javaClass)
        val field = candidateNames.firstNotNullOfOrNull { fname ->
            meta.byName[fname]?.takeIf { it.type == Int::class.javaPrimitiveType }
        } ?: meta.intFields.firstOrNull() ?: return

        runCatching {
            val cur = field.getInt(node)
            if (cur in 1 until minLines) {
                field.setInt(node, minLines)
            }
        }
    }

    private fun isLatlngOnlyLocationNode(node: Any, targets: ResolvedTargets): Boolean {
        val mixCls = targets.wmMixTextViewCls?.takeIf { it.isInstance(node) }
        if (mixCls != null) {
            val fieldA = fieldMeta(mixCls).byName["A"]?.takeIf { it.type == String::class.java }
            val mixMode = (runCatching { fieldA?.get(node) as? String }.getOrNull()).orEmpty()
            return mixMode.equals("location_latlng", ignoreCase = true) ||
                mixMode.equals("location_latlng_switch", ignoreCase = true)
        }
        val locCls = targets.wmLocationViewCls?.takeIf { it.isInstance(node) }
        if (locCls != null) {
            for (f in fieldMeta(locCls).stringFields) {
                val v = runCatching { f.get(node) as? String }.getOrNull() ?: continue
                if (v.equals("location_latlng", ignoreCase = true) ||
                    v.equals("location_latlng_switch", ignoreCase = true)
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun syncLocationNodeWrapAndScale(
        node: Any,
        targets: ResolvedTargets,
        cfg: SpoofConfig
    ): Float? {
        var curText = readWmTextValue(node, targets)
        if (shouldSpoofWatermarkLocation(cfg) && curText.isNotBlank()) {
            val rep = resolveLocationReplacement(cfg, null, null, null, curText)
            val replacementText = when {
                rep != null -> {
                    val keepExistingVi = rep.isDmsFallback &&
                        effectiveWatermarkLocationMode(cfg) == WatermarkLocationMode.AUTO_VI &&
                        !cfg.hasValidSpoofGps() &&
                        shouldKeepExistingViAddress(curText, null, null)
                    when {
                        keepExistingVi -> curText
                        !rep.customMode && !rep.dmsMode && isLatlngOnlyLocationNode(node, targets) ->
                            rep.dmsCoords.ifEmpty { rep.displayText }
                        else -> rep.displayText
                    }
                }
                LocationResolver.containsCjk(curText) -> ""
                !curText.contains('\n') -> {
                    val mode = effectiveWatermarkLocationMode(cfg)
                    val detail = cfg.resolvedWatermarkLocationDetail()
                    if (mode == WatermarkLocationMode.CUSTOM || detail == WatermarkLocationDetail.FULL) {
                        LocationResolver.wrapLocationToTwoLines(curText)
                    } else null
                }
                else -> null
            }
            if (replacementText != null && replacementText != curText) {
                writeWmTextValue(node, targets, replacementText)
                curText = replacementText
            }
        } else if (!shouldSpoofWatermarkLocation(cfg) && containsDmsCoords(curText)) {
            val freshLoc = getFreshRealLastKnownLocation()
            if (freshLoc != null) {
                val freshDms = LocationResolver.formatDms(freshLoc)
                if (freshDms.isNotEmpty() && freshDms != curText) {
                    writeWmTextValue(node, targets, freshDms)
                    curText = freshDms
                }
            }
        }
        val factor = SpoofConfig.computeLocationTextScale(curText, cfg.hideWatermarkExif)
        if (curText.contains('\n')) {
            ensureLocationMaxLines(node, 2, targets)
        }
        return if (curText.isNotBlank() && abs(factor - 1.0f) > 1e-4f) {
            applyTrackedTextScale(node, baseLocationScaleMap, factor, targets)
        } else {
            restoreTrackedTextScale(node, baseLocationScaleMap, targets)
            null
        }
    }

    private fun readLayoutChildList(layoutObj: Any): List<Any?> {
        var cls: Class<*>? = layoutObj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val meta = fieldMeta(cls)
            val fk = meta.byName["k"]
            if (fk != null && List::class.java.isAssignableFrom(fk.type)) {
                runCatching { (fk.get(layoutObj) as? List<*>)?.let { return it } }
            }
            for (f in meta.listFields) {
                val list = runCatching { f.get(layoutObj) as? List<*> }.getOrNull()
                if (list != null) return list
            }
            cls = cls.superclass
        }
        return emptyList()
    }

    private fun isVerticalLayout(layoutObj: Any): Boolean {
        var cls: Class<*>? = layoutObj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val meta = fieldMeta(cls)
            val fd = meta.byName["d"]
            if (fd != null && fd.type == String::class.java) {
                val v = runCatching { fd.get(layoutObj) as? String }.getOrNull()
                if (v != null && (v.equals("vertical", true) || v.equals("horizontal", true) || v.equals("overlap", true))) {
                    return v.equals("vertical", true)
                }
            }
            for (f in meta.stringFields) {
                val v = runCatching { f.get(layoutObj) as? String }.getOrNull()
                if (v.equals("vertical", true)) return true
                if (v.equals("horizontal", true) || v.equals("overlap", true)) return false
            }
            cls = cls.superclass
        }
        return false
    }

    private fun isWmElementEnabled(node: Any): Boolean {
        var cls: Class<*>? = node.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val fp = fieldMeta(cls).byName["p"]
            if (fp != null && fp.type == Boolean::class.javaPrimitiveType) {
                val res = runCatching { fp.getBoolean(node) }.getOrNull()
                if (res != null) return res
            }
            cls = cls.superclass
        }
        return true
    }

    @Suppress("UNCHECKED_CAST")
    private fun readPreviewLayoutChildren(lyuLayout: Any): MutableList<Any?>? {
        var cls: Class<*>? = lyuLayout.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val meta = fieldMeta(cls)
            val fn = meta.byName["n"]
            if (fn != null && MutableList::class.java.isAssignableFrom(fn.type)) {
                runCatching { (fn.get(lyuLayout) as? MutableList<Any?>)?.let { return it } }
            }
            for (f in meta.mutableListFields) {
                val list = runCatching { f.get(lyuLayout) as? MutableList<Any?> }.getOrNull()
                if (list != null) return list
            }
            cls = cls.superclass
        }
        return null
    }

    private fun readPreviewText(lyuNode: Any): String? {
        var cls: Class<*>? = lyuNode.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val fn = fieldMeta(cls).byName["n"]
            if (fn != null && fn.type == String::class.java) {
                val candidate = runCatching { fn.get(lyuNode) as? String }.getOrNull()
                if (candidate != null) return candidate
            }
            cls = cls.superclass
        }
        return null
    }

    private fun copyPreviewMarginTop(fromLyu: Any, toLyu: Any) {
        val fromLp = readPreviewLayoutParams(fromLyu) ?: return
        val toLp = readPreviewLayoutParams(toLyu) ?: return
        val f = fieldMeta(fromLp.javaClass).byName["e"] ?: return
        if (f.type == Int::class.javaPrimitiveType) {
            runCatching { f.setInt(toLp, f.getInt(fromLp)) }
        }
    }

    private fun readPreviewLayoutParams(lyuNode: Any): Any? {
        var cls: Class<*>? = lyuNode.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val f = fieldMeta(cls).byName["e"]
            if (f != null && !f.type.isPrimitive && f.type != String::class.java) {
                val lp = runCatching { f.get(lyuNode) }.getOrNull()
                if (lp != null) return lp
            }
            cls = cls.superclass
        }
        return null
    }

    private fun restoreWatermarkOverridesIfNeeded(root: Any, targets: ResolvedTargets, cfg: SpoofConfig) {
        val restoreModelScale = !cfg.enabled || cfg.effectiveWatermarkDeviceName().isEmpty()
        val restoreLocationScale = !cfg.enabled || cfg.stripGps

        if (restoreModelScale) {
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

        if (restoreLocationScale) {
            val trackedLocations = synchronized(baseLocationScaleMap) {
                baseLocationScaleMap.keys.toList()
            }
            for (locView in trackedLocations) {
                restoreTrackedTextScale(locView, baseLocationScaleMap, targets)
            }
        }
    }

    private fun parseForcedFocal35(cfg: SpoofConfig): Int? =
        if (cfg.customOpticalEnabled) cfg.focalLength35mm.trim().toIntOrNull()?.takeIf { it > 0 } else null

    private fun parseForcedAperture(cfg: SpoofConfig): Double? =
        if (cfg.customOpticalEnabled) ExifAntiCheckEngine.parsePositiveAperture(cfg.fNumber) else null

    private fun resolveWatermarkOptics(
        cfg: SpoofConfig,
        liveFocal35: Int?,
        liveFNumber: Double?,
        forcedFocal: Int? = parseForcedFocal35(cfg),
        forcedAperture: Double? = parseForcedAperture(cfg)
    ): ResolvedOptics {
        return OpticsResolver.resolve(
            cfg = cfg,
            profile = getHardwareProfile(),
            isFrontCamera = (lastObservedCameraFacing == CameraCharacteristics.LENS_FACING_FRONT),
            liveFocal35 = liveFocal35,
            livePhysicalFocalMm = null,
            liveFNumber = liveFNumber,
            userForcedFocal35 = forcedFocal,
            userForcedFNumber = forcedAperture
        )
    }

    private fun patchExifTemplateText(rawText: String, cfg: SpoofConfig): String {
        var result = rawText
        val liveFocal35 = lastWmLiveFocal35
        val liveFNumber = lastWmLiveFNumber
        val forcedFocal = parseForcedFocal35(cfg)
        val forcedAperture = parseForcedAperture(cfg)
        val resolved = resolveWatermarkOptics(cfg, liveFocal35, liveFNumber, forcedFocal, forcedAperture)

        val shouldPatchFocal = forcedFocal != null ||
            resolved.shouldWriteFocalTags ||
            (resolved.watermarkFocalMm != null && liveFocal35 != null && resolved.watermarkFocalMm != liveFocal35)
        if (shouldPatchFocal) {
            resolved.watermarkFocalMm?.let { wmFocal ->
                result = result.replace("@{focal}", wmFocal.toString())
            }
        }

        val shouldPatchAperture = forcedAperture != null ||
            resolved.shouldWriteFNumberTag ||
            resolved.fNumberWasClamped
        if (shouldPatchAperture) {
            resolved.finalFNumber?.let { ap ->
                result = result.replace("@{aperture}", ExifAntiCheckEngine.formatCleanDecimal(ap))
            }
        }

        if (cfg.customOpticalEnabled) {
            cfg.exposureTime.trim().removeSuffix("s").removeSuffix("S").takeIf { it.isNotEmpty() }?.let { sp ->
                result = result.replace("@{speed}", sp)
            }
            SpoofConfig.parseClampedIso(cfg.iso)?.let { isoVal ->
                result = result.replace("@{iso}", isoVal.toString())
            }
        }
        return result
    }

    /**
     * Proactively disables mi_logo / location switches and removes Xiaomi logo or GPS location
     * leaf nodes from parent container lists/arrays before layout measurement & rendering.
     */
    private fun sanitizeWatermarkTree(
        root: Any,
        targets: ResolvedTargets,
        cfg: SpoofConfig,
        force: Boolean = false
    ) {
        if (sanitizingThreadLocal.get() == true) return
        val cleanName = cfg.effectiveWatermarkDeviceName()
        val stripLogo = cleanName.isNotEmpty()
        val stripGps = cfg.stripGps
        val hideExif = cfg.hideWatermarkExif
        val configSig = sanitizeConfigSig(cfg)
        val now = SystemClock.elapsedRealtime()

        if (!force) {
            val stamp = sanitizedStampMap[root]
            if (stamp != null &&
                stamp.configSig == configSig &&
                stamp.wmNodeCount > 0 &&
                (now - stamp.elapsedMs) in 0L..SANITIZE_MEMO_TTL_MS
            ) {
                return
            }
        }

        sanitizingThreadLocal.set(true)
        try {
            if (!hideExif || !stripLogo) {
                restoreWatermarkOverridesIfNeeded(root, targets, cfg)
            }

            val enableIcon = targets.wmEnableIconMethod
            if (stripLogo && enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
                if (logoDisabledRoots.put(root, true) == null) {
                    runCatching { enableIcon.invoke(root, "mi_logo", "mi_logo_switch", false) }
                    runCatching { enableIcon.invoke(root, "mi_logo_switch", "mi_logo", false) }
                    runCatching { enableIcon.invoke(root, "", "mi_logo_switch", false) }
                    runCatching { enableIcon.invoke(root, "", "mi_logo", false) }
                }
            } else if (!stripLogo) {
                logoDisabledRoots.remove(root)
            }

            val (allowedPackages, excludedClasses) = getCachedAllowedWatermarkScope(targets)
            val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
            val queue = ArrayDeque<Pair<Any, Int>>()
            visited.add(root)
            queue.addLast(root to 0)

            var removedLogoCount = 0
            var removedGpsCount = 0
            var wmNodeCount = 0

            fun canEnqueue(elem: Any, nextDepth: Int): Boolean {
                if (nextDepth > 10 || visited.size >= 160) return false
                if (!shouldTraverseObject(elem)) return false
                val eCls = elem.javaClass
                if (eCls in excludedClasses) return false
                if (nextDepth >= 2 && allowedPackages.isNotEmpty()) {
                    val isWmNode = targets.wmBaseCls?.isInstance(elem) == true ||
                        targets.wmNativeCls?.isInstance(elem) == true
                    if (!isWmNode) {
                        val clsName = eCls.name
                        val pkg = clsName.substringBeforeLast('.', "")
                        if (pkg !in allowedPackages && !clsName.contains("watermark", ignoreCase = true)) {
                            return false
                        }
                    }
                }
                return visited.add(elem)
            }

            while (queue.isNotEmpty() && visited.size < 160) {
                val (curr, depth) = queue.removeFirst()
                if (depth > 10) continue

                val currCls = curr.javaClass
                if (curr !== root && currCls in excludedClasses) continue
                if (targets.wmBaseCls?.isInstance(curr) == true || targets.wmNativeCls?.isInstance(curr) == true) {
                    wmNodeCount++
                }

                if (targets.wmModelCls?.isInstance(curr) == true || extractViewId(curr, targets) == "model") {
                    if (cleanName.isNotEmpty()) {
                        stripLeadingSpaceAndMargin(curr, cleanName, targets)
                        applyDeviceNameTextScale(curr, cleanName, targets)
                    } else {
                        restoreModelTextScaleIfTracked(curr, targets)
                    }
                }

                if (hideExif && isActiveWatermarkExifNode(curr, targets)) {
                    writeWmTextValue(curr, targets, HIDDEN_EXIF_PLACEHOLDER)
                }

                if (!stripGps && isActiveLocationNode(curr, targets)) {
                    syncLocationNodeWrapAndScale(curr, targets, cfg)
                }

                val currId = if (stripGps) extractViewId(curr, targets) else ""
                val currIsLocNode = stripGps && isLocationOrGpsKey(currId)
                val currIsLeaf = isKnownWatermarkLeafView(curr, targets)

                if (currIsLeaf && !stripGps) {
                    continue
                }

                var cls: Class<*>? = currCls
                while (cls != null && cls != Any::class.java) {
                    val clsName = cls.name
                    if (isFrameworkClassName(clsName)) break
                    val meta = fieldMeta(cls)

                    if (stripGps) {
                        for (locField in meta.locationFields) {
                            runCatching {
                                if (locField.get(curr) != null) {
                                    locField.set(curr, null)
                                }
                            }
                        }
                    }

                    if (currIsLeaf) {
                        if (stripGps) {
                            for (field in meta.stringFields) {
                                val value = runCatching { field.get(curr) as? String }.getOrNull() ?: continue
                                if (value.isNotEmpty()) {
                                    if (currIsLocNode && value != currId && !isAssetOrFilePath(value)) {
                                        runCatching { field.set(curr, "") }
                                    } else if (containsDmsCoords(value) && value != currId) {
                                        val stripped = stripDmsCoords(value)
                                        if (stripped != value) {
                                            runCatching { field.set(curr, stripped) }
                                        }
                                    }
                                }
                            }
                        }
                        cls = cls.superclass
                        continue
                    }

                    for (field in meta.nonPrimitiveFields) {
                        val value = runCatching { field.get(curr) }.getOrNull() ?: continue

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
                                if (depth < 10) {
                                    for (elem in value) {
                                        if (elem != null && canEnqueue(elem, depth + 1)) {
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
                                if (depth < 10) {
                                    for (elem in value) {
                                        if (elem != null && canEnqueue(elem, depth + 1)) {
                                            queue.addLast(elem to (depth + 1))
                                        }
                                    }
                                }
                            }
                            is Map<*, *> -> {
                                if (depth < 10) {
                                    for (elem in value.values) {
                                        if (elem != null && canEnqueue(elem, depth + 1)) {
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
                                            if (depth < 10 && elem != null && canEnqueue(elem, depth + 1)) {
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
                                } else if (depth < 10 && canEnqueue(value, depth + 1)) {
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

            sanitizedStampMap[root] = SanitizeStamp(configSig, SystemClock.elapsedRealtime(), wmNodeCount)
            if (removedLogoCount > 0 || removedGpsCount > 0) {
                Log.i(TAG, "Sanitized watermark layout (logoRemoved=$removedLogoCount, gpsRemoved=$removedGpsCount)")
            }
        } finally {
            sanitizingThreadLocal.set(false)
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
            val meta = fieldMeta(cls)
            for (f in meta.locationFields) {
                runCatching { f.set(node, null) }
            }
            for (f in meta.stringFields) {
                runCatching {
                    val v = f.get(node) as? String
                    if (!v.isNullOrEmpty() && v != nodeId && !isAssetOrFilePath(v)) {
                        f.set(node, "")
                    }
                }
            }
            cls = cls.superclass
        }
    }

    private fun stripDmsFieldsOnObject(obj: Any) {
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val meta = fieldMeta(cls)
            for (f in meta.locationFields) {
                runCatching {
                    if (f.get(obj) != null) f.set(obj, null)
                }
            }
            for (f in meta.stringFields) {
                runCatching {
                    val v = f.get(obj) as? String
                    if (!v.isNullOrEmpty() && containsDmsCoords(v)) {
                        val stripped = stripDmsCoords(v)
                        if (stripped != v) f.set(obj, stripped)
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
            for (f in fieldMeta(cls).nonPrimitiveFields) {
                val v = runCatching { f.get(elem) }.getOrNull() ?: continue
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
        if (targets.wmModelCls?.isInstance(elem) == true ||
            targets.wmTextBaseCls?.isInstance(elem) == true ||
            targets.wmLayoutCls?.isInstance(elem) == true ||
            targets.wmCls?.isInstance(elem) == true
        ) {
            return false
        }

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
            for (f in fieldMeta(cls).stringFields) {
                val v = runCatching { f.get(elem) as? String }.getOrNull()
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
        val f = fieldMeta(cls).byName[fieldName] ?: return ""
        if (f.type != String::class.java) return ""
        return runCatching { (f.get(elem) as? String).orEmpty() }.getOrDefault("")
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
            for (f in fieldMeta(cls).graphicFields) {
                runCatching { f.set(node, null) }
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
        if (obj is CharSequence ||
            obj is Number ||
            obj is Boolean ||
            obj is Enum<*> ||
            obj is Class<*> ||
            obj is Context ||
            obj is View ||
            obj is Drawable ||
            obj is Bitmap ||
            obj is Paint ||
            obj is Path ||
            obj is Matrix ||
            obj is Typeface ||
            obj is SharedPreferences ||
            obj is File ||
            obj is Thread ||
            obj is ClassLoader ||
            obj is JSONObject ||
            obj is JSONArray ||
            obj is Method ||
            obj is Field
        ) {
            return false
        }
        val name = obj.javaClass.name
        return !isFrameworkClassName(name)
    }

    private fun isFrameworkClassName(name: String): Boolean {
        if (name.startsWith("com.android.camera.") && !name.contains("watermark", ignoreCase = true)) {
            return true
        }
        return name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("kotlin.") ||
            name.startsWith("kotlinx.") ||
            name.startsWith("android.") ||
            name.startsWith("androidx.") ||
            name.startsWith("dalvik.") ||
            name.startsWith("org.") ||
            name.startsWith("com.google.") ||
            name.startsWith("sun.") ||
            name.startsWith("jdk.") ||
            name.startsWith("io.reactivex.") ||
            name.startsWith("io.github.") ||
            name.startsWith("miuix.") ||
            name.startsWith("miui.") ||
            name.startsWith("com.xiaomi.onetrack.") ||
            name.startsWith("com.xiaomi.stat.") ||
            name.contains("LSPHooker")
    }

    private fun applyExifSpoof(
        exifObj: Any,
        cfg: SpoofConfig,
        setAttr: Method,
        removeAttr: Method?,
        getAttr: Method?
    ) {
        ExifAntiCheckEngine.apply(
            exifObj = exifObj,
            cfg = cfg,
            setAttr = setAttr,
            removeAttr = removeAttr,
            getAttr = getAttr,
            stripGpsFromJson = ::stripGpsFromJsonObject,
            hardwareProfile = getHardwareProfile(),
            liveFacing = lastObservedCameraFacing
        )
    }

    private fun formatSpeedForWatermark(raw: String): String {
        val cleaned = raw.trim().removeSuffix("s").removeSuffix("S")
        return if (cleaned.isEmpty()) "" else "${cleaned}s"
    }
}
