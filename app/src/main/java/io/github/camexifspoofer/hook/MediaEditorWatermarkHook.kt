// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.app.Application
import android.content.SharedPreferences
import android.util.Log
import io.github.camexifspoofer.model.SpoofConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

object MediaEditorWatermarkHook {

    const val TARGET_PKG = "com.miui.mediaeditor"

    private const val TAG = "CamExifSpoofer"
    private const val FASTPATH_LEICA11_DRAWABLE_ID = 0x7f080d6a

    private const val K_FP = "me_dex_fp_v2"
    private const val K_AUX_CLS = "me_dex_aux_cls"
    private const val K_AUX_VERIFY = "me_dex_aux_verify"
    private const val K_EXIF_UTILS_CLS = "me_dex_exif_utils_cls"
    private const val K_LOGO_MTH = "me_dex_logo_mth"
    private const val K_NAME_MTH = "me_dex_name_mth"
    private const val K_FULL_MTH = "me_dex_full_mth"
    private const val K_WM_MODEL_CLS = "me_dex_wm_model_cls"
    private const val K_WM_MODEL_UPD = "me_dex_wm_model_upd"
    private const val K_WM_SCALE_FLD = "me_dex_wm_scale_fld"
    private const val K_WM_TEXT_FLD = "me_dex_wm_text_fld"

    // Unlock watermark targets cache keys
    private const val K_CLOUD_FILTER_CLS = "me_dex_cloud_filter_cls"
    private const val K_CLOUD_FILTER_MTH = "me_dex_cloud_filter_mth"
    private const val K_CLOUD_ITEM_ID_FLD = "me_dex_cloud_item_id_fld"
    private const val K_CLOUD_DISPLAY_APP_FLD = "me_dex_cloud_display_app_fld"
    private const val K_LOCAL_LOAD_CLS = "me_dex_local_load_cls"
    private const val K_LOCAL_LOAD_MTH = "me_dex_local_load_mth"
    private const val K_LEICA11_CLS = "me_dex_leica11_cls"
    private const val K_NT_CLS = "me_dex_nt_cls"
    private const val K_NT_LEICA_MTH = "me_dex_nt_leica_mth"
    private const val K_NT_TRUE_MTHS = "me_dex_nt_true_mths"
    private const val K_RT_CLS = "me_dex_rt_cls"
    private const val K_RT_FALSE_MTH = "me_dex_rt_false_mth"
    private const val K_RT_TRUE_MTHS = "me_dex_rt_true_mths"
    private const val K_CLOUD_MAKER_CLS = "me_dex_cloud_maker_cls"
    private const val K_CLOUD_MAKER_INIT_MTH = "me_dex_cloud_maker_init_mth"
    private const val K_WM_MGR_CLS = "me_dex_wm_mgr_cls"
    private const val K_WM_MGR_FILTER_MTH = "me_dex_wm_mgr_filter_mth"
    private const val K_VERIFY_CLS = "me_dex_verify_cls"
    private const val K_VERIFY_MTH = "me_dex_verify_mth"
    private const val K_VERIFY_OK_CLS = "me_dex_verify_ok_cls"
    private const val K_VERIFY_OK_FLD = "me_dex_verify_ok_fld"

    private val DISPLAY_APP_TOKENS = setOf("ALL", "EDITOR", "CAMERA")

