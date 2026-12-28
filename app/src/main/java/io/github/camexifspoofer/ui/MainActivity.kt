// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.camexifspoofer.BuildConfig
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.R
import io.github.camexifspoofer.model.DevicePreset
import io.github.camexifspoofer.model.FocalCalcMode
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.PresetRepository
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.TagMode
import io.github.camexifspoofer.model.WatermarkLocationDetail
import io.github.camexifspoofer.model.WatermarkLocationMode
import io.github.camexifspoofer.service.LogRecorderService
import io.github.camexifspoofer.util.BuildIntegrityChecker
import io.github.camexifspoofer.util.IntegrityReport
import io.github.camexifspoofer.util.IntegrityStatus
import io.github.libxposed.service.XposedService
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        private const val KEY_SELECTED_TAB = "selected_tab"
        private const val TAB_HOME = 0
        private const val TAB_SPOOF = 1
        private const val TAB_PRIVACY = 2
        const val TAB_SETTINGS = 3
        private const val CUSTOM_BG_SOURCE_MAX_EDGE_PX = 2400
        private const val CUSTOM_BG_SOURCE_JPEG_QUALITY = 92
        private const val CUSTOM_BG_PENDING_SOURCE_FILE_NAME = "custom_bg_source_pending.jpg"
    }

    // Top chrome, background layers & tabs
    private lateinit var rootContainer: View
    private lateinit var backdropContentRoot: View
    private lateinit var ivCustomBg: ImageView
    private lateinit var viewBgScrim: View
    private lateinit var rootCoordinator: View
    private lateinit var appBar: AppBarLayout
    private lateinit var tvAppBarTitle: TextView
    private lateinit var tvAppBarBadge: TextView
    private lateinit var fabSave: ExtendedFloatingActionButton
    private lateinit var liquidGlassNavBar: LiquidGlassNavBar

    private lateinit var tabPages: List<NestedScrollView>
    private val tabTitleRes = intArrayOf(
        R.string.nav_home,
        R.string.nav_spoof,
        R.string.nav_privacy,
        R.string.nav_settings
    )

    // Tab 1: Home (Status Display Only)
    private lateinit var cardHomeIntegrityWarning: MaterialCardView
    private lateinit var ivHomeIntegrityWarning: ImageView
    private lateinit var tvHomeIntegrityTitle: TextView
    private lateinit var tvHomeIntegrityBody: TextView
    private lateinit var btnHomeIntegrityGithub: MaterialButton

    private lateinit var cardHomeStatus: MaterialCardView
    private lateinit var tvHomeStatusTitle: TextView
    private lateinit var tvHomeMasterBadge: TextView
    private lateinit var tvHomeStatusSubtitle: TextView
    private lateinit var cardHomeSummary: MaterialCardView
    private lateinit var tvHomeSummaryLine1: TextView

    private lateinit var cardHomeOptical: MaterialCardView
    private lateinit var tvHomeOpticalTitle: TextView
    private lateinit var tvHomeOpticalBadge: TextView
    private lateinit var tvHomeOpticalDetail: TextView

    private lateinit var cardHomeGps: MaterialCardView
    private lateinit var tvHomeGpsTitle: TextView
    private lateinit var tvHomeGpsBadge: TextView
    private lateinit var tvHomeGpsDetail: TextView

    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusHeader: TextView
    private lateinit var tvLsposedLabel: TextView
    private lateinit var tvLsposedStatus: TextView
    private lateinit var tvRootLabel: TextView
    private lateinit var tvRootStatus: TextView
    private lateinit var tvStatusHint: TextView

    private lateinit var cardDeviceInfo: MaterialCardView
    private lateinit var tvDeviceInfoHeader: TextView
    private lateinit var tvInfoDevice: TextView
    private lateinit var tvInfoOs: TextView
    private lateinit var tvInfoCamera: TextView
    private lateinit var tvInfoModule: TextView

    // Tab 2: Spoof
    private lateinit var cardMaster: MaterialCardView
    private lateinit var swEnabled: MaterialSwitch
    private lateinit var tvMasterSubtitle: TextView
    private lateinit var cardDeviceSpoof: MaterialCardView
    private lateinit var btnChoosePreset: MaterialButton
    private lateinit var btnSavePreset: MaterialButton
    private lateinit var tilMake: TextInputLayout
    private lateinit var tilModel: TextInputLayout
    private lateinit var tilCustomWm: TextInputLayout
    private lateinit var etMake: TextInputEditText
    private lateinit var etModel: TextInputEditText
    private lateinit var etCustomWm: TextInputEditText
    private lateinit var cardWmPreview: MaterialCardView
    private lateinit var tvWatermarkPreview: TextView

    private lateinit var cardOptical: MaterialCardView
    private lateinit var swCustomOptical: MaterialSwitch
    private lateinit var tvOpticalSubtitle: TextView
    private lateinit var layoutOpticalFields: LinearLayout
    private lateinit var divOpticalHideWtm: MaterialDivider
    private lateinit var switchHideWtmExif: MaterialSwitch
    private lateinit var tvHideWtmExifSubtitle: TextView
    private lateinit var tilFocal35: TextInputLayout
    private lateinit var tilFNumber: TextInputLayout
    private lateinit var tilExposure: TextInputLayout
    private lateinit var tilIso: TextInputLayout
    private lateinit var etFocal35: TextInputEditText
    private lateinit var cardFocalCalcMode: MaterialCardView
    private lateinit var tvFocalCalcModeLabel: TextView
    private lateinit var tvFocalCalcModeValue: TextView
    private lateinit var tvFocalPreview: TextView
    private lateinit var etFNumber: TextInputEditText
    private lateinit var etExposure: TextInputEditText
    private lateinit var etIso: TextInputEditText
    private var selectedFocalCalcMode: FocalCalcMode = FocalCalcMode.AUTO_PHONE

    // Tab 3: Privacy & Extended EXIF
    private lateinit var cardExtendedExif: MaterialCardView
    private lateinit var layoutExtendedContainer: LinearLayout
    private lateinit var cardPrivacyGallery: MaterialCardView
    private lateinit var swStripGps: MaterialSwitch
    private lateinit var tvStripGpsSubtitle: TextView
    private lateinit var layoutWatermarkLocation: LinearLayout
    private lateinit var cardWmLocationMode: MaterialCardView
    private lateinit var tvWmLocationModeLabel: TextView
    private lateinit var tvWmLocationModeValue: TextView
    private lateinit var layoutWmLocationDetail: LinearLayout
    private lateinit var tvWmLocationDetailLabel: TextView
    private lateinit var cgWmLocationDetail: ChipGroup
    private lateinit var chipWmLocationFull: Chip
    private lateinit var chipWmLocationShort: Chip
    private lateinit var tilCustomLocation: TextInputLayout
    private lateinit var etCustomLocation: TextInputEditText
    private lateinit var swStripXiaomi: MaterialSwitch
    private lateinit var tvStripXiaomiSubtitle: TextView
    private var selectedWmLocMode: WatermarkLocationMode = WatermarkLocationMode.AUTO_VI
    private var selectedWmLocDetail: WatermarkLocationDetail = WatermarkLocationDetail.FULL

    // Tab 4: Settings
    private lateinit var cardSettingsAppearance: MaterialCardView
    private lateinit var rowSettingLanguage: View
    private lateinit var tvSettingLanguageValue: TextView
    private lateinit var rowSettingTheme: View
    private lateinit var tvSettingThemeValue: TextView
    private lateinit var swFloatingNav: MaterialSwitch
    private lateinit var tvFloatingNavSubtitle: TextView

    private lateinit var cardSettingsLiquidGlass: MaterialCardView
    private lateinit var swLiquidGlass: MaterialSwitch
    private lateinit var tvLiquidGlassSubtitle: TextView
    private lateinit var layoutGlassSliders: LinearLayout
    private lateinit var tvGlassOpacityValue: TextView
    private lateinit var sliderGlassOpacity: Slider
    private lateinit var tvGlassBlurValue: TextView
    private lateinit var sliderGlassBlur: Slider
    private lateinit var tvGlassBlurUnsupported: TextView

    private lateinit var cardSettingsCustomBg: MaterialCardView
    private lateinit var tvCustomBgSubtitle: TextView
    private lateinit var tvCustomBgStatus: TextView
    private lateinit var btnPickCustomBg: MaterialButton
    private lateinit var btnRecropCustomBg: MaterialButton
    private lateinit var btnRemoveCustomBg: MaterialButton
    private lateinit var layoutCustomBgSliders: LinearLayout
    private lateinit var tvBgBlurValue: TextView
    private lateinit var sliderBgBlur: Slider
    private lateinit var tvBgDimValue: TextView
    private lateinit var sliderBgDim: Slider
    private lateinit var tvBgBlurUnsupported: TextView

    private lateinit var cardSettingsColorEngine: MaterialCardView
    private lateinit var swDynamicColor: MaterialSwitch
    private lateinit var tvDynamicColorSubtitle: TextView
    private lateinit var rowSettingColorSpec: View
    private lateinit var tvSettingColorSpecValue: TextView
    private lateinit var rowSettingPaletteStyle: View
    private lateinit var tvSettingPaletteStyleValue: TextView

    private lateinit var cardSettingsDiagnostics: MaterialCardView
    private lateinit var tvRecordLogStatus: TextView
    private lateinit var btnRecordLogs: MaterialButton
    private lateinit var btnClearDexCache: MaterialButton

    private lateinit var cardHomeAbout: MaterialCardView
    private lateinit var tvAboutAppName: TextView
    private lateinit var tvAboutIntegrityBadge: TextView
    private lateinit var tvAboutVersion: TextView
    private lateinit var tvAboutFreeNotice: TextView
    private lateinit var cardAboutSha256: MaterialCardView
    private lateinit var tvAboutSha256Label: TextView
    private lateinit var tvAboutSha256: TextView
    private lateinit var ivAboutCopy: ImageView
    private lateinit var btnAboutGithub: MaterialButton
    private lateinit var btnAboutLicense: MaterialButton

    private lateinit var integrityReport: IntegrityReport
    private lateinit var palette: ThemePalette
    private var currentTab: Int = TAB_HOME
    private var lastSysBarBottom: Int = 0
    private var lastImeBottom: Int = 0
    private var isBindingUi: Boolean = false
    private var loadedFromRemoteOnce: Boolean = false
    private var customBgBitmap: Bitmap? = null
    private var isImportingCustomBg: Boolean = false
    private var saveLogDialog: AlertDialog? = null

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
        val label: TextView,
        val spinner: Spinner,
        val til: TextInputLayout,
        val editText: TextInputEditText
    )

    private val extendedRows = mutableMapOf<String, ExtendedRow>()

    private val requestNotifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        launchLogRecorderService()
    }

    private val logTickerRunnable = object : Runnable {
        override fun run() {
            if (LogRecorderService.isRecording) {
                updateLogRecorderUi()
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val logRecorderListener = object : LogRecorderService.Listener {
        override fun onStateChanged(isRecording: Boolean) {
            if (isFinishing || isDestroyed) return
            updateLogRecorderUi()
            if (isRecording) {
                startLogTicker()
            } else {
                stopLogTicker()
            }
        }

        override fun onRecordingFinished(result: LogRecorderService.RecordingResult) {
            if (isFinishing || isDestroyed) return
            stopLogTicker()
            updateLogRecorderUi()
            showSaveRecordedLogDialog(result)
        }

        override fun onRecordingError(message: String) {
            if (isFinishing || isDestroyed) return
            stopLogTicker()
            updateLogRecorderUi()
            Toast.makeText(
                this@MainActivity,
                getString(R.string.log_recording_error_toast, message),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val pickVisualMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            importCustomBackgroundFromUri(uri)
        }
    }

    private val pickImageFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            importCustomBackgroundFromUri(uri)
        }
    }

    private val serviceListener: (XposedService?) -> Unit = { svc ->
        runOnUiThread {
            updateServiceStatus(svc)
            refreshPreflightUi()
            if (svc != null && !loadedFromRemoteOnce) {
                loadedFromRemoteOnce = true
                loadConfigIntoUi()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        palette = ThemeColorEngine.resolve(this)
        integrityReport = BuildIntegrityChecker.verify(this)
        setContentView(R.layout.activity_main)

        currentTab = savedInstanceState?.getInt(KEY_SELECTED_TAB, TAB_HOME)
            ?: if (intent?.hasExtra(EXTRA_OPEN_TAB) == true) {
                intent.getIntExtra(EXTRA_OPEN_TAB, TAB_HOME)
            } else {
                TAB_HOME
            }

        bindViews()
        setupLiquidGlassNavBar()
        buildExtendedRows()
        populateDeviceInfoCard()
        populateIntegrityAndAboutInfo()
        bindSettingsValues()
        applyEdgeToEdgeInsets()
        setupListeners()
        applyThemePalette(palette)
        selectTab(currentTab, animate = false)
        applyBottomBarStyle()
        loadCustomBackgroundIfEnabled()

        if (savedInstanceState == null) {
            loadConfigIntoUi()
            loadedFromRemoteOnce = CamExifApp.xposedService != null
        } else {
            loadConfigIntoUi()
            restoreTransientState(savedInstanceState)
        }

        CamExifApp.addServiceListener(serviceListener)
        LogRecorderService.addListener(logRecorderListener)

        supportFragmentManager.setFragmentResultListener(
            BackgroundCropDialogFragment.REQUEST_KEY,
            this
        ) { _, bundle ->
            if (bundle.getBoolean(BackgroundCropDialogFragment.RESULT_APPLIED, false)) {
                reloadCustomBackgroundAfterCrop()
            }
        }

        if (savedInstanceState == null) {
            showPreflightCheckDialog(autoDismissWhenAllOk = true)
        } else {
            runEnvironmentCheck()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_OPEN_TAB)) {
            selectTab(intent.getIntExtra(EXTRA_OPEN_TAB, currentTab), animate = false)
        }
    }

    override fun onResume() {
        super.onResume()
        updateLogRecorderUi()
        if (LogRecorderService.isRecording) {
            startLogTicker()
        } else {
            val pending = LogRecorderService.pendingResult
            if (pending != null && pending.tempFile.exists() && saveLogDialog?.isShowing != true) {
                showSaveRecordedLogDialog(pending)
            }
        }
    }

    override fun onPause() {
        stopLogTicker()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SELECTED_TAB, currentTab)
        outState.putString("state_focal_mode", selectedFocalCalcMode.key)
        outState.putString("state_wm_loc_mode", selectedWmLocMode.key)
        outState.putString("state_wm_loc_detail", selectedWmLocDetail.key)
        extendedRows.forEach { (key, row) ->
            outState.putInt("state_ext_mode_$key", row.spinner.selectedItemPosition)
            outState.putString("state_ext_val_$key", row.editText.text?.toString().orEmpty())
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        isBindingUi = true
        super.onRestoreInstanceState(savedInstanceState)
        isBindingUi = false
        layoutOpticalFields.visibility = if (swCustomOptical.isChecked) View.VISIBLE else View.GONE
        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateHomeSummary()
    }

    private fun restoreTransientState(savedInstanceState: Bundle) {
        isBindingUi = true
        savedInstanceState.getString("state_focal_mode")?.let {
            selectedFocalCalcMode = FocalCalcMode.fromKey(it)
        }
        savedInstanceState.getString("state_wm_loc_mode")?.let {
            selectedWmLocMode = WatermarkLocationMode.fromKey(it)
        }
        savedInstanceState.getString("state_wm_loc_detail")?.let {
            selectedWmLocDetail = WatermarkLocationDetail.fromKey(it)
            if (selectedWmLocDetail == WatermarkLocationDetail.SHORT) {
                chipWmLocationShort.isChecked = true
            } else {
                chipWmLocationFull.isChecked = true
            }
        }
        extendedRows.forEach { (key, row) ->
            if (savedInstanceState.containsKey("state_ext_mode_$key")) {
                val modePos = savedInstanceState.getInt("state_ext_mode_$key", 0)
                val value = savedInstanceState.getString("state_ext_val_$key", "")
                setExtRow(key, TagMode.fromInt(modePos), value)
            }
        }
        layoutOpticalFields.visibility = if (swCustomOptical.isChecked) View.VISIBLE else View.GONE
        isBindingUi = false
        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateHomeSummary()
    }

    override fun onDestroy() {
        stopLogTicker()
        mainHandler.removeCallbacksAndMessages(null)
        preflightDialog?.dismiss()
        preflightDialog = null
        saveLogDialog?.dismiss()
        saveLogDialog = null
        LogRecorderService.removeListener(logRecorderListener)
        CamExifApp.removeServiceListener(serviceListener)
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        backdropContentRoot = findViewById(R.id.backdropContentRoot)
        ivCustomBg = findViewById(R.id.ivCustomBg)
        viewBgScrim = findViewById(R.id.viewBgScrim)
        rootCoordinator = findViewById(R.id.rootCoordinator)
        appBar = findViewById(R.id.appBar)
        tvAppBarTitle = findViewById(R.id.tvAppBarTitle)
        tvAppBarBadge = findViewById(R.id.tvAppBarBadge)
        fabSave = findViewById(R.id.fabSave)
        liquidGlassNavBar = findViewById(R.id.liquidGlassNavBar)

        tabPages = listOf(
            findViewById(R.id.tabHome),
            findViewById(R.id.tabSpoof),
            findViewById(R.id.tabPrivacy),
            findViewById(R.id.tabSettings)
        )

        // Tab 1: Home
        cardHomeIntegrityWarning = findViewById(R.id.cardHomeIntegrityWarning)
        ivHomeIntegrityWarning = findViewById(R.id.ivHomeIntegrityWarning)
        tvHomeIntegrityTitle = findViewById(R.id.tvHomeIntegrityTitle)
        tvHomeIntegrityBody = findViewById(R.id.tvHomeIntegrityBody)
        btnHomeIntegrityGithub = findViewById(R.id.btnHomeIntegrityGithub)

        cardHomeStatus = findViewById(R.id.cardHomeStatus)
        tvHomeStatusTitle = findViewById(R.id.tvHomeStatusTitle)
        tvHomeMasterBadge = findViewById(R.id.tvHomeMasterBadge)
        tvHomeStatusSubtitle = findViewById(R.id.tvHomeStatusSubtitle)
        cardHomeSummary = findViewById(R.id.cardHomeSummary)
        tvHomeSummaryLine1 = findViewById(R.id.tvHomeSummaryLine1)

        cardHomeOptical = findViewById(R.id.cardHomeOptical)
        tvHomeOpticalTitle = findViewById(R.id.tvHomeOpticalTitle)
        tvHomeOpticalBadge = findViewById(R.id.tvHomeOpticalBadge)
        tvHomeOpticalDetail = findViewById(R.id.tvHomeOpticalDetail)

        cardHomeGps = findViewById(R.id.cardHomeGps)
        tvHomeGpsTitle = findViewById(R.id.tvHomeGpsTitle)
        tvHomeGpsBadge = findViewById(R.id.tvHomeGpsBadge)
        tvHomeGpsDetail = findViewById(R.id.tvHomeGpsDetail)

        cardStatus = findViewById(R.id.cardStatus)
        tvStatusHeader = findViewById(R.id.tvStatusHeader)
        tvLsposedLabel = findViewById(R.id.tvLsposedLabel)
        tvLsposedStatus = findViewById(R.id.tvLsposedStatus)
        tvRootLabel = findViewById(R.id.tvRootLabel)
        tvRootStatus = findViewById(R.id.tvRootStatus)
        tvStatusHint = findViewById(R.id.tvStatusHint)

        cardDeviceInfo = findViewById(R.id.cardDeviceInfo)
        tvDeviceInfoHeader = findViewById(R.id.tvDeviceInfoHeader)
        tvInfoDevice = findViewById(R.id.tvInfoDevice)
        tvInfoOs = findViewById(R.id.tvInfoOs)
        tvInfoCamera = findViewById(R.id.tvInfoCamera)
        tvInfoModule = findViewById(R.id.tvInfoModule)

        // Tab 2: Spoof
        cardMaster = findViewById(R.id.cardMaster)
        swEnabled = findViewById(R.id.swEnabled)
        tvMasterSubtitle = findViewById(R.id.tvMasterSubtitle)
        cardDeviceSpoof = findViewById(R.id.cardDeviceSpoof)
        btnChoosePreset = findViewById(R.id.btnChoosePreset)
        btnSavePreset = findViewById(R.id.btnSavePreset)
        tilMake = findViewById(R.id.tilMake)
        tilModel = findViewById(R.id.tilModel)
        tilCustomWm = findViewById(R.id.tilCustomWm)
        etMake = findViewById(R.id.etMake)
        etModel = findViewById(R.id.etModel)
        etCustomWm = findViewById(R.id.etCustomWm)
        cardWmPreview = findViewById(R.id.cardWmPreview)
        tvWatermarkPreview = findViewById(R.id.tvWatermarkPreview)

        cardOptical = findViewById(R.id.cardOptical)
        swCustomOptical = findViewById(R.id.swCustomOptical)
        tvOpticalSubtitle = findViewById(R.id.tvOpticalSubtitle)
        layoutOpticalFields = findViewById(R.id.layoutOpticalFields)
        divOpticalHideWtm = findViewById(R.id.divOpticalHideWtm)
        switchHideWtmExif = findViewById(R.id.switchHideWtmExif)
        tvHideWtmExifSubtitle = findViewById(R.id.tvHideWtmExifSubtitle)
        tilFocal35 = findViewById(R.id.tilFocal35)
        tilFNumber = findViewById(R.id.tilFNumber)
        tilExposure = findViewById(R.id.tilExposure)
        tilIso = findViewById(R.id.tilIso)
        etFocal35 = findViewById(R.id.etFocal35)
        cardFocalCalcMode = findViewById(R.id.cardFocalCalcMode)
        tvFocalCalcModeLabel = findViewById(R.id.tvFocalCalcModeLabel)
        tvFocalCalcModeValue = findViewById(R.id.tvFocalCalcModeValue)
        tvFocalPreview = findViewById(R.id.tvFocalPreview)
        etFNumber = findViewById(R.id.etFNumber)
        etExposure = findViewById(R.id.etExposure)
        etIso = findViewById(R.id.etIso)

        // Tab 3: Privacy
        cardExtendedExif = findViewById(R.id.cardExtendedExif)
        layoutExtendedContainer = findViewById(R.id.layoutExtendedContainer)
        cardPrivacyGallery = findViewById(R.id.cardPrivacyGallery)
        swStripGps = findViewById(R.id.swStripGps)
        tvStripGpsSubtitle = findViewById(R.id.tvStripGpsSubtitle)
        layoutWatermarkLocation = findViewById(R.id.layoutWatermarkLocation)
        cardWmLocationMode = findViewById(R.id.cardWmLocationMode)
        tvWmLocationModeLabel = findViewById(R.id.tvWmLocationModeLabel)
        tvWmLocationModeValue = findViewById(R.id.tvWmLocationModeValue)
        layoutWmLocationDetail = findViewById(R.id.layoutWmLocationDetail)
        tvWmLocationDetailLabel = findViewById(R.id.tvWmLocationDetailLabel)
        cgWmLocationDetail = findViewById(R.id.cgWmLocationDetail)
        chipWmLocationFull = findViewById(R.id.chipWmLocationFull)
        chipWmLocationShort = findViewById(R.id.chipWmLocationShort)
        tilCustomLocation = findViewById(R.id.tilCustomLocation)
        etCustomLocation = findViewById(R.id.etCustomLocation)
        swStripXiaomi = findViewById(R.id.swStripXiaomi)
        tvStripXiaomiSubtitle = findViewById(R.id.tvStripXiaomiSubtitle)

        // Tab 4: Settings
        cardSettingsAppearance = findViewById(R.id.cardSettingsAppearance)
        rowSettingLanguage = findViewById(R.id.rowSettingLanguage)
        tvSettingLanguageValue = findViewById(R.id.tvSettingLanguageValue)
        rowSettingTheme = findViewById(R.id.rowSettingTheme)
        tvSettingThemeValue = findViewById(R.id.tvSettingThemeValue)
        swFloatingNav = findViewById(R.id.swFloatingNav)
        tvFloatingNavSubtitle = findViewById(R.id.tvFloatingNavSubtitle)

        cardSettingsLiquidGlass = findViewById(R.id.cardSettingsLiquidGlass)
        swLiquidGlass = findViewById(R.id.swLiquidGlass)
        tvLiquidGlassSubtitle = findViewById(R.id.tvLiquidGlassSubtitle)
        layoutGlassSliders = findViewById(R.id.layoutGlassSliders)
        tvGlassOpacityValue = findViewById(R.id.tvGlassOpacityValue)
        sliderGlassOpacity = findViewById(R.id.sliderGlassOpacity)
        tvGlassBlurValue = findViewById(R.id.tvGlassBlurValue)
        sliderGlassBlur = findViewById(R.id.sliderGlassBlur)
        tvGlassBlurUnsupported = findViewById(R.id.tvGlassBlurUnsupported)

        cardSettingsCustomBg = findViewById(R.id.cardSettingsCustomBg)
        tvCustomBgSubtitle = findViewById(R.id.tvCustomBgSubtitle)
        tvCustomBgStatus = findViewById(R.id.tvCustomBgStatus)
        btnPickCustomBg = findViewById(R.id.btnPickCustomBg)
        btnRecropCustomBg = findViewById(R.id.btnRecropCustomBg)
        btnRemoveCustomBg = findViewById(R.id.btnRemoveCustomBg)
        layoutCustomBgSliders = findViewById(R.id.layoutCustomBgSliders)
        tvBgBlurValue = findViewById(R.id.tvBgBlurValue)
        sliderBgBlur = findViewById(R.id.sliderBgBlur)
        tvBgDimValue = findViewById(R.id.tvBgDimValue)
        sliderBgDim = findViewById(R.id.sliderBgDim)
        tvBgBlurUnsupported = findViewById(R.id.tvBgBlurUnsupported)

        cardSettingsColorEngine = findViewById(R.id.cardSettingsColorEngine)
        swDynamicColor = findViewById(R.id.swDynamicColor)
        tvDynamicColorSubtitle = findViewById(R.id.tvDynamicColorSubtitle)
        rowSettingColorSpec = findViewById(R.id.rowSettingColorSpec)
        tvSettingColorSpecValue = findViewById(R.id.tvSettingColorSpecValue)
        rowSettingPaletteStyle = findViewById(R.id.rowSettingPaletteStyle)
        tvSettingPaletteStyleValue = findViewById(R.id.tvSettingPaletteStyleValue)

        cardSettingsDiagnostics = findViewById(R.id.cardSettingsDiagnostics)
        tvRecordLogStatus = findViewById(R.id.tvRecordLogStatus)
        btnRecordLogs = findViewById(R.id.btnRecordLogs)
        btnClearDexCache = findViewById(R.id.btnClearDexCache)

        cardHomeAbout = findViewById(R.id.cardHomeAbout)
        tvAboutAppName = findViewById(R.id.tvAboutAppName)
        tvAboutIntegrityBadge = findViewById(R.id.tvAboutIntegrityBadge)
        tvAboutVersion = findViewById(R.id.tvAboutVersion)
        tvAboutFreeNotice = findViewById(R.id.tvAboutFreeNotice)
        cardAboutSha256 = findViewById(R.id.cardAboutSha256)
        tvAboutSha256Label = findViewById(R.id.tvAboutSha256Label)
        tvAboutSha256 = findViewById(R.id.tvAboutSha256)
        ivAboutCopy = findViewById(R.id.ivAboutCopy)
        btnAboutGithub = findViewById(R.id.btnAboutGithub)
        btnAboutLicense = findViewById(R.id.btnAboutLicense)
    }

    private fun populateDeviceInfoCard() {
        tvInfoDevice.text = LogExporter.getDeviceDisplayName()
        tvInfoOs.text = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val camInfo = LogExporter.getCameraAppInfo(this)
        tvInfoCamera.text = if (camInfo.installed) {
            "${camInfo.versionName} (${camInfo.versionCode})"
        } else {
            getString(R.string.home_camera_not_found)
        }
        tvInfoModule.text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    }

    private fun populateIntegrityAndAboutInfo() {
        val showWarning = integrityReport.status == IntegrityStatus.TAMPERED_PACKAGE ||
            integrityReport.status == IntegrityStatus.UNOFFICIAL_SIGNATURE
        cardHomeIntegrityWarning.visibility = if (showWarning) View.VISIBLE else View.GONE

        tvAboutVersion.text = getString(
            R.string.about_version_fmt,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE
        )
        val shortSha = BuildIntegrityChecker.formatShortSha256(integrityReport.actualSha256)
        tvAboutSha256.text = shortSha
        val hasSha = integrityReport.actualSha256.isNotEmpty()
        cardAboutSha256.isClickable = hasSha
        cardAboutSha256.isFocusable = hasSha
        ivAboutCopy.visibility = if (hasSha) View.VISIBLE else View.GONE
    }

    private fun setupLiquidGlassNavBar() {
        liquidGlassNavBar.setTabs(
            listOf(
                LiquidGlassNavBar.TabSpec(TAB_HOME, R.drawable.ic_nav_home, R.string.nav_home),
                LiquidGlassNavBar.TabSpec(TAB_SPOOF, R.drawable.ic_nav_spoof, R.string.nav_spoof),
                LiquidGlassNavBar.TabSpec(TAB_PRIVACY, R.drawable.ic_nav_privacy, R.string.nav_privacy),
                LiquidGlassNavBar.TabSpec(TAB_SETTINGS, R.drawable.ic_nav_settings, R.string.nav_settings)
            )
        ) { tabIdx ->
            if (currentTab != tabIdx) {
                selectTab(tabIdx, animate = true)
            }
        }
        liquidGlassNavBar.setBlurSourceView(backdropContentRoot)
    }

    private fun applyEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            lastSysBarBottom = sysBars.bottom
            lastImeBottom = ime.bottom

            appBar.setPadding(0, sysBars.top, 0, 0)
            applyBottomBarStyle()
            insets
        }
    }

    private fun isFloatingNavEnabled(): Boolean =
        CamExifApp.getUiPrefs(this).getBoolean(CamExifApp.KEY_FLOATING_NAV, true)

    private fun isLiquidGlassEnabled(): Boolean =
        CamExifApp.getUiPrefs(this).getBoolean(CamExifApp.KEY_LIQUID_GLASS_ENABLED, true)

    private fun getGlassOpacity(): Int =
        CamExifApp.getUiPrefs(this).getInt(CamExifApp.KEY_GLASS_OPACITY, CamExifApp.DEFAULT_GLASS_OPACITY)
            .coerceIn(10, 95)

    private fun getGlassBlurDp(): Int =
        CamExifApp.getUiPrefs(this).getInt(CamExifApp.KEY_GLASS_BLUR_DP, CamExifApp.DEFAULT_GLASS_BLUR_DP)
            .coerceIn(0, 30)

    private fun isCustomBgEnabled(): Boolean =
        CamExifApp.getUiPrefs(this).getBoolean(CamExifApp.KEY_CUSTOM_BG_ENABLED, false)

    private fun getBgBlurDp(): Int =
        CamExifApp.getUiPrefs(this).getInt(CamExifApp.KEY_BG_BLUR_DP, CamExifApp.DEFAULT_BG_BLUR_DP)
            .coerceIn(0, 25)

    private fun getBgDimAlpha(): Int =
        CamExifApp.getUiPrefs(this).getInt(CamExifApp.KEY_BG_DIM_ALPHA, CamExifApp.DEFAULT_BG_DIM_ALPHA)
            .coerceIn(0, 85)

    private fun customBgFile(): File = File(filesDir, CamExifApp.CUSTOM_BG_FILE_NAME)

    private fun customBgSourceFile(): File = File(filesDir, CamExifApp.CUSTOM_BG_SOURCE_FILE_NAME)

    private fun customBgPendingSourceFile(): File = File(filesDir, CUSTOM_BG_PENDING_SOURCE_FILE_NAME)

    private fun hasActiveCustomBackground(): Boolean = isCustomBgEnabled() && customBgBitmap != null

    private fun applyBottomBarStyle() {
        val floating = isFloatingNavEnabled()
        val navLp = liquidGlassNavBar.layoutParams as? ViewGroup.MarginLayoutParams
        val imeOpen = lastImeBottom > lastSysBarBottom

        if (navLp != null) {
            if (floating) {
                navLp.marginStart = dp(16)
                navLp.marginEnd = dp(16)
                navLp.bottomMargin = dp(12) + lastSysBarBottom
            } else {
                navLp.marginStart = 0
                navLp.marginEnd = 0
                navLp.bottomMargin = 0
            }
            liquidGlassNavBar.layoutParams = navLp
        }

        liquidGlassNavBar.applyStyle(
            themePalette = palette,
            floating = floating,
            liquidGlass = isLiquidGlassEnabled(),
            opacityPercent = getGlassOpacity(),
            blurDp = getGlassBlurDp(),
            dockedBottomInset = lastSysBarBottom
        )

        // Hide bottom bar while soft keyboard is raised so editing inputs is unobstructed
        liquidGlassNavBar.visibility = if (imeOpen) View.GONE else View.VISIBLE

        liquidGlassNavBar.post {
            updateFabAndScrollOffsets()
            liquidGlassNavBar.refreshBackdropBlur()
        }
        updateFabAndScrollOffsets()
    }

    private fun updateFabAndScrollOffsets() {
        val floating = isFloatingNavEnabled()
        val imeOpen = lastImeBottom > lastSysBarBottom
        val measuredBarHeight = liquidGlassNavBar.height.takeIf { it > 0 }
            ?: if (floating) dp(68) else dp(68) + lastSysBarBottom

        val barTopOccupancy = if (imeOpen) {
            lastImeBottom
        } else if (floating) {
            lastSysBarBottom + dp(12) + measuredBarHeight
        } else {
            measuredBarHeight
        }

        val fabLp = fabSave.layoutParams as? ViewGroup.MarginLayoutParams
        if (fabLp != null) {
            fabLp.bottomMargin = barTopOccupancy + dp(12)
            fabSave.layoutParams = fabLp
        }

        val fabExtra = dp(72)
        val noFabPadding = barTopOccupancy + dp(20)
        val withFabPadding = barTopOccupancy + fabExtra + dp(20)

        tabPages.forEachIndexed { idx, scrollView ->
            val bottomPad = if (idx == TAB_SPOOF || idx == TAB_PRIVACY) withFabPadding else noFabPadding
            scrollView.setPadding(
                scrollView.paddingLeft,
                scrollView.paddingTop,
                scrollView.paddingRight,
                bottomPad
            )
        }
    }

    private fun selectTab(index: Int, animate: Boolean = true) {
        currentTab = index.coerceIn(0, tabPages.lastIndex)

        tabPages.forEachIndexed { i, page ->
            val show = i == currentTab
            if (show) {
                if (page.visibility != View.VISIBLE) {
                    page.visibility = View.VISIBLE
                    if (animate) {
                        page.alpha = 0.85f
                        page.animate().alpha(1f).setDuration(140).start()
                    } else {
                        page.alpha = 1f
                    }
                }
            } else {
                page.visibility = View.GONE
            }
        }

        // Show Save FAB only on Tab 2 (Spoof) and Tab 3 (Privacy)
        val showFab = currentTab == TAB_SPOOF || currentTab == TAB_PRIVACY
        fabSave.visibility = if (showFab) View.VISIBLE else View.GONE

        tvAppBarBadge.text = getString(tabTitleRes[currentTab])
        liquidGlassNavBar.setSelectedTab(currentTab, animate)
        liquidGlassNavBar.refreshBackdropBlur()
        if (currentTab == TAB_HOME) {
            updateHomeSummary()
        }
    }

    private fun applySurfaceAndCardAppearance() {
        val p = palette
        val customBgActive = hasActiveCustomBackground()
        val liquidGlass = isLiquidGlassEnabled()
        val glassOpacity = getGlassOpacity()

        rootContainer.setBackgroundColor(p.surface)
        backdropContentRoot.setBackgroundColor(p.surface)

        if (customBgActive) {
            ivCustomBg.visibility = View.VISIBLE
            viewBgScrim.visibility = View.VISIBLE
            appBar.setBackgroundColor(Color.TRANSPARENT)
            applyCustomBgVisualEffects()
        } else {
            ivCustomBg.visibility = View.GONE
            viewBgScrim.visibility = View.GONE
            appBar.setBackgroundColor(p.surface)
        }

        val surfaceCards = listOf(
            cardHomeStatus, cardHomeOptical, cardHomeGps, cardStatus, cardDeviceInfo,
            cardMaster, cardDeviceSpoof, cardOptical,
            cardExtendedExif, cardPrivacyGallery,
            cardSettingsAppearance, cardSettingsLiquidGlass, cardSettingsCustomBg,
            cardSettingsColorEngine, cardSettingsDiagnostics, cardHomeAbout
        )

        if (customBgActive && liquidGlass) {
            // Map glass opacity (10..95) smoothly to translucent card fill while preserving contrast
            val cardAlphaPct = (24f + (glassOpacity - 10f) * 70f / 85f).coerceIn(24f, 94f)
            val cardAlpha = (cardAlphaPct / 100f * 255f).toInt().coerceIn(56, 242)
            val subCardAlpha = (cardAlpha * 0.92f).toInt().coerceIn(52, 238)
            val cardBg = ColorUtils.setAlphaComponent(p.surfaceContainer, cardAlpha)
            val specularOutline = if (p.isDark) {
                Color.argb(68, 255, 255, 255)
            } else {
                Color.argb(156, 255, 255, 255)
            }
            surfaceCards.forEach { card ->
                card.setCardBackgroundColor(cardBg)
                card.strokeColor = specularOutline
            }
            cardHomeIntegrityWarning.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.statusInactiveBg, 224))
            cardHomeIntegrityWarning.strokeColor = ColorUtils.setAlphaComponent(p.statusInactiveFg, 140)
            cardHomeSummary.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.secondaryContainer, subCardAlpha))
            cardWmPreview.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.surfaceContainerHigh, subCardAlpha))
            cardFocalCalcMode.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.surfaceContainerHigh, subCardAlpha))
            cardFocalCalcMode.strokeColor = specularOutline
            cardWmLocationMode.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.surfaceContainerHigh, subCardAlpha))
            cardWmLocationMode.strokeColor = specularOutline
            // Translucent dark well keeps SHA-256 crisp on bright/dark custom backgrounds
            cardAboutSha256.setCardBackgroundColor(if (p.isDark) 0x38000000 else 0x14000000)
            cardAboutSha256.strokeColor = if (p.isDark) 0x33FFFFFF else 0x1F000000
            btnAboutLicense.backgroundTintList = ColorStateList.valueOf(
                if (p.isDark) 0x26000000 else ColorUtils.setAlphaComponent(Color.WHITE, 0x59)
            )
        } else {
            surfaceCards.forEach { card ->
                card.setCardBackgroundColor(p.surfaceContainer)
                card.strokeColor = p.outlineVariant
            }
            cardHomeIntegrityWarning.setCardBackgroundColor(p.statusInactiveBg)
            cardHomeIntegrityWarning.strokeColor = ColorUtils.setAlphaComponent(p.statusInactiveFg, 128)
            cardHomeSummary.setCardBackgroundColor(p.secondaryContainer)
            cardWmPreview.setCardBackgroundColor(p.surfaceContainerHigh)
            cardFocalCalcMode.setCardBackgroundColor(p.surfaceContainerHigh)
            cardFocalCalcMode.strokeColor = p.outlineVariant
            cardWmLocationMode.setCardBackgroundColor(p.surfaceContainerHigh)
            cardWmLocationMode.strokeColor = p.outlineVariant
            cardAboutSha256.setCardBackgroundColor(p.surfaceContainerHigh)
            cardAboutSha256.strokeColor = p.outlineVariant
            btnAboutLicense.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }

        liquidGlassNavBar.applyStyle(
            themePalette = p,
            floating = isFloatingNavEnabled(),
            liquidGlass = liquidGlass,
            opacityPercent = glassOpacity,
            blurDp = getGlassBlurDp(),
            dockedBottomInset = lastSysBarBottom
        )
    }

    private fun applyCustomBgVisualEffects() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blurDp = getBgBlurDp()
            if (blurDp > 0) {
                val radiusPx = (blurDp * resources.displayMetrics.density).coerceAtLeast(1f)
                ivCustomBg.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                )
            } else {
                ivCustomBg.setRenderEffect(null)
            }
        }
        val dimPercent = getBgDimAlpha()
        val dimAlpha = ((dimPercent / 100f) * 255f).toInt().coerceIn(0, 225)
        val scrimBase = if (palette.isDark) Color.BLACK else palette.surface
        viewBgScrim.setBackgroundColor(ColorUtils.setAlphaComponent(scrimBase, dimAlpha))
    }

    private fun applyThemePalette(p: ThemePalette) {
        // System bar icon polarity
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !p.isDark
            isAppearanceLightNavigationBars = !p.isDark
        }

        tvAppBarTitle.setTextColor(p.onSurface)
        tvAppBarBadge.setTextColor(p.onSecondaryContainer)
        tvAppBarBadge.background = pillDrawable(p.secondaryContainer, dp(999))

        tvHomeSummaryLine1.setTextColor(p.onSecondaryContainer)

        tvWatermarkPreview.setTextColor(p.onSurface)
        tvFocalCalcModeLabel.setTextColor(p.onSurfaceVariant)
        tvFocalCalcModeValue.setTextColor(p.primary)
        tvFocalPreview.setTextColor(p.onSurfaceVariant)
        tvWmLocationModeLabel.setTextColor(p.onSurfaceVariant)
        tvWmLocationModeValue.setTextColor(p.primary)
        tvWmLocationDetailLabel.setTextColor(p.onSurfaceVariant)
        styleFilterChip(chipWmLocationFull, p)
        styleFilterChip(chipWmLocationShort, p)

        // Primary & secondary text labels
        val primaryTexts = listOf(
            tvHomeStatusTitle, tvHomeOpticalTitle, tvHomeGpsTitle,
            tvStatusHeader, tvDeviceInfoHeader, tvInfoDevice, tvInfoOs, tvInfoCamera,
            findViewById<TextView>(R.id.tvSpoofDeviceTitle),
            findViewById<TextView>(R.id.tvExtendedTitle),
            findViewById<TextView>(R.id.tvPrivacyGalleryTitle),
            findViewById<TextView>(R.id.tvSettingsAppearanceTitle),
            findViewById<TextView>(R.id.tvSettingLanguageLabel),
            findViewById<TextView>(R.id.tvSettingThemeLabel),
            findViewById<TextView>(R.id.tvSettingsLiquidGlassTitle),
            findViewById<TextView>(R.id.tvGlassOpacityLabel),
            findViewById<TextView>(R.id.tvGlassBlurLabel),
            findViewById<TextView>(R.id.tvSettingsCustomBgTitle),
            findViewById<TextView>(R.id.tvBgBlurLabel),
            findViewById<TextView>(R.id.tvBgDimLabel),
            findViewById<TextView>(R.id.tvSettingsColorTitle),
            findViewById<TextView>(R.id.tvSettingColorSpecLabel),
            findViewById<TextView>(R.id.tvSettingPaletteStyleLabel),
            findViewById<TextView>(R.id.tvSettingsDiagnosticsTitle),
            tvAboutAppName, tvAboutSha256
        )
        primaryTexts.forEach { it.setTextColor(p.onSurface) }

        // About card: high-contrast onSurface with alpha (readable on custom backgrounds)
        tvAboutVersion.setTextColor(ColorUtils.setAlphaComponent(p.onSurface, (0.78f * 255).toInt()))
        tvAboutFreeNotice.setTextColor(ColorUtils.setAlphaComponent(p.onSurface, (0.85f * 255).toInt()))
        tvAboutSha256Label.setTextColor(ColorUtils.setAlphaComponent(p.onSurface, (0.68f * 255).toInt()))
        ivAboutCopy.imageTintList = ColorStateList.valueOf(p.onSurface)
        ivAboutCopy.alpha = 0.8f

        val secondaryTexts = listOf(
            tvHomeStatusSubtitle, tvHomeOpticalDetail, tvHomeGpsDetail,
            tvLsposedLabel, tvRootLabel, tvStatusHint,
            findViewById<TextView>(R.id.tvInfoDeviceLabel),
            findViewById<TextView>(R.id.tvInfoOsLabel),
            findViewById<TextView>(R.id.tvInfoCameraLabel),
            findViewById<TextView>(R.id.tvInfoModuleLabel),
            tvMasterSubtitle, tvOpticalSubtitle, tvHideWtmExifSubtitle,
            findViewById<TextView>(R.id.tvExtendedSubtitle),
            tvStripGpsSubtitle, tvStripXiaomiSubtitle,
            tvFloatingNavSubtitle, tvLiquidGlassSubtitle,
            tvGlassBlurUnsupported, tvCustomBgSubtitle, tvBgBlurUnsupported,
            tvDynamicColorSubtitle,
            findViewById<TextView>(R.id.tvDiagnosticsSubtitle)
        )
        secondaryTexts.forEach { it.setTextColor(p.onSurfaceVariant) }

        val accentTexts = listOf(
            tvInfoModule,
            tvSettingLanguageValue, tvSettingThemeValue,
            tvGlassOpacityValue, tvGlassBlurValue,
            tvCustomBgStatus, tvBgBlurValue, tvBgDimValue,
            tvSettingColorSpecValue, tvSettingPaletteStyleValue
        )
        accentTexts.forEach { it.setTextColor(p.primary) }

        val dividers = listOf(
            R.id.divStatusRow, R.id.divInfo1, R.id.divInfo2, R.id.divInfo3,
            R.id.divPrivacyRow, R.id.divSetApp1, R.id.divSetApp2,
            R.id.divSetGlass1, R.id.divSetBg1,
            R.id.divSetColor1, R.id.divSetColor2
        )
        dividers.forEach { id -> findViewById<View>(id)?.setBackgroundColor(p.outlineVariant) }
        divOpticalHideWtm.dividerColor = p.outlineVariant

        // Switches
        val switches = listOf(
            swEnabled, swCustomOptical, switchHideWtmExif, swStripGps, swStripXiaomi,
            swFloatingNav, swLiquidGlass, swDynamicColor
        )
        switches.forEach { sw -> styleSwitch(sw, p) }

        // Sliders
        val sliders = listOf(sliderGlassOpacity, sliderGlassBlur, sliderBgBlur, sliderBgDim)
        sliders.forEach { sl -> styleSlider(sl, p) }

        // TextInputLayouts
        val inputs = listOf(
            tilMake to etMake,
            tilModel to etModel,
            tilCustomWm to etCustomWm,
            tilFocal35 to etFocal35,
            tilFNumber to etFNumber,
            tilExposure to etExposure,
            tilIso to etIso,
            tilCustomLocation to etCustomLocation
        )
        inputs.forEach { (til, et) -> styleTextInput(til, et, p) }

        // Extended EXIF dynamic rows
        extendedRows.values.forEach { row ->
            row.label.setTextColor(p.onSurface)
            styleTextInput(row.til, row.editText, p)
        }

        // Buttons & FAB
        ivHomeIntegrityWarning.imageTintList = ColorStateList.valueOf(p.statusInactiveFg)
        tvHomeIntegrityTitle.setTextColor(p.statusInactiveFg)
        tvHomeIntegrityBody.setTextColor(p.statusInactiveFg)
        btnHomeIntegrityGithub.backgroundTintList = ColorStateList.valueOf(p.statusInactiveFg)
        btnHomeIntegrityGithub.setTextColor(if (p.isDark) 0xFF410002.toInt() else Color.WHITE)

        styleTonalButton(btnChoosePreset, p)
        styleOutlinedButton(btnSavePreset, p)
        styleTonalButton(btnPickCustomBg, p)
        styleOutlinedButton(btnRecropCustomBg, p)
        styleOutlinedButton(btnRemoveCustomBg, p)
        styleOutlinedButton(btnClearDexCache, p)
        styleTonalButton(btnAboutGithub, p)
        styleOutlinedButton(btnAboutLicense, p)
        updateIntegrityBadgeStyle(p)
        updateLogRecorderUi()

        fabSave.backgroundTintList = ColorStateList.valueOf(p.primary)
        fabSave.setTextColor(p.onPrimary)
        fabSave.iconTint = ColorStateList.valueOf(p.onPrimary)

        applySurfaceAndCardAppearance()
        updateServiceStatus(CamExifApp.xposedService)
        updateHomeSummary()
    }

    private fun styleSlider(slider: Slider, p: ThemePalette) {
        slider.isTickVisible = false
        slider.thumbTintList = ColorStateList.valueOf(p.primary)
        slider.trackActiveTintList = ColorStateList.valueOf(p.primary)
        slider.trackInactiveTintList = ColorStateList.valueOf(p.surfaceContainerHighest)
        slider.haloTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(p.primary, 48))
    }

    private fun styleSwitch(sw: MaterialSwitch, p: ThemePalette) {
        sw.setTextColor(p.onSurface)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        sw.thumbTintList = ColorStateList(states, intArrayOf(p.onPrimary, p.outline))
        sw.trackTintList = ColorStateList(states, intArrayOf(p.primary, p.surfaceContainerHighest))
        sw.trackDecorationTintList = ColorStateList(states, intArrayOf(Color.TRANSPARENT, p.outline))
    }

    private fun styleFilterChip(chip: Chip, p: ThemePalette) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(p.secondaryContainer, p.surfaceContainerHigh))
        chip.chipStrokeColor = ColorStateList(states, intArrayOf(Color.TRANSPARENT, p.outlineVariant))
        chip.chipStrokeWidth = dp(1).toFloat()
        chip.setTextColor(ColorStateList(states, intArrayOf(p.onSecondaryContainer, p.onSurfaceVariant)))
        chip.checkedIconTint = ColorStateList.valueOf(p.onSecondaryContainer)
    }

    private fun styleTextInput(til: TextInputLayout, et: TextInputEditText, p: ThemePalette) {
        et.setTextColor(p.onSurface)
        et.setHintTextColor(p.onSurfaceVariant)
        til.boxStrokeColor = p.primary
        val strokeStates = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf(-android.R.attr.state_enabled),
            intArrayOf()
        )
        til.setBoxStrokeColorStateList(ColorStateList(strokeStates, intArrayOf(p.primary, p.outlineVariant, p.outline)))
        til.hintTextColor = ColorStateList.valueOf(p.primary)
        til.defaultHintTextColor = ColorStateList.valueOf(p.onSurfaceVariant)
    }

    private fun styleTonalButton(btn: MaterialButton, p: ThemePalette) {
        btn.backgroundTintList = ColorStateList.valueOf(p.secondaryContainer)
        btn.setTextColor(p.onSecondaryContainer)
    }

    private fun styleOutlinedButton(btn: MaterialButton, p: ThemePalette) {
        btn.setTextColor(p.primary)
        btn.strokeColor = ColorStateList.valueOf(p.primary)
    }

    private fun pillDrawable(bgColor: Int, radiusPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(bgColor)
        }
    }

    private fun buildExtendedRows() {
        val specs = listOf(
            "Software" to getString(R.string.ext_hint_software),
            "LensMake" to getString(R.string.ext_hint_lens_make),
            "LensModel" to getString(R.string.ext_hint_lens_model),
            "Artist" to getString(R.string.ext_hint_artist),
            "Copyright" to getString(R.string.ext_hint_copyright),
            "UserComment" to getString(R.string.ext_hint_user_comment)
        )
        val modes = listOf(
            getString(R.string.tag_mode_keep),
            getString(R.string.tag_mode_custom),
            getString(R.string.tag_mode_remove)
        )

        layoutExtendedContainer.removeAllViews()
        extendedRows.clear()

        specs.forEach { (key, hint) ->
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = TextView(this).apply {
                text = key
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(palette.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val spinner = Spinner(this).apply {
                adapter = object : ArrayAdapter<String>(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    modes
                ) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val v = super.getView(position, convertView, parent)
                        (v as? TextView)?.setTextColor(palette.onSurface)
                        return v
                    }

                    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val v = super.getDropDownView(position, convertView, parent)
                        (v as? TextView)?.setTextColor(palette.onSurface)
                        v.setBackgroundColor(palette.surfaceContainerHigh)
                        return v
                    }
                }
            }
            header.addView(label)
            header.addView(spinner)

            val r = dp(10).toFloat()
            val til = TextInputLayout(this).apply {
                this.hint = hint
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setBoxCornerRadii(r, r, r, r)
            }
            val et = TextInputEditText(this).apply {
                isSingleLine = true
                setTextColor(palette.onSurface)
            }
            til.addView(et)

            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val custom = TagMode.fromInt(position) == TagMode.CUSTOM
                    til.alpha = if (custom) 1f else 0.58f
                    et.isEnabled = custom
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }

            container.addView(header)
            container.addView(til)
            layoutExtendedContainer.addView(container)

            extendedRows[key] = ExtendedRow(key, label, spinner, til, et)
        }
    }

    private fun bindSettingsValues() {
        isBindingUi = true
        val uiPrefs = CamExifApp.getUiPrefs(this)

        // Language
        val lang = uiPrefs.getString(CamExifApp.KEY_LANGUAGE, CamExifApp.LANG_VI) ?: CamExifApp.LANG_VI
        tvSettingLanguageValue.text = if (lang.equals(CamExifApp.LANG_EN, ignoreCase = true)) {
            getString(R.string.settings_language_en)
        } else {
            getString(R.string.settings_language_vi)
        }

        // Theme Mode
        val themeMode = uiPrefs.getInt(CamExifApp.KEY_THEME_MODE, CamExifApp.THEME_SYSTEM)
        tvSettingThemeValue.text = when (themeMode) {
            CamExifApp.THEME_DARK -> getString(R.string.settings_theme_dark)
            CamExifApp.THEME_LIGHT -> getString(R.string.settings_theme_light)
            else -> getString(R.string.settings_theme_system)
        }

        // Floating Bottom Bar
        swFloatingNav.isChecked = uiPrefs.getBoolean(CamExifApp.KEY_FLOATING_NAV, true)

        // Liquid Glass
        val liquidGlassOn = uiPrefs.getBoolean(CamExifApp.KEY_LIQUID_GLASS_ENABLED, true)
        val glassOpacity = getGlassOpacity()
        val glassBlurDp = getGlassBlurDp()
        swLiquidGlass.isChecked = liquidGlassOn
        sliderGlassOpacity.value = glassOpacity.toFloat()
        tvGlassOpacityValue.text = "${glassOpacity}%"
        sliderGlassBlur.value = glassBlurDp.toFloat()
        tvGlassBlurValue.text = "${glassBlurDp}dp"
        updateLiquidGlassControlsEnabled(liquidGlassOn)

        // Custom Background
        val bgBlurDp = getBgBlurDp()
        val bgDimAlpha = getBgDimAlpha()
        sliderBgBlur.value = bgBlurDp.toFloat()
        tvBgBlurValue.text = "${bgBlurDp}dp"
        sliderBgDim.value = bgDimAlpha.toFloat()
        tvBgDimValue.text = "${bgDimAlpha}%"
        updateCustomBgControlsState(isCustomBgEnabled() && customBgFile().exists())

        // Dynamic Color
        val supportsDynamic = ThemeColorEngine.supportsDynamicColor()
        swDynamicColor.isEnabled = supportsDynamic
        swDynamicColor.isChecked = supportsDynamic && uiPrefs.getBoolean(CamExifApp.KEY_DYNAMIC_COLOR, false)
        tvDynamicColorSubtitle.text = if (supportsDynamic) {
            getString(R.string.settings_dynamic_color_subtitle)
        } else {
            getString(R.string.settings_dynamic_color_unsupported)
        }

        // Color Spec
        val spec = ColorSpec.fromKey(uiPrefs.getString(CamExifApp.KEY_COLOR_SPEC, CamExifApp.COLOR_SPEC_2021))
        tvSettingColorSpecValue.text = when (spec) {
            ColorSpec.SPEC_2025 -> getString(R.string.settings_color_spec_2025)
            ColorSpec.SPEC_2021 -> getString(R.string.settings_color_spec_2021)
        }

        // Palette Style
        val style = PaletteStyle.fromKey(uiPrefs.getString(CamExifApp.KEY_PALETTE_STYLE, CamExifApp.PALETTE_TONAL_SPOT))
        tvSettingPaletteStyleValue.text = when (style) {
            PaletteStyle.EXPRESSIVE -> getString(R.string.settings_palette_expressive)
            PaletteStyle.TONAL_SPOT -> getString(R.string.settings_palette_tonal_spot)
        }

        isBindingUi = false
    }

    private fun setupListeners() {
        // Tab 1: Home
        btnHomeIntegrityGithub.setOnClickListener {
            openExternalUrl(BuildConfig.OFFICIAL_REPO_URL)
        }

        swEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            persistConfig(buildConfigFromUi())
            updateHomeSummary()
            Toast.makeText(
                this,
                if (isChecked) R.string.toast_master_enabled else R.string.toast_master_disabled,
                Toast.LENGTH_SHORT
            ).show()
        }

        cardStatus.setOnClickListener {
            showPreflightCheckDialog(autoDismissWhenAllOk = false)
        }

        // Tab 2: Spoof
        val wmWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateWatermarkPreview()
                updateHomeSummary()
            }
        }
        etMake.addTextChangedListener(wmWatcher)
        etModel.addTextChangedListener(wmWatcher)
        etCustomWm.addTextChangedListener(wmWatcher)

        etFocal35.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateFocalPreview()
            }
        })

        cardFocalCalcMode.setOnClickListener {
            showFocalCalcModePicker()
        }

        swCustomOptical.setOnCheckedChangeListener { _, isChecked ->
            layoutOpticalFields.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isBindingUi) updateHomeSummary()
        }

        switchHideWtmExif.setOnCheckedChangeListener { _, _ ->
            if (!isBindingUi) updateHomeSummary()
        }

        btnChoosePreset.setOnClickListener {
            showPresetPicker()
        }

        btnSavePreset.setOnClickListener {
            showSaveCustomPresetDialog()
        }

        // Tab 3: Privacy
        swStripGps.setOnCheckedChangeListener { _, _ ->
            updateWatermarkLocationUi()
            if (!isBindingUi) updateHomeSummary()
        }

        cardWmLocationMode.setOnClickListener {
            showWatermarkLocationModePicker()
        }

        cgWmLocationDetail.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isBindingUi) return@setOnCheckedStateChangeListener
            selectedWmLocDetail = if (checkedIds.contains(R.id.chipWmLocationShort)) {
                WatermarkLocationDetail.SHORT
            } else {
                WatermarkLocationDetail.FULL
            }
            updateHomeSummary()
        }

        // Save FAB
        fabSave.setOnClickListener {
            saveConfigFromUiAndRestartCamera()
        }

        // Tab 4: Settings
        rowSettingLanguage.setOnClickListener {
            showLanguagePicker()
        }

        rowSettingTheme.setOnClickListener {
            showThemePicker()
        }

        swFloatingNav.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putBoolean(CamExifApp.KEY_FLOATING_NAV, isChecked)
                .apply()
            applyBottomBarStyle()
        }

        // Liquid Glass live controls
        swLiquidGlass.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putBoolean(CamExifApp.KEY_LIQUID_GLASS_ENABLED, isChecked)
                .apply()
            updateLiquidGlassControlsEnabled(isChecked)
            applySurfaceAndCardAppearance()
        }

        sliderGlassOpacity.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(10, 95)
            tvGlassOpacityValue.text = "${pct}%"
            if (!fromUser || isBindingUi) return@addOnChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putInt(CamExifApp.KEY_GLASS_OPACITY, pct)
                .apply()
            applySurfaceAndCardAppearance()
        }

        sliderGlassBlur.addOnChangeListener { _, value, fromUser ->
            val blurDp = value.toInt().coerceIn(0, 30)
            tvGlassBlurValue.text = "${blurDp}dp"
            if (!fromUser || isBindingUi) return@addOnChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putInt(CamExifApp.KEY_GLASS_BLUR_DP, blurDp)
                .apply()
            applyBottomBarStyle()
        }

        // Custom Background Image controls
        btnPickCustomBg.setOnClickListener {
            launchCustomBackgroundPicker()
        }

        btnRecropCustomBg.setOnClickListener {
            openRecropDialog()
        }

        btnRemoveCustomBg.setOnClickListener {
            removeCustomBackground()
        }

        sliderBgBlur.addOnChangeListener { _, value, fromUser ->
            val blurDp = value.toInt().coerceIn(0, 25)
            tvBgBlurValue.text = "${blurDp}dp"
            if (!fromUser || isBindingUi) return@addOnChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putInt(CamExifApp.KEY_BG_BLUR_DP, blurDp)
                .apply()
            if (hasActiveCustomBackground()) {
                applyCustomBgVisualEffects()
                liquidGlassNavBar.refreshBackdropBlur()
            }
        }

        sliderBgDim.addOnChangeListener { _, value, fromUser ->
            val dimPct = value.toInt().coerceIn(0, 85)
            tvBgDimValue.text = "${dimPct}%"
            if (!fromUser || isBindingUi) return@addOnChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putInt(CamExifApp.KEY_BG_DIM_ALPHA, dimPct)
                .apply()
            if (hasActiveCustomBackground()) {
                applyCustomBgVisualEffects()
                liquidGlassNavBar.refreshBackdropBlur()
            }
        }

        swDynamicColor.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            CamExifApp.getUiPrefs(this).edit()
                .putBoolean(CamExifApp.KEY_DYNAMIC_COLOR, isChecked)
                .apply()
            recreate()
        }

        rowSettingColorSpec.setOnClickListener {
            showColorSpecPicker()
        }

        rowSettingPaletteStyle.setOnClickListener {
            showPaletteStylePicker()
        }

        btnRecordLogs.setOnClickListener {
            onRecordLogsClicked()
        }

        btnClearDexCache.setOnClickListener {
            showClearDexCacheDialog()
        }

        cardAboutSha256.setOnClickListener {
            copySigningSha256()
        }

        btnAboutGithub.setOnClickListener {
            openExternalUrl(BuildConfig.OFFICIAL_REPO_URL)
        }

        btnAboutLicense.setOnClickListener {
            openExternalUrl("${BuildConfig.OFFICIAL_REPO_URL}/blob/main/LICENSE")
        }
    }

    private fun updateIntegrityBadgeStyle(p: ThemePalette) {
        when (integrityReport.status) {
            IntegrityStatus.OFFICIAL -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_official)
                tvAboutIntegrityBadge.setTextColor(p.statusActiveFg)
                tvAboutIntegrityBadge.background = pillDrawable(p.statusActiveBg, dp(999)).apply {
                    setStroke(dp(1), ColorUtils.setAlphaComponent(p.statusActiveFg, 96))
                }
            }
            IntegrityStatus.SELF_BUILT_OR_DEBUG -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_self_built)
                tvAboutIntegrityBadge.setTextColor(p.onSurfaceVariant)
                tvAboutIntegrityBadge.background = pillDrawable(p.surfaceContainerHigh, dp(999)).apply {
                    setStroke(dp(1), ColorUtils.setAlphaComponent(p.onSurfaceVariant, 80))
                }
            }
            IntegrityStatus.TAMPERED_PACKAGE,
            IntegrityStatus.UNOFFICIAL_SIGNATURE -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_unofficial)
                tvAboutIntegrityBadge.setTextColor(p.statusInactiveFg)
                tvAboutIntegrityBadge.background = pillDrawable(p.statusInactiveBg, dp(999)).apply {
                    setStroke(dp(1), ColorUtils.setAlphaComponent(p.statusInactiveFg, 96))
                }
            }
        }
    }

    private fun copySigningSha256() {
        val sha = integrityReport.actualSha256
        if (sha.isEmpty()) return
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Signing SHA-256", sha))
        Toast.makeText(this, R.string.about_sha256_copied_toast, Toast.LENGTH_SHORT).show()
    }

    private fun openExternalUrl(url: String) {
        val ok = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.isSuccess
        if (!ok) {
            Toast.makeText(this, R.string.toast_open_url_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== Liquid Glass & Custom Background Helpers ====================

    private fun updateLiquidGlassControlsEnabled(enabled: Boolean) {
        val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        layoutGlassSliders.alpha = if (enabled) 1f else 0.45f
        sliderGlassOpacity.isEnabled = enabled
        sliderGlassBlur.isEnabled = enabled && supportsBlur
        tvGlassBlurUnsupported.visibility = if (supportsBlur) View.GONE else View.VISIBLE
    }

    private fun updateCustomBgControlsState(active: Boolean) {
        val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val hasSource = customBgSourceFile().exists()
        tvCustomBgStatus.text = getString(
            if (active) R.string.settings_custom_bg_status_active
            else R.string.settings_custom_bg_status_none
        )
        btnRecropCustomBg.visibility = if (hasSource) View.VISIBLE else View.GONE
        btnRemoveCustomBg.isEnabled = active
        btnRemoveCustomBg.alpha = if (active) 1f else 0.45f
        layoutCustomBgSliders.alpha = if (active) 1f else 0.45f
        sliderBgBlur.isEnabled = active && supportsBlur
        sliderBgDim.isEnabled = active
        tvBgBlurUnsupported.visibility = if (supportsBlur) View.GONE else View.VISIBLE
    }

    private fun launchCustomBackgroundPicker() {
        val launched = runCatching {
            pickVisualMediaLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.isSuccess
        if (!launched) {
            runCatching { pickImageFallbackLauncher.launch("image/*") }
        }
    }

    private fun loadCustomBackgroundIfEnabled() {
        if (!isCustomBgEnabled()) return
        val file = customBgFile()
        if (!file.exists()) {
            CamExifApp.getUiPrefs(this).edit()
                .putBoolean(CamExifApp.KEY_CUSTOM_BG_ENABLED, false)
                .apply()
            updateCustomBgControlsState(false)
            return
        }

        Thread {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (bmp != null) {
                    customBgBitmap = bmp
                    ivCustomBg.setImageBitmap(bmp)
                    updateCustomBgControlsState(true)
                    applySurfaceAndCardAppearance()
                    liquidGlassNavBar.refreshBackdropBlur()
                } else {
                    CamExifApp.getUiPrefs(this).edit()
                        .putBoolean(CamExifApp.KEY_CUSTOM_BG_ENABLED, false)
                        .apply()
                    updateCustomBgControlsState(false)
                    applySurfaceAndCardAppearance()
                }
            }
        }.start()
    }

    private fun reloadCustomBackgroundAfterCrop() {
        val file = customBgFile()
        if (!file.exists()) {
            updateCustomBgControlsState(false)
            applySurfaceAndCardAppearance()
            return
        }

        Thread {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (bmp != null) {
                    customBgBitmap = bmp
                    ivCustomBg.setImageBitmap(bmp)
                    updateCustomBgControlsState(true)
                    applySurfaceAndCardAppearance()
                    liquidGlassNavBar.refreshBackdropBlur()
                    Toast.makeText(this, R.string.toast_custom_bg_applied, Toast.LENGTH_SHORT).show()
                } else {
                    updateCustomBgControlsState(isCustomBgEnabled() && customBgFile().exists())
                    Toast.makeText(this, R.string.toast_custom_bg_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun openRecropDialog() {
        val sourceFile = customBgSourceFile()
        if (!sourceFile.exists()) {
            updateCustomBgControlsState(isCustomBgEnabled() && customBgFile().exists())
            return
        }
        if (supportFragmentManager.isStateSaved ||
            supportFragmentManager.findFragmentByTag(BackgroundCropDialogFragment.TAG) != null
        ) {
            return
        }
        BackgroundCropDialogFragment.newInstance(
            sourceFilePath = sourceFile.absolutePath,
            isPendingImport = false
        ).show(supportFragmentManager, BackgroundCropDialogFragment.TAG)
    }

    private fun importCustomBackgroundFromUri(uri: Uri) {
        if (isImportingCustomBg) return
        isImportingCustomBg = true
        btnPickCustomBg.isEnabled = false

        Thread {
            val pendingFile = runCatching { decodeAndSaveSourceBackground(uri) }.getOrNull()
            runOnUiThread {
                isImportingCustomBg = false
                if (isFinishing || isDestroyed) {
                    if (pendingFile != null) runCatching { pendingFile.delete() }
                    return@runOnUiThread
                }
                btnPickCustomBg.isEnabled = true

                if (pendingFile != null && pendingFile.exists()) {
                    if (!supportFragmentManager.isStateSaved &&
                        supportFragmentManager.findFragmentByTag(BackgroundCropDialogFragment.TAG) == null
                    ) {
                        BackgroundCropDialogFragment.newInstance(
                            sourceFilePath = pendingFile.absolutePath,
                            isPendingImport = true
                        ).show(supportFragmentManager, BackgroundCropDialogFragment.TAG)
                    } else {
                        runCatching { pendingFile.delete() }
                    }
                } else {
                    Toast.makeText(this, R.string.toast_custom_bg_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun decodeAndSaveSourceBackground(uri: Uri): File? {
        // 1. Read EXIF orientation so portrait photos never rotate sideways
        val orientation = contentResolver.openInputStream(uri)?.use { stream ->
            runCatching {
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

        // 2. Measure image dimensions
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return null

        var sampleSize = 1
        val longestOrig = max(origW, origH)
        while (longestOrig / (sampleSize * 2) >= CUSTOM_BG_SOURCE_MAX_EDGE_PX) {
            sampleSize *= 2
        }

        // 3. Decode downsampled ARGB_8888 bitmap (avoids OOM on 50MP/200MP photos)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        // 4. Apply EXIF orientation + cap longest edge at 2400px
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(270f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(90f)
            }
        }

        val longestDecoded = max(decoded.width, decoded.height)
        if (longestDecoded > CUSTOM_BG_SOURCE_MAX_EDGE_PX) {
            val scale = CUSTOM_BG_SOURCE_MAX_EDGE_PX.toFloat() / longestDecoded.toFloat()
            matrix.postScale(scale, scale)
        }

        val finalBmp = if (!matrix.isIdentity) {
            val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (transformed !== decoded) decoded.recycle()
            transformed
        } else {
            decoded
        }

        // 5. Persist normalized source image to a pending file until user taps Apply in the crop dialog
        val pendingFile = customBgPendingSourceFile()
        val tmpFile = File(filesDir, "custom_bg_source.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                if (!finalBmp.compress(Bitmap.CompressFormat.JPEG, CUSTOM_BG_SOURCE_JPEG_QUALITY, fos)) {
                    return null
                }
                fos.flush()
            }
            if (pendingFile.exists()) pendingFile.delete()
            if (!tmpFile.renameTo(pendingFile)) {
                tmpFile.copyTo(pendingFile, overwrite = true)
                tmpFile.delete()
            }
            return pendingFile
        } finally {
            if (!finalBmp.isRecycled) finalBmp.recycle()
        }
    }

    private fun removeCustomBackground() {
        runCatching { customBgFile().delete() }
        runCatching { File(filesDir, "custom_bg.tmp").delete() }
        runCatching { customBgSourceFile().delete() }
        runCatching { File(filesDir, "custom_bg_source.tmp").delete() }
        runCatching { customBgPendingSourceFile().delete() }
        CamExifApp.getUiPrefs(this).edit()
            .putBoolean(CamExifApp.KEY_CUSTOM_BG_ENABLED, false)
            .apply()
        customBgBitmap = null
        ivCustomBg.setImageDrawable(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ivCustomBg.setRenderEffect(null)
        }
        updateCustomBgControlsState(false)
        applySurfaceAndCardAppearance()
        Toast.makeText(this, R.string.toast_custom_bg_removed, Toast.LENGTH_SHORT).show()
    }

    // ==================== Settings Pickers & Diagnostics ====================

    private fun showLanguagePicker() {
        val uiPrefs = CamExifApp.getUiPrefs(this)
        val cur = uiPrefs.getString(CamExifApp.KEY_LANGUAGE, CamExifApp.LANG_VI) ?: CamExifApp.LANG_VI
        val labels = arrayOf(
            getString(R.string.settings_language_vi),
            getString(R.string.settings_language_en)
        )
        val tags = arrayOf(CamExifApp.LANG_VI, CamExifApp.LANG_EN)
        val currentIdx = if (cur.equals(CamExifApp.LANG_EN, ignoreCase = true)) 1 else 0

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_language_title)
            .setSingleChoiceItems(labels, currentIdx) { dlg, which ->
                val chosen = tags[which]
                dlg.dismiss()
                if (!chosen.equals(cur, ignoreCase = true)) {
                    uiPrefs.edit().putString(CamExifApp.KEY_LANGUAGE, chosen).apply()
                    CamExifApp.applyLanguage(chosen)
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showThemePicker() {
        val uiPrefs = CamExifApp.getUiPrefs(this)
        val current = uiPrefs.getInt(CamExifApp.KEY_THEME_MODE, CamExifApp.THEME_SYSTEM)
        val labels = arrayOf(
            getString(R.string.settings_theme_system),
            getString(R.string.settings_theme_dark),
            getString(R.string.settings_theme_light)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_theme_title)
            .setSingleChoiceItems(labels, current) { dlg, which ->
                dlg.dismiss()
                if (which != current) {
                    uiPrefs.edit().putInt(CamExifApp.KEY_THEME_MODE, which).apply()
                    bindSettingsValues()
                    CamExifApp.applyThemeMode(which)
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showColorSpecPicker() {
        val uiPrefs = CamExifApp.getUiPrefs(this)
        val current = ColorSpec.fromKey(uiPrefs.getString(CamExifApp.KEY_COLOR_SPEC, CamExifApp.COLOR_SPEC_2021))
        val specs = arrayOf(ColorSpec.SPEC_2021, ColorSpec.SPEC_2025)
        val labels = arrayOf(
            getString(R.string.settings_color_spec_2021),
            getString(R.string.settings_color_spec_2025)
        )
        val currentIdx = specs.indexOf(current).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_color_spec_title)
            .setSingleChoiceItems(labels, currentIdx) { dlg, which ->
                val chosen = specs[which]
                dlg.dismiss()
                if (chosen != current) {
                    uiPrefs.edit().putString(CamExifApp.KEY_COLOR_SPEC, chosen.key).apply()
                    recreate()
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showPaletteStylePicker() {
        val uiPrefs = CamExifApp.getUiPrefs(this)
        val current = PaletteStyle.fromKey(uiPrefs.getString(CamExifApp.KEY_PALETTE_STYLE, CamExifApp.PALETTE_TONAL_SPOT))
        val styles = arrayOf(PaletteStyle.TONAL_SPOT, PaletteStyle.EXPRESSIVE)
        val labels = arrayOf(
            getString(R.string.settings_palette_tonal_spot),
            getString(R.string.settings_palette_expressive)
        )
        val currentIdx = styles.indexOf(current).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_palette_style_title)
            .setSingleChoiceItems(labels, currentIdx) { dlg, which ->
                val chosen = styles[which]
                dlg.dismiss()
                if (chosen != current) {
                    uiPrefs.edit().putString(CamExifApp.KEY_PALETTE_STYLE, chosen.key).apply()
                    recreate()
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun startLogTicker() {
        mainHandler.removeCallbacks(logTickerRunnable)
        mainHandler.postDelayed(logTickerRunnable, 1000L)
    }

    private fun stopLogTicker() {
        mainHandler.removeCallbacks(logTickerRunnable)
    }

    private fun updateLogRecorderUi() {
        val recording = LogRecorderService.isRecording
        val stopping = LogRecorderService.isStopping

        when {
            stopping -> {
                btnRecordLogs.isEnabled = false
                btnRecordLogs.setText(R.string.settings_btn_stopping_log)
                btnRecordLogs.setIconResource(R.drawable.ic_stop_square)
                val stopBg = if (palette.isDark) 0xFFB3261E.toInt() else 0xFFC62828.toInt()
                btnRecordLogs.backgroundTintList = ColorStateList.valueOf(stopBg)
                btnRecordLogs.setTextColor(Color.WHITE)
                btnRecordLogs.iconTint = ColorStateList.valueOf(Color.WHITE)
                tvRecordLogStatus.visibility = View.VISIBLE
            }
            recording -> {
                btnRecordLogs.isEnabled = true
                btnRecordLogs.setText(R.string.settings_btn_stop_log)
                btnRecordLogs.setIconResource(R.drawable.ic_stop_square)
                val stopBg = if (palette.isDark) 0xFFB3261E.toInt() else 0xFFC62828.toInt()
                btnRecordLogs.backgroundTintList = ColorStateList.valueOf(stopBg)
                btnRecordLogs.setTextColor(Color.WHITE)
                btnRecordLogs.iconTint = ColorStateList.valueOf(Color.WHITE)

                val elapsedSec = ((System.currentTimeMillis() - LogRecorderService.startTimeMillis)
                    .coerceAtLeast(0L) / 1000L)
                val elapsedStr = String.format(Locale.US, "%02d:%02d", elapsedSec / 60L, elapsedSec % 60L)
                val lines = LogRecorderService.capturedLineCount.get()
                tvRecordLogStatus.text = getString(R.string.log_recording_status_fmt, elapsedStr, lines)
                tvRecordLogStatus.setTextColor(if (palette.isDark) 0xFFF28B82.toInt() else 0xFFB3261E.toInt())
                tvRecordLogStatus.visibility = View.VISIBLE
            }
            else -> {
                btnRecordLogs.isEnabled = true
                btnRecordLogs.setText(R.string.settings_btn_start_log)
                btnRecordLogs.setIconResource(R.drawable.ic_record_dot)
                styleTonalButton(btnRecordLogs, palette)
                btnRecordLogs.iconTint = ColorStateList.valueOf(palette.onSecondaryContainer)
                tvRecordLogStatus.visibility = View.GONE
            }
        }
    }

    private fun onRecordLogsClicked() {
        if (LogRecorderService.isStopping) return
        if (LogRecorderService.isRecording) {
            LogRecorderService.stopRecording(this)
            updateLogRecorderUi()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchLogRecorderService()
        }
    }

    private fun launchLogRecorderService() {
        val header = LogExporter.buildDiagnosticsHeader(
            applicationContext,
            buildConfigFromUi(),
            System.currentTimeMillis()
        )
        LogRecorderService.startRecording(this, header)
        updateLogRecorderUi()
        startLogTicker()
        Toast.makeText(this, R.string.log_recording_started_toast, Toast.LENGTH_SHORT).show()
    }

    private fun showSaveRecordedLogDialog(result: LogRecorderService.RecordingResult) {
        saveLogDialog?.dismiss()

        val fileName = LogExporter.buildLogFileName(
            deviceName = LogExporter.getDeviceShortName(),
            versionCode = BuildConfig.VERSION_CODE,
            nowMillis = result.endTimeMillis
        )
        val sizeText = LogExporter.formatBytes(result.fileSizeBytes)
        val statsText = getString(R.string.log_save_stats_fmt, result.lineCount, sizeText)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }

        fun addInfoBlock(labelRes: Int, valueText: String, accentValue: Boolean = false) {
            root.addView(TextView(this).apply {
                text = getString(labelRes)
                textSize = 11.5f
                setTextColor(palette.onSurfaceVariant)
            })
            root.addView(TextView(this).apply {
                text = valueText
                textSize = 13.5f
                setTypeface(if (accentValue) Typeface.MONOSPACE else Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (accentValue) palette.primary else palette.onSurface)
                setPadding(0, dp(2), 0, dp(10))
                setTextIsSelectable(true)
            })
        }

        addInfoBlock(R.string.log_save_field_filename, fileName, accentValue = true)
        addInfoBlock(R.string.log_save_field_location, getString(R.string.log_save_location_download))
        addInfoBlock(R.string.log_save_field_stats, statsText)

        var previewVisible = false
        var previewLoaded = false
        val previewCard = MaterialCardView(this).apply {
            visibility = View.GONE
            radius = dp(12).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = palette.outlineVariant
            setCardBackgroundColor(palette.surfaceContainerHigh)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(220)
            ).apply {
                topMargin = dp(8)
            }
        }
        val previewScroll = ScrollView(this).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val previewTv = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.onSurface)
            setTextIsSelectable(true)
        }
        previewScroll.addView(previewTv)
        previewCard.addView(previewScroll)

        val btnTogglePreview = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            setText(R.string.log_btn_preview)
            setTextColor(palette.primary)
            strokeColor = ColorStateList.valueOf(palette.primary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
            }
        }

        btnTogglePreview.setOnClickListener {
            previewVisible = !previewVisible
            if (previewVisible) {
                previewCard.visibility = View.VISIBLE
                btnTogglePreview.setText(R.string.log_btn_hide_preview)
                if (!previewLoaded) {
                    previewTv.setText(R.string.log_preview_loading)
                    Thread {
                        val snippet = LogExporter.readPreviewSnippet(result.tempFile)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                previewLoaded = true
                                previewTv.text = snippet.ifBlank { getString(R.string.log_preview_empty) }
                            }
                        }
                    }.start()
                }
            } else {
                previewCard.visibility = View.GONE
                btnTogglePreview.setText(R.string.log_btn_preview)
            }
        }

        root.addView(btnTogglePreview)
        root.addView(previewCard)

        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.log_save_dialog_title)
            .setView(root)
            .setCancelable(false)
            .setNegativeButton(R.string.action_cancel) { _, _ ->
                LogRecorderService.clearPendingResult(deleteTempFile = true)
            }
            .setNeutralButton(R.string.action_share, null)
            .setPositiveButton(R.string.log_btn_save_download, null)
            .create()

        dlg.setOnShowListener {
            val btnNeutral = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
            val btnPositive = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            val btnNegative = dlg.getButton(AlertDialog.BUTTON_NEGATIVE)

            btnNeutral?.setOnClickListener {
                val shareIntent = LogExporter.createShareIntentForFile(
                    this,
                    result.tempFile,
                    fileName,
                    getString(R.string.log_share_chooser)
                )
                if (shareIntent != null) {
                    startActivity(shareIntent)
                } else {
                    Toast.makeText(this, R.string.log_share_failed_toast, Toast.LENGTH_SHORT).show()
                }
            }

            btnPositive?.setOnClickListener {
                btnPositive.isEnabled = false
                btnNegative?.isEnabled = false
                btnNeutral?.isEnabled = false
                Thread {
                    val savedUri = LogExporter.saveFileToDownloads(
                        applicationContext,
                        result.tempFile,
                        fileName
                    )
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (savedUri != null) {
                            LogRecorderService.clearPendingResult(deleteTempFile = true)
                            dlg.dismiss()
                            Toast.makeText(
                                this,
                                getString(R.string.log_saved_download_toast, fileName),
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            btnPositive.isEnabled = true
                            btnNegative?.isEnabled = true
                            btnNeutral?.isEnabled = true
                            Toast.makeText(this, R.string.log_save_failed_toast, Toast.LENGTH_SHORT).show()
                        }
                    }
                }.start()
            }
        }

        dlg.setOnDismissListener {
            if (saveLogDialog === dlg) {
                saveLogDialog = null
            }
        }
        saveLogDialog = dlg
        dlg.show()
    }

    private fun showClearDexCacheDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_dex_confirm_title)
            .setMessage(R.string.clear_dex_confirm_msg)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.clear_dex_confirm_action) { _, _ ->
                (application as CamExifApp).clearDexKitCache()
                Toast.makeText(this, R.string.clear_dex_done_toast, Toast.LENGTH_SHORT).show()
                restartCameraWithRoot()
            }
            .show()
    }

    // ==================== Pre-flight Check & Service Status ====================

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
            .setTitle(R.string.preflight_title)
            .setView(rootLayout)
            .setCancelable(false)
            .setNeutralButton(R.string.action_recheck, null)
            .setPositiveButton(R.string.action_enter_app) { d, _ ->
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
        val activeBg = palette.statusActiveBg
        val activeFg = palette.statusActiveFg
        val inactiveBg = palette.statusInactiveBg
        val inactiveFg = palette.statusInactiveFg

        if (svc != null) {
            cardDlgLsposed?.setCardBackgroundColor(activeBg)
            tvDlgLsposedTitle?.setTextColor(activeFg)
            tvDlgLsposedDesc?.setTextColor(activeFg)
            tvDlgLsposedTitle?.text = getString(R.string.preflight_lsposed_ok_title, svc.apiVersion)
            tvDlgLsposedDesc?.text = getString(R.string.preflight_lsposed_ok_desc)
        } else {
            cardDlgLsposed?.setCardBackgroundColor(inactiveBg)
            tvDlgLsposedTitle?.setTextColor(inactiveFg)
            tvDlgLsposedDesc?.setTextColor(inactiveFg)
            tvDlgLsposedTitle?.text = getString(R.string.preflight_lsposed_fail_title)
            tvDlgLsposedDesc?.text = getString(R.string.preflight_lsposed_fail_desc)
        }

        if (!rootChecked) {
            cardDlgRoot?.setCardBackgroundColor(inactiveBg)
            tvDlgRootTitle?.setTextColor(inactiveFg)
            tvDlgRootDesc?.setTextColor(inactiveFg)
            tvDlgRootTitle?.text = getString(R.string.preflight_root_checking_title)
            tvDlgRootDesc?.text = getString(R.string.preflight_root_checking_desc)
        } else if (hasRoot) {
            cardDlgRoot?.setCardBackgroundColor(activeBg)
            tvDlgRootTitle?.setTextColor(activeFg)
            tvDlgRootDesc?.setTextColor(activeFg)
            tvDlgRootTitle?.text = getString(R.string.preflight_root_ok_title)
            tvDlgRootDesc?.text = getString(R.string.preflight_root_ok_desc)
        } else {
            cardDlgRoot?.setCardBackgroundColor(inactiveBg)
            tvDlgRootTitle?.setTextColor(inactiveFg)
            tvDlgRootDesc?.setTextColor(inactiveFg)
            tvDlgRootTitle?.text = getString(R.string.preflight_root_fail_title)
            tvDlgRootDesc?.text = getString(R.string.preflight_root_fail_desc)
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
        if (service != null) {
            tvLsposedStatus.text = getString(R.string.home_lsposed_active, service.apiVersion)
            tvLsposedStatus.setTextColor(palette.statusActiveFg)
            tvLsposedStatus.background = pillDrawable(palette.statusActiveBg, dp(999))
        } else {
            tvLsposedStatus.text = getString(R.string.home_lsposed_inactive)
            tvLsposedStatus.setTextColor(palette.statusInactiveFg)
            tvLsposedStatus.background = pillDrawable(palette.statusInactiveBg, dp(999))
        }

        when {
            !rootChecked -> {
                tvRootStatus.text = getString(R.string.home_root_checking)
                tvRootStatus.setTextColor(palette.onSurfaceVariant)
                tvRootStatus.background = pillDrawable(palette.surfaceContainerHigh, dp(999))
            }
            hasRoot -> {
                tvRootStatus.text = getString(R.string.home_root_granted)
                tvRootStatus.setTextColor(palette.statusActiveFg)
                tvRootStatus.background = pillDrawable(palette.statusActiveBg, dp(999))
            }
            else -> {
                tvRootStatus.text = getString(R.string.home_root_denied)
                tvRootStatus.setTextColor(palette.statusInactiveFg)
                tvRootStatus.background = pillDrawable(palette.statusInactiveBg, dp(999))
            }
        }
    }

    // ==================== Config Load / Save / Camera Restart ====================

    private fun loadConfigIntoUi() {
        isBindingUi = true
        val prefs = (application as CamExifApp).getActivePrefs()
        val cfg = SpoofConfig.fromPrefs(prefs)
        swEnabled.isChecked = cfg.enabled
        etMake.setText(cfg.make)
        etModel.setText(cfg.model)
        etCustomWm.setText(cfg.customWatermarkText)

        swCustomOptical.isChecked = cfg.customOpticalEnabled
        layoutOpticalFields.visibility = if (cfg.customOpticalEnabled) View.VISIBLE else View.GONE
        switchHideWtmExif.isChecked = cfg.hideWatermarkExif
        selectedFocalCalcMode = cfg.focalCalcMode
        etFocal35.setText(cfg.focalLength35mm)
        etFNumber.setText(cfg.fNumber)
        etExposure.setText(cfg.exposureTime)
        val clampedIso = SpoofConfig.parseClampedIso(cfg.iso)?.toString() ?: cfg.iso
        etIso.setText(clampedIso)

        swStripXiaomi.isChecked = cfg.stripXiaomiTags
        swStripGps.isChecked = cfg.stripGps
        selectedWmLocMode = cfg.resolvedWatermarkLocationMode()
        selectedWmLocDetail = cfg.resolvedWatermarkLocationDetail()
        if (selectedWmLocDetail == WatermarkLocationDetail.SHORT) {
            chipWmLocationShort.isChecked = true
        } else {
            chipWmLocationFull.isChecked = true
        }
        etCustomLocation.setText(cfg.customLocationText)

        setExtRow("Software", cfg.softwareMode, cfg.softwareValue)
        setExtRow("LensMake", cfg.lensMakeMode, cfg.lensMakeValue)
        setExtRow("LensModel", cfg.lensModelMode, cfg.lensModelValue)
        setExtRow("Artist", cfg.artistMode, cfg.artistValue)
        setExtRow("Copyright", cfg.copyrightMode, cfg.copyrightValue)
        setExtRow("UserComment", cfg.userCommentMode, cfg.userCommentValue)

        isBindingUi = false

        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateHomeSummary()
    }

    private fun setExtRow(key: String, mode: TagMode, value: String) {
        val row = extendedRows[key] ?: return
        row.spinner.setSelection(mode.value)
        row.editText.setText(value)
        val custom = mode == TagMode.CUSTOM
        row.til.alpha = if (custom) 1f else 0.58f
        row.editText.isEnabled = custom
    }

    private fun readExtRow(key: String): Pair<TagMode, String> {
        val row = extendedRows[key] ?: return TagMode.KEEP to ""
        return TagMode.fromInt(row.spinner.selectedItemPosition) to row.editText.text?.toString().orEmpty()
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
            watermarkLocationMode = selectedWmLocMode.key,
            watermarkLocationDetail = if (chipWmLocationShort.isChecked) {
                WatermarkLocationDetail.SHORT.key
            } else {
                WatermarkLocationDetail.FULL.key
            },
            customLocationText = etCustomLocation.text?.toString().orEmpty().trim(),
            customOpticalEnabled = swCustomOptical.isChecked,
            hideWatermarkExif = switchHideWtmExif.isChecked,
            focalLength35mm = etFocal35.text?.toString().orEmpty().trim(),
            focalCalcMode = selectedFocalCalcMode,
            fNumber = etFNumber.text?.toString().orEmpty().trim(),
            exposureTime = etExposure.text?.toString().orEmpty().trim(),
            iso = run {
                val rawIso = etIso.text?.toString().orEmpty().trim()
                SpoofConfig.parseClampedIso(rawIso)?.toString() ?: rawIso
            },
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

    private fun persistConfig(cfg: SpoofConfig) {
        val local = createDeviceProtectedStorageContext().getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        cfg.saveTo(local)
        CamExifApp.xposedService?.let { svc ->
            runCatching { cfg.saveTo(svc.getRemotePreferences(CamExifApp.PREF_NAME)) }
        }
    }

    private fun saveConfigFromUiAndRestartCamera() {
        val cfg = buildConfigFromUi()
        val currentIsoText = etIso.text?.toString().orEmpty().trim()
        if (cfg.iso != currentIsoText) {
            etIso.setText(cfg.iso)
        }
        persistConfig(cfg)
        updateHomeSummary()
        Toast.makeText(this, R.string.toast_saved_restarting, Toast.LENGTH_SHORT).show()
        restartCameraWithRoot()
    }

    private fun restartCameraWithRoot() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.android.camera")
        val launchComp = launchIntent?.component?.flattenToShortString()
            ?.takeIf { it.matches(Regex("""[A-Za-z0-9_./$]+""")) }
        val startCmd = buildString {
            append("""am_ok() { o=${'$'}("${'$'}@" 2>&1); rc=${'$'}?; [ ${'$'}rc -eq 0 ] && case "${'$'}o" in *Error*|*Exception*) return 1 ;; esac && return 0; return 1; }; """)
            if (launchComp != null) {
                append("am_ok am start --user 0 -n ").append(launchComp)
                    .append(" || am_ok am start -n ").append(launchComp).append(" || ")
            }
            append("am_ok am start --user 0 -n com.android.camera/.Camera || ")
            append("am_ok am start -n com.android.camera/.Camera || ")
            append("monkey -p com.android.camera -c android.intent.category.LAUNCHER 1")
        }

        Thread {
            val cmd = "am force-stop com.android.camera && { " +
                "rm -f /data/user/0/com.android.camera/files/watermarks/*/*/mivi_*.json " +
                "/data/user/0/com.android.camera/files/video_watermarks/*/*/mivi_*.json " +
                "/data/user/0/com.android.camera/cache/cam_exif_trace.log " +
                "/sdcard/Android/data/com.android.camera/files/cam_exif_trace.log 2>/dev/null || true; " +
                "sleep 0.3 2>/dev/null || sleep 1; " +
                startCmd +
                "; }"
            val exitCode = runCatching {
                val proc = ProcessBuilder("su", "-c", cmd)
                    .redirectErrorStream(true)
                    .start()
                proc.inputStream.bufferedReader().readText()
                proc.waitFor()
            }.getOrDefault(-1)

            if (exitCode != 0) {
                runOnUiThread {
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        runCatching { startActivity(launchIntent) }
                    } else {
                        Toast.makeText(this, R.string.toast_restart_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    // ==================== Previews, Focal Mode & Presets ====================

    private fun updateHomeSummary() {
        val cfg = buildConfigFromUi()
        val wmName = cfg.resolveWatermarkDeviceName().ifEmpty { cfg.model.ifEmpty { "Default" } }

        // 1. CamExifSpoofer Master Status card (display only)
        if (cfg.enabled) {
            tvHomeMasterBadge.text = getString(R.string.home_status_badge_on)
            tvHomeMasterBadge.setTextColor(palette.statusActiveFg)
            tvHomeMasterBadge.background = pillDrawable(palette.statusActiveBg, dp(999))
            tvHomeSummaryLine1.text = getString(R.string.home_summary_active, wmName)
        } else {
            tvHomeMasterBadge.text = getString(R.string.home_status_badge_off)
            tvHomeMasterBadge.setTextColor(palette.statusInactiveFg)
            tvHomeMasterBadge.background = pillDrawable(palette.statusInactiveBg, dp(999))
            tvHomeSummaryLine1.text = getString(R.string.home_summary_inactive)
        }

        // 2. Separate Optical Status card
        if (cfg.customOpticalEnabled) {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_on)
            tvHomeOpticalBadge.setTextColor(palette.statusActiveFg)
            tvHomeOpticalBadge.background = pillDrawable(palette.statusActiveBg, dp(999))

            val parts = buildList {
                cfg.focalLength35mm.takeIf { it.isNotEmpty() }?.let { add("${it}mm") }
                cfg.fNumber.takeIf { it.isNotEmpty() }?.let { add("f/$it") }
                cfg.exposureTime.takeIf { it.isNotEmpty() }?.let { add(it) }
                cfg.iso.takeIf { it.isNotEmpty() }?.let { add("ISO $it") }
            }
            val baseDetail = if (parts.isNotEmpty()) {
                parts.joinToString("  •  ")
            } else {
                getString(R.string.home_optical_detail_on_empty)
            }
            tvHomeOpticalDetail.text = if (cfg.hideWatermarkExif) {
                "$baseDetail  •  ${getString(R.string.home_optical_wtm_hidden_suffix)}"
            } else {
                baseDetail
            }
        } else if (cfg.hideWatermarkExif) {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_wtm_hidden)
            tvHomeOpticalBadge.setTextColor(palette.statusActiveFg)
            tvHomeOpticalBadge.background = pillDrawable(palette.statusActiveBg, dp(999))
            tvHomeOpticalDetail.text = getString(R.string.home_optical_detail_wtm_hidden)
        } else {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_off)
            tvHomeOpticalBadge.setTextColor(palette.onSurfaceVariant)
            tvHomeOpticalBadge.background = pillDrawable(palette.surfaceContainerHigh, dp(999))
            tvHomeOpticalDetail.text = getString(R.string.home_optical_detail_off)
        }

        // 3. Separate GPS Status card
        if (cfg.stripGps) {
            tvHomeGpsBadge.text = getString(R.string.home_gps_badge_strip)
            tvHomeGpsBadge.setTextColor(palette.statusActiveFg)
            tvHomeGpsBadge.background = pillDrawable(palette.statusActiveBg, dp(999))
            tvHomeGpsDetail.text = getString(R.string.home_gps_detail_strip)
        } else {
            tvHomeGpsBadge.text = getString(R.string.home_gps_badge_keep)
            tvHomeGpsBadge.setTextColor(palette.onSecondaryContainer)
            tvHomeGpsBadge.background = pillDrawable(palette.secondaryContainer, dp(999))
            tvHomeGpsDetail.text = getString(
                R.string.home_gps_detail_keep_mode,
                wmLocationModeLabel(cfg.resolvedWatermarkLocationMode())
            )
        }
    }

    private fun wmLocationModeLabel(mode: WatermarkLocationMode): String = when (mode) {
        WatermarkLocationMode.DEFAULT_ROM -> getString(R.string.privacy_wm_loc_default_rom)
        WatermarkLocationMode.AUTO_VI -> getString(R.string.privacy_wm_loc_auto_vi)
        WatermarkLocationMode.AUTO_EN -> getString(R.string.privacy_wm_loc_auto_en)
        WatermarkLocationMode.DMS_COORDS -> getString(R.string.privacy_wm_loc_dms_coords)
        WatermarkLocationMode.CUSTOM -> getString(R.string.privacy_wm_loc_custom)
    }

    private fun showWatermarkLocationModePicker() {
        val modes = WatermarkLocationMode.entries
        val labels = modes.map { wmLocationModeLabel(it) }.toTypedArray()
        val currentIdx = modes.indexOf(selectedWmLocMode).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.privacy_wm_loc_mode_title)
            .setSingleChoiceItems(labels, currentIdx) { dlg, which ->
                selectedWmLocMode = modes[which]
                updateWatermarkLocationUi()
                updateHomeSummary()
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun updateWatermarkLocationUi() {
        layoutWatermarkLocation.visibility = if (swStripGps.isChecked) View.GONE else View.VISIBLE
        tvWmLocationModeValue.text = "${wmLocationModeLabel(selectedWmLocMode)} ▾"
        val isAuto = selectedWmLocMode == WatermarkLocationMode.AUTO_VI ||
            selectedWmLocMode == WatermarkLocationMode.AUTO_EN
        layoutWmLocationDetail.visibility = if (isAuto) View.VISIBLE else View.GONE
        tilCustomLocation.visibility = if (selectedWmLocMode == WatermarkLocationMode.CUSTOM) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun updateWatermarkPreview() {
        val preview = buildConfigFromUi().resolveWatermarkDeviceName()
        tvWatermarkPreview.text = if (preview.isEmpty()) {
            getString(R.string.spoof_wm_preview_default)
        } else {
            getString(R.string.spoof_wm_preview_value, preview)
        }
    }

    private fun focalModeLabel(mode: FocalCalcMode): String = when (mode) {
        FocalCalcMode.AUTO_PHONE -> getString(R.string.focal_mode_auto_phone)
        FocalCalcMode.FULL_FRAME -> getString(R.string.focal_mode_full_frame)
        FocalCalcMode.APSC -> getString(R.string.focal_mode_apsc)
        FocalCalcMode.MEDIUM_FORMAT -> getString(R.string.focal_mode_medium_format)
        FocalCalcMode.KEEP_NATIVE -> getString(R.string.focal_mode_keep_native)
    }

    private fun showFocalCalcModePicker() {
        val modes = FocalCalcMode.entries
        val labels = modes.map { focalModeLabel(it) }.toTypedArray()
        val currentIdx = modes.indexOf(selectedFocalCalcMode).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.spoof_focal_mode_title)
            .setSingleChoiceItems(labels, currentIdx) { dlg, which ->
                selectedFocalCalcMode = modes[which]
                updateFocalModeUi()
                updateFocalPreview()
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun updateFocalModeUi() {
        tvFocalCalcModeValue.text = "${focalModeLabel(selectedFocalCalcMode)} ▾"
    }

    private fun updateFocalPreview() {
        val focalInput = etFocal35.text?.toString().orEmpty()
        val f35 = focalInput.trim().toIntOrNull()?.takeIf { it > 0 }
        if (f35 == null) {
            tvFocalPreview.text = if (selectedFocalCalcMode == FocalCalcMode.KEEP_NATIVE) {
                getString(R.string.focal_preview_empty_keep)
            } else {
                getString(R.string.focal_preview_empty_auto)
            }
            return
        }
        val physicalMm = FocalLengthCalculator.computePhysicalFocalMm(f35, selectedFocalCalcMode)
        tvFocalPreview.text = if (physicalMm == null) {
            getString(R.string.focal_preview_keep_with_35, f35)
        } else {
            getString(R.string.focal_preview_computed, FocalLengthCalculator.formatFocalMm(physicalMm), f35)
        }
    }

    private fun showPresetPicker() {
        val prefs = (application as CamExifApp).getActivePrefs()
        val curModel = etModel.text?.toString().orEmpty().trim()
        val curWm = etCustomWm.text?.toString().orEmpty().trim()

        PresetPickerDialog.show(
            activity = this,
            prefs = prefs,
            palette = palette,
            currentModel = curModel,
            currentWatermark = curWm,
            onSelectPreset = { chosen ->
                etMake.setText(chosen.make)
                etModel.setText(chosen.model)
                etCustomWm.setText(chosen.watermarkText)
                updateWatermarkPreview()
                updateHomeSummary()
            },
            onDeleteCustomRequested = { customs, onDeleted ->
                showDeleteCustomPresetDialog(customs, onDeleted)
            }
        )
    }

    private fun showDeleteCustomPresetDialog(
        customs: List<DevicePreset>,
        onDeleted: () -> Unit = {}
    ) {
        val names = customs.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.preset_delete_dialog_title)
            .setItems(names) { _, idx ->
                val prefs = (application as CamExifApp).getActivePrefs()
                PresetRepository.deleteCustomPreset(prefs, names[idx])
                Toast.makeText(this, getString(R.string.preset_deleted_toast, names[idx]), Toast.LENGTH_SHORT).show()
                onDeleted()
            }
            .show()
    }

    private fun showSaveCustomPresetDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val input = EditText(this).apply {
            hint = getString(R.string.preset_save_hint)
            setText(etModel.text?.toString().orEmpty())
            setTextColor(palette.onSurface)
            setHintTextColor(palette.onSurfaceVariant)
        }
        box.addView(input)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.preset_save_dialog_title)
            .setView(box)
            .setPositiveButton(R.string.action_save) { _, _ ->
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
                Toast.makeText(this, getString(R.string.preset_saved_toast, label), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
