package io.github.camexifspoofer.hook

import android.content.SharedPreferences
import android.graphics.Bitmap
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
import java.io.File
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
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

        val apkPath = param.applicationInfo.sourceDir
        val apkStamp = runCatching { File(apkPath).lastModified() }.getOrDefault(0L)
        val cachePrefs = runCatching { getRemotePreferences(CACHE_PREF_NAME) }.getOrNull()
        val targets = DexResolver.resolve(apkPath, apkStamp, param.classLoader, cachePrefs)

        installExifHooks(targets)
        installWatermarkHooks(targets)

        Thread({
            val halMethods = DexResolver.resolveMiviHalWatermarkMethods(
                apkPath,
                apkStamp,
                param.classLoader,
                cachePrefs
            )
            installMiviHalHooks(halMethods)
        }, "CamExifMiviHalInit").start()

        Log.i(
            TAG,
            "Hooks installed for $TARGET_PKG (icon=${targets.wmEnableIconMethod != null}, " +
                "textSer=${targets.wmTextSerializeMethod != null}, imgSer=${targets.wmImgSerializeMethod != null}, " +
                "nativeLoad=${targets.wmNativeImgLoadMethod != null}, " +
                "renderEntries=${targets.wmRenderEntryMethods.size}, canvasDraw=${targets.wmCanvasDrawMethods.size})"
        )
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
        targets.wmSetDeviceMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()
                    val cleanName = cfg.resolveWatermarkDeviceName()
                    if (cleanName.isEmpty()) return@intercept chain.proceed()

                    chain.thisObject?.let { wmObj ->
                        runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                    }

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
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()
                    val cleanName = cfg.resolveWatermarkDeviceName()
                    if (cleanName.isEmpty()) return@intercept chain.proceed()

                    val modelView = chain.thisObject
                    modelView?.let { runCatching { purgeXiaomiLogoFromTree(it, targets) } }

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

        // 2b. Clean serialized model text & optional EXIF template in vs.o.e(JSONArray, ...)
        targets.wmTextSerializeMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()

                    val jsonArr = chain.args.firstOrNull { it is JSONArray } as? JSONArray
                    val beforeLen = jsonArr?.length() ?: -1
                    val ret = chain.proceed()

                    if (jsonArr != null && jsonArr.length() > beforeLen) {
                        val cleanName = cfg.resolveWatermarkDeviceName()
                        for (idx in beforeLen until jsonArr.length()) {
                            val item = jsonArr.optJSONObject(idx) ?: continue
                            when (item.optString("id")) {
                                "model" -> if (cleanName.isNotEmpty()) {
                                    item.put("text", cleanName)
                                    item.put("margin_left", "0.0dp")
                                }
                                "exif" -> if (cfg.customOpticalEnabled) {
                                    val rawText = item.optString("text")
                                    if (rawText.isNotEmpty()) {
                                        item.put("text", patchExifTemplateText(rawText, cfg))
                                    }
                                }
                            }
                        }
                    }
                    ret
                }
        }

        // 3. Purge Xiaomi logo right before any render/export method on watermark.a measures & draws the layout
        targets.wmRenderEntryMethods.forEach { renderMethod ->
            hook(renderMethod)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                        }
                    }
                    chain.proceed()
                }
        }

        // 4. Force mi_logo / mi_logo_switch icon switch off regardless of parameter position (arg0 or arg1)
        targets.wmEnableIconMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        val a0 = (chain.args.getOrNull(0) as? String).orEmpty()
                        val a1 = (chain.args.getOrNull(1) as? String).orEmpty()
                        val curEnabled = chain.args.getOrNull(2) as? Boolean
                        if (curEnabled == true && (isMiLogoKey(a0) || isMiLogoKey(a1))) {
                            val newArgs = chain.args.toTypedArray()
                            if (newArgs.size >= 3) {
                                newArgs[2] = false
                            }
                            return@intercept chain.proceed(newArgs)
                        }
                    }
                    chain.proceed()
                }
        }

        // 5. Skip MIVI JSON serialization for Xiaomi graphic logo (vs.g, id="logo") while keeping Leica intact
        targets.wmImgSerializeMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        val viewObj = chain.thisObject
                        if (viewObj != null && isXiaomiLogoElement(viewObj, targets)) {
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
        }

        // 6. Block loading native_device_logo drawable on LDs/b;->f(Context, String)
        targets.wmNativeImgLoadMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        val pathArg = (chain.args.getOrNull(1) as? String).orEmpty()
                        if (isXiaomiLogoPath(pathArg)) {
                            chain.thisObject?.let(::clearCachedGraphics)
                            return@intercept null
                        }
                        val elem = chain.thisObject
                        if (elem != null && isXiaomiLogoElement(elem, targets)) {
                            clearCachedGraphics(elem)
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
        }

        // 7. Safety net on Canvas draw methods of WmImageView / Native image render elements
        targets.wmCanvasDrawMethods.forEach { drawMethod ->
            hook(drawMethod)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (cfg.enabled && cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        val elem = chain.thisObject
                        if (elem != null && isXiaomiLogoElement(elem, targets)) {
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
        }

        // 8. Watermark optical params (MixTextView): E0(int focal, int iso, String mixId, String speed, float aperture)
        targets.wmSetMixExifMethod?.let { m ->
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()
                    if (cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                        }
                    }
                    if (!cfg.customOpticalEnabled) return@intercept chain.proceed()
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
            hook(m)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                .intercept { chain ->
                    val cfg = readConfig()
                    if (!cfg.enabled) return@intercept chain.proceed()
                    if (cfg.resolveWatermarkDeviceName().isNotEmpty()) {
                        chain.thisObject?.let { wmObj ->
                            runCatching { purgeXiaomiLogoFromTree(wmObj, targets) }
                        }
                    }
                    if (!cfg.customOpticalEnabled) return@intercept chain.proceed()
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

    private fun installMiviHalHooks(methods: List<Method>) {
        var count = 0
        for (m in methods) {
            if (Modifier.isAbstract(m.modifiers) || Modifier.isNative(m.modifiers)) continue
            runCatching {
                hook(m)
                    .setPriority(XposedInterface.PRIORITY_DEFAULT)
                    .setExceptionMode(XposedInterface.ExceptionMode.DEFAULT)
                    .intercept { chain ->
                        val cfg = readConfig()
                        if (!cfg.enabled) return@intercept chain.proceed()
                        val cleanName = cfg.resolveWatermarkDeviceName()
                        if (cleanName.isEmpty()) return@intercept chain.proceed()

                        var modified = false
                        val newArgs = chain.args.toTypedArray()
                        for (i in newArgs.indices) {
                            when (val arg = newArgs[i]) {
                                is String -> {
                                    val updated = runCatching {
                                        sanitizeMiviHalJson(arg, cleanName)
                                    }.getOrDefault(arg)
                                    if (updated != arg) {
                                        newArgs[i] = updated
                                        modified = true
                                    }
                                }
                                is ByteArray -> {
                                    if (arg.isNotEmpty() && arg[0] == '{'.code.toByte()) {
                                        val str = String(arg, Charsets.UTF_8)
                                        val updated = runCatching {
                                            sanitizeMiviHalJson(str, cleanName)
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
                        if (ret is String) {
                            runCatching { sanitizeMiviHalJson(ret, cleanName) }.getOrDefault(ret)
                        } else {
                            ret
                        }
                    }
                count++
            }.onFailure {
                Log.w(TAG, "Failed to hook MIVI HAL method ${m.declaringClass.name}.${m.name}", it)
            }
        }
        if (count > 0) {
            Log.i(TAG, "Installed $count MIVI HAL watermark metadata hook(s)")
        }
    }

    private fun sanitizeMiviHalJson(raw: String, cleanName: String): String {
        if (!raw.contains("watermark_type") && !raw.contains("cloud_json_name")) return raw
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return raw
        val json = JSONObject(trimmed)
        if (json.has("logo")) json.put("logo", "")
        if (json.has("name")) json.put("name", cleanName)
        if (json.has("brand")) json.put("brand", cleanName)
        return json.toString()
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
        cfg.focalLength35mm.trim().toIntOrNull()?.let { f35 ->
            result = result.replace("@{focal}", f35.toString())
        }
        cfg.fNumber.trim().removePrefix("f/").removePrefix("F/").takeIf { it.toFloatOrNull() != null }?.let { ap ->
            result = result.replace("@{aperture}", ap)
        }
        cfg.exposureTime.trim().removeSuffix("s").removeSuffix("S").takeIf { it.isNotEmpty() }?.let { sp ->
            result = result.replace("@{speed}", sp)
        }
        cfg.iso.trim().toIntOrNull()?.let { isoVal ->
            result = result.replace("@{iso}", isoVal.toString())
        }
        return result
    }

    /**
     * Proactively disables mi_logo via Xiaomi's own watermark switch API and removes Xiaomi logo
     * leaf image nodes from parent container lists/arrays before layout measurement & rendering.
     */
    private fun purgeXiaomiLogoFromTree(root: Any, targets: ResolvedTargets) {
        val enableIcon = targets.wmEnableIconMethod
        if (enableIcon != null && enableIcon.declaringClass.isInstance(root)) {
            runCatching { enableIcon.invoke(root, "mi_logo", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "mi_logo_switch", "mi_logo", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo_switch", false) }
            runCatching { enableIcon.invoke(root, "", "mi_logo", false) }
        }

        val visited = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
        val queue = ArrayDeque<Pair<Any, Int>>()
        visited.add(root)
        queue.addLast(root to 0)

        var removedCount = 0

        while (queue.isNotEmpty() && visited.size < 800) {
            val (curr, depth) = queue.removeFirst()
            if (depth > 14) continue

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
                                isRemovableXiaomiLogoNode(elem, targets)
                            }
                            if (matching.isNotEmpty()) {
                                matching.forEach { clearCachedGraphics(it) }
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
                                    val parentId = extractViewId(curr, targets)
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
                                    if (elem != null && isRemovableXiaomiLogoNode(elem, targets)) {
                                        clearCachedGraphics(elem)
                                        iter.remove()
                                        removedCount++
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
                                    if (elem != null && isRemovableXiaomiLogoNode(elem, targets)) {
                                        clearCachedGraphics(elem)
                                        arrayChanged = true
                                        removedCount++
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
