package com.nouzen.siaprak.siswa.absensi

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.math.sqrt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FaceRecognitionManager(private val context: Context, private val db: FirebaseFirestore) {

    companion object {
        private const val TAG = "FaceRecognition"
        private const val MODEL_NAME = "mobilefacenet_model_optimized_v2.tflite"
    }

    // ✅ PERBAIKAN 1: Security levels dengan threshold berbeda
    enum class SecurityLevel {
        STRICT,   // 0.95 - Produksi, keamanan maksimal
        NORMAL,   // 0.92 - Balanced
        LENIENT   // 0.88 - Testing/development only
    }

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .enableTracking()
            .build()
    )

    private var interpreter: Interpreter? = null
    private val interpreterMutex = Mutex()
    private val inputSize = 112
    private val embeddingSize = 192

    // ✅ PERBAIKAN 2: Threshold yang lebih ketat
    private val strictThreshold = 0.95f
    private val normalThreshold = 0.92f
    private val lenientThreshold = 0.88f

    // Default menggunakan NORMAL untuk produksi
    private var currentSecurityLevel = SecurityLevel.NORMAL

    private val MEAN = 127.5f
    private val STD = 128f

    init {
        try {
            Log.d(TAG, "========================================")
            Log.d(TAG, "Initializing FaceRecognitionManager...")
            Log.d(TAG, "Security Level: $currentSecurityLevel")
            Log.d(TAG, "========================================")

            val assetsList = context.assets.list("") ?: emptyArray()
            Log.d(TAG, "Assets in root: ${assetsList.joinToString()}")

            val modelExists = assetsList.contains(MODEL_NAME)
            Log.d(TAG, "Model file exists ($MODEL_NAME): $modelExists")

            if (!modelExists) {
                Log.e(TAG, "✗ CRITICAL: $MODEL_NAME NOT FOUND in assets!")
                Log.e(TAG, "Available files: ${assetsList.joinToString()}")
            } else {
                Log.d(TAG, "Loading TensorFlow Lite model...")
                val modelBuffer = loadModelFile(MODEL_NAME)

                val options = Interpreter.Options().apply {
                    setNumThreads(4)
                }
                interpreter = Interpreter(modelBuffer, options)
                Log.d(TAG, "✓ TensorFlow Lite interpreter created successfully")

                val inputShape = interpreter!!.getInputTensor(0).shape()
                val outputShape = interpreter!!.getOutputTensor(0).shape()
                Log.d(TAG, "✓ Input shape: ${inputShape.contentToString()}")
                Log.d(TAG, "✓ Output shape: ${outputShape.contentToString()}")
                Log.d(TAG, "✓ Thresholds - Strict: $strictThreshold, Normal: $normalThreshold, Lenient: $lenientThreshold")
                Log.d(TAG, "========================================")
            }

        } catch (e: Exception) {
            Log.e(TAG, "✗ Failed to initialize model", e)
            e.printStackTrace()
        }
    }

    private fun loadModelFile(modelName: String): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(modelName)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel
        val startOffset = fileDescriptor.startOffset
        val declaredLength = fileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }

    // ✅ Method untuk mengubah security level jika diperlukan
    fun setSecurityLevel(level: SecurityLevel) {
        currentSecurityLevel = level
        Log.d(TAG, "Security level changed to: $level")
    }

    private fun getThreshold(): Float {
        return when (currentSecurityLevel) {
            SecurityLevel.STRICT -> strictThreshold
            SecurityLevel.NORMAL -> normalThreshold
            SecurityLevel.LENIENT -> lenientThreshold
        }
    }

    suspend fun detectFace(bitmap: Bitmap): Face? = suspendCoroutine { continuation ->
        Log.d(TAG, "detectFace from bitmap ${bitmap.width}x${bitmap.height}")
        val image = InputImage.fromBitmap(bitmap, 0)
        detector.process(image)
            .addOnSuccessListener { faces ->
                Log.d(TAG, "✓ ML Kit detected ${faces.size} face(s)")
                continuation.resume(faces.firstOrNull())
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "✗ ML Kit face detection failed", e)
                continuation.resume(null)
            }
    }

    @androidx.camera.core.ExperimentalGetImage
    suspend fun detectFaceFromImageProxy(imageProxy: androidx.camera.core.ImageProxy): Face? {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            Log.e(TAG, "✗ MediaImage is null")
            return null
        }

        return try {
            kotlinx.coroutines.withTimeout(2000L) {
                kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                    Log.d(TAG, "Detecting from ImageProxy ${mediaImage.width}x${mediaImage.height}")
                    val image = InputImage.fromMediaImage(
                        mediaImage,
                        imageProxy.imageInfo.rotationDegrees
                    )

                    detector.process(image)
                        .addOnSuccessListener { faces ->
                            Log.d(TAG, "✓ ImageProxy detection: ${faces.size} face(s)")
                            if (continuation.isActive) {
                                continuation.resume(faces.firstOrNull())
                            }
                        }
                        .addOnFailureListener { e ->
                            Log.e(TAG, "✗ ImageProxy detection failed", e)
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.w(TAG, "⏱ Detection timeout")
            null
        } catch (e: Exception) {
            Log.e(TAG, "✗ Detection error", e)
            null
        }
    }

    // ✅ PERBAIKAN 3: Liveness check yang lebih ketat
    fun checkLiveness(face: Face): LivenessResult {
        val leftEyeOpen = face.leftEyeOpenProbability ?: 0.5f
        val rightEyeOpen = face.rightEyeOpenProbability ?: 0.5f
        val headEulerY = face.headEulerAngleY
        val headEulerZ = face.headEulerAngleZ
        val headEulerX = face.headEulerAngleX

        Log.d(TAG, "Liveness - Eyes: L=$leftEyeOpen R=$rightEyeOpen, Head: Y=$headEulerY Z=$headEulerZ X=$headEulerX")

        // ✅ Threshold mata yang lebih ketat
        val eyesOpen = leftEyeOpen > 0.5f && rightEyeOpen > 0.5f

        // ✅ Head angle yang lebih ketat (harus benar-benar lurus)
        val headStraight = Math.abs(headEulerY) < 15 && Math.abs(headEulerZ) < 15 && Math.abs(headEulerX) < 15

        val confidence = (leftEyeOpen + rightEyeOpen) / 2f

        // ✅ Confidence minimum yang lebih tinggi
        val minConfidence = 0.6f

        return when {
            !eyesOpen -> LivenessResult(
                isLive = false,
                confidence = confidence,
                message = "Pastikan kedua mata terbuka"
            )
            !headStraight -> LivenessResult(
                isLive = false,
                confidence = confidence,
                message = "Posisikan wajah lurus ke kamera"
            )
            confidence < minConfidence -> LivenessResult(
                isLive = false,
                confidence = confidence,
                message = "Wajah tidak terdeteksi dengan jelas"
            )
            else -> LivenessResult(
                isLive = true,
                confidence = confidence,
                message = "✓ Wajah terdeteksi"
            )
        }
    }

    suspend fun extractFaceFeatures(face: Face, bitmap: Bitmap): String = interpreterMutex.withLock {
        Log.d(TAG, "========================================")
        Log.d(TAG, "extractFaceFeatures called")

        if (interpreter == null) {
            Log.e(TAG, "✗ CRITICAL: TensorFlow Lite interpreter is NULL!")
            throw Exception("Model TFLite tidak tersedia. Pastikan file $MODEL_NAME ada di folder assets/")
        }

        Log.d(TAG, "✓ Interpreter is available")

        var faceBitmap: Bitmap? = null
        var resizedBitmap: Bitmap? = null

        try {
            Log.d(TAG, "Face bounding box: ${face.boundingBox}")
            Log.d(TAG, "Original bitmap: ${bitmap.width}x${bitmap.height}")

            faceBitmap = cropFace(bitmap, face.boundingBox)
            Log.d(TAG, "Cropped face: ${faceBitmap.width}x${faceBitmap.height}")

            resizedBitmap = Bitmap.createScaledBitmap(faceBitmap, inputSize, inputSize, true)
            Log.d(TAG, "Resized to: ${resizedBitmap.width}x${resizedBitmap.height}")

            val inputBuffer = ByteBuffer.allocateDirect(1 * inputSize * inputSize * 3 * 4)
            inputBuffer.order(ByteOrder.nativeOrder())

            val intValues = IntArray(inputSize * inputSize)
            resizedBitmap.getPixels(intValues, 0, inputSize, 0, 0, inputSize, inputSize)

            val sampleValues = mutableListOf<Float>()
            for (i in intValues.indices) {
                val pixel = intValues[i]
                val r = ((pixel shr 16 and 0xFF) - MEAN) / STD
                val g = ((pixel shr 8 and 0xFF) - MEAN) / STD
                val b = ((pixel and 0xFF) - MEAN) / STD

                if (i < 3) {
                    sampleValues.add(r)
                    sampleValues.add(g)
                    sampleValues.add(b)
                }

                inputBuffer.putFloat(r)
                inputBuffer.putFloat(g)
                inputBuffer.putFloat(b)
            }

            Log.d(TAG, "Preprocessing sample (should be in [-1, 1]): [${sampleValues.take(9).joinToString { "%.3f".format(it) }}...]")
            val min = sampleValues.minOrNull() ?: 0f
            val max = sampleValues.maxOrNull() ?: 0f
            Log.d(TAG, "Sample range: [%.3f, %.3f]".format(min, max))

            if (min < -1.1f || max > 1.1f) {
                Log.w(TAG, "⚠️ WARNING: Values outside expected range [-1, 1]!")
            }

            Log.d(TAG, "Running TFLite inference...")

            val outputShape = interpreter!!.getOutputTensor(0).shape()
            val outputSize = outputShape[1]
            val outputBuffer = Array(1) { FloatArray(outputSize) }

            interpreter!!.run(inputBuffer, outputBuffer)

            val embedding = outputBuffer[0]
            Log.d(TAG, "✓ Inference completed, embedding size: ${embedding.size}")
            Log.d(TAG, "Embedding sample: [${embedding.take(5).joinToString { "%.4f".format(it) }}...]")

            val normalizedEmbedding = normalizeEmbedding(embedding)

            val norm = sqrt(normalizedEmbedding.sumOf { (it * it).toDouble() }.toFloat())
            Log.d(TAG, "Embedding L2 norm after normalization: %.4f (should be ~1.0)".format(norm))

            val base64Result = floatArrayToBase64(normalizedEmbedding)

            Log.d(TAG, "✓ Features extracted successfully (${base64Result.length} chars)")
            Log.d(TAG, "========================================")

            return base64Result

        } catch (e: Exception) {
            Log.e(TAG, "✗ Feature extraction failed", e)
            e.printStackTrace()
            Log.d(TAG, "========================================")
            throw e
        } finally {
            try {
                if (resizedBitmap != null && resizedBitmap != faceBitmap) {
                    resizedBitmap.recycle()
                }
                if (faceBitmap != null && faceBitmap != bitmap) {
                    faceBitmap.recycle()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error recycling bitmaps", e)
            }
        }
    }

    private fun cropFace(bitmap: Bitmap, boundingBox: android.graphics.Rect): Bitmap {
        val padding = 0.2f
        val width = boundingBox.width()
        val height = boundingBox.height()
        val paddingX = (width * padding).toInt()
        val paddingY = (height * padding).toInt()

        val left = (boundingBox.left - paddingX).coerceAtLeast(0)
        val top = (boundingBox.top - paddingY).coerceAtLeast(0)
        val right = (boundingBox.right + paddingX).coerceAtMost(bitmap.width)
        val bottom = (boundingBox.bottom + paddingY).coerceAtMost(bitmap.height)

        val cropWidth = right - left
        val cropHeight = bottom - top

        return Bitmap.createBitmap(bitmap, left, top, cropWidth, cropHeight)
    }

    private fun normalizeEmbedding(embedding: FloatArray): FloatArray {
        var sum = 0f
        for (value in embedding) {
            sum += value * value
        }
        val norm = sqrt(sum)
        return FloatArray(embedding.size) { i -> embedding[i] / norm }
    }

    private fun floatArrayToBase64(array: FloatArray): String {
        val buffer = ByteBuffer.allocate(array.size * 4)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        array.forEach { buffer.putFloat(it) }
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    private fun base64ToFloatArray(base64: String): FloatArray {
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(bytes)
        buffer.order(ByteOrder.LITTLE_ENDIAN)
        val array = FloatArray(bytes.size / 4)
        for (i in array.indices) {
            array[i] = buffer.getFloat()
        }
        return array
    }

    // ✅ PERBAIKAN 4: Select best embeddings instead of averaging
    private fun selectBestEmbeddings(embeddings: List<FloatArray>, maxTemplates: Int = 3): List<FloatArray> {
        if (embeddings.size <= maxTemplates) return embeddings

        Log.d(TAG, "Selecting best $maxTemplates embeddings from ${embeddings.size}")

        // Calculate quality score for each embedding based on intra-similarity
        val scores = embeddings.map { emb1 ->
            val similarities = embeddings.map { emb2 ->
                calculateCosineSimilarityFloatArray(emb1, emb2)
            }
            val avgSimilarity = similarities.average()
            Log.d(TAG, "Embedding quality score: %.4f".format(avgSimilarity))
            avgSimilarity
        }

        // Select top N embeddings with highest average similarity
        val selected = embeddings.zip(scores)
            .sortedByDescending { it.second }
            .take(maxTemplates)
            .map { it.first }

        Log.d(TAG, "✓ Selected $maxTemplates best quality embeddings")
        return selected
    }

    private fun calculateCosineSimilarityFloatArray(emb1: FloatArray, emb2: FloatArray): Float {
        if (emb1.size != emb2.size) return 0f

        var dotProduct = 0f
        var norm1 = 0f
        var norm2 = 0f

        for (i in emb1.indices) {
            dotProduct += emb1[i] * emb2[i]
            norm1 += emb1[i] * emb1[i]
            norm2 += emb2[i] * emb2[i]
        }

        val magnitude = sqrt(norm1) * sqrt(norm2)
        return if (magnitude > 0) dotProduct / magnitude else 0f
    }

    // ✅ PERBAIKAN 5: Store multiple templates instead of averaging
    suspend fun registerFaceWithMultipleEmbeddings(
        studentId: String,
        embeddings: List<String>
    ): Boolean = suspendCoroutine { continuation ->
        try {
            if (embeddings.isEmpty()) {
                Log.e(TAG, "✗ No embeddings to register")
                continuation.resume(false)
                return@suspendCoroutine
            }

            if (embeddings.size < 3) {
                Log.w(TAG, "⚠️ Only ${embeddings.size} embeddings. Recommend at least 3 for better accuracy.")
            }

            Log.d(TAG, "Registering ${embeddings.size} embeddings for student $studentId")

            val floatArrays = embeddings.map { base64ToFloatArray(it) }

            // ✅ Select best quality embeddings (max 3 templates)
            val selectedEmbeddings = selectBestEmbeddings(floatArrays, maxTemplates = 3)

            // Normalize all selected embeddings
            val normalizedEmbeddings = selectedEmbeddings.map { normalizeEmbedding(it) }

            // Convert back to Base64
            val embeddingStrings = normalizedEmbeddings.map { floatArrayToBase64(it) }

            // ✅ Store multiple templates instead of averaged one
            val faceData = hashMapOf(
                "studentId" to studentId,
                "faceEmbeddings" to embeddingStrings, // Store list of embeddings
                "embeddingCount" to embeddingStrings.size,
                "lastUpdated" to System.currentTimeMillis(),
                "isRegistered" to true,
                "registrationMethod" to "multi_template" // Track registration method
            )

            db.collection("faceData")
                .document(studentId)
                .set(faceData)
                .addOnSuccessListener {
                    Log.d(TAG, "✓ Face registered successfully with ${embeddingStrings.size} templates")
                    continuation.resume(true)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "✗ Registration failed", e)
                    continuation.resume(false)
                }
        } catch (e: Exception) {
            Log.e(TAG, "✗ Registration error", e)
            continuation.resume(false)
        }
    }

    data class VerifyResult(
        val isMatch: Boolean,
        val similarity: Float,
        val maxSimilarity: Float = similarity, // Highest similarity among all templates
        val templateCount: Int = 1 // Number of templates compared
    )

    // ✅ PERBAIKAN 6: Verify against multiple templates
    suspend fun verifyFace(studentId: String, faceFeatures: String): VerifyResult =
        suspendCoroutine { continuation ->
            db.collection("faceData")
                .document(studentId)
                .get()
                .addOnSuccessListener { document ->
                    if (document.exists()) {
                        // ✅ Check if using multiple templates (new method)
                        val storedEmbeddingsList = document.get("faceEmbeddings") as? List<String>

                        val (maxSimilarity, templateCount) = if (storedEmbeddingsList != null && storedEmbeddingsList.isNotEmpty()) {
                            Log.d(TAG, "Comparing against ${storedEmbeddingsList.size} templates")

                            // Compare with all templates and get all similarities
                            val similarities = storedEmbeddingsList.map { storedFeatures ->
                                val sim = calculateCosineSimilarity(faceFeatures, storedFeatures)
                                Log.d(TAG, "Template similarity: %.4f".format(sim))
                                sim
                            }

                            // Use maximum similarity
                            val maxSim = similarities.maxOrNull() ?: 0f
                            Pair(maxSim, storedEmbeddingsList.size)
                        } else {
                            // Fallback to old single embedding method
                            Log.d(TAG, "Using legacy single embedding method")
                            val storedFeatures = document.getString("faceEmbedding") ?: ""
                            val sim = calculateCosineSimilarity(faceFeatures, storedFeatures)
                            Pair(sim, 1)
                        }

                        val threshold = getThreshold()
                        val isMatch = maxSimilarity > threshold

                        Log.d(TAG, "═══════════════════════════════════════")
                        Log.d(TAG, "VERIFICATION RESULT")
                        Log.d(TAG, "───────────────────────────────────────")
                        Log.d(TAG, "Student ID: $studentId")
                        Log.d(TAG, "Templates Compared: $templateCount")
                        Log.d(TAG, "Max Similarity Score: %.4f".format(maxSimilarity))
                        Log.d(TAG, "Security Level: $currentSecurityLevel")
                        Log.d(TAG, "Threshold Required: $threshold")
                        Log.d(TAG, "Difference: %.4f".format(maxSimilarity - threshold))
                        val result = if (isMatch) "✓ MATCH" else "✗ NO MATCH"
                        Log.d(TAG, "Result: $result")
                        Log.d(TAG, "═══════════════════════════════════════")

                        continuation.resume(
                            VerifyResult(
                                isMatch = isMatch,
                                similarity = maxSimilarity,
                                maxSimilarity = maxSimilarity,
                                templateCount = templateCount
                            )
                        )
                    } else {
                        Log.w(TAG, "No face data found for student $studentId")
                        continuation.resume(VerifyResult(false, 0f, 0f, 0))
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Verification failed", e)
                    continuation.resume(VerifyResult(false, 0f, 0f, 0))
                }
        }

    private fun calculateCosineSimilarity(features1: String, features2: String): Float {
        try {
            val embedding1 = base64ToFloatArray(features1)
            val embedding2 = base64ToFloatArray(features2)

            if (embedding1.size != embedding2.size) {
                Log.e(TAG, "Embedding size mismatch: ${embedding1.size} vs ${embedding2.size}")
                return 0f
            }

            var dotProduct = 0f
            var norm1 = 0f
            var norm2 = 0f

            for (i in embedding1.indices) {
                dotProduct += embedding1[i] * embedding2[i]
                norm1 += embedding1[i] * embedding1[i]
                norm2 += embedding2[i] * embedding2[i]
            }

            val magnitude = sqrt(norm1) * sqrt(norm2)
            val similarity = if (magnitude > 0) dotProduct / magnitude else 0f

            // Validate similarity is in expected range
            if (similarity < -0.1f || similarity > 1.1f) {
                Log.w(TAG, "⚠️ Unusual similarity value: $similarity")
            }

            return similarity.coerceIn(0f, 1f)
        } catch (e: Exception) {
            Log.e(TAG, "Similarity calculation error", e)
            return 0f
        }
    }

    suspend fun isFaceRegistered(studentId: String): Boolean =
        suspendCoroutine { continuation ->
            db.collection("faceData")
                .document(studentId)
                .get()
                .addOnSuccessListener { document ->
                    val registered = document.exists() &&
                            document.getBoolean("isRegistered") == true
                    Log.d(TAG, "Face registered check for $studentId: $registered")
                    continuation.resume(registered)
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Registration check failed", e)
                    continuation.resume(false)
                }
        }

    fun release() {
        try {
            interpreter?.close()
            interpreter = null
            detector.close()
            Log.d(TAG, "✓ FaceRecognitionManager released")
        } catch (e: Exception) {
            Log.e(TAG, "Error during release", e)
        }
    }
}