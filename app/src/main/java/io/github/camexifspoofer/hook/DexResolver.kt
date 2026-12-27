package io.github.camexifspoofer.hook

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Method
import java.lang.reflect.Modifier

data class ResolvedTargets(
    val exifSyncMethod: Method?,            // Lvf/b;->Z()V
    val exifWriteBytesMethod: Method?,      // Lvf/b;->f0([B)[B
    val exifSetAttrMethod: Method?,         // Lvf/b;->U(String, String)V
    val exifRemoveAttrMethod: Method?,      // Lvf/b;->N(String)V
    val exifGetAttrMethod: Method?,         // Lvf/b;->f(String)String
    val wmCls: Class<*>?,                   // Lcom/xiaomi/cam/watermark/a;
    val wmModelCls: Class<*>?,              // Lvs/m;
    val wmTextBaseCls: Class<*>?,           // Lvs/o;
    val wmImgCls: Class<*>?,                // Lvs/g;
    val wmBaseCls: Class<*>?,               // Lvs/a;
    val wmNativeCls: Class<*>?,             // LDs/b;
    val wmSetDeviceMethod: Method?,         // Lcom/xiaomi/cam/watermark/a;->J0(String, String, Z)V
    val wmSetMixExifMethod: Method?,        // Lcom/xiaomi/cam/watermark/a;->E0(I, I, String, String, F)V
    val wmSetStdExifMethod: Method?,        // Lcom/xiaomi/cam/watermark/a;->v0(I, String, F, I)V
    val wmEnableIconMethod: Method?,        // Lcom/xiaomi/cam/watermark/a;->g(String, String, Z)V
    val wmModelUpdateMethod: Method?,       // Lvs/m;->o(String, String, Z, Z)V
    val wmTextSerializeMethod: Method?,     // Lvs/o;->e(JSONArray, Lss/d, LGg/Y, Path)V
    val wmImgSerializeMethod: Method?,      // Lvs/g;->e(JSONArray, Lss/d, LGg/Y, Path)V
    val wmImgGetPathMethod: Method?,        // Lvs/g;->i()String
    val wmImgGetDefaultPathMethod: Method?, // Lvs/g;->j()String
    val wmBaseGetIdMethod: Method?,         // Lvs/a;->h()String
    val wmNativeImgLoadMethod: Method?,     // LDs/b;->f(Context, String)V
    val wmRenderEntryMethods: List<Method>, // Render/export methods on watermark.a
    val wmCanvasDrawMethods: List<Method>,  // Canvas draw methods on vs.g / Ds.b / vs.o / vs.a
    val wmLocationMethods: List<Method>     // Methods on watermark.a taking android.location.Location
) {
    fun hasAllCoreAndLogoTargets(): Boolean {
        return exifSyncMethod != null &&
            exifSetAttrMethod != null &&
            wmSetDeviceMethod != null &&
            wmEnableIconMethod != null &&
            wmModelUpdateMethod != null &&
            wmImgSerializeMethod != null &&
            wmNativeImgLoadMethod != null
    }
}

data class ExtraWatermarkTargets(
    val miviHalMethods: List<Method>,
    val wmSubSerializeMethods: List<Method>,
    val wmSubCanvasDrawMethods: List<Method>,
    val wmSubLocationMethods: List<Method>,
    val wmStringLocationMethods: List<Method>
)

object DexResolver {
    private const val TAG = "CamExifDexResolver"
    private const val KEY_CACHE_VER = "dex_cache_version_code_v4"

    private const val K_EXIF_CLS = "dex_exif_cls"
    private const val K_EXIF_SYNC = "dex_exif_sync"
    private const val K_EXIF_WRITE = "dex_exif_write"
    private const val K_EXIF_SET = "dex_exif_set"
    private const val K_EXIF_REM = "dex_exif_rem"
    private const val K_EXIF_GET = "dex_exif_get"
    private const val K_WM_CLS = "dex_wm_cls"
    private const val K_WM_DEV = "dex_wm_dev"
    private const val K_WM_MIX = "dex_wm_mix"
    private const val K_WM_STD = "dex_wm_std"
    private const val K_WM_ICON = "dex_wm_icon"
    private const val K_WM_MODEL_CLS = "dex_wm_model_cls"
    private const val K_WM_MODEL_UPD = "dex_wm_model_upd"
    private const val K_WM_TEXT_BASE_CLS = "dex_wm_text_base_cls"
    private const val K_WM_TEXT_SER = "dex_wm_text_ser"
    private const val K_WM_IMG_CLS = "dex_wm_img_cls"
    private const val K_WM_IMG_SER = "dex_wm_img_ser"
    private const val K_WM_NATIVE_CLS = "dex_wm_native_cls"
    private const val K_WM_NATIVE_LOAD = "dex_wm_native_load"
    private const val K_EXTRA_WM_VER = "dex_extra_wm_ver_v2"
    private const val K_EXTRA_MIVI_LIST = "dex_extra_mivi_methods"
    private const val K_EXTRA_SUB_SER = "dex_extra_sub_ser"
    private const val K_EXTRA_SUB_DRAW = "dex_extra_sub_draw"
    private const val K_EXTRA_SUB_LOC = "dex_extra_sub_loc"
    private const val K_EXTRA_STR_LOC = "dex_extra_str_loc"

