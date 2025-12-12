package com.nouzen.siaprak.siswa.fragment

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.zxing.integration.android.IntentIntegrator
import com.nouzen.siaprak.R
import com.nouzen.siaprak.siswa.absensi.FaceRecognitionActivity
import com.nouzen.siaprak.siswa.absensi.FaceRegistrationActivity
import com.nouzen.siaprak.siswa.absensi.PortraitCaptureActivity
import java.text.SimpleDateFormat
import java.util.*

class AbsensiFragment : Fragment() {

    private val db = FirebaseFirestore.getInstance()

    private lateinit var userId: String
    private lateinit var userName: String

    // Views
    private lateinit var tvTodayDate: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvCheckInTime: TextView
    private lateinit var tvCheckOutTime: TextView
    private lateinit var tvFaceStatus: TextView
    private lateinit var ivFaceStatus: ImageView
    private lateinit var btnRegisterFace: MaterialButton
    private lateinit var btnUpdateFace: MaterialButton
    private lateinit var btnCheckIn: MaterialButton
    private lateinit var btnCheckOut: MaterialButton
    private lateinit var btnScanQr: MaterialButton
    private lateinit var tvStatHadir: TextView
    private lateinit var tvStatTerlambat: TextView
    private lateinit var tvStatAlpha: TextView

    private var isFaceRegistered = false
    private var todayCheckIn: Timestamp? = null
    private var todayCheckOut: Timestamp? = null
    private var todayStatus: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.fragment_absensi, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val sharedPref = requireActivity().getSharedPreferences("UserPrefs", Context.MODE_PRIVATE)
        userId = sharedPref.getString("userId", "") ?: ""
        userName = sharedPref.getString("userName", "") ?: ""

        if (userId.isEmpty()) {
            Toast.makeText(context, "Sesi login tidak valid", Toast.LENGTH_SHORT).show()
            return
        }

