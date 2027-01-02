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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
import io.github.camexifspoofer.hook.ExifAntiCheckEngine
import io.github.camexifspoofer.model.CameraMount
import io.github.camexifspoofer.model.DeviceCameraProfile
import io.github.camexifspoofer.model.DevicePreset
import io.github.camexifspoofer.model.FocalCalcMode
import io.github.camexifspoofer.model.FocalLengthCalculator
import io.github.camexifspoofer.model.HardwareCameraProfiler
import io.github.camexifspoofer.model.LensCatalogRepository
import io.github.camexifspoofer.model.OpticsResolver
import io.github.camexifspoofer.model.PhysicalLensBand
import io.github.camexifspoofer.model.PresetRepository
import io.github.camexifspoofer.model.SpoofConfig
import io.github.camexifspoofer.model.WatermarkFocalMode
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

    private data class SampleGpsPlace(
        val nameVi: String,
        val nameEn: String,
        val lat: String,
        val lng: String,
        val alt: String
    )

    private data class DropdownOption(
        val value: String,
        val label: String
    )

    private data class CaptureDropdownRow(
        val prefKey: String,
        val titleRes: Int,
        val card: MaterialCardView,
        val tvLabel: TextView,
        val tvValue: TextView,
        val options: List<DropdownOption>,
        var selectedValue: String = SpoofConfig.OPT_KEEP
    )

    private val sampleGpsPlaces = listOf(
        SampleGpsPlace("Hà Nội • Hồ Hoàn Kiếm", "Hanoi • Hoan Kiem Lake", "21.0285", "105.8542", "12"),
        SampleGpsPlace("TP.HCM • Nhà thờ Đức Bà", "Ho Chi Minh City • Notre-Dame", "10.7798", "106.6990", "8"),
        SampleGpsPlace("Đà Lạt • Hồ Xuân Hương", "Da Lat • Xuan Huong Lake", "11.9404", "108.4483", "1500"),
        SampleGpsPlace("Đà Nẵng • Cầu Rồng", "Da Nang • Dragon Bridge", "16.0611", "108.2275", "10"),
        SampleGpsPlace("Sa Pa • Đỉnh Fansipan", "Sa Pa • Fansipan Peak", "22.3033", "103.7750", "3143"),
        SampleGpsPlace("Phú Quốc • Thị trấn Hoàng Hôn", "Phu Quoc • Sunset Town", "10.0308", "104.0067", "15"),
        SampleGpsPlace("Tokyo • Shibuya Crossing", "Tokyo • Shibuya Crossing", "35.6595", "139.7005", "33"),
        SampleGpsPlace("Paris • Tháp Eiffel", "Paris • Eiffel Tower", "48.8584", "2.2945", "35"),
        SampleGpsPlace("Wetzlar • Leica Welt (Đức)", "Wetzlar • Leica Welt (Germany)", "50.5504", "8.5326", "178"),
        SampleGpsPlace("Zurich • Hồ Zurich (Thụy Sĩ)", "Zurich • Lake Zurich", "47.3667", "8.5417", "408"),
        SampleGpsPlace("New York • Central Park", "New York • Central Park", "40.7711", "-73.9742", "28"),
        SampleGpsPlace("Sydney • Nhà hát Opera", "Sydney • Opera House", "-33.8568", "151.2153", "6")
    )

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

    // Tab 1: Home (Master Switch + Unified Device/Hardware/System Overview + Status Cards)
    private lateinit var cardHomeIntegrityWarning: MaterialCardView
    private lateinit var ivHomeIntegrityWarning: ImageView
    private lateinit var tvHomeIntegrityTitle: TextView
    private lateinit var tvHomeIntegrityBody: TextView
    private lateinit var btnHomeIntegrityGithub: MaterialButton

    private lateinit var cardMaster: MaterialCardView
    private lateinit var swEnabled: MaterialSwitch
    private lateinit var tvMasterSubtitle: TextView

    private lateinit var cardHomeOverview: MaterialCardView
    private lateinit var tvDeviceInfoHeader: TextView
    private lateinit var tvInfoDevice: TextView
    private lateinit var tvInfoOs: TextView
    private lateinit var tvInfoCamera: TextView
    private lateinit var tvInfoModule: TextView

    private lateinit var tvExtHwTitle: TextView
    private lateinit var tvExtHwBadge: TextView
    private lateinit var tvExtHwSubtitle: TextView
    private lateinit var cardExtHwBands: MaterialCardView
    private lateinit var tvExtHwSummary: TextView
    private lateinit var btnRescanHardware: MaterialButton
    private var scannedHardwareProfile: DeviceCameraProfile? = null
    private var isScanningHardware: Boolean = false

    private lateinit var cardStatus: View
    private lateinit var tvStatusHeader: TextView
    private lateinit var tvLsposedLabel: TextView
    private lateinit var tvLsposedStatus: TextView
    private lateinit var tvRootLabel: TextView
    private lateinit var tvRootStatus: TextView
    private lateinit var tvStatusHint: TextView

    private lateinit var cardHomeStatus: MaterialCardView
    private lateinit var tvHomeStatusTitle: TextView
    private lateinit var tvHomeMasterBadge: TextView
    private lateinit var tvHomeStatusSubtitle: TextView
    private lateinit var cardHomeSummary: MaterialCardView
    private lateinit var ivHomeDeviceIcon: ImageView
    private lateinit var tvHomeSummaryLine1: TextView
    private lateinit var tvHomeSummaryBrand: TextView
    private lateinit var tvHomeSummaryModel: TextView

    private lateinit var cardHomeOptical: MaterialCardView
    private lateinit var tvHomeOpticalTitle: TextView
    private lateinit var tvHomeOpticalBadge: TextView
    private lateinit var tvHomeOpticalDetail: TextView

    private lateinit var cardHomeGps: MaterialCardView
    private lateinit var tvHomeGpsTitle: TextView
    private lateinit var tvHomeGpsBadge: TextView
    private lateinit var tvHomeGpsDetail: TextView

    // Tab 2: Spoof (Device + Optical + GPS Cluster)
    private lateinit var cardDeviceSpoof: MaterialCardView
    private lateinit var swDeviceSpoof: MaterialSwitch
    private lateinit var tvDeviceSpoofSubtitle: TextView
    private lateinit var layoutDeviceSpoofFields: LinearLayout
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

    // Tab 2: GPS & Watermark Location Cluster
    private lateinit var cardSpoofGps: MaterialCardView
    private lateinit var tvSpoofGpsTitle: TextView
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
    private lateinit var divGpsSpoof: MaterialDivider
    private lateinit var swGpsSpoofEnabled: MaterialSwitch
    private lateinit var tvGpsSpoofSubtitle: TextView
    private lateinit var layoutGpsSpoofFields: LinearLayout
    private lateinit var btnGpsQuickPick: MaterialButton
    private lateinit var btnGpsPasteClipboard: MaterialButton
    private lateinit var tilGpsLatitude: TextInputLayout
    private lateinit var etGpsLatitude: TextInputEditText
    private lateinit var tilGpsLongitude: TextInputLayout
    private lateinit var etGpsLongitude: TextInputEditText
    private lateinit var tilGpsAltitude: TextInputLayout
    private lateinit var etGpsAltitude: TextInputEditText
    private lateinit var cardGpsProcessingMethod: MaterialCardView
    private lateinit var tvGpsMethodLabel: TextView
    private lateinit var tvGpsMethodValue: TextView
    private lateinit var swGpsSyncUtc: MaterialSwitch
    private lateinit var tvGpsSyncUtcSubtitle: TextView
    private lateinit var swGpsZeroSpeed: MaterialSwitch
    private lateinit var tvGpsZeroSpeedSubtitle: TextView
    private var selectedWmLocMode: WatermarkLocationMode = WatermarkLocationMode.AUTO_VI
    private var selectedWmLocDetail: WatermarkLocationDetail = WatermarkLocationDetail.FULL
    private var selectedGpsProcessingMethod: String = SpoofConfig.OPT_KEEP

    // Tab 2: Gallery Editor Watermark Unlock
    private lateinit var cardUnlockMediaEditorWm: MaterialCardView
    private lateinit var swUnlockMediaEditorWm: MaterialSwitch
    private lateinit var tvUnlockMeWmSubtitle: TextView

    // Tab 3: Extended EXIF & Anti-Check (4 Collapsible Cards)
    private val extGroupExpanded = booleanArrayOf(true, false, true, false)

    private lateinit var cardExtGroup1: MaterialCardView
    private lateinit var headerExtGroup1: View
    private lateinit var tvExtGroup1Title: TextView
    private lateinit var tvExtGroup1Subtitle: TextView
    private lateinit var tvExtGroup1Badge: TextView
    private lateinit var ivExtGroup1Chevron: ImageView
    private lateinit var bodyExtGroup1: LinearLayout
    private lateinit var swExtAutoFlagshipLens: MaterialSwitch
    private lateinit var tvExtAutoLensSubtitle: TextView
    private lateinit var swExtApplyFrontCamera: MaterialSwitch
    private lateinit var tvExtApplyFrontCameraSub: TextView
    private lateinit var cardExtWmFocalMode: MaterialCardView
    private lateinit var tvExtWmFocalModeLabel: TextView
    private lateinit var tvExtWmFocalModeValue: TextView
    private lateinit var cardExtAutoLensPreview: MaterialCardView
    private lateinit var tvExtAutoLensPreview: TextView
    private var selectedWmFocalMode: WatermarkFocalMode = WatermarkFocalMode.PHYSICAL
    private lateinit var tilExtLensMake: TextInputLayout
    private lateinit var etExtLensMake: TextInputEditText
    private lateinit var tilExtLensModel: TextInputLayout
    private lateinit var etExtLensModel: TextInputEditText
    private lateinit var tilExtLensSpec: TextInputLayout
    private lateinit var etExtLensSpec: TextInputEditText
    private lateinit var tilExtLensSerial: TextInputLayout
    private lateinit var etExtLensSerial: TextInputEditText
    private lateinit var tilExtBodySerial: TextInputLayout
    private lateinit var etExtBodySerial: TextInputEditText
    private lateinit var tilExtSoftware: TextInputLayout
    private lateinit var etExtSoftware: TextInputEditText

    private lateinit var cardExtGroup2: MaterialCardView
    private lateinit var headerExtGroup2: View
    private lateinit var tvExtGroup2Title: TextView
    private lateinit var tvExtGroup2Subtitle: TextView
    private lateinit var tvExtGroup2Badge: TextView
    private lateinit var ivExtGroup2Chevron: ImageView
    private lateinit var bodyExtGroup2: LinearLayout
    private lateinit var tilExtArtist: TextInputLayout
    private lateinit var etExtArtist: TextInputEditText
    private lateinit var tilExtCopyright: TextInputLayout
    private lateinit var etExtCopyright: TextInputEditText
    private lateinit var tilExtCameraOwner: TextInputLayout
    private lateinit var etExtCameraOwner: TextInputEditText
    private lateinit var tilExtImageDesc: TextInputLayout
    private lateinit var etExtImageDesc: TextInputEditText
    private lateinit var tilExtUserComment: TextInputLayout
    private lateinit var etExtUserComment: TextInputEditText

    private lateinit var cardExtGroup3: MaterialCardView
    private lateinit var headerExtGroup3: View
    private lateinit var tvExtGroup3Title: TextView
    private lateinit var tvExtGroup3Subtitle: TextView
    private lateinit var tvExtGroup3Badge: TextView
    private lateinit var ivExtGroup3Chevron: ImageView
    private lateinit var bodyExtGroup3: LinearLayout
    private lateinit var swExtSyncAperture: MaterialSwitch
    private lateinit var tvExtSyncApertureSub: TextView
    private lateinit var swExtSyncShutter: MaterialSwitch
    private lateinit var tvExtSyncShutterSub: TextView
    private lateinit var swExtSyncFocal: MaterialSwitch
    private lateinit var tvExtSyncFocalSub: TextView
    private lateinit var swExtSyncDigitalZoomReset: MaterialSwitch
    private lateinit var tvExtSyncDigitalZoomSub: TextView
    private lateinit var swExtSyncSensitivity: MaterialSwitch
    private lateinit var tvExtSyncSensitivitySub: TextView
    private lateinit var swExtSyncBrightness: MaterialSwitch
    private lateinit var tvExtSyncBrightnessSub: TextView
    private lateinit var swExtSyncDatetime: MaterialSwitch
    private lateinit var tvExtSyncDatetimeSub: TextView
    private lateinit var divExtXiaomiCompat: MaterialDivider
    private lateinit var swStripXiaomi: MaterialSwitch
    private lateinit var tvStripXiaomiSubtitle: TextView

    private lateinit var cardExtGroup4: MaterialCardView
    private lateinit var headerExtGroup4: View
    private lateinit var tvExtGroup4Title: TextView
    private lateinit var tvExtGroup4Subtitle: TextView
    private lateinit var tvExtGroup4Badge: TextView
    private lateinit var ivExtGroup4Chevron: ImageView
    private lateinit var bodyExtGroup4: LinearLayout
    private lateinit var tilExtMaxAperture: TextInputLayout
    private lateinit var etExtMaxAperture: TextInputEditText
    private lateinit var tilExtExposureComp: TextInputLayout
    private lateinit var etExtExposureComp: TextInputEditText
    private lateinit var tilExtDigitalZoom: TextInputLayout
    private lateinit var etExtDigitalZoom: TextInputEditText
    private lateinit var layoutExtCaptureDropdowns: LinearLayout
    private lateinit var cardExtRawNote: MaterialCardView
    private lateinit var tvExtRawNoteTitle: TextView
    private lateinit var tvExtRawNoteBody: TextView
    private lateinit var btnResetTab3: MaterialButton
    private val captureDropdownRows = linkedMapOf<String, CaptureDropdownRow>()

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
    private var isSplittingLatLng: Boolean = false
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
                scannedHardwareProfile?.takeIf { it.isValidForCurrentDevice() }?.let { prof ->
                    runCatching {
                        val remotePrefs = svc.getRemotePreferences(CamExifApp.PREF_NAME)
                        if (!remotePrefs.contains(SpoofConfig.KEY_HW_CAMERA_PROFILE_JSON)) {
                            HardwareCameraProfiler.saveCachedProfile(remotePrefs, prof)
                        }
                    }
                }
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
        buildCaptureDropdownRows()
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
            loadedFromRemoteOnce = CamExifApp.xposedService != null
            restoreTransientState(savedInstanceState)
        }
        initHardwareCameraProfile()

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
        outState.putString("state_gps_method", selectedGpsProcessingMethod)
        outState.putString("state_wm_focal_mode", selectedWmFocalMode.key)
        outState.putBooleanArray("state_ext_expanded", extGroupExpanded)
        captureDropdownRows.forEach { (key, row) ->
            outState.putString("state_dd_$key", row.selectedValue)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        isBindingUi = true
        super.onRestoreInstanceState(savedInstanceState)
        isBindingUi = false
        layoutDeviceSpoofFields.visibility = if (swDeviceSpoof.isChecked) View.VISIBLE else View.GONE
        layoutOpticalFields.visibility = if (swCustomOptical.isChecked) View.VISIBLE else View.GONE
        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateGpsMethodUi()
        updateWmFocalModeUi()
        applyCollapsibleStates(animate = false)
        updateExtendedTabPreviewsAndBadges()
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
        savedInstanceState.getString("state_gps_method")?.let {
            selectedGpsProcessingMethod = it.ifBlank { SpoofConfig.OPT_KEEP }
        }
        savedInstanceState.getString("state_wm_focal_mode")?.let {
            selectedWmFocalMode = WatermarkFocalMode.fromKey(it)
        }
        savedInstanceState.getBooleanArray("state_ext_expanded")?.let { savedArr ->
            for (i in 0 until minOf(extGroupExpanded.size, savedArr.size)) {
                extGroupExpanded[i] = savedArr[i]
            }
        }
        captureDropdownRows.forEach { (key, _) ->
            savedInstanceState.getString("state_dd_$key")?.let { savedVal ->
                setCaptureDropdownValue(key, savedVal)
            }
        }
        layoutDeviceSpoofFields.visibility = if (swDeviceSpoof.isChecked) View.VISIBLE else View.GONE
        layoutOpticalFields.visibility = if (swCustomOptical.isChecked) View.VISIBLE else View.GONE
        isBindingUi = false
        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateGpsMethodUi()
        updateWmFocalModeUi()
        applyCollapsibleStates(animate = false)
        updateExtendedTabPreviewsAndBadges()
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

        cardMaster = findViewById(R.id.cardMaster)
        swEnabled = findViewById(R.id.swEnabled)
        tvMasterSubtitle = findViewById(R.id.tvMasterSubtitle)

        cardHomeOverview = findViewById(R.id.cardHomeOverview)
        tvDeviceInfoHeader = findViewById(R.id.tvDeviceInfoHeader)
        tvInfoDevice = findViewById(R.id.tvInfoDevice)
        tvInfoOs = findViewById(R.id.tvInfoOs)
        tvInfoCamera = findViewById(R.id.tvInfoCamera)
        tvInfoModule = findViewById(R.id.tvInfoModule)

        tvExtHwTitle = findViewById(R.id.tvExtHwTitle)
        tvExtHwBadge = findViewById(R.id.tvExtHwBadge)
        tvExtHwSubtitle = findViewById(R.id.tvExtHwSubtitle)
        cardExtHwBands = findViewById(R.id.cardExtHwBands)
        tvExtHwSummary = findViewById(R.id.tvExtHwSummary)
        btnRescanHardware = findViewById(R.id.btnRescanHardware)

        cardStatus = findViewById(R.id.cardStatus)
        tvStatusHeader = findViewById(R.id.tvStatusHeader)
        tvLsposedLabel = findViewById(R.id.tvLsposedLabel)
        tvLsposedStatus = findViewById(R.id.tvLsposedStatus)
        tvRootLabel = findViewById(R.id.tvRootLabel)
        tvRootStatus = findViewById(R.id.tvRootStatus)
        tvStatusHint = findViewById(R.id.tvStatusHint)

        cardHomeStatus = findViewById(R.id.cardHomeStatus)
        tvHomeStatusTitle = findViewById(R.id.tvHomeStatusTitle)
        tvHomeMasterBadge = findViewById(R.id.tvHomeMasterBadge)
        tvHomeStatusSubtitle = findViewById(R.id.tvHomeStatusSubtitle)
        cardHomeSummary = findViewById(R.id.cardHomeSummary)
        ivHomeDeviceIcon = findViewById(R.id.ivHomeDeviceIcon)
        tvHomeSummaryLine1 = findViewById(R.id.tvHomeSummaryLine1)
        tvHomeSummaryBrand = findViewById(R.id.tvHomeSummaryBrand)
        tvHomeSummaryModel = findViewById(R.id.tvHomeSummaryModel)

        cardHomeOptical = findViewById(R.id.cardHomeOptical)
        tvHomeOpticalTitle = findViewById(R.id.tvHomeOpticalTitle)
        tvHomeOpticalBadge = findViewById(R.id.tvHomeOpticalBadge)
        tvHomeOpticalDetail = findViewById(R.id.tvHomeOpticalDetail)

        cardHomeGps = findViewById(R.id.cardHomeGps)
        tvHomeGpsTitle = findViewById(R.id.tvHomeGpsTitle)
        tvHomeGpsBadge = findViewById(R.id.tvHomeGpsBadge)
        tvHomeGpsDetail = findViewById(R.id.tvHomeGpsDetail)

        // Tab 2: Spoof
        cardDeviceSpoof = findViewById(R.id.cardDeviceSpoof)
        swDeviceSpoof = findViewById(R.id.swDeviceSpoof)
        tvDeviceSpoofSubtitle = findViewById(R.id.tvDeviceSpoofSubtitle)
        layoutDeviceSpoofFields = findViewById(R.id.layoutDeviceSpoofFields)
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

        // Tab 2: GPS Cluster
        cardSpoofGps = findViewById(R.id.cardSpoofGps)
        tvSpoofGpsTitle = findViewById(R.id.tvSpoofGpsTitle)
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
        divGpsSpoof = findViewById(R.id.divGpsSpoof)
        swGpsSpoofEnabled = findViewById(R.id.swGpsSpoofEnabled)
        tvGpsSpoofSubtitle = findViewById(R.id.tvGpsSpoofSubtitle)
        layoutGpsSpoofFields = findViewById(R.id.layoutGpsSpoofFields)
        btnGpsQuickPick = findViewById(R.id.btnGpsQuickPick)
        btnGpsPasteClipboard = findViewById(R.id.btnGpsPasteClipboard)
        tilGpsLatitude = findViewById(R.id.tilGpsLatitude)
        etGpsLatitude = findViewById(R.id.etGpsLatitude)
        tilGpsLongitude = findViewById(R.id.tilGpsLongitude)
        etGpsLongitude = findViewById(R.id.etGpsLongitude)
        tilGpsAltitude = findViewById(R.id.tilGpsAltitude)
        etGpsAltitude = findViewById(R.id.etGpsAltitude)
        cardGpsProcessingMethod = findViewById(R.id.cardGpsProcessingMethod)
        tvGpsMethodLabel = findViewById(R.id.tvGpsMethodLabel)
        tvGpsMethodValue = findViewById(R.id.tvGpsMethodValue)
        swGpsSyncUtc = findViewById(R.id.swGpsSyncUtc)
        tvGpsSyncUtcSubtitle = findViewById(R.id.tvGpsSyncUtcSubtitle)
        swGpsZeroSpeed = findViewById(R.id.swGpsZeroSpeed)
        tvGpsZeroSpeedSubtitle = findViewById(R.id.tvGpsZeroSpeedSubtitle)

        // Tab 2: Gallery Editor Watermark Unlock
        cardUnlockMediaEditorWm = findViewById(R.id.cardUnlockMediaEditorWm)
        swUnlockMediaEditorWm = findViewById(R.id.swUnlockMediaEditorWm)
        tvUnlockMeWmSubtitle = findViewById(R.id.tvUnlockMeWmSubtitle)

        // Tab 3: Extended (4 Collapsible Groups)
        cardExtGroup1 = findViewById(R.id.cardExtGroup1)
        headerExtGroup1 = findViewById(R.id.headerExtGroup1)
        tvExtGroup1Title = findViewById(R.id.tvExtGroup1Title)
        tvExtGroup1Subtitle = findViewById(R.id.tvExtGroup1Subtitle)
        tvExtGroup1Badge = findViewById(R.id.tvExtGroup1Badge)
        ivExtGroup1Chevron = findViewById(R.id.ivExtGroup1Chevron)
        bodyExtGroup1 = findViewById(R.id.bodyExtGroup1)
        swExtAutoFlagshipLens = findViewById(R.id.swExtAutoFlagshipLens)
        tvExtAutoLensSubtitle = findViewById(R.id.tvExtAutoLensSubtitle)
        swExtApplyFrontCamera = findViewById(R.id.swExtApplyFrontCamera)
        tvExtApplyFrontCameraSub = findViewById(R.id.tvExtApplyFrontCameraSub)
        cardExtWmFocalMode = findViewById(R.id.cardExtWmFocalMode)
        tvExtWmFocalModeLabel = findViewById(R.id.tvExtWmFocalModeLabel)
        tvExtWmFocalModeValue = findViewById(R.id.tvExtWmFocalModeValue)
        cardExtAutoLensPreview = findViewById(R.id.cardExtAutoLensPreview)
        tvExtAutoLensPreview = findViewById(R.id.tvExtAutoLensPreview)
        tilExtLensMake = findViewById(R.id.tilExtLensMake)
        etExtLensMake = findViewById(R.id.etExtLensMake)
        tilExtLensModel = findViewById(R.id.tilExtLensModel)
        etExtLensModel = findViewById(R.id.etExtLensModel)
        tilExtLensSpec = findViewById(R.id.tilExtLensSpec)
        etExtLensSpec = findViewById(R.id.etExtLensSpec)
        tilExtLensSerial = findViewById(R.id.tilExtLensSerial)
        etExtLensSerial = findViewById(R.id.etExtLensSerial)
        tilExtBodySerial = findViewById(R.id.tilExtBodySerial)
        etExtBodySerial = findViewById(R.id.etExtBodySerial)
        tilExtSoftware = findViewById(R.id.tilExtSoftware)
        etExtSoftware = findViewById(R.id.etExtSoftware)

        cardExtGroup2 = findViewById(R.id.cardExtGroup2)
        headerExtGroup2 = findViewById(R.id.headerExtGroup2)
        tvExtGroup2Title = findViewById(R.id.tvExtGroup2Title)
        tvExtGroup2Subtitle = findViewById(R.id.tvExtGroup2Subtitle)
        tvExtGroup2Badge = findViewById(R.id.tvExtGroup2Badge)
        ivExtGroup2Chevron = findViewById(R.id.ivExtGroup2Chevron)
        bodyExtGroup2 = findViewById(R.id.bodyExtGroup2)
        tilExtArtist = findViewById(R.id.tilExtArtist)
        etExtArtist = findViewById(R.id.etExtArtist)
        tilExtCopyright = findViewById(R.id.tilExtCopyright)
        etExtCopyright = findViewById(R.id.etExtCopyright)
        tilExtCameraOwner = findViewById(R.id.tilExtCameraOwner)
        etExtCameraOwner = findViewById(R.id.etExtCameraOwner)
        tilExtImageDesc = findViewById(R.id.tilExtImageDesc)
        etExtImageDesc = findViewById(R.id.etExtImageDesc)
        tilExtUserComment = findViewById(R.id.tilExtUserComment)
        etExtUserComment = findViewById(R.id.etExtUserComment)

        cardExtGroup3 = findViewById(R.id.cardExtGroup3)
        headerExtGroup3 = findViewById(R.id.headerExtGroup3)
        tvExtGroup3Title = findViewById(R.id.tvExtGroup3Title)
        tvExtGroup3Subtitle = findViewById(R.id.tvExtGroup3Subtitle)
        tvExtGroup3Badge = findViewById(R.id.tvExtGroup3Badge)
        ivExtGroup3Chevron = findViewById(R.id.ivExtGroup3Chevron)
        bodyExtGroup3 = findViewById(R.id.bodyExtGroup3)
        swExtSyncAperture = findViewById(R.id.swExtSyncAperture)
        tvExtSyncApertureSub = findViewById(R.id.tvExtSyncApertureSub)
        swExtSyncShutter = findViewById(R.id.swExtSyncShutter)
        tvExtSyncShutterSub = findViewById(R.id.tvExtSyncShutterSub)
        swExtSyncFocal = findViewById(R.id.swExtSyncFocal)
        tvExtSyncFocalSub = findViewById(R.id.tvExtSyncFocalSub)
        swExtSyncDigitalZoomReset = findViewById(R.id.swExtSyncDigitalZoomReset)
        tvExtSyncDigitalZoomSub = findViewById(R.id.tvExtSyncDigitalZoomSub)
        swExtSyncSensitivity = findViewById(R.id.swExtSyncSensitivity)
        tvExtSyncSensitivitySub = findViewById(R.id.tvExtSyncSensitivitySub)
        swExtSyncBrightness = findViewById(R.id.swExtSyncBrightness)
        tvExtSyncBrightnessSub = findViewById(R.id.tvExtSyncBrightnessSub)
        swExtSyncDatetime = findViewById(R.id.swExtSyncDatetime)
        tvExtSyncDatetimeSub = findViewById(R.id.tvExtSyncDatetimeSub)
        divExtXiaomiCompat = findViewById(R.id.divExtXiaomiCompat)
        swStripXiaomi = findViewById(R.id.swStripXiaomi)
        tvStripXiaomiSubtitle = findViewById(R.id.tvStripXiaomiSubtitle)

        cardExtGroup4 = findViewById(R.id.cardExtGroup4)
        headerExtGroup4 = findViewById(R.id.headerExtGroup4)
        tvExtGroup4Title = findViewById(R.id.tvExtGroup4Title)
        tvExtGroup4Subtitle = findViewById(R.id.tvExtGroup4Subtitle)
        tvExtGroup4Badge = findViewById(R.id.tvExtGroup4Badge)
        ivExtGroup4Chevron = findViewById(R.id.ivExtGroup4Chevron)
        bodyExtGroup4 = findViewById(R.id.bodyExtGroup4)
        tilExtMaxAperture = findViewById(R.id.tilExtMaxAperture)
        etExtMaxAperture = findViewById(R.id.etExtMaxAperture)
        tilExtExposureComp = findViewById(R.id.tilExtExposureComp)
        etExtExposureComp = findViewById(R.id.etExtExposureComp)
        tilExtDigitalZoom = findViewById(R.id.tilExtDigitalZoom)
        etExtDigitalZoom = findViewById(R.id.etExtDigitalZoom)
        layoutExtCaptureDropdowns = findViewById(R.id.layoutExtCaptureDropdowns)
        cardExtRawNote = findViewById(R.id.cardExtRawNote)
        tvExtRawNoteTitle = findViewById(R.id.tvExtRawNoteTitle)
        tvExtRawNoteBody = findViewById(R.id.tvExtRawNoteBody)
        btnResetTab3 = findViewById(R.id.btnResetTab3)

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

    private fun buildCaptureDropdownRows() {
        val keepLabel = getString(R.string.tag_mode_keep)
        val specs = listOf(
            Triple(
                SpoofConfig.KEY_EXT_EXPOSURE_PROGRAM,
                R.string.ext_lbl_exposure_program,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("2", "Program AE (2)"),
                    DropdownOption("3", "Aperture-priority (3)"),
                    DropdownOption("4", "Shutter-priority (4)"),
                    DropdownOption("1", "Manual (1)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_EXPOSURE_MODE,
                R.string.ext_lbl_exposure_mode,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Auto (0)"),
                    DropdownOption("1", "Manual (1)"),
                    DropdownOption("2", "Auto bracket (2)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_METERING_MODE,
                R.string.ext_lbl_metering_mode,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("2", "Center-weighted (2)"),
                    DropdownOption("5", "Multi-segment (5)"),
                    DropdownOption("3", "Spot (3)"),
                    DropdownOption("1", "Average (1)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_WHITE_BALANCE,
                R.string.ext_lbl_white_balance,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Auto (0)"),
                    DropdownOption("1", "Manual (1)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_LIGHT_SOURCE,
                R.string.ext_lbl_light_source,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Unknown (0)"),
                    DropdownOption("1", "Daylight (1)"),
                    DropdownOption("3", "Tungsten (3)"),
                    DropdownOption("4", "Flash (4)"),
                    DropdownOption("10", "Cloudy (10)"),
                    DropdownOption("11", "Shade (11)"),
                    DropdownOption("21", "D65 (21)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_FLASH,
                R.string.ext_lbl_flash,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("16", "Off, Did not fire (16)"),
                    DropdownOption("32", "No Flash (32)"),
                    DropdownOption("1", "Fired (1)"),
                    DropdownOption("24", "Auto, Did not fire (24)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_SCENE_CAPTURE_TYPE,
                R.string.ext_lbl_scene_capture,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Standard (0)"),
                    DropdownOption("1", "Landscape (1)"),
                    DropdownOption("2", "Portrait (2)"),
                    DropdownOption("3", "Night scene (3)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_CONTRAST,
                R.string.ext_lbl_contrast,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Normal (0)"),
                    DropdownOption("1", "Soft (1)"),
                    DropdownOption("2", "Hard (2)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_SATURATION,
                R.string.ext_lbl_saturation,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Normal (0)"),
                    DropdownOption("1", "Low (1)"),
                    DropdownOption("2", "High (2)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_SHARPNESS,
                R.string.ext_lbl_sharpness,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, keepLabel),
                    DropdownOption("0", "Normal (0)"),
                    DropdownOption("1", "Soft (1)"),
                    DropdownOption("2", "Hard (2)")
                )
            ),
            Triple(
                SpoofConfig.KEY_EXT_COLOR_SPACE,
                R.string.ext_lbl_color_space,
                listOf(
                    DropdownOption(SpoofConfig.OPT_KEEP, getString(R.string.ext_color_space_keep_rec)),
                    DropdownOption("1", "sRGB (1)"),
                    DropdownOption("65535", "Uncalibrated (65535)")
                )
            )
        )

        layoutExtCaptureDropdowns.removeAllViews()
        captureDropdownRows.clear()

        specs.forEachIndexed { idx, (key, titleRes, options) ->
            val card = MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) topMargin = dp(8)
                }
                radius = dp(8).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                isClickable = true
                isFocusable = true
            }
            val rowBox = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val tvLabel = TextView(this).apply {
                text = getString(titleRes)
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val tvVal = TextView(this).apply {
                text = "${options.first().label} ▾"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.END
            }
            rowBox.addView(tvLabel)
            rowBox.addView(tvVal)
            card.addView(rowBox)
            layoutExtCaptureDropdowns.addView(card)

            val row = CaptureDropdownRow(
                prefKey = key,
                titleRes = titleRes,
                card = card,
                tvLabel = tvLabel,
                tvValue = tvVal,
                options = options
            )
            card.setOnClickListener {
                showCaptureDropdownDialog(row)
            }
            captureDropdownRows[key] = row
        }
    }

    private fun showCaptureDropdownDialog(row: CaptureDropdownRow) {
        val labels = row.options.map { it.label }.toTypedArray()
        val curIdx = row.options.indexOfFirst { it.value == row.selectedValue }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(row.titleRes)
            .setSingleChoiceItems(labels, curIdx) { dlg, which ->
                setCaptureDropdownValue(row.prefKey, row.options[which].value)
                updateExtendedTabPreviewsAndBadges()
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun setCaptureDropdownValue(prefKey: String, value: String) {
        val row = captureDropdownRows[prefKey] ?: return
        val matched = row.options.firstOrNull { it.value == value } ?: row.options.first()
        row.selectedValue = matched.value
        val displayLabel = if (prefKey == SpoofConfig.KEY_EXT_COLOR_SPACE && matched.value == SpoofConfig.OPT_KEEP) {
            getString(R.string.tag_mode_keep)
        } else {
            matched.label
        }
        row.tvValue.text = "$displayLabel ▾"
        row.tvValue.setTextColor(
            if (matched.value == SpoofConfig.OPT_KEEP) palette.onSurfaceVariant else palette.primary
        )
    }

    private fun readCaptureDropdownValue(prefKey: String): String =
        captureDropdownRows[prefKey]?.selectedValue ?: SpoofConfig.OPT_KEEP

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
                LiquidGlassNavBar.TabSpec(TAB_PRIVACY, R.drawable.ic_tune, R.string.nav_privacy),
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

        // Show Save FAB on Tab 2 (Spoof) and Tab 3 (Extended)
        val showFab = currentTab == TAB_SPOOF || currentTab == TAB_PRIVACY
        fabSave.visibility = if (showFab) View.VISIBLE else View.GONE

        tvAppBarBadge.text = getString(tabTitleRes[currentTab])
        liquidGlassNavBar.setSelectedTab(currentTab, animate)
        liquidGlassNavBar.refreshBackdropBlur()
        if (currentTab == TAB_HOME) {
            updateHomeSummary()
        } else if (currentTab == TAB_PRIVACY) {
            updateExtendedTabPreviewsAndBadges()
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
            cardMaster, cardHomeOverview, cardHomeStatus, cardHomeOptical, cardHomeGps,
            cardDeviceSpoof, cardOptical, cardSpoofGps, cardUnlockMediaEditorWm,
            cardExtGroup1, cardExtGroup2, cardExtGroup3, cardExtGroup4, cardExtRawNote,
            cardSettingsAppearance, cardSettingsLiquidGlass, cardSettingsCustomBg,
            cardSettingsColorEngine, cardSettingsDiagnostics, cardHomeAbout
        )

        val subPickerCards = buildList {
            add(cardFocalCalcMode)
            add(cardWmLocationMode)
            add(cardGpsProcessingMethod)
            add(cardExtHwBands)
            add(cardExtWmFocalMode)
            add(cardExtAutoLensPreview)
            captureDropdownRows.values.forEach { add(it.card) }
        }

        if (customBgActive && liquidGlass) {
            val cardAlphaPct = (24f + (glassOpacity - 10f) * 70f / 85f).coerceIn(24f, 94f)
            val cardAlpha = (cardAlphaPct / 100f * 255f).toInt().coerceIn(56, 242)
            val subCardAlpha = (cardAlpha * 0.92f).toInt().coerceIn(52, 238)
            val cardBg = ColorUtils.setAlphaComponent(p.surfaceContainer, cardAlpha)
            val subBg = ColorUtils.setAlphaComponent(p.surfaceContainerHigh, subCardAlpha)
            // Zero bright white specular glow — clean neutral hairline outline only
            val glassHairline = ColorUtils.setAlphaComponent(p.outlineVariant, if (p.isDark) 210 else 225)
            surfaceCards.forEach { card ->
                card.setCardBackgroundColor(cardBg)
                card.strokeColor = glassHairline
            }
            cardHomeIntegrityWarning.setCardBackgroundColor(ColorUtils.setAlphaComponent(p.statusInactiveBg, 224))
            cardHomeIntegrityWarning.strokeColor = ColorUtils.setAlphaComponent(p.statusInactiveFg, 140)
            cardWmPreview.setCardBackgroundColor(subBg)
            cardWmPreview.strokeColor = glassHairline
            subPickerCards.forEach { sub ->
                sub.setCardBackgroundColor(subBg)
                sub.strokeColor = glassHairline
            }
            cardAboutSha256.setCardBackgroundColor(subBg)
            cardAboutSha256.strokeColor = glassHairline
            btnAboutLicense.backgroundTintList = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(p.surfaceContainer, (cardAlpha * 0.85f).toInt().coerceIn(48, 220))
            )
        } else {
            surfaceCards.forEach { card ->
                card.setCardBackgroundColor(p.surfaceContainer)
                card.strokeColor = p.outlineVariant
            }
            cardHomeIntegrityWarning.setCardBackgroundColor(p.statusInactiveBg)
            cardHomeIntegrityWarning.strokeColor = ColorUtils.setAlphaComponent(p.statusInactiveFg, 128)
            cardWmPreview.setCardBackgroundColor(p.surfaceContainerHigh)
            cardWmPreview.strokeColor = p.outlineVariant
            subPickerCards.forEach { sub ->
                sub.setCardBackgroundColor(p.surfaceContainerHigh)
                sub.strokeColor = p.outlineVariant
            }
            cardAboutSha256.setCardBackgroundColor(p.surfaceContainerHigh)
            cardAboutSha256.strokeColor = p.outlineVariant
            btnAboutLicense.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        }

        styleSectionIcons(p, customBgActive && liquidGlass)

        val currentCfg = buildConfigFromUi()
        val isCamBody = currentCfg.deviceSpoofEnabled &&
            LensCatalogRepository.resolveCameraBody(currentCfg.make, currentCfg.model) != null
        applyHomeSummaryAppearance(currentCfg, isCamBody)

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
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !p.isDark
            isAppearanceLightNavigationBars = !p.isDark
        }

        tvAppBarTitle.setTextColor(p.onSurface)
        tvAppBarBadge.setTextColor(p.onSurfaceVariant)
        tvAppBarBadge.background = pillDrawable(p.secondaryContainer, dp(6)).apply {
            setStroke(dp(1), p.outlineVariant)
        }
        findViewById<View>(R.id.divAppBarBottom)?.setBackgroundColor(p.outlineVariant)

        tvWatermarkPreview.setTextColor(p.onSurface)
        tvExtHwSummary.setTextColor(p.onSurface)
        tvExtAutoLensPreview.setTextColor(p.onSurface)
        tvExtWmFocalModeLabel.setTextColor(p.onSurfaceVariant)
        tvExtWmFocalModeValue.setTextColor(p.onSurface)
        tvFocalCalcModeLabel.setTextColor(p.onSurfaceVariant)
        tvFocalCalcModeValue.setTextColor(p.onSurface)
        tvFocalPreview.setTextColor(p.onSurfaceVariant)
        tvWmLocationModeLabel.setTextColor(p.onSurfaceVariant)
        tvWmLocationModeValue.setTextColor(p.onSurface)
        tvWmLocationDetailLabel.setTextColor(p.onSurfaceVariant)
        tvGpsMethodLabel.setTextColor(p.onSurfaceVariant)
        styleFilterChip(chipWmLocationFull, p)
        styleFilterChip(chipWmLocationShort, p)

        listOf(ivExtGroup1Chevron, ivExtGroup2Chevron, ivExtGroup3Chevron, ivExtGroup4Chevron).forEach { iv ->
            iv.imageTintList = ColorStateList.valueOf(p.onSurfaceVariant)
        }

        val trailingChevronIds = listOf(
            R.id.ivHomeStatusChevron,
            R.id.ivHomeOpticalChevron,
            R.id.ivHomeGpsChevron,
            R.id.ivSettingLanguageChevron,
            R.id.ivSettingThemeChevron,
            R.id.ivSettingColorSpecChevron,
            R.id.ivSettingPaletteStyleChevron
        )
        trailingChevronIds.forEach { id ->
            findViewById<ImageView>(id)?.apply {
                imageTintList = ColorStateList.valueOf(p.onSurfaceVariant)
                alpha = 0.72f
            }
        }

        val primaryTexts = listOf(
            tvHomeStatusTitle, tvHomeOpticalTitle, tvHomeGpsTitle,
            tvStatusHeader, tvDeviceInfoHeader, tvInfoDevice, tvInfoOs, tvInfoCamera,
            tvSpoofGpsTitle,
            tvExtHwTitle,
            tvExtGroup1Title, tvExtGroup2Title, tvExtGroup3Title, tvExtGroup4Title, tvExtRawNoteTitle,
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
            tvMasterSubtitle, tvDeviceSpoofSubtitle, tvOpticalSubtitle, tvHideWtmExifSubtitle,
            tvStripGpsSubtitle, tvGpsSpoofSubtitle, tvGpsSyncUtcSubtitle, tvGpsZeroSpeedSubtitle,
            tvUnlockMeWmSubtitle,
            tvExtHwSubtitle,
            tvExtGroup1Subtitle, tvExtGroup2Subtitle, tvExtGroup3Subtitle, tvExtGroup4Subtitle,
            tvExtAutoLensSubtitle, tvExtApplyFrontCameraSub,
            tvExtSyncApertureSub, tvExtSyncShutterSub, tvExtSyncFocalSub,
            tvExtSyncDigitalZoomSub, tvExtSyncSensitivitySub,
            tvExtSyncBrightnessSub, tvExtSyncDatetimeSub, tvStripXiaomiSubtitle,
            tvExtRawNoteBody,
            tvFloatingNavSubtitle, tvLiquidGlassSubtitle,
            tvGlassBlurUnsupported, tvCustomBgSubtitle, tvBgBlurUnsupported,
            tvDynamicColorSubtitle,
            findViewById<TextView>(R.id.tvDiagnosticsSubtitle)
        )
        secondaryTexts.forEach { it.setTextColor(p.onSurfaceVariant) }

        // Strict 60-30-10: keep Settings value readouts & module version in crisp 30% structural ink/slate
        // instead of scattering 10% red accent across dozens of static labels
        tvInfoModule.setTextColor(p.onSurface)
        val settingsReadouts = listOf(
            tvSettingLanguageValue, tvSettingThemeValue,
            tvGlassOpacityValue, tvGlassBlurValue,
            tvCustomBgStatus, tvBgBlurValue, tvBgDimValue,
            tvSettingColorSpecValue, tvSettingPaletteStyleValue
        )
        settingsReadouts.forEach { it.setTextColor(p.onSurfaceVariant) }

        val dividers = listOf(
            R.id.divStatusRow, R.id.divInfo1, R.id.divInfo2, R.id.divInfo3,
            R.id.divOverview1, R.id.divOverview2,
            R.id.divSetApp1, R.id.divSetApp2,
            R.id.divSetGlass1, R.id.divSetBg1,
            R.id.divSetColor1, R.id.divSetColor2
        )
        dividers.forEach { id -> findViewById<View>(id)?.setBackgroundColor(p.outlineVariant) }
        divOpticalHideWtm.dividerColor = p.outlineVariant
        divGpsSpoof.dividerColor = p.outlineVariant
        divExtXiaomiCompat.dividerColor = p.outlineVariant

        val switches = listOf(
            swEnabled, swDeviceSpoof, swCustomOptical, switchHideWtmExif,
            swStripGps, swGpsSpoofEnabled, swGpsSyncUtc, swGpsZeroSpeed, swUnlockMediaEditorWm,
            swExtAutoFlagshipLens, swExtApplyFrontCamera,
            swExtSyncAperture, swExtSyncShutter, swExtSyncFocal,
            swExtSyncDigitalZoomReset, swExtSyncSensitivity,
            swExtSyncBrightness, swExtSyncDatetime, swStripXiaomi,
            swFloatingNav, swLiquidGlass, swDynamicColor
        )
        switches.forEach { sw -> styleSwitch(sw, p) }

        val sliders = listOf(sliderGlassOpacity, sliderGlassBlur, sliderBgBlur, sliderBgDim)
        sliders.forEach { sl -> styleSlider(sl, p) }

        val inputs = listOf(
            tilMake to etMake,
            tilModel to etModel,
            tilCustomWm to etCustomWm,
            tilFocal35 to etFocal35,
            tilFNumber to etFNumber,
            tilExposure to etExposure,
            tilIso to etIso,
            tilCustomLocation to etCustomLocation,
            tilGpsLatitude to etGpsLatitude,
            tilGpsLongitude to etGpsLongitude,
            tilGpsAltitude to etGpsAltitude,
            tilExtLensMake to etExtLensMake,
            tilExtLensModel to etExtLensModel,
            tilExtLensSpec to etExtLensSpec,
            tilExtLensSerial to etExtLensSerial,
            tilExtBodySerial to etExtBodySerial,
            tilExtSoftware to etExtSoftware,
            tilExtArtist to etExtArtist,
            tilExtCopyright to etExtCopyright,
            tilExtCameraOwner to etExtCameraOwner,
            tilExtImageDesc to etExtImageDesc,
            tilExtUserComment to etExtUserComment,
            tilExtMaxAperture to etExtMaxAperture,
            tilExtExposureComp to etExtExposureComp,
            tilExtDigitalZoom to etExtDigitalZoom
        )
        inputs.forEach { (til, et) -> styleTextInput(til, et, p) }

        captureDropdownRows.values.forEach { row ->
            row.tvLabel.setTextColor(p.onSurface)
            row.tvValue.setTextColor(
                if (row.selectedValue == SpoofConfig.OPT_KEEP) p.onSurfaceVariant else p.primary
            )
        }

        ivHomeIntegrityWarning.imageTintList = ColorStateList.valueOf(p.statusInactiveFg)
        tvHomeIntegrityTitle.setTextColor(p.statusInactiveFg)
        tvHomeIntegrityBody.setTextColor(p.statusInactiveFg)
        btnHomeIntegrityGithub.backgroundTintList = ColorStateList.valueOf(p.statusInactiveFg)
        btnHomeIntegrityGithub.setTextColor(if (p.isDark) 0xFF410002.toInt() else Color.WHITE)

        styleTonalButton(btnChoosePreset, p)
        styleOutlinedButton(btnSavePreset, p)
        styleTonalButton(btnGpsQuickPick, p)
        styleOutlinedButton(btnGpsPasteClipboard, p)
        styleTonalButton(btnRescanHardware, p)
        styleOutlinedButton(btnResetTab3, p)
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
        fabSave.elevation = 0f
        fabSave.translationZ = 0f
        fabSave.stateListAnimator = null

        applySurfaceAndCardAppearance()
        updateGpsMethodUi()
        updateWmFocalModeUi()
        renderHardwareCameraCard()
        updateServiceStatus(CamExifApp.xposedService)
        updateExtendedTabPreviewsAndBadges()
        updateHomeSummary()
    }

    private fun styleSlider(slider: Slider, p: ThemePalette) {
        slider.isTickVisible = false
        slider.thumbTintList = ColorStateList.valueOf(p.primary)
        slider.trackActiveTintList = ColorStateList.valueOf(p.primary)
        slider.trackInactiveTintList = ColorStateList.valueOf(p.surfaceContainerHighest)
        // Zero halo glow around slider thumb
        slider.haloRadius = 0
        slider.haloTintList = ColorStateList.valueOf(Color.TRANSPARENT)
    }

    private fun styleSwitch(sw: MaterialSwitch, p: ThemePalette) {
        sw.setTextColor(p.onSurface)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        sw.thumbTintList = ColorStateList(states, intArrayOf(p.onPrimary, p.outline))
        sw.trackTintList = ColorStateList(states, intArrayOf(p.primary, p.surfaceContainerHighest))
        sw.trackDecorationTintList = ColorStateList(states, intArrayOf(Color.TRANSPARENT, p.outlineVariant))
    }

    private fun styleFilterChip(chip: Chip, p: ThemePalette) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(p.primaryContainer, p.surfaceContainerHigh))
        chip.chipStrokeColor = ColorStateList(
            states,
            intArrayOf(ColorUtils.setAlphaComponent(p.primary, 130), p.outlineVariant)
        )
        chip.chipStrokeWidth = dp(1).toFloat()
        chip.chipCornerRadius = dp(6).toFloat()
        chip.setTextColor(ColorStateList(states, intArrayOf(p.primary, p.onSurfaceVariant)))
        chip.checkedIconTint = ColorStateList.valueOf(p.primary)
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
        til.setBoxStrokeColorStateList(
            ColorStateList(strokeStates, intArrayOf(p.primary, p.outlineVariant, p.outlineVariant))
        )
        til.hintTextColor = ColorStateList.valueOf(p.primary)
        til.defaultHintTextColor = ColorStateList.valueOf(p.onSurfaceVariant)
    }

    private fun styleTonalButton(btn: MaterialButton, p: ThemePalette) {
        // Stripe secondary action button: crisp 30% neutral slate fill + 1dp hairline border, zero elevation
        btn.backgroundTintList = ColorStateList.valueOf(p.secondaryContainer)
        btn.setTextColor(p.onSurface)
        btn.strokeWidth = dp(1)
        btn.strokeColor = ColorStateList.valueOf(p.outlineVariant)
        btn.elevation = 0f
        btn.stateListAnimator = null
    }

    private fun styleOutlinedButton(btn: MaterialButton, p: ThemePalette) {
        // Stripe ghost/outlined button: neutral hairline border + deep slate ink (no red border clutter)
        btn.setTextColor(p.onSurface)
        btn.strokeWidth = dp(1)
        btn.strokeColor = ColorStateList.valueOf(p.outlineVariant)
        btn.elevation = 0f
        btn.stateListAnimator = null
    }

    private fun pillDrawable(bgColor: Int, radiusPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(bgColor)
        }
    }

    private fun stripeBadgeDrawable(bgColor: Int, borderColor: Int): GradientDrawable {
        return pillDrawable(bgColor, dp(6)).apply {
            setStroke(dp(1), borderColor)
        }
    }

    private fun styleSectionIcons(p: ThemePalette, translucentGlass: Boolean) {
        // 60-30-10 Stripe Icon Chips:
        // - Only the primary Master Switch & active Device Spoof anchor use the 10% brand tint
        // - All 17 structural section headers use crisp 30% neutral slate surface + hairline border
        val primaryAccentIconIds = listOf(
            R.id.ivMasterIcon,
            R.id.ivHomeStatusIcon,
            R.id.ivDeviceSpoofIcon
        )
        val tonalSectionIconIds = listOf(
            R.id.ivDeviceInfoIcon,
            R.id.ivExtHwIcon,
            R.id.ivStatusIcon,
            R.id.ivHomeOpticalIcon,
            R.id.ivHomeGpsIcon,
            R.id.ivOpticalIcon,
            R.id.ivSpoofGpsIcon,
            R.id.ivUnlockMeWmIcon,
            R.id.ivExtGroup1Icon,
            R.id.ivExtGroup2Icon,
            R.id.ivExtGroup3Icon,
            R.id.ivExtGroup4Icon,
            R.id.ivExtRawNoteIcon,
            R.id.ivSettingsAppearanceIcon,
            R.id.ivSettingsLiquidGlassIcon,
            R.id.ivSettingsCustomBgIcon,
            R.id.ivSettingsColorIcon,
            R.id.ivSettingsDiagnosticsIcon
        )

        val badgeRadius = dp(8)
        val primaryBg = if (translucentGlass) {
            ColorUtils.setAlphaComponent(p.primaryContainer, 215)
        } else {
            p.primaryContainer
        }
        val primaryBorder = ColorUtils.setAlphaComponent(p.primary, if (p.isDark) 90 else 64)
        val neutralBg = if (translucentGlass) {
            ColorUtils.setAlphaComponent(p.surfaceContainerHigh, 200)
        } else {
            p.surfaceContainerHigh
        }

        primaryAccentIconIds.forEach { id ->
            findViewById<ImageView>(id)?.apply {
                background = pillDrawable(primaryBg, badgeRadius).apply {
                    setStroke(dp(1), primaryBorder)
                }
                imageTintList = ColorStateList.valueOf(p.primary)
            }
        }
        tonalSectionIconIds.forEach { id ->
            findViewById<ImageView>(id)?.apply {
                background = pillDrawable(neutralBg, badgeRadius).apply {
                    setStroke(dp(1), p.outlineVariant)
                }
                imageTintList = ColorStateList.valueOf(p.onSurfaceVariant)
            }
        }
    }

    private fun navigateToSpoofCard(targetCard: View) {
        selectTab(TAB_SPOOF, animate = true)
        val spoofScroll = tabPages.getOrNull(TAB_SPOOF) ?: return
        spoofScroll.post {
            val offsetY = (targetCard.top - dp(8)).coerceAtLeast(0)
            spoofScroll.smoothScrollTo(0, offsetY)
        }
    }

    private fun bindSettingsValues() {
        isBindingUi = true
        val uiPrefs = CamExifApp.getUiPrefs(this)

        val lang = uiPrefs.getString(CamExifApp.KEY_LANGUAGE, CamExifApp.LANG_VI) ?: CamExifApp.LANG_VI
        tvSettingLanguageValue.text = if (lang.equals(CamExifApp.LANG_EN, ignoreCase = true)) {
            getString(R.string.settings_language_en)
        } else {
            getString(R.string.settings_language_vi)
        }

        val themeMode = uiPrefs.getInt(CamExifApp.KEY_THEME_MODE, CamExifApp.THEME_SYSTEM)
        tvSettingThemeValue.text = when (themeMode) {
            CamExifApp.THEME_DARK -> getString(R.string.settings_theme_dark)
            CamExifApp.THEME_LIGHT -> getString(R.string.settings_theme_light)
            else -> getString(R.string.settings_theme_system)
        }

        swFloatingNav.isChecked = uiPrefs.getBoolean(CamExifApp.KEY_FLOATING_NAV, true)

        val liquidGlassOn = uiPrefs.getBoolean(CamExifApp.KEY_LIQUID_GLASS_ENABLED, true)
        val glassOpacity = getGlassOpacity()
        val glassBlurDp = getGlassBlurDp()
        swLiquidGlass.isChecked = liquidGlassOn
        sliderGlassOpacity.value = glassOpacity.toFloat()
        tvGlassOpacityValue.text = "${glassOpacity}%"
        sliderGlassBlur.value = glassBlurDp.toFloat()
        tvGlassBlurValue.text = "${glassBlurDp}dp"
        updateLiquidGlassControlsEnabled(liquidGlassOn)

        val bgBlurDp = getBgBlurDp()
        val bgDimAlpha = getBgDimAlpha()
        sliderBgBlur.value = bgBlurDp.toFloat()
        tvBgBlurValue.text = "${bgBlurDp}dp"
        sliderBgDim.value = bgDimAlpha.toFloat()
        tvBgDimValue.text = "${bgDimAlpha}%"
        updateCustomBgControlsState(isCustomBgEnabled() && customBgFile().exists())

        val supportsDynamic = ThemeColorEngine.supportsDynamicColor()
        swDynamicColor.isEnabled = supportsDynamic
        swDynamicColor.isChecked = supportsDynamic && uiPrefs.getBoolean(CamExifApp.KEY_DYNAMIC_COLOR, false)
        tvDynamicColorSubtitle.text = if (supportsDynamic) {
            getString(R.string.settings_dynamic_color_subtitle)
        } else {
            getString(R.string.settings_dynamic_color_unsupported)
        }

        val spec = ColorSpec.fromKey(uiPrefs.getString(CamExifApp.KEY_COLOR_SPEC, CamExifApp.COLOR_SPEC_2021))
        tvSettingColorSpecValue.text = when (spec) {
            ColorSpec.SPEC_2025 -> getString(R.string.settings_color_spec_2025)
            ColorSpec.SPEC_2021 -> getString(R.string.settings_color_spec_2021)
        }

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
            val currentPrefs = (application as CamExifApp).getActivePrefs()
            val prevCfg = SpoofConfig.fromPrefs(currentPrefs)
            val nextCfg = buildConfigFromUi()
            val gpsOrLocChanged = prevCfg.stripGps != nextCfg.stripGps ||
                prevCfg.watermarkLocationMode != nextCfg.watermarkLocationMode ||
                prevCfg.watermarkLocationDetail != nextCfg.watermarkLocationDetail ||
                prevCfg.customLocationText != nextCfg.customLocationText ||
                prevCfg.gpsSpoofEnabled != nextCfg.gpsSpoofEnabled ||
                prevCfg.gpsLatitude != nextCfg.gpsLatitude ||
                prevCfg.gpsLongitude != nextCfg.gpsLongitude ||
                prevCfg.gpsAltitude != nextCfg.gpsAltitude
            val effectiveEpoch = if (gpsOrLocChanged) {
                System.currentTimeMillis()
            } else {
                prevCfg.locationCacheEpoch
            }
            persistConfig(nextCfg.copy(locationCacheEpoch = effectiveEpoch))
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

        cardHomeStatus.setOnClickListener {
            navigateToSpoofCard(cardDeviceSpoof)
        }
        cardHomeSummary.setOnClickListener {
            navigateToSpoofCard(cardDeviceSpoof)
        }
        cardHomeOptical.setOnClickListener {
            navigateToSpoofCard(cardOptical)
        }
        cardHomeGps.setOnClickListener {
            navigateToSpoofCard(cardSpoofGps)
        }

        // Tab 2: Spoof (Device & Optical)
        swDeviceSpoof.setOnCheckedChangeListener { _, isChecked ->
            layoutDeviceSpoofFields.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isBindingUi) {
                updateExtendedTabPreviewsAndBadges()
                updateHomeSummary()
            }
        }

        val deviceWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi) return
                updateWatermarkPreview()
                updateExtendedTabPreviewsAndBadges()
                updateHomeSummary()
            }
        }
        etMake.addTextChangedListener(deviceWatcher)
        etModel.addTextChangedListener(deviceWatcher)
        etCustomWm.addTextChangedListener(deviceWatcher)

        val opticalWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi) return
                updateFocalPreview()
                updateExtendedTabPreviewsAndBadges()
                updateHomeSummary()
            }
        }
        etFocal35.addTextChangedListener(opticalWatcher)
        etFNumber.addTextChangedListener(opticalWatcher)

        cardFocalCalcMode.setOnClickListener {
            showFocalCalcModePicker()
        }

        swCustomOptical.setOnCheckedChangeListener { _, isChecked ->
            layoutOpticalFields.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isBindingUi) {
                updateExtendedTabPreviewsAndBadges()
                updateHomeSummary()
            }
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

        // Tab 2: GPS & Watermark Location Cluster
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

        swGpsSpoofEnabled.setOnCheckedChangeListener { _, _ ->
            updateWatermarkLocationUi()
            if (!isBindingUi) updateHomeSummary()
        }

        // Auto-split "lat, lng" when pasted directly into the Latitude field
        etGpsLatitude.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi || isSplittingLatLng) return
                val raw = s?.toString().orEmpty()
                val pair = SpoofConfig.parseLatLngPair(raw)
                if (pair != null) {
                    isSplittingLatLng = true
                    etGpsLatitude.setText(pair.first)
                    etGpsLatitude.setSelection(pair.first.length)
                    etGpsLongitude.setText(pair.second)
                    isSplittingLatLng = false
                }
                updateHomeSummary()
            }
        })

        etGpsLongitude.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!isBindingUi && !isSplittingLatLng) updateHomeSummary()
            }
        })

        btnGpsQuickPick.setOnClickListener {
            showSampleGpsPlacePicker()
        }

        btnGpsPasteClipboard.setOnClickListener {
            pasteGpsFromClipboard()
        }

        cardGpsProcessingMethod.setOnClickListener {
            showGpsProcessingMethodPicker()
        }

        // Tab 3: Hardware Scanner, Collapsible Headers & Watchers
        btnRescanHardware.setOnClickListener {
            triggerHardwareCameraScan(userInitiated = true)
        }

        headerExtGroup1.setOnClickListener { toggleCollapsibleGroup(0) }
        headerExtGroup2.setOnClickListener { toggleCollapsibleGroup(1) }
        headerExtGroup3.setOnClickListener { toggleCollapsibleGroup(2) }
        headerExtGroup4.setOnClickListener { toggleCollapsibleGroup(3) }

        val extBadgeWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!isBindingUi) {
                    updateExtendedTabPreviewsAndBadges()
                }
            }
        }
        listOf(
            etExtLensMake, etExtLensModel, etExtLensSpec, etExtLensSerial, etExtBodySerial, etExtSoftware,
            etExtArtist, etExtCopyright, etExtCameraOwner, etExtImageDesc, etExtUserComment,
            etExtMaxAperture, etExtExposureComp, etExtDigitalZoom
        ).forEach { it.addTextChangedListener(extBadgeWatcher) }

        swExtAutoFlagshipLens.setOnCheckedChangeListener { _, _ ->
            if (!isBindingUi) {
                updateExtendedTabPreviewsAndBadges()
                updateHomeSummary()
            }
        }

        swExtApplyFrontCamera.setOnCheckedChangeListener { _, _ ->
            if (!isBindingUi) {
                updateExtendedTabPreviewsAndBadges()
            }
        }

        cardExtWmFocalMode.setOnClickListener {
            showWmFocalModePicker()
        }

        listOf(
            swExtSyncAperture, swExtSyncShutter, swExtSyncFocal,
            swExtSyncDigitalZoomReset, swExtSyncSensitivity,
            swExtSyncBrightness, swExtSyncDatetime, swStripXiaomi
        ).forEach { sw ->
            sw.setOnCheckedChangeListener { _, _ ->
                if (!isBindingUi) updateExtendedTabPreviewsAndBadges()
            }
        }

        btnResetTab3.setOnClickListener {
            showResetTab3Dialog()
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

    // ==================== Hardware Camera Scanner & Watermark Focal Mode ====================

    private fun initHardwareCameraProfile() {
        val localPrefs = createDeviceProtectedStorageContext()
            .getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        val activePrefs = (application as CamExifApp).getActivePrefs()
        val cached = HardwareCameraProfiler.loadCachedProfile(activePrefs)
            ?: HardwareCameraProfiler.loadCachedProfile(localPrefs)
        if (cached != null && cached.isValidForCurrentDevice()) {
            scannedHardwareProfile = cached
            renderHardwareCameraCard()
            updateFocalPreview()
        } else {
            triggerHardwareCameraScan(userInitiated = false)
        }
    }

    private fun persistHardwareProfile(profile: DeviceCameraProfile) {
        val local = createDeviceProtectedStorageContext()
            .getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        HardwareCameraProfiler.saveCachedProfile(local, profile)
        CamExifApp.xposedService?.let { svc ->
            runCatching {
                HardwareCameraProfiler.saveCachedProfile(svc.getRemotePreferences(CamExifApp.PREF_NAME), profile)
            }
        }
    }

    private fun triggerHardwareCameraScan(userInitiated: Boolean) {
        if (isScanningHardware) return
        isScanningHardware = true
        renderHardwareCameraCard()

        Thread {
            val profile = HardwareCameraProfiler.scanFull(applicationContext, allowRoot = true)
            if (profile.rearBands.isNotEmpty()) {
                persistHardwareProfile(profile)
            }
            runOnUiThread {
                isScanningHardware = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (profile.rearBands.isNotEmpty()) {
                    scannedHardwareProfile = profile
                    OpticsResolver.clearCache()
                }
                renderHardwareCameraCard()
                updateFocalPreview()
                updateExtendedTabPreviewsAndBadges()
                if (userInitiated) {
                    if (profile.rearBands.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            getString(R.string.ext_hw_scan_done_toast, profile.rearBands.size, formatHwSourceLabel(profile.source)),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(this, R.string.ext_hw_scan_empty_toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    private fun formatHwSourceLabel(source: String): String = when (source) {
        HardwareCameraProfiler.SOURCE_CAMERA2_AND_ROOT -> "Camera2 + Root"
        HardwareCameraProfiler.SOURCE_ROOT_DUMPSYS -> "Root dumpsys"
        HardwareCameraProfiler.SOURCE_IN_PROCESS -> "MiuiCamera"
        else -> "Camera2"
    }

    private fun formatBandRoleLabel(role: String, totalBands: Int): String = when (role) {
        PhysicalLensBand.ROLE_ULTRA_WIDE -> "UW"
        PhysicalLensBand.ROLE_MAIN -> if (totalBands == 1) "Single Main" else "MAIN"
        PhysicalLensBand.ROLE_TELE_1 -> "TELE 1"
        PhysicalLensBand.ROLE_TELE_2 -> "TELE 2"
        PhysicalLensBand.ROLE_CONTINUOUS_ZOOM_TELE -> "ZOOM TELE"
        else -> role.replace('_', ' ')
    }

    private fun renderHardwareCameraCard() {
        btnRescanHardware.isEnabled = !isScanningHardware
        btnRescanHardware.setText(
            if (isScanningHardware) R.string.ext_hw_btn_scanning else R.string.ext_hw_btn_rescan
        )

        val profile = scannedHardwareProfile
        if (isScanningHardware && profile == null) {
            tvExtHwBadge.text = getString(R.string.ext_hw_badge_scanning)
            styleMiniBadge(tvExtHwBadge, active = false)
            tvExtHwSummary.text = getString(R.string.ext_hw_summary_scanning)
            return
        }

        if (profile == null || profile.rearBands.isEmpty()) {
            tvExtHwBadge.text = getString(R.string.ext_hw_badge_empty)
            styleMiniBadge(tvExtHwBadge, active = false)
            tvExtHwSummary.text = getString(R.string.ext_hw_summary_empty)
            return
        }

        val bands = profile.rearBands
        tvExtHwBadge.text = getString(R.string.ext_hw_badge_count, bands.size, formatHwSourceLabel(profile.source))
        styleMiniBadge(tvExtHwBadge, active = true)

        val summary = buildString {
            bands.forEachIndexed { idx, band ->
                if (idx > 0) append('\n')
                val roleLabel = formatBandRoleLabel(band.role, bands.size)
                val cropStr = String.format(Locale.US, "%.2fx", band.nativeCropFactor)
                append("• ").append(roleLabel)
                    .append(" (ID ").append(band.cameraId).append(") • ")
                    .append(band.formatFocal35Label())
                    .append(" (").append(band.formatPhysicalFocalLabel()).append(", ").append(cropStr).append(") • ")
                    .append(band.formatApertureLabel())
                val tags = buildList {
                    if (band.isVariableAperture) add(getString(R.string.ext_hw_tag_var_ap))
                    if (band.isContinuousZoom) add(getString(R.string.ext_hw_tag_cont_zoom))
                }
                if (tags.isNotEmpty()) {
                    append(" [").append(tags.joinToString(" / ")).append("]")
                }
            }
            if (profile.frontCameraIds.isNotEmpty()) {
                append('\n')
                append(getString(R.string.ext_hw_front_line, profile.frontCameraIds.joinToString(", ")))
            }
        }
        tvExtHwSummary.text = summary
    }

    private fun wmFocalModeLabel(mode: WatermarkFocalMode): String = when (mode) {
        WatermarkFocalMode.PHYSICAL -> getString(R.string.ext_wm_focal_physical)
        WatermarkFocalMode.EQUIVALENT_35MM -> getString(R.string.ext_wm_focal_eq35)
    }

    private fun updateWmFocalModeUi() {
        tvExtWmFocalModeValue.text = "${wmFocalModeLabel(selectedWmFocalMode)} ▾"
    }

    private fun showWmFocalModePicker() {
        val modes = WatermarkFocalMode.entries
        val labels = modes.map { wmFocalModeLabel(it) }.toTypedArray()
        val curIdx = modes.indexOf(selectedWmFocalMode).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ext_wm_focal_mode_label)
            .setSingleChoiceItems(labels, curIdx) { dlg, which ->
                selectedWmFocalMode = modes[which]
                updateWmFocalModeUi()
                updateExtendedTabPreviewsAndBadges()
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    // ==================== Collapsible Groups & Extended Tab Live Preview ====================

    private fun toggleCollapsibleGroup(groupIdx: Int) {
        if (groupIdx !in extGroupExpanded.indices) return
        extGroupExpanded[groupIdx] = !extGroupExpanded[groupIdx]
        applySingleCollapsibleState(groupIdx, animate = true)
        liquidGlassNavBar.post { liquidGlassNavBar.refreshBackdropBlur() }
    }

    private fun applyCollapsibleStates(animate: Boolean) {
        for (i in extGroupExpanded.indices) {
            applySingleCollapsibleState(i, animate)
        }
    }

    private fun applySingleCollapsibleState(groupIdx: Int, animate: Boolean) {
        val (body, chevron) = when (groupIdx) {
            0 -> bodyExtGroup1 to ivExtGroup1Chevron
            1 -> bodyExtGroup2 to ivExtGroup2Chevron
            2 -> bodyExtGroup3 to ivExtGroup3Chevron
            else -> bodyExtGroup4 to ivExtGroup4Chevron
        }
        val expanded = extGroupExpanded[groupIdx]
        body.visibility = if (expanded) View.VISIBLE else View.GONE
        val targetRot = if (expanded) 180f else 0f
        if (animate) {
            chevron.animate().rotation(targetRot).setDuration(180).start()
        } else {
            chevron.rotation = targetRot
        }
    }

    private fun styleMiniBadge(tv: TextView, active: Boolean) {
        if (active) {
            tv.setTextColor(palette.statusActiveFg)
            tv.background = stripeBadgeDrawable(
                palette.statusActiveBg,
                ColorUtils.setAlphaComponent(palette.statusActiveFg, 72)
            )
        } else {
            tv.setTextColor(palette.onSurfaceVariant)
            tv.background = stripeBadgeDrawable(palette.surfaceContainerHigh, palette.outlineVariant)
        }
    }

    private fun updateExtendedTabPreviewsAndBadges() {
        val make = etMake.text?.toString().orEmpty().trim()
        val model = etModel.text?.toString().orEmpty().trim()
        val manualLensMake = etExtLensMake.text?.toString().orEmpty().trim()
        val manualLensModel = etExtLensModel.text?.toString().orEmpty().trim()

        // Live Auto-Lens status preview in Group 1 (backed by unified OpticsResolver)
        val cfgSnapshot = buildConfigFromUi()
        val deviceSpoofOn = cfgSnapshot.deviceSpoofEnabled
        val body = if (deviceSpoofOn) LensCatalogRepository.resolveCameraBody(make, model) else null
        tvExtAutoLensPreview.text = when {
            manualLensMake.isNotEmpty() || manualLensModel.isNotEmpty() -> {
                getString(R.string.ext_auto_lens_status_manual)
            }
            !swExtAutoFlagshipLens.isChecked -> {
                getString(R.string.ext_auto_lens_status_off)
            }
            !deviceSpoofOn -> {
                getString(R.string.ext_auto_lens_status_device_off)
            }
            body == null -> {
                getString(R.string.ext_auto_lens_status_phone)
            }
            body.mount == CameraMount.FIXED_LENS && body.fixedLens != null -> {
                val forcedFocal35 = if (swCustomOptical.isChecked) {
                    etFocal35.text?.toString().orEmpty().trim().toIntOrNull()?.takeIf { it > 0 }
                } else null
                val forcedAp = if (swCustomOptical.isChecked) {
                    ExifAntiCheckEngine.parsePositiveAperture(etFNumber.text?.toString().orEmpty())
                } else null
                val fl = body.fixedLens
                val focalStr = if (fl.isPrime) {
                    FocalLengthCalculator.formatFocalMm(fl.minFocal)
                } else {
                    "${FocalLengthCalculator.formatFocalMm(fl.minFocal)}–${FocalLengthCalculator.formatFocalMm(fl.maxFocal)}"
                }
                val resolvedFixed = forcedFocal35?.let { f35 ->
                    OpticsResolver.resolve(
                        cfg = cfgSnapshot,
                        profile = scannedHardwareProfile,
                        isFrontCamera = false,
                        liveFocal35 = f35,
                        livePhysicalFocalMm = null,
                        liveFNumber = forcedAp ?: 1.7,
                        userForcedFocal35 = f35,
                        userForcedFNumber = forcedAp
                    )
                }
                val cropRatio = resolvedFixed?.digitalZoomRatio
                if (cropRatio != null && cropRatio > 1.01) {
                    getString(
                        R.string.ext_auto_lens_status_fixed_crop,
                        body.sensorFormat.displayLabel,
                        fl.lensModel,
                        focalStr,
                        ExifAntiCheckEngine.formatCleanDecimal(cropRatio)
                    )
                } else {
                    getString(
                        R.string.ext_auto_lens_status_fixed,
                        body.sensorFormat.displayLabel,
                        fl.lensModel,
                        focalStr
                    )
                }
            }
            else -> {
                val forcedFocal35 = if (swCustomOptical.isChecked) {
                    etFocal35.text?.toString().orEmpty().trim().toIntOrNull()?.takeIf { it > 0 }
                } else null
                val forcedAp = if (swCustomOptical.isChecked) {
                    ExifAntiCheckEngine.parsePositiveAperture(etFNumber.text?.toString().orEmpty())
                } else null

                if (forcedFocal35 != null) {
                    val sample = OpticsResolver.resolve(
                        cfg = cfgSnapshot,
                        profile = scannedHardwareProfile,
                        isFrontCamera = false,
                        liveFocal35 = forcedFocal35,
                        livePhysicalFocalMm = null,
                        liveFNumber = forcedAp ?: 1.7,
                        userForcedFocal35 = forcedFocal35,
                        userForcedFNumber = forcedAp
                    )
                    if (sample.matchedLens != null && sample.physicalFocalMm != null) {
                        getString(
                            R.string.ext_auto_lens_status_camera_forced,
                            body.mount.displayLabel,
                            body.sensorFormat.displayLabel,
                            forcedFocal35,
                            sample.matchedLens.lensModel,
                            FocalLengthCalculator.formatFocalMm(sample.physicalFocalMm),
                            sample.watermarkFocalMm ?: forcedFocal35
                        )
                    } else {
                        getString(R.string.ext_auto_lens_status_phone)
                    }
                } else {
                    val sample50 = OpticsResolver.resolve(
                        cfg = cfgSnapshot,
                        profile = scannedHardwareProfile,
                        isFrontCamera = false,
                        liveFocal35 = 50,
                        livePhysicalFocalMm = null,
                        liveFNumber = 1.7
                    )
                    getString(
                        R.string.ext_auto_lens_status_camera_auto,
                        body.mount.displayLabel,
                        body.sensorFormat.displayLabel,
                        sample50.matchedLens?.lensModel ?: "Flagship"
                    )
                }
            }
        }

        // Group 1 badge
        val g1CustomCount = listOf(
            etExtLensMake, etExtLensModel, etExtLensSpec,
            etExtLensSerial, etExtBodySerial, etExtSoftware
        ).count { !it.text.isNullOrBlank() }
        when {
            g1CustomCount > 0 -> {
                tvExtGroup1Badge.text = getString(R.string.ext_badge_custom_count, g1CustomCount)
                styleMiniBadge(tvExtGroup1Badge, active = true)
            }
            swExtAutoFlagshipLens.isChecked -> {
                tvExtGroup1Badge.text = getString(R.string.ext_badge_auto)
                styleMiniBadge(tvExtGroup1Badge, active = body != null)
            }
            else -> {
                tvExtGroup1Badge.text = getString(R.string.ext_badge_default)
                styleMiniBadge(tvExtGroup1Badge, active = false)
            }
        }

        // Group 2 badge
        val g2CustomCount = listOf(
            etExtArtist, etExtCopyright, etExtCameraOwner, etExtImageDesc, etExtUserComment
        ).count { !it.text.isNullOrBlank() }
        if (g2CustomCount > 0) {
            tvExtGroup2Badge.text = getString(R.string.ext_badge_custom_count, g2CustomCount)
            styleMiniBadge(tvExtGroup2Badge, active = true)
        } else {
            tvExtGroup2Badge.text = getString(R.string.ext_badge_default)
            styleMiniBadge(tvExtGroup2Badge, active = false)
        }

        // Group 3 badge (7 physical anti-check toggles)
        val g3ActiveCount = listOf(
            swExtSyncAperture, swExtSyncShutter, swExtSyncFocal,
            swExtSyncDigitalZoomReset, swExtSyncSensitivity,
            swExtSyncBrightness, swExtSyncDatetime
        ).count { it.isChecked }
        tvExtGroup3Badge.text = getString(R.string.ext_badge_sync_count, g3ActiveCount)
        styleMiniBadge(tvExtGroup3Badge, active = g3ActiveCount > 0)

        // Group 4 badge
        val g4TextCount = listOf(etExtMaxAperture, etExtExposureComp, etExtDigitalZoom)
            .count { !it.text.isNullOrBlank() }
        val g4DropdownCount = captureDropdownRows.values.count { it.selectedValue != SpoofConfig.OPT_KEEP }
        val g4Total = g4TextCount + g4DropdownCount
        if (g4Total > 0) {
            tvExtGroup4Badge.text = getString(R.string.ext_badge_custom_count, g4Total)
            styleMiniBadge(tvExtGroup4Badge, active = true)
        } else {
            tvExtGroup4Badge.text = getString(R.string.ext_badge_default)
            styleMiniBadge(tvExtGroup4Badge, active = false)
        }
    }

    private fun showResetTab3Dialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ext_reset_confirm_title)
            .setMessage(R.string.ext_reset_confirm_msg)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_reset) { _, _ ->
                applyTab3DefaultsToUi()
                Toast.makeText(this, R.string.ext_reset_done_toast, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun applyTab3DefaultsToUi() {
        isBindingUi = true
        val def = buildConfigFromUi().withTab3Defaults()
        bindTab3FieldsFromConfig(def)
        isBindingUi = false
        updateWmFocalModeUi()
        updateExtendedTabPreviewsAndBadges()
        updateHomeSummary()
    }

    // ==================== GPS Quick Helpers ====================

    private fun showSampleGpsPlacePicker() {
        val isEn = (CamExifApp.getUiPrefs(this).getString(CamExifApp.KEY_LANGUAGE, CamExifApp.LANG_VI)
            ?: CamExifApp.LANG_VI).equals(CamExifApp.LANG_EN, ignoreCase = true)
        val labels = sampleGpsPlaces.map { p ->
            val title = if (isEn) p.nameEn else p.nameVi
            "$title (${p.lat}, ${p.lng})"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gps_quick_place_dialog_title)
            .setItems(labels) { _, which ->
                val place = sampleGpsPlaces[which]
                isSplittingLatLng = true
                etGpsLatitude.setText(place.lat)
                etGpsLongitude.setText(place.lng)
                etGpsAltitude.setText(place.alt)
                isSplittingLatLng = false
                updateHomeSummary()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun pasteGpsFromClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
        val pair = SpoofConfig.parseLatLngPair(clipText)
        if (pair != null) {
            isSplittingLatLng = true
            etGpsLatitude.setText(pair.first)
            etGpsLongitude.setText(pair.second)
            isSplittingLatLng = false
            updateHomeSummary()
            Toast.makeText(
                this,
                getString(R.string.gps_paste_success_toast, pair.first, pair.second),
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, R.string.gps_paste_invalid_toast, Toast.LENGTH_SHORT).show()
        }
    }

    private fun gpsMethodDisplayLabel(method: String): String = when (method) {
        "network" -> "network"
        "gps" -> "gps"
        "fused" -> "fused"
        else -> getString(R.string.tag_mode_keep)
    }

    private fun updateGpsMethodUi() {
        tvGpsMethodValue.text = "${gpsMethodDisplayLabel(selectedGpsProcessingMethod)} ▾"
        tvGpsMethodValue.setTextColor(
            if (selectedGpsProcessingMethod == SpoofConfig.OPT_KEEP) palette.onSurfaceVariant else palette.primary
        )
    }

    private fun showGpsProcessingMethodPicker() {
        val values = arrayOf(SpoofConfig.OPT_KEEP, "network", "gps", "fused")
        val labels = values.map { gpsMethodDisplayLabel(it) }.toTypedArray()
        val curIdx = values.indexOf(selectedGpsProcessingMethod).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gps_method_label)
            .setSingleChoiceItems(labels, curIdx) { dlg, which ->
                selectedGpsProcessingMethod = values[which]
                updateGpsMethodUi()
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    // ==================== Integrity & External Links ====================

    private fun updateIntegrityBadgeStyle(p: ThemePalette) {
        when (integrityReport.status) {
            IntegrityStatus.OFFICIAL -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_official)
                tvAboutIntegrityBadge.setTextColor(p.statusActiveFg)
                tvAboutIntegrityBadge.background = stripeBadgeDrawable(
                    p.statusActiveBg,
                    ColorUtils.setAlphaComponent(p.statusActiveFg, 76)
                )
            }
            IntegrityStatus.SELF_BUILT_OR_DEBUG -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_self_built)
                tvAboutIntegrityBadge.setTextColor(p.onSurfaceVariant)
                tvAboutIntegrityBadge.background = stripeBadgeDrawable(
                    p.surfaceContainerHigh,
                    p.outlineVariant
                )
            }
            IntegrityStatus.TAMPERED_PACKAGE,
            IntegrityStatus.UNOFFICIAL_SIGNATURE -> {
                tvAboutIntegrityBadge.text = getString(R.string.integrity_badge_unofficial)
                tvAboutIntegrityBadge.setTextColor(p.statusInactiveFg)
                tvAboutIntegrityBadge.background = stripeBadgeDrawable(
                    p.statusInactiveBg,
                    ColorUtils.setAlphaComponent(p.statusInactiveFg, 84)
                )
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
        val orientation = contentResolver.openInputStream(uri)?.use { stream ->
            runCatching {
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL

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

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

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
                    (application as? CamExifApp)?.syncLanguageToConfigPrefs(chosen)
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
                btnRecordLogs.iconTint = ColorStateList.valueOf(palette.primary)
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
            radius = dp(10).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            strokeColor = palette.outlineVariant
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
            tvLsposedStatus.background = stripeBadgeDrawable(
                palette.statusActiveBg,
                ColorUtils.setAlphaComponent(palette.statusActiveFg, 72)
            )
        } else {
            tvLsposedStatus.text = getString(R.string.home_lsposed_inactive)
            tvLsposedStatus.setTextColor(palette.statusInactiveFg)
            tvLsposedStatus.background = stripeBadgeDrawable(
                palette.statusInactiveBg,
                ColorUtils.setAlphaComponent(palette.statusInactiveFg, 80)
            )
        }

        when {
            !rootChecked -> {
                tvRootStatus.text = getString(R.string.home_root_checking)
                tvRootStatus.setTextColor(palette.onSurfaceVariant)
                tvRootStatus.background = stripeBadgeDrawable(palette.surfaceContainerHigh, palette.outlineVariant)
            }
            hasRoot -> {
                tvRootStatus.text = getString(R.string.home_root_granted)
                tvRootStatus.setTextColor(palette.statusActiveFg)
                tvRootStatus.background = stripeBadgeDrawable(
                    palette.statusActiveBg,
                    ColorUtils.setAlphaComponent(palette.statusActiveFg, 72)
                )
            }
            else -> {
                tvRootStatus.text = getString(R.string.home_root_denied)
                tvRootStatus.setTextColor(palette.statusInactiveFg)
                tvRootStatus.background = stripeBadgeDrawable(
                    palette.statusInactiveBg,
                    ColorUtils.setAlphaComponent(palette.statusInactiveFg, 80)
                )
            }
        }
    }

    // ==================== Config Load / Save / Camera Restart ====================

    private fun bindTab3FieldsFromConfig(cfg: SpoofConfig) {
        swExtAutoFlagshipLens.isChecked = cfg.extAutoFlagshipLens
        swExtApplyFrontCamera.isChecked = cfg.extApplyFrontCamera
        selectedWmFocalMode = cfg.resolvedWatermarkFocalMode()
        etExtLensMake.setText(cfg.extLensMake)
        etExtLensModel.setText(cfg.extLensModel)
        etExtLensSpec.setText(cfg.extLensSpec)
        etExtLensSerial.setText(cfg.extLensSerial)
        etExtBodySerial.setText(cfg.extBodySerial)
        etExtSoftware.setText(cfg.extSoftware)

        etExtArtist.setText(cfg.extArtist)
        etExtCopyright.setText(cfg.extCopyright)
        etExtCameraOwner.setText(cfg.extCameraOwner)
        etExtImageDesc.setText(cfg.extImageDescription)
        etExtUserComment.setText(cfg.extUserComment)

        swExtSyncAperture.isChecked = cfg.extSyncAperture
        swExtSyncShutter.isChecked = cfg.extSyncShutter
        swExtSyncFocal.isChecked = cfg.extSyncFocal
        swExtSyncDigitalZoomReset.isChecked = cfg.extSyncDigitalZoomReset
        swExtSyncSensitivity.isChecked = cfg.extSyncSensitivity
        swExtSyncBrightness.isChecked = cfg.extSyncBrightness
        swExtSyncDatetime.isChecked = cfg.extSyncDatetimeSubsec
        swStripXiaomi.isChecked = cfg.stripXiaomiTags

        etExtMaxAperture.setText(cfg.extMaxAperture)
        etExtExposureComp.setText(cfg.extExposureComp)
        etExtDigitalZoom.setText(cfg.extDigitalZoom)

        setCaptureDropdownValue(SpoofConfig.KEY_EXT_EXPOSURE_PROGRAM, cfg.extExposureProgram)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_EXPOSURE_MODE, cfg.extExposureMode)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_METERING_MODE, cfg.extMeteringMode)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_WHITE_BALANCE, cfg.extWhiteBalance)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_LIGHT_SOURCE, cfg.extLightSource)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_FLASH, cfg.extFlash)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_SCENE_CAPTURE_TYPE, cfg.extSceneCaptureType)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_CONTRAST, cfg.extContrast)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_SATURATION, cfg.extSaturation)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_SHARPNESS, cfg.extSharpness)
        setCaptureDropdownValue(SpoofConfig.KEY_EXT_COLOR_SPACE, cfg.extColorSpace)
    }

    private fun loadConfigIntoUi() {
        isBindingUi = true
        val prefs = (application as CamExifApp).getActivePrefs()
        val cfg = SpoofConfig.fromPrefs(prefs)
        swEnabled.isChecked = cfg.enabled
        swDeviceSpoof.isChecked = cfg.deviceSpoofEnabled
        layoutDeviceSpoofFields.visibility = if (cfg.deviceSpoofEnabled) View.VISIBLE else View.GONE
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

        // Tab 2 GPS Cluster
        swStripGps.isChecked = cfg.stripGps
        selectedWmLocMode = cfg.resolvedWatermarkLocationMode()
        selectedWmLocDetail = cfg.resolvedWatermarkLocationDetail()
        if (selectedWmLocDetail == WatermarkLocationDetail.SHORT) {
            chipWmLocationShort.isChecked = true
        } else {
            chipWmLocationFull.isChecked = true
        }
        etCustomLocation.setText(cfg.customLocationText)
        swGpsSpoofEnabled.isChecked = cfg.gpsSpoofEnabled
        etGpsLatitude.setText(cfg.gpsLatitude)
        etGpsLongitude.setText(cfg.gpsLongitude)
        etGpsAltitude.setText(cfg.gpsAltitude)
        selectedGpsProcessingMethod = cfg.gpsProcessingMethod
        swGpsSyncUtc.isChecked = cfg.gpsSyncUtcTime
        swGpsZeroSpeed.isChecked = cfg.gpsZeroSpeed
        swUnlockMediaEditorWm.isChecked = cfg.unlockMediaEditorWatermarks

        // Tab 3 Extended
        bindTab3FieldsFromConfig(cfg)

        isBindingUi = false

        updateFocalModeUi()
        updateFocalPreview()
        updateWatermarkPreview()
        updateWatermarkLocationUi()
        updateGpsMethodUi()
        updateWmFocalModeUi()
        applyCollapsibleStates(animate = false)
        updateExtendedTabPreviewsAndBadges()
        updateHomeSummary()
    }

    private fun buildConfigFromUi(): SpoofConfig {
        return SpoofConfig(
            enabled = swEnabled.isChecked,
            deviceSpoofEnabled = swDeviceSpoof.isChecked,
            make = etMake.text?.toString().orEmpty().trim(),
            model = etModel.text?.toString().orEmpty().trim(),
            customWatermarkText = etCustomWm.text?.toString().orEmpty().trim(),
            stripXiaomiTags = swStripXiaomi.isChecked,

            // Tab 2 GPS
            stripGps = swStripGps.isChecked,
            watermarkLocationMode = selectedWmLocMode.key,
            watermarkLocationDetail = if (chipWmLocationShort.isChecked) {
                WatermarkLocationDetail.SHORT.key
            } else {
                WatermarkLocationDetail.FULL.key
            },
            customLocationText = etCustomLocation.text?.toString().orEmpty().trim(),
            gpsSpoofEnabled = swGpsSpoofEnabled.isChecked,
            gpsLatitude = etGpsLatitude.text?.toString().orEmpty().trim(),
            gpsLongitude = etGpsLongitude.text?.toString().orEmpty().trim(),
            gpsAltitude = etGpsAltitude.text?.toString().orEmpty().trim(),
            gpsProcessingMethod = selectedGpsProcessingMethod,
            gpsSyncUtcTime = swGpsSyncUtc.isChecked,
            gpsZeroSpeed = swGpsZeroSpeed.isChecked,

            // Tab 2 Optical & Gallery Editor Watermark Unlock
            customOpticalEnabled = swCustomOptical.isChecked,
            hideWatermarkExif = switchHideWtmExif.isChecked,
            unlockMediaEditorWatermarks = swUnlockMediaEditorWm.isChecked,
            appLanguage = CamExifApp.getUiPrefs(this)
                .getString(CamExifApp.KEY_LANGUAGE, CamExifApp.LANG_VI)
                .orEmpty()
                .ifBlank { CamExifApp.LANG_VI },
            focalLength35mm = etFocal35.text?.toString().orEmpty().trim(),
            focalCalcMode = selectedFocalCalcMode,
            fNumber = etFNumber.text?.toString().orEmpty().trim(),
            exposureTime = etExposure.text?.toString().orEmpty().trim(),
            iso = run {
                val rawIso = etIso.text?.toString().orEmpty().trim()
                SpoofConfig.parseClampedIso(rawIso)?.toString() ?: rawIso
            },

            // Tab 3 Group 1: Lens & Body
            extAutoFlagshipLens = swExtAutoFlagshipLens.isChecked,
            extApplyFrontCamera = swExtApplyFrontCamera.isChecked,
            extWatermarkFocalMode = selectedWmFocalMode.key,
            extLensMake = etExtLensMake.text?.toString().orEmpty().trim(),
            extLensModel = etExtLensModel.text?.toString().orEmpty().trim(),
            extLensSpec = etExtLensSpec.text?.toString().orEmpty().trim(),
            extLensSerial = etExtLensSerial.text?.toString().orEmpty().trim(),
            extBodySerial = etExtBodySerial.text?.toString().orEmpty().trim(),
            extSoftware = etExtSoftware.text?.toString().orEmpty().trim(),

            // Tab 3 Group 2: Author & Copyright
            extArtist = etExtArtist.text?.toString().orEmpty().trim(),
            extCopyright = etExtCopyright.text?.toString().orEmpty().trim(),
            extCameraOwner = etExtCameraOwner.text?.toString().orEmpty().trim(),
            extImageDescription = etExtImageDesc.text?.toString().orEmpty().trim(),
            extUserComment = etExtUserComment.text?.toString().orEmpty().trim(),

            // Tab 3 Group 3: Auto-Sync Anti-Check
            extSyncAperture = swExtSyncAperture.isChecked,
            extSyncShutter = swExtSyncShutter.isChecked,
            extSyncFocal = swExtSyncFocal.isChecked,
            extSyncDigitalZoomReset = swExtSyncDigitalZoomReset.isChecked,
            extSyncSensitivity = swExtSyncSensitivity.isChecked,
            extSyncBrightness = swExtSyncBrightness.isChecked,
            extSyncDatetimeSubsec = swExtSyncDatetime.isChecked,

            // Tab 3 Group 4: Secondary Capture & Lighting
            extMaxAperture = etExtMaxAperture.text?.toString().orEmpty().trim(),
            extExposureProgram = readCaptureDropdownValue(SpoofConfig.KEY_EXT_EXPOSURE_PROGRAM),
            extExposureMode = readCaptureDropdownValue(SpoofConfig.KEY_EXT_EXPOSURE_MODE),
            extMeteringMode = readCaptureDropdownValue(SpoofConfig.KEY_EXT_METERING_MODE),
            extExposureComp = etExtExposureComp.text?.toString().orEmpty().trim(),
            extWhiteBalance = readCaptureDropdownValue(SpoofConfig.KEY_EXT_WHITE_BALANCE),
            extLightSource = readCaptureDropdownValue(SpoofConfig.KEY_EXT_LIGHT_SOURCE),
            extFlash = readCaptureDropdownValue(SpoofConfig.KEY_EXT_FLASH),
            extSceneCaptureType = readCaptureDropdownValue(SpoofConfig.KEY_EXT_SCENE_CAPTURE_TYPE),
            extContrast = readCaptureDropdownValue(SpoofConfig.KEY_EXT_CONTRAST),
            extSaturation = readCaptureDropdownValue(SpoofConfig.KEY_EXT_SATURATION),
            extSharpness = readCaptureDropdownValue(SpoofConfig.KEY_EXT_SHARPNESS),
            extDigitalZoom = etExtDigitalZoom.text?.toString().orEmpty().trim(),
            extColorSpace = readCaptureDropdownValue(SpoofConfig.KEY_EXT_COLOR_SPACE)
        )
    }

    private fun persistConfig(cfg: SpoofConfig) {
        val stamped = if (cfg.configUpdatedAt > 0L) {
            cfg
        } else {
            cfg.copy(configUpdatedAt = System.currentTimeMillis())
        }
        val local = createDeviceProtectedStorageContext().getSharedPreferences(CamExifApp.PREF_NAME, MODE_PRIVATE)
        stamped.saveTo(local)
        CamExifApp.xposedService?.let { svc ->
            runCatching { stamped.saveTo(svc.getRemotePreferences(CamExifApp.PREF_NAME)) }
        }
    }

    private fun saveConfigFromUiAndRestartCamera() {
        val now = System.currentTimeMillis()
        val cfg = buildConfigFromUi().copy(
            locationCacheEpoch = now,
            configUpdatedAt = now
        )
        val currentIsoText = etIso.text?.toString().orEmpty().trim()
        if (cfg.iso != currentIsoText) {
            etIso.setText(cfg.iso)
        }
        persistConfig(cfg)
        updateExtendedTabPreviewsAndBadges()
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
                "am force-stop com.miui.mediaeditor 2>/dev/null || true; " +
                "rm -f /data/user/0/com.android.camera/files/watermarks/*/*/mivi_*.json " +
                "/data/user/0/com.android.camera/files/video_watermarks/*/*/mivi_*.json " +
                "/data/user/0/com.android.camera/cache/cam_exif_trace.log " +
                "/data/user/0/com.android.camera/cache/camexif_location_cache.json " +
                "/data/user/0/com.android.camera/cache/camexif_location_cache.json.tmp " +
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

    private fun applyHomeSummaryAppearance(cfg: SpoofConfig, isDedicatedCamera: Boolean) {
        val customBgGlass = hasActiveCustomBackground() && isLiquidGlassEnabled()
        val subCardAlpha = if (customBgGlass) {
            val cardAlphaPct = (24f + (getGlassOpacity() - 10f) * 70f / 85f).coerceIn(24f, 94f)
            val cardAlpha = (cardAlphaPct / 100f * 255f).toInt().coerceIn(56, 242)
            (cardAlpha * 0.92f).toInt().coerceIn(52, 238)
        } else {
            255
        }

        // Stripe 60-30-10 summary sub-card: clean 30% neutral slate surface + hairline border,
        // with a focused 10% brand accent icon & deep ink typography (no huge red/pink block)
        val neutralSubBg = if (customBgGlass) {
            ColorUtils.setAlphaComponent(palette.surfaceContainerHigh, subCardAlpha)
        } else {
            palette.surfaceContainerHigh
        }
        cardHomeSummary.setCardBackgroundColor(neutralSubBg)
        cardHomeSummary.strokeWidth = dp(1)

        if (cfg.enabled && cfg.deviceSpoofEnabled) {
            cardHomeSummary.strokeColor = ColorUtils.blendARGB(palette.outlineVariant, palette.primary, 0.32f)
            ivHomeDeviceIcon.visibility = View.VISIBLE
            ivHomeDeviceIcon.setImageResource(
                if (isDedicatedCamera) R.drawable.ic_photo_camera else R.drawable.ic_smartphone
            )
            ivHomeDeviceIcon.imageTintList = ColorStateList.valueOf(palette.primary)
            tvHomeSummaryLine1.setTextColor(palette.onSurface)
            tvHomeSummaryLine1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            tvHomeSummaryLine1.letterSpacing = -0.005f
            tvHomeSummaryBrand.setTextColor(palette.onSurfaceVariant)
            tvHomeSummaryModel.setTextColor(palette.onSurfaceVariant)
            tvHomeSummaryBrand.visibility = View.VISIBLE
            tvHomeSummaryModel.visibility = View.VISIBLE
        } else if (cfg.enabled) {
            cardHomeSummary.strokeColor = palette.outlineVariant
            ivHomeDeviceIcon.visibility = View.GONE
            tvHomeSummaryLine1.setTextColor(palette.onSurface)
            tvHomeSummaryLine1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            tvHomeSummaryLine1.letterSpacing = 0f
            tvHomeSummaryBrand.visibility = View.GONE
            tvHomeSummaryModel.visibility = View.GONE
        } else {
            cardHomeSummary.strokeColor = palette.outlineVariant
            ivHomeDeviceIcon.visibility = View.GONE
            tvHomeSummaryLine1.setTextColor(palette.onSurfaceVariant)
            tvHomeSummaryLine1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            tvHomeSummaryLine1.letterSpacing = 0f
            tvHomeSummaryBrand.visibility = View.GONE
            tvHomeSummaryModel.visibility = View.GONE
        }
    }

    private fun updateHomeSummary() {
        val cfg = buildConfigFromUi()
        val wmName = cfg.resolveWatermarkDeviceName().ifEmpty {
            cfg.model.ifEmpty { getString(R.string.home_optical_badge_off) }
        }
        val brandText = cfg.make.trim().ifEmpty { "—" }
        val modelText = cfg.model.trim().ifEmpty { "—" }
        val cameraBody = if (cfg.deviceSpoofEnabled) {
            LensCatalogRepository.resolveCameraBody(cfg.make, cfg.model)
        } else {
            null
        }

        val activeBadgeStroke = ColorUtils.setAlphaComponent(palette.statusActiveFg, 72)
        val inactiveBadgeStroke = ColorUtils.setAlphaComponent(palette.statusInactiveFg, 80)

        // 1. Fake Spoof Device (Phông bạt) card
        if (cfg.enabled) {
            tvHomeMasterBadge.text = getString(R.string.home_status_badge_on)
            tvHomeMasterBadge.setTextColor(palette.statusActiveFg)
            tvHomeMasterBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)
            if (cfg.deviceSpoofEnabled) {
                tvHomeSummaryLine1.text = getString(R.string.home_summary_active, wmName)
                tvHomeSummaryBrand.text = getString(R.string.home_summary_brand_fmt, brandText)
                tvHomeSummaryModel.text = getString(R.string.home_summary_model_fmt, modelText)
            } else {
                tvHomeSummaryLine1.text = getString(R.string.home_summary_active_device_off)
            }
        } else {
            tvHomeMasterBadge.text = getString(R.string.home_status_badge_off)
            tvHomeMasterBadge.setTextColor(palette.statusInactiveFg)
            tvHomeMasterBadge.background = stripeBadgeDrawable(palette.statusInactiveBg, inactiveBadgeStroke)
            tvHomeSummaryLine1.text = getString(R.string.home_summary_inactive)
        }
        applyHomeSummaryAppearance(cfg, cameraBody != null)

        // 2. Optical & Auto-Lens Status card
        val autoLensActive = cfg.extAutoFlagshipLens &&
            cfg.extLensMake.isBlank() &&
            cfg.extLensModel.isBlank() &&
            cameraBody != null

        if (cfg.customOpticalEnabled) {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_on)
            tvHomeOpticalBadge.setTextColor(palette.statusActiveFg)
            tvHomeOpticalBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)

            val parts = buildList {
                cfg.focalLength35mm.takeIf { it.isNotEmpty() }?.let { add("${it}mm") }
                cfg.fNumber.takeIf { it.isNotEmpty() }?.let { add("f/$it") }
                cfg.exposureTime.takeIf { it.isNotEmpty() }?.let { add(it) }
                cfg.iso.takeIf { it.isNotEmpty() }?.let { add("ISO $it") }
                if (autoLensActive && cameraBody != null) {
                    add(cameraBody.mount.displayLabel)
                }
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
        } else if (autoLensActive && cameraBody != null) {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_auto_lens)
            tvHomeOpticalBadge.setTextColor(palette.statusActiveFg)
            tvHomeOpticalBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)
            val mountName = if (cameraBody.mount == CameraMount.FIXED_LENS) {
                cameraBody.fixedLens?.lensModel ?: cameraBody.mount.displayLabel
            } else {
                cameraBody.mount.displayLabel
            }
            val baseDetail = getString(
                R.string.home_optical_detail_auto_lens,
                mountName,
                cameraBody.sensorFormat.displayLabel
            )
            tvHomeOpticalDetail.text = if (cfg.hideWatermarkExif) {
                "$baseDetail  •  ${getString(R.string.home_optical_wtm_hidden_suffix)}"
            } else {
                baseDetail
            }
        } else if (cfg.hideWatermarkExif) {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_wtm_hidden)
            tvHomeOpticalBadge.setTextColor(palette.statusActiveFg)
            tvHomeOpticalBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)
            tvHomeOpticalDetail.text = getString(R.string.home_optical_detail_wtm_hidden)
        } else {
            tvHomeOpticalBadge.text = getString(R.string.home_optical_badge_off)
            tvHomeOpticalBadge.setTextColor(palette.onSurfaceVariant)
            tvHomeOpticalBadge.background = stripeBadgeDrawable(palette.surfaceContainerHigh, palette.outlineVariant)
            tvHomeOpticalDetail.text = getString(R.string.home_optical_detail_off)
        }

        // 3. Separate GPS Status card
        when {
            cfg.stripGps -> {
                tvHomeGpsBadge.text = getString(R.string.home_gps_badge_strip)
                tvHomeGpsBadge.setTextColor(palette.statusActiveFg)
                tvHomeGpsBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)
                tvHomeGpsDetail.text = getString(R.string.home_gps_detail_strip)
            }
            cfg.gpsSpoofEnabled && cfg.hasValidSpoofGps() -> {
                tvHomeGpsBadge.text = getString(R.string.home_gps_badge_spoof)
                tvHomeGpsBadge.setTextColor(palette.statusActiveFg)
                tvHomeGpsBadge.background = stripeBadgeDrawable(palette.statusActiveBg, activeBadgeStroke)
                tvHomeGpsDetail.text = getString(
                    R.string.home_gps_detail_spoof_mode,
                    wmLocationModeLabel(cfg.resolvedWatermarkLocationMode())
                )
            }
            cfg.gpsSpoofEnabled -> {
                tvHomeGpsBadge.text = getString(R.string.home_gps_badge_spoof)
                tvHomeGpsBadge.setTextColor(palette.onSurfaceVariant)
                tvHomeGpsBadge.background = stripeBadgeDrawable(palette.secondaryContainer, palette.outlineVariant)
                tvHomeGpsDetail.text = getString(R.string.home_gps_detail_spoof_pending)
            }
            else -> {
                tvHomeGpsBadge.text = getString(R.string.home_gps_badge_keep)
                tvHomeGpsBadge.setTextColor(palette.onSurfaceVariant)
                tvHomeGpsBadge.background = stripeBadgeDrawable(palette.secondaryContainer, palette.outlineVariant)
                tvHomeGpsDetail.text = getString(
                    R.string.home_gps_detail_keep_mode,
                    wmLocationModeLabel(cfg.resolvedWatermarkLocationMode())
                )
            }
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
        val strip = swStripGps.isChecked
        layoutWatermarkLocation.visibility = if (strip) View.GONE else View.VISIBLE
        tvWmLocationModeValue.text = "${wmLocationModeLabel(selectedWmLocMode)} ▾"
        val isAuto = selectedWmLocMode == WatermarkLocationMode.AUTO_VI ||
            selectedWmLocMode == WatermarkLocationMode.AUTO_EN
        layoutWmLocationDetail.visibility = if (isAuto) View.VISIBLE else View.GONE
        tilCustomLocation.visibility = if (selectedWmLocMode == WatermarkLocationMode.CUSTOM) {
            View.VISIBLE
        } else {
            View.GONE
        }
        layoutGpsSpoofFields.visibility = if (!strip && swGpsSpoofEnabled.isChecked) {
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
        FocalCalcMode.APSC_16 -> getString(R.string.focal_mode_apsc_16)
        FocalCalcMode.MFT -> getString(R.string.focal_mode_mft)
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
        val physicalMm = FocalLengthCalculator.computePhysicalFocalMm(
            focal35mm = f35,
            mode = selectedFocalCalcMode,
            profile = scannedHardwareProfile
        )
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
                isBindingUi = true
                etMake.setText(chosen.make)
                etModel.setText(chosen.model)
                etCustomWm.setText(chosen.watermarkText)
                isBindingUi = false
                updateWatermarkPreview()
                updateExtendedTabPreviewsAndBadges()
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