    fun resolve(
        apkPath: String,
        versionCode: Long,
        classLoader: ClassLoader,
        cachePrefs: SharedPreferences?
    ): ResolvedTargets {
        // 1. Instant fast-path reflection check for MiuiCamera 6.8.002230.0 (<1ms, avoids DexKit delay)
        val fast = resolveKnown680022300(classLoader)
        if (fast.hasAllCoreAndLogoTargets()) {
            Log.i(TAG, "Resolved all targets via fast-path reflection")
            return fast
        }

        // 2. Try cached mapping for this exact MiuiCamera versionCode
        if (cachePrefs != null && versionCode > 0L && cachePrefs.getLong(KEY_CACHE_VER, -1L) == versionCode) {
            val cached = loadFromCache(cachePrefs, classLoader)
            if (cached != null && cached.hasAllCoreAndLogoTargets()) {
                Log.i(TAG, "Loaded cached hook targets for MiuiCamera v$versionCode")
                return cached
            }
        }

        // 3. Dynamic DexKit scan by stable string anchors
        val scanned = scanWithDexKit(apkPath, classLoader, cachePrefs, versionCode)
        if (scanned.exifSyncMethod != null || scanned.wmSetDeviceMethod != null) {
            return mergeTargets(scanned, fast)
        }

        return fast
    }

