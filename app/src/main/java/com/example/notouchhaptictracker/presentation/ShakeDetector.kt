package com.example.notouchhaptictracker.presentation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import kotlin.math.sqrt

/**
 * ShakeDetector - Detects shake gestures using the accelerometer
 *
 * Optimized for wrist-based shake detection on a smartwatch.
 * Accounts for the fact that watch shake gestures are typically
 * smaller/faster than phone shake gestures.
 */
class ShakeDetector(context: Context) : SensorEventListener {

    private val sensorManager: SensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    // Callback for shake events
    private var onShakeListener: OnShakeListener? = null

    // Configuration
    private var shakeThreshold = DEFAULT_SHAKE_THRESHOLD
    private var shakeTimeout = DEFAULT_SHAKE_TIMEOUT
    private var shakeCooldown = DEFAULT_SHAKE_COOLDOWN

    // State tracking
    private var lastShakeTime: Long = 0
    private var lastUpdateTime: Long = 0
    private var lastX = 0f
    private var lastY = 0f
    private var lastZ = 0f
    private var isEnabled = false

    // For detecting shake patterns (e.g., double-shake)
    private var shakeCount = 0
    private var firstShakeTime: Long = 0

    companion object {
        private const val TAG = "ShakeDetector"

        // Default sensitivity values optimized for watch
        const val DEFAULT_SHAKE_THRESHOLD = 10f  // Lower than phone due to smaller movements
        const val DEFAULT_SHAKE_TIMEOUT = 100L   // Minimum time between samples
        const val DEFAULT_SHAKE_COOLDOWN = 400L  // Cooldown after shake detection

        // Sensitivity presets
        const val SENSITIVITY_LOW = 15f
        const val SENSITIVITY_MEDIUM = 10f
        const val SENSITIVITY_HIGH = 7f
    }

    interface OnShakeListener {
        fun onShake()
        fun onDoubleShake() {} // Optional: implement for double-shake detection
    }

    /**
     * Set the shake listener
     */
    fun setOnShakeListener(listener: OnShakeListener) {
        onShakeListener = listener
    }

    /**
     * Set shake sensitivity
     * @param threshold Lower values = more sensitive
     */
    fun setSensitivity(threshold: Float) {
        shakeThreshold = threshold
    }

    /**
     * Start listening for shake events
     */
    fun start() {
        if (accelerometer == null) {
            Log.e(TAG, "No accelerometer available on this device")
            return
        }

        if (!isEnabled) {
            sensorManager.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI  // ~60Hz, good for gesture detection
            )
            isEnabled = true
            Log.d(TAG, "Shake detection started")
        }
    }

    /**
     * Stop listening for shake events
     */
    fun stop() {
        if (isEnabled) {
            sensorManager.unregisterListener(this)
            isEnabled = false
            Log.d(TAG, "Shake detection stopped")
        }
    }

    /**
     * Temporarily enable shake detection for a specific duration
     */
    fun enableForDuration(durationMs: Long, callback: () -> Unit) {
        start()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            stop()
            callback()
        }, durationMs)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return

        val currentTime = System.currentTimeMillis()

        // Rate limiting
        if (currentTime - lastUpdateTime < shakeTimeout) return

        val timeDelta = currentTime - lastUpdateTime
        lastUpdateTime = currentTime

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        // Calculate acceleration change
        val deltaX = x - lastX
        val deltaY = y - lastY
        val deltaZ = z - lastZ

        lastX = x
        lastY = y
        lastZ = z

        // Skip the first reading (no previous values)
        if (timeDelta > 1000) return

        // Calculate magnitude of acceleration change
        val acceleration = sqrt(
            (deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ).toDouble()
        ).toFloat() / timeDelta * 10000

        // Check if shake threshold exceeded
        if (acceleration > shakeThreshold) {
            // Cooldown check
            if (currentTime - lastShakeTime > shakeCooldown) {
                lastShakeTime = currentTime

                // Track for double-shake detection
                if (currentTime - firstShakeTime < 800) {
                    shakeCount++
                    if (shakeCount >= 2) {
                        Log.d(TAG, "Double shake detected!")
                        onShakeListener?.onDoubleShake()
                        shakeCount = 0
                    }
                } else {
                    firstShakeTime = currentTime
                    shakeCount = 1
                }

                Log.d(TAG, "Shake detected! Acceleration: $acceleration")
                onShakeListener?.onShake()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed for shake detection
    }

    /**
     * Check if accelerometer is available
     */
    fun isAvailable(): Boolean = accelerometer != null

    /**
     * Reset shake detection state
     */
    fun reset() {
        lastShakeTime = 0
        shakeCount = 0
        firstShakeTime = 0
    }
}
