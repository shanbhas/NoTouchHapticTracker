package com.example.notouchhaptictracker.presentation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.MeasureClient
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DataTypeAvailability
import androidx.health.services.client.data.DeltaDataType
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executor

/**
 * HeartRateService - Tries multiple approaches to get HR on Samsung watches:
 * 1. Health Services MeasureClient (preferred for Wear OS 3+)
 * 2. Standard SensorManager (fallback)
 */
class HeartRateService(private val context: Context) : SensorEventListener {

    companion object {
        private const val TAG = "HeartRateService"
    }

    private val healthServicesClient = HealthServices.getClient(context)
    private val measureClient: MeasureClient = healthServicesClient.measureClient
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    private var measureCallback: MeasureCallback? = null
    private var hrListener: ((Float) -> Unit)? = null
    private var isHealthServicesRegistered = false
    private var isSensorRegistered = false

    private var hrSensor: Sensor? = null

    init {
        // Find HR sensor
        hrSensor = sensorManager.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        Log.d(TAG, "HR Sensor found: ${hrSensor?.name ?: "NONE"}")

        // Log all heart-related sensors
        sensorManager.getSensorList(Sensor.TYPE_ALL).forEach { sensor ->
            if (sensor.name.lowercase().contains("heart") ||
                sensor.name.lowercase().contains("ppg") ||
                sensor.name.lowercase().contains("pulse")) {
                Log.d(TAG, "Available sensor: ${sensor.name} (type=${sensor.type})")
            }
        }
    }

    /**
     * Check permissions
     */
    private fun hasBodySensorPermission(): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) ==
                PackageManager.PERMISSION_GRANTED
        Log.d(TAG, "BODY_SENSORS permission: $granted")
        return granted
    }

    /**
     * Check if heart rate measurement is supported via Health Services
     */
    fun checkHeartRateSupported(onResult: (Boolean) -> Unit) {
        Log.d(TAG, "Checking HR capabilities...")

        if (!hasBodySensorPermission()) {
            Log.e(TAG, "Missing BODY_SENSORS permission!")
            onResult(false)
            return
        }

        val future = measureClient.getCapabilitiesAsync()

        Futures.addCallback(future, object : FutureCallback<androidx.health.services.client.data.MeasureCapabilities> {
            override fun onSuccess(capabilities: androidx.health.services.client.data.MeasureCapabilities?) {
                val supported = capabilities?.let {
                    DataType.HEART_RATE_BPM in it.supportedDataTypesMeasure
                } ?: false
                Log.d(TAG, "Health Services HR supported: $supported")
                mainHandler.post { onResult(supported || hrSensor != null) }
            }

            override fun onFailure(t: Throwable) {
                Log.e(TAG, "Health Services check failed: ${t.message}")
                // Fallback to sensor check
                mainHandler.post { onResult(hrSensor != null) }
            }
        }, MoreExecutors.directExecutor())
    }

    /**
     * Start listening to heart rate - tries both Health Services and SensorManager
     */
    fun startListening(onHeartRate: (Float) -> Unit) {
        if (isHealthServicesRegistered || isSensorRegistered) {
            Log.d(TAG, "Already listening")
            return
        }

        hrListener = onHeartRate

        // Try Health Services first
        startHealthServicesListener()

        // Also try SensorManager as backup
        startSensorListener()
    }

    private fun startHealthServicesListener() {
        measureCallback = object : MeasureCallback {
            override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {
                Log.d(TAG, "=== HS onAvailabilityChanged: $availability ===")

                when (availability) {
                    is DataTypeAvailability -> {
                        when (availability) {
                            DataTypeAvailability.AVAILABLE -> Log.d(TAG, "✓ HS HR AVAILABLE")
                            DataTypeAvailability.ACQUIRING -> Log.d(TAG, "⏳ HS HR ACQUIRING...")
                            DataTypeAvailability.UNAVAILABLE -> Log.w(TAG, "✗ HS HR UNAVAILABLE")
                            DataTypeAvailability.UNAVAILABLE_DEVICE_OFF_BODY -> Log.w(TAG, "✗ HS Watch OFF BODY")
                            else -> Log.d(TAG, "HS availability: $availability")
                        }
                    }
                    else -> Log.d(TAG, "HS Other availability: $availability")
                }
            }

            override fun onDataReceived(data: DataPointContainer) {
                Log.d(TAG, "=== HS onDataReceived ===")
                val heartRatePoints = data.getData(DataType.HEART_RATE_BPM)
                Log.d(TAG, "HS HR points: ${heartRatePoints.size}")

                heartRatePoints.forEach { point ->
                    val hr = point.value.toFloat()
                    Log.d(TAG, "❤️ HS HR: $hr BPM")
                    mainHandler.post { hrListener?.invoke(hr) }
                }
            }
        }

        Log.d(TAG, "Registering Health Services callback...")

        try {
            // Synchronous registration
            measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, measureCallback!!)
            isHealthServicesRegistered = true
            Log.d(TAG, "✓ Health Services HR registered")
        } catch (e: Exception) {
            Log.e(TAG, "✗ Health Services registration failed: ${e.message}")
            isHealthServicesRegistered = false
        }
    }

    private fun startSensorListener() {
        if (hrSensor == null) {
            Log.w(TAG, "No HR sensor available for SensorManager")
            return
        }

        Log.d(TAG, "Registering SensorManager HR listener...")

        // Try with flush handler to force data delivery
        val success = sensorManager.registerListener(
            this,
            hrSensor,
            SensorManager.SENSOR_DELAY_NORMAL,
            mainHandler
        )

        if (success) {
            isSensorRegistered = true
            Log.d(TAG, "✓ SensorManager HR registered")
        } else {
            Log.e(TAG, "✗ SensorManager HR registration failed")

            // Try alternative registration
            val success2 = sensorManager.registerListener(this, hrSensor, 1000000) // 1 second
            if (success2) {
                isSensorRegistered = true
                Log.d(TAG, "✓ SensorManager HR registered (1sec delay)")
            } else {
                Log.e(TAG, "✗ All SensorManager registrations failed")
            }
        }
    }

    // SensorEventListener callbacks
    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_HEART_RATE) {
            val hr = event.values.firstOrNull() ?: return
            Log.d(TAG, "❤️ Sensor HR: $hr BPM (accuracy=${event.accuracy})")
            if (hr > 0) {
                mainHandler.post { hrListener?.invoke(hr) }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        Log.d(TAG, "Sensor accuracy changed: $accuracy")
    }

    /**
     * Stop listening
     */
    fun stopListening() {
        // Unregister Health Services
        if (isHealthServicesRegistered && measureCallback != null) {
            measureClient.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, measureCallback!!)
            Log.d(TAG, "Health Services unregistered")
        }

        // Unregister SensorManager
        if (isSensorRegistered) {
            sensorManager.unregisterListener(this)
            Log.d(TAG, "SensorManager unregistered")
        }

        isHealthServicesRegistered = false
        isSensorRegistered = false
        measureCallback = null
        hrListener = null
    }

    fun isListening(): Boolean = isHealthServicesRegistered || isSensorRegistered
}