    private fun mergeTargets(primary: ResolvedTargets, fallback: ResolvedTargets): ResolvedTargets {
        val wmCls = primary.wmCls ?: fallback.wmCls
        val wmTextBaseCls = primary.wmTextBaseCls ?: fallback.wmTextBaseCls
        val wmImgCls = primary.wmImgCls ?: fallback.wmImgCls
        val wmBaseCls = primary.wmBaseCls ?: fallback.wmBaseCls
        val wmNativeCls = primary.wmNativeCls ?: fallback.wmNativeCls
        return ResolvedTargets(
            exifSyncMethod = primary.exifSyncMethod ?: fallback.exifSyncMethod,
            exifWriteBytesMethod = primary.exifWriteBytesMethod ?: fallback.exifWriteBytesMethod,
            exifSetAttrMethod = primary.exifSetAttrMethod ?: fallback.exifSetAttrMethod,
            exifRemoveAttrMethod = primary.exifRemoveAttrMethod ?: fallback.exifRemoveAttrMethod,
            exifGetAttrMethod = primary.exifGetAttrMethod ?: fallback.exifGetAttrMethod,
            wmCls = wmCls,
            wmModelCls = primary.wmModelCls ?: fallback.wmModelCls,
            wmTextBaseCls = wmTextBaseCls,
            wmImgCls = wmImgCls,
            wmBaseCls = wmBaseCls,
            wmNativeCls = wmNativeCls,
            wmSetDeviceMethod = primary.wmSetDeviceMethod ?: fallback.wmSetDeviceMethod,
            wmSetMixExifMethod = primary.wmSetMixExifMethod ?: fallback.wmSetMixExifMethod,
            wmSetStdExifMethod = primary.wmSetStdExifMethod ?: fallback.wmSetStdExifMethod,
            wmEnableIconMethod = primary.wmEnableIconMethod ?: fallback.wmEnableIconMethod,
            wmModelUpdateMethod = primary.wmModelUpdateMethod ?: fallback.wmModelUpdateMethod,
            wmTextSerializeMethod = primary.wmTextSerializeMethod ?: fallback.wmTextSerializeMethod,
            wmImgSerializeMethod = primary.wmImgSerializeMethod ?: fallback.wmImgSerializeMethod,
            wmImgGetPathMethod = primary.wmImgGetPathMethod ?: fallback.wmImgGetPathMethod,
            wmImgGetDefaultPathMethod = primary.wmImgGetDefaultPathMethod ?: fallback.wmImgGetDefaultPathMethod,
            wmBaseGetIdMethod = primary.wmBaseGetIdMethod ?: fallback.wmBaseGetIdMethod,
            wmNativeImgLoadMethod = primary.wmNativeImgLoadMethod ?: fallback.wmNativeImgLoadMethod,
            wmRenderEntryMethods = primary.wmRenderEntryMethods.ifEmpty { collectRenderEntryMethods(wmCls) },
            wmCanvasDrawMethods = primary.wmCanvasDrawMethods.ifEmpty {
                collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls)
            },
            wmLocationMethods = primary.wmLocationMethods.ifEmpty { collectLocationMethods(wmCls) }
        )
    }

    private fun resolveKnown680022300(cl: ClassLoader): ResolvedTargets {
        val exifCls = runCatching { cl.loadClass("vf.b") }.getOrNull()
        val wmCls = runCatching { cl.loadClass("com.xiaomi.cam.watermark.a") }.getOrNull()
        val wmModelCls = runCatching { cl.loadClass("vs.m") }.getOrNull()
        val wmImgCls = runCatching { cl.loadClass("vs.g") }.getOrNull()
        val wmBaseCls = wmImgCls?.superclass?.takeIf { it != Any::class.java }
            ?: runCatching { cl.loadClass("vs.a") }.getOrNull()
        val wmTextBaseCls = wmModelCls?.superclass?.takeIf { it != Any::class.java && it != wmBaseCls }
            ?: runCatching { cl.loadClass("vs.o") }.getOrNull()
        val wmNativeCls = runCatching { cl.loadClass("Ds.b") }.getOrNull()

        val wmTextSer = findWmSerializeMethod(wmTextBaseCls, "e")
        val wmImgSer = findWmSerializeMethod(wmImgCls, "e")

        return ResolvedTargets(
            exifSyncMethod = exifCls?.findDeclared("Z"),
            exifWriteBytesMethod = exifCls?.findDeclared("f0", ByteArray::class.java),
            exifSetAttrMethod = exifCls?.findDeclared("U", String::class.java, String::class.java),
            exifRemoveAttrMethod = exifCls?.findDeclared("N", String::class.java),
            exifGetAttrMethod = exifCls?.findDeclared("f", String::class.java),
            wmCls = wmCls,
            wmModelCls = wmModelCls,
            wmTextBaseCls = wmTextBaseCls,
            wmImgCls = wmImgCls,
            wmBaseCls = wmBaseCls,
            wmNativeCls = wmNativeCls,
            wmSetDeviceMethod = wmCls?.findDeclared(
                "J0",
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            ),
            wmSetMixExifMethod = wmCls?.findDeclared(
                "E0",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                String::class.java,
                Float::class.javaPrimitiveType!!
            ),
            wmSetStdExifMethod = wmCls?.findDeclared(
                "v0",
                Int::class.javaPrimitiveType!!,
                String::class.java,
                Float::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            ),
            wmEnableIconMethod = wmCls?.findDeclared(
                "g",
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            ),
            wmModelUpdateMethod = wmModelCls?.findDeclared(
                "o",
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!
            ),
            wmTextSerializeMethod = wmTextSer,
            wmImgSerializeMethod = wmImgSer,
            wmImgGetPathMethod = wmImgCls?.findDeclared("i"),
            wmImgGetDefaultPathMethod = wmImgCls?.findDeclared("j"),
            wmBaseGetIdMethod = wmBaseCls?.findDeclared("h"),
            wmNativeImgLoadMethod = wmNativeCls?.findDeclared("f", Context::class.java, String::class.java),
            wmRenderEntryMethods = collectRenderEntryMethods(wmCls),
            wmCanvasDrawMethods = collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls),
            wmLocationMethods = collectLocationMethods(wmCls)
        )
    }

    private fun findWmSerializeMethod(cls: Class<*>?, preferredName: String): Method? {
        if (cls == null) return null
        val methods = cls.declaredMethods
        return (methods.firstOrNull { m ->
            m.name == preferredName &&
                m.returnType == Void.TYPE &&
                m.parameterTypes.size == 4 &&
                m.parameterTypes.any { p -> p == JSONArray::class.java }
        } ?: methods.firstOrNull { m ->
            m.name == preferredName &&
                m.returnType == Void.TYPE &&
                m.parameterTypes.size == 4
        } ?: methods.firstOrNull { m ->
            m.returnType == Void.TYPE &&
                m.parameterTypes.size == 4 &&
                m.parameterTypes.any { p -> p == JSONArray::class.java }
        })?.apply { isAccessible = true }
    }

    private fun collectRenderEntryMethods(wmCls: Class<*>?): List<Method> {
        if (wmCls == null) return emptyList()
        return wmCls.declaredMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                (m.returnType == Bitmap::class.java ||
                    m.returnType == JSONObject::class.java ||
                    m.returnType == JSONArray::class.java ||
                    m.returnType == ByteArray::class.java)
        }.onEach { it.isAccessible = true }
    }

    private fun collectCanvasDrawMethods(vararg classes: Class<*>?): List<Method> {
        val result = mutableListOf<Method>()
        val candidates = buildList {
            for (c in classes) {
                if (c != null) {
                    add(c)
                    val sup = c.superclass
                    if (sup != null && sup != Any::class.java &&
                        sup.name.substringBeforeLast('.', "") == c.name.substringBeforeLast('.', "")
                    ) {
                        add(sup)
                    }
                }
            }
        }
        for (c in candidates.distinct()) {
            c.declaredMethods.filterTo(result) { m ->
                !Modifier.isStatic(m.modifiers) &&
                    !Modifier.isAbstract(m.modifiers) &&
                    !Modifier.isNative(m.modifiers) &&
                    m.returnType == Void.TYPE &&
                    m.parameterTypes.any { p -> p == Canvas::class.java }
            }
        }
        result.forEach { it.isAccessible = true }
        return result.distinct()
    }

    private fun collectLocationMethods(cls: Class<*>?): List<Method> {
        if (cls == null) return emptyList()
        return cls.declaredMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) &&
                !Modifier.isNative(m.modifiers) &&
                m.parameterTypes.any { p -> p == Location::class.java }
        }.onEach { it.isAccessible = true }
    }

    private fun scanWithDexKit(
        apkPath: String,
        cl: ClassLoader,
        cachePrefs: SharedPreferences?,
        versionCode: Long
    ): ResolvedTargets {
        return try {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
                val syncData = bridge.findMethod {
                    matcher {
                        usingStrings("XiaomiInfo")
                        paramCount = 0
                        returnType = "void"
                    }
                }.firstOrNull()

                val exifClassName = syncData?.declaredClassName
                val exifCls = exifClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val writeData = if (exifClassName != null) {
                    bridge.findMethod {
                        searchPackages(exifClassName.substringBeforeLast('.', ""))
                        matcher {
                            declaredClass = exifClassName
                            usingStrings("writeExifSegment error ")
                            paramTypes("byte[]")
                        }
                    }.firstOrNull()
                } else null

                val setAttrData = if (exifClassName != null) {
                    bridge.findMethod {
                        matcher {
                            declaredClass = exifClassName
                            usingStrings("setAttribute overrun IFD length tag = ")
                            paramTypes("java.lang.String", "java.lang.String")
                            returnType = "void"
                        }
                    }.firstOrNull()
                } else null

                val removeAttrMethod = exifCls?.declaredMethods?.firstOrNull { m ->
                    m.returnType == Void.TYPE &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == String::class.java &&
                        m.name == "N"
                } ?: exifCls?.declaredMethods?.firstOrNull { m ->
                    m.returnType == Void.TYPE &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == String::class.java
                }

                val getAttrMethod = exifCls?.declaredMethods?.firstOrNull { m ->
                    m.returnType == String::class.java &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == String::class.java &&
                        m.name == "f"
                } ?: exifCls?.declaredMethods?.firstOrNull { m ->
                    m.returnType == String::class.java &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == String::class.java
                }

                val wmDevData = bridge.findMethod {
                    matcher {
                        usingStrings("deviceLogo", "deviceName")
                        paramTypes("java.lang.String", "java.lang.String", "boolean")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmClassName = wmDevData?.declaredClassName ?: "com.xiaomi.cam.watermark.a"
                val wmCls = runCatching { cl.loadClass(wmClassName) }.getOrNull()

                val wmMixData = bridge.findMethod {
                    matcher {
                        declaredClass = wmClassName
                        usingStrings("updateMixTextExifString start: ")
                        paramTypes("int", "int", "java.lang.String", "java.lang.String", "float")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmIconData = bridge.findMethod {
                    matcher {
                        declaredClass = wmClassName
                        usingStrings("mi_logo", "mi_logo_switch")
                        paramTypes("java.lang.String", "java.lang.String", "boolean")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmStdMethod = wmCls?.declaredMethods?.firstOrNull { m ->
                    m.returnType == Void.TYPE &&
                        m.parameterTypes.contentEquals(
                            arrayOf(
                                Int::class.javaPrimitiveType,
                                String::class.java,
                                Float::class.javaPrimitiveType,
                                Int::class.javaPrimitiveType
                            )
                        )
                }?.apply { isAccessible = true }

                val wmModelUpdData = bridge.findMethod {
                    matcher {
                        usingStrings("updateModelString: ")
                        paramTypes("java.lang.String", "java.lang.String", "boolean", "boolean")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmModelCls = wmModelUpdData?.declaredClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val wmImgSerData = bridge.findMethod {
                    matcher {
                        usingStrings("imageMiviPath", "imagePathDefault")
                        paramCount = 4
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmImgCls = wmImgSerData?.declaredClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
                val wmBaseCls = wmImgCls?.superclass?.takeIf { it != Any::class.java }
                val wmTextBaseCls = wmModelCls?.superclass?.takeIf { it != Any::class.java && it != wmBaseCls }

                val wmNativeLoadData = bridge.findMethod {
                    matcher {
                        usingStrings("native_device_logo", "native_leica_logo")
                        paramTypes("android.content.Context", "java.lang.String")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmNativeCls = wmNativeLoadData?.declaredClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val syncMethod = syncData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val writeMethod = writeData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val setAttrMethod = setAttrData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmDevMethod = wmDevData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmMixMethod = wmMixData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmIconMethod = wmIconData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmModelUpdMethod = wmModelUpdData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmTextSerMethod = findWmSerializeMethod(wmTextBaseCls, "e")
                val wmImgSerMethod = wmImgSerData?.getMethodInstance(cl)?.apply { isAccessible = true }
                val wmNativeLoadMethod = wmNativeLoadData?.getMethodInstance(cl)?.apply { isAccessible = true }

                val wmImgGetPath = wmImgCls?.findDeclared("i")
                val wmImgGetDefaultPath = wmImgCls?.findDeclared("j")
                val wmBaseGetId = wmBaseCls?.findDeclared("h")

                if (cachePrefs != null && versionCode > 0L && exifClassName != null && syncMethod != null && setAttrMethod != null) {
                    runCatching {
                        cachePrefs.edit()
                            .putLong(KEY_CACHE_VER, versionCode)
                            .putString(K_EXIF_CLS, exifClassName)
                            .putString(K_EXIF_SYNC, syncMethod.name)
                            .putString(K_EXIF_WRITE, writeMethod?.name ?: "")
                            .putString(K_EXIF_SET, setAttrMethod.name)
                            .putString(K_EXIF_REM, removeAttrMethod?.name ?: "")
                            .putString(K_EXIF_GET, getAttrMethod?.name ?: "")
                            .putString(K_WM_CLS, wmClassName)
                            .putString(K_WM_DEV, wmDevMethod?.name ?: "")
                            .putString(K_WM_MIX, wmMixMethod?.name ?: "")
                            .putString(K_WM_STD, wmStdMethod?.name ?: "")
                            .putString(K_WM_ICON, wmIconMethod?.name ?: "")
                            .putString(K_WM_MODEL_CLS, wmModelUpdData?.declaredClassName ?: "")
                            .putString(K_WM_MODEL_UPD, wmModelUpdMethod?.name ?: "")
                            .putString(K_WM_TEXT_BASE_CLS, wmTextBaseCls?.name ?: "")
                            .putString(K_WM_TEXT_SER, wmTextSerMethod?.name ?: "")
                            .putString(K_WM_IMG_CLS, wmImgSerData?.declaredClassName ?: "")
                            .putString(K_WM_IMG_SER, wmImgSerMethod?.name ?: "")
                            .putString(K_WM_NATIVE_CLS, wmNativeLoadData?.declaredClassName ?: "")
                            .putString(K_WM_NATIVE_LOAD, wmNativeLoadMethod?.name ?: "")
                            .apply()
                    }
                }

                Log.i(
                    TAG,
                    "DexKit resolved exif=$exifClassName, wm=$wmClassName, img=${wmImgSerData?.declaredClassName}, native=${wmNativeLoadData?.declaredClassName}"
                )

                ResolvedTargets(
                    exifSyncMethod = syncMethod,
                    exifWriteBytesMethod = writeMethod,
                    exifSetAttrMethod = setAttrMethod,
                    exifRemoveAttrMethod = removeAttrMethod?.apply { isAccessible = true },
                    exifGetAttrMethod = getAttrMethod?.apply { isAccessible = true },
                    wmCls = wmCls,
                    wmModelCls = wmModelCls,
                    wmTextBaseCls = wmTextBaseCls,
                    wmImgCls = wmImgCls,
                    wmBaseCls = wmBaseCls,
                    wmNativeCls = wmNativeCls,
                    wmSetDeviceMethod = wmDevMethod,
                    wmSetMixExifMethod = wmMixMethod,
                    wmSetStdExifMethod = wmStdMethod,
                    wmEnableIconMethod = wmIconMethod,
                    wmModelUpdateMethod = wmModelUpdMethod,
                    wmTextSerializeMethod = wmTextSerMethod,
                    wmImgSerializeMethod = wmImgSerMethod,
                    wmImgGetPathMethod = wmImgGetPath,
                    wmImgGetDefaultPathMethod = wmImgGetDefaultPath,
                    wmBaseGetIdMethod = wmBaseGetId,
                    wmNativeImgLoadMethod = wmNativeLoadMethod,
                    wmRenderEntryMethods = collectRenderEntryMethods(wmCls),
                    wmCanvasDrawMethods = collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls),
                    wmLocationMethods = collectLocationMethods(wmCls)
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "DexKit scan failed", t)
            ResolvedTargets(
                null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null,
                emptyList(), emptyList(), emptyList()
            )
        }
    }

    private fun loadFromCache(prefs: SharedPreferences, cl: ClassLoader): ResolvedTargets? {
        return try {
            val exifClsName = prefs.getString(K_EXIF_CLS, null) ?: return null
            val exifCls = cl.loadClass(exifClsName)
            val wmCls = prefs.getString(K_WM_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmModelCls = prefs.getString(K_WM_MODEL_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmImgCls = prefs.getString(K_WM_IMG_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmBaseCls = wmImgCls?.superclass?.takeIf { it != Any::class.java }
            val wmTextBaseCls = prefs.getString(K_WM_TEXT_BASE_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
                ?: wmModelCls?.superclass?.takeIf { it != Any::class.java && it != wmBaseCls }
            val wmNativeCls = prefs.getString(K_WM_NATIVE_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }

            val wmTextSerName = prefs.getString(K_WM_TEXT_SER, "").orEmpty()
            val wmTextSer = findWmSerializeMethod(wmTextBaseCls, wmTextSerName.ifEmpty { "e" })

            val wmImgSerName = prefs.getString(K_WM_IMG_SER, "").orEmpty()
            val wmImgSer = if (wmImgSerName.isNotEmpty()) {
                findWmSerializeMethod(wmImgCls, wmImgSerName)
            } else null

            ResolvedTargets(
                exifSyncMethod = prefs.getString(K_EXIF_SYNC, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclared(it) },
                exifWriteBytesMethod = prefs.getString(K_EXIF_WRITE, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclared(it, ByteArray::class.java) },
                exifSetAttrMethod = prefs.getString(K_EXIF_SET, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclared(it, String::class.java, String::class.java) },
                exifRemoveAttrMethod = prefs.getString(K_EXIF_REM, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclared(it, String::class.java) },
                exifGetAttrMethod = prefs.getString(K_EXIF_GET, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclared(it, String::class.java) },
                wmCls = wmCls,
                wmModelCls = wmModelCls,
                wmTextBaseCls = wmTextBaseCls,
                wmImgCls = wmImgCls,
                wmBaseCls = wmBaseCls,
                wmNativeCls = wmNativeCls,
                wmSetDeviceMethod = prefs.getString(K_WM_DEV, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmCls?.findDeclared(it, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!) },
                wmSetMixExifMethod = prefs.getString(K_WM_MIX, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmCls?.findDeclared(
                            it,
                            Int::class.javaPrimitiveType!!,
                            Int::class.javaPrimitiveType!!,
                            String::class.java,
                            String::class.java,
                            Float::class.javaPrimitiveType!!
                        )
                    },
                wmSetStdExifMethod = prefs.getString(K_WM_STD, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmCls?.findDeclared(
                            it,
                            Int::class.javaPrimitiveType!!,
                            String::class.java,
                            Float::class.javaPrimitiveType!!,
                            Int::class.javaPrimitiveType!!
                        )
                    },
                wmEnableIconMethod = prefs.getString(K_WM_ICON, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmCls?.findDeclared(it, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!) },
                wmModelUpdateMethod = prefs.getString(K_WM_MODEL_UPD, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmModelCls?.findDeclared(
                            it,
                            String::class.java,
                            String::class.java,
                            Boolean::class.javaPrimitiveType!!,
                            Boolean::class.javaPrimitiveType!!
                        )
                    },
                wmTextSerializeMethod = wmTextSer,
                wmImgSerializeMethod = wmImgSer,
                wmImgGetPathMethod = wmImgCls?.findDeclared("i"),
                wmImgGetDefaultPathMethod = wmImgCls?.findDeclared("j"),
                wmBaseGetIdMethod = wmBaseCls?.findDeclared("h"),
                wmNativeImgLoadMethod = prefs.getString(K_WM_NATIVE_LOAD, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmNativeCls?.findDeclared(it, Context::class.java, String::class.java) },
                wmRenderEntryMethods = collectRenderEntryMethods(wmCls),
                wmCanvasDrawMethods = collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls),
                wmLocationMethods = collectLocationMethods(wmCls)
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun resolveExtraWatermarkAndHalTargets(
        apkPath: String,
        versionCode: Long,
        cl: ClassLoader,
        cachePrefs: SharedPreferences?,
        targets: ResolvedTargets
    ): ExtraWatermarkTargets {
        if (cachePrefs != null && versionCode > 0L && cachePrefs.getLong(K_EXTRA_WM_VER, -1L) == versionCode) {
            val mivi = deserializeMethods(cachePrefs.getString(K_EXTRA_MIVI_LIST, "").orEmpty(), cl)
            val subSer = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_SER, "").orEmpty(), cl)
            val subDraw = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_DRAW, "").orEmpty(), cl)
            val subLoc = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_LOC, "").orEmpty(), cl)
            val strLoc = deserializeMethods(cachePrefs.getString(K_EXTRA_STR_LOC, "").orEmpty(), cl)
            if (mivi.isNotEmpty() || subSer.isNotEmpty() || subDraw.isNotEmpty() || strLoc.isNotEmpty()) {
                return ExtraWatermarkTargets(mivi, subSer, subDraw, subLoc, strLoc)
            }
        }

        return runCatching {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
                val miviMethods = linkedSetOf<Method>()
                val anchors = listOf("applyMIVIWatermark length: ", "applySettingsForMIVIWatermark: ")
                for (anchor in anchors) {
                    bridge.findMethod {
                        matcher { usingStrings(anchor) }
                    }.forEach { md ->
                        runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }
                            .getOrNull()
                            ?.takeIf { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }
                            ?.let(miviMethods::add)
                    }
                }

                // Collect all concrete watermark element subclasses of vs.a / vs.o
                val wmSubClasses = linkedSetOf<Class<*>>()
                val baseCls = targets.wmBaseCls
                val textBaseCls = targets.wmTextBaseCls
                if (baseCls != null) {
                    bridge.findClass {
                        matcher { superClass = baseCls.name }
                    }.forEach { cd ->
                        runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                    }
                    bridge.findClass {
                        matcher {
                            superClass {
                                superClass = baseCls.name
                            }
                        }
                    }.forEach { cd ->
                        runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                    }
                    val pkg = baseCls.name.substringBeforeLast('.', "")
                    if (pkg.isNotEmpty()) {
                        bridge.findClass {
                            searchPackages(pkg)
                        }.forEach { cd ->
                            runCatching { cl.loadClass(cd.name) }.getOrNull()?.let { c ->
                                if (baseCls.isAssignableFrom(c)) {
                                    wmSubClasses.add(c)
                                }
                            }
                        }
                    }
                }
                if (textBaseCls != null) {
                    bridge.findClass {
                        matcher { superClass = textBaseCls.name }
                    }.forEach { cd ->
                        runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                    }
                }

                val subSerMethods = linkedSetOf<Method>()
                val subDrawMethods = linkedSetOf<Method>()
                val subLocMethods = linkedSetOf<Method>()
                for (cls in wmSubClasses) {
                    if (cls == targets.wmImgCls || cls == baseCls) continue
                    for (m in cls.declaredMethods) {
                        if (Modifier.isStatic(m.modifiers) ||
                            Modifier.isAbstract(m.modifiers) ||
                            Modifier.isNative(m.modifiers)
                        ) {
                            continue
                        }
                        if (m.returnType == Void.TYPE && m.parameterTypes.any { it == JSONArray::class.java }) {
                            m.isAccessible = true
                            subSerMethods.add(m)
                        }
                        if (m.returnType == Void.TYPE && m.parameterTypes.any { it == Canvas::class.java }) {
                            m.isAccessible = true
                            subDrawMethods.add(m)
                        }
                        if (m.parameterTypes.any { it == Location::class.java }) {
                            m.isAccessible = true
                            subLocMethods.add(m)
                        }
                    }
                }

                val strLocMethods = linkedSetOf<Method>()
                val wmCls = targets.wmCls
                if (wmCls != null) {
                    val fixedMethods = setOfNotNull(
                        targets.wmSetDeviceMethod,
                        targets.wmSetMixExifMethod,
                        targets.wmSetStdExifMethod,
                        targets.wmEnableIconMethod
                    ) + targets.wmRenderEntryMethods + targets.wmLocationMethods
                    val queryTerms = listOf(
                        listOf("location") to true,
                        listOf("gps") to true,
                        listOf("°") to false
                    )
                    for ((terms, ignoreCase) in queryTerms) {
                        bridge.findMethod {
                            matcher {
                                declaredClass = wmCls.name
                                usingStrings(terms, StringMatchType.Contains, ignoreCase)
                            }
                        }.forEach { md ->
                            val m = runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }
                                .getOrNull() ?: return@forEach
                            if (Modifier.isStatic(m.modifiers) ||
                                Modifier.isAbstract(m.modifiers) ||
                                Modifier.isNative(m.modifiers) ||
                                m in fixedMethods
                            ) {
                                return@forEach
                            }
                            if (m.returnType == String::class.java ||
                                m.parameterTypes.any { it == String::class.java }
                            ) {
                                strLocMethods.add(m)
                            }
                        }
                    }
                }

                val result = ExtraWatermarkTargets(
                    miviHalMethods = miviMethods.toList(),
                    wmSubSerializeMethods = subSerMethods.toList(),
                    wmSubCanvasDrawMethods = subDrawMethods.toList(),
                    wmSubLocationMethods = subLocMethods.toList(),
                    wmStringLocationMethods = strLocMethods.toList()
                )

                if (cachePrefs != null && versionCode > 0L) {
                    cachePrefs.edit()
                        .putLong(K_EXTRA_WM_VER, versionCode)
                        .putString(K_EXTRA_MIVI_LIST, serializeMethods(result.miviHalMethods))
                        .putString(K_EXTRA_SUB_SER, serializeMethods(result.wmSubSerializeMethods))
                        .putString(K_EXTRA_SUB_DRAW, serializeMethods(result.wmSubCanvasDrawMethods))
                        .putString(K_EXTRA_SUB_LOC, serializeMethods(result.wmSubLocationMethods))
                        .putString(K_EXTRA_STR_LOC, serializeMethods(result.wmStringLocationMethods))
                        .apply()
                }
                result
            }
        }.onFailure {
            Log.e(TAG, "resolveExtraWatermarkAndHalTargets failed", it)
        }.getOrDefault(
            ExtraWatermarkTargets(
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList()
            )
        )
    }

    private fun serializeMethods(methods: Collection<Method>): String {
        return methods.joinToString("\n") { m ->
            val params = m.parameterTypes.joinToString(",") { it.name }
            "${m.declaringClass.name}#${m.name}($params)"
        }
    }

    private fun deserializeMethods(raw: String, cl: ClassLoader): List<Method> {
        if (raw.isEmpty()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.contains("#") && it.contains("(") && it.endsWith(")") }
            .mapNotNull { entry ->
                val clsName = entry.substringBefore('#')
                val rest = entry.substringAfter('#')
                val methodName = rest.substringBefore('(')
                val paramsPart = rest.substringAfter('(').dropLast(1)
                val cls = runCatching { cl.loadClass(clsName) }.getOrNull() ?: return@mapNotNull null
                val paramClasses = if (paramsPart.isEmpty()) {
                    emptyArray()
                } else {
                    val resolved = paramsPart.split(',').map { loadTypeByName(it, cl) ?: return@mapNotNull null }
                    resolved.toTypedArray()
                }
                cls.findDeclared(methodName, *paramClasses)
            }
            .distinct()
            .toList()
    }

    private fun loadTypeByName(name: String, cl: ClassLoader): Class<*>? {
        return when (name) {
            "boolean" -> Boolean::class.javaPrimitiveType
            "byte" -> Byte::class.javaPrimitiveType
            "short" -> Short::class.javaPrimitiveType
            "int" -> Int::class.javaPrimitiveType
            "long" -> Long::class.javaPrimitiveType
            "float" -> Float::class.javaPrimitiveType
            "double" -> Double::class.javaPrimitiveType
            "char" -> Char::class.javaPrimitiveType
            "void" -> Void.TYPE
            else -> runCatching { Class.forName(name, false, cl) }.getOrNull()
        }
    }

    private fun Class<*>.findDeclared(name: String, vararg params: Class<*>): Method? {
        return runCatching { getDeclaredMethod(name, *params).apply { isAccessible = true } }.getOrNull()
    }
}
