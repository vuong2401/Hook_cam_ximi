package io.github.camexifspoofer.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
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

    private data class ExtendedRow(
        val key: String,
        val spinner: Spinner,
        val editText: EditText
    )

    private val extendedRows = mutableMapOf<String, ExtendedRow>()

    private val serviceListener: (XposedService?) -> Unit = { svc ->
        runOnUiThread {
            updateServiceStatus(svc)
            loadConfigIntoUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        buildExtendedRows()
        setupListeners()
        loadConfigIntoUi()
        CamExifApp.addServiceListener(serviceListener)
    }

    override fun onDestroy() {
        CamExifApp.removeServiceListener(serviceListener)
        super.onDestroy()
    }

    private fun bindViews() {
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

        specs.forEach { (key, hint) ->
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 8, 0, 8)
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val label = TextView(this).apply {
                text = key
                textSize = 14f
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
            }
            til.addView(et)
            container.addView(header)
            container.addView(til)
            layoutExtendedContainer.addView(container)

            extendedRows[key] = ExtendedRow(key, spinner, et)
        }
    }

    private fun setupListeners() {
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

        findViewById<ExtendedFloatingActionButton>(R.id.fabSave).setOnClickListener {
            saveConfigFromUi()
        }
    }

    private fun updateServiceStatus(service: XposedService?) {
        if (service != null) {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_fg))
            tvStatusSubtitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_fg))
            tvStatusTitle.text = "LSPosed API ${service.apiVersion}: Đã kích hoạt"
            tvStatusSubtitle.text = "RemotePreferences sẵn sàng — lưu cấu hình là khởi động lại Camera ngay."
        } else {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_inactive_bg))
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_inactive_fg))
            tvStatusSubtitle.setTextColor(ContextCompat.getColor(this, R.color.status_inactive_fg))
            tvStatusTitle.text = "LSPosed API 102: Chưa kích hoạt"
            tvStatusSubtitle.text = "Hãy bật module trong LSPosed / Vector (scope com.android.camera)."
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

    private fun saveConfigFromUi() {
        val cfg = buildConfigFromUi()
        val local = createDeviceProtectedStorageContext().getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        cfg.saveTo(local)
        CamExifApp.xposedService?.let { svc ->
            runCatching { cfg.saveTo(svc.getRemotePreferences(CamExifApp.PREF_NAME)) }
        }
        Toast.makeText(this, "Đã lưu! Đang khởi động lại Camera...", Toast.LENGTH_SHORT).show()
        restartCameraWithRoot()
    }

    private fun restartCameraWithRoot() {
        Thread {
            val cmd = "am force-stop com.android.camera && sleep 0.3 && " +
                "(am start -n com.android.camera/.Camera || monkey -p com.android.camera -c android.intent.category.LAUNCHER 1)"
            val exitCode = runCatching {
                val proc = ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start()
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
