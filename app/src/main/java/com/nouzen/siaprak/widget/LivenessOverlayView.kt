package com.nouzen.siaprak.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.nouzen.siaprak.R

/**
 * Interactive liveness overlay with beautiful animations
 */
class LivenessOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class FaceDirection {
        CENTER, LEFT, RIGHT, UP, DOWN
    }

    // Paints
    private val overlayPaint = Paint().apply {
        color = Color.parseColor("#CC000000")
        style = Paint.Style.FILL
    }

    private val outerRingPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    private val mainRingPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 8f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }

    private val glowPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 20f
        isAntiAlias = true
        maskFilter = BlurMaskFilter(25f, BlurMaskFilter.Blur.NORMAL)
    }

    private val scanLinePaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        isAntiAlias = true
    }

    private val cornerPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
        strokeCap = Paint.Cap.ROUND
    }

    private val arrowPaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private var circleRadius = 0f
    private var centerX = 0f
    private var centerY = 0f
    
    private var currentDirection = FaceDirection.CENTER
    private var isFaceDetected = false
    private var isDetecting = false
    private var isSuccess = false
    
    // Animation values
    private var pulseScale = 1f
    private var rotationAngle = 0f
    private var scanLineY = 0f
    private var progressAngle = 0f
    private var glowAlpha = 0.5f

    // Colors
    private val colorIdle = Color.parseColor("#FFFFFF")
    private val colorDetecting = ContextCompat.getColor(context, R.color.accent)
    private val colorSuccess = ContextCompat.getColor(context, R.color.attendance_present)
    private val colorWarning = Color.parseColor("#FFA726")

    // Animators
    private val pulseAnimator = ValueAnimator.ofFloat(1f, 1.05f, 1f).apply {
        duration = 1500
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { 
            pulseScale = it.animatedValue as Float
            invalidate()
        }
    }

    private val rotationAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 3000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            rotationAngle = it.animatedValue as Float
            invalidate()
        }
    }

    private val scanAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2000
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            scanLineY = it.animatedValue as Float
            invalidate()
        }
    }

    private val progressAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1500
        addUpdateListener {
            progressAngle = it.animatedValue as Float
            invalidate()
        }
    }

    private val glowAnimator = ValueAnimator.ofFloat(0.3f, 0.8f, 0.3f).apply {
        duration = 1200
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            glowAlpha = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // Required for blur mask
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f - h * 0.05f
        circleRadius = minOf(w, h) * 0.35f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val currentRadius = circleRadius * pulseScale

        // Draw overlay with hole
        drawOverlayWithHole(canvas, currentRadius)

        // Draw glow effect when detecting
        if (isFaceDetected || isSuccess) {
            drawGlowEffect(canvas, currentRadius)
        }

        // Draw outer decorative ring
        drawOuterRing(canvas, currentRadius)

        // Draw main ring
        drawMainRing(canvas, currentRadius)

        // Draw corner accents
        drawCornerAccents(canvas, currentRadius)

        // Draw scan line effect when detecting
        if (isDetecting && !isSuccess) {
            drawScanLine(canvas, currentRadius)
        }

        // Draw progress arc
        if (isDetecting && progressAngle > 0 && !isSuccess) {
            drawProgressArc(canvas, currentRadius)
        }

        // Draw direction indicator
        if (!isSuccess && currentDirection != FaceDirection.CENTER) {
            drawDirectionArrow(canvas, currentRadius)
        }

        // Draw success animation
        if (isSuccess) {
            drawSuccessCheckmark(canvas)
        }

        // Draw center indicator
        if (currentDirection == FaceDirection.CENTER && !isSuccess) {
            drawCenterIndicator(canvas)
        }
    }

    private fun drawOverlayWithHole(canvas: Canvas, radius: Float) {
        val path = Path().apply {
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addCircle(centerX, centerY, radius + 30, Path.Direction.CCW)
        }
        canvas.drawPath(path, overlayPaint)
    }

    private fun drawGlowEffect(canvas: Canvas, radius: Float) {
        val color = if (isSuccess) colorSuccess else colorDetecting
        glowPaint.color = Color.argb((glowAlpha * 255).toInt(), 
            Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawCircle(centerX, centerY, radius, glowPaint)
    }

    private fun drawOuterRing(canvas: Canvas, radius: Float) {
        outerRingPaint.color = Color.argb(80, 255, 255, 255)
        canvas.drawCircle(centerX, centerY, radius + 15, outerRingPaint)
    }

    private fun drawMainRing(canvas: Canvas, radius: Float) {
        val color = when {
            isSuccess -> colorSuccess
            isFaceDetected -> colorDetecting
            else -> colorIdle
        }
        mainRingPaint.color = color
        canvas.drawCircle(centerX, centerY, radius, mainRingPaint)
    }

    private fun drawCornerAccents(canvas: Canvas, radius: Float) {
        val color = when {
            isSuccess -> colorSuccess
            isFaceDetected -> colorDetecting
            else -> colorIdle
        }
        cornerPaint.color = color

        val accentLength = 40f
        val positions = listOf(
            floatArrayOf(centerX - radius * 0.7f, centerY - radius * 0.7f), // Top-left
            floatArrayOf(centerX + radius * 0.7f, centerY - radius * 0.7f), // Top-right
            floatArrayOf(centerX - radius * 0.7f, centerY + radius * 0.7f), // Bottom-left
            floatArrayOf(centerX + radius * 0.7f, centerY + radius * 0.7f)  // Bottom-right
        )

        // Top-left corner
        canvas.drawLine(positions[0][0], positions[0][1], 
            positions[0][0] + accentLength, positions[0][1], cornerPaint)
        canvas.drawLine(positions[0][0], positions[0][1], 
            positions[0][0], positions[0][1] + accentLength, cornerPaint)

        // Top-right corner
        canvas.drawLine(positions[1][0], positions[1][1], 
            positions[1][0] - accentLength, positions[1][1], cornerPaint)
        canvas.drawLine(positions[1][0], positions[1][1], 
            positions[1][0], positions[1][1] + accentLength, cornerPaint)

        // Bottom-left corner
        canvas.drawLine(positions[2][0], positions[2][1], 
            positions[2][0] + accentLength, positions[2][1], cornerPaint)
        canvas.drawLine(positions[2][0], positions[2][1], 
            positions[2][0], positions[2][1] - accentLength, cornerPaint)

        // Bottom-right corner
        canvas.drawLine(positions[3][0], positions[3][1], 
            positions[3][0] - accentLength, positions[3][1], cornerPaint)
        canvas.drawLine(positions[3][0], positions[3][1], 
            positions[3][0], positions[3][1] - accentLength, cornerPaint)
    }

    private fun drawScanLine(canvas: Canvas, radius: Float) {
        val y = centerY - radius + (radius * 2 * scanLineY)
        val halfWidth = kotlin.math.sqrt((radius * radius - (y - centerY) * (y - centerY)).coerceAtLeast(0f))
        
        if (halfWidth > 0) {
            val gradient = LinearGradient(
                centerX - halfWidth, y, centerX + halfWidth, y,
                intArrayOf(Color.TRANSPARENT, colorDetecting, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            scanLinePaint.shader = gradient
            canvas.drawLine(centerX - halfWidth, y, centerX + halfWidth, y, scanLinePaint)
        }
    }

    private fun drawProgressArc(canvas: Canvas, radius: Float) {
        val progressPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 10f
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            color = colorSuccess
        }
        
        val rect = RectF(
            centerX - radius - 20,
            centerY - radius - 20,
            centerX + radius + 20,
            centerY + radius + 20
        )
        canvas.drawArc(rect, -90f, progressAngle, false, progressPaint)
    }

    private fun drawDirectionArrow(canvas: Canvas, radius: Float) {
        val arrowSize = 50f
        val arrowDistance = radius + 70f
        
        arrowPaint.color = if (isFaceDetected) colorDetecting else colorIdle
        
        val path = Path()
        
        when (currentDirection) {
            FaceDirection.LEFT -> {
                val ax = centerX - arrowDistance
                val ay = centerY
                path.moveTo(ax - arrowSize/2, ay)
                path.lineTo(ax + arrowSize/3, ay - arrowSize/2)
                path.lineTo(ax + arrowSize/3, ay + arrowSize/2)
                path.close()
            }
            FaceDirection.RIGHT -> {
                val ax = centerX + arrowDistance
                val ay = centerY
                path.moveTo(ax + arrowSize/2, ay)
                path.lineTo(ax - arrowSize/3, ay - arrowSize/2)
                path.lineTo(ax - arrowSize/3, ay + arrowSize/2)
                path.close()
            }
            FaceDirection.UP -> {
                val ax = centerX
                val ay = centerY - arrowDistance
                path.moveTo(ax, ay - arrowSize/2)
                path.lineTo(ax - arrowSize/2, ay + arrowSize/3)
                path.lineTo(ax + arrowSize/2, ay + arrowSize/3)
                path.close()
            }
            FaceDirection.DOWN -> {
                val ax = centerX
                val ay = centerY + arrowDistance
                path.moveTo(ax, ay + arrowSize/2)
                path.lineTo(ax - arrowSize/2, ay - arrowSize/3)
                path.lineTo(ax + arrowSize/2, ay - arrowSize/3)
                path.close()
            }
            else -> {}
        }
        
        canvas.drawPath(path, arrowPaint)
    }

    private fun drawSuccessCheckmark(canvas: Canvas) {
        val checkPaint = Paint().apply {
            color = colorSuccess
            style = Paint.Style.STROKE
            strokeWidth = 14f
            isAntiAlias = true
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        
        val size = 70f
        val path = Path().apply {
            moveTo(centerX - size, centerY)
            lineTo(centerX - size/3, centerY + size/2)
            lineTo(centerX + size, centerY - size/2)
        }
        canvas.drawPath(path, checkPaint)
    }

    private fun drawCenterIndicator(canvas: Canvas) {
        val color = if (isFaceDetected) colorDetecting else colorIdle
        
        // Draw crosshair
        val crossPaint = Paint().apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 3f
            isAntiAlias = true
        }
        
        val crossSize = 20f
        canvas.drawLine(centerX - crossSize, centerY, centerX + crossSize, centerY, crossPaint)
        canvas.drawLine(centerX, centerY - crossSize, centerX, centerY + crossSize, crossPaint)
        
        // Draw center dot
        val dotPaint = Paint().apply {
            this.color = color
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        canvas.drawCircle(centerX, centerY, 8f, dotPaint)
    }

    fun setDirection(direction: FaceDirection) {
        currentDirection = direction
        invalidate()
    }

    fun setFaceDetected(detected: Boolean) {
        if (isFaceDetected != detected) {
            isFaceDetected = detected
            if (detected) {
                if (!pulseAnimator.isRunning) pulseAnimator.start()
                if (!glowAnimator.isRunning) glowAnimator.start()
            } else {
                pulseAnimator.cancel()
                glowAnimator.cancel()
                pulseScale = 1f
                glowAlpha = 0.5f
            }
            invalidate()
        }
    }

    fun setDetecting(detecting: Boolean) {
        if (isDetecting != detecting) {
            isDetecting = detecting
            if (detecting) {
                if (!scanAnimator.isRunning) scanAnimator.start()
                progressAnimator.start()
            } else {
                scanAnimator.cancel()
                progressAnimator.cancel()
                progressAngle = 0f
                scanLineY = 0f
            }
            invalidate()
        }
    }

    fun setSuccess(success: Boolean) {
        isSuccess = success
        if (success) {
            pulseAnimator.cancel()
            rotationAnimator.cancel()
            scanAnimator.cancel()
            glowAnimator.cancel()
            progressAnimator.cancel()
            pulseScale = 1f
        }
        invalidate()
    }

    fun reset() {
        isDetecting = false
        isFaceDetected = false
        isSuccess = false
        progressAngle = 0f
        pulseScale = 1f
        scanLineY = 0f
        rotationAngle = 0f
        glowAlpha = 0.5f
        
        pulseAnimator.cancel()
        rotationAnimator.cancel()
        scanAnimator.cancel()
        glowAnimator.cancel()
        progressAnimator.cancel()
        
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnimator.cancel()
        rotationAnimator.cancel()
        scanAnimator.cancel()
        glowAnimator.cancel()
        progressAnimator.cancel()
    }
}
