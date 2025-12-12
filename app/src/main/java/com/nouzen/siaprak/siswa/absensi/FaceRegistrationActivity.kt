package com.nouzen.siaprak.siswa.absensi

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.firebase.firestore.FirebaseFirestore
import com.google.mlkit.vision.face.Face
import com.nouzen.siaprak.R
import com.nouzen.siaprak.utils.BrightnessHelper
import com.nouzen.siaprak.widget.FaceRegistrationOverlay
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FaceRegistrationActivity - Realtime face registration with 5 photos
 */
class FaceRegistrationActivity : AppCompatActivity() {

    enum class FaceAction {
        NORMAL, BLINK, SMILE, MOUTH_OPEN, EYES_WIDE
    }

    private lateinit var previewView: PreviewView
    private lateinit var registrationOverlay: FaceRegistrationOverlay
    private lateinit var tvProgress: TextView
    private lateinit var tvInstruction: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnCancel: MaterialButton
    private lateinit var progressBar: ProgressBar
    private lateinit var dots: List<View>

    private val db = FirebaseFirestore.getInstance()
    private lateinit var faceRecognitionManager: FaceRecognitionManager
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var studentId: String

    private var imageAnalysis: ImageAnalysis? = null
    private val isProcessing = AtomicBoolean(false)
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private var currentPhotoIndex = 0
    private val totalPhotos = 5
    private val capturedEmbeddings = mutableListOf<String>()
    
    private var faceDetectedTime = 0L
    private val captureDelay = 1500L

    private val actions = listOf(
        FaceAction.NORMAL,
        FaceAction.BLINK,
        FaceAction.MOUTH_OPEN,
        FaceAction.SMILE,
        FaceAction.NORMAL
    )

    private val instructions = listOf(
        "Tatap kamera dengan wajah lurus",
        "Kedipkan mata Anda",
        "Buka mulut Anda",
        "Tersenyum",
        "Terakhir, tatap kamera dengan santai"
    )

    companion object {
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
        private const val TAG = "FaceRegistration"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_face_registration)

        BrightnessHelper.setMaxBrightness(this)

        val sharedPref = getSharedPreferences("UserPrefs", MODE_PRIVATE)
        studentId = sharedPref.getString("userId", "") ?: ""

        if (studentId.isEmpty()) {
            Toast.makeText(this, "Session invalid", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        initializeViews()
        faceRecognitionManager = FaceRecognitionManager(this, db)
        cameraExecutor = Executors.newSingleThreadExecutor()

        if (allPermissionsGranted()) {
            startRealtimeCamera()
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }

        btnCancel.setOnClickListener { finish() }
        updateUI()
    }

    private fun initializeViews() {
        previewView = findViewById(R.id.preview_view)
        registrationOverlay = findViewById(R.id.registration_overlay)
        tvProgress = findViewById(R.id.tv_progress)
        tvInstruction = findViewById(R.id.tv_instruction)
        tvStatus = findViewById(R.id.tv_status)
        btnCancel = findViewById(R.id.btn_cancel)
        progressBar = findViewById(R.id.progress_bar)

        dots = listOf(
            findViewById(R.id.dot_1),
            findViewById(R.id.dot_2),
            findViewById(R.id.dot_3),
            findViewById(R.id.dot_4),
            findViewById(R.id.dot_5)
        )
    }

    private fun updateUI() {
        tvProgress.text = "Foto ${currentPhotoIndex + 1} dari $totalPhotos"
        tvInstruction.text = instructions[currentPhotoIndex]
        tvStatus.text = "Menunggu..."
        tvStatus.setTextColor(getColor(R.color.accent))

        // Update overlay
        registrationOverlay.reset()
        registrationOverlay.setCurrentStep(currentPhotoIndex)

        dots.forEachIndexed { index, dot ->
            when {
                index < currentPhotoIndex -> dot.setBackgroundResource(R.drawable.bg_dot_completed)
                index == currentPhotoIndex -> dot.setBackgroundResource(R.drawable.bg_dot_active)
                else -> dot.setBackgroundResource(R.drawable.bg_dot_inactive)
            }
        }
    }

    private fun startRealtimeCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()

                val preview = Preview.Builder()
                    .build()
                    .also { it.setSurfaceProvider(previewView.surfaceProvider) }

                imageAnalysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                    .also { analysis ->
                        analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            processFrame(imageProxy)
                        }
                    }

