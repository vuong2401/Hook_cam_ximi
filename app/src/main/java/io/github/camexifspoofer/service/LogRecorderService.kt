// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.R
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.ui.LogExporter
import io.github.camexifspoofer.ui.MainActivity
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class LogRecorderService : Service() {

    data class RecordingResult(
        val tempFile: File,
        val lineCount: Int,
        val fileSizeBytes: Long,
        val startTimeMillis: Long,
        val endTimeMillis: Long
    )

    interface Listener {
        fun onStateChanged(isRecording: Boolean)
        fun onRecordingFinished(result: RecordingResult)
        fun onRecordingError(message: String)
    }

    companion object {
        private const val ACTION_START = "io.github.camexifspoofer.action.START_LOG_RECORDING"
        private const val ACTION_STOP = "io.github.camexifspoofer.action.STOP_LOG_RECORDING"
        private const val EXTRA_HEADER_TEXT = "extra_header_text"

        private const val CHANNEL_ID = "cam_exif_log_recorder"
        private const val NOTIFICATION_ID = 4102
        private const val TEMP_FILE_NAME = "active_logcat.tmp"

        private val LOG_MATCH_KEYWORDS = listOf(
            "CamExifSpoofer",
            "CamExifDexResolver",
            "CamExifApp",
            "LocationResolver",
            "LSPosed",
            "CLOUD_WATER",
            "com.android.camera",
            "com.miui.mediaeditor",
            "MiuiCamera",
            "FATAL EXCEPTION",
            "AndroidRuntime"
        )

        private val recordingFlag = AtomicBoolean(false)
        private val stoppingFlag = AtomicBoolean(false)

        val isRecording: Boolean
            get() = recordingFlag.get()

        val isStopping: Boolean
            get() = stoppingFlag.get()

        @Volatile
        var startTimeMillis: Long = 0L
            private set

        val capturedLineCount = AtomicInteger(0)

        @Volatile
        var pendingResult: RecordingResult? = null
            private set

        private val listeners = CopyOnWriteArrayList<Listener>()
        private val mainHandler = Handler(Looper.getMainLooper())

        fun addListener(listener: Listener) {
            listeners.addIfAbsent(listener)
        }

        fun removeListener(listener: Listener) {
            listeners.remove(listener)
        }

        fun clearPendingResult(deleteTempFile: Boolean) {
            val prev = pendingResult
            pendingResult = null
            if (deleteTempFile && prev != null) {
                runCatching { prev.tempFile.delete() }
            }
        }

        fun startRecording(context: Context, headerText: String) {
            val intent = Intent(context, LogRecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HEADER_TEXT, headerText)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, LogRecorderService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val stopRequested = AtomicBoolean(false)

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var readerThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent.getStringExtra(EXTRA_HEADER_TEXT))
            ACTION_STOP -> handleStop()
            else -> {
                if (!recordingFlag.get()) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(extraHeader: String?) {
        // Ensure startForeground contract is always satisfied immediately
        ensureNotificationChannel()
        val now = System.currentTimeMillis()
        if (startTimeMillis == 0L) {
            startTimeMillis = now
        }
        startForegroundCompat(buildNotification(if (recordingFlag.get()) startTimeMillis else now))

        if (!recordingFlag.compareAndSet(false, true)) {
            return
        }

        stoppingFlag.set(false)
        stopRequested.set(false)
        clearPendingResult(deleteTempFile = true)
        startTimeMillis = now
        capturedLineCount.set(0)

        val header = extraHeader?.takeIf { it.isNotEmpty() } ?: run {
            val prefs = (application as CamExifApp).getActivePrefs()
            LogExporter.buildDiagnosticsHeader(applicationContext, SpoofConfig.fromPrefs(prefs), now)
        }

        notifyStateChanged(true)
        startLogcatWorker(header)
    }

    private fun startLogcatWorker(headerText: String) {
        val tempFile = File(cacheDir, TEMP_FILE_NAME)
        val worker = Thread({
            var writer: BufferedWriter? = null
            try {
                writer = BufferedWriter(OutputStreamWriter(FileOutputStream(tempFile, false), Charsets.UTF_8))
                writer.write(headerText)
                writer.flush()

                val hasRoot = checkRootAccess()
                var usedFallback = false
                var totalRawLines = 0
                var lastExitCode: Int? = null

                if (!stopRequested.get()) {
                    var proc = spawnLogcatProcess(useRoot = hasRoot)
                    if (proc == null && hasRoot) {
                        usedFallback = true
                        proc = spawnLogcatProcess(useRoot = false)
                    }

                    if (proc != null) {
                        if (!hasRoot || usedFallback) {
                            writer.write("[Source: fallback logcat (no root)]\n")
                        } else {
                            writer.write("[Source: root logcat]\n")
                        }
                        writer.flush()

                        val startedAt = System.currentTimeMillis()
                        val (rawFirst, exitFirst) = streamFromProcess(proc, writer)
                        totalRawLines += rawFirst
                        lastExitCode = exitFirst

                        // If root su failed immediately before stop was requested, retry without root
                        val elapsed = System.currentTimeMillis() - startedAt
                        if (hasRoot && !usedFallback && !stopRequested.get() && elapsed < 1500L && exitFirst != null && exitFirst != 0) {
                            writer.write("[Fallback: root logcat unavailable (exit=$exitFirst), switching to app logcat]\n")
                            writer.flush()
                            spawnLogcatProcess(useRoot = false)?.let { fallbackProc ->
                                val (rawFb, exitFb) = streamFromProcess(fallbackProc, writer)
                                totalRawLines += rawFb
                                lastExitCode = exitFb
                            }
                        }

                        if (capturedLineCount.get() == 0) {
                            writer.write(
                                "[Diag: 0 matched lines, rawLinesRead=$totalRawLines, processExitCode=${lastExitCode ?: "terminated"}]\n"
                            )
                            writer.flush()
                        }
                    } else {
                        writer.write("[Unable to start logcat process]\n")
                        writer.flush()
                    }
                }
            } catch (t: Throwable) {
                if (!stopRequested.get()) {
                    recordingFlag.set(false)
                    stoppingFlag.set(false)
                    notifyStateChanged(false)
                    notifyError(t.message ?: "Logcat recording failed")
                    mainHandler.post {
                        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            } finally {
                runCatching { writer?.flush() }
                runCatching { writer?.close() }
                activeProcess = null
            }
        }, "CamExifLogcatReader")
        readerThread = worker
        worker.start()
    }

    private fun matchesLogFilter(line: String): Boolean {
        return LOG_MATCH_KEYWORDS.any { keyword -> line.contains(keyword, ignoreCase = true) }
    }

    private fun streamFromProcess(proc: Process, writer: BufferedWriter): Pair<Int, Int?> {
        activeProcess = proc
        var rawLinesRead = 0
        try {
            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                for (line in reader.lineSequence()) {
                    if (stopRequested.get()) break
                    rawLinesRead++
                    if (matchesLogFilter(line)) {
                        val safeLine = LogExporter.sanitizeLogLine(line)
                        writer.write(safeLine)
                        writer.newLine()
                        writer.flush()
                        capturedLineCount.incrementAndGet()
                    }
                }
            }
        } catch (_: Throwable) {
            // Stream closed during ACTION_STOP
        } finally {
            destroyProcessQuietly(proc)
            activeProcess = null
        }
        val exitCode = runCatching { proc.exitValue() }.getOrNull()
        return rawLinesRead to exitCode
    }

    private fun handleStop() {
        if (!recordingFlag.get() && !stoppingFlag.get()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (!stoppingFlag.compareAndSet(false, true)) {
            return
        }

        stopRequested.set(true)
        val proc = activeProcess
        val worker = readerThread

        Thread({
            destroyProcessQuietly(proc)
            runCatching { worker?.join(1500) }
            readerThread = null

            val tempFile = File(cacheDir, TEMP_FILE_NAME)
            val endMillis = System.currentTimeMillis()
            val result = RecordingResult(
                tempFile = tempFile,
                lineCount = capturedLineCount.get(),
                fileSizeBytes = if (tempFile.exists()) tempFile.length() else 0L,
                startTimeMillis = startTimeMillis,
                endTimeMillis = endMillis
            )

            pendingResult = result
            recordingFlag.set(false)
            stoppingFlag.set(false)

            mainHandler.post {
                notifyStateChanged(false)
                notifyFinished(result)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }, "CamExifLogcatStopper").start()
    }

    private fun checkRootAccess(): Boolean {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val finished = proc.waitFor(1500, TimeUnit.MILLISECONDS)
            if (!finished) {
                destroyProcessQuietly(proc)
                false
            } else {
                proc.exitValue() == 0 && out.contains("uid=0")
            }
        }.getOrDefault(false)
    }

    private fun spawnLogcatProcess(useRoot: Boolean): Process? {
        return runCatching {
            val cmd = if (useRoot) {
                listOf("su", "-c", "logcat -v threadtime -b main,crash -T 1")
            } else {
                listOf("logcat", "-v", "threadtime", "-b", "main,crash", "-T", "1")
            }
            ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
        }.getOrNull()
    }

    private fun destroyProcessQuietly(proc: Process?) {
        if (proc == null) return
        runCatching { proc.inputStream.close() }
        runCatching { proc.outputStream.close() }
        runCatching { proc.errorStream.close() }
        runCatching { proc.destroy() }
        runCatching {
            if (proc.isAlive && !proc.waitFor(250, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.log_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.log_notif_channel_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(whenMillis: Long): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_SETTINGS)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_record_dot)
            .setContentTitle(getString(R.string.log_notif_title))
            .setContentText(getString(R.string.log_notif_body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setWhen(whenMillis)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    private fun notifyStateChanged(recording: Boolean) {
        mainHandler.post {
            listeners.forEach { it.onStateChanged(recording) }
        }
    }

    private fun notifyFinished(result: RecordingResult) {
        mainHandler.post {
            listeners.forEach { it.onRecordingFinished(result) }
        }
    }

    private fun notifyError(message: String) {
        mainHandler.post {
            listeners.forEach { it.onRecordingError(message) }
        }
    }

    override fun onDestroy() {
        stopRequested.set(true)
        destroyProcessQuietly(activeProcess)
        activeProcess = null
        recordingFlag.set(false)
        stoppingFlag.set(false)
        super.onDestroy()
    }
}
