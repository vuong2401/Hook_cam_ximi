// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.camexifspoofer.R
import io.github.camexifspoofer.model.DeviceGroup
import io.github.camexifspoofer.model.DevicePreset
import io.github.camexifspoofer.model.PresetRepository

object PresetPickerDialog {

    private sealed interface PickerNode {
        data object Root : PickerNode
        data class Brands(val group: DeviceGroup) : PickerNode
        data class Devices(val group: DeviceGroup, val brand: String) : PickerNode
    }

    private data class RowSpec(
        val title: String,
        val line1: String,
        val line2: String,
        val selected: Boolean,
        val showChevron: Boolean,
        @DrawableRes val iconRes: Int? = null,
        val onClick: () -> Unit
    )

    private fun stepBack(current: PickerNode): PickerNode? = when (current) {
        is PickerNode.Devices -> {
            if (current.group == DeviceGroup.CUSTOM) PickerNode.Root
            else PickerNode.Brands(current.group)
        }
        is PickerNode.Brands -> PickerNode.Root
        PickerNode.Root -> null
    }

    fun show(
        activity: AppCompatActivity,
        prefs: SharedPreferences,
        palette: ThemePalette,
        currentModel: String,
        currentWatermark: String,
        onSelectPreset: (DevicePreset) -> Unit,
        onDeleteCustomRequested: (customs: List<DevicePreset>, onDeleted: () -> Unit) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var groupsMap = PresetRepository.groupsWithPresets(prefs)
        var currentNode: PickerNode = PickerNode.Root
        var currentScrollView: ScrollView? = null
        var dialogRef: AlertDialog? = null

        fun isCurrent(p: DevicePreset): Boolean {
            if (!p.model.equals(currentModel, ignoreCase = true)) return false
            if (p.watermarkText.equals(currentWatermark, ignoreCase = true)) return true
            return currentWatermark.isEmpty() && p.watermarkText.equals(p.model, ignoreCase = true)
        }

        fun groupDisplayName(group: DeviceGroup): String = when (group) {
            DeviceGroup.CUSTOM -> activity.getString(R.string.preset_category_custom)
            DeviceGroup.PHONE -> activity.getString(R.string.preset_group_phones)
            DeviceGroup.CAMERA -> activity.getString(R.string.preset_group_cameras)
        }

        fun groupIconRes(group: DeviceGroup): Int = when (group) {
            DeviceGroup.CUSTOM -> R.drawable.ic_tune
            DeviceGroup.PHONE -> R.drawable.ic_smartphone
            DeviceGroup.CAMERA -> R.drawable.ic_photo_camera
        }

        val rootLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Header: [<-] [Title] [X]
        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(12))
        }

        val btnBack = createHeaderIconButton(
            context = activity,
            iconRes = R.drawable.ic_arrow_back,
            tint = palette.onSurface,
            contentDesc = activity.getString(R.string.action_back),
            sizePx = dp(40)
        )

        val tvTitle = TextView(activity).apply {
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(palette.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnClose = createHeaderIconButton(
            context = activity,
            iconRes = R.drawable.ic_close,
            tint = palette.onSurfaceVariant,
            contentDesc = activity.getString(R.string.action_close),
            sizePx = dp(40)
        )

        headerRow.addView(btnBack)
        headerRow.addView(tvTitle)
        headerRow.addView(btnClose)
        rootLayout.addView(headerRow)

        rootLayout.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(palette.outlineVariant)
        })

        val maxContentHeightPx = (activity.resources.displayMetrics.heightPixels * 0.62f).toInt()
        val contentHost = MaxHeightFrameLayout(activity, maxContentHeightPx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            clipChildren = true
            clipToPadding = true
        }
        rootLayout.addView(contentHost)

        // Footer (chỉ hiện ở Cấp 2 của nhóm Tự tạo để xóa preset tự tạo)
        val footerContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        footerContainer.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(palette.outlineVariant)
        })
        val btnDeleteCustom = MaterialButton(
            activity,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            setText(R.string.preset_delete_custom_btn)
            setTextColor(palette.statusInactiveFg)
            strokeWidth = dp(1)
            strokeColor = ColorStateList.valueOf(palette.outlineVariant)
            cornerRadius = dp(8)
            elevation = 0f
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(20), dp(10), dp(20), dp(14))
            }
        }
        footerContainer.addView(btnDeleteCustom)
        rootLayout.addView(footerContainer)

        lateinit var renderNode: (node: PickerNode, animate: Boolean, isBack: Boolean) -> Unit

        val backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                val prev = stepBack(currentNode)
                if (prev != null) {
                    renderNode(prev, true, true)
                } else {
                    isEnabled = false
                    dialogRef?.dismiss()
                }
            }
        }

        fun buildScrollPage(rows: List<RowSpec>, bottomExtraPadDp: Int = 6): ScrollView {
            lateinit var scrollView: ScrollView
            val listLayout = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(bottomExtraPadDp))
            }
            rows.forEachIndexed { idx, spec ->
                val rowView = buildRowView(
                    context = activity,
                    spec = spec,
                    palette = palette,
                    showDivider = idx < rows.size - 1,
                    dp = ::dp,
                    guardClick = { currentScrollView === scrollView }
                )
                listLayout.addView(rowView)
            }
            scrollView = ScrollView(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
                isVerticalScrollBarEnabled = true
                addView(listLayout)
            }
            return scrollView
        }

        fun buildRowsFor(node: PickerNode): List<RowSpec> = when (node) {
            PickerNode.Root -> {
                groupsMap.entries.map { (group, list) ->
                    if (group == DeviceGroup.CUSTOM) {
                        RowSpec(
                            title = groupDisplayName(group),
                            line1 = activity.getString(R.string.preset_count_fmt, list.size),
                            line2 = list.take(3).joinToString(" • ") { it.label } +
                                if (list.size > 3) " • …" else "",
                            selected = list.any(::isCurrent),
                            showChevron = true,
                            iconRes = groupIconRes(group),
                            onClick = {
                                renderNode(PickerNode.Devices(DeviceGroup.CUSTOM, "Tự tạo"), true, false)
                            }
                        )
                    } else {
                        val brands = list.map { it.category }.distinct()
                        RowSpec(
                            title = groupDisplayName(group),
                            line1 = activity.getString(
                                R.string.preset_group_summary_fmt,
                                brands.size,
                                list.size
                            ),
                            line2 = brands.take(3).joinToString(" • ") +
                                if (brands.size > 3) " • …" else "",
                            selected = list.any(::isCurrent),
                            showChevron = true,
                            iconRes = groupIconRes(group),
                            onClick = {
                                renderNode(PickerNode.Brands(group), true, false)
                            }
                        )
                    }
                }
            }

            is PickerNode.Brands -> {
                val list = groupsMap[node.group].orEmpty()
                val brands = list.map { it.category }.distinct()
                brands.map { brand ->
                    val items = list.filter { it.category == brand }
                    RowSpec(
                        title = brand,
                        line1 = activity.getString(R.string.preset_count_fmt, items.size),
                        line2 = items.take(3).joinToString(" • ") { it.label } +
                            if (items.size > 3) " • …" else "",
                        selected = items.any(::isCurrent),
                        showChevron = true,
                        onClick = {
                            renderNode(PickerNode.Devices(node.group, brand), true, false)
                        }
                    )
                }
            }

            is PickerNode.Devices -> {
                val items = groupsMap[node.group].orEmpty().filter { it.category == node.brand }
                items.map { p ->
                    val wm = p.watermarkText.ifEmpty { p.model }
                    RowSpec(
                        title = p.label,
                        line1 = "EXIF  ${p.make} · ${p.model}",
                        line2 = "Watermark  $wm",
                        selected = isCurrent(p),
                        showChevron = false,
                        onClick = {
                            onSelectPreset(p)
                            dialogRef?.dismiss()
                        }
                    )
                }
            }
        }

        renderNode = { node, animate, isBack ->
            currentNode = node
            backCallback.isEnabled = node != PickerNode.Root

            val isRoot = node == PickerNode.Root
            btnBack.visibility = if (isRoot) View.GONE else View.VISIBLE
            (tvTitle.layoutParams as LinearLayout.LayoutParams).marginStart =
                if (isRoot) dp(12) else dp(4)

            tvTitle.text = when (node) {
                PickerNode.Root -> activity.getString(R.string.preset_picker_title)
                is PickerNode.Brands -> groupDisplayName(node.group)
                is PickerNode.Devices -> {
                    if (node.group == DeviceGroup.CUSTOM) activity.getString(R.string.preset_category_custom)
                    else node.brand
                }
            }

            val customItems = if (node is PickerNode.Devices && node.group == DeviceGroup.CUSTOM) {
                groupsMap[DeviceGroup.CUSTOM].orEmpty()
            } else {
                emptyList()
            }
            if (customItems.isNotEmpty()) {
                footerContainer.visibility = View.VISIBLE
                btnDeleteCustom.setOnClickListener {
                    onDeleteCustomRequested(customItems) {
                        groupsMap = PresetRepository.groupsWithPresets(prefs)
                        val remaining = groupsMap[DeviceGroup.CUSTOM].orEmpty()
                        if (remaining.isEmpty()) {
                            renderNode(PickerNode.Root, true, true)
                        } else {
                            renderNode(PickerNode.Devices(DeviceGroup.CUSTOM, "Tự tạo"), false, false)
                        }
                    }
                }
            } else {
                footerContainer.visibility = View.GONE
            }

            val rows = buildRowsFor(node)
            val newView = buildScrollPage(rows)
            val oldView = currentScrollView
            currentScrollView = newView

            // Dọn mọi view cũ đang transition dở nếu người dùng bấm nhanh liên tiếp
            for (i in contentHost.childCount - 1 downTo 0) {
                val child = contentHost.getChildAt(i)
                child.animate().withEndAction(null).setListener(null).cancel()
                if (child !== oldView) {
                    contentHost.removeView(child)
                }
            }

            if (!animate || oldView == null) {
                contentHost.removeAllViews()
                contentHost.addView(newView)
            } else {
                contentHost.addView(newView)
                val shift = (contentHost.width.takeIf { it > 0 } ?: dp(300)) * 0.35f
                val interp = DecelerateInterpolator()
                newView.translationX = if (isBack) -shift else shift
                newView.alpha = 0f
                newView.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(220L)
                    .setInterpolator(interp)
                    .start()

                oldView.animate()
                    .translationX(if (isBack) shift else -shift)
                    .alpha(0f)
                    .setDuration(180L)
                    .setInterpolator(interp)
                    .withEndAction {
                        contentHost.removeView(oldView)
                    }
                    .start()
            }
        }

        btnBack.setOnClickListener {
            val prev = stepBack(currentNode)
            if (prev != null) {
                renderNode(prev, true, true)
            }
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(rootLayout)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        dialogRef = dialog

        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.onBackPressedDispatcher.addCallback(dialog, backCallback)

        renderNode(PickerNode.Root, false, false)
        dialog.show()
    }

    private fun createHeaderIconButton(
        context: Context,
        @DrawableRes iconRes: Int,
        tint: Int,
        contentDesc: String,
        sizePx: Int
    ): ImageButton = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = contentDesc
        val tv = TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) {
            setBackgroundResource(tv.resourceId)
        } else {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
    }

    private fun buildRowView(
        context: Context,
        spec: RowSpec,
        palette: ThemePalette,
        showDivider: Boolean,
        dp: (Int) -> Int,
        guardClick: () -> Boolean
    ): View {
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            isClickable = true
            isFocusable = true
            val tv = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
                setBackgroundResource(tv.resourceId)
            }
            setOnClickListener {
                if (guardClick()) spec.onClick()
            }
        }

        if (spec.iconRes != null) {
            val badgeSize = dp(38)
            val iconBadge = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
                    marginEnd = dp(14)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                    setColor(
                        if (spec.selected) palette.primaryContainer
                        else palette.surfaceContainerHigh
                    )
                    setStroke(
                        dp(1),
                        if (spec.selected) ColorUtils.setAlphaComponent(palette.primary, 96)
                        else palette.outlineVariant
                    )
                }
            }
            iconBadge.addView(ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
                setImageResource(spec.iconRes)
                imageTintList = ColorStateList.valueOf(
                    if (spec.selected) palette.primary else palette.onSurfaceVariant
                )
            })
            content.addView(iconBadge)
        } else {
            content.setPadding(dp(24), dp(12), dp(20), dp(12))
        }

        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = spec.title
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (spec.selected) palette.primary else palette.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(TextView(context).apply {
            text = spec.line1
            textSize = 12.5f
            setTextColor(palette.onSurfaceVariant)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        if (spec.line2.isNotEmpty()) {
            texts.addView(TextView(context).apply {
                text = spec.line2
                textSize = 12.5f
                setTextColor(palette.onSurfaceVariant)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        content.addView(texts)

        when {
            spec.selected -> {
                content.addView(TextView(context).apply {
                    text = "✓"
                    textSize = 17f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(palette.primary)
                    setPadding(dp(12), 0, 0, 0)
                })
            }
            spec.showChevron -> {
                content.addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                        marginStart = dp(10)
                    }
                    setImageResource(R.drawable.ic_chevron_right)
                    imageTintList = ColorStateList.valueOf(palette.onSurfaceVariant)
                    alpha = 0.78f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
        }
        outer.addView(content)

        if (showDivider) {
            outer.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    marginStart = if (spec.iconRes != null) dp(20) else dp(24)
                    marginEnd = dp(20)
                }
                setBackgroundColor(palette.outlineVariant)
            })
        }
        return outer
    }

    private class MaxHeightFrameLayout(
        context: Context,
        private val maxHeightPx: Int
    ) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val capped = when (mode) {
                MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
                else -> MeasureSpec.makeMeasureSpec(minOf(size, maxHeightPx), mode)
            }
            super.onMeasure(widthMeasureSpec, capped)
        }
    }
}
