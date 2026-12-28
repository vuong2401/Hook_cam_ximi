// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 vuong2401 (https://github.com/vuong2401/Hook_cam_ximi)

package io.github.camexifspoofer.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Android View for interactive pan/zoom cropping locked to the device screen aspect ratio.
 * Zero external dependencies; guarantees the image always covers the crop frame with no black gaps.
 */
class CropImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class CropSnapshot(
        val bitmap: Bitmap,
        val imageMatrix: Matrix,
        val cropRect: RectF
    )

    companion object {
        private const val MAX_ZOOM_FACTOR = 5f
        private const val RESET_ANIM_DURATION_MS = 200L

        fun renderCroppedBitmap(snapshot: CropSnapshot, maxLongEdgePx: Int = 2160): Bitmap? {
            val bmp = snapshot.bitmap
            if (bmp.isRecycled || snapshot.cropRect.isEmpty) return null

            val inverse = Matrix()
            if (!snapshot.imageMatrix.invert(inverse)) return null

            val mappedCrop = RectF()
            inverse.mapRect(mappedCrop, snapshot.cropRect)

            val left = mappedCrop.left.roundToInt().coerceIn(0, bmp.width - 1)
            val top = mappedCrop.top.roundToInt().coerceIn(0, bmp.height - 1)
            val width = mappedCrop.width().roundToInt().coerceIn(1, bmp.width - left)
            val height = mappedCrop.height().roundToInt().coerceIn(1, bmp.height - top)

            val cropped = Bitmap.createBitmap(bmp, left, top, width, height)
            val longEdge = maxOf(cropped.width, cropped.height)
            if (longEdge <= maxLongEdgePx) return cropped

            val ratio = maxLongEdgePx.toFloat() / longEdge.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                cropped,
                (cropped.width * ratio).roundToInt().coerceAtLeast(1),
                (cropped.height * ratio).roundToInt().coerceAtLeast(1),
                true
            )
            if (scaled !== cropped && cropped !== bmp) {
                cropped.recycle()
            }
            return scaled
        }
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density

    private var bitmap: Bitmap? = null
    private val imageMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val bmpRect = RectF()
    private val mappedBounds = RectF()
    private val cropRect = RectF()
    private val overlayPath = Path().apply { fillType = Path.FillType.EVEN_ODD }

    private var cropAspectRatio: Float = run {
        val dm = resources.displayMetrics
        if (dm.heightPixels > 0) dm.widthPixels.toFloat() / dm.heightPixels.toFloat() else 9f / 19.5f
    }
    private var safeTopInsetPx: Int = 0
    private var safeBottomInsetPx: Int = 0

    private var minScale = 1f
    private var maxScale = 5f
    private var hasInitializedMatrix = false

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isInteracting = false
    private var resetAnimator: ValueAnimator? = null

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A6000000")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.SQUARE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val cornerArmPx = dp(20f)

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                cancelResetAnimation()
                setInteracting(true)
                return bitmap != null
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (bitmap == null || cropRect.isEmpty) return false
                val currentScale = getCurrentScale()
                if (currentScale <= 0f) return false

                val targetScale = (currentScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                val safeFactor = targetScale / currentScale
                imageMatrix.postScale(safeFactor, safeFactor, detector.focusX, detector.focusY)
                clampMatrix()
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (bitmap == null || cropRect.isEmpty) return false
                resetToFit(animate = true)
                return true
            }
        }
    )

    fun setCropAspectRatio(aspectRatio: Float) {
        if (aspectRatio <= 0f || !aspectRatio.isFinite()) return
        if (kotlin.math.abs(cropAspectRatio - aspectRatio) < 0.001f) return
        cropAspectRatio = aspectRatio
        if (width > 0 && height > 0) {
            updateCropRect(width, height)
            if (bitmap != null) {
                resetToFit(animate = false)
            }
            invalidate()
        }
    }

    fun setSafeAreaInsets(topInsetPx: Int, bottomInsetPx: Int) {
        if (safeTopInsetPx == topInsetPx && safeBottomInsetPx == bottomInsetPx) return
        safeTopInsetPx = topInsetPx.coerceAtLeast(0)
        safeBottomInsetPx = bottomInsetPx.coerceAtLeast(0)
        if (width > 0 && height > 0) {
            updateCropRect(width, height)
            if (bitmap != null) {
                if (!hasInitializedMatrix) {
                    resetToFit(animate = false)
                } else {
                    recomputeScaleBounds()
                    clampMatrix()
                }
            }
            invalidate()
        }
    }

    fun setImageBitmap(bmp: Bitmap?) {
        cancelResetAnimation()
        bitmap = bmp
        hasInitializedMatrix = false
        if (bmp != null) {
            bmpRect.set(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
            if (!cropRect.isEmpty) {
                resetToFit(animate = false)
            }
        } else {
            bmpRect.setEmpty()
            imageMatrix.reset()
        }
        invalidate()
    }

    fun resetToFit(animate: Boolean = true) {
        val bmp = bitmap ?: return
        if (cropRect.isEmpty || bmp.width <= 0 || bmp.height <= 0) return

        cancelResetAnimation()
        recomputeScaleBounds()

        val targetScale = minScale
        val targetTx = cropRect.centerX() - (bmp.width * targetScale) / 2f
        val targetTy = cropRect.centerY() - (bmp.height * targetScale) / 2f

        if (!animate || !hasInitializedMatrix) {
            imageMatrix.reset()
            imageMatrix.postScale(targetScale, targetScale)
            imageMatrix.postTranslate(targetTx, targetTy)
            hasInitializedMatrix = true
            clampMatrix()
            invalidate()
            return
        }

        imageMatrix.getValues(matrixValues)
        val startScale = matrixValues[Matrix.MSCALE_X]
        val startTx = matrixValues[Matrix.MTRANS_X]
        val startTy = matrixValues[Matrix.MTRANS_Y]

        resetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = RESET_ANIM_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val s = startScale + (targetScale - startScale) * f
                val tx = startTx + (targetTx - startTx) * f
                val ty = startTy + (targetTy - startTy) * f
                imageMatrix.reset()
                imageMatrix.postScale(s, s)
                imageMatrix.postTranslate(tx, ty)
                clampMatrix()
                invalidate()
            }
            start()
        }
    }

    /**
     * Captures an immutable snapshot on the main thread so cropping can run safely on a worker thread.
     */
    fun captureCropSnapshot(): CropSnapshot? {
        val bmp = bitmap ?: return null
        if (bmp.isRecycled || cropRect.isEmpty || !hasInitializedMatrix) return null
        return CropSnapshot(
            bitmap = bmp,
            imageMatrix = Matrix(imageMatrix),
            cropRect = RectF(cropRect)
        )
    }

    fun exportCroppedBitmap(maxLongEdgePx: Int = 2160): Bitmap? {
        val snapshot = captureCropSnapshot() ?: return null
        return renderCroppedBitmap(snapshot, maxLongEdgePx)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val prevRect = RectF(cropRect)
        updateCropRect(w, h)

        if (bitmap != null) {
            val sizeChangedMeaningfully = !hasInitializedMatrix ||
                kotlin.math.abs(prevRect.width() - cropRect.width()) > 1f ||
                kotlin.math.abs(prevRect.height() - cropRect.height()) > 1f
            if (sizeChangedMeaningfully) {
                resetToFit(animate = false)
            } else {
                recomputeScaleBounds()
                clampMatrix()
            }
        }
    }

    override fun onDetachedFromWindow() {
        cancelResetAnimation()
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null || cropRect.isEmpty) return false

        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelResetAnimation()
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
                setInteracting(true)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelResetAnimation()
                setInteracting(true)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        val dx = x - lastTouchX
                        val dy = y - lastTouchY
                        imageMatrix.postTranslate(dx, dy)
                        clampMatrix()
                        lastTouchX = x
                        lastTouchY = y
                        invalidate()
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val upIndex = event.actionIndex
                val upPointerId = event.getPointerId(upIndex)
                val newIndex = if (upIndex == 0) 1 else 0
                if (newIndex < event.pointerCount) {
                    if (upPointerId == activePointerId) {
                        activePointerId = event.getPointerId(newIndex)
                    }
                    val trackedIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: newIndex
                    activePointerId = event.getPointerId(trackedIdx)
                    lastTouchX = event.getX(trackedIdx)
                    lastTouchY = event.getY(trackedIdx)
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                setInteracting(false)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)

        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            canvas.drawBitmap(bmp, imageMatrix, bitmapPaint)
        }

        if (cropRect.isEmpty) return

        // Semi-transparent overlay outside the crop frame using EVEN_ODD fill rule
        overlayPath.reset()
        overlayPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        overlayPath.addRect(cropRect, Path.Direction.CW)
        canvas.drawPath(overlayPath, scrimPaint)

        // 3x3 rule-of-thirds grid only while interacting
        if (isInteracting) {
            val thirdW = cropRect.width() / 3f
            val thirdH = cropRect.height() / 3f
            for (i in 1..2) {
                val gx = cropRect.left + thirdW * i
                canvas.drawLine(gx, cropRect.top, gx, cropRect.bottom, gridPaint)
                val gy = cropRect.top + thirdH * i
                canvas.drawLine(cropRect.left, gy, cropRect.right, gy, gridPaint)
            }
        }

        // Crisp 1.5dp white frame border
        canvas.drawRect(cropRect, borderPaint)

        // L-shaped 3dp corner brackets
        val arm = min(cornerArmPx, min(cropRect.width(), cropRect.height()) * 0.25f)
        val l = cropRect.left
        val t = cropRect.top
        val r = cropRect.right
        val b = cropRect.bottom

        // Top-left
        canvas.drawLine(l, t, l + arm, t, cornerPaint)
        canvas.drawLine(l, t, l, t + arm, cornerPaint)
        // Top-right
        canvas.drawLine(r - arm, t, r, t, cornerPaint)
        canvas.drawLine(r, t, r, t + arm, cornerPaint)
        // Bottom-left
        canvas.drawLine(l, b, l + arm, b, cornerPaint)
        canvas.drawLine(l, b - arm, l, b, cornerPaint)
        // Bottom-right
        canvas.drawLine(r - arm, b, r, b, cornerPaint)
        canvas.drawLine(r, b - arm, r, b, cornerPaint)
    }

    private fun updateCropRect(viewW: Int, viewH: Int) {
        val padH = dp(24f)
        val padTop = max(dp(88f), safeTopInsetPx + dp(64f))
        val padBottom = max(dp(120f), safeBottomInsetPx + dp(96f))

        val availW = (viewW - padH * 2f).coerceAtLeast(1f)
        val availH = (viewH - padTop - padBottom).coerceAtLeast(1f)

        val targetW: Float
        val targetH: Float
        if (availW / availH > cropAspectRatio) {
            targetH = availH
            targetW = targetH * cropAspectRatio
        } else {
            targetW = availW
            targetH = targetW / cropAspectRatio
        }

        val left = (viewW - targetW) / 2f
        val top = padTop + (availH - targetH) / 2f
        cropRect.set(left, top, left + targetW, top + targetH)
    }

    private fun recomputeScaleBounds() {
        val bmp = bitmap ?: return
        if (cropRect.isEmpty || bmp.width <= 0 || bmp.height <= 0) return
        minScale = max(cropRect.width() / bmp.width.toFloat(), cropRect.height() / bmp.height.toFloat())
        maxScale = minScale * MAX_ZOOM_FACTOR
    }

    private fun getCurrentScale(): Float {
        imageMatrix.getValues(matrixValues)
        return matrixValues[Matrix.MSCALE_X]
    }

    private fun clampMatrix() {
        val bmp = bitmap ?: return
        if (cropRect.isEmpty) return

        val curScale = getCurrentScale()
        if (curScale < minScale && curScale > 0f) {
            val fix = minScale / curScale
            imageMatrix.postScale(fix, fix, cropRect.centerX(), cropRect.centerY())
        }

        bmpRect.set(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat())
        imageMatrix.mapRect(mappedBounds, bmpRect)

        val dx = when {
            mappedBounds.width() <= cropRect.width() -> cropRect.centerX() - mappedBounds.centerX()
            mappedBounds.left > cropRect.left -> cropRect.left - mappedBounds.left
            mappedBounds.right < cropRect.right -> cropRect.right - mappedBounds.right
            else -> 0f
        }
        val dy = when {
            mappedBounds.height() <= cropRect.height() -> cropRect.centerY() - mappedBounds.centerY()
            mappedBounds.top > cropRect.top -> cropRect.top - mappedBounds.top
            mappedBounds.bottom < cropRect.bottom -> cropRect.bottom - mappedBounds.bottom
            else -> 0f
        }

        if (dx != 0f || dy != 0f) {
            imageMatrix.postTranslate(dx, dy)
        }
    }

    private fun setInteracting(interacting: Boolean) {
        if (isInteracting == interacting) return
        isInteracting = interacting
        invalidate()
    }

    private fun cancelResetAnimation() {
        resetAnimator?.cancel()
        resetAnimator = null
    }
}
