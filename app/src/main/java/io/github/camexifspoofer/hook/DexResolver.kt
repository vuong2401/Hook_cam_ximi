package io.github.camexifspoofer.hook

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Method

data class ResolvedTargets(
    val exifSyncMethod: Method?,         // Lvf/b;->Z()V
    val exifWriteBytesMethod: Method?,   // Lvf/b;->f0([B)[B
    val exifSetAttrMethod: Method?,      // Lvf/b;->U(String, String)V
    val exifRemoveAttrMethod: Method?,   // Lvf/b;->N(String)V
    val exifGetAttrMethod: Method?,      // Lvf/b;->f(String)String
    val wmSetDeviceMethod: Method?,      // Lcom/xiaomi/cam/watermark/a;->J0(String, String, Z)V
    val wmSetMixExifMethod: Method?,     // Lcom/xiaomi/cam/watermark/a;->E0(I, I, String, String, F)V
    val wmSetStdExifMethod: Method?,     // Lcom/xiaomi/cam/watermark/a;->v0(I, String, F, I)V
    val wmEnableIconMethod: Method?,     // Lcom/xiaomi/cam/watermark/a;->g(String, String, Z)V
    val wmModelUpdateMethod: Method?,    // Lvs/m;->o(String, String, Z, Z)V
    val wmImgSerializeMethod: Method?,   // Lvs/g;->e(JSONArray, Lss/d, LGg/Y, Path)V
    val wmImgGetPathMethod: Method?,     // Lvs/g;->i()String
    val wmImgGetDefaultPathMethod: Method?, // Lvs/g;->j()String
    val wmBaseGetIdMethod: Method?,      // Lvs/a;->h()String
    val wmNativeImgLoadMethod: Method?   // LDs/b;->f(Context, String)V
)

object DexResolver {
    private const val TAG = "CamExifDexResolver"
    private const val KEY_CACHE_VER = "dex_cache_version_code_v2"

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
    private const val K_WM_IMG_CLS = "dex_wm_img_cls"
    private const val K_WM_IMG_SER = "dex_wm_img_ser"
    private const val K_WM_NATIVE_CLS = "dex_wm_native_cls"
    private const val K_WM_NATIVE_LOAD = "dex_wm_native_load"

    fun resolve(
        apkPath: String,
        versionCode: Long,
        classLoader: ClassLoader,
        cachePrefs: SharedPreferences?
    ): ResolvedTargets {
        // 1. Instant fast-path reflection check for MiuiCamera 6.8.002230.0 (<1ms, avoids DexKit delay)
        val fast = resolveKnown680022300(classLoader)
        if (fast.exifSyncMethod != null && fast.exifSetAttrMethod != null && fast.wmSetDeviceMethod != null) {
            Log.i(TAG, "Resolved targets via fast-path reflection")
            return fast
        }

        // 2. Try cached mapping for this exact MiuiCamera versionCode
        if (cachePrefs != null && versionCode > 0L && cachePrefs.getLong(KEY_CACHE_VER, -1L) == versionCode) {
            val cached = loadFromCache(cachePrefs, classLoader)
            if (cached != null && cached.exifSetAttrMethod != null && cached.exifSyncMethod != null) {
                Log.i(TAG, "Loaded cached hook targets for MiuiCamera v$versionCode")
                return cached
            }
        }

        // 3. Dynamic DexKit scan by stable string anchors
        val scanned = scanWithDexKit(apkPath, classLoader, cachePrefs, versionCode)
        if (scanned.exifSyncMethod != null || scanned.wmSetDeviceMethod != null) {
            return scanned
        }

        return fast
    }

