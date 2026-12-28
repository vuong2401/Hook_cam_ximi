// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs

/**
 * Interactive draggable Liquid Glass bottom navigation bar (BakaSU / iOS style).
 *
 * - Floating mode ON: centered capsule with specular glass rim, real-time API 31+ RenderEffect
 *   backdrop blur, draggable spring pill indicator with lift/stretch feel & haptic ticks.
 * - Floating mode OFF: collapses cleanly to a standard full-width docked bottom bar.
 */
class LiquidGlassNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    data class TabSpec(
        val index: Int,
        @DrawableRes val iconRes: Int,
        @StringRes val labelRes: Int
    )

    private data class TabSlotView(
        val spec: TabSpec,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    // Visual layers (bottom -> top)
    private val backdropBlurView: ImageView
    private val glassTintView: View
    private val topDividerView: View
    private val contentFrame: FrameLayout
    private val pillIndicator: View
    private val tabRow: LinearLayout

    private val tabSlots = mutableListOf<TabSlotView>()
    private var selectedIndex: Int = 0
    private var hoveredIndex: Int = 0
    private var onTabSelectedListener: ((Int) -> Unit)? = null

    // Theme & Liquid Glass configuration
    private var palette: ThemePalette? = null
    private var floatingMode: Boolean = true
    private var liquidGlassEnabled: Boolean = true
    private var glassOpacityPercent: Int = 55
    private var glassBlurDp: Int = 18
    private var dockedBottomInsetPx: Int = 0

    // Touch & Drag physics
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragGrabOffset = 0f
    private var isPointerDown = false
    private var isDragging = false
    private var isPillLifted = false

    private val pillSpringX: SpringAnimation
    private val pillSpringScaleX: SpringAnimation
    private val pillSpringScaleY: SpringAnimation

    // Specular rim & glass paint
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rimRect = RectF()
    private var cachedRimHeight = -1
    private var cachedRimDark = false
    private var cachedRimLiquid = true
    private var cachedRimStrokeColor = 0
    private var lastPillBgHeight = -1

    // Real-time backdrop blur state (API 31+)
    private var blurSourceView: View? = null
    private var blurBitmap: Bitmap? = null
    private var blurCanvas: Canvas? = null
    private var isCapturingBackdrop = false
    private var selfInvalidatedBackdrop = false
    private var forceNextCapture = false
    private var preDrawAttached = false
    private val ownLoc = IntArray(2)
    private val srcLoc = IntArray(2)

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isBackdropBlurActive() && visibility == View.VISIBLE && isShown) {
            if (selfInvalidatedBackdrop && !forceNextCapture) {
                selfInvalidatedBackdrop = false
            } else {
                forceNextCapture = false
                captureBackdropIntoBitmap()
            }
        }
        true
    }

    init {
        isClickable = true
        isFocusable = false
        clipChildren = true
        clipToPadding = false
        setWillNotDraw(false)

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val radius = if (floatingMode) view.height / 2f else 0f
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        clipToOutline = true

        // 1. Real-time blurred backdrop ImageView (API 31+)
        backdropBlurView = ImageView(context).apply {
            layoutParams = LayoutParams(0, 0)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        addView(backdropBlurView)

        // 2. Translucent glass tint / solid surface layer
        glassTintView = View(context).apply {
            layoutParams = LayoutParams(0, 0)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(glassTintView)

        // 3. Docked mode top divider
        topDividerView = View(context).apply {
            layoutParams = LayoutParams(0, dp(1), Gravity.TOP)
            visibility = View.GONE
        }
        addView(topDividerView)

        // 4. Content host (movable pill indicator + 4 tab slots)
        contentFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            clipChildren = false
            clipToPadding = false
        }
        addView(contentFrame)

        pillIndicator = View(context).apply {
            layoutParams = LayoutParams(0, 0, Gravity.START or Gravity.TOP)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        contentFrame.addView(pillIndicator)

        tabRow = LinearLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        contentFrame.addView(tabRow)

        // Spring animations for smooth liquid physics
        pillSpringX = SpringAnimation(pillIndicator, DynamicAnimation.TRANSLATION_X, 0f).apply {
            spring = SpringForce(0f).apply {
                stiffness = PILL_SPRING_STIFFNESS
                dampingRatio = PILL_SPRING_DAMPING
            }
            addUpdateListener { _, value, _ ->
                updateTabTintsForPillPosition(value)
            }
        }
        pillSpringScaleX = SpringAnimation(pillIndicator, DynamicAnimation.SCALE_X, 1f).apply {
            spring = SpringForce(1f).apply {
                stiffness = 620f
                dampingRatio = 0.72f
            }
        }
        pillSpringScaleY = SpringAnimation(pillIndicator, DynamicAnimation.SCALE_Y, 1f).apply {
            spring = SpringForce(1f).apply {
                stiffness = 620f
                dampingRatio = 0.72f
            }
        }
    }

    fun setTabs(specs: List<TabSpec>, onTabSelected: (Int) -> Unit) {
        onTabSelectedListener = onTabSelected
        tabRow.removeAllViews()
        tabSlots.clear()
        tabRow.weightSum = specs.size.toFloat()

        specs.forEach { spec ->
            val slot = LinearLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = false
                isFocusable = false
                contentDescription = context.getString(spec.labelRes)
            }
            val icon = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                setImageResource(spec.iconRes)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val label = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(2)
                }
                text = context.getString(spec.labelRes)
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            slot.addView(icon)
            slot.addView(label)
            tabRow.addView(slot)
            tabSlots.add(TabSlotView(spec, slot, icon, label))
        }

        selectedIndex = selectedIndex.coerceIn(0, (tabSlots.size - 1).coerceAtLeast(0))
        hoveredIndex = selectedIndex
        requestLayout()
        updateVisualLayers()
    }

    fun setBlurSourceView(source: View?) {
        if (blurSourceView === source) return
        detachPreDrawListener()
        blurSourceView = source
        syncPreDrawListener()
        refreshBackdropBlur()
    }

    fun applyStyle(
        themePalette: ThemePalette,
        floating: Boolean,
        liquidGlass: Boolean,
        opacityPercent: Int,
        blurDp: Int,
        dockedBottomInset: Int
    ) {
        val modeChanged = floatingMode != floating
        palette = themePalette
        floatingMode = floating
        liquidGlassEnabled = liquidGlass
        glassOpacityPercent = opacityPercent.coerceIn(10, 95)
        glassBlurDp = blurDp.coerceIn(0, 30)
        dockedBottomInsetPx = dockedBottomInset.coerceAtLeast(0)

        clipToOutline = floatingMode
        elevation = if (floatingMode) dp(8).toFloat() else 0f

        if (floatingMode) {
            val pad = dp(6)
            contentFrame.setPadding(pad, pad, pad, pad)
            topDividerView.visibility = View.GONE
        } else {
            val pad = dp(8)
            contentFrame.setPadding(pad, pad, pad, pad + dockedBottomInsetPx)
            topDividerView.visibility = View.VISIBLE
            topDividerView.setBackgroundColor(themePalette.outlineVariant)
        }

        if (modeChanged) {
            invalidateOutline()
        }

        updateVisualLayers()
        syncPreDrawListener()
        refreshBackdropBlur()
    }

    fun setSelectedTab(index: Int, animate: Boolean) {
        if (tabSlots.isEmpty()) return
        val clamped = index.coerceIn(0, tabSlots.lastIndex)
        selectedIndex = clamped
        hoveredIndex = clamped

        val slotW = slotWidth()
        if (slotW > 0f) {
            val targetX = clamped * slotW
            if (animate) {
                animatePillTo(targetX)
            } else {
                pillSpringX.cancel()
                pillIndicator.translationX = targetX
                updateTabTintsForPillPosition(targetX)
            }
        } else {
            updateTabTintsForIndex(clamped)
        }
    }

    fun refreshBackdropBlur() {
        if (!isBackdropBlurActive() || visibility != View.VISIBLE) return
        forceNextCapture = true
        selfInvalidatedBackdrop = false
        post {
            if (isAttachedToWindow && isBackdropBlurActive() && visibility == View.VISIBLE) {
                captureBackdropIntoBitmap()
            }
        }
    }

    fun isBackdropBlurSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private fun isBackdropBlurActive(): Boolean {
        return floatingMode && liquidGlassEnabled && glassBlurDp > 0 && isBackdropBlurSupported() && blurSourceView != null
    }

    private fun updateVisualLayers() {
        val p = palette ?: return
        val useGlass = floatingMode && liquidGlassEnabled

        // 1. Backdrop blur ImageView & API 31+ RenderEffect
        if (isBackdropBlurActive()) {
            backdropBlurView.visibility = View.VISIBLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val radiusPx = (glassBlurDp * resources.displayMetrics.density).coerceAtLeast(1f)
                backdropBlurView.setRenderEffect(
                    RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                )
            }
        } else {
            backdropBlurView.visibility = View.GONE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                backdropBlurView.setRenderEffect(null)
            }
            releaseBlurBitmap()
        }

        // 2. Surface tint / frosted glass fill
        if (useGlass) {
            val alpha = ((glassOpacityPercent / 100f) * 255f).toInt().coerceIn(24, 245)
            val baseColor = p.surfaceContainerHigh
            val topColor = if (p.isDark) {
                ColorUtils.blendARGB(baseColor, Color.WHITE, 0.08f)
            } else {
                ColorUtils.blendARGB(baseColor, Color.WHITE, 0.24f)
            }
            val bottomColor = baseColor
            glassTintView.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(topColor, alpha),
                    ColorUtils.setAlphaComponent(bottomColor, (alpha * 0.92f).toInt().coerceIn(20, 245))
                )
            )
        } else {
            glassTintView.background = null
            glassTintView.setBackgroundColor(if (floatingMode) p.surfaceContainerHigh else p.surfaceContainer)
        }

        // 3. Active pill drawable (with specular highlight when Liquid Glass is active)
        updatePillBackground()

        // 4. Tab icon/label tints
        val slotW = slotWidth()
        if (slotW > 0f) {
            updateTabTintsForPillPosition(pillIndicator.translationX)
        } else {
            updateTabTintsForIndex(selectedIndex)
        }

        cachedRimHeight = -1
        invalidate()
    }

    private fun updatePillBackground() {
        val p = palette ?: return
        val h = pillIndicator.height.takeIf { it > 0 } ?: dp(48)
        lastPillBgHeight = h
        val radius = h / 2f
        val useGlass = floatingMode && liquidGlassEnabled

        if (useGlass) {
            // Luminous liquid glass pill that visibly reacts to Glass Opacity and press/drag state
            val baseAlpha = (glassOpacityPercent * 1.15f + 22f).coerceIn(36f, 95f) / 100f
            val liftBoost = if (isPillLifted) 0.14f else 0f
            val fillAlpha = ((baseAlpha + liftBoost).coerceIn(0.32f, 0.96f) * 255f).toInt()

            val topTint = if (p.isDark) {
                ColorUtils.blendARGB(p.secondaryContainer, Color.WHITE, if (isPillLifted) 0.22f else 0.12f)
            } else {
                ColorUtils.blendARGB(p.secondaryContainer, Color.WHITE, if (isPillLifted) 0.34f else 0.20f)
            }
            val bottomTint = p.secondaryContainer

            val strokeAlpha = when {
                isPillLifted && !p.isDark -> 235
                isPillLifted && p.isDark -> 165
                !p.isDark -> 185
                else -> 95
            }
            val strokeColor = ColorUtils.setAlphaComponent(Color.WHITE, strokeAlpha)

            pillIndicator.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(topTint, fillAlpha),
                    ColorUtils.setAlphaComponent(bottomTint, (fillAlpha * 0.90f).toInt().coerceIn(30, 245))
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setStroke(dp(1), strokeColor)
            }
        } else {
            pillIndicator.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(p.secondaryContainer)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val barW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(0)
        val contentW = (barW - paddingLeft - paddingRight).coerceAtLeast(0)

        // Keep pillIndicator at 0x0 during content measurement so it never inflates wrap_content height
        pillIndicator.layoutParams.width = 0
        pillIndicator.layoutParams.height = 0

        contentFrame.measure(
            MeasureSpec.makeMeasureSpec(contentW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )

        val barH = (contentFrame.measuredHeight + paddingTop + paddingBottom).coerceAtLeast(dp(56))
        val exactW = MeasureSpec.makeMeasureSpec(barW, MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(barH, MeasureSpec.EXACTLY)

        if (backdropBlurView.visibility != View.GONE) {
            backdropBlurView.measure(exactW, exactH)
        }
        glassTintView.measure(exactW, exactH)
        if (topDividerView.visibility != View.GONE) {
            topDividerView.measure(exactW, MeasureSpec.makeMeasureSpec(dp(1), MeasureSpec.EXACTLY))
        }

        val count = tabSlots.size
        val innerW = (contentW - contentFrame.paddingLeft - contentFrame.paddingRight).coerceAtLeast(0)
        val rowH = tabRow.measuredHeight.coerceAtLeast(dp(44))
        if (count > 0 && innerW > 0) {
            val slotW = (innerW / count.toFloat()).toInt().coerceAtLeast(1)
            pillIndicator.layoutParams.width = slotW
            pillIndicator.layoutParams.height = rowH
            pillIndicator.measure(
                MeasureSpec.makeMeasureSpec(slotW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY)
            )
        }

        setMeasuredDimension(barW, barH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        syncPillDimensionsAndPosition()
        if (changed) {
            invalidateOutline()
            cachedRimHeight = -1
            refreshBackdropBlur()
        }
    }

    private fun syncPillDimensionsAndPosition() {
        val count = tabSlots.size
        if (count <= 0) return

        val innerW = contentFrame.width - contentFrame.paddingLeft - contentFrame.paddingRight
        val rowH = tabRow.height
        if (innerW <= 0 || rowH <= 0) return

        val targetPillW = (innerW / count.toFloat()).toInt().coerceAtLeast(1)
        val lp = pillIndicator.layoutParams
        val sizeChanged = lp.width != targetPillW || lp.height != rowH ||
            pillIndicator.width != targetPillW || pillIndicator.height != rowH
        if (sizeChanged) {
            lp.width = targetPillW
            lp.height = rowH
            pillIndicator.measure(
                MeasureSpec.makeMeasureSpec(targetPillW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY)
            )
            val pLeft = contentFrame.paddingLeft
            val pTop = contentFrame.paddingTop
            pillIndicator.layout(pLeft, pTop, pLeft + targetPillW, pTop + rowH)
        }

        pillIndicator.pivotX = targetPillW / 2f
        pillIndicator.pivotY = rowH / 2f

        if (!isDragging && !pillSpringX.isRunning) {
            val targetX = selectedIndex * (innerW / count.toFloat())
            pillIndicator.translationX = targetX
            updateTabTintsForPillPosition(targetX)
        }
        if (sizeChanged || lastPillBgHeight != rowH) {
            updatePillBackground()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val p = palette ?: return
        if (!floatingMode || width <= 0 || height <= 0) return

        val strokePx = dpFloat(1f)
        val halfStroke = strokePx / 2f
        rimRect.set(halfStroke, halfStroke, width - halfStroke, height - halfStroke)
        val cornerRadius = (height - strokePx) / 2f

        if (liquidGlassEnabled) {
            if (cachedRimHeight != height || cachedRimDark != p.isDark || !cachedRimLiquid) {
                val topHighlight = if (p.isDark) {
                    Color.argb(128, 255, 255, 255)
                } else {
                    Color.argb(235, 255, 255, 255)
                }
                val midColor = if (p.isDark) {
                    Color.argb(44, 255, 255, 255)
                } else {
                    Color.argb(110, 255, 255, 255)
                }
                val bottomEdge = if (p.isDark) {
                    ColorUtils.setAlphaComponent(p.outlineVariant, 140)
                } else {
                    ColorUtils.setAlphaComponent(p.outline, 72)
                }
                rimPaint.shader = LinearGradient(
                    0f, 0f, 0f, height.toFloat(),
                    intArrayOf(topHighlight, midColor, bottomEdge),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                rimPaint.strokeWidth = strokePx
                cachedRimHeight = height
                cachedRimDark = p.isDark
                cachedRimLiquid = true
            }
            canvas.drawRoundRect(rimRect, cornerRadius, cornerRadius, rimPaint)
        } else {
            if (cachedRimLiquid || cachedRimStrokeColor != p.outlineVariant) {
                rimPaint.shader = null
                rimPaint.color = p.outlineVariant
                rimPaint.strokeWidth = strokePx
                cachedRimLiquid = false
                cachedRimStrokeColor = p.outlineVariant
            }
            canvas.drawRoundRect(rimRect, cornerRadius, cornerRadius, rimPaint)
        }
    }

    // ==================== Interactive Tap & Horizontal Drag Physics ====================

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (tabSlots.isEmpty()) return super.onTouchEvent(event)

        val slotW = slotWidth()
        if (slotW <= 0f) return super.onTouchEvent(event)

        val contentLeft = contentFrame.paddingLeft.toFloat()
        val maxTranslationX = (tabSlots.size - 1) * slotW

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPointerDown = true
                isDragging = false
                downX = event.x
                downY = event.y

                val currentPillLeft = contentLeft + pillIndicator.translationX
                val currentPillRight = currentPillLeft + slotW
                dragGrabOffset = if (event.x in currentPillLeft..currentPillRight) {
                    event.x - currentPillLeft
                } else {
                    slotW / 2f
                }

                // Subtle press feedback immediately if touching the active pill
                if (event.x in currentPillLeft..currentPillRight) {
                    setPillLifted(true)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isPointerDown) return false
                val dx = event.x - downX
                val dy = event.y - downY

                if (!isDragging && abs(dx) > touchSlop && abs(dx) >= abs(dy) * 0.75f) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    pillSpringX.cancel()
                    setPillLifted(true)
                }

                if (isDragging) {
                    val rawX = event.x - contentLeft - dragGrabOffset
                    val clampedX = rawX.coerceIn(0f, maxTranslationX)
                    pillIndicator.translationX = clampedX
                    updateTabTintsForPillPosition(clampedX)

                    val newHover = nearestTabForPillX(clampedX, slotW)
                    if (newHover != hoveredIndex) {
                        hoveredIndex = newHover
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        updateTabTypefaces(hoveredIndex)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isPointerDown) return false
                isPointerDown = false
                parent?.requestDisallowInterceptTouchEvent(false)
                setPillLifted(false)

                val targetTab = if (isDragging) {
                    nearestTabForPillX(pillIndicator.translationX, slotW)
                } else {
                    performClick()
                    tabIndexForTouchX(event.x, contentLeft, slotW)
                }
                isDragging = false

                hoveredIndex = targetTab
                animatePillTo(targetTab * slotW)
                updateTabTypefaces(targetTab)

                if (targetTab != selectedIndex) {
                    selectedIndex = targetTab
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    onTabSelectedListener?.invoke(targetTab)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isPointerDown = false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                setPillLifted(false)

                hoveredIndex = selectedIndex
                animatePillTo(selectedIndex * slotW)
                updateTabTypefaces(selectedIndex)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun setPillLifted(lifted: Boolean) {
        if (isPillLifted == lifted) return
        isPillLifted = lifted
        val targetScale = if (lifted && floatingMode) PILL_LIFT_SCALE else 1f
        pillSpringScaleX.animateToFinalPosition(targetScale)
        pillSpringScaleY.animateToFinalPosition(targetScale)
        updatePillBackground()
    }

    private fun animatePillTo(targetX: Float) {
        pillSpringX.spring.finalPosition = targetX
        pillSpringX.animateToFinalPosition(targetX)
    }

    private fun slotWidth(): Float {
        if (tabSlots.isEmpty()) return 0f
        val innerW = contentFrame.width - contentFrame.paddingLeft - contentFrame.paddingRight
        return if (innerW > 0) innerW / tabSlots.size.toFloat() else 0f
    }

    private fun tabIndexForTouchX(touchX: Float, contentLeft: Float, slotW: Float): Int {
        val idx = ((touchX - contentLeft) / slotW).toInt()
        return idx.coerceIn(0, tabSlots.lastIndex)
    }

    private fun nearestTabForPillX(pillX: Float, slotW: Float): Int {
        val idx = ((pillX + slotW / 2f) / slotW).toInt()
        return idx.coerceIn(0, tabSlots.lastIndex)
    }

    private fun updateTabTintsForPillPosition(pillX: Float) {
        val p = palette ?: return
        val slotW = slotWidth()
        if (slotW <= 0f) {
            updateTabTintsForIndex(selectedIndex)
            return
        }

        val pillCenter = pillX + slotW / 2f
        val activeColor = p.onSecondaryContainer
        val inactiveColor = p.onSurfaceVariant

        tabSlots.forEachIndexed { idx, slot ->
            val slotCenter = idx * slotW + slotW / 2f
            val dist = abs(pillCenter - slotCenter) / slotW
            val weight = (1f - dist).coerceIn(0f, 1f)
            val blended = ColorUtils.blendARGB(inactiveColor, activeColor, weight)
            ImageViewCompat.setImageTintList(slot.icon, ColorStateList.valueOf(blended))
            slot.label.setTextColor(blended)
            slot.label.setTypeface(null, if (weight >= 0.5f) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateTabTintsForIndex(activeIdx: Int) {
        val p = palette ?: return
        tabSlots.forEachIndexed { idx, slot ->
            val active = idx == activeIdx
            val color = if (active) p.onSecondaryContainer else p.onSurfaceVariant
            ImageViewCompat.setImageTintList(slot.icon, ColorStateList.valueOf(color))
            slot.label.setTextColor(color)
            slot.label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun updateTabTypefaces(activeIdx: Int) {
        tabSlots.forEachIndexed { idx, slot ->
            slot.label.setTypeface(null, if (idx == activeIdx) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    // ==================== Real-Time Backdrop Blur Capture ====================

    private fun captureBackdropIntoBitmap() {
        if (isCapturingBackdrop) return
        val src = blurSourceView ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || src.width <= 0 || src.height <= 0) return

        val bmpW = (w * BLUR_DOWNSCALE_FACTOR).toInt().coerceAtLeast(1)
        val bmpH = (h * BLUR_DOWNSCALE_FACTOR).toInt().coerceAtLeast(1)

        var bmp = blurBitmap
        var newBitmapCreated = false
        if (bmp == null || bmp.isRecycled || bmp.width != bmpW || bmp.height != bmpH) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            blurBitmap = bmp
            blurCanvas = Canvas(bmp)
            newBitmapCreated = true
        }
        val canvas = blurCanvas ?: return

        getLocationInWindow(ownLoc)
        src.getLocationInWindow(srcLoc)
        val offsetX = (ownLoc[0] - srcLoc[0]).toFloat()
        val offsetY = (ownLoc[1] - srcLoc[1]).toFloat()

        isCapturingBackdrop = true
        try {
            bmp.eraseColor(palette?.surface ?: Color.TRANSPARENT)
            val saveCount = canvas.save()
            canvas.scale(BLUR_DOWNSCALE_FACTOR, BLUR_DOWNSCALE_FACTOR)
            canvas.translate(-offsetX, -offsetY)
            // Safe capture: blurSourceView is a sibling layer below this bar (never contains us)
            runCatching { src.draw(canvas) }
            canvas.restoreToCount(saveCount)

            selfInvalidatedBackdrop = true
            if (newBitmapCreated) {
                backdropBlurView.setImageBitmap(bmp)
            } else {
                backdropBlurView.invalidate()
            }
        } finally {
            isCapturingBackdrop = false
        }
    }

    private fun syncPreDrawListener() {
        if (isAttachedToWindow && isBackdropBlurActive()) {
            attachPreDrawListener()
        } else {
            detachPreDrawListener()
        }
    }

    private fun attachPreDrawListener() {
        if (preDrawAttached) return
        val vto = blurSourceView?.viewTreeObserver ?: return
        if (vto.isAlive) {
            vto.addOnPreDrawListener(preDrawListener)
            preDrawAttached = true
        }
    }

    private fun detachPreDrawListener() {
        if (!preDrawAttached) return
        val vto = blurSourceView?.viewTreeObserver
        if (vto != null && vto.isAlive) {
            vto.removeOnPreDrawListener(preDrawListener)
        }
        preDrawAttached = false
    }

    private fun releaseBlurBitmap() {
        backdropBlurView.setImageDrawable(null)
        blurBitmap?.let {
            if (!it.isRecycled) it.recycle()
        }
        blurBitmap = null
        blurCanvas = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPreDrawListener()
        refreshBackdropBlur()
    }

    override fun onDetachedFromWindow() {
        detachPreDrawListener()
        pillSpringX.cancel()
        pillSpringScaleX.cancel()
        pillSpringScaleY.cancel()
        releaseBlurBitmap()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) {
            if (visibility == View.VISIBLE) {
                syncPreDrawListener()
                refreshBackdropBlur()
            } else {
                detachPreDrawListener()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dpFloat(value: Float): Float = value * resources.displayMetrics.density

    companion object {
        private const val BLUR_DOWNSCALE_FACTOR = 0.2f
        private const val PILL_SPRING_STIFFNESS = 550f
        private const val PILL_SPRING_DAMPING = 0.72f
        private const val PILL_LIFT_SCALE = 1.07f
    }
}
