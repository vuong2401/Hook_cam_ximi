package io.github.camexifspoofer.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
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
import io.github.libxposed.service.XposedService

class MainActivity : AppCompatActivity() {

    companion object {
        private const val KEY_SELECTED_TAB = "selected_tab"
        private const val TAB_HOME = 0
        private const val TAB_SPOOF = 1
        private const val TAB_PRIVACY = 2
        private const val TAB_SETTINGS = 3
    }

    // Top chrome & tabs
    private lateinit var rootCoordinator: View
    private lateinit var appBar: AppBarLayout
    private lateinit var tvAppBarTitle: TextView
    private lateinit var tvAppBarBadge: TextView
    private lateinit var fabSave: ExtendedFloatingActionButton
    private lateinit var navBarContainer: MaterialCardView
    private lateinit var navTopDivider: View
    private lateinit var navInnerRow: LinearLayout

    private lateinit var tabPages: List<NestedScrollView>
    private lateinit var navItems: List<NavTabView>

    // Tab 1: Home
    private lateinit var cardMaster: MaterialCardView
    private lateinit var swEnabled: MaterialSwitch
    private lateinit var tvMasterSubtitle: TextView
    private lateinit var cardHomeSummary: MaterialCardView
    private lateinit var tvHomeSummaryLine1: TextView
    private lateinit var tvHomeSummaryLine2: TextView
    private lateinit var tvHomeSummaryLine3: TextView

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
    private lateinit var swStripXiaomi: MaterialSwitch
    private lateinit var tvStripXiaomiSubtitle: TextView

    // Tab 4: Settings
    private lateinit var cardSettingsAppearance: MaterialCardView
    private lateinit var rowSettingLanguage: View
    private lateinit var tvSettingLanguageValue: TextView
    private lateinit var rowSettingTheme: View
    private lateinit var tvSettingThemeValue: TextView
    private lateinit var swFloatingNav: MaterialSwitch
    private lateinit var tvFloatingNavSubtitle: TextView

    private lateinit var cardSettingsColorEngine: MaterialCardView
    private lateinit var swDynamicColor: MaterialSwitch
    private lateinit var tvDynamicColorSubtitle: TextView
    private lateinit var rowSettingColorSpec: View
    private lateinit var tvSettingColorSpecValue: TextView
    private lateinit var rowSettingPaletteStyle: View
    private lateinit var tvSettingPaletteStyleValue: TextView

    private lateinit var cardSettingsDiagnostics: MaterialCardView
    private lateinit var btnCaptureLogs: MaterialButton
    private lateinit var btnClearDexCache: MaterialButton

    private lateinit var palette: ThemePalette
    private var currentTab: Int = TAB_HOME
    private var lastSysBarBottom: Int = 0
    private var lastImeBottom: Int = 0
    private var isBindingUi: Boolean = false
    private var loadedFromRemoteOnce: Boolean = false
    private var pendingExportLogText: String? = null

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

    private data class NavTabView(
        val index: Int,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView,
        val titleRes: Int
    )

    private data class ExtendedRow(
        val key: String,
        val label: TextView,
        val spinner: Spinner,
        val til: TextInputLayout,
        val editText: TextInputEditText
    )

    private val extendedRows = mutableMapOf<String, ExtendedRow>()

    private val createLogDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val content = pendingExportLogText ?: return@registerForActivityResult
        if (uri != null) {
            val ok = LogExporter.writeToUri(this, uri, content)
            Toast.makeText(
                this,
                if (ok) R.string.log_saved_toast else R.string.log_save_failed_toast,
                Toast.LENGTH_SHORT
            ).show()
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
        setContentView(R.layout.activity_main)

        currentTab = savedInstanceState?.getInt(KEY_SELECTED_TAB, TAB_HOME) ?: TAB_HOME

        bindViews()
        buildExtendedRows()
        populateDeviceInfoCard()
        bindSettingsValues()
        applyEdgeToEdgeInsets()
        setupListeners()
        applyThemePalette(palette)
        selectTab(currentTab, animate = false)
        applyBottomBarStyle()

        if (savedInstanceState == null) {
            loadConfigIntoUi()
            loadedFromRemoteOnce = CamExifApp.xposedService != null
        } else {
            loadConfigIntoUi()
            restoreTransientState(savedInstanceState)
        }

        CamExifApp.addServiceListener(serviceListener)

        if (savedInstanceState == null) {
            showPreflightCheckDialog(autoDismissWhenAllOk = true)
        } else {
            runEnvironmentCheck()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SELECTED_TAB, currentTab)
        outState.putString("state_focal_mode", selectedFocalCalcMode.key)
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
        updateHomeSummary()
    }

