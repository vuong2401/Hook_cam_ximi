package io.github.camexifspoofer.hook

import android.content.SharedPreferences
import android.util.Log
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Method

data class ResolvedTargets(
    val exifSyncMethod: Method?,       // Lvf/b;->Z()V
    val exifWriteBytesMethod: Method?, // Lvf/b;->f0([B)[B
    val exifSetAttrMethod: Method?,    // Lvf/b;->U(String, String)V
    val exifRemoveAttrMethod: Method?, // Lvf/b;->N(String)V
    val exifGetAttrMethod: Method?,    // Lvf/b;->f(String)String
    val wmSetDeviceMethod: Method?,    // Lcom/xiaomi/cam/watermark/a;->J0(String, String, Z)V
    val wmSetMixExifMethod: Method?,   // Lcom/xiaomi/cam/watermark/a;->E0(I, I, String, String, F)V
    val wmSetStdExifMethod: Method?    // Lcom/xiaomi/cam/watermark/a;->v0(I, String, F, I)V
)

object DexResolver {
    private const val TAG = "CamExifDexResolver"
    private const val KEY_CACHE_VER = "dex_cache_version_code"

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

    fun resolve(
        apkPath: String,
        versionCode: Long,
        classLoader: ClassLoader,
        cachePrefs: SharedPreferences?
    ): ResolvedTargets {
        // 1. Try cached mapping for this exact MiuiCamera versionCode
        if (cachePrefs != null && cachePrefs.getLong(KEY_CACHE_VER, -1L) == versionCode) {
            val cached = loadFromCache(cachePrefs, classLoader)
            if (cached != null && cached.exifSetAttrMethod != null && cached.exifSyncMethod != null) {
                Log.i(TAG, "Loaded cached hook targets for MiuiCamera v$versionCode")
                return cached
            }
        }

        // 2. Try fast-path known mapping for MiuiCamera 6.8.002230.0 (680022300)
        if (versionCode == 680022300L) {
            val fast = resolveKnown680022300(classLoader)
            if (fast.exifSyncMethod != null && fast.exifSetAttrMethod != null) {
                Log.i(TAG, "Resolved targets via fast-path for v680022300")
                return fast
            }
        }

        // 3. Dynamic DexKit scan by stable string anchors
        val scanned = scanWithDexKit(apkPath, classLoader, cachePrefs, versionCode)
        if (scanned.exifSyncMethod != null || scanned.wmSetDeviceMethod != null) {
            return scanned
        }

        // 4. Last-resort fallback to known signatures
        return resolveKnown680022300(classLoader)
    }

    private fun resolveKnown680022300(cl: ClassLoader): ResolvedTargets {
        val exifCls = runCatching { cl.loadClass("vf.b") }.getOrNull()
        val wmCls = runCatching { cl.loadClass("com.xiaomi.cam.watermark.a") }.getOrNull()
        return ResolvedTargets(
            exifSyncMethod = exifCls?.findDeclared("Z"),
            exifWriteBytesMethod = exifCls?.findDeclared("f0", ByteArray::class.java),
            exifSetAttrMethod = exifCls?.findDeclared("U", String::class.java, String::class.java),
            exifRemoveAttrMethod = exifCls?.findDeclared("N", String::class.java),
            exifGetAttrMethod = exifCls?.findDeclared("f", String::class.java),
            wmSetDeviceMethod = wmCls?.findDeclared("J0", String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!),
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
            )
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

                val syncMethod = syncData?.getMethodInstance(cl)
                val writeMethod = writeData?.getMethodInstance(cl)
                val setAttrMethod = setAttrData?.getMethodInstance(cl)
                val wmDevMethod = wmDevData?.getMethodInstance(cl)
                val wmMixMethod = wmMixData?.getMethodInstance(cl)

                if (cachePrefs != null && exifClassName != null && syncMethod != null && setAttrMethod != null) {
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
                            .apply()
                    }
                }

                Log.i(
                    TAG,
                    "DexKit resolved exif=$exifClassName(${syncMethod?.name}/${setAttrMethod?.name}), wm=$wmClassName(${wmDevMethod?.name}/${wmMixMethod?.name}/${wmStdMethod?.name})"
                )

                ResolvedTargets(
                    exifSyncMethod = syncMethod,
                    exifWriteBytesMethod = writeMethod,
                    exifSetAttrMethod = setAttrMethod,
                    exifRemoveAttrMethod = removeAttrMethod,
                    exifGetAttrMethod = getAttrMethod,
                    wmSetDeviceMethod = wmDevMethod,
                    wmSetMixExifMethod = wmMixMethod,
                    wmSetStdExifMethod = wmStdMethod
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "DexKit scan failed", t)
            ResolvedTargets(null, null, null, null, null, null, null, null)
        }
    }

    private fun loadFromCache(prefs: SharedPreferences, cl: ClassLoader): ResolvedTargets? {
        return try {
            val exifClsName = prefs.getString(K_EXIF_CLS, null) ?: return null
            val exifCls = cl.loadClass(exifClsName)
            val wmClsName = prefs.getString(K_WM_CLS, null)
            val wmCls = wmClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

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
                    }
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun Class<*>.findDeclared(name: String, vararg params: Class<*>): Method? {
        return runCatching { getDeclaredMethod(name, *params).apply { isAccessible = true } }.getOrNull()
    }
}
