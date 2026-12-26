package io.github.camexifspoofer.hook

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.util.Log
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class CamExifModule : XposedModule() {

    companion object {
        private const val TAG = "CamExifSpoofer"
        private const val TRACE_TAG = "CamExifTrace"
        private const val TARGET_PKG = "com.android.camera"
        private const val CACHE_PREF_NAME = "cam_exif_dex_cache"
        private const val MAX_TRACE_BYTES = 1_572_864L // 1.5 MB
    }

    private val installed = AtomicBoolean(false)

    @Volatile
    private var traceFile: File? = null

    @Volatile
    private var mirrorTraceFile: File? = null

    @Volatile
    private var traceLimitReached = false

    private val traceLock = Any()
    private val timeFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    private val inInternalCall = ThreadLocal.withInitial { false }

    private val hookedDynamicMethods = Collections.newSetFromMap(ConcurrentHashMap<Method, Boolean>())
    private val methodLogCounts = ConcurrentHashMap<String, AtomicInteger>()

    @Volatile
    private var lastTreeDumpMs = 0L

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PKG) {
            runCatching { detach() }
            return
        }
        if (!installed.compareAndSet(false, true)) return

        val dataDir = param.applicationInfo.dataDir ?: "/data/user/0/$TARGET_PKG"
        initTraceFile(dataDir)

        val apkPath = param.applicationInfo.sourceDir
        val apkStamp = runCatching { File(apkPath).lastModified() }.getOrDefault(0L)
        val cachePrefs = runCatching { getRemotePreferences(CACHE_PREF_NAME) }.getOrNull()
        val targets = DexResolver.resolve(apkPath, apkStamp, param.classLoader, cachePrefs)

        logStartupDiagnostics(param, apkPath, apkStamp, targets)

        installExifHooks(targets)
        installWatermarkHooks(targets)

        startBackgroundDexKitTrace(apkPath)

        Log.i(
            TAG,
            "Hooks installed for $TARGET_PKG (icon=${targets.wmEnableIconMethod != null}, " +
                "imgSer=${targets.wmImgSerializeMethod != null}, nativeLoad=${targets.wmNativeImgLoadMethod != null}, " +
                "renderEntries=${targets.wmRenderEntryMethods.size}, canvasDraw=${targets.wmCanvasDrawMethods.size})"
        )
    }

    private fun initTraceFile(dataDir: String) {
        val primary = File(dataDir, "cache/cam_exif_trace.log")
        runCatching { primary.parentFile?.mkdirs() }
        traceFile = primary

        val mirror = File("/sdcard/Android/data/$TARGET_PKG/files/cam_exif_trace.log")
        runCatching { mirror.parentFile?.mkdirs() }
        mirrorTraceFile = mirror

        traceLimitReached = false
        val header = "=== SESSION START ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} ===\n"
        synchronized(traceLock) {
            runCatching { primary.writeText(header) }
            runCatching { mirror.writeText(header) }
        }
        Log.i(TRACE_TAG, "Trace file initialized at ${primary.absolutePath}")
    }

    private fun trace(msg: String) {
        var idx = 0
        val len = msg.length
        if (len == 0) {
            Log.i(TRACE_TAG, "")
        } else {
            while (idx < len) {
                val end = minOf(idx + 3000, len)
                Log.i(TRACE_TAG, msg.substring(idx, end))
                idx = end
            }
        }

        val ts = timeFormat.get()?.format(Date()) ?: "--:--:--.---"
        val line = "$ts | $msg\n"
        synchronized(traceLock) {
            if (traceLimitReached) return
            val f = traceFile
            if (f != null) {
                if (f.exists() && f.length() >= MAX_TRACE_BYTES) {
                    traceLimitReached = true
                    runCatching {
                        FileOutputStream(f, true).use {
                            it.write("$ts | === TRACE FILE SIZE LIMIT (1.5 MB) REACHED ===\n".toByteArray())
                        }
                    }
                    return
                }
                val bytes = line.toByteArray()
                runCatching {
                    FileOutputStream(f, true).use { it.write(bytes) }
                }
                val mf = mirrorTraceFile
                if (mf != null) {
                    runCatching {
                        if (!mf.exists() || mf.length() < MAX_TRACE_BYTES) {
                            FileOutputStream(mf, true).use { it.write(bytes) }
                        }
                    }
                }
            }
        }
    }

    private fun <T> runInternal(block: () -> T): T {
        val prev = inInternalCall.get() ?: false
        inInternalCall.set(true)
        return try {
            block()
        } finally {
            inInternalCall.set(prev)
        }
    }

    private fun canLogMethod(key: String, limit: Int): Boolean {
        val counter = methodLogCounts.computeIfAbsent(key) { AtomicInteger(0) }
        return counter.incrementAndGet() <= limit
    }

    private fun installSafeHook(m: Method, onIntercept: (XposedInterface.Chain) -> Any?): Boolean {
        if (Modifier.isAbstract(m.modifiers) || Modifier.isNative(m.modifiers)) return false
        return runCatching {
            m.isAccessible = true
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain -> onIntercept(chain) }
            true
        }.onFailure {
            trace("[HOOK-ERR] ${m.declaringClass.name}.${m.name} -> ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    private fun logStartupDiagnostics(
        param: XposedModuleInterface.PackageReadyParam,
        apkPath: String,
        apkStamp: Long,
        targets: ResolvedTargets
    ) {
        val cfg = readConfig()
        trace(
            "[INIT] pkg=${param.packageName} proc=${param.applicationInfo.processName} " +
                "apk=$apkPath stamp=$apkStamp dataDir=${param.applicationInfo.dataDir} " +
                "cfg={enabled=${cfg.enabled}, make=\"${cfg.make}\", model=\"${cfg.model}\", " +
                "customWm=\"${cfg.customWatermarkText}\", resolvedWm=\"${cfg.resolveWatermarkDeviceName()}\", " +
                "customOptical=${cfg.customOpticalEnabled}, stripXiaomi=${cfg.stripXiaomiTags}, stripGps=${cfg.stripGps}}"
        )
        trace(
            "[INIT-TARGETS] exifSync=${sig(targets.exifSyncMethod)}, exifWrite=${sig(targets.exifWriteBytesMethod)}, " +
                "exifSet=${sig(targets.exifSetAttrMethod)}, exifRem=${sig(targets.exifRemoveAttrMethod)}, exifGet=${sig(targets.exifGetAttrMethod)}, " +
                "wmCls=${targets.wmCls?.name}, wmModelCls=${targets.wmModelCls?.name}, wmImgCls=${targets.wmImgCls?.name}, " +
                "wmBaseCls=${targets.wmBaseCls?.name}, wmNativeCls=${targets.wmNativeCls?.name}, " +
                "wmSetDevice=${sig(targets.wmSetDeviceMethod)}, wmSetMix=${sig(targets.wmSetMixExifMethod)}, " +
                "wmSetStd=${sig(targets.wmSetStdExifMethod)}, wmEnableIcon=${sig(targets.wmEnableIconMethod)}, " +
                "wmModelUpdate=${sig(targets.wmModelUpdateMethod)}, wmImgSerialize=${sig(targets.wmImgSerializeMethod)}, " +
                "wmImgGetPath=${sig(targets.wmImgGetPathMethod)}, wmImgGetDefPath=${sig(targets.wmImgGetDefaultPathMethod)}, " +
                "wmBaseGetId=${sig(targets.wmBaseGetIdMethod)}, wmNativeImgLoad=${sig(targets.wmNativeImgLoadMethod)}, " +
                "wmRenderEntries=[${targets.wmRenderEntryMethods.joinToString { sig(it) }}], " +
                "wmCanvasDraws=[${targets.wmCanvasDrawMethods.joinToString { sig(it) }}]"
        )

        dumpClassSchema("wmCls", targets.wmCls, walkSuper = false)
        dumpClassSchema("wmModelCls", targets.wmModelCls, walkSuper = true)
        dumpClassSchema("wmImgCls", targets.wmImgCls, walkSuper = false)
        dumpClassSchema("wmBaseCls", targets.wmBaseCls, walkSuper = false)
        dumpClassSchema("wmNativeCls", targets.wmNativeCls, walkSuper = true)
    }

    private fun dumpClassSchema(label: String, cls: Class<*>?, walkSuper: Boolean) {
        if (cls == null) {
            trace("[SCHEMA:$label] <null>")
            return
        }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java && !isFrameworkClassName(cur.name)) {
            val fields = cur.declaredFields.joinToString(", ") { f ->
                val st = if (Modifier.isStatic(f.modifiers)) "static " else ""
                "$st${f.name}:${f.type.simpleName}"
            }
            val methods = cur.declaredMethods.joinToString(", ") { m ->
                val flags = buildString {
                    if (Modifier.isStatic(m.modifiers)) append("static ")
                    if (Modifier.isAbstract(m.modifiers)) append("abstract ")
                    if (Modifier.isNative(m.modifiers)) append("native ")
                }
                val params = m.parameterTypes.joinToString(",") { it.simpleName }
                "$flags${m.name}($params)->${m.returnType.simpleName}"
            }
            trace("[SCHEMA:$label] class=${cur.name} super=${cur.superclass?.name} | fields=[$fields] | methods=[$methods]")
            if (!walkSuper) break
            cur = cur.superclass
        }
    }

    private fun startBackgroundDexKitTrace(apkPath: String) {
        Thread({
            runCatching {
                System.loadLibrary("dexkit")
                DexKitBridge.create(apkPath).use { bridge ->
                    val anchors = listOf(
                        "deviceLogo",
                        "mi_logo",
                        "mi_logo_switch",
                        "native_device_logo",
                        "waterLogo",
                        "imageMiviPath",
                        "updateModelString",
                        "XIAOMI",
                        "leica_logo"
                    )
                    for (anchor in anchors) {
                        val matches = bridge.findMethod {
                            matcher {
                                usingStrings(anchor)
                            }
                        }
                        trace("[DEXKIT] anchor=\"$anchor\" count=${matches.size}")
                        matches.take(25).forEachIndexed { idx, md ->
                            trace("[DEXKIT]   #$idx $md")
                        }
                    }
                    trace("[DEXKIT] scan complete")
                }
            }.onFailure {
                trace("[DEXKIT-ERR] ${it.javaClass.simpleName}: ${it.message}")
            }
        }, "CamExifTraceDexScan").start()
    }

    private fun sig(m: Method?): String {
        if (m == null) return "null"
        val params = m.parameterTypes.joinToString(",") { it.simpleName }
        return "${m.declaringClass.simpleName}.${m.name}($params):${m.returnType.simpleName}"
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

        val applyToExif: (String, Any) -> Unit = { hookPoint, exifObj ->
            val cfg = readConfig()
            if (cfg.enabled) {
                runCatching {
                    applyExifSpoof(hookPoint, exifObj, cfg, setAttr, removeAttr, getAttr)
                }.onFailure {
                    Log.e(TAG, "applyExifSpoof failed", it)
                    trace("[EXIF-ERR] $hookPoint ${it.message}")
                }
            }
        }

        targets.exifSyncMethod?.let { m ->
            installSafeHook(m) { chain ->
                chain.thisObject?.let { applyToExif("sync:${m.name}", it) }
                chain.proceed()
            }
        }

        targets.exifWriteBytesMethod?.let { m ->
            installSafeHook(m) { chain ->
                chain.thisObject?.let { applyToExif("writeBytes:${m.name}", it) }
                chain.proceed()
            }
        }
    }

    private fun installWatermarkHooks(targets: ResolvedTargets) {
        // 1. Watermark device name: J0(String deviceLogo, String deviceName, boolean ...)
        targets.wmSetDeviceMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                val cleanName = cfg.resolveWatermarkDeviceName()
                trace(
                    "[WM-J0] BEFORE enabled=${cfg.enabled} args=${formatArgs(chain.args)} " +
                        "cfgWm=\"$cleanName\" caller=${compactStack(8)}"
                )
                chain.thisObject?.let { wmObj ->
                    runCatching {
                        trace("[TREE@J0-BEFORE]\n${dumpObjectTree(wmObj, maxDepth = 5, maxNodes = 120)}")
                    }
                }

                if (!cfg.enabled || cleanName.isEmpty()) {
                    val ret = chain.proceed()
                    trace("[WM-J0] PASSTHROUGH ret=${formatValue(ret)}")
                    return@installSafeHook ret
                }

                chain.thisObject?.let { wmObj ->
                    runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                        .onFailure { trace("[PURGE-ERR] J0 ${it.message}") }
                }

                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) {
                    newArgs[0] = ""
                    newArgs[1] = cleanName
                }
                val ret = chain.proceed(newArgs)
                trace("[WM-J0] AFTER newArgs=${formatArgs(newArgs.toList())} ret=${formatValue(ret)}")
                chain.thisObject?.let { wmObj ->
                    runCatching {
                        trace("[TREE@J0-AFTER]\n${dumpObjectTree(wmObj, maxDepth = 5, maxNodes = 120)}")
                    }
                }
                ret
            }
        }

        // 2. WmModelView.o(String logo, String name, boolean isCN, boolean upper)
        targets.wmModelUpdateMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                val cleanName = cfg.resolveWatermarkDeviceName()
                trace(
                    "[WM-MODEL-o] BEFORE enabled=${cfg.enabled} args=${formatArgs(chain.args)} " +
                        "thisFields=${dumpObjectFields(chain.thisObject)} caller=${compactStack(8)}"
                )

                if (!cfg.enabled || cleanName.isEmpty()) {
                    val ret = chain.proceed()
                    trace("[WM-MODEL-o] PASSTHROUGH ret=${formatValue(ret)} thisFields=${dumpObjectFields(chain.thisObject)}")
                    return@installSafeHook ret
                }

                chain.thisObject?.let { modelView ->
                    runCatching { purgeXiaomiLogoFromTree(modelView, targets) }
                        .onFailure { trace("[PURGE-ERR] vs.m.o ${it.message}") }
                }

                val newArgs = chain.args.toTypedArray()
                if (newArgs.size >= 2) {
                    newArgs[0] = ""
                    newArgs[1] = cleanName
                }
                val ret = chain.proceed(newArgs)
                trace(
                    "[WM-MODEL-o] AFTER newArgs=${formatArgs(newArgs.toList())} " +
                        "thisFields=${dumpObjectFields(chain.thisObject)}"
                )
                ret
            }
        }

        // 3. Purge Xiaomi logo right before any render/export method on watermark.a measures & draws the layout
        targets.wmRenderEntryMethods.forEach { renderMethod ->
            hookedDynamicMethods.add(renderMethod)
            installSafeHook(renderMethod) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                val now = System.currentTimeMillis()
                if (now - lastTreeDumpMs > 800L) {
                    lastTreeDumpMs = now
                    chain.thisObject?.let { wmObj ->
                        runCatching {
                            trace("[TREE@RENDER-BEFORE:${renderMethod.name}]\n${dumpObjectTree(wmObj, maxDepth = 5, maxNodes = 120)}")
                        }
                    }
                }

                if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                            .onFailure { trace("[PURGE-ERR] render:${renderMethod.name} ${it.message}") }
                    }
                }
                val ret = chain.proceed()
                if (canLogMethod("wmRender.${renderMethod.name}", 25)) {
                    trace("[WM-RENDER-RET] ${renderMethod.name}(${formatArgs(chain.args)}) -> ${formatValue(ret)}")
                }
                ret
            }
        }

        // 4. Force mi_logo / mi_logo_switch icon switch off regardless of parameter position (arg0 or arg1)
        targets.wmEnableIconMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                val isInternal = inInternalCall.get() == true
                val cfg = readConfig()
                val a0 = (chain.args.getOrNull(0) as? String).orEmpty()
                val a1 = (chain.args.getOrNull(1) as? String).orEmpty()
                val curEnabled = chain.args.getOrNull(2) as? Boolean
                val matched = isMiLogoKey(a0) || isMiLogoKey(a1)

                if (!isInternal || canLogMethod("iconInternal", 10)) {
                    trace(
                        "[WM-ICON-g] internal=$isInternal args=${formatArgs(chain.args)} " +
                            "matchedMiLogo=$matched caller=${compactStack(6)}"
                    )
                }

                if (!isInternal && cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                    if (curEnabled == true && matched) {
                        val newArgs = chain.args.toTypedArray()
                        if (newArgs.size >= 3) {
                            newArgs[2] = false
                        }
                        return@installSafeHook chain.proceed(newArgs)
                    }
                }
                chain.proceed()
            }
        }

        // 5. MIVI JSON serialization hooks: wmImgSerializeMethod (vs.g.e) + JSONArray methods on vs.a & vs.m
        targets.wmImgSerializeMethod?.let { hookJsonSerializeMethod(it, targets) }
        targets.wmBaseCls?.declaredMethods
            ?.filter { !Modifier.isStatic(it.modifiers) && it.parameterTypes.any { p -> p == JSONArray::class.java } }
            ?.forEach { hookJsonSerializeMethod(it, targets) }
        targets.wmModelCls?.declaredMethods
            ?.filter { !Modifier.isStatic(it.modifiers) && it.parameterTypes.any { p -> p == JSONArray::class.java } }
            ?.forEach { hookJsonSerializeMethod(it, targets) }

        // 5b. Trace ALL other non-static methods on vs.m (wmModelCls)
        targets.wmModelCls?.declaredMethods
            ?.filter { !Modifier.isStatic(it.modifiers) && !hookedDynamicMethods.contains(it) }
            ?.forEach { m ->
                hookedDynamicMethods.add(m)
                installSafeHook(m) { chain ->
                    if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                    val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                    val beforeLen = jsonArr?.length() ?: -1
                    val ret = chain.proceed()
                    if (canLogMethod("wmModel.${m.name}(${m.parameterTypes.size})", 35)) {
                        trace(
                            "[WM-MODEL-CALL] ${m.name}(${formatArgs(chain.args)}) -> ret=${formatValue(ret)} " +
                                "thisFields=${dumpObjectFields(chain.thisObject)}"
                        )
                        if (jsonArr != null && jsonArr.length() > beforeLen) {
                            val appended = (beforeLen until jsonArr.length()).map { jsonArr.opt(it)?.toString() }
                            trace("[WM-MODEL-JSON-APPENDED] ${m.name} json=$appended")
                        }
                    }
                    ret
                }
            }

        // 6. Block loading native_device_logo drawable on LDs/b;->f(Context, String)
        targets.wmNativeImgLoadMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                val active = cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()
                val pathArg = (chain.args.getOrNull(1) as? String).orEmpty()
                val elem = chain.thisObject
                val pathMatched = isXiaomiLogoString(pathArg)
                val elemMatched = elem != null && runInternal { isXiaomiLogoElement(elem, targets) }

                trace(
                    "[WM-NATIVE-LOAD] class=${elem?.javaClass?.name} arg1=\"$pathArg\" " +
                        "pathMatched=$pathMatched elemMatched=$elemMatched fields=${dumpObjectFields(elem)} caller=${compactStack(6)}"
                )

                if (active && (pathMatched || elemMatched)) {
                    elem?.let(::clearCachedGraphics)
                    trace("[WM-NATIVE-BLOCKED] class=${elem?.javaClass?.name} arg1=\"$pathArg\"")
                    return@installSafeHook null
                }
                chain.proceed()
            }
        }

        // 7. Safety net on Canvas draw methods of WmImageView / Native image render elements
        targets.wmCanvasDrawMethods.forEach { drawMethod ->
            hookedDynamicMethods.add(drawMethod)
            installSafeHook(drawMethod) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                val active = cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()
                val elem = chain.thisObject
                val matched = elem != null && runInternal { isXiaomiLogoElement(elem, targets) }

                if (canLogMethod("canvas.${drawMethod.declaringClass.name}.${drawMethod.name}", 30)) {
                    trace(
                        "[WM-CANVAS-DRAW] method=${drawMethod.declaringClass.name}.${drawMethod.name} " +
                            "objClass=${elem?.javaClass?.name} matchedXiaomi=$matched fields=${dumpObjectFields(elem)}"
                    )
                }

                if (active && matched) {
                    trace("[WM-CANVAS-BLOCKED] ${drawMethod.declaringClass.name}.${drawMethod.name} objClass=${elem?.javaClass?.name}")
                    return@installSafeHook null
                }
                chain.proceed()
            }
        }

        // 8. Watermark optical params (MixTextView): E0(int focal, int iso, String mixId, String speed, float aperture)
        targets.wmSetMixExifMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                trace("[WM-MIX-E0] enabled=${cfg.enabled} customOptical=${cfg.customOpticalEnabled} args=${formatArgs(chain.args)}")
                if (!cfg.enabled) return@installSafeHook chain.proceed()
                if (cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                    }
                }
                if (!cfg.customOpticalEnabled) return@installSafeHook chain.proceed()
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

        // 9. Watermark optical params (Standard Leica view): v0(int focal, String speed, float aperture, int iso)
        targets.wmSetStdExifMethod?.let { m ->
            hookedDynamicMethods.add(m)
            installSafeHook(m) { chain ->
                if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                val cfg = readConfig()
                trace("[WM-STD-v0] enabled=${cfg.enabled} customOptical=${cfg.customOpticalEnabled} args=${formatArgs(chain.args)}")
                if (!cfg.enabled) return@installSafeHook chain.proceed()
                if (cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                    chain.thisObject?.let { wmObj ->
                        runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                    }
                }
                if (!cfg.customOpticalEnabled) return@installSafeHook chain.proceed()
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

        // 10. Trace other non-static String / JSON / Canvas methods on com.xiaomi.cam.watermark.a
        targets.wmCls?.declaredMethods
            ?.filter { m ->
                !Modifier.isStatic(m.modifiers) &&
                    !hookedDynamicMethods.contains(m) &&
                    m.parameterTypes.any { p ->
                        p == String::class.java ||
                            p == JSONArray::class.java ||
                            p == JSONObject::class.java ||
                            p == Canvas::class.java
                    }
            }
            ?.forEach { m ->
                hookedDynamicMethods.add(m)
                installSafeHook(m) { chain ->
                    if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

                    val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                    val beforeLen = jsonArr?.length() ?: -1
                    val ret = chain.proceed()
                    if (canLogMethod("wmA.${m.name}(${m.parameterTypes.size})", 25)) {
                        trace("[WM-A-CALL] ${m.name}(${formatArgs(chain.args)}) -> ${formatValue(ret)}")
                        if (jsonArr != null && jsonArr.length() > beforeLen) {
                            val appended = (beforeLen until jsonArr.length()).map { jsonArr.opt(it)?.toString() }
                            trace("[WM-A-JSON-APPENDED] ${m.name} json=$appended")
                        }
                    }
                    ret
                }
            }
    }

    private fun hookJsonSerializeMethod(m: Method, targets: ResolvedTargets) {
        if (!hookedDynamicMethods.add(m)) return
        installSafeHook(m) { chain ->
            if (inInternalCall.get() == true) return@installSafeHook chain.proceed()

            val cfg = readConfig()
            val active = cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()
            val viewObj = chain.thisObject
            val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
            val beforeLen = jsonArr?.length() ?: -1

            val strings = viewObj?.let { runInternal { collectElementStrings(it, targets) } } ?: emptyList()
            val matched = viewObj != null && runInternal { isXiaomiLogoElement(viewObj, targets) }

            if (canLogMethod("ser.${m.declaringClass.name}.${m.name}", 40)) {
                trace(
                    "[WM-SER-ENTER] method=${m.declaringClass.name}.${m.name} objClass=${viewObj?.javaClass?.name} " +
                        "matchedXiaomi=$matched strings=$strings fields=${dumpObjectFields(viewObj)}"
                )
            }

            if (active && matched && m == targets.wmImgSerializeMethod) {
                trace("[WM-SER-BLOCKED] method=${m.declaringClass.name}.${m.name} objClass=${viewObj?.javaClass?.name}")
                return@installSafeHook null
            }

            val res = chain.proceed()
            if (jsonArr != null && jsonArr.length() > beforeLen) {
                val appended = (beforeLen until jsonArr.length()).map { jsonArr.opt(it)?.toString() }
                trace("[WM-SER-APPENDED] method=${m.declaringClass.name}.${m.name} objClass=${viewObj?.javaClass?.name} json=$appended")
            }
            res
        }
    }

    private fun maybeHookDynamicVsSerializeMethods(elem: Any, targets: ResolvedTargets) {
        val cls = elem.javaClass
        if (cls.name.startsWith("vs.") || targets.wmBaseCls?.isInstance(elem) == true) {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java && !isFrameworkClassName(cur.name)) {
                for (m in cur.declaredMethods) {
                    if (!Modifier.isStatic(m.modifiers) && m.parameterTypes.any { it == JSONArray::class.java }) {
                        hookJsonSerializeMethod(m, targets)
                    }
                }
                cur = cur.superclass
            }
        }
    }

    /**
     * Proactively disables mi_logo via Xiaomi's own watermark switch API and removes Xiaomi logo
     * leaf image nodes from parent container lists/arrays before layout measurement & rendering.
     * This shifts the spoofed model name cleanly to the left edge and prevents overlapping the Leica red dot.
     */
    private fun purgeXiaomiLogoFromTree(root: Any, targets: ResolvedTargets) {
        val enableIcon = targets.wmEnableIconMethod
        if (enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
            runInternal {
                runCatching { enableIcon.invoke(root, "mi_logo", "mi_logo_switch", false) }
                runCatching { enableIcon.invoke(root, "mi_logo_switch", "mi_logo", false) }
                runCatching { enableIcon.invoke(root, "", "mi_logo_switch", false) }
                runCatching { enableIcon.invoke(root, "", "mi_logo", false) }
            }
        }

        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        visited.add(root)
        queue.addLast(root to 0)

        var removedCount = 0

        while (queue.isNotEmpty() && visited.size < 300) {
            val (curr, depth) = queue.removeFirst()
            if (depth > 6) continue

            maybeHookDynamicVsSerializeMethods(curr, targets)

            var cls: Class<*>? = curr.javaClass
            while (cls != null && cls != Any::class.java) {
                val clsName = cls.name
                if (isFrameworkClassName(clsName)) break

                for (field in cls.declaredFields) {
                    if (Modifier.isStatic(field.modifiers) || field.type.isPrimitive) continue

                    val value = runCatching {
                        field.isAccessible = true
                        field.get(curr)
                    }.getOrNull() ?: continue

                    when (value) {
                        is List<*> -> {
                            val matching = value.filterNotNull().filter { elem ->
                                maybeHookDynamicVsSerializeMethods(elem, targets)
                                isRemovableXiaomiLogoNode(elem, targets)
                            }
                            if (matching.isNotEmpty()) {
                                matching.forEach { elem ->
                                    trace("[PURGE-MATCH] container=${curr.javaClass.name}.${field.name} elem=${elem.javaClass.name} strings=${runInternal { collectElementStrings(elem, targets) }}")
                                    clearCachedGraphics(elem)
                                }
                                var mutated = false
                                if (value is MutableList<*>) {
                                    mutated = runCatching {
                                        val iter = value.iterator()
                                        var anyRemoved = false
                                        while (iter.hasNext()) {
                                            val e = iter.next()
                                            if (e != null && isRemovableXiaomiLogoNode(e, targets)) {
                                                iter.remove()
                                                anyRemoved = true
                                            }
                                        }
                                        anyRemoved
                                    }.getOrDefault(false)
                                }
                                if (!mutated) {
                                    val filtered = ArrayList(value.filter { elem ->
                                        elem == null || !isRemovableXiaomiLogoNode(elem, targets)
                                    })
                                    mutated = runCatching {
                                        field.set(curr, filtered)
                                        true
                                    }.getOrDefault(false)
                                }
                                if (mutated) {
                                    removedCount += matching.size
                                }
                                if (enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
                                    val parentId = runInternal { extractViewId(curr, targets) }
                                    if (parentId.isNotEmpty()) {
                                        runInternal {
                                            runCatching { enableIcon.invoke(root, parentId, "mi_logo_switch", false) }
                                            runCatching { enableIcon.invoke(root, parentId, "mi_logo", false) }
                                        }
                                    }
                                }
                            }
                            if (depth < 6) {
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
                                    if (elem != null) {
                                        maybeHookDynamicVsSerializeMethods(elem, targets)
                                        if (isRemovableXiaomiLogoNode(elem, targets)) {
                                            trace("[PURGE-MATCH-COL] container=${curr.javaClass.name}.${field.name} elem=${elem.javaClass.name}")
                                            clearCachedGraphics(elem)
                                            iter.remove()
                                            removedCount++
                                        }
                                    }
                                }
                            }
                            if (depth < 6) {
                                for (elem in value) {
                                    if (elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                        }
                        is Map<*, *> -> {
                            if (depth < 6) {
                                for (elem in value.values) {
                                    if (elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
                                        maybeHookDynamicVsSerializeMethods(elem, targets)
                                        if (isRemovableXiaomiLogoNode(elem, targets)) {
                                            clearCachedGraphics(elem)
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
                                    if (elem != null) {
                                        maybeHookDynamicVsSerializeMethods(elem, targets)
                                    }
                                    if (elem != null && isRemovableXiaomiLogoNode(elem, targets)) {
                                        trace("[PURGE-MATCH-ARR] container=${curr.javaClass.name}.${field.name}[$i] elem=${elem.javaClass.name}")
                                        clearCachedGraphics(elem)
                                        arrayChanged = true
                                        removedCount++
                                    } else {
                                        kept.add(elem)
                                        if (depth < 6 && elem != null && shouldTraverseObject(elem) && visited.add(elem)) {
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
                            } else if (depth < 6 && shouldTraverseObject(value) && visited.add(value)) {
                                if (isRemovableXiaomiLogoNode(value, targets)) {
                                    clearCachedGraphics(value)
                                }
                                queue.addLast(value to (depth + 1))
                            }
                        }
                    }
                }
                cls = cls.superclass
            }
        }

        if (removedCount > 0) {
            Log.i(TAG, "Removed $removedCount Xiaomi logo element(s) from watermark layout")
            trace("[PURGE-DONE] removedCount=$removedCount root=${root.javaClass.name}")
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

        val strings = runInternal { collectElementStrings(elem, targets) }
        if (strings.isEmpty()) return false

        // Absolute invariant: NEVER touch the Leica red dot logo or any Leica element
        if (strings.any { it.contains("leica", ignoreCase = true) }) {
            return false
        }

        return strings.any(::isXiaomiLogoString)
    }

    private fun collectElementStrings(elem: Any, targets: ResolvedTargets): List<String> {
        val result = ArrayList<String>(8)

        targets.wmBaseGetIdMethod?.let { m ->
            if (m.declaringClass.isInstance(elem)) {
                (runCatching { m.invoke(elem) }.getOrNull() as? String)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(result::add)
            }
        }
        targets.wmImgGetPathMethod?.let { m ->
            if (m.declaringClass.isInstance(elem)) {
                (runCatching { m.invoke(elem) }.getOrNull() as? String)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(result::add)
            }
        }
        targets.wmImgGetDefaultPathMethod?.let { m ->
            if (m.declaringClass.isInstance(elem)) {
                (runCatching { m.invoke(elem) }.getOrNull() as? String)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(result::add)
            }
        }

        // Walk full class hierarchy (including vs.a / Ds.a superclasses) + 1 level of pure data-bean fields
        var cls: Class<*>? = elem.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                val v = runCatching {
                    f.isAccessible = true
                    f.get(elem)
                }.getOrNull() ?: continue

                if (v is String) {
                    if (v.isNotEmpty()) result.add(v)
                } else if (
                    shouldTraverseObject(v) &&
                    v !== elem &&
                    targets.wmBaseCls?.isInstance(v) != true &&
                    targets.wmCls?.isInstance(v) != true &&
                    !isContainerWithChildViews(v, targets)
                ) {
                    var beanCls: Class<*>? = v.javaClass
                    while (beanCls != null && beanCls != Any::class.java && !isFrameworkClassName(beanCls.name)) {
                        for (bf in beanCls.declaredFields) {
                            if (Modifier.isStatic(bf.modifiers) || bf.type != String::class.java) continue
                            val sv = runCatching {
                                bf.isAccessible = true
                                bf.get(v) as? String
                            }.getOrNull()
                            if (!sv.isNullOrEmpty()) result.add(sv)
                        }
                        beanCls = beanCls.superclass
                    }
                }
            }
            cls = cls.superclass
        }

        return result
    }

    private fun extractViewId(viewObj: Any, targets: ResolvedTargets): String {
        targets.wmBaseGetIdMethod?.let { m ->
            if (m.declaringClass.isInstance(viewObj)) {
                val id = runCatching { m.invoke(viewObj) as? String }.getOrNull()
                if (!id.isNullOrEmpty()) return id
            }
        }
        return ""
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
            name.startsWith("com.google.")
    }

    private fun compactStack(limit: Int): String {
        val frames = Throwable().stackTrace
        val relevant = frames.asSequence()
            .map { it.className + "." + it.methodName + ":" + it.lineNumber }
            .filter { s ->
                !s.startsWith("io.github.camexifspoofer.") &&
                    !s.startsWith("java.lang.reflect.") &&
                    !s.contains("LSPosed") &&
                    !s.contains("lsposed") &&
                    !s.startsWith("LSPHooker")
            }
            .take(limit)
            .toList()
        return relevant.joinToString(" <- ")
    }

    private fun formatArgs(args: List<Any?>): String {
        return args.joinToString(", ") { formatValue(it) }
    }

    private fun formatValue(v: Any?): String {
        return when (v) {
            null -> "null"
            is Bitmap -> "Bitmap(${v.width}x${v.height})"
            is Drawable -> "${v.javaClass.simpleName}(${v.intrinsicWidth}x${v.intrinsicHeight})"
            is ByteArray -> "ByteArray(len=${v.size})"
            is JSONObject -> v.toString().take(1500)
            is JSONArray -> v.toString().take(1500)
            is CharSequence -> "\"${v.toString().take(400)}\""
            is Boolean, is Number, is Enum<*> -> v.toString()
            is Collection<*> -> {
                val preview = v.take(6).joinToString(", ") {
                    if (it == null) "null" else "${it.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(it))}"
                }
                val more = if (v.size > 6) ", ..." else ""
                "${v.javaClass.simpleName}(size=${v.size})[$preview$more]"
            }
            is Map<*, *> -> "${v.javaClass.simpleName}(size=${v.size})"
            else -> {
                val cls = v.javaClass
                if (cls.isArray) {
                    val len = runCatching { ReflectArray.getLength(v) }.getOrDefault(-1)
                    "${cls.componentType?.simpleName}[] (len=$len)"
                } else {
                    "${cls.name}@${Integer.toHexString(System.identityHashCode(v))}"
                }
            }
        }
    }

    private fun dumpObjectFields(obj: Any?): String {
        if (obj == null) return "null"
        val parts = ArrayList<String>(16)
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
            val prefix = cls.simpleName
            for (f in cls.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                val v = runCatching {
                    f.isAccessible = true
                    f.get(obj)
                }.getOrElse { "ERR(${it.javaClass.simpleName})" }
                parts.add("$prefix.${f.name}=${formatValue(v)}")
                if (parts.size >= 40) break
            }
            if (parts.size >= 40) break
            cls = cls.superclass
        }
        return "{${parts.joinToString(", ")}}"
    }

    private fun dumpObjectTree(root: Any, maxDepth: Int = 5, maxNodes: Int = 120): String {
        val sb = StringBuilder()
        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        visited.add(root)
        queue.addLast(root to 0)

        var nodeCount = 0
        while (queue.isNotEmpty() && nodeCount < maxNodes) {
            val (curr, depth) = queue.removeFirst()
            nodeCount++

            val indent = "  ".repeat(depth)
            val fieldsSummary = ArrayList<String>(16)
            var cls: Class<*>? = curr.javaClass
            while (cls != null && cls != Any::class.java && !isFrameworkClassName(cls.name)) {
                for (f in cls.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    val valObj = runCatching {
                        f.isAccessible = true
                        f.get(curr)
                    }.getOrNull()

                    fieldsSummary.add("${f.name}=${formatValue(valObj)}")

                    if (depth < maxDepth && valObj != null) {
                        when (valObj) {
                            is Collection<*> -> {
                                valObj.forEach { elem ->
                                    if (elem != null && isExpandableTreeNode(elem) && visited.add(elem)) {
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                            is Map<*, *> -> {
                                valObj.values.forEach { elem ->
                                    if (elem != null && isExpandableTreeNode(elem) && visited.add(elem)) {
                                        queue.addLast(elem to (depth + 1))
                                    }
                                }
                            }
                            else -> {
                                if (valObj.javaClass.isArray && !valObj.javaClass.componentType!!.isPrimitive) {
                                    val len = runCatching { ReflectArray.getLength(valObj) }.getOrDefault(0)
                                    for (i in 0 until minOf(len, 40)) {
                                        val elem = ReflectArray.get(valObj, i)
                                        if (elem != null && isExpandableTreeNode(elem) && visited.add(elem)) {
                                            queue.addLast(elem to (depth + 1))
                                        }
                                    }
                                } else if (isExpandableTreeNode(valObj) && visited.add(valObj)) {
                                    queue.addLast(valObj to (depth + 1))
                                }
                            }
                        }
                    }
                }
                cls = cls.superclass
            }

            sb.append(indent)
                .append("d").append(depth).append(' ')
                .append(curr.javaClass.name)
                .append('@').append(Integer.toHexString(System.identityHashCode(curr)))
                .append(" {")
                .append(fieldsSummary.joinToString(", "))
                .append("}\n")
        }
        if (queue.isNotEmpty()) {
            sb.append("  ... (truncated at maxNodes=$maxNodes)\n")
        }
        return sb.toString().trimEnd()
    }

    private fun isExpandableTreeNode(obj: Any): Boolean {
        if (!shouldTraverseObject(obj)) return false
        if (obj is Bitmap || obj is Drawable || obj is Context || obj is Paint || obj is Path) return false
        if (obj is ByteArray || obj is JSONObject || obj is JSONArray) return false
        return true
    }

    private fun applyExifSpoof(
        hookPoint: String,
        exifObj: Any,
        cfg: SpoofConfig,
        setAttr: Method,
        removeAttr: Method?,
        getAttr: Method?
    ) {
        fun readTag(tag: String): String? {
            if (getAttr == null) return null
            return runInternal {
                runCatching { getAttr.invoke(exifObj, tag) as? String }.getOrNull()
            }
        }

        fun setTag(tag: String, value: String) {
            runInternal {
                runCatching { setAttr.invoke(exifObj, tag, value) }
            }
        }

        fun removeTag(tag: String) {
            removeAttr?.let {
                runInternal {
                    runCatching { it.invoke(exifObj, tag) }
                }
            }
        }

        fun applyOptionalTag(tag: String, mode: TagMode, value: String) {
            when (mode) {
                TagMode.KEEP -> Unit
                TagMode.CUSTOM -> if (value.isNotBlank()) setTag(tag, value.trim())
                TagMode.REMOVE -> removeTag(tag)
            }
        }

        if (canLogMethod("exif.$hookPoint", 10)) {
            trace(
                "[EXIF-BEFORE:$hookPoint] Make=\"${readTag("Make")}\" Model=\"${readTag("Model")}\" " +
                    "XiaomiProduct=\"${readTag("XiaomiProduct")}\" XiaomiComment=\"${readTag("XiaomiComment")}\" " +
                    "XiaomiAuxiliaryInfo=${readTag("XiaomiAuxiliaryInfo")}"
            )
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
            val auxRaw = readTag("XiaomiAuxiliaryInfo")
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

        if (canLogMethod("exifAfter.$hookPoint", 10)) {
            trace(
                "[EXIF-AFTER:$hookPoint] Make=\"${readTag("Make")}\" Model=\"${readTag("Model")}\" " +
                    "XiaomiAuxiliaryInfo=${readTag("XiaomiAuxiliaryInfo")}"
            )
        }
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
