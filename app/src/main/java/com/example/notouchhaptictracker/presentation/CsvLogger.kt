package com.example.notouchhaptictracker.presentation

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.*

/**
 * CsvLogger - Logs user responses and system events to CSV files.
 *
 * Two CSV files:
 *
 * 1. user_responses.csv — Every time the user rates mood/stress
 *    Columns: timestamp, date, time, query_type, rating, heart_rate, baseline_hr, input_method
 *
 * 2. events.csv — System events (query triggered, timeouts, etc.)
 *    Columns: timestamp, event_type, detail, value1, value2
 *
 * Location: /data/data/com.example.notouchhaptictracker/files/
 * Pull via:
 *   adb pull /data/data/com.example.notouchhaptictracker/files/user_responses.csv
 *   adb pull /data/data/com.example.notouchhaptictracker/files/events.csv
 */
class CsvLogger(private val context: Context) {

    companion object {
        private const val TAG = "CsvLogger"
        private const val RESPONSE_FILE = "user_responses.csv"
        private const val EVENT_FILE = "events.csv"
        private const val RESPONSE_HEADER = "timestamp,date,time,query_type,rating,heart_rate,baseline_hr,input_method"
        private const val EVENT_HEADER = "timestamp,event_type,detail,value1,value2"
    }

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    init {
        ensureFile(RESPONSE_FILE, RESPONSE_HEADER)
        ensureFile(EVENT_FILE, EVENT_HEADER)
    }

    /**
     * Log a user response (mood/stress rating)
     */
    fun logResponse(queryType: String, rating: Int, heartRate: Int, baseline: Int, inputMethod: String) {
        val now = Date()
        val row = "${isoFormat.format(now)},${dateFormat.format(now)},${timeFormat.format(now)},$queryType,$rating,$heartRate,$baseline,$inputMethod"
        appendLine(RESPONSE_FILE, row)
        Log.d(TAG, "✓ RESPONSE: $row")
    }

    /**
     * Log a system event (query triggered, timeout, etc.)
     */
    fun logEvent(eventType: String, detail: String, value1: Int, value2: Int) {
        val now = Date()
        val row = "${isoFormat.format(now)},$eventType,$detail,$value1,$value2"
        appendLine(EVENT_FILE, row)
        Log.d(TAG, "✓ EVENT: $row")
    }

    fun getResponseFilePath(): String = File(context.filesDir, RESPONSE_FILE).absolutePath
    fun getEventFilePath(): String = File(context.filesDir, EVENT_FILE).absolutePath

    fun getResponseCount(): Int {
        return try {
            val f = File(context.filesDir, RESPONSE_FILE)
            if (!f.exists()) 0 else maxOf(0, f.readLines().size - 1)
        } catch (_: Exception) { 0 }
    }

    private fun appendLine(fileName: String, line: String) {
        try {
            val file = File(context.filesDir, fileName)
            PrintWriter(FileWriter(file, true)).use { it.println(line) }
        } catch (e: Exception) {
            Log.e(TAG, "Write failed ($fileName): ${e.message}")
        }
    }

    private fun ensureFile(fileName: String, header: String) {
        try {
            val file = File(context.filesDir, fileName)
            if (!file.exists()) {
                PrintWriter(FileWriter(file)).use { it.println(header) }
                Log.d(TAG, "Created: ${file.absolutePath}")
            } else {
                Log.d(TAG, "Exists: ${file.absolutePath}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Init failed ($fileName): ${e.message}")
        }
    }
}