    private fun resolveKnown680022300(cl: ClassLoader): ResolvedTargets {
        val exifCls = runCatching { cl.loadClass("vf.b") }.getOrNull()
        val wmCls = runCatching { cl.loadClass("com.xiaomi.cam.watermark.a") }.getOrNull()
        val wmModelCls = runCatching { cl.loadClass("vs.m") }.getOrNull()
        val wmImgCls = runCatching { cl.loadClass("vs.g") }.getOrNull()
        val wmBaseCls = runCatching { cl.loadClass("vs.a") }.getOrNull()
        val wmNativeCls = runCatching { cl.loadClass("Ds.b") }.getOrNull()

        val wmImgSer = wmImgCls?.declaredMethods?.firstOrNull { m ->
            m.name == "e" &&
                m.returnType == Void.TYPE &&
                m.parameterTypes.size == 4 &&
                m.parameterTypes[0] == JSONArray::class.java
        }?.apply { isAccessible = true }

        return ResolvedTargets(
            exifSyncMethod = exifCls?.findDeclared("Z"),
            exifWriteBytesMethod = exifCls?.findDeclared("f0", ByteArray::class.java),
            exifSetAttrMethod = exifCls?.findDeclared("U", String::class.java, String::class.java),
            exifRemoveAttrMethod = exifCls?.findDeclared("N", String::class.java),
            exifGetAttrMethod = exifCls?.findDeclared("f", String::class.java),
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
            wmImgSerializeMethod = wmImgSer,
            wmImgGetPathMethod = wmImgCls?.findDeclared("i"),
            wmImgGetDefaultPathMethod = wmImgCls?.findDeclared("j"),
            wmBaseGetIdMethod = wmBaseCls?.findDeclared("h"),
            wmNativeImgLoadMethod = wmNativeCls?.findDeclared("f", Context::class.java, String::class.java)
        )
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
                }

                val wmModelUpdData = bridge.findMethod {
                    matcher {
                        usingStrings("updateModelString: ")
                        paramTypes("java.lang.String", "java.lang.String", "boolean", "boolean")
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmImgSerData = bridge.findMethod {
                    matcher {
                        usingStrings("imageMiviPath", "imagePathDefault")
                        paramCount = 4
                        returnType = "void"
                    }
                }.firstOrNull()

                val wmImgCls = wmImgSerData?.declaredClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
                val wmBaseCls = wmImgCls?.superclass

                val wmNativeLoadData = bridge.findMethod {
                    matcher {
                        usingStrings("native_device_logo", "native_leica_logo")
                        paramTypes("android.content.Context", "java.lang.String")
                        returnType = "void"
                    }
                }.firstOrNull()

                val syncMethod = syncData?.getMethodInstance(cl)
                val writeMethod = writeData?.getMethodInstance(cl)
                val setAttrMethod = setAttrData?.getMethodInstance(cl)
                val wmDevMethod = wmDevData?.getMethodInstance(cl)
                val wmMixMethod = wmMixData?.getMethodInstance(cl)
                val wmIconMethod = wmIconData?.getMethodInstance(cl)
                val wmModelUpdMethod = wmModelUpdData?.getMethodInstance(cl)
                val wmImgSerMethod = wmImgSerData?.getMethodInstance(cl)
                val wmNativeLoadMethod = wmNativeLoadData?.getMethodInstance(cl)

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
                    exifRemoveAttrMethod = removeAttrMethod,
                    exifGetAttrMethod = getAttrMethod,
                    wmSetDeviceMethod = wmDevMethod,
                    wmSetMixExifMethod = wmMixMethod,
                    wmSetStdExifMethod = wmStdMethod,
                    wmEnableIconMethod = wmIconMethod,
                    wmModelUpdateMethod = wmModelUpdMethod,
                    wmImgSerializeMethod = wmImgSerMethod,
                    wmImgGetPathMethod = wmImgGetPath,
                    wmImgGetDefaultPathMethod = wmImgGetDefaultPath,
                    wmBaseGetIdMethod = wmBaseGetId,
                    wmNativeImgLoadMethod = wmNativeLoadMethod
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "DexKit scan failed", t)
            ResolvedTargets(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)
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
            val wmNativeCls = prefs.getString(K_WM_NATIVE_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }

            val wmImgSerName = prefs.getString(K_WM_IMG_SER, "").orEmpty()
            val wmImgSer = if (wmImgSerName.isNotEmpty()) {
                wmImgCls?.declaredMethods?.firstOrNull { m ->
                    m.name == wmImgSerName && m.parameterTypes.size == 4 && m.parameterTypes[0] == JSONArray::class.java
                }?.apply { isAccessible = true }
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
                wmImgSerializeMethod = wmImgSer,
                wmImgGetPathMethod = wmImgCls?.findDeclared("i"),
                wmImgGetDefaultPathMethod = wmImgCls?.findDeclared("j"),
                wmBaseGetIdMethod = wmImgCls?.superclass?.findDeclared("h"),
                wmNativeImgLoadMethod = prefs.getString(K_WM_NATIVE_LOAD, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmNativeCls?.findDeclared(it, Context::class.java, String::class.java) }
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun Class<*>.findDeclared(name: String, vararg params: Class<*>): Method? {
        return runCatching { getDeclaredMethod(name, *params).apply { isAccessible = true } }.getOrNull()
    }
}