        initializeViews(view)
        setupClickListeners()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        loadTodayAttendance()
    }

    private fun initializeViews(view: View) {
        tvTodayDate = view.findViewById(R.id.tv_today_date)
        tvStatusBadge = view.findViewById(R.id.tv_status_badge)
        tvCheckInTime = view.findViewById(R.id.tv_check_in_time)
        tvCheckOutTime = view.findViewById(R.id.tv_check_out_time)
        tvFaceStatus = view.findViewById(R.id.tv_face_status)
        ivFaceStatus = view.findViewById(R.id.iv_face_status)
        btnRegisterFace = view.findViewById(R.id.btn_register_face)
        btnUpdateFace = view.findViewById(R.id.btn_update_face)
        btnCheckIn = view.findViewById(R.id.btn_check_in)
        btnCheckOut = view.findViewById(R.id.btn_check_out)
        btnScanQr = view.findViewById(R.id.btn_scan_qr)
        tvStatHadir = view.findViewById(R.id.tv_stat_hadir)
        tvStatTerlambat = view.findViewById(R.id.tv_stat_terlambat)
        tvStatAlpha = view.findViewById(R.id.tv_stat_alpha)

        // Set today's date
        val dateFormat = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("id", "ID"))
        tvTodayDate.text = dateFormat.format(Date())
    }

    private fun setupClickListeners() {
        btnCheckIn.setOnClickListener {
            if (!isFaceRegistered) {
                Toast.makeText(context, "Daftar wajah terlebih dahulu", Toast.LENGTH_SHORT).show()
                startFaceRegistration()
            } else if (todayCheckIn != null) {
                Toast.makeText(context, "Anda sudah absen datang hari ini", Toast.LENGTH_SHORT).show()
            } else {
                startFaceRecognition(FaceRecognitionActivity.TYPE_CHECK_IN)
            }
        }

        btnCheckOut.setOnClickListener {
            if (!isFaceRegistered) {
                Toast.makeText(context, "Daftar wajah terlebih dahulu", Toast.LENGTH_SHORT).show()
                startFaceRegistration()
            } else if (todayCheckIn == null) {
                Toast.makeText(context, "Anda belum absen datang hari ini", Toast.LENGTH_SHORT).show()
            } else if (todayCheckOut != null) {
                Toast.makeText(context, "Anda sudah absen pulang hari ini", Toast.LENGTH_SHORT).show()
            } else {
                startFaceRecognition(FaceRecognitionActivity.TYPE_CHECK_OUT)
            }
        }

        btnScanQr.setOnClickListener {
            startQrScanner()
        }

        btnRegisterFace.setOnClickListener {
            startFaceRegistration()
        }

        btnUpdateFace.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Perbarui Data Wajah")
                .setMessage("Data wajah lama akan diganti. Lanjutkan?")
                .setPositiveButton("Ya") { _, _ -> startFaceRegistration() }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    private fun loadData() {
        checkFaceRegistrationStatus()
        loadTodayAttendance()
        loadMonthlyStats()
    }

    private fun checkFaceRegistrationStatus() {
        if (!isAdded) return

        tvFaceStatus.text = "Memeriksa..."
        btnRegisterFace.visibility = View.GONE
        btnUpdateFace.visibility = View.GONE

        db.collection("faceData")
            .document(userId)
            .get()
            .addOnSuccessListener { document ->
                if (!isAdded) return@addOnSuccessListener

                isFaceRegistered = document.exists() && document.getBoolean("isRegistered") == true

                if (isFaceRegistered) {
                    tvFaceStatus.text = "✓ Wajah sudah terdaftar"
                    tvFaceStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.attendance_present))
                    ivFaceStatus.setColorFilter(ContextCompat.getColor(requireContext(), R.color.attendance_present))
                    btnUpdateFace.visibility = View.VISIBLE
                    btnRegisterFace.visibility = View.GONE
                } else {
                    tvFaceStatus.text = "⚠ Wajah belum terdaftar"
                    tvFaceStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.attendance_late))
                    ivFaceStatus.setColorFilter(ContextCompat.getColor(requireContext(), R.color.attendance_late))
                    btnRegisterFace.visibility = View.VISIBLE
                    btnUpdateFace.visibility = View.GONE
                }
                
                updateButtonStates()
            }
            .addOnFailureListener {
                if (!isAdded) return@addOnFailureListener
                tvFaceStatus.text = "Gagal memeriksa status"
            }
    }

    private fun loadTodayAttendance() {
        if (!isAdded) return

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

        db.collection("attendance")
            .whereEqualTo("studentId", userId)
            .whereEqualTo("date", today)
            .get()
            .addOnSuccessListener { documents ->
                if (!isAdded) return@addOnSuccessListener

                if (documents.isEmpty) {
                    // No attendance today
                    todayCheckIn = null
                    todayCheckOut = null
                    todayStatus = null
                    updateTodayUI()
                } else {
                    val doc = documents.documents[0]
                    todayCheckIn = doc.getTimestamp("checkIn")
                    todayCheckOut = doc.getTimestamp("checkOut")
                    todayStatus = doc.getString("status")
                    updateTodayUI()
                }
            }
            .addOnFailureListener {
                if (!isAdded) return@addOnFailureListener
                Toast.makeText(context, "Gagal memuat data absensi", Toast.LENGTH_SHORT).show()
            }
    }

    private fun updateTodayUI() {
        val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
        
        // Update check-in time
        if (todayCheckIn != null) {
            tvCheckInTime.text = timeFormat.format(todayCheckIn!!.toDate())
            tvCheckInTime.setTextColor(ContextCompat.getColor(requireContext(), R.color.attendance_present))
        } else {
            tvCheckInTime.text = "--:--"
            tvCheckInTime.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
        }

        // Update check-out time
        if (todayCheckOut != null) {
            tvCheckOutTime.text = timeFormat.format(todayCheckOut!!.toDate())
            tvCheckOutTime.setTextColor(ContextCompat.getColor(requireContext(), R.color.attendance_present))
        } else {
            tvCheckOutTime.text = "--:--"
            tvCheckOutTime.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
        }

        // Update status badge
        updateStatusBadge()
        updateButtonStates()
    }

    private fun updateStatusBadge() {
        val (text, color) = when {
            todayCheckIn == null -> Pair("Belum Absen", R.color.text_secondary)
            todayCheckOut != null -> Pair(if (todayStatus == "terlambat") "Terlambat" else "Lengkap", 
                if (todayStatus == "terlambat") R.color.attendance_late else R.color.attendance_present)
            todayStatus == "terlambat" -> Pair("Terlambat", R.color.attendance_late)
            else -> Pair("Hadir", R.color.attendance_present)
        }

        tvStatusBadge.text = text
        val bgColor = ContextCompat.getColor(requireContext(), color)
        (tvStatusBadge.background as? GradientDrawable)?.setColor(bgColor)
            ?: run {
                val drawable = GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = 16f
                }
                tvStatusBadge.background = drawable
            }
    }

    private fun updateButtonStates() {
        // Check-in button
        btnCheckIn.isEnabled = isFaceRegistered && todayCheckIn == null
        btnCheckIn.alpha = if (btnCheckIn.isEnabled) 1f else 0.5f

        // Check-out button
        btnCheckOut.isEnabled = isFaceRegistered && todayCheckIn != null && todayCheckOut == null
        btnCheckOut.alpha = if (btnCheckOut.isEnabled) 1f else 0.5f
    }

    private fun loadMonthlyStats() {
        if (!isAdded) return

        val calendar = Calendar.getInstance()
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        val monthPrefix = String.format("%04d-%02d", year, month)

        db.collection("attendance")
            .whereEqualTo("studentId", userId)
            .get()
            .addOnSuccessListener { documents ->
                if (!isAdded) return@addOnSuccessListener

                var hadir = 0
                var terlambat = 0
                var alpha = 0

                for (doc in documents) {
                    val date = doc.getString("date") ?: continue
                    if (!date.startsWith(monthPrefix)) continue

                    when (doc.getString("status")) {
                        "hadir" -> hadir++
                        "terlambat" -> terlambat++
                        "alpha" -> alpha++
                    }
                }

                tvStatHadir.text = hadir.toString()
                tvStatTerlambat.text = terlambat.toString()
                tvStatAlpha.text = alpha.toString()
            }
    }

    private fun startFaceRegistration() {
        val intent = Intent(requireContext(), FaceRegistrationActivity::class.java)
        startActivity(intent)
    }

    private fun startFaceRecognition(type: String) {
        val intent = Intent(requireContext(), FaceRecognitionActivity::class.java)
        intent.putExtra(FaceRecognitionActivity.EXTRA_ATTENDANCE_TYPE, type)
        startActivity(intent)
    }

    private fun startQrScanner() {
        val integrator = IntentIntegrator.forSupportFragment(this)
        integrator.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
        integrator.setPrompt("Arahkan kamera ke QR Code")
        integrator.setCameraId(0)
        integrator.setBeepEnabled(true)
        integrator.setBarcodeImageEnabled(false)
        integrator.setCaptureActivity(PortraitCaptureActivity::class.java)
        integrator.initiateScan()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null && result.contents != null) {
            processQrCode(result.contents)
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun processQrCode(qrContent: String) {
        // QR format: DUDI_ID|timestamp
        val parts = qrContent.split("|")
        if (parts.size < 2) {
            Toast.makeText(context, "QR Code tidak valid", Toast.LENGTH_SHORT).show()
            return
        }

        val dudiId = parts[0]
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val currentTime = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        // Check if already checked in
        if (todayCheckIn != null && todayCheckOut != null) {
            Toast.makeText(context, "Absensi hari ini sudah lengkap", Toast.LENGTH_SHORT).show()
            return
        }

        // Get DUDI data for time settings
        db.collection("dudi").document(dudiId).get()
            .addOnSuccessListener { dudiDoc ->
                if (!dudiDoc.exists()) {
                    Toast.makeText(context, "Data DUDI tidak ditemukan", Toast.LENGTH_SHORT).show()
                    return@addOnSuccessListener
                }

                val company = dudiDoc.getString("company") ?: "Unknown"
                val checkInOnTime = dudiDoc.getString("checkInOnTime") ?: "08:00"
                val checkInLateLimit = dudiDoc.getString("checkInLateLimit") ?: "09:00"

                val timestamp = Timestamp.now()

                if (todayCheckIn == null) {
                    // Check-in via QR
                    if (currentTime > checkInLateLimit) {
                        Toast.makeText(context, "Sudah melewati batas absen datang", Toast.LENGTH_SHORT).show()
                        return@addOnSuccessListener
                    }

                    val status = if (currentTime <= checkInOnTime) "hadir" else "terlambat"

                    val attendanceData = hashMapOf(
                        "studentId" to userId,
                        "dudiId" to dudiId,
                        "company" to company,
                        "date" to today,
                        "checkIn" to timestamp,
                        "checkOut" to null,
                        "status" to status,
                        "type" to "qr_code"
                    )

                    db.collection("attendance").add(attendanceData)
                        .addOnSuccessListener {
                            Toast.makeText(context, "Absen datang berhasil! Status: $status", Toast.LENGTH_SHORT).show()
                            loadTodayAttendance()
                            loadMonthlyStats()
                        }
                } else {
                    // Check-out via QR
                    db.collection("attendance")
                        .whereEqualTo("studentId", userId)
                        .whereEqualTo("date", today)
                        .get()
                        .addOnSuccessListener { docs ->
                            if (docs.isEmpty) return@addOnSuccessListener
                            
                            db.collection("attendance")
                                .document(docs.documents[0].id)
                                .update("checkOut", timestamp)
                                .addOnSuccessListener {
                                    Toast.makeText(context, "Absen pulang berhasil!", Toast.LENGTH_SHORT).show()
                                    loadTodayAttendance()
                                }
                        }
                }
            }
    }
}