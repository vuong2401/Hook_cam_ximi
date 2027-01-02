// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.hook

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationListener
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.math.abs

data class ApkIdentity(
    val versionCode: Long,
    val versionName: String,
    val fingerprint: String
)

data class ResolvedTargets(
    val exifSyncMethod: Method?,            // Optional on HyperOS 1 non-Leica (Lvf/b;->Z()V)
    val exifWriteBytesMethod: Method?,      // Lvf/b;->f0([B)[B (or saveJpeg/saveAttributes fallback)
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
    val wmLocationMethods: List<Method>,    // Methods on watermark.a taking android.location.Location
    val wmClassicTextMethod: Method? = null,      // Optional classic non-Leica device watermark text getter
    val wmSaveLocUserConfigMethod: Method? = null, // Optional LO5/d;->i(Application, boolean, Location, String)V
    val wmCloudZipMethod: Method? = null,          // Optional Lcom/xiaomi/cam/watermark/a;->J()[B
    val cloudWaterSetBytesMethod: Method? = null,  // Optional Lyf/d;->h([B)V (APP5: CLOUD_WATER)
    val wmLocUtilGetNormalAddrMethod: Method? = null, // Optional LO5/d;->d(Context, Location, String)String
    val wmLocUtilGetTagAddrMethod: Method? = null,    // Optional LO5/d;->e(boolean, a, Location)String
    val wmLocUtilGetLatlngMethod: Method? = null,     // Optional LO5/d;->c()String
    val wmLocUtilPrepareMethod: Method? = null,       // Optional LO5/d;->h(Location)LO5/d$a
    val wmGeocoderUpdateMethod: Method? = null,       // Optional Lu5/c;->i(Location, boolean, String, boolean)V
    val wmSetLocationMethod: Method? = null,          // Optional Lcom/xiaomi/cam/watermark/a;->A0(Context, String, String)V
    val wmSetMixLocationMethod: Method? = null,       // Optional Lcom/xiaomi/cam/watermark/a;->F0(Context, String, String, String)V
    val wmSetTagLocationMethod: Method? = null,       // Optional Lcom/xiaomi/cam/watermark/a;->z0(Context, String)V
    val wmLegacyGeocoderUpdateMethod: Method? = null, // Optional LM1/f;->a(Location)V
    val wmLegacyGeocoderGetMethod: Method? = null,    // Optional LM1/f;->b(int, int, String)String
    val wmExifSwitchMethod: Method? = null,           // Optional Lcom/xiaomi/cam/watermark/a;->k(Z)V
    val wmSaveFontScaleMethod: Method? = null,        // Optional Lcom/xiaomi/cam/watermark/a;->P0(F)V
    val wmTextScaleField: Field? = null,              // Optional Lvs/o;->r:F
    val wmExifViewCls: Class<*>? = null,              // Optional Lvs/d; (WmExifView)
    val wmExifViewUpdateMethod: Method? = null,       // Optional Lvs/d;->o(I, String, F, I)V
    val wmMixTextViewCls: Class<*>? = null,           // Optional Lvs/l; (WmMixTextView)
    val wmLocationViewCls: Class<*>? = null,          // Optional Lvs/j; (WmLocationView)
    val wmLocationWrapMethod: Method? = null,         // Optional Lvs/j;->q(Context, String, LinkedHashMap, Lus/a$a, String)String
    val wmMixLocationWrapMethod: Method? = null,      // Optional Lvs/l;->q(Context, String, LinkedHashMap, Lus/a$a, String)String
    val wmDecorTextUpdateMethod: Method? = null,      // Optional LDs/c;->e(LCs/a;)V
    val wmLayoutCls: Class<*>? = null,                // Optional Lvs/h; (WatermarkLayout)
    val wmLayoutSerializeMethod: Method? = null,      // Optional Lvs/h;->e(JSONArray, Lss/d, LGg/Y, Path)V
    val wmPreviewRenderMethod: Method? = null,        // Optional Lcom/xiaomi/cam/watermark/b;->f(...) -> Lyu/a
    val normalLocMgrCls: Class<*>? = null,            // Optional Li6/f; (NormalLocationManager)
    val normalLocGetCurrentMethod: Method? = null,    // Optional Li6/f;->b()Location
    val normalLocGetRecordMethod: Method? = null,     // Optional Li6/f;->c()Location
    val normalLocStartMethod: Method? = null,         // Optional Li6/f;->j()V
    val normalLocStopGpsMethod: Method? = null,       // Optional Li6/f;->k()V
    val normalLocValidateMethod: Method? = null,      // Optional Li6/f;->l(Location)V
    val normalLocListenerOnChangedMethod: Method? = null // Optional Li6/f$a;->onLocationChanged(Location)V
) {
    fun hasCoreExifTargets(): Boolean {
        return exifSetAttrMethod != null && (exifWriteBytesMethod != null || exifSyncMethod != null)
    }

    fun hasAll680022300Targets(): Boolean {
        return exifSyncMethod != null &&
            exifWriteBytesMethod != null &&
            exifSetAttrMethod != null &&
            exifRemoveAttrMethod != null &&
            exifGetAttrMethod != null &&
            wmSetDeviceMethod != null &&
            wmSetMixExifMethod != null &&
            wmSetStdExifMethod != null &&
            wmEnableIconMethod != null &&
            wmModelUpdateMethod != null &&
            wmTextSerializeMethod != null &&
            wmImgSerializeMethod != null &&
            wmImgGetPathMethod != null &&
            wmImgGetDefaultPathMethod != null &&
            wmBaseGetIdMethod != null &&
            wmNativeImgLoadMethod != null &&
            wmSaveLocUserConfigMethod != null &&
            wmCloudZipMethod != null &&
            cloudWaterSetBytesMethod != null &&
            wmLocUtilGetNormalAddrMethod != null &&
            wmLocUtilGetTagAddrMethod != null &&
            wmLocUtilGetLatlngMethod != null &&
            wmGeocoderUpdateMethod != null &&
            wmSetLocationMethod != null &&
            wmSetMixLocationMethod != null &&
            wmSetTagLocationMethod != null &&
            wmExifSwitchMethod != null &&
            wmSaveFontScaleMethod != null &&
            wmTextScaleField != null &&
            wmExifViewUpdateMethod != null &&
            normalLocGetCurrentMethod != null &&
            normalLocStopGpsMethod != null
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
    private const val TARGET_680022300_VERSION_CODE = 680022300L
    private const val TARGET_680022300_VERSION_NAME = "6.8.002230.0"

    private const val KEY_CACHE_FP = "dex_cache_fingerprint_v11"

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
    private const val K_WM_CLASSIC_TEXT = "dex_wm_classic_text"
    private const val K_WM_SAVE_LOC_UC = "dex_wm_save_loc_uc"
    private const val K_WM_CLOUD_ZIP = "dex_wm_cloud_zip"
    private const val K_CLOUD_WATER_SET = "dex_cloud_water_set"
    private const val K_WM_LOC_NORMAL = "dex_wm_loc_normal"
    private const val K_WM_LOC_TAG = "dex_wm_loc_tag"
    private const val K_WM_LOC_LATLNG = "dex_wm_loc_latlng"
    private const val K_WM_LOC_PREPARE = "dex_wm_loc_prepare"
    private const val K_WM_GEOCODER_UPD = "dex_wm_geocoder_upd"
    private const val K_WM_SET_LOC = "dex_wm_set_loc"
    private const val K_WM_SET_MIX_LOC = "dex_wm_set_mix_loc"
    private const val K_WM_SET_TAG_LOC = "dex_wm_set_tag_loc"
    private const val K_WM_LEGACY_GEO_UPD = "dex_wm_legacy_geo_upd"
    private const val K_WM_LEGACY_GEO_GET = "dex_wm_legacy_geo_get"
    private const val K_WM_EXIF_SW = "dex_wm_exif_sw"
    private const val K_WM_FONT_SCALE = "dex_wm_font_scale"
    private const val K_WM_TEXT_SCALE_FIELD = "dex_wm_text_scale_field"
    private const val K_WM_EXIF_VIEW_CLS = "dex_wm_exif_view_cls"
    private const val K_WM_EXIF_VIEW_UPD = "dex_wm_exif_view_upd"
    private const val K_WM_MIX_VIEW_CLS = "dex_wm_mix_view_cls"
    private const val K_WM_LOC_VIEW_CLS = "dex_wm_loc_view_cls"
    private const val K_WM_LOC_WRAP = "dex_wm_loc_wrap"
    private const val K_WM_MIX_LOC_WRAP = "dex_wm_mix_loc_wrap"
    private const val K_WM_DECOR_TEXT_UPD = "dex_wm_decor_text_upd"
    private const val K_WM_LAYOUT_CLS = "dex_wm_layout_cls"
    private const val K_WM_LAYOUT_SER = "dex_wm_layout_ser"
    private const val K_WM_PREVIEW_RENDER = "dex_wm_preview_render"
    private const val K_NORMAL_LOC_CLS = "dex_normal_loc_cls"
    private const val K_NORMAL_LOC_GET_CUR = "dex_normal_loc_get_cur"
    private const val K_NORMAL_LOC_GET_REC = "dex_normal_loc_get_rec"
    private const val K_NORMAL_LOC_START = "dex_normal_loc_start"
    private const val K_NORMAL_LOC_STOP_GPS = "dex_normal_loc_stop_gps"
    private const val K_NORMAL_LOC_VALIDATE = "dex_normal_loc_validate"
    private const val K_NORMAL_LOC_LISTENER_CHG = "dex_normal_loc_listener_chg"
    private const val K_EXTRA_WM_FP = "dex_extra_wm_fp_v4"
    private const val K_EXTRA_MIVI_LIST = "dex_extra_mivi_methods"
    private const val K_EXTRA_SUB_SER = "dex_extra_sub_ser"
    private const val K_EXTRA_SUB_DRAW = "dex_extra_sub_draw"
    private const val K_EXTRA_SUB_LOC = "dex_extra_sub_loc"
    private const val K_EXTRA_STR_LOC = "dex_extra_str_loc"

    fun readApkIdentity(apkPath: String, packageName: String): ApkIdentity {
        var versionCode = 0L
        var versionName = ""

        runCatching {
            val atCls = Class.forName("android.app.ActivityThread")
            val app = runCatching {
                atCls.getMethod("currentApplication").invoke(null) as? android.app.Application
            }.getOrNull()
            val ctx = app ?: runCatching {
                val at = atCls.getMethod("currentActivityThread").invoke(null)
                at?.let { atCls.getMethod("getSystemContext").invoke(it) as? Context }
            }.getOrNull()
            val pi = ctx?.packageManager?.getPackageInfo(packageName, 0)
            if (pi != null) {
                versionCode = pi.longVersionCode
                versionName = pi.versionName.orEmpty()
            }
        }

        val apkFile = File(apkPath)
        val length = runCatching { apkFile.length() }.getOrDefault(0L)
        val lastModified = runCatching { apkFile.lastModified() }.getOrDefault(0L)
        var dexCrc = 0L

        runCatching {
            ZipFile(apkPath).use { zip ->
                dexCrc = zip.getEntry("classes.dex")?.crc ?: 0L
                if (versionCode <= 0L || versionName.isEmpty()) {
                    val manifestEntry = zip.getEntry("AndroidManifest.xml")
                    if (manifestEntry != null) {
                        val manifestBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
                        val (parsedCode, parsedName) = parseVersionFromManifestXml(manifestBytes)
                        if (versionCode <= 0L && parsedCode > 0L) versionCode = parsedCode
                        if (versionName.isEmpty() && parsedName.isNotEmpty()) versionName = parsedName
                    }
                }
            }
        }

        val fingerprint = buildString {
            if (versionCode > 0L) append("vc").append(versionCode)
            if (length > 0L) {
                if (isNotEmpty()) append('_')
                append("len").append(length)
            }
            if (lastModified != 0L) {
                if (isNotEmpty()) append('_')
                append("ts").append(lastModified)
            }
            if (dexCrc != 0L) {
                if (isNotEmpty()) append('_')
                append("crc").append(dexCrc)
            }
        }

        return ApkIdentity(versionCode, versionName, fingerprint)
    }

    private fun parseVersionFromManifestXml(bytes: ByteArray): Pair<Long, String> {
        if (bytes.size < 8) return 0L to ""
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = buf.getShort(0).toInt() and 0xFFFF
        val rootHdrSize = buf.getShort(2).toInt() and 0xFFFF
        if (rootType != 0x0003 || rootHdrSize < 8) return 0L to ""

        var pos = rootHdrSize
        var strings: List<String> = emptyList()
        var resIds = IntArray(0)
        var vcLow = -1L
        var vcMajor = 0L
        var vName = ""

        while (pos + 8 <= bytes.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val hdrSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > bytes.size) break

            when (type) {
                0x0001 -> { // RES_XML_STRING_POOL_TYPE
                    if (pos + 28 <= pos + chunkSize) {
                        val strCount = buf.getInt(pos + 8)
                        val flags = buf.getInt(pos + 16)
                        val stringsStart = buf.getInt(pos + 20)
                        val isUtf8 = (flags and 0x100) != 0
                        val dataBase = pos + stringsStart
                        val list = ArrayList<String>(strCount.coerceIn(0, 4096))
                        for (i in 0 until strCount) {
                            val offPos = pos + hdrSize + i * 4
                            if (offPos + 4 > pos + chunkSize) break
                            var p = dataBase + buf.getInt(offPos)
                            if (p < dataBase || p >= pos + chunkSize) {
                                list.add("")
                                continue
                            }
                            if (isUtf8) {
                                val c0 = bytes[p++].toInt() and 0xFF
                                if ((c0 and 0x80) != 0) p++
                                if (p >= pos + chunkSize) {
                                    list.add("")
                                    continue
                                }
                                val b0 = bytes[p++].toInt() and 0xFF
                                val byteLen = if ((b0 and 0x80) != 0 && p < pos + chunkSize) {
                                    ((b0 and 0x7F) shl 8) or (bytes[p++].toInt() and 0xFF)
                                } else {
                                    b0
                                }
                                if (p + byteLen <= pos + chunkSize) {
                                    list.add(String(bytes, p, byteLen, Charsets.UTF_8))
                                } else {
                                    list.add("")
                                }
                            } else {
                                if (p + 2 > pos + chunkSize) {
                                    list.add("")
                                    continue
                                }
                                val u0 = buf.getShort(p).toInt() and 0xFFFF
                                p += 2
                                val charLen = if ((u0 and 0x8000) != 0 && p + 2 <= pos + chunkSize) {
                                    val u1 = buf.getShort(p).toInt() and 0xFFFF
                                    p += 2
                                    ((u0 and 0x7FFF) shl 16) or u1
                                } else {
                                    u0
                                }
                                val byteLen = charLen * 2
                                if (p + byteLen <= pos + chunkSize) {
                                    list.add(String(bytes, p, byteLen, Charsets.UTF_16LE))
                                } else {
                                    list.add("")
                                }
                            }
                        }
                        strings = list
                    }
                }
                0x0180 -> { // RES_XML_RESOURCE_MAP_TYPE
                    val count = (chunkSize - hdrSize) / 4
                    if (count > 0 && pos + hdrSize + count * 4 <= pos + chunkSize) {
                        resIds = IntArray(count) { idx -> buf.getInt(pos + hdrSize + idx * 4) }
                    }
                }
                0x0102 -> { // RES_XML_START_ELEMENT_TYPE
                    if (pos + hdrSize + 14 <= pos + chunkSize) {
                        val elemNameIdx = buf.getInt(pos + hdrSize + 4)
                        val elemName = strings.getOrNull(elemNameIdx)
                        if (elemName == "manifest") {
                            val attrStart = buf.getShort(pos + hdrSize + 8).toInt() and 0xFFFF
                            val attrSize = buf.getShort(pos + hdrSize + 10).toInt() and 0xFFFF
                            val attrCount = buf.getShort(pos + hdrSize + 12).toInt() and 0xFFFF
                            if (attrSize >= 20) {
                                for (k in 0 until attrCount) {
                                    val aPos = pos + hdrSize + attrStart + k * attrSize
                                    if (aPos + 20 > pos + chunkSize) break
                                    val nameIdx = buf.getInt(aPos + 4)
                                    val rawIdx = buf.getInt(aPos + 8)
                                    val dataType = bytes[aPos + 15].toInt() and 0xFF
                                    val data = buf.getInt(aPos + 16)
                                    val resId = if (nameIdx in resIds.indices) resIds[nameIdx] else 0
                                    val attrName = strings.getOrNull(nameIdx)
                                    if (resId == 0x0101021b || attrName == "versionCode") {
                                        if (dataType == 0x10 || dataType == 0x11) {
                                            vcLow = data.toLong() and 0xFFFFFFFFL
                                        }
                                    } else if (resId == 0x01010576 || attrName == "versionCodeMajor") {
                                        if (dataType == 0x10 || dataType == 0x11) {
                                            vcMajor = data.toLong() and 0xFFFFFFFFL
                                        }
                                    } else if (resId == 0x0101021c || attrName == "versionName") {
                                        vName = if (dataType == 0x03) {
                                            strings.getOrNull(data).orEmpty()
                                        } else {
                                            strings.getOrNull(rawIdx).orEmpty()
                                        }
                                    }
                                }
                            }
                            break
                        }
                    }
                }
            }
            pos += chunkSize
        }

        val fullVc = if (vcLow >= 0L) (vcMajor shl 32) or vcLow else 0L
        return fullVc to vName
    }

    fun resolve(
        apkPath: String,
        identity: ApkIdentity,
        classLoader: ClassLoader,
        cachePrefs: SharedPreferences?
    ): ResolvedTargets {
        // 1. Instant fast-path reflection only when MiuiCamera 6.8.002230.0 is verified AND all signatures match
        val isKnown680022300 = identity.versionCode == TARGET_680022300_VERSION_CODE ||
            identity.versionName == TARGET_680022300_VERSION_NAME
        if (isKnown680022300) {
            val fast = resolveKnown680022300(classLoader)
            if (fast.hasAll680022300Targets()) {
                Log.i(TAG, "Resolved all targets via fast-path reflection (MiuiCamera 6.8.002230.0)")
                return fast
            }
        }

        // 2. Try cached mapping keyed by APK fingerprint (works for both Leica & non-Leica builds)
        if (cachePrefs != null &&
            identity.fingerprint.isNotEmpty() &&
            cachePrefs.getString(KEY_CACHE_FP, "") == identity.fingerprint
        ) {
            val cached = loadFromCache(cachePrefs, classLoader)
            if (cached != null && cached.hasCoreExifTargets()) {
                Log.i(TAG, "Loaded cached hook targets for ${identity.fingerprint}")
                return cached
            }
        }

        // 3. Dynamic DexKit scan by stable string anchors with per-hook graceful degradation
        return scanWithDexKit(apkPath, classLoader, cachePrefs, identity)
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
        val wmExifViewCls = runCatching { cl.loadClass("vs.d") }.getOrNull()
        val wmMixTextViewCls = runCatching { cl.loadClass("vs.l") }.getOrNull()
        val wmLocationViewCls = runCatching { cl.loadClass("vs.j") }.getOrNull()
        val wmLayoutCls = runCatching { cl.loadClass("vs.h") }.getOrNull()
        val wmPreviewCls = runCatching { cl.loadClass("com.xiaomi.cam.watermark.b") }.getOrNull()
        val decorTextCls = runCatching { cl.loadClass("Ds.c") }.getOrNull()
        val decorBeanCls = runCatching { cl.loadClass("Cs.a") }.getOrNull()
        val locUtilCls = runCatching { cl.loadClass("O5.d") }.getOrNull()
        val wmGeocoderCls = runCatching { cl.loadClass("u5.c") }.getOrNull()
        val legacyGeocoderCls = runCatching { cl.loadClass("M1.f") }.getOrNull()
        val cloudWaterCls = runCatching { cl.loadClass("yf.d") }.getOrNull()
        val normalLocMgrCls = runCatching { cl.loadClass("i6.f") }.getOrNull()
        val normalLocListenerCls = runCatching { cl.loadClass("i6.f\$a") }.getOrNull()

        val wmTextSer = findWmSerializeMethod(wmTextBaseCls, "e")
        val wmImgSer = findWmSerializeMethod(wmImgCls, "e")

        return ResolvedTargets(
            exifSyncMethod = exifCls?.findDeclaredWithReturn("Z", Void.TYPE),
            exifWriteBytesMethod = exifCls?.findDeclaredWithReturn("f0", ByteArray::class.java, ByteArray::class.java),
            exifSetAttrMethod = exifCls?.findDeclaredWithReturn("U", Void.TYPE, String::class.java, String::class.java),
            exifRemoveAttrMethod = exifCls?.findDeclaredWithReturn("N", Void.TYPE, String::class.java),
            exifGetAttrMethod = exifCls?.findDeclaredWithReturn("f", String::class.java, String::class.java),
            wmCls = wmCls,
            wmModelCls = wmModelCls,
            wmTextBaseCls = wmTextBaseCls,
            wmImgCls = wmImgCls,
            wmBaseCls = wmBaseCls,
            wmNativeCls = wmNativeCls,
            wmSetDeviceMethod = wmCls?.findDeclaredWithReturn(
                "J0",
                Void.TYPE,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            ),
            wmSetMixExifMethod = wmCls?.findDeclaredWithReturn(
                "E0",
                Void.TYPE,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                String::class.java,
                Float::class.javaPrimitiveType!!
            ),
            wmSetStdExifMethod = wmCls?.findDeclaredWithReturn(
                "v0",
                Void.TYPE,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                Float::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            ),
            wmEnableIconMethod = wmCls?.findDeclaredWithReturn(
                "g",
                Void.TYPE,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            ),
            wmModelUpdateMethod = wmModelCls?.findDeclaredWithReturn(
                "o",
                Void.TYPE,
                String::class.java,
                String::class.java,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!
            ),
            wmTextSerializeMethod = wmTextSer,
            wmImgSerializeMethod = wmImgSer,
            wmImgGetPathMethod = wmImgCls?.findDeclaredWithReturn("i", String::class.java),
            wmImgGetDefaultPathMethod = wmImgCls?.findDeclaredWithReturn("j", String::class.java),
            wmBaseGetIdMethod = wmBaseCls?.findDeclaredWithReturn("h", String::class.java),
            wmNativeImgLoadMethod = wmNativeCls?.findDeclaredWithReturn("f", Void.TYPE, Context::class.java, String::class.java),
            wmRenderEntryMethods = collectRenderEntryMethods(wmCls),
            wmCanvasDrawMethods = collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls),
            wmLocationMethods = collectLocationMethods(wmCls),
            wmClassicTextMethod = null,
            wmSaveLocUserConfigMethod = locUtilCls?.findDeclaredWithReturn(
                "i",
                Void.TYPE,
                Application::class.java,
                Boolean::class.javaPrimitiveType!!,
                Location::class.java,
                String::class.java
            ),
            wmCloudZipMethod = wmCls?.findDeclaredWithReturn("J", ByteArray::class.java),
            cloudWaterSetBytesMethod = cloudWaterCls?.findDeclaredWithReturn(
                "h",
                Void.TYPE,
                ByteArray::class.java
            ),
            wmLocUtilGetNormalAddrMethod = locUtilCls?.findDeclaredWithReturn(
                "d",
                String::class.java,
                Context::class.java,
                Location::class.java,
                String::class.java
            ),
            wmLocUtilGetTagAddrMethod = if (wmCls != null) {
                locUtilCls?.findDeclaredWithReturn(
                    "e",
                    String::class.java,
                    Boolean::class.javaPrimitiveType!!,
                    wmCls,
                    Location::class.java
                )
            } else null,
            wmLocUtilGetLatlngMethod = locUtilCls?.findDeclaredWithReturn("c", String::class.java),
            wmLocUtilPrepareMethod = locUtilCls?.declaredMethods?.singleOrNull { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Location::class.java &&
                    m.returnType != Void.TYPE &&
                    m.returnType != String::class.java
            }?.apply { isAccessible = true },
            wmGeocoderUpdateMethod = wmGeocoderCls?.findDeclaredWithReturn(
                "i",
                Void.TYPE,
                Location::class.java,
                Boolean::class.javaPrimitiveType!!,
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            ),
            wmSetLocationMethod = wmCls?.findDeclaredWithReturn(
                "A0",
                Void.TYPE,
                Context::class.java,
                String::class.java,
                String::class.java
            ),
            wmSetMixLocationMethod = wmCls?.findDeclaredWithReturn(
                "F0",
                Void.TYPE,
                Context::class.java,
                String::class.java,
                String::class.java,
                String::class.java
            ),
            wmSetTagLocationMethod = wmCls?.findDeclaredWithReturn(
                "z0",
                Void.TYPE,
                Context::class.java,
                String::class.java
            ),
            wmLegacyGeocoderUpdateMethod = legacyGeocoderCls?.findDeclaredWithReturn(
                "a",
                Void.TYPE,
                Location::class.java
            ),
            wmLegacyGeocoderGetMethod = legacyGeocoderCls?.findDeclaredWithReturn(
                "b",
                String::class.java,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java
            ),
            wmExifSwitchMethod = wmCls?.findDeclaredWithReturn(
                "k",
                Void.TYPE,
                Boolean::class.javaPrimitiveType!!
            ),
            wmSaveFontScaleMethod = wmCls?.findDeclaredWithReturn(
                "P0",
                Void.TYPE,
                Float::class.javaPrimitiveType!!
            ),
            wmTextScaleField = wmTextBaseCls?.findDeclaredFieldOfType("r", Float::class.javaPrimitiveType!!)
                ?: resolveWmTextScaleField(wmTextBaseCls, wmModelCls),
            wmExifViewCls = wmExifViewCls,
            wmExifViewUpdateMethod = wmExifViewCls?.findDeclaredWithReturn(
                "o",
                Void.TYPE,
                Int::class.javaPrimitiveType!!,
                String::class.java,
                Float::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            ),
            wmMixTextViewCls = wmMixTextViewCls,
            wmLocationViewCls = wmLocationViewCls,
            wmLocationWrapMethod = findWmLocationWrapMethod(wmLocationViewCls),
            wmMixLocationWrapMethod = findWmLocationWrapMethod(wmMixTextViewCls),
            wmDecorTextUpdateMethod = if (decorTextCls != null && decorBeanCls != null) {
                decorTextCls.findDeclaredWithReturn("e", Void.TYPE, decorBeanCls)
            } else null,
            wmLayoutCls = wmLayoutCls,
            wmLayoutSerializeMethod = findWmSerializeMethod(wmLayoutCls, "e"),
            wmPreviewRenderMethod = findWmPreviewRenderMethod(wmPreviewCls),
            normalLocMgrCls = normalLocMgrCls,
            normalLocGetCurrentMethod = normalLocMgrCls?.findDeclaredWithReturn("b", Location::class.java),
            normalLocGetRecordMethod = normalLocMgrCls?.findDeclaredWithReturn("c", Location::class.java),
            normalLocStartMethod = normalLocMgrCls?.findDeclaredWithReturn("j", Void.TYPE),
            normalLocStopGpsMethod = normalLocMgrCls?.findDeclaredWithReturn("k", Void.TYPE),
            normalLocValidateMethod = normalLocMgrCls?.findDeclaredWithReturn("l", Void.TYPE, Location::class.java),
            normalLocListenerOnChangedMethod = normalLocListenerCls?.findDeclaredWithReturn(
                "onLocationChanged",
                Void.TYPE,
                Location::class.java
            )
        )
    }

    private fun findWmPreviewRenderMethod(cls: Class<*>?): Method? {
        if (cls == null) return null
        return cls.declaredMethods.firstOrNull { m ->
            !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) &&
                m.returnType != Void.TYPE &&
                m.parameterTypes.size == 13 &&
                m.parameterTypes[0] == Context::class.java &&
                m.parameterTypes[1] == Bitmap::class.java
        }?.apply { isAccessible = true }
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

    private fun findWmLocationWrapMethod(cls: Class<*>?): Method? {
        if (cls == null) return null
        return cls.declaredMethods.firstOrNull { m ->
            !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) &&
                m.returnType == String::class.java &&
                m.parameterTypes.size == 5 &&
                m.parameterTypes[0] == Context::class.java &&
                m.parameterTypes[1] == String::class.java &&
                m.parameterTypes[4] == String::class.java
        }?.apply { isAccessible = true }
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
        identity: ApkIdentity
    ): ResolvedTargets {
        return try {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
                // Group 1: Core EXIF (must work independently even if Leica/XiaomiInfo hooks are absent)
                val setAttrMatches = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("setAttribute overrun IFD length tag = ")
                            paramTypes("java.lang.String", "java.lang.String")
                            returnType = "void"
                        }
                    }.toList()
                }.getOrDefault(emptyList())

                val writeMatches = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("writeExifSegment error ")
                            paramTypes("byte[]")
                        }
                    }.toList()
                }.getOrDefault(emptyList()).ifEmpty {
                    runCatching {
                        bridge.findMethod {
                            matcher {
                                usingStrings("writeExifSegment error ")
                            }
                        }.toList()
                    }.getOrDefault(emptyList())
                }

                val syncMatches = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("XiaomiInfo")
                            paramCount = 0
                            returnType = "void"
                        }
                    }.toList()
                }.getOrDefault(emptyList())

                val exifClassName = setAttrMatches.firstOrNull { s ->
                    writeMatches.any { it.declaredClassName == s.declaredClassName }
                }?.declaredClassName
                    ?: setAttrMatches.firstOrNull()?.declaredClassName
                    ?: writeMatches.firstOrNull()?.declaredClassName
                    ?: syncMatches.firstOrNull()?.declaredClassName

                val exifCls = exifClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val setAttrMethod = runCatching {
                    val md = setAttrMatches.firstOrNull { it.declaredClassName == exifClassName }
                        ?: setAttrMatches.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val writeMethod = runCatching {
                    val md = writeMatches.firstOrNull { it.declaredClassName == exifClassName }
                        ?: writeMatches.firstOrNull()
                        ?: if (exifClassName != null) {
                            bridge.findMethod {
                                matcher {
                                    declaredClass = exifClassName
                                    usingStrings("saveJpegAttributes starting with")
                                }
                            }.firstOrNull() ?: bridge.findMethod {
                                matcher {
                                    declaredClass = exifClassName
                                    usingStrings("Failed to save new file. Original file is stored in ")
                                    paramCount = 0
                                    returnType = "void"
                                }
                            }.firstOrNull()
                        } else null
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                // Optional on HyperOS 1 non-Leica builds
                val syncMethod = runCatching {
                    val md = syncMatches.firstOrNull { it.declaredClassName == exifClassName }
                        ?: syncMatches.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val getAttrMethod = runCatching {
                    if (exifClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = exifClassName
                            usingStrings("tag shouldn't be null")
                            paramTypes("java.lang.String")
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            declaredClass = exifClassName
                            usingStrings("GPSTimeStamp")
                            paramTypes("java.lang.String")
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                        ?: exifCls?.findDeclaredWithReturn("f", String::class.java, String::class.java)
                        ?: exifCls?.declaredMethods?.singleOrNull { m ->
                            m.returnType == String::class.java &&
                                m.parameterTypes.size == 1 &&
                                m.parameterTypes[0] == String::class.java
                        }?.apply { isAccessible = true }
                }.getOrNull()

                val removeAttrMethod = runCatching {
                    if (exifCls == null || exifClassName == null) return@runCatching null
                    val loadPathNames = bridge.findMethod {
                        matcher {
                            declaredClass = exifClassName
                            usingStrings("filename cannot be null")
                            paramTypes("java.lang.String")
                            returnType = "void"
                        }
                    }.mapNotNull { runCatching { it.getMethodInstance(cl).name }.getOrNull() }.toSet()

                    val candidates = exifCls.declaredMethods.filter { m ->
                        m.returnType == Void.TYPE &&
                            m.parameterTypes.size == 1 &&
                            m.parameterTypes[0] == String::class.java &&
                            m.name !in loadPathNames
                    }
                    (candidates.firstOrNull { it.name == "N" } ?: candidates.singleOrNull())
                        ?.apply { isAccessible = true }
                }.getOrNull()

                // Group 2: Leica / MIVI Watermark (all optional; isolate every lookup independently)
                val wmDevData = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("deviceLogo", "deviceName")
                            paramTypes("java.lang.String", "java.lang.String", "boolean")
                            returnType = "void"
                        }
                    }.firstOrNull()
                }.getOrNull()

                val wmMixData = runCatching {
                    bridge.findMethod {
                        matcher {
                            wmDevData?.declaredClassName?.let { declaredClass = it }
                            usingStrings("updateMixTextExifString start: ")
                            paramTypes("int", "int", "java.lang.String", "java.lang.String", "float")
                            returnType = "void"
                        }
                    }.firstOrNull()
                }.getOrNull()

                val wmIconData = runCatching {
                    bridge.findMethod {
                        matcher {
                            (wmDevData?.declaredClassName ?: wmMixData?.declaredClassName)?.let { declaredClass = it }
                            usingStrings("mi_logo", "mi_logo_switch")
                            paramTypes("java.lang.String", "java.lang.String", "boolean")
                            returnType = "void"
                        }
                    }.firstOrNull()
                }.getOrNull()

                val wmClassName = wmDevData?.declaredClassName
                    ?: wmMixData?.declaredClassName
                    ?: wmIconData?.declaredClassName
                val wmCls = wmClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val wmStdMethod = runCatching {
                    wmCls?.declaredMethods?.firstOrNull { m ->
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
                }.getOrNull()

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

                val wmImgSerData = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("imageMiviPath", "imagePathDefault")
                            paramCount = 4
                            returnType = "void"
                        }
                    }.firstOrNull()
                }.getOrNull()

                val wmImgCls = wmImgSerData?.declaredClassName?.let {
                    runCatching { cl.loadClass(it) }.getOrNull()
                }
                val wmBaseCls = wmImgCls?.superclass?.takeIf { it != Any::class.java }
                val wmTextBaseCls = wmModelCls?.superclass?.takeIf { it != Any::class.java && it != wmBaseCls }

                val wmNativeLoadData = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("native_device_logo", "native_leica_logo")
                            paramTypes("android.content.Context", "java.lang.String")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("native_device_logo")
                            paramTypes("android.content.Context", "java.lang.String")
                            returnType = "void"
                        }
                    }.singleOrNull()
                }.getOrNull()

                val wmNativeCls = wmNativeLoadData?.declaredClassName?.let {
                    runCatching { cl.loadClass(it) }.getOrNull()
                }

                val wmDevMethod = runCatching { wmDevData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()
                val wmMixMethod = runCatching { wmMixData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()
                val wmIconMethod = runCatching { wmIconData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()
                val wmModelUpdMethod = runCatching { wmModelUpdData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()
                val wmTextSerMethod = runCatching { findWmSerializeMethod(wmTextBaseCls, "e") }.getOrNull()
                val wmImgSerMethod = runCatching { wmImgSerData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()
                val wmNativeLoadMethod = runCatching { wmNativeLoadData?.getMethodInstance(cl)?.apply { isAccessible = true } }.getOrNull()

                val wmImgGetPath = wmImgCls?.findDeclaredWithReturn("i", String::class.java)
                val wmImgGetDefaultPath = wmImgCls?.findDeclaredWithReturn("j", String::class.java)
                val wmBaseGetId = wmBaseCls?.findDeclaredWithReturn("h", String::class.java)

                val wmRenderEntryMethods = runCatching { collectRenderEntryMethods(wmCls) }.getOrDefault(emptyList())
                val wmCanvasDrawMethods = runCatching {
                    collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls)
                }.getOrDefault(emptyList())
                val wmLocationMethods = runCatching { collectLocationMethods(wmCls) }.getOrDefault(emptyList())

                // Group 3: Classic non-Leica device watermark text (optional, strict single-match)
                val wmClassicTextMethod = runCatching {
                    resolveClassicWatermarkTextMethod(bridge, cl)
                }.getOrNull()

                // Group 4: CLOUD_WATER / userConfig.json GPS sanitizers (all optional on non-Leica builds)
                val wmSaveLocUserConfigMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings(
                                "location_data_latlng",
                                "location_data_address",
                                "location_data_complete_address"
                            )
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("saveLocationDataToUserConfig->isAllowShowLocation->")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmCloudZipMethod = runCatching {
                    val md = (if (wmClassName != null) {
                        bridge.findMethod {
                            matcher {
                                declaredClass = wmClassName
                                usingStrings("userData/current")
                                paramCount = 0
                                returnType = "byte[]"
                            }
                        }.firstOrNull()
                    } else null) ?: bridge.findMethod {
                        matcher {
                            usingStrings("userData/current", "targetPath")
                            paramCount = 0
                            returnType = "byte[]"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val cloudWaterSetBytesMethod = runCatching {
                    val cwClassName = bridge.findMethod {
                        matcher {
                            usingStrings("CloudWaterIdentifier")
                            paramCount = 0
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()?.declaredClassName
                        ?: bridge.findMethod {
                            matcher {
                                usingStrings(listOf("CLOUD_WATER"), StringMatchType.Contains, false)
                            }
                        }.firstOrNull()?.declaredClassName
                    val cwCls = cwClassName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
                    cwCls?.declaredMethods?.singleOrNull { m ->
                        !Modifier.isStatic(m.modifiers) &&
                            !Modifier.isAbstract(m.modifiers) &&
                            !Modifier.isNative(m.modifiers) &&
                            m.returnType == Void.TYPE &&
                            m.parameterTypes.size == 1 &&
                            m.parameterTypes[0] == ByteArray::class.java
                    }?.apply { isAccessible = true }
                }.getOrNull()

                // Group 5: Watermark Location / Geocoder resolution (all optional, isolated per lookup)
                val wmLocUtilGetNormalAddrMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("getNormalLocationAddress is hitTargetAddressCache.")
                            paramTypes("android.content.Context", "android.location.Location", "java.lang.String")
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmLocUtilGetTagAddrMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("getTagLocationAddress is hitTargetAddressCache.")
                            paramCount = 3
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val locUtilCls = wmLocUtilGetNormalAddrMethod?.declaringClass
                    ?: wmSaveLocUserConfigMethod?.declaringClass
                    ?: wmLocUtilGetTagAddrMethod?.declaringClass

                val wmLocUtilGetLatlngMethod = runCatching {
                    locUtilCls?.declaredMethods?.singleOrNull { m ->
                        m.returnType == String::class.java && m.parameterTypes.isEmpty()
                    }?.apply { isAccessible = true }
                }.getOrNull()

                val wmLocUtilPrepareMethod = runCatching {
                    locUtilCls?.declaredMethods?.singleOrNull { m ->
                        !Modifier.isStatic(m.modifiers) &&
                            m.parameterTypes.size == 1 &&
                            m.parameterTypes[0] == Location::class.java &&
                            m.returnType != Void.TYPE &&
                            m.returnType != String::class.java
                    }?.apply { isAccessible = true }
                }.getOrNull()

                val wmGeocoderUpdateMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("updateLocationAddress start", "getFromLocationForBiz: the size of allAddress from Geocoder is ")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("WatermarkGeocoder", "updateLocationAddress start")
                            paramTypes("android.location.Location", "boolean", "java.lang.String", "boolean")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmSetLocationMethod = runCatching {
                    if (wmClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("locationLatlng", "locationAddress")
                            paramTypes("android.content.Context", "java.lang.String", "java.lang.String")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmSetMixLocationMethod = runCatching {
                    if (wmClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("locationLatlng", "locationAddress", ", targetMixTextOption->")
                            paramTypes("android.content.Context", "java.lang.String", "java.lang.String", "java.lang.String")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmSetTagLocationMethod = runCatching {
                    if (wmClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("location_address_type", "setLocationAddressType: ")
                            paramTypes("android.content.Context", "java.lang.String")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmLegacyGeocoderUpdateMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("GeocoderManager", "[getDataFromGeocoder] start")
                            paramTypes("android.location.Location")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmLegacyGeocoderGetMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("GeocoderManager", "In 3 min do not fresh the location list")
                            paramTypes("int", "int", "java.lang.String")
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                // Group 6: Watermark EXIF switch, Exif/MixText views & Model text scale (all optional)
                val wmExifSwitchMethod = runCatching {
                    if (wmClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("saveExifSwitch: ", "exif_switch")
                            paramTypes("boolean")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("exif_switch")
                            paramTypes("boolean")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmSaveFontScaleMethod = runCatching {
                    if (wmClassName == null) return@runCatching null
                    val md = bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("saveFontScale: ", "font_scale")
                            paramTypes("float")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            declaredClass = wmClassName
                            usingStrings("font_scale")
                            paramTypes("float")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmTextScaleField = runCatching {
                    resolveWmTextScaleField(wmTextBaseCls, wmModelCls)
                }.getOrNull()

                val wmExifViewUpdData = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("updateExifString start: ")
                            paramTypes("int", "java.lang.String", "float", "int")
                            returnType = "void"
                        }
                    }.firstOrNull()
                }.getOrNull()

                val wmExifViewClsName = wmExifViewUpdData?.declaredClassName ?: runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("WmExifView")
                            paramCount = 0
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()?.declaredClassName
                }.getOrNull()

                val wmExifViewCls = wmExifViewClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val wmExifViewUpdateMethod = runCatching {
                    wmExifViewUpdData?.getMethodInstance(cl)?.apply { isAccessible = true }
                        ?: wmExifViewCls?.declaredMethods?.firstOrNull { m ->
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
                }.getOrNull()

                val wmMixTextViewClsName = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("WmMixTextView")
                            paramCount = 0
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()?.declaredClassName
                }.getOrNull()

                val wmMixTextViewCls = wmMixTextViewClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }

                val wmLocationViewClsName = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("WmLocationView")
                            paramCount = 0
                            returnType = "java.lang.String"
                        }
                    }.firstOrNull()?.declaredClassName
                }.getOrNull()

                val wmLocationViewCls = wmLocationViewClsName?.let { runCatching { cl.loadClass(it) }.getOrNull() }
                val wmLocationWrapMethod = findWmLocationWrapMethod(wmLocationViewCls)
                val wmMixLocationWrapMethod = findWmLocationWrapMethod(wmMixTextViewCls)

                val wmDecorTextUpdateMethod = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("DEVICE_NAME", "FOCAL", "APERTURE", "ISO", "EXPOSURE")
                            paramCount = 1
                            returnType = "void"
                        }
                    }.firstOrNull()?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val wmLayoutSerMethod = runCatching {
                    bridge.findMethod {
                        matcher {
                            usingStrings("WatermarkLayout")
                            paramCount = 4
                            returnType = "void"
                        }
                    }.mapNotNull { md ->
                        runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                    }.firstOrNull { m ->
                        !Modifier.isStatic(m.modifiers) &&
                            m.parameterTypes.any { it == JSONArray::class.java }
                    }
                }.getOrNull()
                val wmLayoutCls = wmLayoutSerMethod?.declaringClass

                val wmPreviewRenderMethod = runCatching {
                    val hits = bridge.findMethod {
                        matcher {
                            usingStrings("WatermarkProcessor", "Unknown wmView type: ")
                            paramCount = 13
                        }
                    }.ifEmpty {
                        bridge.findMethod {
                            matcher {
                                usingStrings("WatermarkProcessor")
                                paramCount = 13
                            }
                        }
                    }
                    hits.mapNotNull { md ->
                        runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                    }.firstOrNull { m ->
                        !Modifier.isStatic(m.modifiers) &&
                            !Modifier.isAbstract(m.modifiers) &&
                            m.returnType != Void.TYPE &&
                            m.parameterTypes.size == 13 &&
                            m.parameterTypes[0] == Context::class.java &&
                            m.parameterTypes[1] == Bitmap::class.java
                    }
                }.getOrNull()

                // Group 7: NormalLocationManager (Li6/f & Li6/f$a) — all optional, graceful null fallback
                val normalLocStopGpsMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "stopReceivingGPSLocationUpdates")
                            paramCount = 0
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("stopReceivingGPSLocationUpdates")
                            paramCount = 0
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val normalLocStartMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "startReceivingLocationUpdates")
                            paramCount = 0
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("startReceivingLocationUpdates")
                            paramCount = 0
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val normalLocValidateMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "validateLocation: modify to now from ")
                            paramTypes("android.location.Location")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("validateLocation: modify to now from ")
                            paramTypes("android.location.Location")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val normalLocGetCurrentMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "No location received yet. cache location is ")
                            paramCount = 0
                            returnType = "android.location.Location"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "get current location, it is from [")
                            paramCount = 0
                            returnType = "android.location.Location"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                }.getOrNull()

                val normalLocMgrCls = normalLocStopGpsMethod?.declaringClass
                    ?: normalLocGetCurrentMethod?.declaringClass
                    ?: normalLocStartMethod?.declaringClass
                    ?: normalLocValidateMethod?.declaringClass

                val normalLocGetRecordMethod = runCatching {
                    val clsName = normalLocMgrCls?.name ?: return@runCatching null
                    val curName = normalLocGetCurrentMethod?.name ?: return@runCatching null
                    bridge.findMethod {
                        matcher {
                            declaredClass = clsName
                            paramCount = 0
                            returnType = "android.location.Location"
                            addInvoke {
                                declaredClass = clsName
                                name = curName
                            }
                        }
                    }.mapNotNull { md ->
                        runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                    }.firstOrNull { m ->
                        !Modifier.isStatic(m.modifiers) && m != normalLocGetCurrentMethod
                    }
                }.getOrNull()

                val normalLocListenerOnChangedMethod = runCatching {
                    val md = bridge.findMethod {
                        matcher {
                            usingStrings("NormalLocationManager", "Got first location, it is from ")
                            paramTypes("android.location.Location")
                            returnType = "void"
                        }
                    }.firstOrNull() ?: bridge.findMethod {
                        matcher {
                            usingStrings("Got first location, it is from ")
                            paramTypes("android.location.Location")
                            returnType = "void"
                        }
                    }.firstOrNull()
                    md?.getMethodInstance(cl)?.apply { isAccessible = true }
                        ?: normalLocMgrCls?.declaredFields?.firstNotNullOfOrNull { f ->
                            val comp = f.type.takeIf { it.isArray }?.componentType
                            if (comp != null && LocationListener::class.java.isAssignableFrom(comp)) {
                                comp.findDeclaredWithReturn("onLocationChanged", Void.TYPE, Location::class.java)
                            } else null
                        }
                }.getOrNull()

                if (cachePrefs != null &&
                    identity.fingerprint.isNotEmpty() &&
                    exifClassName != null &&
                    setAttrMethod != null &&
                    (writeMethod != null || syncMethod != null)
                ) {
                    runCatching {
                        cachePrefs.edit()
                            .putString(KEY_CACHE_FP, identity.fingerprint)
                            .putString(K_EXIF_CLS, exifClassName)
                            .putString(K_EXIF_SYNC, syncMethod?.name ?: "")
                            .putString(K_EXIF_WRITE, serializeMethods(listOfNotNull(writeMethod)))
                            .putString(K_EXIF_SET, setAttrMethod.name)
                            .putString(K_EXIF_REM, removeAttrMethod?.name ?: "")
                            .putString(K_EXIF_GET, getAttrMethod?.name ?: "")
                            .putString(K_WM_CLS, wmClassName ?: "")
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
                            .putString(K_WM_CLASSIC_TEXT, serializeMethods(listOfNotNull(wmClassicTextMethod)))
                            .putString(K_WM_SAVE_LOC_UC, serializeMethods(listOfNotNull(wmSaveLocUserConfigMethod)))
                            .putString(K_WM_CLOUD_ZIP, serializeMethods(listOfNotNull(wmCloudZipMethod)))
                            .putString(K_CLOUD_WATER_SET, serializeMethods(listOfNotNull(cloudWaterSetBytesMethod)))
                            .putString(K_WM_LOC_NORMAL, serializeMethods(listOfNotNull(wmLocUtilGetNormalAddrMethod)))
                            .putString(K_WM_LOC_TAG, serializeMethods(listOfNotNull(wmLocUtilGetTagAddrMethod)))
                            .putString(K_WM_LOC_LATLNG, serializeMethods(listOfNotNull(wmLocUtilGetLatlngMethod)))
                            .putString(K_WM_LOC_PREPARE, serializeMethods(listOfNotNull(wmLocUtilPrepareMethod)))
                            .putString(K_WM_GEOCODER_UPD, serializeMethods(listOfNotNull(wmGeocoderUpdateMethod)))
                            .putString(K_WM_SET_LOC, serializeMethods(listOfNotNull(wmSetLocationMethod)))
                            .putString(K_WM_SET_MIX_LOC, serializeMethods(listOfNotNull(wmSetMixLocationMethod)))
                            .putString(K_WM_SET_TAG_LOC, serializeMethods(listOfNotNull(wmSetTagLocationMethod)))
                            .putString(K_WM_LEGACY_GEO_UPD, serializeMethods(listOfNotNull(wmLegacyGeocoderUpdateMethod)))
                            .putString(K_WM_LEGACY_GEO_GET, serializeMethods(listOfNotNull(wmLegacyGeocoderGetMethod)))
                            .putString(K_WM_EXIF_SW, serializeMethods(listOfNotNull(wmExifSwitchMethod)))
                            .putString(K_WM_FONT_SCALE, serializeMethods(listOfNotNull(wmSaveFontScaleMethod)))
                            .putString(K_WM_TEXT_SCALE_FIELD, wmTextScaleField?.name ?: "")
                            .putString(K_WM_EXIF_VIEW_CLS, wmExifViewCls?.name ?: "")
                            .putString(K_WM_EXIF_VIEW_UPD, serializeMethods(listOfNotNull(wmExifViewUpdateMethod)))
                            .putString(K_WM_MIX_VIEW_CLS, wmMixTextViewCls?.name ?: "")
                            .putString(K_WM_LOC_VIEW_CLS, wmLocationViewCls?.name ?: "")
                            .putString(K_WM_LOC_WRAP, serializeMethods(listOfNotNull(wmLocationWrapMethod)))
                            .putString(K_WM_MIX_LOC_WRAP, serializeMethods(listOfNotNull(wmMixLocationWrapMethod)))
                            .putString(K_WM_DECOR_TEXT_UPD, serializeMethods(listOfNotNull(wmDecorTextUpdateMethod)))
                            .putString(K_WM_LAYOUT_CLS, wmLayoutCls?.name ?: "")
                            .putString(K_WM_LAYOUT_SER, serializeMethods(listOfNotNull(wmLayoutSerMethod)))
                            .putString(K_WM_PREVIEW_RENDER, serializeMethods(listOfNotNull(wmPreviewRenderMethod)))
                            .putString(K_NORMAL_LOC_CLS, normalLocMgrCls?.name ?: "")
                            .putString(K_NORMAL_LOC_GET_CUR, serializeMethods(listOfNotNull(normalLocGetCurrentMethod)))
                            .putString(K_NORMAL_LOC_GET_REC, serializeMethods(listOfNotNull(normalLocGetRecordMethod)))
                            .putString(K_NORMAL_LOC_START, serializeMethods(listOfNotNull(normalLocStartMethod)))
                            .putString(K_NORMAL_LOC_STOP_GPS, serializeMethods(listOfNotNull(normalLocStopGpsMethod)))
                            .putString(K_NORMAL_LOC_VALIDATE, serializeMethods(listOfNotNull(normalLocValidateMethod)))
                            .putString(K_NORMAL_LOC_LISTENER_CHG, serializeMethods(listOfNotNull(normalLocListenerOnChangedMethod)))
                            .apply()
                    }
                }

                Log.i(
                    TAG,
                    "DexKit resolved fp=${identity.fingerprint}, exif=$exifClassName(set=${setAttrMethod != null}, " +
                        "write=${writeMethod != null}, sync=${syncMethod != null}), " +
                        "wm=$wmClassName, img=${wmImgSerData?.declaredClassName}, " +
                        "native=${wmNativeLoadData?.declaredClassName}, classic=${wmClassicTextMethod != null}, " +
                        "cloudLoc=${wmSaveLocUserConfigMethod != null}, cloudZip=${wmCloudZipMethod != null}, " +
                        "cloudSeg=${cloudWaterSetBytesMethod != null}"
                )

                ResolvedTargets(
                    exifSyncMethod = syncMethod,
                    exifWriteBytesMethod = writeMethod,
                    exifSetAttrMethod = setAttrMethod,
                    exifRemoveAttrMethod = removeAttrMethod,
                    exifGetAttrMethod = getAttrMethod,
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
                    wmRenderEntryMethods = wmRenderEntryMethods,
                    wmCanvasDrawMethods = wmCanvasDrawMethods,
                    wmLocationMethods = wmLocationMethods,
                    wmClassicTextMethod = wmClassicTextMethod,
                    wmSaveLocUserConfigMethod = wmSaveLocUserConfigMethod,
                    wmCloudZipMethod = wmCloudZipMethod,
                    cloudWaterSetBytesMethod = cloudWaterSetBytesMethod,
                    wmLocUtilGetNormalAddrMethod = wmLocUtilGetNormalAddrMethod,
                    wmLocUtilGetTagAddrMethod = wmLocUtilGetTagAddrMethod,
                    wmLocUtilGetLatlngMethod = wmLocUtilGetLatlngMethod,
                    wmLocUtilPrepareMethod = wmLocUtilPrepareMethod,
                    wmGeocoderUpdateMethod = wmGeocoderUpdateMethod,
                    wmSetLocationMethod = wmSetLocationMethod,
                    wmSetMixLocationMethod = wmSetMixLocationMethod,
                    wmSetTagLocationMethod = wmSetTagLocationMethod,
                    wmLegacyGeocoderUpdateMethod = wmLegacyGeocoderUpdateMethod,
                    wmLegacyGeocoderGetMethod = wmLegacyGeocoderGetMethod,
                    wmExifSwitchMethod = wmExifSwitchMethod,
                    wmSaveFontScaleMethod = wmSaveFontScaleMethod,
                    wmTextScaleField = wmTextScaleField,
                    wmExifViewCls = wmExifViewCls,
                    wmExifViewUpdateMethod = wmExifViewUpdateMethod,
                    wmMixTextViewCls = wmMixTextViewCls,
                    wmLocationViewCls = wmLocationViewCls,
                    wmLocationWrapMethod = wmLocationWrapMethod,
                    wmMixLocationWrapMethod = wmMixLocationWrapMethod,
                    wmDecorTextUpdateMethod = wmDecorTextUpdateMethod,
                    wmLayoutCls = wmLayoutCls,
                    wmLayoutSerializeMethod = wmLayoutSerMethod,
                    wmPreviewRenderMethod = wmPreviewRenderMethod,
                    normalLocMgrCls = normalLocMgrCls,
                    normalLocGetCurrentMethod = normalLocGetCurrentMethod,
                    normalLocGetRecordMethod = normalLocGetRecordMethod,
                    normalLocStartMethod = normalLocStartMethod,
                    normalLocStopGpsMethod = normalLocStopGpsMethod,
                    normalLocValidateMethod = normalLocValidateMethod,
                    normalLocListenerOnChangedMethod = normalLocListenerOnChangedMethod
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "DexKit scan failed", t)
            ResolvedTargets(
                null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, null,
                emptyList(), emptyList(), emptyList(),
                null
            )
        }
    }

    private fun resolveClassicWatermarkTextMethod(bridge: DexKitBridge, cl: ClassLoader): Method? {
        fun isAllowedCandidate(m: Method): Boolean {
            if (Modifier.isAbstract(m.modifiers) || Modifier.isNative(m.modifiers)) return false
            if (m.returnType != String::class.java) return false
            val params = m.parameterTypes
            if (params.size > 1) return false
            if (params.size == 1) {
                val p0 = params[0]
                if (p0 != String::class.java &&
                    p0 != Boolean::class.javaPrimitiveType &&
                    p0 != Int::class.javaPrimitiveType &&
                    p0 != Context::class.java
                ) {
                    return false
                }
            }
            val clsName = m.declaringClass.name
            if (clsName.contains("Activity") ||
                clsName.contains("Fragment") ||
                clsName.contains("Preference") ||
                clsName.contains("Dialog") ||
                clsName.contains("Setting") ||
                clsName.contains("Keyboard") ||
                clsName.contains("Signature")
            ) {
                return false
            }
            val mName = m.name
            if (mName == "<init>" ||
                mName == "<clinit>" ||
                mName == "toString" ||
                mName == "getTAG" ||
                mName.contains("lambda$") ||
                mName.contains("Time", ignoreCase = true) ||
                mName.contains("Date", ignoreCase = true)
            ) {
                return false
            }
            return true
        }

        val strategies: List<Pair<String, () -> List<Method>>> = listOf(
            "SHOT ON " to {
                bridge.findMethod {
                    matcher {
                        usingStrings(listOf("SHOT ON "), StringMatchType.Contains, false)
                        returnType = "java.lang.String"
                    }
                }.mapNotNull { md ->
                    runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                }
            },
            "pref_camera_device_watermark_key" to {
                bridge.findMethod {
                    matcher {
                        usingStrings("pref_camera_device_watermark_key")
                        returnType = "java.lang.String"
                    }
                }.mapNotNull { md ->
                    runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                }
            },
            "custom_watermark" to {
                bridge.findMethod {
                    matcher {
                        usingStrings("custom_watermark")
                        returnType = "java.lang.String"
                    }
                }.mapNotNull { md ->
                    runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }.getOrNull()
                }
            }
        )

        var skipDetail = "no match"
        for ((label, query) in strategies) {
            val matches = runCatching { query().filter(::isAllowedCandidate).distinct() }.getOrNull().orEmpty()
            if (matches.size == 1) {
                val chosen = matches[0]
                Log.i(TAG, "Resolved classic watermark method via '$label': ${chosen.declaringClass.name}#${chosen.name}")
                return chosen
            } else if (matches.size > 1) {
                skipDetail = "anchor '$label' matched ${matches.size} methods (ambiguous)"
            }
        }
        Log.i(TAG, "Skipped classic non-Leica watermark hook ($skipDetail)")
        return null
    }

    private fun loadFromCache(prefs: SharedPreferences, cl: ClassLoader): ResolvedTargets? {
        return try {
            val exifClsName = prefs.getString(K_EXIF_CLS, null)?.takeIf { it.isNotEmpty() } ?: return null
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

            val rawWrite = prefs.getString(K_EXIF_WRITE, "").orEmpty()
            val exifWriteMethod = when {
                rawWrite.isEmpty() -> null
                rawWrite.contains('#') -> deserializeMethods(rawWrite, cl).firstOrNull()
                else -> exifCls.findDeclaredWithReturn(rawWrite, ByteArray::class.java, ByteArray::class.java)
            }

            val classicMethod = deserializeMethods(prefs.getString(K_WM_CLASSIC_TEXT, "").orEmpty(), cl)
                .firstOrNull()
            val saveLocUcMethod = deserializeMethods(prefs.getString(K_WM_SAVE_LOC_UC, "").orEmpty(), cl)
                .firstOrNull()
            val cloudZipMethod = deserializeMethods(prefs.getString(K_WM_CLOUD_ZIP, "").orEmpty(), cl)
                .firstOrNull()
            val cloudWaterSetMethod = deserializeMethods(prefs.getString(K_CLOUD_WATER_SET, "").orEmpty(), cl)
                .firstOrNull()
            val locUtilGetNormalMethod = deserializeMethods(prefs.getString(K_WM_LOC_NORMAL, "").orEmpty(), cl)
                .firstOrNull()
            val locUtilGetTagMethod = deserializeMethods(prefs.getString(K_WM_LOC_TAG, "").orEmpty(), cl)
                .firstOrNull()
            val locUtilGetLatlngMethod = deserializeMethods(prefs.getString(K_WM_LOC_LATLNG, "").orEmpty(), cl)
                .firstOrNull()
            val locUtilPrepareMethod = deserializeMethods(prefs.getString(K_WM_LOC_PREPARE, "").orEmpty(), cl)
                .firstOrNull()
            val geocoderUpdateMethod = deserializeMethods(prefs.getString(K_WM_GEOCODER_UPD, "").orEmpty(), cl)
                .firstOrNull()
            val setLocationMethod = deserializeMethods(prefs.getString(K_WM_SET_LOC, "").orEmpty(), cl)
                .firstOrNull()
            val setMixLocationMethod = deserializeMethods(prefs.getString(K_WM_SET_MIX_LOC, "").orEmpty(), cl)
                .firstOrNull()
            val setTagLocationMethod = deserializeMethods(prefs.getString(K_WM_SET_TAG_LOC, "").orEmpty(), cl)
                .firstOrNull()
            val legacyGeoUpdMethod = deserializeMethods(prefs.getString(K_WM_LEGACY_GEO_UPD, "").orEmpty(), cl)
                .firstOrNull()
            val legacyGeoGetMethod = deserializeMethods(prefs.getString(K_WM_LEGACY_GEO_GET, "").orEmpty(), cl)
                .firstOrNull()
            val exifSwitchMethod = deserializeMethods(prefs.getString(K_WM_EXIF_SW, "").orEmpty(), cl)
                .firstOrNull()
            val saveFontScaleMethod = deserializeMethods(prefs.getString(K_WM_FONT_SCALE, "").orEmpty(), cl)
                .firstOrNull()
            val wmTextScaleFieldName = prefs.getString(K_WM_TEXT_SCALE_FIELD, "").orEmpty()
            val wmTextScaleField = if (wmTextScaleFieldName.isNotEmpty()) {
                wmTextBaseCls?.findDeclaredFieldOfType(wmTextScaleFieldName, Float::class.javaPrimitiveType!!)
            } else {
                resolveWmTextScaleField(wmTextBaseCls, wmModelCls)
            }
            val wmExifViewCls = prefs.getString(K_WM_EXIF_VIEW_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmExifViewUpdMethod = deserializeMethods(prefs.getString(K_WM_EXIF_VIEW_UPD, "").orEmpty(), cl)
                .firstOrNull()
            val wmMixTextViewCls = prefs.getString(K_WM_MIX_VIEW_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmLocationViewCls = prefs.getString(K_WM_LOC_VIEW_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmLocationWrapMethod = deserializeMethods(prefs.getString(K_WM_LOC_WRAP, "").orEmpty(), cl)
                .firstOrNull() ?: findWmLocationWrapMethod(wmLocationViewCls)
            val wmMixLocationWrapMethod = deserializeMethods(prefs.getString(K_WM_MIX_LOC_WRAP, "").orEmpty(), cl)
                .firstOrNull() ?: findWmLocationWrapMethod(wmMixTextViewCls)
            val wmDecorTextUpdMethod = deserializeMethods(prefs.getString(K_WM_DECOR_TEXT_UPD, "").orEmpty(), cl)
                .firstOrNull()
            val wmLayoutCls = prefs.getString(K_WM_LAYOUT_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val wmLayoutSerMethod = deserializeMethods(prefs.getString(K_WM_LAYOUT_SER, "").orEmpty(), cl)
                .firstOrNull() ?: findWmSerializeMethod(wmLayoutCls, "e")
            val wmPreviewRenderMethod = deserializeMethods(prefs.getString(K_WM_PREVIEW_RENDER, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocMgrCls = prefs.getString(K_NORMAL_LOC_CLS, null)?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { cl.loadClass(it) }.getOrNull() }
            val normalLocGetCurrentMethod = deserializeMethods(prefs.getString(K_NORMAL_LOC_GET_CUR, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocGetRecordMethod = deserializeMethods(prefs.getString(K_NORMAL_LOC_GET_REC, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocStartMethod = deserializeMethods(prefs.getString(K_NORMAL_LOC_START, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocStopGpsMethod = deserializeMethods(prefs.getString(K_NORMAL_LOC_STOP_GPS, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocValidateMethod = deserializeMethods(prefs.getString(K_NORMAL_LOC_VALIDATE, "").orEmpty(), cl)
                .firstOrNull()
            val normalLocListenerOnChangedMethod = deserializeMethods(
                prefs.getString(K_NORMAL_LOC_LISTENER_CHG, "").orEmpty(),
                cl
            ).firstOrNull()

            ResolvedTargets(
                exifSyncMethod = prefs.getString(K_EXIF_SYNC, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclaredWithReturn(it, Void.TYPE) },
                exifWriteBytesMethod = exifWriteMethod,
                exifSetAttrMethod = prefs.getString(K_EXIF_SET, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclaredWithReturn(it, Void.TYPE, String::class.java, String::class.java) },
                exifRemoveAttrMethod = prefs.getString(K_EXIF_REM, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclaredWithReturn(it, Void.TYPE, String::class.java) },
                exifGetAttrMethod = prefs.getString(K_EXIF_GET, "")?.takeIf { it.isNotEmpty() }
                    ?.let { exifCls.findDeclaredWithReturn(it, String::class.java, String::class.java) },
                wmCls = wmCls,
                wmModelCls = wmModelCls,
                wmTextBaseCls = wmTextBaseCls,
                wmImgCls = wmImgCls,
                wmBaseCls = wmBaseCls,
                wmNativeCls = wmNativeCls,
                wmSetDeviceMethod = prefs.getString(K_WM_DEV, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmCls?.findDeclaredWithReturn(it, Void.TYPE, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!) },
                wmSetMixExifMethod = prefs.getString(K_WM_MIX, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmCls?.findDeclaredWithReturn(
                            it,
                            Void.TYPE,
                            Int::class.javaPrimitiveType!!,
                            Int::class.javaPrimitiveType!!,
                            String::class.java,
                            String::class.java,
                            Float::class.javaPrimitiveType!!
                        )
                    },
                wmSetStdExifMethod = prefs.getString(K_WM_STD, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmCls?.findDeclaredWithReturn(
                            it,
                            Void.TYPE,
                            Int::class.javaPrimitiveType!!,
                            String::class.java,
                            Float::class.javaPrimitiveType!!,
                            Int::class.javaPrimitiveType!!
                        )
                    },
                wmEnableIconMethod = prefs.getString(K_WM_ICON, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmCls?.findDeclaredWithReturn(it, Void.TYPE, String::class.java, String::class.java, Boolean::class.javaPrimitiveType!!) },
                wmModelUpdateMethod = prefs.getString(K_WM_MODEL_UPD, "")?.takeIf { it.isNotEmpty() }
                    ?.let {
                        wmModelCls?.findDeclaredWithReturn(
                            it,
                            Void.TYPE,
                            String::class.java,
                            String::class.java,
                            Boolean::class.javaPrimitiveType!!,
                            Boolean::class.javaPrimitiveType!!
                        )
                    },
                wmTextSerializeMethod = wmTextSer,
                wmImgSerializeMethod = wmImgSer,
                wmImgGetPathMethod = wmImgCls?.findDeclaredWithReturn("i", String::class.java),
                wmImgGetDefaultPathMethod = wmImgCls?.findDeclaredWithReturn("j", String::class.java),
                wmBaseGetIdMethod = wmBaseCls?.findDeclaredWithReturn("h", String::class.java),
                wmNativeImgLoadMethod = prefs.getString(K_WM_NATIVE_LOAD, "")?.takeIf { it.isNotEmpty() }
                    ?.let { wmNativeCls?.findDeclaredWithReturn(it, Void.TYPE, Context::class.java, String::class.java) },
                wmRenderEntryMethods = runCatching { collectRenderEntryMethods(wmCls) }.getOrDefault(emptyList()),
                wmCanvasDrawMethods = runCatching {
                    collectCanvasDrawMethods(wmImgCls, wmNativeCls, wmTextBaseCls, wmBaseCls)
                }.getOrDefault(emptyList()),
                wmLocationMethods = runCatching { collectLocationMethods(wmCls) }.getOrDefault(emptyList()),
                wmClassicTextMethod = classicMethod,
                wmSaveLocUserConfigMethod = saveLocUcMethod,
                wmCloudZipMethod = cloudZipMethod,
                cloudWaterSetBytesMethod = cloudWaterSetMethod,
                wmLocUtilGetNormalAddrMethod = locUtilGetNormalMethod,
                wmLocUtilGetTagAddrMethod = locUtilGetTagMethod,
                wmLocUtilGetLatlngMethod = locUtilGetLatlngMethod,
                wmLocUtilPrepareMethod = locUtilPrepareMethod,
                wmGeocoderUpdateMethod = geocoderUpdateMethod,
                wmSetLocationMethod = setLocationMethod,
                wmSetMixLocationMethod = setMixLocationMethod,
                wmSetTagLocationMethod = setTagLocationMethod,
                wmLegacyGeocoderUpdateMethod = legacyGeoUpdMethod,
                wmLegacyGeocoderGetMethod = legacyGeoGetMethod,
                wmExifSwitchMethod = exifSwitchMethod,
                wmSaveFontScaleMethod = saveFontScaleMethod,
                wmTextScaleField = wmTextScaleField,
                wmExifViewCls = wmExifViewCls,
                wmExifViewUpdateMethod = wmExifViewUpdMethod,
                wmMixTextViewCls = wmMixTextViewCls,
                wmLocationViewCls = wmLocationViewCls,
                wmLocationWrapMethod = wmLocationWrapMethod,
                wmMixLocationWrapMethod = wmMixLocationWrapMethod,
                wmDecorTextUpdateMethod = wmDecorTextUpdMethod,
                wmLayoutCls = wmLayoutCls,
                wmLayoutSerializeMethod = wmLayoutSerMethod,
                wmPreviewRenderMethod = wmPreviewRenderMethod,
                normalLocMgrCls = normalLocMgrCls,
                normalLocGetCurrentMethod = normalLocGetCurrentMethod,
                normalLocGetRecordMethod = normalLocGetRecordMethod,
                normalLocStartMethod = normalLocStartMethod,
                normalLocStopGpsMethod = normalLocStopGpsMethod,
                normalLocValidateMethod = normalLocValidateMethod,
                normalLocListenerOnChangedMethod = normalLocListenerOnChangedMethod
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun resolveExtraWatermarkAndHalTargets(
        apkPath: String,
        identity: ApkIdentity,
        cl: ClassLoader,
        cachePrefs: SharedPreferences?,
        targets: ResolvedTargets
    ): ExtraWatermarkTargets {
        if (cachePrefs != null &&
            identity.fingerprint.isNotEmpty() &&
            cachePrefs.getString(K_EXTRA_WM_FP, "") == identity.fingerprint
        ) {
            val mivi = deserializeMethods(cachePrefs.getString(K_EXTRA_MIVI_LIST, "").orEmpty(), cl)
            val subSer = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_SER, "").orEmpty(), cl)
            val subDraw = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_DRAW, "").orEmpty(), cl)
            val subLoc = deserializeMethods(cachePrefs.getString(K_EXTRA_SUB_LOC, "").orEmpty(), cl)
            val strLoc = deserializeMethods(cachePrefs.getString(K_EXTRA_STR_LOC, "").orEmpty(), cl)
            return ExtraWatermarkTargets(mivi, subSer, subDraw, subLoc, strLoc)
        }

        return runCatching {
            System.loadLibrary("dexkit")
            DexKitBridge.create(apkPath).use { bridge ->
                val miviMethods = linkedSetOf<Method>()
                val anchors = listOf(
                    "applyMIVIWatermark length: ",
                    "applySettingsForMIVIWatermark: ",
                    "applyMIVIWatermark: "
                )
                for (anchor in anchors) {
                    runCatching {
                        bridge.findMethod {
                            matcher { usingStrings(anchor) }
                        }.forEach { md ->
                            runCatching { md.getMethodInstance(cl).apply { isAccessible = true } }
                                .getOrNull()
                                ?.takeIf { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }
                                ?.let(miviMethods::add)
                        }
                    }
                }
                // CameraActivity MIVI path (LBp/e;->b) reads watermark JSON from MIVITag.getParams()
                runCatching {
                    cl.loadClass("com.xiaomi.camera.mivi.common.MIVITag")
                        .findDeclaredWithReturn("getParams", JSONObject::class.java)
                        ?.takeIf { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }
                        ?.let(miviMethods::add)
                }

                // Collect all concrete watermark element subclasses of vs.a / vs.o
                val wmSubClasses = linkedSetOf<Class<*>>()
                val baseCls = targets.wmBaseCls
                val textBaseCls = targets.wmTextBaseCls
                if (baseCls != null) {
                    runCatching {
                        bridge.findClass {
                            matcher { superClass = baseCls.name }
                        }.forEach { cd ->
                            runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                        }
                    }
                    runCatching {
                        bridge.findClass {
                            matcher {
                                superClass {
                                    superClass = baseCls.name
                                }
                            }
                        }.forEach { cd ->
                            runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                        }
                    }
                    val pkg = baseCls.name.substringBeforeLast('.', "")
                    if (pkg.isNotEmpty()) {
                        runCatching {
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
                }
                if (textBaseCls != null) {
                    runCatching {
                        bridge.findClass {
                            matcher { superClass = textBaseCls.name }
                        }.forEach { cd ->
                            runCatching { cl.loadClass(cd.name) }.getOrNull()?.let(wmSubClasses::add)
                        }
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
                        targets.wmEnableIconMethod,
                        targets.wmExifSwitchMethod,
                        targets.wmSaveFontScaleMethod
                    ) + targets.wmRenderEntryMethods + targets.wmLocationMethods
                    val queryTerms = listOf(
                        listOf("location") to true,
                        listOf("gps") to true,
                        listOf("°") to false
                    )
                    for ((terms, ignoreCase) in queryTerms) {
                        runCatching {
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
                }

                val result = ExtraWatermarkTargets(
                    miviHalMethods = miviMethods.toList(),
                    wmSubSerializeMethods = subSerMethods.toList(),
                    wmSubCanvasDrawMethods = subDrawMethods.toList(),
                    wmSubLocationMethods = subLocMethods.toList(),
                    wmStringLocationMethods = strLocMethods.toList()
                )

                if (cachePrefs != null && identity.fingerprint.isNotEmpty()) {
                    runCatching {
                        cachePrefs.edit()
                            .putString(K_EXTRA_WM_FP, identity.fingerprint)
                            .putString(K_EXTRA_MIVI_LIST, serializeMethods(result.miviHalMethods))
                            .putString(K_EXTRA_SUB_SER, serializeMethods(result.wmSubSerializeMethods))
                            .putString(K_EXTRA_SUB_DRAW, serializeMethods(result.wmSubCanvasDrawMethods))
                            .putString(K_EXTRA_SUB_LOC, serializeMethods(result.wmSubLocationMethods))
                            .putString(K_EXTRA_STR_LOC, serializeMethods(result.wmStringLocationMethods))
                            .apply()
                    }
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
                .takeIf { it.type == expectedType }
                ?.apply { isAccessible = true }
        }.getOrNull()
    }

    private fun Class<*>.findDeclaredWithReturn(
        name: String,
        expectedReturnType: Class<*>,
        vararg params: Class<*>
    ): Method? {
        return runCatching {
            getDeclaredMethod(name, *params)
                .takeIf { it.returnType == expectedReturnType }
                ?.apply { isAccessible = true }
        }.getOrNull()
    }
}