    private val baseModelScaleMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())

    private val localLoadDepth = ThreadLocal<Int>()
    private val cloudMakerInitDepth = ThreadLocal<Int>()

    @Volatile
    private var dynamicCloudItemIdField: Field? = null

    @Volatile
    private var dynamicDisplayAppField: Field? = null

    private data class AuxFields(
        val buildDevice: Field,
        val waterLogo: Field,
        val waterName: Field,
        val version: Field
    )

    private data class CoreTargets(
        val auxCls: Class<*>,
        val auxFields: AuxFields,
        val auxVerifyMethod: Method,
        val exifUtilsCls: Class<*>,
        val getDeviceLogoMethod: Method,
        val getDeviceNameMethod: Method,
        val getFullDeviceNameMethod: Method,
        val wmModelCls: Class<*>?,
        val wmModelUpdateMethod: Method?,
        val wmTextField: Field?,
        val wmScaleField: Field?
    )

    private data class UnlockTargets(
        val cloudFilterMethod: Method?,
        val cloudCfgGroupListField: Field?,
        val cloudGroupWmListField: Field?,
        val cloudItemIdField: Field?,
        val cloudItemDisplayAppField: Field?,
        val localLoadMethod: Method?,
        val leica11TemplateCls: Class<*>?,
        val ntLeicaMethod: Method?,
        val ntTrueFlagMethods: List<Method>,
        val rtFalseFlagMethod: Method?,
        val rtTrueFlagMethods: List<Method>,
        val cloudMakerInitMethod: Method?,
        val wmManagerFilterMethod: Method?,
        val verifySupportMethod: Method?,
        val verifySuccessCls: Class<*>?,
        val verifySuccessField: Field?,
        val verifySuccessInstance: Any?
    ) {
        fun hasAnyHook(): Boolean =
            cloudFilterMethod != null ||
                localLoadMethod != null ||
                wmManagerFilterMethod != null ||
                verifySupportMethod != null
    }

    private data class ResolvedMediaEditorTargets(
        val core: CoreTargets?,
        val unlock: UnlockTargets?
    )

    fun install(
        param: XposedModuleInterface.PackageReadyParam,
        cachePrefs: SharedPreferences?,
        readConfig: () -> SpoofConfig,
        tryHook: (Method, (XposedInterface.Chain) -> Any?) -> Boolean
    ) {
        val apkPath = param.applicationInfo.sourceDir
        val cl = param.classLoader
        val identity = runCatching { DexResolver.readApkIdentity(apkPath, TARGET_PKG) }
            .getOrElse { ApkIdentity(0L, "", "") }

        val resolved = resolveTargets(apkPath, identity, cl, cachePrefs)
        val core = resolved.core
        val unlock = resolved.unlock
        if (core == null && (unlock == null || !unlock.hasAnyHook())) {
            Log.w(TAG, "MediaEditor targets not resolved (fp=${identity.fingerprint})")
            return
        }

        var hookedAuxVerify = false
        var hookedLogo = false
        var hookedName = false
        var hookedFull = false
        var hookedWmModel = false

        if (core != null) {
            val auxFields = core.auxFields

            // Hook A: WatermarkAuxiliaryData.verify() (Lq80/h;->h()Z)
            hookedAuxVerify = tryHook(core.auxVerifyMethod) { chain ->
                if (readConfig().enabled && extractSpoofedWaterName(chain.thisObject, auxFields) != null) {
                    return@tryHook true
                }
                chain.proceed()
            }

            // Hook B: WatermarkExifUtils.getDeviceLogo (Lq80/j;->e(Lpc/b;Lq80/h;Z)String)
            hookedLogo = tryHook(core.getDeviceLogoMethod) { chain ->
                if (readConfig().enabled) {
                    val auxObj = chain.args.getOrNull(1)
                    if (extractSpoofedWaterName(auxObj, auxFields) != null) {
                        return@tryHook ""
                    }
                }
                chain.proceed()
            }

            // Hook C1: WatermarkExifUtils.getDeviceName (Lq80/j;->o(Lpc/b;Lq80/h;Z)String)
            hookedName = tryHook(core.getDeviceNameMethod) { chain ->
                if (readConfig().enabled) {
                    val auxObj = chain.args.getOrNull(1)
                    val wmName = extractSpoofedWaterName(auxObj, auxFields)
                    if (wmName != null) {
                        return@tryHook wmName
                    }
                }
                chain.proceed()
            }

            // Hook C2: WatermarkExifUtils.getFullDeviceName (Lq80/j;->l(Lpc/b;Lq80/h;Z)String)
            hookedFull = tryHook(core.getFullDeviceNameMethod) { chain ->
                if (readConfig().enabled) {
                    val auxObj = chain.args.getOrNull(1)
                    val wmName = extractSpoofedWaterName(auxObj, auxFields)
                    if (wmName != null) {
                        return@tryHook wmName
                    }
                }
                chain.proceed()
            }

            // Hook D (optional): WmModelView.updateModelString (Lum0/l;->o(String, String, Z, Z)V)
            hookedWmModel = core.wmModelUpdateMethod?.let { updateMethod ->
                val textField = core.wmTextField
                val scaleField = core.wmScaleField
                tryHook(updateMethod) { chain ->
                    val obj = chain.thisObject
                    if (obj != null && scaleField != null) {
                        runCatching {
                            val current = scaleField.getFloat(obj)
                            if (current.isFinite() && current > 0f && !baseModelScaleMap.containsKey(obj)) {
                                baseModelScaleMap[obj] = current
                            }
                        }
                    }

                    val ret = chain.proceed()

                    if (obj == null) return@tryHook ret
                    val cfg = readConfig()
                    if (!cfg.enabled) {
                        restoreBaseScaleIfTracked(obj, scaleField)
                        return@tryHook ret
                    }

                    val logo = chain.args.getOrNull(0) as? String
                    val name = chain.args.getOrNull(1) as? String
                    if (logo.isNullOrEmpty() && !name.isNullOrBlank()) {
                        val trimmedName = name.trim()
                        if (textField != null) {
                            runCatching {
                                val currentText = textField.get(obj) as? String
                                if (currentText != null) {
                                    val cleaned = currentText.trimStart()
                                    if (cleaned != currentText && cleaned.trim() == trimmedName) {
                                        textField.set(obj, cleaned)
                                    }
                                }
                            }
                        }
                        if (scaleField != null) {
                            runCatching {
                                val baseScale = baseModelScaleMap[obj]
                                    ?: scaleField.getFloat(obj).takeIf { it.isFinite() && it > 0f }?.also {
                                        baseModelScaleMap[obj] = it
                                    }
                                    ?: 1.0f
                                val factor = SpoofConfig.computeDeviceNameTextScale(trimmedName)
                                scaleField.setFloat(obj, baseScale * factor)
                            }
                        }
                    } else if (!logo.isNullOrEmpty()) {
                        restoreBaseScaleIfTracked(obj, scaleField)
                    }

                    ret
                }
            } ?: false
        }

        val unlockStats = if (unlock != null && unlock.hasAnyHook()) {
            installUnlockHooks(unlock, cl, readConfig, tryHook)
        } else {
            "none"
        }

        Log.i(
            TAG,
            "MediaEditor hooks installed (fp=${identity.fingerprint}, " +
                "auxVerify=$hookedAuxVerify, logo=$hookedLogo, name=$hookedName, " +
                "full=$hookedFull, wmModel=$hookedWmModel, unlock=[$unlockStats])"
        )
    }

    private fun installUnlockHooks(
        unlock: UnlockTargets,
        cl: ClassLoader,
        readConfig: () -> SpoofConfig,
        tryHook: (Method, (XposedInterface.Chain) -> Any?) -> Boolean
    ): String {
        fun isUnlockActive(): Boolean {
            val cfg = readConfig()
            return cfg.enabled && cfg.unlockMediaEditorWatermarks
        }

        // Hook U1: PhotoWatermarkRepository.filterCloudConfig (Ly60/s0;->a(Le70/c;List)Le70/c)
        val hookedCloudFilter = unlock.cloudFilterMethod?.let { m ->
            tryHook(m) { chain ->
                if (isUnlockActive()) {
                    val rawCloudCfg = chain.args.getOrNull(0)
                    val origExceptIds = (chain.args.getOrNull(1) as? List<*>)
                        ?.mapNotNull { it as? String }
                        .orEmpty()
                    val expanded = collectEditorCloudWatermarkIds(
                        rawCloudCfg = rawCloudCfg,
                        groupListField = unlock.cloudCfgGroupListField,
                        wmListField = unlock.cloudGroupWmListField,
                        itemIdField = unlock.cloudItemIdField,
                        displayAppField = unlock.cloudItemDisplayAppField,
                        baseIds = origExceptIds
                    )
                    if (expanded != null && expanded.size > origExceptIds.size) {
                        return@tryHook chain.proceed(arrayOf(rawCloudCfg, expanded))
                    }
                }
                chain.proceed()
            }
        } ?: false

        // Hook U2: PhotoWatermarkDataManager.buildLocalWatermarks (Ly60/l;->d(Lpc/b;Lq80/g;)LinkedHashMap)
        val hookedLocalLoad = unlock.localLoadMethod?.let { m ->
            tryHook(m) { chain ->
                if (!isUnlockActive()) {
                    return@tryHook chain.proceed()
                }
                val prev = localLoadDepth.get() ?: 0
                localLoadDepth.set(prev + 1)
                val result = try {
                    chain.proceed()
                } finally {
                    if (prev == 0) localLoadDepth.remove() else localLoadDepth.set(prev)
                }
                if (result is MutableMap<*, *> && unlock.leica11TemplateCls != null) {
                    runCatching {
                        injectLeica11IfMissing(result, unlock.leica11TemplateCls, cl)
                    }.onFailure {
                        Log.w(TAG, "injectLeica11IfMissing skipped", it)
                    }
                }
                result
            }
        } ?: false

        // Hook U3: Scoped device capability flags (active ONLY during U2 / U4)
        var hookedFlags = 0
        unlock.ntLeicaMethod?.let { m ->
            if (tryHook(m) { chain ->
                    if (((localLoadDepth.get() ?: 0) > 0 || (cloudMakerInitDepth.get() ?: 0) > 0) && isUnlockActive()) {
                        return@tryHook true
                    }
                    chain.proceed()
                }
            ) {
                hookedFlags++
            }
        }
        val extraTrueFlags = (unlock.ntTrueFlagMethods + unlock.rtTrueFlagMethods)
            .distinctBy { "${it.declaringClass.name}#${it.name}" }
            .filter { m -> unlock.ntLeicaMethod == null || m != unlock.ntLeicaMethod }
        for (m in extraTrueFlags) {
            if (tryHook(m) { chain ->
                    if ((localLoadDepth.get() ?: 0) > 0 && isUnlockActive()) {
                        return@tryHook true
                    }
                    chain.proceed()
                }
            ) {
                hookedFlags++
            }
        }
        unlock.rtFalseFlagMethod?.let { m ->
            if (tryHook(m) { chain ->
                    if ((localLoadDepth.get() ?: 0) > 0 && isUnlockActive()) {
                        return@tryHook false
                    }
                    chain.proceed()
                }
            ) {
                hookedFlags++
            }
        }

        // Hook U4: CloudWatermarkMaker.init (CloudWatermarkMaker;->l(Z)Z)
        val hookedCloudMakerInit = unlock.cloudMakerInitMethod?.let { m ->
            tryHook(m) { chain ->
                if (!isUnlockActive()) {
                    return@tryHook chain.proceed()
                }
                val prev = cloudMakerInitDepth.get() ?: 0
                cloudMakerInitDepth.set(prev + 1)
                try {
                    chain.proceed()
                } finally {
                    if (prev == 0) cloudMakerInitDepth.remove() else cloudMakerInitDepth.set(prev)
                }
            }
        } ?: false

        // Hook U5: PhotoWmManager.filterData (Lml0/n0;->b(Z)V) — prevent deleting unlocked templates
        val hookedWmMgrFilter = unlock.wmManagerFilterMethod?.let { m ->
            tryHook(m) { chain ->
                if (isUnlockActive()) {
                    return@tryHook null
                }
                chain.proceed()
            }
        } ?: false

        // Hook U6: PhotoWatermarkTemplateUtils.verifySupport (Ly60/x0;->a(...)Lg70/a;)
        val hookedVerifySupport = if (unlock.verifySupportMethod != null && unlock.verifySuccessInstance != null) {
            val okObj = unlock.verifySuccessInstance
            tryHook(unlock.verifySupportMethod) { chain ->
                val ret = chain.proceed()
                if (isUnlockActive() && ret !== okObj && chain.args.getOrNull(1) != null) {
                    return@tryHook okObj
                }
                ret
            }
        } else {
            false
        }

        return "cloud=$hookedCloudFilter, local=$hookedLocalLoad, flags=$hookedFlags, " +
            "maker=$hookedCloudMakerInit, mgrFilter=$hookedWmMgrFilter, verify=$hookedVerifySupport"
    }

    private fun collectEditorCloudWatermarkIds(
        rawCloudCfg: Any?,
        groupListField: Field?,
        wmListField: Field?,
        itemIdField: Field?,
        displayAppField: Field?,
        baseIds: List<String>
    ): List<String>? {
        if (rawCloudCfg == null || groupListField == null || wmListField == null) return null
        return runCatching {
            val groups = groupListField.get(rawCloudCfg) as? List<*> ?: return null
            val out = LinkedHashSet<String>(baseIds.size + 128)
            out.addAll(baseIds)

            var resolvedIdFld = itemIdField ?: dynamicCloudItemIdField
            var resolvedDisplayFld = displayAppField ?: dynamicDisplayAppField

            for (group in groups) {
                if (group == null) continue
                val items = wmListField.get(group) as? List<*> ?: continue
                for (item in items) {
                    if (item == null) continue
                    if (resolvedIdFld == null) {
                        resolvedIdFld = detectCloudItemIdFieldRuntime(item)?.also {
                            dynamicCloudItemIdField = it
                        }
                    }
                    if (resolvedDisplayFld == null) {
                        resolvedDisplayFld = detectDisplayAppFieldRuntime(item)?.also {
                            dynamicDisplayAppField = it
                        }
                    }
                    val id = (resolvedIdFld?.get(item) as? String)?.trim().orEmpty()
                    if (id.isEmpty()) continue

                    val displayApps = (resolvedDisplayFld?.get(item) as? List<*>)
                        ?.mapNotNull { (it as? String)?.trim()?.uppercase() }
                        ?.filter { it.isNotEmpty() }
                        .orEmpty()
                    if (displayApps.isNotEmpty() &&
                        !displayApps.contains("ALL") &&
                        !displayApps.contains("EDITOR")
                    ) {
                        continue
                    }
                    out.add(id)
                }
            }
            ArrayList(out)
        }.getOrNull()
    }

    private fun detectCloudItemIdFieldRuntime(item: Any): Field? {
        val strFields = item.javaClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == String::class.java
        }.onEach { it.isAccessible = true }
        return strFields.firstOrNull { f ->
            val v = runCatching { f.get(item) as? String }.getOrNull()?.trim().orEmpty()
            v.isNotEmpty() && v.all { it.isDigit() }
        } ?: strFields.firstOrNull { it.name == "a" }
    }

    private fun detectDisplayAppFieldRuntime(item: Any): Field? {
        val listFields = item.javaClass.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type)
        }.onEach { it.isAccessible = true }
        return listFields.firstOrNull { f ->
            val list = runCatching { f.get(item) as? List<*> }.getOrNull()
            if (list.isNullOrEmpty()) return@firstOrNull false
            val strings = list.mapNotNull { (it as? String)?.trim()?.uppercase() }
            strings.size == list.size && strings.all { it in DISPLAY_APP_TOKENS }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun injectLeica11IfMissing(
        resultMap: MutableMap<*, *>,
        leica11Cls: Class<*>,
        cl: ClassLoader
    ) {
        val localItemCls = cl.loadClass("com.miui.mediaeditor.photo.watermark.model.menu.LocalWatermarkItem")
        val wmItemCls = localItemCls.superclass ?: return
        val wmCatCls = cl.loadClass("com.miui.mediaeditor.photo.watermark.model.menu.WatermarkCategory")

        val catIdField = wmCatCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && it.type == String::class.java
        }?.apply { isAccessible = true } ?: return

        val itemTemplateField = wmItemCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && it.type.isAssignableFrom(leica11Cls)
        }?.apply { isAccessible = true } ?: return

        val templateIdField = findTemplateIdField(leica11Cls)
        val leica11Template = leica11Cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val leica11Id = templateIdField?.let { runCatching { it.getInt(leica11Template) }.getOrNull() }

        var leicaList: MutableList<Any>? = null
        for ((k, v) in resultMap.entries) {
            if (k == null || v !is MutableList<*>) continue
            val list = v as MutableList<Any>
            for (existing in list) {
                val existingTpl = runCatching { itemTemplateField.get(existing) }.getOrNull() ?: continue
                if (leica11Cls.isInstance(existingTpl)) return
                if (leica11Id != null && templateIdField != null) {
                    val existingId = runCatching { templateIdField.getInt(existingTpl) }.getOrNull()
                    if (existingId == leica11Id) return
                }
            }
            if (wmCatCls.isInstance(k)) {
                val catId = runCatching { catIdField.get(k) as? String }.getOrNull()
                if (catId == "leica") {
                    leicaList = list
                }
            }
        }
        val targetList = leicaList ?: return
        val sampleLocalItem = targetList.firstOrNull { localItemCls.isInstance(it) } ?: return

        val iconField = localItemCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return
        val resTypeField = localItemCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive && it.type != String::class.java
        }?.apply { isAccessible = true } ?: return

        val leica1IconResId = runCatching { iconField.getInt(sampleLocalItem) }.getOrDefault(0)
        val sampleResType = runCatching { resTypeField.get(sampleLocalItem) }.getOrNull() ?: return
        val leica11IconResId = resolveLeica11DrawableId(leica1IconResId)

        val ctor4 = localItemCls.declaredConstructors.firstOrNull { c ->
            val p = c.parameterTypes
            p.size == 4 &&
                p[0] == Int::class.javaPrimitiveType &&
                p[1].isAssignableFrom(leica11Cls) &&
                p[2].isInstance(sampleResType) &&
                p[3] == Int::class.javaPrimitiveType
        }?.apply { isAccessible = true } ?: return

        val newItem = ctor4.newInstance(leica11IconResId, leica11Template, sampleResType, 0)
        val insertIdx = if (targetList.isNotEmpty()) 1 else 0
        targetList.add(insertIdx, newItem)
    }

    private fun findTemplateIdField(templateCls: Class<*>): Field? {
        var cur: Class<*>? = templateCls
        while (cur != null && cur != Any::class.java) {
            cur.declaredFields.firstOrNull {
                !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType && it.name == "d"
            }?.let { return it.apply { isAccessible = true } }
            cur = cur.superclass
        }
        return null
    }

    private fun resolveLeica11DrawableId(fallbackLeica1Id: Int): Int {
        val app = runCatching {
            val atCls = Class.forName("android.app.ActivityThread")
            atCls.getDeclaredMethod("currentApplication").apply { isAccessible = true }.invoke(null) as? Application
        }.getOrNull() ?: return fallbackLeica1Id

        val res = app.resources
        if (fallbackLeica1Id != 0) {
            val entryName = runCatching { res.getResourceEntryName(fallbackLeica1Id) }.getOrNull()
            if (!entryName.isNullOrEmpty() && entryName.endsWith("_1")) {
                val candidateName = entryName.removeSuffix("_1") + "_11"
                val id = res.getIdentifier(candidateName, "drawable", TARGET_PKG)
                if (id != 0) return id
            }
        }
        runCatching {
            if (res.getResourceTypeName(FASTPATH_LEICA11_DRAWABLE_ID) == "drawable") {
                val name = res.getResourceEntryName(FASTPATH_LEICA11_DRAWABLE_ID).lowercase()
                if (name.contains("leica") || name.contains("watermark") || name.contains("11")) {
                    return FASTPATH_LEICA11_DRAWABLE_ID
                }
            }
        }
        return fallbackLeica1Id
    }

    private fun restoreBaseScaleIfTracked(obj: Any, scaleField: Field?) {
        if (scaleField == null) return
        val base = baseModelScaleMap[obj] ?: return
        runCatching {
            val cur = scaleField.getFloat(obj)
            if (abs(cur - base) > 1e-4f) {
                scaleField.setFloat(obj, base)
            }
        }
    }

    private fun extractSpoofedWaterName(auxObj: Any?, fields: AuxFields): String? {
        if (auxObj == null) return null
        val buildDevice = runCatching { fields.buildDevice.get(auxObj) as? String }.getOrNull().orEmpty()
        val waterLogo = runCatching { fields.waterLogo.get(auxObj) as? String }.getOrNull() ?: return null
        val waterName = runCatching { fields.waterName.get(auxObj) as? String }.getOrNull()?.trim().orEmpty()
        val version = runCatching { fields.version.getInt(auxObj) }.getOrDefault(-1)
        if (buildDevice.isEmpty() || version == -1) return null
        if (waterLogo.isNotEmpty() || waterName.isEmpty()) return null
        return waterName
    }

    private fun resolveTargets(
        apkPath: String,
        identity: ApkIdentity,
        cl: ClassLoader,
        cachePrefs: SharedPreferences?
    ): ResolvedMediaEditorTargets {
        // Tier 1: Fingerprint-validated RemotePreferences cache
        if (cachePrefs != null && identity.fingerprint.isNotEmpty()) {
            val cachedFp = runCatching { cachePrefs.getString(K_FP, null) }.getOrNull()
            if (cachedFp == identity.fingerprint) {
                loadFromCache(cachePrefs, cl)?.let { return it }
            }
        }

        // Tier 2: Strict verified reflection fast-path
        val fastCore = tryFastPathCore(cl)
        val fastUnlock = tryFastPathUnlock(cl)
        if (fastCore != null && fastUnlock != null) {
            val resolved = ResolvedMediaEditorTargets(fastCore, fastUnlock)
            saveToCache(cachePrefs, identity, resolved)
            return resolved
        }

        // Tier 3: DexKit dynamic fallback
        val scanned = scanWithDexKit(apkPath, cl, fastCore, fastUnlock)
        val finalResolved = ResolvedMediaEditorTargets(
            core = fastCore ?: scanned.core,
            unlock = fastUnlock ?: scanned.unlock
        )
        if (finalResolved.core != null || finalResolved.unlock?.hasAnyHook() == true) {
            saveToCache(cachePrefs, identity, finalResolved)
        }
        return finalResolved
    }

    private fun loadFromCache(
        prefs: SharedPreferences,
        cl: ClassLoader
    ): ResolvedMediaEditorTargets? {
        val core = loadCoreFromCache(prefs, cl)
        val unlock = loadUnlockFromCache(prefs, cl)
        if (core == null && (unlock == null || !unlock.hasAnyHook())) return null
        return ResolvedMediaEditorTargets(core, unlock)
    }

    private fun loadCoreFromCache(
        prefs: SharedPreferences,
        cl: ClassLoader
    ): CoreTargets? {
        return runCatching {
            val auxClsName = prefs.getString(K_AUX_CLS, null)?.takeIf { it.isNotEmpty() } ?: return null
            val auxVerifyName = prefs.getString(K_AUX_VERIFY, null)?.takeIf { it.isNotEmpty() } ?: return null
            val exifUtilsClsName = prefs.getString(K_EXIF_UTILS_CLS, null)?.takeIf { it.isNotEmpty() } ?: return null
            val logoMthName = prefs.getString(K_LOGO_MTH, null)?.takeIf { it.isNotEmpty() } ?: return null
            val nameMthName = prefs.getString(K_NAME_MTH, null)?.takeIf { it.isNotEmpty() } ?: return null
            val fullMthName = prefs.getString(K_FULL_MTH, null)?.takeIf { it.isNotEmpty() } ?: return null

            val auxCls = cl.loadClass(auxClsName)
            val auxFields = resolveAuxFields(auxCls, requireAnnotations = false) ?: return null
            val auxVerifyMethod = auxCls.declaredMethods.firstOrNull { m ->
                m.name == auxVerifyName &&
                    !Modifier.isStatic(m.modifiers) &&
                    m.parameterTypes.isEmpty() &&
                    m.returnType == Boolean::class.javaPrimitiveType
            }?.apply { isAccessible = true } ?: return null

            val exifUtilsCls = cl.loadClass(exifUtilsClsName)
            val logoMethod = findThreeArgExifMethod(exifUtilsCls, auxCls, logoMthName) ?: return null
            val nameMethod = findThreeArgExifMethod(exifUtilsCls, auxCls, nameMthName) ?: return null
            val fullMethod = findThreeArgExifMethod(exifUtilsCls, auxCls, fullMthName) ?: return null

            val wmModelClsName = prefs.getString(K_WM_MODEL_CLS, null)?.takeIf { it.isNotEmpty() }
            val wmModelUpdName = prefs.getString(K_WM_MODEL_UPD, null)?.takeIf { it.isNotEmpty() }
            val wmScaleFldName = prefs.getString(K_WM_SCALE_FLD, null)?.takeIf { it.isNotEmpty() }
            val wmTextFldName = prefs.getString(K_WM_TEXT_FLD, null)?.takeIf { it.isNotEmpty() }

            val wmModelCls = wmModelClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmModelUpdateMethod = if (wmModelCls != null && wmModelUpdName != null) {
                runCatching {
                    wmModelCls.getDeclaredMethod(
                        wmModelUpdName,
                        String::class.java,
                        String::class.java,
                        Boolean::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType
                    ).takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val wmTextBaseCls = wmModelCls?.superclass?.takeIf { it != Any::class.java }
            val wmScaleField = if (wmTextBaseCls != null && wmScaleFldName != null) {
                runCatching {
                    wmTextBaseCls.getDeclaredField(wmScaleFldName)
                        .takeIf { !Modifier.isStatic(it.modifiers) && it.type == Float::class.javaPrimitiveType }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                resolveWmTextScaleField(wmTextBaseCls, wmModelCls)
            }

            val wmTextField = if (wmTextBaseCls != null && wmTextFldName != null) {
                runCatching {
                    wmTextBaseCls.getDeclaredField(wmTextFldName)
                        .takeIf { !Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                resolveWmTextField(wmTextBaseCls)
            }

            CoreTargets(
                auxCls = auxCls,
                auxFields = auxFields,
                auxVerifyMethod = auxVerifyMethod,
                exifUtilsCls = exifUtilsCls,
                getDeviceLogoMethod = logoMethod,
                getDeviceNameMethod = nameMethod,
                getFullDeviceNameMethod = fullMethod,
                wmModelCls = wmModelCls,
                wmModelUpdateMethod = wmModelUpdateMethod,
                wmTextField = wmTextField,
                wmScaleField = wmScaleField
            )
        }.getOrNull()
    }

    private fun loadUnlockFromCache(
        prefs: SharedPreferences,
        cl: ClassLoader
    ): UnlockTargets? {
        return runCatching {
            val cloudFilterClsName = prefs.getString(K_CLOUD_FILTER_CLS, null)?.takeIf { it.isNotEmpty() }
            val cloudFilterMthName = prefs.getString(K_CLOUD_FILTER_MTH, null)?.takeIf { it.isNotEmpty() }
            val cloudItemIdFldName = prefs.getString(K_CLOUD_ITEM_ID_FLD, null)?.takeIf { it.isNotEmpty() }
            val cloudDisplayAppFldName = prefs.getString(K_CLOUD_DISPLAY_APP_FLD, null)?.takeIf { it.isNotEmpty() }

            val cloudFilterMethod = if (cloudFilterClsName != null && cloudFilterMthName != null) {
                runCatching {
                    val cls = cl.loadClass(cloudFilterClsName)
                    cls.declaredMethods.firstOrNull { m ->
                        Modifier.isStatic(m.modifiers) &&
                            m.name == cloudFilterMthName &&
                            m.parameterTypes.size == 2 &&
                            m.parameterTypes[1] == List::class.java &&
                            m.returnType == m.parameterTypes[0]
                    }?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val cloudModelFields = cloudFilterMethod?.parameterTypes?.firstOrNull()?.let { cfgCls ->
                resolveCloudModelFields(cfgCls, cloudItemIdFldName, cloudDisplayAppFldName)
            }

            val localLoadClsName = prefs.getString(K_LOCAL_LOAD_CLS, null)?.takeIf { it.isNotEmpty() }
            val localLoadMthName = prefs.getString(K_LOCAL_LOAD_MTH, null)?.takeIf { it.isNotEmpty() }
            val localLoadMethod = if (localLoadClsName != null && localLoadMthName != null) {
                runCatching {
                    val cls = cl.loadClass(localLoadClsName)
                    cls.declaredMethods.firstOrNull { m ->
                        !Modifier.isStatic(m.modifiers) &&
                            m.name == localLoadMthName &&
                            m.parameterTypes.size == 2 &&
                            LinkedHashMap::class.java.isAssignableFrom(m.returnType)
                    }?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val leica11Cls = prefs.getString(K_LEICA11_CLS, null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }

            val ntCls = prefs.getString(K_NT_CLS, null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val ntLeicaMethod = prefs.getString(K_NT_LEICA_MTH, null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { name -> findStaticZeroArgBoolMethod(ntCls, name) }
            val ntTrueFlagMethods = prefs.getString(K_NT_TRUE_MTHS, null)
                ?.split(",")
                ?.mapNotNull { it.trim().takeIf { n -> n.isNotEmpty() }?.let { n -> findStaticZeroArgBoolMethod(ntCls, n) } }
                .orEmpty()

            val rtCls = prefs.getString(K_RT_CLS, null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val rtFalseFlagMethod = prefs.getString(K_RT_FALSE_MTH, null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { name -> findStaticZeroArgBoolMethod(rtCls, name) }
            val rtTrueFlagMethods = prefs.getString(K_RT_TRUE_MTHS, null)
                ?.split(",")
                ?.mapNotNull { it.trim().takeIf { n -> n.isNotEmpty() }?.let { n -> findStaticZeroArgBoolMethod(rtCls, n) } }
                .orEmpty()

            val cloudMakerClsName = prefs.getString(K_CLOUD_MAKER_CLS, null)?.takeIf { it.isNotEmpty() }
            val cloudMakerInitMthName = prefs.getString(K_CLOUD_MAKER_INIT_MTH, null)?.takeIf { it.isNotEmpty() }
            val cloudMakerInitMethod = if (cloudMakerClsName != null && cloudMakerInitMthName != null) {
                runCatching {
                    val cls = cl.loadClass(cloudMakerClsName)
                    cls.getDeclaredMethod(cloudMakerInitMthName, Boolean::class.javaPrimitiveType)
                        .takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Boolean::class.javaPrimitiveType }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val wmMgrClsName = prefs.getString(K_WM_MGR_CLS, null)?.takeIf { it.isNotEmpty() }
            val wmMgrFilterMthName = prefs.getString(K_WM_MGR_FILTER_MTH, null)?.takeIf { it.isNotEmpty() }
            val wmManagerFilterMethod = if (wmMgrClsName != null && wmMgrFilterMthName != null) {
                runCatching {
                    val cls = cl.loadClass(wmMgrClsName)
                    cls.getDeclaredMethod(wmMgrFilterMthName, Boolean::class.javaPrimitiveType)
                        .takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val verifyClsName = prefs.getString(K_VERIFY_CLS, null)?.takeIf { it.isNotEmpty() }
            val verifyMthName = prefs.getString(K_VERIFY_MTH, null)?.takeIf { it.isNotEmpty() }
            val verifyOkClsName = prefs.getString(K_VERIFY_OK_CLS, null)?.takeIf { it.isNotEmpty() }
            val verifyOkFldName = prefs.getString(K_VERIFY_OK_FLD, null)?.takeIf { it.isNotEmpty() }

            val verifySupportMethod = if (verifyClsName != null && verifyMthName != null) {
                runCatching {
                    val cls = cl.loadClass(verifyClsName)
                    cls.declaredMethods.firstOrNull { m ->
                        Modifier.isStatic(m.modifiers) &&
                            m.name == verifyMthName &&
                            m.parameterTypes.size == 4 &&
                            m.parameterTypes[1] == String::class.java
                    }?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            val verifyOkCls = verifyOkClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val verifyOkField = if (verifyOkCls != null && verifyOkFldName != null) {
                runCatching {
                    verifyOkCls.getDeclaredField(verifyOkFldName)
                        .takeIf { Modifier.isStatic(it.modifiers) && it.type == verifyOkCls }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }
            val verifyOkInstance = verifyOkField?.let { runCatching { it.get(null) }.getOrNull() }

            UnlockTargets(
                cloudFilterMethod = cloudFilterMethod,
                cloudCfgGroupListField = cloudModelFields?.groupListField,
                cloudGroupWmListField = cloudModelFields?.wmListField,
                cloudItemIdField = cloudModelFields?.itemIdField,
                cloudItemDisplayAppField = cloudModelFields?.displayAppField,
                localLoadMethod = localLoadMethod,
                leica11TemplateCls = leica11Cls,
                ntLeicaMethod = ntLeicaMethod,
                ntTrueFlagMethods = ntTrueFlagMethods,
                rtFalseFlagMethod = rtFalseFlagMethod,
                rtTrueFlagMethods = rtTrueFlagMethods,
                cloudMakerInitMethod = cloudMakerInitMethod,
                wmManagerFilterMethod = wmManagerFilterMethod,
                verifySupportMethod = verifySupportMethod,
                verifySuccessCls = verifyOkCls,
                verifySuccessField = verifyOkField,
                verifySuccessInstance = verifyOkInstance
            ).takeIf { it.hasAnyHook() }
        }.getOrNull()
    }

    private fun tryFastPathCore(cl: ClassLoader): CoreTargets? {
        return runCatching {
            val auxCls = cl.loadClass("q80.h")
            val auxFields = resolveAuxFields(auxCls, requireAnnotations = true) ?: return null
            if (auxFields.buildDevice.name != "a" ||
                auxFields.waterLogo.name != "c" ||
                auxFields.waterName.name != "d" ||
                auxFields.version.name != "h"
            ) {
                return null
            }

            val auxVerifyCandidates = auxCls.declaredMethods.filter { m ->
                !Modifier.isStatic(m.modifiers) &&
                    !m.isSynthetic &&
                    !m.isBridge &&
                    m.parameterTypes.isEmpty() &&
                    m.returnType == Boolean::class.javaPrimitiveType &&
                    m.name != "equals" && m.name != "hashCode" && m.name != "toString"
            }
            val auxVerifyMethod = auxVerifyCandidates.singleOrNull { it.name == "h" }
                ?.apply { isAccessible = true }
                ?: return null

            val exifCls = cl.loadClass("pc.b")
            val hasExifStringGetter = exifCls.declaredMethods.any { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.name == "f" &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == String::class.java &&
                    m.returnType == String::class.java
            }
            if (!hasExifStringGetter) return null

            val exifUtilsCls = cl.loadClass("q80.j")
            val hasCheckInfo = exifUtilsCls.declaredMethods.any { m ->
                Modifier.isStatic(m.modifiers) &&
                    m.name == "a" &&
                    m.parameterTypes.size == 2 &&
                    m.parameterTypes[0] == exifCls &&
                    m.returnType == Boolean::class.javaPrimitiveType
            }
            if (!hasCheckInfo) return null

            val threeArgMethods = exifUtilsCls.declaredMethods.filter { m ->
                Modifier.isStatic(m.modifiers) &&
                    !m.isSynthetic &&
                    !m.isBridge &&
                    m.returnType == String::class.java &&
                    m.parameterTypes.size == 3 &&
                    m.parameterTypes[0] == exifCls &&
                    m.parameterTypes[1] == auxCls &&
                    m.parameterTypes[2] == Boolean::class.javaPrimitiveType
            }
            if (threeArgMethods.size != 3) return null
            val byName = threeArgMethods.associateBy { it.name }
            val logoMethod = byName["e"]?.apply { isAccessible = true } ?: return null
            val fullMethod = byName["l"]?.apply { isAccessible = true } ?: return null
            val nameMethod = byName["o"]?.apply { isAccessible = true } ?: return null

            val wmModelCls = cl.loadClass("um0.l")
            val wmModelUpdateMethod = wmModelCls.getDeclaredMethod(
                "o",
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            ).takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE }
                ?.apply { isAccessible = true }
                ?: return null

            val wmTextBaseCls = wmModelCls.superclass?.takeIf { it.name == "um0.n" } ?: return null
            val wmTextField = wmTextBaseCls.getDeclaredField("p")
                .takeIf { !Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                ?.apply { isAccessible = true }
                ?: return null
            val wmScaleField = wmTextBaseCls.getDeclaredField("r")
                .takeIf { !Modifier.isStatic(it.modifiers) && it.type == Float::class.javaPrimitiveType }
                ?.apply { isAccessible = true }
                ?: return null

            CoreTargets(
                auxCls = auxCls,
                auxFields = auxFields,
                auxVerifyMethod = auxVerifyMethod,
                exifUtilsCls = exifUtilsCls,
                getDeviceLogoMethod = logoMethod,
                getDeviceNameMethod = nameMethod,
                getFullDeviceNameMethod = fullMethod,
                wmModelCls = wmModelCls,
                wmModelUpdateMethod = wmModelUpdateMethod,
                wmTextField = wmTextField,
                wmScaleField = wmScaleField
            )
        }.getOrNull()
    }

    private fun tryFastPathUnlock(cl: ClassLoader): UnlockTargets? {
        return runCatching {
            val cloudCfgCls = cl.loadClass("e70.c")
            val repoCls = cl.loadClass("y60.s0")
            val cloudFilterMethod = repoCls.getDeclaredMethod("a", cloudCfgCls, List::class.java)
                .takeIf { Modifier.isStatic(it.modifiers) && it.returnType == cloudCfgCls }
                ?.apply { isAccessible = true }
                ?: return null

            val cloudModelFields = resolveCloudModelFields(cloudCfgCls, "a", "s") ?: return null
            if (cloudModelFields.itemIdField == null || cloudModelFields.displayAppField == null) return null

            val exifCls = cl.loadClass("pc.b")
            val photoInfoCls = cl.loadClass("q80.g")
            val localMgrCls = cl.loadClass("y60.l")
            val localLoadMethod = localMgrCls.getDeclaredMethod("d", exifCls, photoInfoCls)
                .takeIf { !Modifier.isStatic(it.modifiers) && LinkedHashMap::class.java.isAssignableFrom(it.returnType) }
                ?.apply { isAccessible = true }
                ?: return null

            val leica11Cls = cl.loadClass("r70.h")
                .takeIf { runCatching { it.getDeclaredConstructor() }.isSuccess }
                ?: return null

            val ntCls = cl.loadClass("nt.b")
            val ntLeicaMethod = findStaticZeroArgBoolMethod(ntCls, "b") ?: return null
            val ntG = findStaticZeroArgBoolMethod(ntCls, "g") ?: return null
            val ntH = findStaticZeroArgBoolMethod(ntCls, "h") ?: return null
            val ntI = findStaticZeroArgBoolMethod(ntCls, "i") ?: return null

            val rtCls = cl.loadClass("rt.a")
            val rtB = findStaticZeroArgBoolMethod(rtCls, "b") ?: return null
            val rtH = findStaticZeroArgBoolMethod(rtCls, "h") ?: return null
            val rtI = findStaticZeroArgBoolMethod(rtCls, "i") ?: return null

            val cloudMakerCls = cl.loadClass("com.miui.mediaeditor.photo.watermask.CloudWatermarkMaker")
            val cloudMakerInitMethod = cloudMakerCls.getDeclaredMethod("l", Boolean::class.javaPrimitiveType)
                .takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Boolean::class.javaPrimitiveType }
                ?.apply { isAccessible = true }
                ?: return null

            val wmMgrCls = cl.loadClass("ml0.n0")
            val wmManagerFilterMethod = wmMgrCls.getDeclaredMethod("b", Boolean::class.javaPrimitiveType)
                .takeIf { !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE }
                ?.apply { isAccessible = true }
                ?: return null

            val verifyCls = cl.loadClass("y60.x0")
            val tplCls = cl.loadClass("k70.c")
            val auxCls = cl.loadClass("q80.h")
            val verifyResultCls = cl.loadClass("g70.a")
            val verifySupportMethod = verifyCls.getDeclaredMethod("a", tplCls, String::class.java, exifCls, auxCls)
                .takeIf { Modifier.isStatic(it.modifiers) && it.returnType == verifyResultCls }
                ?.apply { isAccessible = true }
                ?: return null

            val verifyOkCls = cl.loadClass("g70.a\$a")
            val verifyOkField = verifyOkCls.getDeclaredField("a")
                .takeIf { Modifier.isStatic(it.modifiers) && it.type == verifyOkCls }
                ?.apply { isAccessible = true }
                ?: return null
            val verifyOkInstance = verifyOkField.get(null) ?: return null

            UnlockTargets(
                cloudFilterMethod = cloudFilterMethod,
                cloudCfgGroupListField = cloudModelFields.groupListField,
                cloudGroupWmListField = cloudModelFields.wmListField,
                cloudItemIdField = cloudModelFields.itemIdField,
                cloudItemDisplayAppField = cloudModelFields.displayAppField,
                localLoadMethod = localLoadMethod,
                leica11TemplateCls = leica11Cls,
                ntLeicaMethod = ntLeicaMethod,
                ntTrueFlagMethods = listOf(ntG, ntH, ntI),
                rtFalseFlagMethod = rtB,
                rtTrueFlagMethods = listOf(rtH, rtI),
                cloudMakerInitMethod = cloudMakerInitMethod,
                wmManagerFilterMethod = wmManagerFilterMethod,
                verifySupportMethod = verifySupportMethod,
                verifySuccessCls = verifyOkCls,
                verifySuccessField = verifyOkField,
                verifySuccessInstance = verifyOkInstance
            )
        }.getOrNull()
    }

    private fun scanWithDexKit(
        apkPath: String,
        cl: ClassLoader,
        existingCore: CoreTargets?,
        existingUnlock: UnlockTargets?
    ): ResolvedMediaEditorTargets {
        return runCatching {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
                val core = existingCore ?: runCatching { scanCoreWithDexKit(bridge, cl) }.getOrNull()
                val unlock = existingUnlock ?: runCatching { scanUnlockWithDexKit(bridge, cl) }.getOrNull()
                ResolvedMediaEditorTargets(core, unlock)
            }
        }.onFailure {
            Log.e(TAG, "MediaEditor DexKit scan failed", it)
        }.getOrElse {
            ResolvedMediaEditorTargets(existingCore, existingUnlock)
        }
    }

    private fun scanCoreWithDexKit(bridge: DexKitBridge, cl: ClassLoader): CoreTargets? {
        // 1. WatermarkAuxiliaryData (Lq80/h;) & verify method (h()Z)
        val auxToString = bridge.findMethod {
            matcher {
                usingStrings("WatermarkAuxiliaryData(deviceName=")
                paramCount = 0
                returnType = "java.lang.String"
            }
        }.firstOrNull() ?: return null

        val auxClsName = auxToString.declaredClassName
        val auxCls = cl.loadClass(auxClsName)
        val auxFields = resolveAuxFields(auxCls, requireAnnotations = false) ?: return null

        val auxVerifyMethod = auxCls.declaredMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) &&
                !Modifier.isNative(m.modifiers) &&
                !m.isSynthetic &&
                !m.isBridge &&
                m.parameterTypes.isEmpty() &&
                m.returnType == Boolean::class.javaPrimitiveType &&
                m.name != "equals" && m.name != "hashCode" && m.name != "toString"
        }.let { list ->
            list.singleOrNull() ?: list.firstOrNull { it.name == "h" }
        }?.apply { isAccessible = true } ?: return null

        // 2. WatermarkExifUtils (Lq80/j;) & exifCls (Lpc/b;)
        val checkInfo = bridge.findMethod {
            matcher {
                usingStrings("check info, product = ")
                paramCount = 2
                returnType = "boolean"
            }
        }.firstOrNull() ?: return null

        val exifUtilsClsName = checkInfo.declaredClassName
        val checkInfoMethod = runCatching { checkInfo.getMethodInstance(cl) }.getOrNull() ?: return null
        val exifCls = checkInfoMethod.parameterTypes.firstOrNull() ?: return null
        val exifClsName = exifCls.name
        val exifUtilsCls = checkInfoMethod.declaringClass

        val allThreeArgMethods = bridge.findMethod {
            matcher {
                declaredClass = exifUtilsClsName
                paramTypes(exifClsName, auxClsName, "boolean")
                returnType = "java.lang.String"
            }
        }.mapNotNull { md ->
            runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
        }.filter { Modifier.isStatic(it.modifiers) }
        if (allThreeArgMethods.size < 3) return null

        val fullMethod = bridge.findMethod {
            matcher {
                declaredClass = exifUtilsClsName
                paramTypes(exifClsName, auxClsName, "boolean")
                returnType = "java.lang.String"
                addInvoke {
                    declaredClass = "java.lang.String"
                    name = "format"
                }
            }
        }.mapNotNull { md ->
            runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
        }.firstOrNull { Modifier.isStatic(it.modifiers) } ?: return null

        val nameMethod = bridge.findMethod {
            matcher {
                declaredClass = exifUtilsClsName
                paramTypes(exifClsName, auxClsName, "boolean")
                returnType = "java.lang.String"
                addInvoke {
                    declaredClass = "java.lang.String"
                    name = "hashCode"
                }
            }
        }.mapNotNull { md ->
            runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
        }.firstOrNull { Modifier.isStatic(it.modifiers) && it.name != fullMethod.name } ?: return null

        val logoMethod = allThreeArgMethods.singleOrNull {
            it.name != fullMethod.name && it.name != nameMethod.name
        } ?: return null

        // 3. Optional WmModelView.updateModelString (Lum0/l;->o(String, String, Z, Z)V)
        val wmModelUpdData = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings("updateModelString: ")
                    paramTypes("java.lang.String", "java.lang.String", "boolean", "boolean")
                    returnType = "void"
                }
            }.firstOrNull()
        }.getOrNull()

        val wmModelCls = wmModelUpdData?.declaredClassName?.let {
            runCatching { cl.loadClass(it) }.getOrNull()
        }
        val wmModelUpdateMethod = wmModelUpdData?.let {
            runCatching { it.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
        }
        val wmTextBaseCls = wmModelCls?.superclass?.takeIf { it != Any::class.java }
        val wmTextField = resolveWmTextField(wmTextBaseCls)
        val wmScaleField = resolveWmTextScaleField(wmTextBaseCls, wmModelCls)

        return CoreTargets(
            auxCls = auxCls,
            auxFields = auxFields,
            auxVerifyMethod = auxVerifyMethod,
            exifUtilsCls = exifUtilsCls,
            getDeviceLogoMethod = logoMethod,
            getDeviceNameMethod = nameMethod,
            getFullDeviceNameMethod = fullMethod,
            wmModelCls = wmModelCls,
            wmModelUpdateMethod = wmModelUpdateMethod,
            wmTextField = wmTextField,
            wmScaleField = wmScaleField
        )
    }

    private fun scanUnlockWithDexKit(bridge: DexKitBridge, cl: ClassLoader): UnlockTargets? {
        // U1: Cloud watermark filter (Ly60/s0;->a(Le70/c;Ljava/util/List;)Le70/c;)
        val cloudFilterData = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings("get time form network done, result = ")
                    paramCount = 2
                }
            }.firstOrNull()
        }.getOrNull()
        val cloudFilterMethod = cloudFilterData?.let { md ->
            runCatching {
                md.getMethodInstance(cl)
                    .takeIf {
                        Modifier.isStatic(it.modifiers) &&
                            it.parameterTypes.size == 2 &&
                            it.parameterTypes[1] == List::class.java &&
                            it.returnType == it.parameterTypes[0]
                    }
                    ?.apply { isAccessible = true }
            }.getOrNull()
        }

        val cloudCfgCls = cloudFilterMethod?.parameterTypes?.firstOrNull()
        val baseModelFields = cloudCfgCls?.let { resolveCloudModelFields(it, null, null) }
        val cloudItemClsName = baseModelFields?.itemCls?.name
        val dexKitItemIdFldName = if (cloudFilterData != null && cloudItemClsName != null) {
            runCatching {
                cloudFilterData.usingFields.firstOrNull { uf ->
                    uf.field.declaredClassName == cloudItemClsName &&
                        uf.field.typeName == "java.lang.String"
                }?.field?.name
            }.getOrNull()
        } else {
            null
        }
        val resolvedCloudModelFields = cloudCfgCls?.let {
            resolveCloudModelFields(it, dexKitItemIdFldName ?: "a", null)
        }

        // U4: CloudWatermarkMaker.init (CloudWatermarkMaker;->l(Z)Z)
        val cloudMakerInitData = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings("initialize watermark manager start, force initialize = ")
                    paramTypes("boolean")
                    returnType = "boolean"
                }
            }.firstOrNull()
        }.getOrNull()
        val cloudMakerInitMethod = cloudMakerInitData?.let { md ->
            runCatching {
                md.getMethodInstance(cl)
                    .takeIf { !Modifier.isStatic(it.modifiers) }
                    ?.apply { isAccessible = true }
            }.getOrNull()
        }

        // U2: Local watermark map builder (Ly60/l;->d(Lpc/b;Lq80/g;)LinkedHashMap)
        val localLoadData = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings(
                        "obtain camera watermark failed, watermark id[",
                        "obtain standard watermark failed, render bitmap is null"
                    )
                    paramCount = 2
                    returnType = "java.util.LinkedHashMap"
                }
            }.firstOrNull()
        }.getOrNull()
        val localLoadMethod = localLoadData?.let { md ->
            runCatching {
                md.getMethodInstance(cl)
                    .takeIf { !Modifier.isStatic(it.modifiers) }
                    ?.apply { isAccessible = true }
            }.getOrNull()
        }

        // U3a: Leica 11 (xuanyuan) template class (Lr70/h;)
        val leica11Cls = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings("leica_11")
                    name = "<init>"
                    paramCount = 0
                }
            }.firstOrNull()?.declaredClassName?.let { cl.loadClass(it) }
        }.getOrNull()

        // U3b: Scoped device capability flags (Lnt/b; & Lrt/a;)
        var ntLeicaMethod: Method? = null
        val ntTrueFlagMethods = ArrayList<Method>()
        var rtFalseFlagMethod: Method? = null
        val rtTrueFlagMethods = ArrayList<Method>()

        if (cloudMakerInitData != null) {
            val makerClsName = cloudMakerInitData.declaredClassName
            val leicaInvoke = runCatching {
                cloudMakerInitData.invokes.firstOrNull { inv ->
                    inv.paramCount == 0 &&
                        inv.returnTypeName == "boolean" &&
                        inv.declaredClassName != makerClsName &&
                        !inv.declaredClassName.startsWith("java.") &&
                        !inv.declaredClassName.startsWith("android.") &&
                        !inv.declaredClassName.startsWith("kotlin.")
                }
            }.getOrNull()

            ntLeicaMethod = leicaInvoke?.let { md ->
                runCatching {
                    md.getMethodInstance(cl)
                        .takeIf { Modifier.isStatic(it.modifiers) }
                        ?.apply { isAccessible = true }
                }.getOrNull()
            }

            if (ntLeicaMethod != null && localLoadData != null) {
                val ntClsName = ntLeicaMethod.declaringClass.name
                val localZeroArgBoolInvokes = runCatching {
                    localLoadData.invokes.filter { inv ->
                        inv.paramCount == 0 &&
                            inv.returnTypeName == "boolean" &&
                            !inv.declaredClassName.startsWith("java.") &&
                            !inv.declaredClassName.startsWith("android.") &&
                            !inv.declaredClassName.startsWith("kotlin.") &&
                            inv.declaredClassName != localLoadData.declaredClassName
                    }
                }.getOrNull().orEmpty()

                val ntStaticInvokes = localZeroArgBoolInvokes
                    .filter { it.declaredClassName == ntClsName }
                    .distinctBy { it.name }
                val rtCandidateClasses = localZeroArgBoolInvokes
                    .filter { inv ->
                        inv.declaredClassName != ntClsName &&
                            runCatching {
                                Modifier.isStatic(inv.getMethodInstance(cl).modifiers)
                            }.getOrDefault(false)
                    }
                    .groupBy { it.declaredClassName }
                val rtClsEntry = rtCandidateClasses.maxByOrNull { it.value.size }
                val rtClsName = rtClsEntry?.key

                if (rtClsEntry != null && rtClsName != null) {
                    val rtMethods = rtClsEntry.value.distinctBy { it.name }
                    for (md in rtMethods) {
                        val rtFieldCount = runCatching {
                            md.usingFields.count { it.field.declaredClassName == rtClsName }
                        }.getOrDefault(0)
                        val m = runCatching {
                            md.getMethodInstance(cl)
                                .takeIf { Modifier.isStatic(it.modifiers) }
                                ?.apply { isAccessible = true }
                        }.getOrNull() ?: continue
                        if (rtFieldCount >= 2) {
                            rtFalseFlagMethod = m
                        } else {
                            rtTrueFlagMethods.add(m)
                        }
                    }
                }

                for (md in ntStaticInvokes) {
                    if (md.name == ntLeicaMethod.name) continue
                    val m = runCatching {
                        md.getMethodInstance(cl)
                            .takeIf { Modifier.isStatic(it.modifiers) }
                            ?.apply { isAccessible = true }
                    }.getOrNull() ?: continue

                    val callsLeica = runCatching {
                        md.invokes.any { it.declaredClassName == ntClsName && it.name == ntLeicaMethod.name }
                    }.getOrDefault(false)
                    val readsBuild = runCatching {
                        md.usingFields.any { it.field.declaredClassName == "android.os.Build" }
                    }.getOrDefault(false)
                    val readsRt = rtClsName != null && runCatching {
                        md.usingFields.any { it.field.declaredClassName == rtClsName }
                    }.getOrDefault(false)

                    // Select i() [Xiaomi -> callsLeica], g() [Victoria -> !readsBuild], h() [Disney 3 -> readsRt]
                    // Explicitly exclude c() [POCO] and e() [Redmi] which read Build directly without calling leica
                    if (callsLeica || !readsBuild || readsRt) {
                        ntTrueFlagMethods.add(m)
                    }
                }
            }
        }

        // U5: PhotoWmManager.filterData (Lml0/n0;->b(Z)V)
        val wmMgrFilterData = runCatching {
            bridge.findMethod {
                matcher {
                    usingStrings("filterData: E ", "filterByDevice: currentDeviceName = ")
                    paramTypes("boolean")
                    returnType = "void"
                }
            }.firstOrNull()
        }.getOrNull()
        val wmManagerFilterMethod = wmMgrFilterData?.let { md ->
            runCatching {
                md.getMethodInstance(cl)
                    .takeIf { !Modifier.isStatic(it.modifiers) }
                    ?.apply { isAccessible = true }
            }.getOrNull()
        }

        // U6: PhotoWatermarkTemplateUtils.verifySupport (Ly60/x0;->a(...)Lg70/a;)
        var verifySupportMethod: Method? = null
        var verifyOkCls: Class<*>? = null
        var verifyOkField: Field? = null
        var verifyOkInstance: Any? = null

        runCatching {
            val unsupportToString = bridge.findMethod {
                matcher {
                    usingStrings("UnSupport(messageId=")
                    paramCount = 0
                    returnType = "java.lang.String"
                }
            }.firstOrNull()
            val unsupportCls = unsupportToString?.declaredClassName?.let { cl.loadClass(it) }
            val verifyBaseCls = unsupportCls?.superclass?.takeIf { it != Any::class.java }

            val helperAnchor = bridge.findMethod {
                matcher {
                    usingStrings("find pendant watermark failed, type[")
                }
            }.firstOrNull()
            val verifyHelperCls = helperAnchor?.declaredClassName?.let { cl.loadClass(it) }

            if (verifyBaseCls != null && verifyHelperCls != null) {
                verifySupportMethod = verifyHelperCls.declaredMethods.firstOrNull { m ->
                    Modifier.isStatic(m.modifiers) &&
                        !m.isSynthetic &&
                        !m.isBridge &&
                        m.parameterTypes.size == 4 &&
                        m.parameterTypes[1] == String::class.java &&
                        m.returnType == verifyBaseCls
                }?.apply { isAccessible = true }

                val okSubCls = verifyBaseCls.declaredClasses.firstOrNull { sub ->
                    sub != unsupportCls && verifyBaseCls.isAssignableFrom(sub)
                }
                val okField = okSubCls?.declaredFields?.firstOrNull { f ->
                    Modifier.isStatic(f.modifiers) && f.type == okSubCls
                }?.apply { isAccessible = true }
                val okInst = okField?.get(null)
                if (okSubCls != null && okField != null && okInst != null) {
                    verifyOkCls = okSubCls
                    verifyOkField = okField
                    verifyOkInstance = okInst
                }
            }
        }

        val unlock = UnlockTargets(
            cloudFilterMethod = cloudFilterMethod,
            cloudCfgGroupListField = resolvedCloudModelFields?.groupListField,
            cloudGroupWmListField = resolvedCloudModelFields?.wmListField,
            cloudItemIdField = resolvedCloudModelFields?.itemIdField,
            cloudItemDisplayAppField = resolvedCloudModelFields?.displayAppField,
            localLoadMethod = localLoadMethod,
            leica11TemplateCls = leica11Cls,
            ntLeicaMethod = ntLeicaMethod,
            ntTrueFlagMethods = ntTrueFlagMethods,
            rtFalseFlagMethod = rtFalseFlagMethod,
            rtTrueFlagMethods = rtTrueFlagMethods,
            cloudMakerInitMethod = cloudMakerInitMethod,
            wmManagerFilterMethod = wmManagerFilterMethod,
            verifySupportMethod = verifySupportMethod,
            verifySuccessCls = verifyOkCls,
            verifySuccessField = verifyOkField,
            verifySuccessInstance = verifyOkInstance
        )
        return unlock.takeIf { it.hasAnyHook() }
    }

    private data class CloudModelFields(
        val groupListField: Field,
        val wmListField: Field,
        val itemCls: Class<*>,
        val itemIdField: Field?,
        val displayAppField: Field?
    )

    private fun resolveCloudModelFields(
        cloudCfgCls: Class<*>,
        preferredItemIdFieldName: String?,
        preferredDisplayAppFieldName: String?
    ): CloudModelFields? {
        val groupListField = cloudCfgCls.declaredFields.firstOrNull {
            !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type)
        }?.apply { isAccessible = true } ?: return null

        val groupCls = extractListElementClass(groupListField) ?: return null
        val wmListField = groupCls.declaredFields.firstOrNull { f ->
            if (Modifier.isStatic(f.modifiers) || !List::class.java.isAssignableFrom(f.type)) return@firstOrNull false
            val elem = extractListElementClass(f)
            elem != null && elem != String::class.java && elem != Any::class.java
        }?.apply { isAccessible = true } ?: return null

        val itemCls = extractListElementClass(wmListField) ?: return null
        val itemIdField = preferredItemIdFieldName?.let {
            itemCls.findDeclaredFieldOfType(it, String::class.java)
        }
        val displayAppField = preferredDisplayAppFieldName?.let {
            runCatching {
                itemCls.getDeclaredField(it)
                    .takeIf { f -> !Modifier.isStatic(f.modifiers) && List::class.java.isAssignableFrom(f.type) }
                    ?.apply { isAccessible = true }
            }.getOrNull()
        }

        return CloudModelFields(
            groupListField = groupListField,
            wmListField = wmListField,
            itemCls = itemCls,
            itemIdField = itemIdField,
            displayAppField = displayAppField
        )
    }

    private fun extractListElementClass(listField: Field): Class<*>? {
        val pt = listField.genericType as? ParameterizedType ?: return null
        return pt.actualTypeArguments.firstOrNull() as? Class<*>
    }

    private fun findStaticZeroArgBoolMethod(cls: Class<*>?, name: String): Method? {
        if (cls == null) return null
        return runCatching {
            cls.getDeclaredMethod(name)
                .takeIf {
                    Modifier.isStatic(it.modifiers) &&
                        it.parameterTypes.isEmpty() &&
                        it.returnType == Boolean::class.javaPrimitiveType
                }
                ?.apply { isAccessible = true }
        }.getOrNull()
    }

    private fun saveToCache(
        cachePrefs: SharedPreferences?,
        identity: ApkIdentity,
        targets: ResolvedMediaEditorTargets
    ) {
        if (cachePrefs == null || identity.fingerprint.isEmpty()) return
        runCatching {
            val ed = cachePrefs.edit().putString(K_FP, identity.fingerprint)
            val core = targets.core
            if (core != null) {
                ed.putString(K_AUX_CLS, core.auxCls.name)
                    .putString(K_AUX_VERIFY, core.auxVerifyMethod.name)
                    .putString(K_EXIF_UTILS_CLS, core.exifUtilsCls.name)
                    .putString(K_LOGO_MTH, core.getDeviceLogoMethod.name)
                    .putString(K_NAME_MTH, core.getDeviceNameMethod.name)
                    .putString(K_FULL_MTH, core.getFullDeviceNameMethod.name)
                    .putString(K_WM_MODEL_CLS, core.wmModelCls?.name ?: "")
                    .putString(K_WM_MODEL_UPD, core.wmModelUpdateMethod?.name ?: "")
                    .putString(K_WM_SCALE_FLD, core.wmScaleField?.name ?: "")
                    .putString(K_WM_TEXT_FLD, core.wmTextField?.name ?: "")
            }
            val u = targets.unlock
            if (u != null) {
                ed.putString(K_CLOUD_FILTER_CLS, u.cloudFilterMethod?.declaringClass?.name ?: "")
                    .putString(K_CLOUD_FILTER_MTH, u.cloudFilterMethod?.name ?: "")
                    .putString(K_CLOUD_ITEM_ID_FLD, u.cloudItemIdField?.name ?: "")
                    .putString(K_CLOUD_DISPLAY_APP_FLD, u.cloudItemDisplayAppField?.name ?: "")
                    .putString(K_LOCAL_LOAD_CLS, u.localLoadMethod?.declaringClass?.name ?: "")
                    .putString(K_LOCAL_LOAD_MTH, u.localLoadMethod?.name ?: "")
                    .putString(K_LEICA11_CLS, u.leica11TemplateCls?.name ?: "")
                    .putString(K_NT_CLS, u.ntLeicaMethod?.declaringClass?.name ?: "")
                    .putString(K_NT_LEICA_MTH, u.ntLeicaMethod?.name ?: "")
                    .putString(K_NT_TRUE_MTHS, u.ntTrueFlagMethods.joinToString(",") { it.name })
                    .putString(
                        K_RT_CLS,
                        u.rtFalseFlagMethod?.declaringClass?.name
                            ?: u.rtTrueFlagMethods.firstOrNull()?.declaringClass?.name
                            ?: ""
                    )
                    .putString(K_RT_FALSE_MTH, u.rtFalseFlagMethod?.name ?: "")
                    .putString(K_RT_TRUE_MTHS, u.rtTrueFlagMethods.joinToString(",") { it.name })
                    .putString(K_CLOUD_MAKER_CLS, u.cloudMakerInitMethod?.declaringClass?.name ?: "")
                    .putString(K_CLOUD_MAKER_INIT_MTH, u.cloudMakerInitMethod?.name ?: "")
                    .putString(K_WM_MGR_CLS, u.wmManagerFilterMethod?.declaringClass?.name ?: "")
                    .putString(K_WM_MGR_FILTER_MTH, u.wmManagerFilterMethod?.name ?: "")
                    .putString(K_VERIFY_CLS, u.verifySupportMethod?.declaringClass?.name ?: "")
                    .putString(K_VERIFY_MTH, u.verifySupportMethod?.name ?: "")
                    .putString(K_VERIFY_OK_CLS, u.verifySuccessCls?.name ?: "")
                    .putString(K_VERIFY_OK_FLD, u.verifySuccessField?.name ?: "")
            }
            ed.apply()
        }
    }

    private fun findThreeArgExifMethod(
        exifUtilsCls: Class<*>,
        auxCls: Class<*>,
        methodName: String
    ): Method? {
        return exifUtilsCls.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.name == methodName &&
                m.returnType == String::class.java &&
                m.parameterTypes.size == 3 &&
                m.parameterTypes[1] == auxCls &&
                m.parameterTypes[2] == Boolean::class.javaPrimitiveType
        }?.apply { isAccessible = true }
    }

    private fun resolveAuxFields(auxCls: Class<*>, requireAnnotations: Boolean): AuxFields? {
        var buildDevice: Field? = null
        var waterLogo: Field? = null
        var waterName: Field? = null
        var version: Field? = null

        for (f in auxCls.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            val serializedName = readSerializedName(f) ?: continue
            when (serializedName) {
                "buildDevice" -> if (f.type == String::class.java) buildDevice = f
                "waterLogo" -> if (f.type == String::class.java) waterLogo = f
                "waterName" -> if (f.type == String::class.java) waterName = f
                "version" -> if (f.type == Int::class.javaPrimitiveType) version = f
            }
        }

        if (!requireAnnotations) {
            if (buildDevice == null) buildDevice = auxCls.findDeclaredFieldOfType("a", String::class.java)
            if (waterLogo == null) waterLogo = auxCls.findDeclaredFieldOfType("c", String::class.java)
            if (waterName == null) waterName = auxCls.findDeclaredFieldOfType("d", String::class.java)
            if (version == null) version = auxCls.findDeclaredFieldOfType("h", Int::class.javaPrimitiveType!!)
        }

        val bd = buildDevice?.apply { isAccessible = true } ?: return null
        val wl = waterLogo?.apply { isAccessible = true } ?: return null
        val wn = waterName?.apply { isAccessible = true } ?: return null
        val ver = version?.apply { isAccessible = true } ?: return null
        return AuxFields(bd, wl, wn, ver)
    }

    private fun readSerializedName(field: Field): String? {
        val annotations = runCatching { field.annotations }.getOrNull() ?: return null
        for (ann in annotations) {
            val annType = ann.annotationClass.java
            if (annType.simpleName == "SerializedName") {
                val value = runCatching { annType.getMethod("value").invoke(ann) as? String }.getOrNull()
                if (!value.isNullOrEmpty()) return value
            }
        }
        return null
    }

    private fun resolveWmTextField(wmTextBaseCls: Class<*>?): Field? {
        val baseCls = wmTextBaseCls ?: return null
        val stringFields = baseCls.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == String::class.java
        }.onEach { it.isAccessible = true }
        if (stringFields.isEmpty()) return null
        return stringFields.firstOrNull { it.name == "p" } ?: stringFields.singleOrNull()
    }

    private fun resolveWmTextScaleField(wmTextBaseCls: Class<*>?, wmModelCls: Class<*>?): Field? {
        val baseCls = wmTextBaseCls ?: return null
        val floatFields = baseCls.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == Float::class.javaPrimitiveType
        }.onEach { it.isAccessible = true }
        if (floatFields.isEmpty()) return null
        if (floatFields.size == 1) return floatFields[0]

        val probe = runCatching {
            wmModelCls?.getDeclaredConstructor()?.apply { isAccessible = true }?.newInstance()
        }.getOrNull() ?: runCatching {
            baseCls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        }.getOrNull()

        if (probe != null) {
            floatFields.singleOrNull { f ->
                runCatching { abs(f.getFloat(probe) - 1.0f) < 1e-4f }.getOrDefault(false)
            }?.let { return it }
        }
        return floatFields.firstOrNull { it.name == "r" } ?: floatFields.first()
    }

    private fun Class<*>.findDeclaredFieldOfType(name: String, expectedType: Class<*>): Field? {
        return runCatching {
            getDeclaredField(name)
                .takeIf { !Modifier.isStatic(it.modifiers) && it.type == expectedType }
                ?.apply { isAccessible = true }
        }.getOrNull()
    }
}
