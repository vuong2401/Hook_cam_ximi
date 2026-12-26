package io.github.camexifspoofer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.R
import io.github.camexifspoofer.model.DevicePreset
import io.github.camexifspoofer.model.PresetRepository
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.libxposed.service.XposedService

class MainActivity : AppCompatActivity() {

    private lateinit var appBar: AppBarLayout
    private lateinit var scrollContent: NestedScrollView
    private lateinit var fabSave: ExtendedFloatingActionButton
    private lateinit var btnThemeMode: MaterialButton

    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusSubtitle: TextView

    private lateinit var swEnabled: MaterialSwitch
    private lateinit var etMake: TextInputEditText
    private lateinit var etModel: TextInputEditText
    private lateinit var etCustomWm: TextInputEditText
    private lateinit var tvWatermarkPreview: TextView

    private lateinit var swCustomOptical: MaterialSwitch
    private lateinit var layoutOpticalFields: LinearLayout
    private lateinit var etFocal35: TextInputEditText
    private lateinit var etFNumber: TextInputEditText
    private lateinit var etExposure: TextInputEditText
    private lateinit var etIso: TextInputEditText

    private lateinit var swStripXiaomi: MaterialSwitch
    private lateinit var swStripGps: MaterialSwitch

    private lateinit var btnToggleExtended: MaterialButton
    private lateinit var layoutExtendedContainer: LinearLayout
    private lateinit var btnTraceReset: MaterialButton
    private lateinit var btnTraceExport: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var rootChecked = false

    @Volatile
    private var hasRoot = false

    private var preflightDialog: AlertDialog? = null
    private var tvDlgLsposedTitle: TextView? = null
    private var tvDlgLsposedDesc: TextView? = null
    private var cardDlgLsposed: MaterialCardView? = null
    private var tvDlgRootTitle: TextView? = null
    private var tvDlgRootDesc: TextView? = null
    private var cardDlgRoot: MaterialCardView? = null
    private var preflightAutoDismissed = false

    private data class ExtendedRow(
        val key: String,
        val spinner: Spinner,
        val editText: EditText
    )

    private val extendedRows = mutableMapOf<String, ExtendedRow>()

