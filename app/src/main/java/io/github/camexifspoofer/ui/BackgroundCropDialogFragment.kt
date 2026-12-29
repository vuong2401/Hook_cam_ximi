// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.app.Dialog
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import io.github.camexifspoofer.CamExifApp
import io.github.camexifspoofer.R
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Full-screen edge-to-edge DialogFragment hosting CropImageView with Cancel, Reset, and Apply controls.
 * Avoids adding an extra Activity in AndroidManifest.xml.
 */
class BackgroundCropDialogFragment : DialogFragment() {

    companion object {
        const val TAG = "BackgroundCropDialogFragment"
        const val REQUEST_KEY = "bg_crop_result"
        const val RESULT_APPLIED = "applied"

        private const val ARG_SOURCE_PATH = "source_file_path"
        private const val ARG_IS_PENDING_IMPORT = "is_pending_import"
        private const val CROPPED_MAX_LONG_EDGE_PX = 2160
        private const val CROPPED_JPEG_QUALITY = 92

        fun newInstance(sourceFilePath: String, isPendingImport: Boolean): BackgroundCropDialogFragment {
            return BackgroundCropDialogFragment().apply {
                arguments = bundleOf(
                    ARG_SOURCE_PATH to sourceFilePath,
                    ARG_IS_PENDING_IMPORT to isPendingImport
                )
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val workerExecutor = Executors.newSingleThreadExecutor()

    private lateinit var cropImageView: CropImageView
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var btnCancel: ImageButton
    private lateinit var btnReset: MaterialButton
    private lateinit var btnApply: MaterialButton
    private lateinit var applySpinner: ProgressBar

    private var sourcePath: String = ""
    private var isPendingImport: Boolean = false
    private var sourceBitmapLoaded: Boolean = false
    private var isSaving: Boolean = false
    private var appliedSuccessfully: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        sourcePath = arguments?.getString(ARG_SOURCE_PATH).orEmpty()
        isPendingImport = arguments?.getBoolean(ARG_IS_PENDING_IMPORT, false) ?: false
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return Dialog(requireContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.BLACK))
                statusBarColor = Color.TRANSPARENT
                navigationBarColor = Color.TRANSPARENT
                WindowCompat.setDecorFitsSystemWindows(this, false)
                WindowInsetsControllerCompat(this, decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            WindowCompat.setDecorFitsSystemWindows(this, false)
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val palette = ThemeColorEngine.resolve(ctx)

        val root = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Full-screen crop canvas
        cropImageView = CropImageView(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setCropAspectRatio(resolveScreenAspectRatio())
        }
        root.addView(cropImageView)

        // Initial decode spinner
        loadingSpinner = ProgressBar(ctx).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        }
        root.addView(loadingSpinner)

        // Top overlay bar (Cancel / Title / Reset)
        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(180, 0, 0, 0), Color.TRANSPARENT)
            )
            setPadding(dp(8), dp(12), dp(8), dp(16))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val borderlessRipple = TypedValue().apply {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, this, true)
        }.resourceId

        btnCancel = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = getString(R.string.action_cancel)
            setBackgroundResource(borderlessRipple)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener {
                if (!isSaving) dismissAllowingStateLoss()
            }
        }

        val tvTitle = TextView(ctx).apply {
            text = getString(R.string.crop_bg_title)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
        }

        btnReset = MaterialButton(ctx, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = getString(R.string.crop_bg_reset)
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            minWidth = dp(48)
            isEnabled = false
            alpha = 0.45f
            setOnClickListener {
                if (!isSaving && sourceBitmapLoaded) {
                    cropImageView.resetToFit(animate = true)
                }
            }
        }

        topBar.addView(btnCancel)
        topBar.addView(tvTitle)
        topBar.addView(btnReset)
        root.addView(topBar)

        // Bottom overlay bar (Hint + Material 3 Pill Apply button)
        val bottomBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(210, 0, 0, 0), Color.TRANSPARENT)
            )
            setPadding(dp(24), dp(20), dp(24), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val tvHint = TextView(ctx).apply {
            text = getString(R.string.crop_bg_hint)
            textSize = 13f
            setTextColor(Color.argb(215, 255, 255, 255))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }

        val applyHost = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        btnApply = MaterialButton(ctx).apply {
            text = getString(R.string.crop_bg_apply)
            isAllCaps = false
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            cornerRadius = dp(10)
            elevation = 0f
            stateListAnimator = null
            backgroundTintList = ColorStateList.valueOf(palette.primary)
            setTextColor(palette.onPrimary)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(52)
            isEnabled = false
            alpha = 0.45f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(52)
            )
            setOnClickListener {
                applyCrop()
            }
        }

        applySpinner = ProgressBar(ctx).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(palette.onPrimary)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        }

        applyHost.addView(btnApply)
        applyHost.addView(applySpinner)

        bottomBar.addView(tvHint)
        bottomBar.addView(applyHost)
        root.addView(bottomBar)

        // Apply edge-to-edge system bar & display cutout insets
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topBar.setPadding(dp(8) + bars.left, dp(8) + bars.top, dp(8) + bars.right, dp(16))
            bottomBar.setPadding(dp(24) + bars.left, dp(20), dp(24) + bars.right, dp(18) + bars.bottom)
            cropImageView.setSafeAreaInsets(bars.top, bars.bottom)
            insets
        }

        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ViewCompat.requestApplyInsets(view)
        loadSourceBitmap()
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        val changingConfig = activity?.isChangingConfigurations == true
        if (isPendingImport && !appliedSuccessfully && !changingConfig && sourcePath.isNotBlank()) {
            runCatching { File(sourcePath).delete() }
        }
    }

    override fun onDestroyView() {
        cropImageView.setImageBitmap(null)
        super.onDestroyView()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        workerExecutor.shutdown()
        super.onDestroy()
    }

    private fun resolveScreenAspectRatio(): Float {
        val act = activity
        if (act != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = act.windowManager.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width().toFloat() / bounds.height().toFloat()
                }
            } else {
                @Suppress("DEPRECATION")
                val size = Point()
                @Suppress("DEPRECATION")
                act.windowManager.defaultDisplay.getRealSize(size)
                if (size.x > 0 && size.y > 0) {
                    return size.x.toFloat() / size.y.toFloat()
                }
            }
        }
        val dm = resources.displayMetrics
        return if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            dm.widthPixels.toFloat() / dm.heightPixels.toFloat()
        } else {
            9f / 19.5f
        }
    }

    private fun loadSourceBitmap() {
        val path = sourcePath
        if (path.isBlank()) {
            failAndDismiss()
            return
        }

        workerExecutor.execute {
            val file = File(path)
            val bmp = if (file.exists()) {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull()
            } else {
                null
            }

            mainHandler.post {
                if (!isAdded || view == null) return@post
                loadingSpinner.visibility = View.GONE
                if (bmp != null) {
                    sourceBitmapLoaded = true
                    cropImageView.setCropAspectRatio(resolveScreenAspectRatio())
                    cropImageView.setImageBitmap(bmp)
                    btnReset.isEnabled = true
                    btnReset.alpha = 1f
                    btnApply.isEnabled = true
                    btnApply.alpha = 1f
                } else {
                    failAndDismiss()
                }
            }
        }
    }

    private fun applyCrop() {
        if (isSaving || !sourceBitmapLoaded) return
        val snapshot = cropImageView.captureCropSnapshot() ?: return
        val appContext = requireContext().applicationContext
        val filesDir = appContext.filesDir
        val pendingFilePath = sourcePath
        val promotePendingSource = isPendingImport

        isSaving = true
        isCancelable = false
        btnCancel.isEnabled = false
        btnCancel.alpha = 0.45f
        btnReset.isEnabled = false
        btnReset.alpha = 0.45f
        btnApply.isEnabled = false
        btnApply.text = ""
        applySpinner.visibility = View.VISIBLE

        workerExecutor.execute {
            val ok = runCatching {
                val cropped = CropImageView.renderCroppedBitmap(snapshot, CROPPED_MAX_LONG_EDGE_PX)
                    ?: return@runCatching false

                val targetBg = File(filesDir, CamExifApp.CUSTOM_BG_FILE_NAME)
                val tmpBg = File(filesDir, "custom_bg.tmp")
                try {
                    FileOutputStream(tmpBg).use { fos ->
                        if (!cropped.compress(Bitmap.CompressFormat.JPEG, CROPPED_JPEG_QUALITY, fos)) {
                            return@runCatching false
                        }
                        fos.flush()
                    }
                    if (targetBg.exists()) targetBg.delete()
                    if (!tmpBg.renameTo(targetBg)) {
                        tmpBg.copyTo(targetBg, overwrite = true)
                        tmpBg.delete()
                    }
                } finally {
                    if (cropped !== snapshot.bitmap && !cropped.isRecycled) {
                        cropped.recycle()
                    }
                }

                // Promote pending source image only after the cropped output is safely written
                if (promotePendingSource && pendingFilePath.isNotBlank()) {
                    val pendingSrc = File(pendingFilePath)
                    val permanentSrc = File(filesDir, CamExifApp.CUSTOM_BG_SOURCE_FILE_NAME)
                    if (pendingSrc.exists() && pendingSrc.absolutePath != permanentSrc.absolutePath) {
                        if (permanentSrc.exists()) permanentSrc.delete()
                        if (!pendingSrc.renameTo(permanentSrc)) {
                            pendingSrc.copyTo(permanentSrc, overwrite = true)
                            pendingSrc.delete()
                        }
                    }
                }

                CamExifApp.getUiPrefs(appContext).edit()
                    .putBoolean(CamExifApp.KEY_CUSTOM_BG_ENABLED, true)
                    .apply()
                true
            }.getOrDefault(false)

            mainHandler.post {
                if (!isAdded || view == null) return@post
                if (ok) {
                    appliedSuccessfully = true
                    parentFragmentManager.setFragmentResult(
                        REQUEST_KEY,
                        bundleOf(RESULT_APPLIED to true)
                    )
                    dismissAllowingStateLoss()
                } else {
                    isSaving = false
                    isCancelable = true
                    btnCancel.isEnabled = true
                    btnCancel.alpha = 1f
                    btnReset.isEnabled = true
                    btnReset.alpha = 1f
                    btnApply.isEnabled = true
                    btnApply.text = getString(R.string.crop_bg_apply)
                    applySpinner.visibility = View.GONE
                    Toast.makeText(appContext, R.string.toast_custom_bg_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun failAndDismiss() {
        context?.let {
            Toast.makeText(it, R.string.toast_custom_bg_failed, Toast.LENGTH_SHORT).show()
        }
        dismissAllowingStateLoss()
    }
}
