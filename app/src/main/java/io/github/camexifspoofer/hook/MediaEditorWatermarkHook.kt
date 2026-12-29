// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.content.SharedPreferences
import android.util.Log
import io.github.camexifspoofer.model.SpoofConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

object MediaEditorWatermarkHook {

    const val TARGET_PKG = "com.miui.mediaeditor"

    private const val TAG = "CamExifSpoofer"

    private const val K_FP = "me_dex_fp_v1"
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

    private val baseModelScaleMap: MutableMap<Any, Float> =
        Collections.synchronizedMap(WeakHashMap())

    private data class AuxFields(
        val buildDevice: Field,
        val waterLogo: Field,
        val waterName: Field,
        val version: Field
    )

    private data class ResolvedMediaEditorTargets(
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

        val targets = resolveTargets(apkPath, identity, cl, cachePrefs)
        if (targets == null) {
            Log.w(TAG, "MediaEditor targets not resolved (fp=${identity.fingerprint})")
            return
        }

        val auxFields = targets.auxFields

        // Hook A: WatermarkAuxiliaryData.verify() (Lq80/h;->h()Z)
        val hookedAuxVerify = tryHook(targets.auxVerifyMethod) { chain ->
            if (readConfig().enabled && extractSpoofedWaterName(chain.thisObject, auxFields) != null) {
                return@tryHook true
            }
            chain.proceed()
        }

        // Hook B: WatermarkExifUtils.getDeviceLogo (Lq80/j;->e(Lpc/b;Lq80/h;Z)String)
        val hookedLogo = tryHook(targets.getDeviceLogoMethod) { chain ->
            if (readConfig().enabled) {
                val auxObj = chain.args.getOrNull(1)
                if (extractSpoofedWaterName(auxObj, auxFields) != null) {
                    return@tryHook ""
                }
            }
            chain.proceed()
        }

        // Hook C1: WatermarkExifUtils.getDeviceName (Lq80/j;->o(Lpc/b;Lq80/h;Z)String)
        val hookedName = tryHook(targets.getDeviceNameMethod) { chain ->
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
        val hookedFull = tryHook(targets.getFullDeviceNameMethod) { chain ->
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
        val hookedWmModel = targets.wmModelUpdateMethod?.let { updateMethod ->
            val textField = targets.wmTextField
            val scaleField = targets.wmScaleField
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

        Log.i(
            TAG,
            "MediaEditor hooks installed (fp=${identity.fingerprint}, " +
                "auxVerify=$hookedAuxVerify, logo=$hookedLogo, name=$hookedName, " +
                "full=$hookedFull, wmModel=$hookedWmModel)"
        )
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
    ): ResolvedMediaEditorTargets? {
        // Tier 1: Fingerprint-validated RemotePreferences cache
        if (cachePrefs != null && identity.fingerprint.isNotEmpty()) {
            val cachedFp = runCatching { cachePrefs.getString(K_FP, null) }.getOrNull()
            if (cachedFp == identity.fingerprint) {
                loadFromCache(cachePrefs, cl)?.let { return it }
            }
        }

        // Tier 2: Strict verified reflection fast-path
        tryFastPath(cl)?.let { resolved ->
            saveToCache(cachePrefs, identity, resolved)
            return resolved
        }

        // Tier 3: DexKit dynamic fallback
        return scanWithDexKit(apkPath, cl, cachePrefs, identity)
    }

    private fun loadFromCache(
        prefs: SharedPreferences,
        cl: ClassLoader
    ): ResolvedMediaEditorTargets? {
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

            ResolvedMediaEditorTargets(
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

    private fun tryFastPath(cl: ClassLoader): ResolvedMediaEditorTargets? {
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

            ResolvedMediaEditorTargets(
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

    private fun scanWithDexKit(
        apkPath: String,
        cl: ClassLoader,
        cachePrefs: SharedPreferences?,
        identity: ApkIdentity
    ): ResolvedMediaEditorTargets? {
        return runCatching {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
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

                val resolved = ResolvedMediaEditorTargets(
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
                saveToCache(cachePrefs, identity, resolved)
                resolved
            }
        }.onFailure {
            Log.e(TAG, "MediaEditor DexKit scan failed", it)
        }.getOrNull()
    }

    private fun saveToCache(
        cachePrefs: SharedPreferences?,
        identity: ApkIdentity,
        targets: ResolvedMediaEditorTargets
    ) {
        if (cachePrefs == null || identity.fingerprint.isEmpty()) return
        runCatching {
            cachePrefs.edit()
                .putString(K_FP, identity.fingerprint)
                .putString(K_AUX_CLS, targets.auxCls.name)
                .putString(K_AUX_VERIFY, targets.auxVerifyMethod.name)
                .putString(K_EXIF_UTILS_CLS, targets.exifUtilsCls.name)
                .putString(K_LOGO_MTH, targets.getDeviceLogoMethod.name)
                .putString(K_NAME_MTH, targets.getDeviceNameMethod.name)
                .putString(K_FULL_MTH, targets.getFullDeviceNameMethod.name)
                .putString(K_WM_MODEL_CLS, targets.wmModelCls?.name ?: "")
                .putString(K_WM_MODEL_UPD, targets.wmModelUpdateMethod?.name ?: "")
                .putString(K_WM_SCALE_FLD, targets.wmScaleField?.name ?: "")
                .putString(K_WM_TEXT_FLD, targets.wmTextField?.name ?: "")
                .apply()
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