    private val serviceListener: (XposedService?) -> Unit = { svc ->
        runOnUiThread {
            updateServiceStatus(svc)
            refreshPreflightUi()
            loadConfigIntoUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        updateThemeButtonLabel()
        buildExtendedRows()
        setupListeners()
        loadConfigIntoUi()
        CamExifApp.addServiceListener(serviceListener)

        if (savedInstanceState == null) {
            showPreflightCheckDialog(autoDismissWhenAllOk = true)
        } else {
            runEnvironmentCheck()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        preflightDialog?.dismiss()
        preflightDialog = null
        CamExifApp.removeServiceListener(serviceListener)
        super.onDestroy()
    }

    private fun bindViews() {
        appBar = findViewById(R.id.appBar)
        scrollContent = findViewById(R.id.scrollContent)
        fabSave = findViewById(R.id.fabSave)
        btnThemeMode = findViewById(R.id.btnThemeMode)
        cardStatus = findViewById(R.id.cardStatus)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusSubtitle = findViewById(R.id.tvStatusSubtitle)
        swEnabled = findViewById(R.id.swEnabled)
        etMake = findViewById(R.id.etMake)
        etModel = findViewById(R.id.etModel)
        etCustomWm = findViewById(R.id.etCustomWm)
        tvWatermarkPreview = findViewById(R.id.tvWatermarkPreview)
        swCustomOptical = findViewById(R.id.swCustomOptical)
        layoutOpticalFields = findViewById(R.id.layoutOpticalFields)
        etFocal35 = findViewById(R.id.etFocal35)
        etFNumber = findViewById(R.id.etFNumber)
        etExposure = findViewById(R.id.etExposure)
        etIso = findViewById(R.id.etIso)
        swStripXiaomi = findViewById(R.id.swStripXiaomi)
        swStripGps = findViewById(R.id.swStripGps)
        btnToggleExtended = findViewById(R.id.btnToggleExtended)
        layoutExtendedContainer = findViewById(R.id.layoutExtendedContainer)
        btnTraceReset = findViewById(R.id.btnTraceReset)
        btnTraceExport = findViewById(R.id.btnTraceExport)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseScrollBottom = dp(96)
        val baseFabMargin = dp(16)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootCoordinator)) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomInset = maxOf(sysBars.bottom, ime.bottom)

            appBar.setPadding(0, sysBars.top, 0, 0)
            scrollContent.setPadding(
                scrollContent.paddingLeft,
                scrollContent.paddingTop,
                scrollContent.paddingRight,
                baseScrollBottom + bottomInset
            )
            val lp = fabSave.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.bottomMargin = baseFabMargin + sysBars.bottom
                fabSave.layoutParams = lp
            }
            insets
        }
    }

    private fun getSavedThemeMode(): Int {
        return getSharedPreferences(CamExifApp.UI_PREF_NAME, MODE_PRIVATE)
            .getInt(CamExifApp.KEY_THEME_MODE, CamExifApp.THEME_SYSTEM)
    }

    private fun updateThemeButtonLabel() {
        btnThemeMode.text = when (getSavedThemeMode()) {
            CamExifApp.THEME_DARK -> "Tối"
            CamExifApp.THEME_LIGHT -> "Sáng"
            else -> "Hệ thống"
        }
    }

    private fun showThemePicker() {
        val labels = arrayOf("Theo hệ thống", "Chế độ tối (Dark)", "Chế độ sáng (Light)")
        val current = getSavedThemeMode()
        MaterialAlertDialogBuilder(this)
            .setTitle("Chọn giao diện")
            .setSingleChoiceItems(labels, current) { dlg, which ->
                getSharedPreferences(CamExifApp.UI_PREF_NAME, MODE_PRIVATE)
                    .edit()
                    .putInt(CamExifApp.KEY_THEME_MODE, which)
                    .apply()
                dlg.dismiss()
                updateThemeButtonLabel()
                CamExifApp.applyThemeMode(which)
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun buildExtendedRows() {
        val specs = listOf(
            "Software" to "Software (VD: iOS 20.0)",
            "LensMake" to "LensMake (VD: Leica)",
            "LensModel" to "LensModel (VD: APO-Summicron-M 50 f/2)",
            "Artist" to "Artist (Tên tác giả)",
            "Copyright" to "Copyright (Bản quyền)",
            "UserComment" to "UserComment (Ghi chú)"
        )
        val modes = listOf("Giữ nguyên", "Tùy chỉnh", "Xóa tag")
        val primaryText = ContextCompat.getColor(this, R.color.md_theme_text_primary)

        specs.forEach { (key, hint) ->
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val label = TextView(this).apply {
                text = key
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(primaryText)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modes)
            }
            header.addView(label)
            header.addView(spinner)

            val til = TextInputLayout(this).apply {
                this.hint = hint
            }
            val et = TextInputEditText(this).apply {
                isSingleLine = true
                setTextColor(primaryText)
            }
            til.addView(et)
            container.addView(header)
            container.addView(til)
            layoutExtendedContainer.addView(container)

            extendedRows[key] = ExtendedRow(key, spinner, et)
        }
    }

    private fun setupListeners() {
        btnThemeMode.setOnClickListener {
            showThemePicker()
        }

        cardStatus.setOnClickListener {
            showPreflightCheckDialog(autoDismissWhenAllOk = false)
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateWatermarkPreview()
            }
        }
        etMake.addTextChangedListener(watcher)
        etModel.addTextChangedListener(watcher)
        etCustomWm.addTextChangedListener(watcher)

        swCustomOptical.setOnCheckedChangeListener { _, isChecked ->
            layoutOpticalFields.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        btnToggleExtended.setOnClickListener {
            val showing = layoutExtendedContainer.visibility == View.VISIBLE
            layoutExtendedContainer.visibility = if (showing) View.GONE else View.VISIBLE
            btnToggleExtended.text = if (showing) {
                "▼ Tag EXIF mở rộng (Software, Lens, Artist, Copyright...)"
            } else {
                "▲ Ẩn Tag EXIF mở rộng"
            }
        }

        findViewById<MaterialButton>(R.id.btnChoosePreset).setOnClickListener {
            showPresetPicker()
        }

        findViewById<MaterialButton>(R.id.btnSavePreset).setOnClickListener {
            showSaveCustomPresetDialog()
        }

        fabSave.setOnClickListener {
            saveConfigFromUi()
        }

        btnTraceReset.setOnClickListener {
            resetTraceAndLaunchCamera()
        }

        btnTraceExport.setOnClickListener {
            exportTraceLog()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showPreflightCheckDialog(autoDismissWhenAllOk: Boolean) {
        preflightDialog?.dismiss()
        preflightAutoDismissed = !autoDismissWhenAllOk

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        val (lsCard, lsTitle, lsDesc) = buildCheckCard()
        val (rtCard, rtTitle, rtDesc) = buildCheckCard()
        (rtCard.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)

        cardDlgLsposed = lsCard
        tvDlgLsposedTitle = lsTitle
        tvDlgLsposedDesc = lsDesc
        cardDlgRoot = rtCard
        tvDlgRootTitle = rtTitle
        tvDlgRootDesc = rtDesc

        rootLayout.addView(lsCard)
        rootLayout.addView(rtCard)

        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("Kiểm tra LSPosed & Root")
            .setView(rootLayout)
            .setCancelable(false)
            .setNeutralButton("Kiểm tra lại", null)
            .setPositiveButton("Vào app") { d, _ ->
                preflightAutoDismissed = true
                d.dismiss()
            }
            .create()

        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                runEnvironmentCheck()
            }
        }

        preflightDialog = dlg
        dlg.show()
        runEnvironmentCheck()
    }

    private fun buildCheckCard(): Triple<MaterialCardView, TextView, TextView> {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            radius = dp(14).toFloat()
            cardElevation = 0f
            strokeWidth = 0
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val title = TextView(this).apply {
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
        }
        val desc = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, dp(4), 0, 0)
        }
        box.addView(title)
        box.addView(desc)
        card.addView(box)
        return Triple(card, title, desc)
    }

    private fun runEnvironmentCheck() {
        rootChecked = false
        refreshPreflightUi()

        Thread {
            val granted = runCatching {
                val proc = ProcessBuilder("su", "-c", "id")
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                val code = proc.waitFor()
                code == 0 && out.contains("uid=0")
            }.getOrDefault(false)

            hasRoot = granted
            rootChecked = true

            runOnUiThread {
                updateServiceStatus(CamExifApp.xposedService)
                refreshPreflightUi()
            }
        }.start()
    }

    private fun refreshPreflightUi() {
        val svc = CamExifApp.xposedService
        val activeBg = ContextCompat.getColor(this, R.color.status_active_bg)
        val activeFg = ContextCompat.getColor(this, R.color.status_active_fg)
        val inactiveBg = ContextCompat.getColor(this, R.color.status_inactive_bg)
        val inactiveFg = ContextCompat.getColor(this, R.color.status_inactive_fg)

        if (svc != null) {
            cardDlgLsposed?.setCardBackgroundColor(activeBg)
            tvDlgLsposedTitle?.setTextColor(activeFg)
            tvDlgLsposedDesc?.setTextColor(activeFg)
            tvDlgLsposedTitle?.text = "✓ LSPosed API ${svc.apiVersion}: Đã kích hoạt"
            tvDlgLsposedDesc?.text = "Bắt buộc để hook EXIF & Watermark của com.android.camera."
        } else {
            cardDlgLsposed?.setCardBackgroundColor(inactiveBg)
            tvDlgLsposedTitle?.setTextColor(inactiveFg)
            tvDlgLsposedDesc?.setTextColor(inactiveFg)
            tvDlgLsposedTitle?.text = "✕ LSPosed API 102: Chưa kích hoạt"
            tvDlgLsposedDesc?.text = "Hãy bật module trong LSPosed / Vector và tick scope com.android.camera."
        }

        if (!rootChecked) {
            cardDlgRoot?.setCardBackgroundColor(inactiveBg)
            tvDlgRootTitle?.setTextColor(inactiveFg)
            tvDlgRootDesc?.setTextColor(inactiveFg)
            tvDlgRootTitle?.text = "… Quyền Root (su): Đang kiểm tra..."
            tvDlgRootDesc?.text = "Dùng để tự động Force-Stop và mở lại Camera khi bấm Lưu."
        } else if (hasRoot) {
            cardDlgRoot?.setCardBackgroundColor(activeBg)
            tvDlgRootTitle?.setTextColor(activeFg)
            tvDlgRootDesc?.setTextColor(activeFg)
            tvDlgRootTitle?.text = "✓ Quyền Root (su): Đã cấp"
            tvDlgRootDesc?.text = "Sẵn sàng tự động khởi động lại Camera sau khi lưu cấu hình."
        } else {
            cardDlgRoot?.setCardBackgroundColor(inactiveBg)
            tvDlgRootTitle?.setTextColor(inactiveFg)
            tvDlgRootDesc?.setTextColor(inactiveFg)
            tvDlgRootTitle?.text = "! Quyền Root (su): Chưa cấp (tùy chọn)"
            tvDlgRootDesc?.text = "Module vẫn hook bình thường, nhưng mày sẽ phải tự đóng mở lại Camera khi đổi cấu hình."
        }

        if (svc != null && rootChecked && hasRoot && !preflightAutoDismissed) {
            preflightAutoDismissed = true
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    preflightDialog?.dismiss()
                }
            }, 400)
        }
    }

    private fun updateServiceStatus(service: XposedService?) {
        val rootLabel = when {
            !rootChecked -> "Root: Đang kiểm tra"
            hasRoot -> "Root: Đã cấp"
            else -> "Root: Chưa cấp"
        }
        if (service != null) {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_fg))
            tvStatusSubtitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_fg))
            tvStatusTitle.text = "LSPosed API ${service.apiVersion}: Đã kích hoạt  •  $rootLabel"
            tvStatusSubtitle.text = if (hasRoot) {
                "Bấm Lưu để tự động restart Camera • Chạm thẻ này để kiểm tra lại."
            } else {
                "Chạm thẻ này để cấp Root (tự restart Camera) hoặc tự đóng mở lại Camera."
            }
        } else {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_inactive_bg))
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_inactive_fg))
            tvStatusSubtitle.setTextColor(ContextCompat.getColor(this, R.color.status_inactive_fg))
            tvStatusTitle.text = "LSPosed API 102: Chưa kích hoạt  •  $rootLabel"
            tvStatusSubtitle.text = "Bật module trong LSPosed (scope com.android.camera) • Chạm để kiểm tra lại."
        }
    }

    private fun loadConfigIntoUi() {
        val prefs = (application as CamExifApp).getActivePrefs()
        val cfg = SpoofConfig.fromPrefs(prefs)
        swEnabled.isChecked = cfg.enabled
        etMake.setText(cfg.make)
        etModel.setText(cfg.model)
        etCustomWm.setText(cfg.customWatermarkText)

        swCustomOptical.isChecked = cfg.customOpticalEnabled
        layoutOpticalFields.visibility = if (cfg.customOpticalEnabled) View.VISIBLE else View.GONE
        etFocal35.setText(cfg.focalLength35mm)
        etFNumber.setText(cfg.fNumber)
        etExposure.setText(cfg.exposureTime)
        etIso.setText(cfg.iso)

        swStripXiaomi.isChecked = cfg.stripXiaomiTags
        swStripGps.isChecked = cfg.stripGps

        setExtRow("Software", cfg.softwareMode, cfg.softwareValue)
        setExtRow("LensMake", cfg.lensMakeMode, cfg.lensMakeValue)
        setExtRow("LensModel", cfg.lensModelMode, cfg.lensModelValue)
        setExtRow("Artist", cfg.artistMode, cfg.artistValue)
        setExtRow("Copyright", cfg.copyrightMode, cfg.copyrightValue)
        setExtRow("UserComment", cfg.userCommentMode, cfg.userCommentValue)

        updateWatermarkPreview()
    }

    private fun setExtRow(key: String, mode: TagMode, value: String) {
        val row = extendedRows[key] ?: return
        row.spinner.setSelection(mode.value)
        row.editText.setText(value)
    }

    private fun readExtRow(key: String): Pair<TagMode, String> {
        val row = extendedRows[key] ?: return TagMode.KEEP to ""
        return TagMode.fromInt(row.spinner.selectedItemPosition) to row.editText.text.toString()
    }

    private fun buildConfigFromUi(): SpoofConfig {
        val (swMode, swVal) = readExtRow("Software")
        val (lmkMode, lmkVal) = readExtRow("LensMake")
        val (lmdMode, lmdVal) = readExtRow("LensModel")
        val (artMode, artVal) = readExtRow("Artist")
        val (cprMode, cprVal) = readExtRow("Copyright")
        val (cmtMode, cmtVal) = readExtRow("UserComment")

        return SpoofConfig(
            enabled = swEnabled.isChecked,
            make = etMake.text?.toString().orEmpty().trim(),
            model = etModel.text?.toString().orEmpty().trim(),
            customWatermarkText = etCustomWm.text?.toString().orEmpty().trim(),
            stripXiaomiTags = swStripXiaomi.isChecked,
            stripGps = swStripGps.isChecked,
            customOpticalEnabled = swCustomOptical.isChecked,
            focalLength35mm = etFocal35.text?.toString().orEmpty().trim(),
            fNumber = etFNumber.text?.toString().orEmpty().trim(),
            exposureTime = etExposure.text?.toString().orEmpty().trim(),
            iso = etIso.text?.toString().orEmpty().trim(),
            softwareMode = swMode,
            softwareValue = swVal,
            lensMakeMode = lmkMode,
            lensMakeValue = lmkVal,
            lensModelMode = lmdMode,
            lensModelValue = lmdVal,
            artistMode = artMode,
            artistValue = artVal,
            copyrightMode = cprMode,
            copyrightValue = cprVal,
            userCommentMode = cmtMode,
            userCommentValue = cmtVal
        )
    }

    private fun persistCurrentConfig(): SpoofConfig {
        val cfg = buildConfigFromUi()
        val local = createDeviceProtectedStorageContext().getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        cfg.saveTo(local)
        CamExifApp.xposedService?.let { svc ->
            runCatching { cfg.saveTo(svc.getRemotePreferences(CamExifApp.PREF_NAME)) }
        }
        return cfg
    }

    private fun saveConfigFromUi() {
        persistCurrentConfig()
        Toast.makeText(this, "Đã lưu! Đang khởi động lại Camera...", Toast.LENGTH_SHORT).show()
        restartCameraWithRoot()
    }

    private fun resetTraceAndLaunchCamera() {
        persistCurrentConfig()
        Toast.makeText(this, "Đã xóa log cũ! Đang khởi động lại Camera...", Toast.LENGTH_SHORT).show()
        val cmd = "am force-stop com.android.camera; " +
            "rm -f /data/user/0/com.android.camera/cache/cam_exif_trace.log " +
            "/data/data/com.android.camera/cache/cam_exif_trace.log " +
            "/sdcard/Android/data/com.android.camera/files/cam_exif_trace.log; " +
            "logcat -c; sleep 0.3; " +
            "(am start -n com.android.camera/.Camera || monkey -p com.android.camera -c android.intent.category.LAUNCHER 1)"
        runCameraRestartCommand(cmd)
    }

    private fun exportTraceLog() {
        btnTraceExport.isEnabled = false
        Toast.makeText(this, "Đang xuất Trace Log...", Toast.LENGTH_SHORT).show()
        Thread {
            val script = """
                OUT="/sdcard/Download/cam_exif_trace.txt"
                echo "=== CAM EXIF SPOOFER TRACE ===" > "${'$'}OUT"
                date >> "${'$'}OUT"
                echo "" >> "${'$'}OUT"
                echo "=== [1] INTERNAL TRACE FILE ===" >> "${'$'}OUT"
                if [ -f /data/user/0/com.android.camera/cache/cam_exif_trace.log ]; then
                  cat /data/user/0/com.android.camera/cache/cam_exif_trace.log >> "${'$'}OUT"
                elif [ -f /data/data/com.android.camera/cache/cam_exif_trace.log ]; then
                  cat /data/data/com.android.camera/cache/cam_exif_trace.log >> "${'$'}OUT"
                elif [ -f /sdcard/Android/data/com.android.camera/files/cam_exif_trace.log ]; then
                  cat /sdcard/Android/data/com.android.camera/files/cam_exif_trace.log >> "${'$'}OUT"
                else
                  echo "(cam_exif_trace.log NOT FOUND)" >> "${'$'}OUT"
                fi
                echo "" >> "${'$'}OUT"
                echo "=== [2] LOGCAT ===" >> "${'$'}OUT"
                logcat -d | grep -iE "CamExif|watermark|MIVI|WaterMark" | tail -n 600 >> "${'$'}OUT" 2>&1
                chmod 644 "${'$'}OUT"
                cat "${'$'}OUT"
            """.trimIndent()

            var exitCode = -1
            val output = runCatching {
                val proc = ProcessBuilder("su", "-c", script)
                    .redirectErrorStream(true)
                    .start()
                val text = proc.inputStream.bufferedReader().readText()
                exitCode = proc.waitFor()
                text
            }.getOrElse { "Lỗi chạy su: ${it.message}" }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btnTraceExport.isEnabled = true

                if (exitCode != 0 && !output.contains("=== CAM EXIF SPOOFER TRACE ===")) {
                    Toast.makeText(
                        this,
                        "Không thể xuất Trace Log (hãy kiểm tra quyền Root): $output",
                        Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }

                showTraceExportDialog(output)
            }
        }.start()
    }

    private fun showTraceExportDialog(fullLog: String) {
        val sizeKb = String.format(Locale.US, "%.1f", fullLog.toByteArray().size / 1024.0)
        val preview = if (fullLog.length > 8_000) {
            "... (đang hiển thị 8,000 ký tự cuối) ...\n\n" + fullLog.takeLast(8_000)
        } else {
            fullLog
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val tvPath = TextView(this).apply {
            text = "Đã lưu tại: /sdcard/Download/cam_exif_trace.txt ($sizeKb KB)"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.md_theme_primary))
            setPadding(0, 0, 0, dp(8))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
            )
        }
        val tvLog = TextView(this).apply {
            text = preview
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.md_theme_text_primary))
            setTextIsSelectable(true)
        }
        scroll.addView(tvLog)
        container.addView(tvPath)
        container.addView(scroll)

        MaterialAlertDialogBuilder(this)
            .setTitle("Trace Log ($sizeKb KB)")
            .setView(container)
            .setPositiveButton("Copy Log") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = if (fullLog.length > 200_000) fullLog.takeLast(200_000) else fullLog
                cm.setPrimaryClip(ClipData.newPlainText("CamExifTrace", clipText))
                val note = if (fullLog.length > 200_000) {
                    "Đã copy 200KB cuối (file đầy đủ ở Download/cam_exif_trace.txt)"
                } else {
                    "Đã copy toàn bộ Trace Log!"
                }
                Toast.makeText(this, note, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Chia sẻ") { _, _ ->
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "CamExifSpoofer Trace Log")
                    putExtra(Intent.EXTRA_TEXT, fullLog.takeLast(150_000))
                }
                startActivity(Intent.createChooser(shareIntent, "Chia sẻ Trace Log"))
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun restartCameraWithRoot() {
        val cmd = "am force-stop com.android.camera && sleep 0.3 && " +
            "(am start -n com.android.camera/.Camera || monkey -p com.android.camera -c android.intent.category.LAUNCHER 1)"
        runCameraRestartCommand(cmd)
    }

    private fun runCameraRestartCommand(cmd: String) {
        Thread {
            val exitCode = runCatching {
                val proc = ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start()
                proc.inputStream.bufferedReader().readText()
                proc.waitFor()
            }.getOrDefault(-1)

            if (exitCode != 0) {
                runOnUiThread {
                    val launchIntent = packageManager.getLaunchIntentForPackage("com.android.camera")
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        startActivity(launchIntent)
                    } else {
                        Toast.makeText(
                            this,
                            "Chưa force-stop được Camera (hãy kiểm tra quyền Root).",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun updateWatermarkPreview() {
        val preview = buildConfigFromUi().resolveWatermarkDeviceName()
        tvWatermarkPreview.text = if (preview.isEmpty()) {
            "Khung Watermark: (giữ nguyên mặc định)"
        } else {
            "Khung Watermark sẽ in: $preview"
        }
    }

    private fun showPresetPicker() {
        val prefs = (application as CamExifApp).getActivePrefs()
        val presets = PresetRepository.allPresets(prefs)
        val categories = presets.map { it.category }.distinct()

        MaterialAlertDialogBuilder(this)
            .setTitle("Chọn nhóm thiết bị")
            .setItems(categories.toTypedArray()) { _, catIdx ->
                val cat = categories[catIdx]
                val items = presets.filter { it.category == cat }
                val labels = items.map { p ->
                    val wm = if (p.watermarkText.isNotEmpty()) p.watermarkText else p.model
                    "${p.label}\nEXIF: ${p.make} / ${p.model}  •  WTM: $wm"
                }.toTypedArray()

                val builder = MaterialAlertDialogBuilder(this)
                    .setTitle(cat)
                    .setItems(labels) { _, idx ->
                        val chosen = items[idx]
                        etMake.setText(chosen.make)
                        etModel.setText(chosen.model)
                        etCustomWm.setText(chosen.watermarkText)
                        updateWatermarkPreview()
                    }
                if (cat == "Tự tạo") {
                    builder.setNeutralButton("Xóa preset tự tạo") { _, _ ->
                        showDeleteCustomPresetDialog(items)
                    }
                }
                builder.show()
            }
            .show()
    }

    private fun showDeleteCustomPresetDialog(customs: List<DevicePreset>) {
        val names = customs.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Chọn preset muốn xóa")
            .setItems(names) { _, idx ->
                val prefs = (application as CamExifApp).getActivePrefs()
                PresetRepository.deleteCustomPreset(prefs, names[idx])
                Toast.makeText(this, "Đã xóa preset ${names[idx]}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showSaveCustomPresetDialog() {
        val input = EditText(this).apply {
            hint = "Tên hiển thị Preset (VD: My Leica Q3)"
            setText(etModel.text?.toString().orEmpty())
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.md_theme_text_primary))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Lưu cấu hình hiện tại làm Preset")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val label = input.text.toString().trim()
                if (label.isEmpty()) return@setPositiveButton
                val prefs = (application as CamExifApp).getActivePrefs()
                PresetRepository.saveCustomPreset(
                    prefs,
                    DevicePreset(
                        category = "Tự tạo",
                        label = label,
                        make = etMake.text?.toString().orEmpty().trim(),
                        model = etModel.text?.toString().orEmpty().trim(),
                        watermarkText = etCustomWm.text?.toString().orEmpty().trim(),
                        isCustom = true
                    )
                )
                Toast.makeText(this, "Đã lưu preset '$label'", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }
}
