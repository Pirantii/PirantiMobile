package com.nouzen.siaprak.siswa.attendance

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.nouzen.siaprak.R
import java.text.SimpleDateFormat
import java.util.*

class AttendanceHistoryActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var adapter: AttendanceAdapter
    private val attendanceList = mutableListOf<AttendanceItem>()
    private val db = FirebaseFirestore.getInstance()
    private lateinit var studentId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_attendance_history)

        val sharedPref = getSharedPreferences("UserPrefs", MODE_PRIVATE)
        studentId = sharedPref.getString("userId", "") ?: ""

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Riwayat Kehadiran"
        toolbar.setNavigationOnClickListener { onBackPressed() }

        recyclerView = findViewById(R.id.rv_attendance_history)
        recyclerView.layoutManager = LinearLayoutManager(this)
        adapter = AttendanceAdapter(attendanceList)
        recyclerView.adapter = adapter

        loadAttendanceHistory()
    }

    private fun loadAttendanceHistory() {
        if (studentId.isEmpty()) return

        db.collection("attendance")
            .whereEqualTo("studentId", studentId)
            .orderBy("date", Query.Direction.DESCENDING)
            .limit(50)
            .get()
            .addOnSuccessListener { documents ->
                attendanceList.clear()

                for (document in documents) {
                    val date = document.getString("date") ?: continue
                    val company = document.getString("company") ?: "Unknown"
                    val status = document.getString("status") ?: "hadir"
                    val checkIn = document.getTimestamp("checkIn")
                    val checkOut = document.getTimestamp("checkOut")
                    val checkInAccuracy = document.getLong("checkInAccuracy")?.toInt()
                    val checkOutAccuracy = document.getLong("checkOutAccuracy")?.toInt()

                    attendanceList.add(
                        AttendanceItem(
                            date = date,
                            company = company,
                            status = status,
                            checkIn = checkIn,
                            checkOut = checkOut,
                            checkInAccuracy = checkInAccuracy,
                            checkOutAccuracy = checkOutAccuracy
                        )
                    )
                }

                adapter.notifyDataSetChanged()
                findViewById<TextView>(R.id.tv_empty_history).visibility =
                    if (attendanceList.isEmpty()) View.VISIBLE else View.GONE
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Gagal memuat: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    data class AttendanceItem(
        val date: String,
        val company: String,
        val status: String,
        val checkIn: Timestamp?,
        val checkOut: Timestamp?,
        val checkInAccuracy: Int?,
        val checkOutAccuracy: Int?
    )

    inner class AttendanceAdapter(private val items: List<AttendanceItem>) :
        RecyclerView.Adapter<AttendanceAdapter.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_attendance_history, parent, false)
            return ViewHolder(view)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvDate: TextView = itemView.findViewById(R.id.tv_attendance_date)
            private val tvMonth: TextView = itemView.findViewById(R.id.tv_attendance_month)
            private val tvLocation: TextView = itemView.findViewById(R.id.tv_attendance_location)
            private val tvTime: TextView = itemView.findViewById(R.id.tv_attendance_time)
            private val tvStatus: TextView = itemView.findViewById(R.id.tv_attendance_status)
            private val tvAccuracy: TextView = itemView.findViewById(R.id.tv_attendance_accuracy)

            fun bind(item: AttendanceItem) {
                val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                val displayDateFormat = SimpleDateFormat("dd", Locale("id", "ID"))
                val monthFormat = SimpleDateFormat("MMM", Locale("id", "ID"))
                val timeFormat = SimpleDateFormat("HH:mm", Locale("id", "ID"))

                try {
                    val date = dateFormat.parse(item.date)
                    if (date != null) {
                        tvDate.text = displayDateFormat.format(date)
                        tvMonth.text = monthFormat.format(date).uppercase()
                    }
                } catch (e: Exception) {
                    tvDate.text = "--"
                    tvMonth.text = "---"
                }

                tvLocation.text = item.company

                // Format check-in and check-out times
                val checkInTime = item.checkIn?.let { timeFormat.format(it.toDate()) } ?: "--:--"
                val checkOutTime = item.checkOut?.let { timeFormat.format(it.toDate()) } ?: "--:--"
                tvTime.text = "Datang: $checkInTime | Pulang: $checkOutTime"

                // Status display
                tvStatus.text = when (item.status.lowercase()) {
                    "hadir" -> "Hadir"
                    "terlambat" -> "Terlambat"
                    "izin" -> "Izin"
                    else -> "Alpha"
                }

                val statusColor = when (item.status.lowercase()) {
                    "hadir" -> R.color.attendance_present
                    "terlambat" -> R.color.attendance_late
                    "izin" -> R.color.attendance_excused
                    else -> R.color.attendance_absent
                }
                tvStatus.setTextColor(ContextCompat.getColor(itemView.context, statusColor))

                // Accuracy display
                if (item.checkInAccuracy != null) {
                    tvAccuracy.visibility = View.VISIBLE
                    val accuracyText = StringBuilder("Akurasi: ${item.checkInAccuracy}%")
                    if (item.checkOutAccuracy != null) {
                        accuracyText.append(" / ${item.checkOutAccuracy}%")
                    }
                    tvAccuracy.text = accuracyText.toString()
                } else {
                    tvAccuracy.visibility = View.GONE
                }
            }
        }
    }
}