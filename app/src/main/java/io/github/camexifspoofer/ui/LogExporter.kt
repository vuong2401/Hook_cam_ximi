// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.github.camexifspoofer.BuildConfig
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.HardwareCameraProfiler
import io.github.camexifspoofer.model.SpoofConfig
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CameraAppInfo(
    val installed: Boolean,
    val versionName: String,
    val versionCode: Long
)

object LogExporter {

    private const val CAMERA_PACKAGE = "com.android.camera"
    private const val PREVIEW_MAX_BYTES = 64 * 1024

    private val DMS_REDACT_REGEX = Regex(
        """\d+°\s*\d+['′]\s*\d+(?:\.\d+)?["″]\s*[NSEW](?:[\s,;]+\d+°\s*\d+['′]\s*\d+(?:\.\d+)?["″]\s*[NSEW])?"""
    )
    private val KV_COORD_REDACT_REGEX = Regex(
        """(?i)\b(lat(?:itude)?|lon(?:gitude)?|lng|gps_lat|gps_lng)\b(\s*[:=]\s*["']?)[-+]?\d{1,3}\.\d+"""
    )
    private val URL_COORD_REDACT_REGEX = Regex(
        """(?i)([?&](?:lat|lon|lng)=)[-+]?\d{1,3}\.\d+"""
    )
    private val JSON_ADDR_REDACT_REGEX = Regex(
        """(?i)"(location_data_(?:address|complete_address)|last_tag_address|locationAddress)"\s*:\s*"[^"]+${'"'}"""
    )

    fun sanitizeLogLine(line: String): String {
        var cleaned = line
        if (cleaned.contains('°')) {
            cleaned = DMS_REDACT_REGEX.replace(cleaned, "[DMS_REDACTED]")
        }
        cleaned = KV_COORD_REDACT_REGEX.replace(cleaned, "$1$2[COORD_REDACTED]")
        cleaned = URL_COORD_REDACT_REGEX.replace(cleaned, "$1[COORD_REDACTED]")
        cleaned = JSON_ADDR_REDACT_REGEX.replace(cleaned, "\"$1\":\"[ADDR_REDACTED]\"")
        return cleaned
    }

