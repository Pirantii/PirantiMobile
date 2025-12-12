package com.nouzen.siaprak.siswa.absensi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.nouzen.siaprak.R
import com.nouzen.siaprak.utils.BrightnessHelper
import com.nouzen.siaprak.widget.LivenessOverlayView
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FaceRecognitionActivity - Realtime face verification for attendance
 * Supports CHECK_IN and CHECK_OUT modes
 */
class FaceRecognitionActivity : AppCompatActivity() {

    enum class AttendanceType {
        CHECK_IN, CHECK_OUT
    }

    private lateinit var previewView: PreviewView
    private lateinit var livenessOverlay: LivenessOverlayView
    private lateinit var tvInstruction: TextView
    private lateinit var tvLivenessStatus: TextView
    private lateinit var btnRetry: MaterialButton
    private lateinit var progressBar: ProgressBar

    private val db = FirebaseFirestore.getInstance()
    private lateinit var faceRecognitionManager: FaceRecognitionManager
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var studentId: String
    private var attendanceType = AttendanceType.CHECK_IN

    private var imageAnalysis: ImageAnalysis? = null
    private val isProcessing = AtomicBoolean(false)
    private val isVerified = AtomicBoolean(false)
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    
    private var lastProcessTime = 0L
    private val processCooldown = 2000L

    companion object {
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
        private const val TAG = "FaceRecognition"
        const val EXTRA_ATTENDANCE_TYPE = "attendance_type"
        const val TYPE_CHECK_IN = "check_in"
        const val TYPE_CHECK_OUT = "check_out"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_face_recognition)

        BrightnessHelper.setMaxBrightness(this)