                val cameraSelector = if (hasCamera(cameraProvider, CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis)

            } catch (e: Exception) {
                Log.e(TAG, "Camera binding failed", e)
                Toast.makeText(this, "Gagal membuka kamera", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun hasCamera(cameraProvider: ProcessCameraProvider, cameraSelector: CameraSelector): Boolean {
        return try { cameraProvider.hasCamera(cameraSelector) } catch (e: Exception) { false }
    }

    private fun processFrame(imageProxy: ImageProxy) {
        if (isProcessing.get() || currentPhotoIndex >= totalPhotos) {
            imageProxy.close()
            return
        }

        scope.launch {
            try {
                Log.d(TAG, "Processing frame - width: ${imageProxy.width}, height: ${imageProxy.height}")
                val bitmap = withContext(Dispatchers.IO) { imageProxyToBitmap(imageProxy) }
                imageProxy.close()

                if (bitmap == null) {
                    Log.e(TAG, "Bitmap is null after conversion")
                    runOnUiThread { 
                        tvStatus.text = "Gagal memproses"
                        registrationOverlay.setFaceDetected(false)
                    }
                    return@launch
                }

                Log.d(TAG, "Bitmap created - width: ${bitmap.width}, height: ${bitmap.height}")
                processRealtimeFace(bitmap)
            } catch (e: Exception) {
                Log.e(TAG, "Error processing frame", e)
                imageProxy.close()
            }
        }
    }

    private fun imageProxyToBitmap(imageProxy: ImageProxy): Bitmap? {
        return try {
            val yBuffer = imageProxy.planes[0].buffer
            val uBuffer = imageProxy.planes[1].buffer
            val vBuffer = imageProxy.planes[2].buffer

            val ySize = yBuffer.remaining()
            val uSize = uBuffer.remaining()
            val vSize = vBuffer.remaining()

            val nv21 = ByteArray(ySize + uSize + vSize)
            yBuffer.get(nv21, 0, ySize)
            vBuffer.get(nv21, ySize, vSize)
            uBuffer.get(nv21, ySize + vSize, uSize)

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val out = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 90, out)
            val imageBytes = out.toByteArray()
            
            val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return null

            val matrix = Matrix()
            matrix.postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
            matrix.postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f)

            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: Exception) {
            Log.e(TAG, "Error converting YUV to Bitmap", e)
            null
        }
    }

    private suspend fun processRealtimeFace(bitmap: Bitmap) {
        Log.d(TAG, "processRealtimeFace called")
        val face = withContext(Dispatchers.IO) { faceRecognitionManager.detectFace(bitmap) }

        if (face == null) {
            Log.d(TAG, "No face detected")
            faceDetectedTime = 0L
            runOnUiThread {
                registrationOverlay.setFaceDetected(false)
                registrationOverlay.setCapturing(false)
                tvStatus.text = "Posisikan wajah dalam lingkaran"
                tvStatus.setTextColor(getColor(R.color.accent))
            }
            return
        }

        Log.d(TAG, "Face detected! BoundingBox: ${face.boundingBox}")
        val headY = face.headEulerAngleY
        val headX = face.headEulerAngleX
        Log.d(TAG, "Head angles - X: $headX, Y: $headY")
        val isFacingStraight = kotlin.math.abs(headY) < 20 && kotlin.math.abs(headX) < 20

        if (!isFacingStraight) {
            Log.d(TAG, "Face not straight")
            faceDetectedTime = 0L
            runOnUiThread {
                registrationOverlay.setFaceDetected(true)
                registrationOverlay.setCapturing(false)
                tvStatus.text = "Hadapkan wajah ke kamera"
                tvStatus.setTextColor(getColor(android.R.color.holo_orange_light))
            }
            return
        }

        val currentAction = actions[currentPhotoIndex]
        val actionResult = checkFaceAction(face, currentAction)
        Log.d(TAG, "Action check - action: $currentAction, success: ${actionResult.success}, message: ${actionResult.message}")

        if (!actionResult.success) {
            faceDetectedTime = 0L
            runOnUiThread {
                registrationOverlay.setFaceDetected(true)
                registrationOverlay.setCapturing(false)
                tvStatus.text = actionResult.message
                tvStatus.setTextColor(getColor(R.color.accent))
            }
            return
        }

        val currentTime = System.currentTimeMillis()
        if (faceDetectedTime == 0L) {
            faceDetectedTime = currentTime
            Log.d(TAG, "Starting capture timer")
            runOnUiThread {
                registrationOverlay.setCapturing(true)
            }
        }

        val elapsedTime = currentTime - faceDetectedTime

        runOnUiThread {
            registrationOverlay.setFaceDetected(true)
            val remaining = ((captureDelay - elapsedTime) / 1000f).coerceAtLeast(0f)
            tvStatus.text = "Tahan... ${String.format("%.1f", remaining)}s"
            tvStatus.setTextColor(getColor(R.color.attendance_present))
        }

        if (elapsedTime >= captureDelay) {
            Log.d(TAG, "Capture timer complete, taking photo")
            capturePhoto(bitmap, face)
        }
    }

