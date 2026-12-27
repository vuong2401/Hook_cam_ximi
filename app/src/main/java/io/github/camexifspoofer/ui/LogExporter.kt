package io.github.camexifspoofer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import io.github.camexifspoofer.BuildConfig
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.model.SpoofConfig
import java.io.File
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
    private const val MAX_LOG_LINES = 1500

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

    fun captureDiagnosticsReport(context: Context, config: SpoofConfig): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
        val camInfo = getCameraAppInfo(context)
        val camSummary = if (camInfo.installed) {
            "${camInfo.versionName} (${camInfo.versionCode})"
        } else {
            "Not installed / not visible"
        }
        val lsposedInfo = CamExifApp.xposedService?.let { "Connected (API ${it.apiVersion})" } ?: "Not connected"

        val header = buildString {
            appendLine("========== CamExifSpoofer Diagnostics ==========")
            appendLine("Timestamp       : $timestamp")
            appendLine("Module Version  : ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device          : ${getDeviceDisplayName()}")
            appendLine("Android OS      : Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Security Patch  : ${Build.VERSION.SECURITY_PATCH}")
            appendLine("Camera Package  : $CAMERA_PACKAGE -> $camSummary")
            appendLine("LSPosed Service : $lsposedInfo")
            appendLine("--- Active SpoofConfig (Sanitized) ---")
            appendLine("enabled=${config.enabled}, make=${config.make}, model=${config.model}, customWm=${config.customWatermarkText}")
            appendLine("customOptical=${config.customOpticalEnabled}, focal35=${config.focalLength35mm}, focalMode=${config.focalCalcMode.key}, fNumber=${config.fNumber}, exposure=${config.exposureTime}, iso=${config.iso}")
            appendLine("stripGps=${config.stripGps}, stripXiaomiTags=${config.stripXiaomiTags}")
            appendLine("extendedModes: Software=${config.softwareMode}, LensMake=${config.lensMakeMode}, LensModel=${config.lensModelMode}, Artist=${config.artistMode}, Copyright=${config.copyrightMode}, UserComment=${config.userCommentMode}")
            appendLine("================================================")
            appendLine()
        }

        val logBody = captureLogcat()
        return header + logBody
    }

    private fun captureLogcat(): String {
        // Primary: root logcat capturing CamExifSpoofer, DexResolver, Xposed/LSPosed, and runtime errors
        val rootResult = runCatching {
            val cmd = "logcat -d -v time -s CamExifSpoofer:V CamExifDexResolver:V CamExifApp:V Xposed:V LSPosed-Bridge:V AndroidRuntime:E"
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val text = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code == 0 && text.isNotBlank()) trimTailLines(text) else null
        }.getOrNull()

        if (!rootResult.isNullOrBlank()) {
            return "[Source: root logcat]\n$rootResult"
        }

        // Fallback: app-local logcat filtered by CamExifSpoofer / Xposed / AndroidRuntime
        val fallbackResult = runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-v", "time")
                .redirectErrorStream(true)
                .start()
            val allLines = proc.inputStream.bufferedReader().readLines()
            proc.waitFor()
            val filtered = allLines.filter { line ->
                line.contains("CamExif", ignoreCase = true) ||
                    line.contains("Xposed", ignoreCase = true) ||
                    line.contains("LSPosed", ignoreCase = true) ||
                    line.contains("AndroidRuntime", ignoreCase = true)
            }
            if (filtered.isNotEmpty()) {
                filtered.takeLast(MAX_LOG_LINES).joinToString("\n")
            } else {
                allLines.takeLast(200).joinToString("\n")
            }
        }.getOrNull()

        return if (!fallbackResult.isNullOrBlank()) {
            "[Source: fallback logcat (no root)]\n$fallbackResult"
        } else {
            "[No logcat entries captured. Grant root permission or trigger Camera capture first.]"
        }
    }

    private fun trimTailLines(raw: String): String {
        val lines = raw.lines()
        return if (lines.size > MAX_LOG_LINES) {
            "[... truncated ${lines.size - MAX_LOG_LINES} older lines ...]\n" +
                lines.takeLast(MAX_LOG_LINES).joinToString("\n")
        } else {
            raw.trimEnd()
        }
    }

    fun defaultLogFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "cam_exif_spoofer_log_$stamp.txt"
    }

    fun copyToClipboard(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("CamExifSpoofer Log", text))
    }

    fun writeToUri(context: Context, uri: Uri, text: String): Boolean {
        return runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: return false
            true
        }.getOrDefault(false)
    }

    fun createShareIntent(context: Context, text: String, chooserTitle: String): Intent? {
        return runCatching {
            val dir = File(context.cacheDir, "logs").apply { mkdirs() }
            // Keep cache tidy
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }

            val file = File(dir, defaultLogFileName())
            file.writeText(text, Charsets.UTF_8)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(sendIntent, chooserTitle)
        }.getOrNull()
    }
}