        // Get attendance type from intent
        val typeString = intent.getStringExtra(EXTRA_ATTENDANCE_TYPE) ?: TYPE_CHECK_IN
        attendanceType = if (typeString == TYPE_CHECK_OUT) AttendanceType.CHECK_OUT else AttendanceType.CHECK_IN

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
            checkFaceRegistration()
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS)
        }

        btnRetry.setOnClickListener {
            resetUI()
            isProcessing.set(false)
            isVerified.set(false)
        }
    }

    private fun initializeViews() {
        previewView = findViewById(R.id.preview_view)
        livenessOverlay = findViewById(R.id.liveness_overlay)
        tvInstruction = findViewById(R.id.tv_instruction)
        tvLivenessStatus = findViewById(R.id.tv_liveness_status)
        btnRetry = findViewById(R.id.btn_retry)
        progressBar = findViewById(R.id.progress_bar)

        btnRetry.visibility = View.GONE
        progressBar.visibility = View.GONE
        
        livenessOverlay.setDirection(LivenessOverlayView.FaceDirection.CENTER)
        
        // Set instruction based on attendance type
        val typeText = if (attendanceType == AttendanceType.CHECK_IN) "Absen Datang" else "Absen Pulang"
        tvInstruction.text = "$typeText - Arahkan wajah ke kamera"
        
        findViewById<View?>(R.id.btn_capture)?.visibility = View.GONE
    }

    private fun checkFaceRegistration() {
        progressBar.visibility = View.VISIBLE
        tvLivenessStatus.visibility = View.VISIBLE
        tvLivenessStatus.text = "Memeriksa status pendaftaran..."
        
        scope.launch {
            try {
                val isRegistered = withContext(Dispatchers.IO) {
                    faceRecognitionManager.isFaceRegistered(studentId)
                }

                progressBar.visibility = View.GONE

                if (isRegistered) {
                    tvLivenessStatus.text = "Verifikasi otomatis aktif..."
                    tvLivenessStatus.setTextColor(getColor(R.color.text_secondary))
                    startRealtimeCamera()
                } else {
                    showRegistrationTutorial()
                }
            } catch (e: Exception) {
                progressBar.visibility = View.GONE
                Toast.makeText(this@FaceRecognitionActivity,
                    "Error: ${e.message}", Toast.LENGTH_SHORT).show()
                Log.e(TAG, "Error checking face registration", e)
            }
        }
    }

    private fun showRegistrationTutorial() {
        MaterialAlertDialogBuilder(this)
            .setTitle("📸 Pendaftaran Wajah Diperlukan")
            .setMessage("""
                Untuk menggunakan absensi Face Recognition, Anda perlu mendaftarkan wajah terlebih dahulu.
                
                Cara mendaftarkan wajah:
                1️⃣ Ambil 5 foto wajah dengan ekspresi berbeda
                2️⃣ Ikuti instruksi di layar
                3️⃣ Pastikan wajah terlihat jelas
                
                Setelah selesai, Anda dapat menggunakan Face Recognition!
            """.trimIndent())
            .setPositiveButton("Daftar Sekarang") { _, _ ->
                val intent = Intent(this, FaceRegistrationActivity::class.java)
                startActivity(intent)
                finish()
            }
            .setNegativeButton("Batal") { _, _ -> finish() }
            .setCancelable(false)
            .show()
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
                runOnUiThread { showError("Gagal membuka kamera: ${e.message}") }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun hasCamera(cameraProvider: ProcessCameraProvider, cameraSelector: CameraSelector): Boolean {
        return try { cameraProvider.hasCamera(cameraSelector) } catch (e: Exception) { false }
    }

    private fun processFrame(imageProxy: ImageProxy) {
        if (isVerified.get() || isProcessing.get()) {
            imageProxy.close()
            return
        }

        val currentTime = System.currentTimeMillis()
        if (currentTime - lastProcessTime < processCooldown) {
            imageProxy.close()
            return
        }

        if (!isProcessing.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }

        lastProcessTime = currentTime

        scope.launch {
            try {
                runOnUiThread {
                    progressBar.visibility = View.VISIBLE
                    tvLivenessStatus.text = "Mendeteksi wajah..."
                    tvLivenessStatus.setTextColor(getColor(R.color.text_secondary))
                }

                val bitmap = withContext(Dispatchers.IO) { imageProxyToBitmap(imageProxy) }
                imageProxy.close()

                if (bitmap == null) {
                    runOnUiThread {
                        tvLivenessStatus.text = "Gagal memproses gambar"
                        progressBar.visibility = View.GONE
                    }
                    isProcessing.set(false)
                    return@launch
                }

                processFaceRealtime(bitmap)

            } catch (e: Exception) {
                Log.e(TAG, "Error processing frame", e)
                imageProxy.close()
                runOnUiThread { progressBar.visibility = View.GONE }
                isProcessing.set(false)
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
            
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size) ?: return null

            val matrix = Matrix()
            matrix.postRotate(imageProxy.imageInfo.rotationDegrees.toFloat())
            matrix.postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f)

            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: Exception) {
            Log.e(TAG, "Error converting YUV to Bitmap", e)
            null
        }
    }

    private suspend fun processFaceRealtime(bitmap: Bitmap) {
        try {
            val face = withContext(Dispatchers.IO) { faceRecognitionManager.detectFace(bitmap) }

            if (face == null) {
                runOnUiThread {
                    livenessOverlay.setFaceDetected(false)
                    livenessOverlay.setDetecting(false)
                    tvLivenessStatus.text = "Posisikan wajah dalam frame"
                    progressBar.visibility = View.GONE
                }
                isProcessing.set(false)
                return
            }

            runOnUiThread {
                livenessOverlay.setFaceDetected(true)
                tvLivenessStatus.text = "Memeriksa liveness..."
            }

            val livenessResult = faceRecognitionManager.checkLiveness(face)
            if (!livenessResult.isLive) {
                runOnUiThread {
                    livenessOverlay.setDetecting(false)
                    tvLivenessStatus.text = livenessResult.message
                    tvLivenessStatus.setTextColor(getColor(android.R.color.holo_orange_light))
                    progressBar.visibility = View.GONE
                }
                isProcessing.set(false)
                return
            }

            runOnUiThread {
                livenessOverlay.setDetecting(true)
                tvLivenessStatus.text = "Memverifikasi wajah..."
            }

            val faceFeatures = withContext(Dispatchers.IO) {
                faceRecognitionManager.extractFaceFeatures(face, bitmap)
            }

            val verifyResult = withContext(Dispatchers.IO) {
                faceRecognitionManager.verifyFace(studentId, faceFeatures)
            }

            val accuracyPercent = (verifyResult.similarity * 100).toInt()

            if (verifyResult.isMatch) {
                isVerified.set(true)
                runOnUiThread {
                    livenessOverlay.setSuccess(true)
                    tvLivenessStatus.text = "✓ Verifikasi berhasil! (${accuracyPercent}%)"
                    tvLivenessStatus.setTextColor(getColor(R.color.attendance_present))
                    tvInstruction.text = "Mencatat absensi..."
                }
                recordAttendance(verifyResult.similarity)
            } else {
                runOnUiThread {
                    livenessOverlay.setDetecting(false)
                    tvLivenessStatus.text = "Wajah tidak cocok (${accuracyPercent}%), coba lagi..."
                    tvLivenessStatus.setTextColor(getColor(android.R.color.holo_orange_light))
                    progressBar.visibility = View.GONE
                }
                isProcessing.set(false)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in realtime processing", e)
            runOnUiThread {
                livenessOverlay.reset()
                tvLivenessStatus.text = "Error: ${e.message}"
                tvLivenessStatus.setTextColor(getColor(android.R.color.holo_red_light))
                progressBar.visibility = View.GONE
            }
            isProcessing.set(false)
        }
    }

    private fun recordAttendance(accuracy: Float = 0f) {
        scope.launch {
            try {
                // Get student assignment
                val assignments = withContext(Dispatchers.IO) {
                    db.collection("studentAssignments")
                        .whereEqualTo("studentId", studentId)
                        .get()
                        .await()
                }

                if (assignments.isEmpty) {
                    showError("Anda belum terdaftar di tempat magang")
                    return@launch
                }

                val assignment = assignments.documents[0]
                val dudiId = assignment.getString("dudiId") ?: return@launch

                // Get DUDI data (including time settings)
                val dudiDoc = withContext(Dispatchers.IO) {
                    db.collection("dudi").document(dudiId).get().await()
                }

                if (!dudiDoc.exists()) {
                    showError("Data tempat magang tidak ditemukan")
                    return@launch
                }

                val company = dudiDoc.getString("company") ?: "Tidak diketahui"
                
                // Get time settings from DUDI (default values if not set)
                val checkInOnTime = dudiDoc.getString("checkInOnTime") ?: "08:00"
                val checkOutMinTime = dudiDoc.getString("checkOutMinTime") ?: "15:00"

                val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

                // Calculate late limit (30 minutes after on-time)
                val onTimeCalendar = Calendar.getInstance().apply {
                    val parts = checkInOnTime.split(":")
                    set(Calendar.HOUR_OF_DAY, parts[0].toInt())
                    set(Calendar.MINUTE, parts[1].toInt())
                    add(Calendar.MINUTE, 30) // 30 minutes late limit
                }
                val lateLimit = SimpleDateFormat("HH:mm", Locale.getDefault()).format(onTimeCalendar.time)

                // Check existing attendance for today
                val existingAttendance = withContext(Dispatchers.IO) {
                    db.collection("attendance")
                        .whereEqualTo("studentId", studentId)
                        .whereEqualTo("date", today)
                        .get()
                        .await()
                }

                val accuracyPercent = (accuracy * 100).toInt()

                if (attendanceType == AttendanceType.CHECK_IN) {
                    // Check if already checked in
                    if (!existingAttendance.isEmpty) {
                        val existing = existingAttendance.documents[0]
                        if (existing.getTimestamp("checkIn") != null) {
                            showError("Anda sudah absen datang hari ini")
                            return@launch
                        }
                    }

                    // Check if too late (more than 30 min after on-time)
                    if (currentTime > lateLimit) {
                        showError("Sudah melewati batas waktu absen ($lateLimit)")
                        return@launch
                    }

                    // Determine status based on time
                    val status = if (currentTime <= checkInOnTime) "hadir" else "terlambat"

                    // Create attendance record with accuracy
                    val timestamp = Timestamp.now()
                    val attendanceData = hashMapOf(
                        "studentId" to studentId,
                        "dudiId" to dudiId,
                        "company" to company,
                        "date" to today,
                        "checkIn" to timestamp,
                        "checkOut" to null,
                        "status" to status,
                        "type" to "face_recognition",
                        "checkInAccuracy" to accuracyPercent
                    )

                    withContext(Dispatchers.IO) {
                        if (existingAttendance.isEmpty) {
                            db.collection("attendance").add(attendanceData).await()
                        } else {
                            db.collection("attendance")
                                .document(existingAttendance.documents[0].id)
                                .update("checkIn", timestamp, "status", status)
                                .await()
                        }
                    }

                    val statusText = if (status == "hadir") "Hadir" else "Terlambat"
                    runOnUiThread {
                        livenessOverlay.setSuccess(true)
                        progressBar.visibility = View.GONE
                        tvInstruction.text = "Absen Datang Berhasil!"
                        tvLivenessStatus.text = "✓ Status: $statusText\nJam: $currentTime"
                        tvLivenessStatus.setTextColor(getColor(R.color.attendance_present))
                    }

                    Toast.makeText(this@FaceRecognitionActivity, "Absensi berhasil!", Toast.LENGTH_SHORT).show()
                    delay(1500)
                    setResult(RESULT_OK)
                    finish()

                } else {
                    // CHECK_OUT
                    if (existingAttendance.isEmpty) {
                        showError("Anda belum absen datang hari ini")
                        return@launch
                    }

                    val existing = existingAttendance.documents[0]
                    if (existing.getTimestamp("checkIn") == null) {
                        showError("Anda belum absen datang hari ini")
                        return@launch
                    }

                    if (existing.getTimestamp("checkOut") != null) {
                        showError("Anda sudah absen pulang hari ini")
                        return@launch
                    }

                    // Check minimum checkout time
                    if (currentTime < checkOutMinTime) {
                        showError("Belum waktunya pulang (minimal jam $checkOutMinTime)")
                        return@launch
                    }

                    val timestamp = Timestamp.now()
                    withContext(Dispatchers.IO) {
                        db.collection("attendance")
                            .document(existing.id)
                            .update(
                                "checkOut", timestamp,
                                "checkOutAccuracy", accuracyPercent
                            )
                            .await()
                    }

                    runOnUiThread {
                        livenessOverlay.setSuccess(true)
                        progressBar.visibility = View.GONE
                        tvInstruction.text = "Absen Pulang Berhasil!"
                        tvLivenessStatus.text = "✓ Jam Pulang: $currentTime"
                        tvLivenessStatus.setTextColor(getColor(R.color.attendance_present))
                    }

                    Toast.makeText(this@FaceRecognitionActivity, "Absensi berhasil!", Toast.LENGTH_SHORT).show()
                    delay(1500)
                    setResult(RESULT_OK)
                    finish()
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error recording attendance", e)
                showError("Gagal mencatat absensi: ${e.message}")
            }
        }
    }

    private fun showError(message: String) {
        runOnUiThread {
            progressBar.visibility = View.GONE
            tvLivenessStatus.text = message
            tvLivenessStatus.setTextColor(getColor(android.R.color.holo_red_light))
            btnRetry.visibility = View.VISIBLE
            livenessOverlay.reset()
        }
        isProcessing.set(false)
        isVerified.set(false)
    }

    private fun resetUI() {
        progressBar.visibility = View.GONE
        tvLivenessStatus.visibility = View.VISIBLE
        tvLivenessStatus.text = "Verifikasi otomatis aktif..."
        tvLivenessStatus.setTextColor(getColor(R.color.text_secondary))
        val typeText = if (attendanceType == AttendanceType.CHECK_IN) "Absen Datang" else "Absen Pulang"
        tvInstruction.text = "$typeText - Arahkan wajah ke kamera"
        btnRetry.visibility = View.GONE
        livenessOverlay.reset()
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) checkFaceRegistration()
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