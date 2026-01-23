package com.example.notouchhaptictracker.presentation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.*
import kotlinx.coroutines.*
import kotlin.math.sqrt

class MainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var vibrator: Vibrator
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var speechRecognizer: SpeechRecognizer? = null

    // Shake detection variables
    private var lastShakeTime: Long = 0
    private var lastX = 0f
    private var lastY = 0f
    private var lastZ = 0f
    private val shakeThreshold = 12f // Adjust sensitivity as needed
    private val shakeTimeout = 500L // ms between shake detections

    // State variables
    private var currentQueryType = mutableStateOf(QueryType.NONE)
    private var currentNumber = mutableStateOf(0)
    private var isWaitingForInput = mutableStateOf(false)
    private var statusMessage = mutableStateOf("Tap to start")
    private var lastResponse = mutableStateOf<Int?>(null)

    // Callback for shake detection
    private var onShakeDetected: (() -> Unit)? = null

    enum class QueryType {
        NONE, MOOD, STRESS
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.all { it.value }) {
            initializeSpeechRecognizer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize vibrator
        vibrator = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vibratorManager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        // Initialize sensor manager for shake detection
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        // Check and request permissions
        checkAndRequestPermissions()

        setContent {
            MoodTrackerApp()
        }
    }

    private fun checkAndRequestPermissions() {
        val permissions = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BODY_SENSORS
        )

        val permissionsToRequest = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            initializeSpeechRecognizer()
        }
    }

    private fun initializeSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(createRecognitionListener())
        }
    }

    @Composable
    fun MoodTrackerApp() {
        val queryType by currentQueryType
        val number by currentNumber
        val waiting by isWaitingForInput
        val status by statusMessage
        val response by lastResponse

        MaterialTheme {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(16.dp)
                ) {
                    // Status indicator
                    Text(
                        text = when (queryType) {
                            QueryType.MOOD -> "😊 MOOD"
                            QueryType.STRESS -> "😰 STRESS"
                            QueryType.NONE -> "Ready"
                        },
                        fontSize = 18.sp,
                        color = when (queryType) {
                            QueryType.MOOD -> Color(0xFF4CAF50)
                            QueryType.STRESS -> Color(0xFFFF5722)
                            QueryType.NONE -> Color.White
                        },
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Current number being asked
                    if (waiting && number > 0) {
                        Text(
                            text = "Rate: $number",
                            fontSize = 24.sp,
                            color = Color.Yellow,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Status message
                    Text(
                        text = status,
                        fontSize = 14.sp,
                        color = Color.Gray,
                        textAlign = TextAlign.Center
                    )

                    // Last response
                    response?.let {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Last: $it/5",
                            fontSize = 12.sp,
                            color = Color.Cyan,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Control buttons
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { startMoodQuery() },
                            modifier = Modifier.size(60.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFF4CAF50)
                            )
                        ) {
                            Text("M", fontSize = 16.sp)
                        }

                        Button(
                            onClick = { startStressQuery() },
                            modifier = Modifier.size(60.dp),
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = Color(0xFFFF5722)
                            )
                        ) {
                            Text("S", fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }

    // ==================== HAPTIC PATTERNS ====================

    /**
     * Pattern 1: MOOD Query
     * Two short pulses followed by a longer pulse
     * Pattern: buzz-buzz-buzzzzz
     */
    private fun vibrateMoodPattern() {
        val timings = longArrayOf(0, 100, 100, 100, 100, 300)
        val amplitudes = intArrayOf(0, 200, 0, 200, 0, 255)
        val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
        vibrator.vibrate(effect)
    }

    /**
     * Pattern 2: STRESS Query
     * Three rapid pulses followed by two long pulses
     * Pattern: bip-bip-bip-buzzzz-buzzzz
     */
    private fun vibrateStressPattern() {
        val timings = longArrayOf(0, 50, 50, 50, 50, 50, 100, 250, 100, 250)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255, 0, 200, 0, 200)
        val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
        vibrator.vibrate(effect)
    }

    /**
     * Vibrate a number pattern (1-5)
     * Each number is represented by that many distinct pulses
     */
    private fun vibrateNumber(number: Int) {
        if (number < 1 || number > 5) return

        val pulseOn = 150L
        val pulseOff = 200L
        val timings = mutableListOf<Long>()
        val amplitudes = mutableListOf<Int>()

        timings.add(0) // Start delay
        amplitudes.add(0)

        for (i in 1..number) {
            timings.add(pulseOn)
            amplitudes.add(255)
            if (i < number) {
                timings.add(pulseOff)
                amplitudes.add(0)
            }
        }

        val effect = VibrationEffect.createWaveform(
            timings.toLongArray(),
            amplitudes.toIntArray(),
            -1
        )
        vibrator.vibrate(effect)
    }

    /**
     * Quick confirmation vibration when input is received
     */
    private fun vibrateConfirmation() {
        val effect = VibrationEffect.createOneShot(100, 255)
        vibrator.vibrate(effect)
    }

    // ==================== QUERY FLOW ====================

    private fun startMoodQuery() {
        CoroutineScope(Dispatchers.Main).launch {
            currentQueryType.value = QueryType.MOOD
            statusMessage.value = "Asking about mood..."

            // Vibrate mood pattern
            vibrateMoodPattern()
            delay(1000)

            // Start the number selection process
            startNumberSelection()
        }
    }

    private fun startStressQuery() {
        CoroutineScope(Dispatchers.Main).launch {
            currentQueryType.value = QueryType.STRESS
            statusMessage.value = "Asking about stress..."

            // Vibrate stress pattern
            vibrateStressPattern()
            delay(1200)

            // Start the number selection process
            startNumberSelection()
        }
    }

    private fun startNumberSelection() {
        CoroutineScope(Dispatchers.Main).launch {
            isWaitingForInput.value = true

            for (num in 1..5) {
                currentNumber.value = num
                statusMessage.value = "Shake or say '$num' to select"

                // Vibrate the number
                vibrateNumber(num)

                // Wait for input (shake or voice)
                val inputReceived = waitForInput(num, 3000L)

                if (inputReceived) {
                    // User selected this number
                    handleSelection(num)
                    return@launch
                }

                // Small delay before next number
                delay(500)
            }

            // No selection made
            statusMessage.value = "No selection - try again"
            isWaitingForInput.value = false
            currentQueryType.value = QueryType.NONE
            currentNumber.value = 0
        }
    }

    private suspend fun waitForInput(expectedNumber: Int, timeoutMs: Long): Boolean {
        var inputReceived = false
        val job = CoroutineScope(Dispatchers.Main).launch {
            // Set up shake detection callback
            onShakeDetected = {
                inputReceived = true
            }

            // Start voice recognition
            startVoiceRecognition(expectedNumber) { recognized ->
                if (recognized) {
                    inputReceived = true
                }
            }
        }

        // Wait for timeout or input
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs && !inputReceived) {
            delay(50)
        }

        job.cancel()
        onShakeDetected = null
        stopVoiceRecognition()

        return inputReceived
    }

    private fun handleSelection(number: Int) {
        vibrateConfirmation()
        lastResponse.value = number

        val queryName = when (currentQueryType.value) {
            QueryType.MOOD -> "Mood"
            QueryType.STRESS -> "Stress"
            QueryType.NONE -> "Rating"
        }

        statusMessage.value = "$queryName: $number/5 recorded!"
        Log.d("MoodTracker", "${currentQueryType.value}: $number")

        // Reset state after delay
        CoroutineScope(Dispatchers.Main).launch {
            delay(2000)
            isWaitingForInput.value = false
            currentQueryType.value = QueryType.NONE
            currentNumber.value = 0
            statusMessage.value = "Tap to start"
        }

        // Here you would typically save the data
        saveResponse(currentQueryType.value, number)
    }

    private fun saveResponse(type: QueryType, rating: Int) {
        // TODO: Implement data persistence
        // Could use Room database, SharedPreferences, or send to a server
        Log.d("MoodTracker", "Saved: $type = $rating at ${System.currentTimeMillis()}")
    }

    // ==================== SHAKE DETECTION ====================

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        if (!isWaitingForInput.value) return

        val currentTime = System.currentTimeMillis()
        if (currentTime - lastShakeTime < shakeTimeout) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        val deltaX = x - lastX
        val deltaY = y - lastY
        val deltaZ = z - lastZ

        lastX = x
        lastY = y
        lastZ = z

        val acceleration = sqrt((deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ).toDouble()).toFloat()

        if (acceleration > shakeThreshold) {
            lastShakeTime = currentTime
            Log.d("MoodTracker", "Shake detected! Acceleration: $acceleration")
            onShakeDetected?.invoke()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // Not needed
    }

    // ==================== VOICE RECOGNITION ====================

    private fun startVoiceRecognition(expectedNumber: Int, callback: (Boolean) -> Unit) {
        if (speechRecognizer == null) {
            callback(false)
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                matches?.forEach { result ->
                    if (parseSpokenNumber(result) == expectedNumber) {
                        callback(true)
                        return
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                matches?.forEach { result ->
                    if (parseSpokenNumber(result) == expectedNumber) {
                        callback(true)
                        return
                    }
                }
            }

            override fun onError(error: Int) {
                Log.e("MoodTracker", "Speech recognition error: $error")
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e("MoodTracker", "Failed to start speech recognition", e)
        }
    }

    private fun stopVoiceRecognition() {
        try {
            speechRecognizer?.stopListening()
        } catch (e: Exception) {
            Log.e("MoodTracker", "Failed to stop speech recognition", e)
        }
    }

    private fun parseSpokenNumber(text: String): Int? {
        val normalized = text.lowercase().trim()

        // Direct number match
        normalized.toIntOrNull()?.let { if (it in 1..5) return it }

        // Word to number mapping
        val wordMap = mapOf(
            "one" to 1, "won" to 1,
            "two" to 2, "to" to 2, "too" to 2,
            "three" to 3, "tree" to 3,
            "four" to 4, "for" to 4, "fore" to 4,
            "five" to 5
        )

        wordMap.forEach { (word, number) ->
            if (normalized.contains(word)) return number
        }

        return null
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onResults(results: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onError(error: Int) {}
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    // ==================== LIFECYCLE ====================

    override fun onResume() {
        super.onResume()
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
    }
}