    data class ActionResult(val success: Boolean, val message: String)

    private fun checkFaceAction(face: Face, action: FaceAction): ActionResult {
        val leftEyeOpen = face.leftEyeOpenProbability ?: 0.5f
        val rightEyeOpen = face.rightEyeOpenProbability ?: 0.5f
        val smiling = face.smilingProbability ?: 0f

        return when (action) {
            FaceAction.NORMAL -> {
                if (leftEyeOpen > 0.5f && rightEyeOpen > 0.5f) ActionResult(true, "Bagus!")
                else ActionResult(false, "Buka mata Anda")
            }
            FaceAction.BLINK -> {
                if (leftEyeOpen < 0.3f && rightEyeOpen < 0.3f) ActionResult(true, "Kedipan terdeteksi!")
                else ActionResult(false, "Kedipkan mata Anda")
            }
            FaceAction.SMILE -> {
                if (smiling > 0.7f) ActionResult(true, "Senyum terdeteksi!")
                else ActionResult(false, "Tersenyum lebih lebar")
            }
            FaceAction.MOUTH_OPEN -> {
                if (leftEyeOpen > 0.5f && rightEyeOpen > 0.5f && smiling < 0.5f) ActionResult(true, "Buka mulut lebar")
                else ActionResult(false, "Buka mulut Anda lebar")
            }
            FaceAction.EYES_WIDE -> {
                if (leftEyeOpen > 0.8f && rightEyeOpen > 0.8f) ActionResult(true, "Mata terbuka lebar!")
                else ActionResult(false, "Buka mata lebih lebar")
            }
        }
    }

    private fun capturePhoto(bitmap: Bitmap, face: Face) {
        if (!isProcessing.compareAndSet(false, true)) return
        faceDetectedTime = 0L

        scope.launch {
            try {
                runOnUiThread {
                    registrationOverlay.setSuccess(true)
                    tvStatus.text = "✓ Foto ${currentPhotoIndex + 1} berhasil!"
                    tvStatus.setTextColor(getColor(R.color.attendance_present))
                    progressBar.visibility = View.VISIBLE
                }

                val embedding = withContext(Dispatchers.IO) {
                    faceRecognitionManager.extractFaceFeatures(face, bitmap)
                }

                capturedEmbeddings.add(embedding)
                currentPhotoIndex++

                delay(1000)
                runOnUiThread { progressBar.visibility = View.GONE }

                if (currentPhotoIndex >= totalPhotos) {
                    registerFace()
                } else {
                    runOnUiThread { updateUI() }
                    isProcessing.set(false)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error capturing photo", e)
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    tvStatus.text = "Error: ${e.message}"
                    tvStatus.setTextColor(getColor(android.R.color.holo_red_light))
                    registrationOverlay.reset()
                }
                isProcessing.set(false)
            }
        }
    }

    private fun registerFace() {
        scope.launch {
            try {
                runOnUiThread {
                    tvInstruction.text = "Menyimpan data wajah..."
                    tvStatus.text = "Mohon tunggu..."
                    progressBar.visibility = View.VISIBLE
                }

                val success = withContext(Dispatchers.IO) {
                    faceRecognitionManager.registerFaceWithMultipleEmbeddings(studentId, capturedEmbeddings)
                }

                runOnUiThread { progressBar.visibility = View.GONE }

                if (success) {
                    runOnUiThread {
                        tvInstruction.text = "✓ Pendaftaran Berhasil!"
                        tvStatus.text = "Wajah Anda telah terdaftar"
                        tvStatus.setTextColor(getColor(R.color.attendance_present))
                        dots.forEach { it.setBackgroundResource(R.drawable.bg_dot_completed) }
                        registrationOverlay.setCurrentStep(totalPhotos)
                        registrationOverlay.setSuccess(true)
                    }
                    Toast.makeText(this@FaceRegistrationActivity, "Pendaftaran wajah berhasil!", Toast.LENGTH_LONG).show()
                    delay(2000)
                    setResult(RESULT_OK)
                    finish()
                } else {
                    runOnUiThread {
                        tvStatus.text = "Gagal menyimpan. Coba lagi."
                        tvStatus.setTextColor(getColor(android.R.color.holo_red_light))
                    }
                    isProcessing.set(false)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error registering face", e)
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    tvStatus.text = "Error: ${e.message}"
                    tvStatus.setTextColor(getColor(android.R.color.holo_red_light))
                }
                isProcessing.set(false)
            }
        }
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) startRealtimeCamera()
            else { Toast.makeText(this, "Izin kamera diperlukan", Toast.LENGTH_SHORT).show(); finish() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        BrightnessHelper.restoreBrightness(this)
        cameraExecutor.shutdown()
        faceRecognitionManager.release()
        scope.cancel()
    }
}
