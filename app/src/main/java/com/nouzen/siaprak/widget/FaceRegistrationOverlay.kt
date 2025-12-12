package com.nouzen.siaprak.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import com.nouzen.siaprak.R

/**
 * Face Registration Overlay - Clean and modern design
 */
class FaceRegistrationOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val overlayPaint = Paint().apply {
        color = Color.parseColor("#CC000000")
        style = Paint.Style.FILL
    }

    private val outerRingPaint = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
        isAntiAlias = true
        alpha = 100
    }

    private val mainRingPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }

    private val dashPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
        color = Color.WHITE
        alpha = 150
        pathEffect = DashPathEffect(floatArrayOf(20f, 15f), 0f)
    }

    private val progressPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }

    private val innerGuidePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
        color = Color.WHITE
        alpha = 80
    }

    private var circleRadius = 0f
    private var centerX = 0f
    private var centerY = 0f
    
    private var isFaceDetected = false
    private var isCapturing = false
    private var isSuccess = false
    private var currentStep = 0
    private val totalSteps = 5
    
    private var pulseScale = 1f
    private var captureProgress = 0f

    private val colorDefault = Color.WHITE
    private val colorDetected = ContextCompat.getColor(context, R.color.accent)
    private val colorSuccess = ContextCompat.getColor(context, R.color.attendance_present)

    private val pulseAnimator = ValueAnimator.ofFloat(1f, 1.03f, 1f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { 
            pulseScale = it.animatedValue as Float
            invalidate()
        }
    }

    private val captureAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1500
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            captureProgress = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f - h * 0.05f
        circleRadius = minOf(w, h) * 0.34f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val currentRadius = circleRadius * pulseScale

        // Overlay with hole
        drawOverlay(canvas, currentRadius)

        // Outer dashed ring
        drawDashedRing(canvas, currentRadius + 25)

        // Main ring
        drawMainRing(canvas, currentRadius)

        // Inner guide circle
        drawInnerGuide(canvas, currentRadius * 0.85f)

        // Step progress arc
        drawStepProgress(canvas, currentRadius + 15)

        // Capture progress
        if (isCapturing && captureProgress > 0) {
            drawCaptureProgress(canvas, currentRadius)
        }

        // Face guide markers
        drawFaceGuides(canvas, currentRadius)

        // Success indicator
        if (isSuccess) {
            drawSuccessRing(canvas, currentRadius)
        }
    }

    private fun drawOverlay(canvas: Canvas, radius: Float) {
        val path = Path().apply {
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addCircle(centerX, centerY, radius + 30, Path.Direction.CCW)
        }
        canvas.drawPath(path, overlayPaint)
    }

    private fun drawDashedRing(canvas: Canvas, radius: Float) {
        canvas.drawCircle(centerX, centerY, radius, dashPaint)
    }

    private fun drawMainRing(canvas: Canvas, radius: Float) {
        val color = when {
            isSuccess -> colorSuccess
            isFaceDetected -> colorDetected
            else -> colorDefault
        }
        mainRingPaint.color = color
        canvas.drawCircle(centerX, centerY, radius, mainRingPaint)
    }

    private fun drawInnerGuide(canvas: Canvas, radius: Float) {
        canvas.drawCircle(centerX, centerY, radius, innerGuidePaint)
    }

    private fun drawStepProgress(canvas: Canvas, radius: Float) {
        if (currentStep == 0 && !isFaceDetected) return

        val completedAngle = (currentStep.toFloat() / totalSteps) * 360f
        
        progressPaint.color = colorSuccess
        val rect = RectF(
            centerX - radius,
            centerY - radius,
            centerX + radius,
            centerY + radius
        )
        canvas.drawArc(rect, -90f, completedAngle, false, progressPaint)
    }

    private fun drawCaptureProgress(canvas: Canvas, radius: Float) {
        val capturePaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            color = colorDetected
        }
        
        val rect = RectF(
            centerX - radius - 5,
            centerY - radius - 5,
            centerX + radius + 5,
            centerY + radius + 5
        )
        canvas.drawArc(rect, -90f, captureProgress, false, capturePaint)
    }

    private fun drawFaceGuides(canvas: Canvas, radius: Float) {
        val guidePaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            color = if (isFaceDetected) colorDetected else Color.WHITE
            alpha = 180
        }

        val guideLength = 25f
        val offset = radius * 0.6f

        // Top markers
        canvas.drawLine(centerX - offset, centerY - radius + 10, 
            centerX - offset, centerY - radius + 10 + guideLength, guidePaint)
        canvas.drawLine(centerX + offset, centerY - radius + 10, 
            centerX + offset, centerY - radius + 10 + guideLength, guidePaint)

        // Side markers
        canvas.drawLine(centerX - radius + 10, centerY - offset * 0.5f,
            centerX - radius + 10 + guideLength, centerY - offset * 0.5f, guidePaint)
        canvas.drawLine(centerX + radius - 10, centerY - offset * 0.5f,
            centerX + radius - 10 - guideLength, centerY - offset * 0.5f, guidePaint)

        // Bottom markers (for chin)
        canvas.drawLine(centerX - offset * 0.6f, centerY + radius - 15,
            centerX - offset * 0.6f, centerY + radius - 15 - guideLength, guidePaint)
        canvas.drawLine(centerX + offset * 0.6f, centerY + radius - 15,
            centerX + offset * 0.6f, centerY + radius - 15 - guideLength, guidePaint)

        // Center crosshair (small)
        if (!isSuccess) {
            val crossSize = 12f
            canvas.drawLine(centerX - crossSize, centerY, centerX + crossSize, centerY, guidePaint)
            canvas.drawLine(centerX, centerY - crossSize, centerX, centerY + crossSize, guidePaint)
        }
    }

    private fun drawSuccessRing(canvas: Canvas, radius: Float) {
        val successPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 12f
            isAntiAlias = true
            color = colorSuccess
        }
        canvas.drawCircle(centerX, centerY, radius, successPaint)

        // Checkmark
        val checkPaint = Paint().apply {
            color = colorSuccess
            style = Paint.Style.STROKE
            strokeWidth = 10f
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        
        val size = 50f
        val path = Path().apply {
            moveTo(centerX - size, centerY)
            lineTo(centerX - size/3, centerY + size/2)
            lineTo(centerX + size, centerY - size/2)
        }
        canvas.drawPath(path, checkPaint)
    }

    fun setFaceDetected(detected: Boolean) {
        if (isFaceDetected != detected) {
            isFaceDetected = detected
            if (detected && !pulseAnimator.isRunning) {
                pulseAnimator.start()
            } else if (!detected) {
                pulseAnimator.cancel()
                pulseScale = 1f
            }
            invalidate()
        }
    }

    fun setCapturing(capturing: Boolean) {
        isCapturing = capturing
        if (capturing) {
            captureAnimator.start()
        } else {
            captureAnimator.cancel()
            captureProgress = 0f
        }
        invalidate()
    }

    fun setCurrentStep(step: Int) {
        currentStep = step.coerceIn(0, totalSteps)
        invalidate()
    }

    fun setSuccess(success: Boolean) {
        isSuccess = success
        if (success) {
            pulseAnimator.cancel()
            captureAnimator.cancel()
            pulseScale = 1f
        }
        invalidate()
    }

    fun reset() {
        isFaceDetected = false
        isCapturing = false
        isSuccess = false
        captureProgress = 0f
        pulseScale = 1f
        pulseAnimator.cancel()
        captureAnimator.cancel()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnimator.cancel()
        captureAnimator.cancel()
    }
}