    private fun restoreTransientState(savedInstanceState: Bundle) {
        isBindingUi = true
        savedInstanceState.getString("state_focal_mode")?.let {
            selectedFocalCalcMode = FocalCalcMode.fromKey(it)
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
        updateHomeSummary()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        preflightDialog?.dismiss()
        preflightDialog = null
        CamExifApp.removeServiceListener(serviceListener)
        super.onDestroy()
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        appBar = findViewById(R.id.appBar)
        tvAppBarTitle = findViewById(R.id.tvAppBarTitle)
        tvAppBarBadge = findViewById(R.id.tvAppBarBadge)
        fabSave = findViewById(R.id.fabSave)
        navBarContainer = findViewById(R.id.navBarContainer)
        navTopDivider = findViewById(R.id.navTopDivider)
        navInnerRow = findViewById(R.id.navInnerRow)

        tabPages = listOf(
            findViewById(R.id.tabHome),
            findViewById(R.id.tabSpoof),
            findViewById(R.id.tabPrivacy),
            findViewById(R.id.tabSettings)
        )
        navItems = listOf(
            NavTabView(TAB_HOME, findViewById(R.id.navItemHome), findViewById(R.id.navIconHome), findViewById(R.id.navLabelHome), R.string.nav_home),
            NavTabView(TAB_SPOOF, findViewById(R.id.navItemSpoof), findViewById(R.id.navIconSpoof), findViewById(R.id.navLabelSpoof), R.string.nav_spoof),
            NavTabView(TAB_PRIVACY, findViewById(R.id.navItemPrivacy), findViewById(R.id.navIconPrivacy), findViewById(R.id.navLabelPrivacy), R.string.nav_privacy),
            NavTabView(TAB_SETTINGS, findViewById(R.id.navItemSettings), findViewById(R.id.navIconSettings), findViewById(R.id.navLabelSettings), R.string.nav_settings)
        )

        // Tab 1: Home
        cardMaster = findViewById(R.id.cardMaster)
        swEnabled = findViewById(R.id.swEnabled)
        tvMasterSubtitle = findViewById(R.id.tvMasterSubtitle)
        cardHomeSummary = findViewById(R.id.cardHomeSummary)
        tvHomeSummaryLine1 = findViewById(R.id.tvHomeSummaryLine1)
        tvHomeSummaryLine2 = findViewById(R.id.tvHomeSummaryLine2)
        tvHomeSummaryLine3 = findViewById(R.id.tvHomeSummaryLine3)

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

        cardSettingsColorEngine = findViewById(R.id.cardSettingsColorEngine)
        swDynamicColor = findViewById(R.id.swDynamicColor)
        tvDynamicColorSubtitle = findViewById(R.id.tvDynamicColorSubtitle)
        rowSettingColorSpec = findViewById(R.id.rowSettingColorSpec)
        tvSettingColorSpecValue = findViewById(R.id.tvSettingColorSpecValue)
        rowSettingPaletteStyle = findViewById(R.id.rowSettingPaletteStyle)
        tvSettingPaletteStyleValue = findViewById(R.id.tvSettingPaletteStyleValue)

        cardSettingsDiagnostics = findViewById(R.id.cardSettingsDiagnostics)
        btnCaptureLogs = findViewById(R.id.btnCaptureLogs)
        btnClearDexCache = findViewById(R.id.btnClearDexCache)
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

    private fun applyEdgeToEdgeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootCoordinator) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            lastSysBarBottom = sysBars.bottom
            lastImeBottom = ime.bottom

            appBar.setPadding(0, sysBars.top, 0, 0)
            applyBottomBarStyle()
            insets
        }
    }

    private fun isFloatingNavEnabled(): Boolean {
        return CamExifApp.getUiPrefs(this).getBoolean(CamExifApp.KEY_FLOATING_NAV, true)
    }

    private fun applyBottomBarStyle() {
        val floating = isFloatingNavEnabled()
        val navLp = navBarContainer.layoutParams as? ViewGroup.MarginLayoutParams
        val imeOpen = lastImeBottom > lastSysBarBottom

        if (floating) {
            navBarContainer.radius = dp(999).toFloat()
            navBarContainer.cardElevation = dp(8).toFloat()
            navBarContainer.strokeWidth = dp(1)
            navBarContainer.strokeColor = palette.outlineVariant
            navBarContainer.setCardBackgroundColor(palette.surfaceContainerHigh)
            navTopDivider.visibility = View.GONE
            navInnerRow.setPadding(dp(6), dp(6), dp(6), dp(6))
            if (navLp != null) {
                navLp.marginStart = dp(16)
                navLp.marginEnd = dp(16)
                navLp.bottomMargin = dp(12) + lastSysBarBottom
                navBarContainer.layoutParams = navLp
            }
        } else {
            navBarContainer.radius = 0f
            navBarContainer.cardElevation = 0f
            navBarContainer.strokeWidth = 0
            navBarContainer.setCardBackgroundColor(palette.surfaceContainer)
            navTopDivider.visibility = View.VISIBLE
            navTopDivider.setBackgroundColor(palette.outlineVariant)
            navInnerRow.setPadding(dp(8), dp(8), dp(8), dp(8) + lastSysBarBottom)
            if (navLp != null) {
                navLp.marginStart = 0
                navLp.marginEnd = 0
                navLp.bottomMargin = 0
                navBarContainer.layoutParams = navLp
            }
        }

        // Hide bottom bar while soft keyboard is raised so editing inputs is unobstructed
        navBarContainer.visibility = if (imeOpen) View.GONE else View.VISIBLE

        navBarContainer.post {
            updateFabAndScrollOffsets()
        }
        updateFabAndScrollOffsets()
    }

    private fun updateFabAndScrollOffsets() {
        val floating = isFloatingNavEnabled()
        val imeOpen = lastImeBottom > lastSysBarBottom
        val measuredBarHeight = navBarContainer.height.takeIf { it > 0 }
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
        if (showFab) {
            fabSave.visibility = View.VISIBLE
        } else {
            fabSave.visibility = View.GONE
        }

        tvAppBarBadge.text = getString(navItems[currentTab].titleRes)
        updateNavItemsVisuals()
        if (currentTab == TAB_HOME) {
            updateHomeSummary()
        }
    }

    private fun updateNavItemsVisuals() {
        navItems.forEach { item ->
            val active = item.index == currentTab
            if (active) {
                item.container.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(palette.secondaryContainer)
                }
                ImageViewCompat.setImageTintList(item.icon, ColorStateList.valueOf(palette.onSecondaryContainer))
                item.label.setTextColor(palette.onSecondaryContainer)
                item.label.setTypeface(null, Typeface.BOLD)
            } else {
                item.container.background = null
                ImageViewCompat.setImageTintList(item.icon, ColorStateList.valueOf(palette.onSurfaceVariant))
                item.label.setTextColor(palette.onSurfaceVariant)
                item.label.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    private fun applyThemePalette(p: ThemePalette) {
        // System bar icon polarity
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !p.isDark
            isAppearanceLightNavigationBars = !p.isDark
        }

        rootCoordinator.setBackgroundColor(p.surface)
        appBar.setBackgroundColor(p.surface)
        tvAppBarTitle.setTextColor(p.onSurface)
        tvAppBarBadge.setTextColor(p.onSecondaryContainer)
        tvAppBarBadge.background = pillDrawable(p.secondaryContainer, dp(999))

        val surfaceCards = listOf(
            cardMaster, cardStatus, cardDeviceInfo,
            cardDeviceSpoof, cardOptical,
            cardExtendedExif, cardPrivacyGallery,
            cardSettingsAppearance, cardSettingsColorEngine, cardSettingsDiagnostics
        )
        surfaceCards.forEach { card ->
            card.setCardBackgroundColor(p.surfaceContainer)
            card.strokeColor = p.outlineVariant
        }

        cardHomeSummary.setCardBackgroundColor(p.secondaryContainer)
        tvHomeSummaryLine1.setTextColor(p.onSecondaryContainer)
        listOf(tvHomeSummaryLine2, tvHomeSummaryLine3).forEach {
            it.setTextColor(p.onSecondaryContainer)
            it.alpha = 0.85f
        }

        cardWmPreview.setCardBackgroundColor(p.surfaceContainerHigh)
        tvWatermarkPreview.setTextColor(p.onSurface)

        cardFocalCalcMode.setCardBackgroundColor(p.surfaceContainerHigh)
        cardFocalCalcMode.strokeColor = p.outlineVariant
        tvFocalCalcModeLabel.setTextColor(p.onSurfaceVariant)
        tvFocalCalcModeValue.setTextColor(p.primary)
        tvFocalPreview.setTextColor(p.onSurfaceVariant)

        // Primary & secondary text labels
        val primaryTexts = listOf(
            tvStatusHeader, tvDeviceInfoHeader, tvInfoDevice, tvInfoOs, tvInfoCamera,
            findViewById<TextView>(R.id.tvSpoofDeviceTitle),
            findViewById<TextView>(R.id.tvExtendedTitle),
            findViewById<TextView>(R.id.tvPrivacyGalleryTitle),
            findViewById<TextView>(R.id.tvSettingsAppearanceTitle),
            findViewById<TextView>(R.id.tvSettingLanguageLabel),
            findViewById<TextView>(R.id.tvSettingThemeLabel),
            findViewById<TextView>(R.id.tvSettingsColorTitle),
            findViewById<TextView>(R.id.tvSettingColorSpecLabel),
            findViewById<TextView>(R.id.tvSettingPaletteStyleLabel),
            findViewById<TextView>(R.id.tvSettingsDiagnosticsTitle)
        )
        primaryTexts.forEach { it.setTextColor(p.onSurface) }

        val secondaryTexts = listOf(
            tvMasterSubtitle, tvLsposedLabel, tvRootLabel, tvStatusHint,
            findViewById<TextView>(R.id.tvInfoDeviceLabel),
            findViewById<TextView>(R.id.tvInfoOsLabel),
            findViewById<TextView>(R.id.tvInfoCameraLabel),
            findViewById<TextView>(R.id.tvInfoModuleLabel),
            tvOpticalSubtitle,
            findViewById<TextView>(R.id.tvExtendedSubtitle),
            tvStripGpsSubtitle, tvStripXiaomiSubtitle,
            tvFloatingNavSubtitle, tvDynamicColorSubtitle,
            findViewById<TextView>(R.id.tvDiagnosticsSubtitle)
        )
        secondaryTexts.forEach { it.setTextColor(p.onSurfaceVariant) }

        val accentTexts = listOf(
            tvInfoModule,
            tvSettingLanguageValue, tvSettingThemeValue,
            tvSettingColorSpecValue, tvSettingPaletteStyleValue
        )
        accentTexts.forEach { it.setTextColor(p.primary) }

        val dividers = listOf(
            R.id.divStatusRow, R.id.divInfo1, R.id.divInfo2, R.id.divInfo3,
            R.id.divPrivacyRow, R.id.divSetApp1, R.id.divSetApp2, R.id.divSetColor1, R.id.divSetColor2
        )
        dividers.forEach { id -> findViewById<View>(id)?.setBackgroundColor(p.outlineVariant) }

        // Switches
        val switches = listOf(swEnabled, swCustomOptical, swStripGps, swStripXiaomi, swFloatingNav, swDynamicColor)
        switches.forEach { sw -> styleSwitch(sw, p) }

        // TextInputLayouts
        val inputs = listOf(
            tilMake to etMake,
            tilModel to etModel,
            tilCustomWm to etCustomWm,
            tilFocal35 to etFocal35,
            tilFNumber to etFNumber,
            tilExposure to etExposure,
            tilIso to etIso
        )
        inputs.forEach { (til, et) -> styleTextInput(til, et, p) }

        // Extended EXIF dynamic rows
        extendedRows.values.forEach { row ->
            row.label.setTextColor(p.onSurface)
            styleTextInput(row.til, row.editText, p)
        }

        // Buttons & FAB
        styleTonalButton(btnChoosePreset, p)
        styleOutlinedButton(btnSavePreset, p)
        styleTonalButton(btnCaptureLogs, p)
        styleOutlinedButton(btnClearDexCache, p)

        fabSave.backgroundTintList = ColorStateList.valueOf(p.primary)
        fabSave.setTextColor(p.onPrimary)
        fabSave.iconTint = ColorStateList.valueOf(p.onPrimary)

        updateNavItemsVisuals()
        updateServiceStatus(CamExifApp.xposedService)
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
        // Bottom Nav tabs
        navItems.forEach { item ->
            item.container.setOnClickListener {
                if (currentTab != item.index) {
                    selectTab(item.index, animate = true)
                }
            }
        }

        // Tab 1: Home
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

        btnChoosePreset.setOnClickListener {
            showPresetPicker()
        }

        btnSavePreset.setOnClickListener {
            showSaveCustomPresetDialog()
        }

        // Tab 3: Privacy
        swStripGps.setOnCheckedChangeListener { _, _ ->
            if (!isBindingUi) updateHomeSummary()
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

        btnCaptureLogs.setOnClickListener {
            captureAndPreviewLogs()
        }

        btnClearDexCache.setOnClickListener {
            showClearDexCacheDialog()
        }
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

    private fun captureAndPreviewLogs() {
        val progressDlg = MaterialAlertDialogBuilder(this)
            .setMessage(R.string.log_capturing)
            .setCancelable(false)
            .create()
        progressDlg.show()

        val cfgSnapshot = buildConfigFromUi()
        Thread {
            val report = LogExporter.captureDiagnosticsReport(applicationContext, cfgSnapshot)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    progressDlg.dismiss()
                    showLogPreviewDialog(report)
                }
            }
        }.start()
    }

    private fun showLogPreviewDialog(logText: String) {
        pendingExportLogText = logText

        val scroll = ScrollView(this).apply {
            setPadding(dp(18), dp(12), dp(18), dp(8))
        }
        val tv = TextView(this).apply {
            text = logText
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.onSurface)
            setTextIsSelectable(true)
        }
        scroll.addView(tv)

        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.log_preview_title)
            .setView(scroll)
            .setNeutralButton(R.string.action_copy, null)
            .setNegativeButton(R.string.action_save_txt, null)
            .setPositiveButton(R.string.action_share, null)
            .create()

        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                LogExporter.copyToClipboard(this, logText)
                Toast.makeText(this, R.string.log_copied_toast, Toast.LENGTH_SHORT).show()
            }
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener {
                createLogDocumentLauncher.launch(LogExporter.defaultLogFileName())
            }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val intent = LogExporter.createShareIntent(
                    this,
                    logText,
                    getString(R.string.log_share_chooser)
                )
                if (intent != null) {
                    startActivity(intent)
                } else {
                    Toast.makeText(this, R.string.log_share_failed_toast, Toast.LENGTH_SHORT).show()
                }
            }
        }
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
        selectedFocalCalcMode = cfg.focalCalcMode
        etFocal35.setText(cfg.focalLength35mm)
        etFNumber.setText(cfg.fNumber)
        etExposure.setText(cfg.exposureTime)
        val clampedIso = SpoofConfig.parseClampedIso(cfg.iso)?.toString() ?: cfg.iso
        etIso.setText(clampedIso)

        swStripXiaomi.isChecked = cfg.stripXiaomiTags
        swStripGps.isChecked = cfg.stripGps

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
            customOpticalEnabled = swCustomOptical.isChecked,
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
        tvHomeSummaryLine1.text = if (cfg.enabled) {
            getString(R.string.home_summary_active, wmName)
        } else {
            getString(R.string.home_summary_inactive)
        }
        tvHomeSummaryLine2.text = getString(
            if (cfg.customOpticalEnabled) R.string.home_summary_optical_on else R.string.home_summary_optical_off
        )
        tvHomeSummaryLine3.text = getString(
            if (cfg.stripGps) R.string.home_summary_gps_strip else R.string.home_summary_gps_keep
        )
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

    private fun displayCategoryName(rawCategory: String): String = when (rawCategory) {
        "Điện thoại" -> getString(R.string.preset_category_phones)
        "Tự tạo" -> getString(R.string.preset_category_custom)
        else -> rawCategory
    }

    private fun showPresetPicker() {
        val prefs = (application as CamExifApp).getActivePrefs()
        val presets = PresetRepository.allPresets(prefs)
        val categories = presets.map { it.category }.distinct()

        val curModel = etModel.text?.toString().orEmpty().trim()
        val curWm = etCustomWm.text?.toString().orEmpty().trim()
        fun isCurrent(p: DevicePreset): Boolean =
            p.model.equals(curModel, ignoreCase = true) && p.watermarkText.equals(curWm, ignoreCase = true)

        val catRows = categories.map { cat ->
            val list = presets.filter { it.category == cat }
            PresetRow(
                title = displayCategoryName(cat),
                line1 = getString(R.string.preset_count_fmt, list.size),
                line2 = list.take(3).joinToString(" • ") { it.label } + if (list.size > 3) " …" else "",
                selected = list.any(::isCurrent),
                showChevron = true
            )
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.preset_picker_title)
            .setAdapter(PresetRowAdapter(catRows)) { _, catIdx ->
                val cat = categories[catIdx]
                val items = presets.filter { it.category == cat }
                val rows = items.map { p ->
                    val wm = p.watermarkText.ifEmpty { p.model }
                    PresetRow(
                        title = p.label,
                        line1 = "EXIF  ${p.make} · ${p.model}",
                        line2 = "Watermark  $wm",
                        selected = isCurrent(p),
                        showChevron = false
                    )
                }

                val builder = MaterialAlertDialogBuilder(this)
                    .setTitle("${displayCategoryName(cat)} (${items.size})")
                    .setAdapter(PresetRowAdapter(rows)) { _, idx ->
                        val chosen = items[idx]
                        etMake.setText(chosen.make)
                        etModel.setText(chosen.model)
                        etCustomWm.setText(chosen.watermarkText)
                        updateWatermarkPreview()
                        updateHomeSummary()
                    }
                if (cat == "Tự tạo") {
                    builder.setNeutralButton(R.string.preset_delete_custom_btn) { _, _ ->
                        showDeleteCustomPresetDialog(items)
                    }
                }
                builder.show()
            }
            .show()
    }

    private data class PresetRow(
        val title: String,
        val line1: String,
        val line2: String,
        val selected: Boolean,
        val showChevron: Boolean
    )

    private inner class PresetRowAdapter(private val rows: List<PresetRow>) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = rows[position]
            val ctx = this@MainActivity
            val primaryText = palette.onSurface
            val secondaryText = palette.onSurfaceVariant
            val accent = palette.primary

            val outer = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
            }
            val content = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(24), dp(12), dp(20), dp(12))
                val tv = TypedValue()
                if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
                    setBackgroundResource(tv.resourceId)
                }
            }
            val texts = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(TextView(ctx).apply {
                text = row.title
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (row.selected) accent else primaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            texts.addView(TextView(ctx).apply {
                text = row.line1
                textSize = 12.5f
                setTextColor(secondaryText)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
            if (row.line2.isNotEmpty()) {
                texts.addView(TextView(ctx).apply {
                    text = row.line2
                    textSize = 12.5f
                    setTextColor(secondaryText)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            content.addView(texts)

            val indicator = when {
                row.selected -> "✓"
                row.showChevron -> "›"
                else -> ""
            }
            if (indicator.isNotEmpty()) {
                content.addView(TextView(ctx).apply {
                    text = indicator
                    textSize = if (row.selected) 18f else 22f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (row.selected) accent else secondaryText)
                    setPadding(dp(12), 0, 0, 0)
                })
            }
            outer.addView(content)

            if (position < rows.size - 1) {
                outer.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = dp(24)
                        marginEnd = dp(20)
                    }
                    setBackgroundColor(palette.outlineVariant)
                })
            }
            return outer
        }
    }

    private fun showDeleteCustomPresetDialog(customs: List<DevicePreset>) {
        val names = customs.map { it.label }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.preset_delete_dialog_title)
            .setItems(names) { _, idx ->
                val prefs = (application as CamExifApp).getActivePrefs()
                PresetRepository.deleteCustomPreset(prefs, names[idx])
                Toast.makeText(this, getString(R.string.preset_deleted_toast, names[idx]), Toast.LENGTH_SHORT).show()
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
