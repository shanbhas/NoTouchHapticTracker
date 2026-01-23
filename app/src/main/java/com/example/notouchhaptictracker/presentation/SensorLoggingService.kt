package com.example.notouchhaptictracker.presentation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

class SensorLoggingService : Service(), SensorEventListener {

    companion object {
        private const val TAG = "NoTouchTracker"
        private const val CHANNEL_ID = "notouchtracker_channel"
        private const val NOTIF_ID = 101
    }

    private lateinit var sensorManager: SensorManager
    private var hrSensor: Sensor? = null
    private var accelSensor: Sensor? = null

    // --- Day 4 state ---
    private var lastAccuracy: Int = -1

    private var lastHr: Float? = null
    private var lastAccMag: Float = 9.8f

    private var lastMag = 0f
    private var lastShakeTs = 0L
    private var shakeScore = 0
    private var lastGestureTs: Long = 0L

    private var lastAccLogTs: Long = 0L
    private val ACC_LOG_INTERVAL_MS = 250L

    private val hrWindow = ArrayDeque<Float>()
    private val HR_WINDOW_SIZE = 120
    private var baselineHr: Float? = null

    private var currentContext: String = "UNKNOWN"

    // thresholds (tune)
    private val MOVEMENT_LOW_THRESHOLD = 10.8f
    private val HR_NORMAL_EPS = 8f
    private val HR_HIGH_DELTA = 15f

    // cooldowns
    private var lastPattern1Ts: Long = 0L
    private var lastPattern2Ts: Long = 0L
    private val P1_COOLDOWN_MS = 30 * 60 * 1000L
    private val P2_COOLDOWN_MS = 45 * 60 * 1000L

    // CSV output
    private lateinit var outFile: File
    private lateinit var fos: FileOutputStream

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()

        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        setupCsv()

        Log.d(TAG, "SERVICE_CREATED")

        // Register sensors
        hrSensor?.let {
            Log.d(TAG, "Starting HR sensor (service)")
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        } ?: Log.e(TAG, "HR sensor not available")

        accelSensor?.let {
            Log.d(TAG, "Starting ACCEL sensor (service)")
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        } ?: Log.e(TAG, "Accelerometer not available")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())
        Log.d(TAG, "SERVICE_START_COMMAND")
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "SERVICE_DESTROY")
        try {
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {}
        try {
            fos.flush()
            fos.close()
        } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------- SENSORS ----------------

    override fun onSensorChanged(event: SensorEvent) {
        val ts = System.currentTimeMillis()

        when (event.sensor.type) {

            Sensor.TYPE_HEART_RATE -> {
                val hr = event.values.firstOrNull()
                if (hr != null) {
                    lastHr = hr
                    updateBaselineIfPossible(hr, lastAccMag)
                }
                logCsv("$ts,HR,$hr,ACC,$lastAccuracy")
                evaluateContextAndMaybeHaptic(ts)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                lastAccMag = mag

                if (ts - lastAccLogTs >= ACC_LOG_INTERVAL_MS) {
                    logCsv("$ts,ACC_MAG,$mag")
                    lastAccLogTs = ts
                }

                val delta = abs(mag - lastMag)
                lastMag = mag

                // shake detection
                val threshold = 1.2f
                if (delta > threshold) shakeScore += 1

                if (ts - lastShakeTs > 300) {
                    shakeScore = (shakeScore * 0.6).toInt()
                    lastShakeTs = ts
                }

                if (shakeScore >= 8) {
                    shakeScore = 0
                    lastGestureTs = ts
                    logCsv("$ts,GESTURE,SHAKE,delta=$delta")
                    // no direct vibration here; context policy handles P2
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_HEART_RATE) {
            lastAccuracy = accuracy
            logCsv("${System.currentTimeMillis()},ACC,$accuracy")
        }
    }

    // ---------------- DAY 4 LOGIC ----------------

    private fun updateBaselineIfPossible(hr: Float, accMag: Float) {
        val movementLow = accMag < MOVEMENT_LOW_THRESHOLD
        if (!movementLow) return

        hrWindow.addLast(hr)
        if (hrWindow.size > HR_WINDOW_SIZE) hrWindow.removeFirst()

        if (hrWindow.size >= 30) {
            baselineHr = hrWindow.average().toFloat()
        }
    }

    private fun evaluateContextAndMaybeHaptic(ts: Long) {
        val hr = lastHr ?: return
        val base = baselineHr ?: return

        val movementLow = lastAccMag < MOVEMENT_LOW_THRESHOLD
        val hrNormal = abs(hr - base) <= HR_NORMAL_EPS
        val recentGesture = (ts - lastGestureTs) < 10_000L

        val newContext = when {
            recentGesture -> "HIGH_AROUSAL"
            !movementLow && hr > base + HR_HIGH_DELTA -> "HIGH_AROUSAL"
            movementLow && hrNormal -> "LOW_AROUSAL"
            else -> "TRANSITION"
        }

        if (newContext != currentContext) {
            currentContext = newContext
            logCsv("$ts,CONTEXT,$currentContext,base=$base,hr=$hr,mag=$lastAccMag")
        }

        if (currentContext == "LOW_AROUSAL") {
            triggerPattern1(ts)
        } else if (currentContext == "HIGH_AROUSAL") {
            triggerPattern2(ts)
        }
    }

    private fun triggerPattern1(ts: Long) {
        if (ts - lastPattern1Ts < P1_COOLDOWN_MS) return
        lastPattern1Ts = ts
        logCsv("$ts,HAPTIC,P1")
        vibrateOneShot(120)
    }

    private fun triggerPattern2(ts: Long) {
        if (ts - lastPattern2Ts < P2_COOLDOWN_MS) return
        lastPattern2Ts = ts
        logCsv("$ts,HAPTIC,P2")
        vibrateWaveform(longArrayOf(0, 120, 80, 120, 80, 200))
    }

    private fun vibrateOneShot(ms: Long) {
        val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(ms)
        }
    }

    private fun vibrateWaveform(pattern: LongArray) {
        val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    // ---------------- CSV ----------------

    private fun setupCsv() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        outFile = File(filesDir, "notouch_day4_$stamp.csv")
        fos = FileOutputStream(outFile, true)
        logCsv("timestamp,type,value,extra1,extra2")
        Log.d(TAG, "CSV_FILE=${outFile.absolutePath}")
    }

    private fun logCsv(line: String) {
        try {
            fos.write((line + "\n").toByteArray())
            fos.flush()
            Log.d(TAG, line) // keep logcat too
        } catch (e: Exception) {
            Log.e(TAG, "CSV write failed: ${e.message}")
        }
    }

    // ---------------- NOTIFICATION ----------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "NoTouchTracker",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val builder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }

        return builder
            .setContentTitle("NoTouchTracker")
            .setContentText("Logging sensors in background")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
    }
}