    fun readSystemProperty(key: String): String {
        runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java, String::class.java)
            val v = get.invoke(null, key, "") as? String
            if (!v.isNullOrBlank()) return v.trim()
        }
        runCatching {
            val proc = ProcessBuilder("getprop", key).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            if (out.isNotEmpty()) return out
        }
        return ""
    }

    fun getDeviceShortName(): String {
        val marketName = readSystemProperty("ro.product.marketname")
        return marketName
            .ifEmpty { Build.MODEL.orEmpty().trim() }
            .ifEmpty { "Device" }
    }

    fun getDeviceDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val marketName = readSystemProperty("ro.product.marketname")
        val codename = Build.DEVICE.orEmpty().trim()

        val primary = when {
            marketName.isNotEmpty() -> marketName
            model.isNotEmpty() -> model
            else -> "Unknown"
        }
        val withBrand = if (manufacturer.isNotEmpty() && !primary.startsWith(manufacturer, ignoreCase = true)) {
            "$manufacturer $primary"
        } else {
            primary
        }
        val modelExtra = if (marketName.isNotEmpty() && model.isNotEmpty() && !primary.equals(model, ignoreCase = true)) {
            " • $model"
        } else {
            ""
        }
        val codeExtra = if (codename.isNotEmpty()) " ($codename)" else ""
        return "$withBrand$modelExtra$codeExtra"
    }

    fun getCameraAppInfo(context: Context): CameraAppInfo {
        return runCatching {
            val info: PackageInfo = context.packageManager.getPackageInfo(CAMERA_PACKAGE, 0)
            CameraAppInfo(
                installed = true,
                versionName = info.versionName.orEmpty().ifBlank { "unknown" },
                versionCode = info.longVersionCode
            )
        }.getOrElse {
            CameraAppInfo(installed = false, versionName = "", versionCode = -1L)
        }
    }

    fun buildLogFileName(
        deviceName: String = getDeviceShortName(),
        versionCode: Int = BuildConfig.VERSION_CODE,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val safeDevice = deviceName
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .ifEmpty { "Device" }
        val timeStr = SimpleDateFormat("HHmm", Locale.US).format(Date(nowMillis))
        val dateStr = SimpleDateFormat("ddMMyyyy", Locale.US).format(Date(nowMillis))
        return "logcat_${safeDevice}_${versionCode}_${timeStr}_${dateStr}.txt"
    }

    fun buildDiagnosticsHeader(
        context: Context,
        config: SpoofConfig,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(nowMillis))
        val camInfo = getCameraAppInfo(context)
        val camSummary = if (camInfo.installed) {
            "${camInfo.versionName} (${camInfo.versionCode})"
        } else {
            "Not installed / not visible"
        }
        val lsposedInfo = CamExifApp.xposedService?.let { "Connected (API ${it.apiVersion})" } ?: "Not connected"

        return buildString {
            appendLine("========== CamExifSpoofer Live Logcat ==========")
            appendLine("Session Start   : $timestamp")
            appendLine("Module Version  : ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device          : ${getDeviceDisplayName()}")
            appendLine("Android OS      : Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Security Patch  : ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Camera Package  : $CAMERA_PACKAGE -> $camSummary")
            appendLine("LSPosed Service : $lsposedInfo")
            appendLine("--- Active SpoofConfig (Sanitized) ---")
            appendLine("enabled=${config.enabled}, deviceSpoof=${config.deviceSpoofEnabled}, make=${config.make}, model=${config.model}, customWm=${config.customWatermarkText}")
            appendLine("customOptical=${config.customOpticalEnabled}, hideWtmExif=${config.hideWatermarkExif}, unlockMeWm=${config.unlockMediaEditorWatermarks}, focal35=${config.focalLength35mm}, focalMode=${config.focalCalcMode.key}, fNumber=${config.fNumber}, exposure=${config.exposureTime}, iso=${config.iso}")
            appendLine("stripGps=${config.stripGps}, gpsSpoof=${config.gpsSpoofEnabled}, hasSpoofCoords=${config.hasValidSpoofGps()}, gpsMethod=${config.gpsProcessingMethod}, gpsUtcSync=${config.gpsSyncUtcTime}, gpsZeroSpeed=${config.gpsZeroSpeed}")
            appendLine("locationMode=${config.watermarkLocationMode}, locationDetail=${config.watermarkLocationDetail}, hasCustomLoc=${config.customLocationText.isNotBlank()}")
            appendLine("autoFlagshipLens=${config.extAutoFlagshipLens}, applyFront=${config.extApplyFrontCamera}, wmFocalMode=${config.extWatermarkFocalMode}, stripXiaomiTags=${config.stripXiaomiTags}, sync=(ap=${config.extSyncAperture},sh=${config.extSyncShutter},fc=${config.extSyncFocal},dz=${config.extSyncDigitalZoomReset},rei=${config.extSyncSensitivity},bv=${config.extSyncBrightness},dt=${config.extSyncDatetimeSubsec})")
            val hwProfile = HardwareCameraProfiler.getRuntimeProfile()
            val hwSummary = hwProfile?.rearBands?.joinToString("; ") { b ->
                "${b.role}(id=${b.cameraId},${b.formatFocal35Label()},${b.formatApertureLabel()},crop=${b.nativeCropFactor}x)"
            } ?: "not-scanned"
            appendLine("hwProfile=(src=${hwProfile?.source ?: "none"},rear=[$hwSummary],frontIds=${hwProfile?.frontCameraIds ?: emptyList<String>()})")
            appendLine("extLens=(make=${config.extLensMake.isNotBlank()},model=${config.extLensModel.isNotBlank()},spec=${config.extLensSpec.isNotBlank()},lSer=${config.extLensSerial.isNotBlank()},bSer=${config.extBodySerial.isNotBlank()},sw=${config.extSoftware.isNotBlank()})")
            appendLine("extMeta=(artist=${config.extArtist.isNotBlank()},cpr=${config.extCopyright.isNotBlank()},owner=${config.extCameraOwner.isNotBlank()},desc=${config.extImageDescription.isNotBlank()},cmt=${config.extUserComment.isNotBlank()})")
            appendLine("extCapture=(maxAp=${config.extMaxAperture},prog=${config.extExposureProgram},mode=${config.extExposureMode},meter=${config.extMeteringMode},ev=${config.extExposureComp},wb=${config.extWhiteBalance},ls=${config.extLightSource},flash=${config.extFlash},scene=${config.extSceneCaptureType},cs=${config.extColorSpace})")
            appendLine("================================================")
            appendLine()
        }
    }

    fun saveFileToDownloads(context: Context, sourceFile: File, fileName: String): Uri? {
        if (!sourceFile.exists()) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
            } ?: run {
                resolver.delete(uri, null, null)
                return null
            }

            val doneValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, doneValues, null, null)
            uri
        } catch (_: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun createShareIntentForFile(
        context: Context,
        sourceFile: File,
        fileName: String,
        chooserTitle: String
    ): Intent? {
        if (!sourceFile.exists()) return null
        return runCatching {
            val dir = File(context.cacheDir, "logs").apply { mkdirs() }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }

            val shareFile = File(dir, fileName)
            sourceFile.copyTo(shareFile, overwrite = true)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareFile
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, chooserTitle)
        }.getOrNull()
    }

    fun readPreviewSnippet(sourceFile: File): String {
        if (!sourceFile.exists()) return ""
        return runCatching {
            val len = sourceFile.length()
            if (len <= PREVIEW_MAX_BYTES) {
                sourceFile.readText(Charsets.UTF_8)
            } else {
                RandomAccessFile(sourceFile, "r").use { raf ->
                    val offset = len - PREVIEW_MAX_BYTES
                    raf.seek(offset)
                    val buf = ByteArray(PREVIEW_MAX_BYTES)
                    val read = raf.read(buf)
                    val tail = if (read > 0) String(buf, 0, read, Charsets.UTF_8) else ""
                    val cleanTail = tail.substringAfter('\n', tail)
                    "[... showing last ~64 KB of ${formatBytes(len)} ...]\n$cleanTail"
                }
            }
        }.getOrDefault("")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }
}
