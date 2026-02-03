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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

class MainActivity : ComponentActivity(), SensorEventListener {

    private lateinit var vibrator: Vibrator
    private lateinit var sensorManager: SensorManager
    private lateinit var csvLogger: CsvLogger
    private lateinit var heartRateService: HeartRateService
    private var accelerometer: Sensor? = null
    private var speechRecognizer: SpeechRecognizer? = null

    // ==================== CONFIGURATION ====================
    // ↓↓↓ CHANGE THIS ONE VALUE TO ADJUST QUERY INTERVAL ↓↓↓
    // Currently 3 minutes for testing. Change to 60*60*1000L for 1 hour.
    private val QUERY_INTERVAL_MS = 3 * 60 * 1000L
    // ↑↑↑ CHANGE THIS ONE VALUE TO ADJUST QUERY INTERVAL ↑↑↑

    companion object {
        private const val TAG = "MoodTracker"

        // Heart rate thresholds
        private const val HR_SPIKE_DELTA = 15f     // BPM above baseline → stress
        private const val HR_NORMAL_EPS = 8f        // Within ±8 of baseline → normal
        private const val HR_BASELINE_SAMPLES = 30  // Min readings before baseline is valid
        private const val HR_WINDOW_SIZE = 120      // Rolling window size
        private const val MOVEMENT_LOW_THRESHOLD = 10.8f // Accel magnitude for "still"
    }

    // Shake detection
    private var lastShakeTime: Long = 0
    private var lastX = 0f; private var lastY = 0f; private var lastZ = 0f
    private val shakeThreshold = 12f
    private val shakeTimeout = 500L

    // Heart rate tracking
    private var lastHr: Float = 0f
    private var lastAccMag: Float = 9.8f
    private val hrWindow = ArrayDeque<Float>()
    private var baselineHr: Float? = null
    private var lastQueryTime: Long = 0

    // UI state
    private var currentQueryType = mutableStateOf(QueryType.NONE)
    private var currentNumber = mutableStateOf(0)
    private var isWaitingForInput = mutableStateOf(false)
    private var statusMessage = mutableStateOf("Monitoring ❤\uFE0F...")
    private var lastResponseText = mutableStateOf<String?>(null)
    private var displayHeartRate = mutableStateOf(0)
    private var displayBaseline = mutableStateOf(0)
    private var isQueryRunning = false

    // Input callback
    private var onShakeDetected: (() -> Unit)? = null

    // Voice: stores what number the user said
    @Volatile private var voiceRecognizedNumber: Int? = null

    enum class QueryType { NONE, MOOD, STRESS }

    private val requestBodySensorLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Log.d(TAG, "BODY_SENSORS permission result: $granted")
        if (!granted) {
            Log.e(TAG, "BODY_SENSORS denied! Please enable in Settings → Apps → NoTouchHapticTracker → Permissions")
            statusMessage.value = "Grant sensor permission in Settings"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        vibrator = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        // Use Health Services for HR (required for Samsung watches)
        heartRateService = HeartRateService(this)

        csvLogger = CsvLogger(this)

        // Request body sensors permission
        requestBodySensorsPermission()

        setContent { MoodTrackerApp() }
    }

    private fun requestBodySensorsPermission() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) ==
                PackageManager.PERMISSION_GRANTED

        Log.d(TAG, "BODY_SENSORS currently granted: $granted")

        if (!granted) {
            Log.d(TAG, "Launching BODY_SENSORS permission request...")
            requestBodySensorLauncher.launch(Manifest.permission.BODY_SENSORS)
        } else {
            Log.d(TAG, "BODY_SENSORS already granted!")
        }
    }

    private fun startSensorsAndVoice() {
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            Log.d(TAG, "Speech recognizer created")
        } else {
            Log.e(TAG, "Speech recognition NOT available on this device")
        }
    }

    // ==================== UI (no buttons) ====================

    @Composable
    fun MoodTrackerApp() {
        val queryType by currentQueryType
        val number by currentNumber
        val waiting by isWaitingForInput
        val status by statusMessage
        val response by lastResponseText
        val hr by displayHeartRate
        val baseline by displayBaseline

        MaterialTheme {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(12.dp)
                ) {
                    // Heart rate display
                    Text(
                        text = if (hr > 0) "❤\uFE0F $hr BPM" else "❤\uFE0F --",
                        fontSize = 20.sp,
                        color = when {
                            hr == 0 -> Color.Gray
                            baselineHr != null && hr > (baselineHr!! + HR_SPIKE_DELTA) -> Color.Red
                            baselineHr != null && abs(hr - baselineHr!!) <= HR_NORMAL_EPS -> Color.Green
                            else -> Color.Yellow
                        }
                    )

                    if (baseline > 0) {
                        Text(text = "baseline: $baseline", fontSize = 10.sp, color = Color.DarkGray)
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Query type indicator
                    if (queryType != QueryType.NONE) {
                        Text(
                            text = when (queryType) {
                                QueryType.MOOD -> "😊 MOOD?"
                                QueryType.STRESS -> "😰 STRESS?"
                                else -> ""
                            },
                            fontSize = 18.sp,
                            color = when (queryType) {
                                QueryType.MOOD -> Color(0xFF4CAF50)
                                QueryType.STRESS -> Color(0xFFFF5722)
                                else -> Color.White
                            }
                        )
                    }

                    // Current number being vibrated
                    if (waiting && number > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = "Rate: $number", fontSize = 24.sp, color = Color.Yellow)
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(text = status, fontSize = 12.sp, color = Color.Gray, textAlign = TextAlign.Center)

                    response?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = it, fontSize = 11.sp, color = Color.Cyan)
                    }

                    if (waiting) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = "🤚 Shake or 🗣 Say number", fontSize = 11.sp, color = Color.Yellow)
                    }
                }
            }
        }
    }

    // ==================== HEART RATE LOGIC ====================

    private fun onHeartRateReading(hr: Float) {
        Log.d(TAG, "HR reading: $hr")
        if (hr <= 0) {
            Log.d(TAG, "HR invalid (<=0), ignoring")
            return
        }
        lastHr = hr
        displayHeartRate.value = hr.toInt()

        // Build baseline from low-movement readings only
        if (lastAccMag < MOVEMENT_LOW_THRESHOLD) {
            hrWindow.addLast(hr)
            if (hrWindow.size > HR_WINDOW_SIZE) hrWindow.removeFirst()
            if (hrWindow.size >= HR_BASELINE_SAMPLES) {
                baselineHr = hrWindow.average().toFloat()
                displayBaseline.value = baselineHr!!.toInt()
            }
        }

        // Don't trigger if already running a query or within cooldown
        if (isQueryRunning || currentQueryType.value != QueryType.NONE) return
        val now = System.currentTimeMillis()
        if (now - lastQueryTime < QUERY_INTERVAL_MS) return

        val base = baselineHr ?: return // Need baseline first

        when {
            hr > base + HR_SPIKE_DELTA -> {
                Log.d(TAG, "HR SPIKE: $hr (baseline $base) → STRESS")
                lastQueryTime = now
                startQuery(QueryType.STRESS, hr)
            }
            abs(hr - base) <= HR_NORMAL_EPS -> {
                Log.d(TAG, "HR NORMAL: $hr (baseline $base) → MOOD")
                lastQueryTime = now
                startQuery(QueryType.MOOD, hr)
            }
        }
    }

    // ==================== HAPTIC PATTERNS ====================

    private fun vibrateMoodPattern() {
        val timings = longArrayOf(0, 100, 100, 100, 100, 300)
        val amplitudes = intArrayOf(0, 200, 0, 200, 0, 255)
        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    private fun vibrateStressPattern() {
        val timings = longArrayOf(0, 50, 50, 50, 50, 50, 100, 250, 100, 250)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255, 0, 200, 0, 200)
        vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
    }

    private fun vibrateNumber(number: Int) {
        if (number !in 1..5) return
        val timings = mutableListOf(0L)
        val amplitudes = mutableListOf(0)
        for (i in 1..number) {
            timings.add(150L); amplitudes.add(255)
            if (i < number) { timings.add(200L); amplitudes.add(0) }
        }
        vibrator.vibrate(VibrationEffect.createWaveform(timings.toLongArray(), amplitudes.toIntArray(), -1))
    }

    private fun vibrateConfirmation() {
        vibrator.vibrate(VibrationEffect.createOneShot(100, 255))
    }

    // ==================== QUERY FLOW ====================

    private fun startQuery(type: QueryType, triggerHr: Float) {
        isQueryRunning = true

        CoroutineScope(Dispatchers.Main).launch {
            currentQueryType.value = type
            statusMessage.value = "Asking about ${type.name.lowercase()}..."

            csvLogger.logEvent("QUERY_TRIGGERED", type.name, triggerHr.toInt(), baselineHr?.toInt() ?: 0)

            when (type) {
                QueryType.MOOD -> vibrateMoodPattern()
                QueryType.STRESS -> vibrateStressPattern()
                QueryType.NONE -> { isQueryRunning = false; return@launch }
            }
            delay(if (type == QueryType.MOOD) 1000L else 1200L)

            startNumberSelection(type, triggerHr)
        }
    }

    private fun startNumberSelection(type: QueryType, triggerHr: Float) {
        CoroutineScope(Dispatchers.Main).launch {
            isWaitingForInput.value = true

            for (num in 1..5) {
                currentNumber.value = num
                statusMessage.value = "Shake or say '$num'"
                voiceRecognizedNumber = null

                vibrateNumber(num)

                startVoiceRecognition()

                val selected = waitForInput(3000L)

                stopVoiceRecognition()

                if (selected) {
                    val chosenNumber = voiceRecognizedNumber ?: num
                    val inputMethod = if (voiceRecognizedNumber != null) "VOICE" else "SHAKE"
                    handleSelection(type, chosenNumber, triggerHr, inputMethod)
                    return@launch
                }

                delay(500)
            }

            // No selection
            csvLogger.logEvent("QUERY_TIMEOUT", type.name, 0, lastHr.toInt())
            statusMessage.value = "No selection"
            resetQueryState()
        }
    }

    private suspend fun waitForInput(timeoutMs: Long): Boolean {
        var inputReceived = false
        onShakeDetected = { inputReceived = true }

        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs && !inputReceived) {
            if (voiceRecognizedNumber != null) { inputReceived = true; break }
            delay(50)
        }

        onShakeDetected = null
        return inputReceived
    }

    private fun handleSelection(type: QueryType, rating: Int, triggerHr: Float, inputMethod: String) {
        vibrateConfirmation()

        val queryName = if (type == QueryType.MOOD) "Mood" else "Stress"
        statusMessage.value = "$queryName: $rating/5 ✓"
        lastResponseText.value = "$queryName: $rating/5 (${inputMethod.lowercase()})"
        Log.d(TAG, "RECORDED: $type=$rating via $inputMethod HR=$triggerHr base=${baselineHr}")

        // Save to CSV
        csvLogger.logResponse(
            queryType = type.name,
            rating = rating,
            heartRate = triggerHr.toInt(),
            baseline = baselineHr?.toInt() ?: 0,
            inputMethod = inputMethod
        )

        CoroutineScope(Dispatchers.Main).launch {
            delay(2000)
            resetQueryState()
        }
    }

    private fun resetQueryState() {
        isWaitingForInput.value = false
        currentQueryType.value = QueryType.NONE
        currentNumber.value = 0
        isQueryRunning = false
        statusMessage.value = "Monitoring ❤\uFE0F..."
    }

    // ==================== SENSOR CALLBACKS ====================

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        // Only accelerometer now - HR is handled by HeartRateService
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
            lastAccMag = sqrt(x * x + y * y + z * z)

            if (!isWaitingForInput.value) return

            val currentTime = System.currentTimeMillis()
            if (currentTime - lastShakeTime < shakeTimeout) return

            val accel = sqrt(
                ((x - lastX) * (x - lastX) + (y - lastY) * (y - lastY) + (z - lastZ) * (z - lastZ)).toDouble()
            ).toFloat()

            lastX = x; lastY = y; lastZ = z

            if (accel > shakeThreshold) {
                lastShakeTime = currentTime
                Log.d(TAG, "Shake! accel=$accel")
                onShakeDetected?.invoke()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ==================== VOICE RECOGNITION (FIXED) ====================
    //
    // OLD BUGS:
    // 1. setRecognitionListener called on every startVoiceRecognition() → orphaned listeners → error 7 spam
    // 2. Only accepted expectedNumber (saying "3" while on number 2 was ignored)
    // 3. No auto-restart on error → mic went dead after first error
    //
    // FIXES:
    // 1. Single persistent listener set once per recognition session
    // 2. Accept ANY number 1-5 from voice
    // 3. Auto-restart on non-fatal errors

    private var isVoiceListening = false

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { Log.d(TAG, "Voice: ready") }
        override fun onBeginningOfSpeech() { Log.d(TAG, "Voice: hearing speech") }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { Log.d(TAG, "Voice: speech ended") }

        override fun onError(error: Int) {
            val name = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "NO_MATCH"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "TIMEOUT"
                SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
                SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
                SpeechRecognizer.ERROR_NETWORK -> "NETWORK"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "BUSY"
                else -> "ERR_$error"
            }
            Log.d(TAG, "Voice: $name")
            isVoiceListening = false

            // Auto-restart on non-fatal errors while still waiting
            if (isWaitingForInput.value
                && error != SpeechRecognizer.ERROR_CLIENT
                && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            ) {
                CoroutineScope(Dispatchers.Main).launch {
                    delay(200)
                    if (isWaitingForInput.value) startVoiceRecognition()
                }
            }
        }

        override fun onResults(results: Bundle?) {
            isVoiceListening = false
            processVoiceResults(results)
            // Keep listening if no valid number found
            if (voiceRecognizedNumber == null && isWaitingForInput.value) {
                CoroutineScope(Dispatchers.Main).launch {
                    delay(100)
                    if (isWaitingForInput.value) startVoiceRecognition()
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            processVoiceResults(partialResults)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun processVoiceResults(results: Bundle?) {
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        Log.d(TAG, "Voice heard: $matches")
        for (text in matches) {
            val num = parseSpokenNumber(text)
            if (num != null) {
                Log.d(TAG, "✓ Voice: $num from '$text'")
                voiceRecognizedNumber = num
                return
            }
        }
    }

    private fun startVoiceRecognition() {
        if (speechRecognizer == null || isVoiceListening) return

        speechRecognizer?.setRecognitionListener(voiceListener)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toString())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 10)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        }

        try {
            speechRecognizer?.startListening(intent)
            isVoiceListening = true
        } catch (e: Exception) {
            Log.e(TAG, "Voice start failed: ${e.message}")
            isVoiceListening = false
        }
    }

    private fun stopVoiceRecognition() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
        } catch (_: Exception) {}
        isVoiceListening = false
    }

    private fun parseSpokenNumber(text: String): Int? {
        val normalized = text.lowercase().trim()

        // Reject numbers outside 1-5
        normalized.toIntOrNull()?.let { return if (it in 1..5) it else null }

        val wordMap = mapOf(
            "one" to 1, "won" to 1, "wan" to 1,
            "two" to 2, "to" to 2, "too" to 2,
            "three" to 3, "tree" to 3, "free" to 3,
            "four" to 4, "for" to 4, "fore" to 4,
            "five" to 5, "fife" to 5, "hive" to 5
        )

        for ((word, number) in wordMap) {
            if (normalized.contains(word)) return number
        }
        return null
    }

    // ==================== LIFECYCLE ====================

    override fun onResume() {
        super.onResume()

        // Register accelerometer for shake detection
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            Log.d(TAG, "Accelerometer registered")
        }

        // Start HR monitoring via Health Services
        heartRateService.checkHeartRateSupported { supported ->
            Log.d(TAG, "Health Services HR supported: $supported")

            if (supported) {
                heartRateService.startListening { hr ->
                    // Run on main thread for UI updates
                    CoroutineScope(Dispatchers.Main).launch {
                        onHeartRateReading(hr)
                    }
                }
            } else {
                Log.e(TAG, "❌ Heart rate not supported on this device")
                CoroutineScope(Dispatchers.Main).launch {
                    statusMessage.value = "HR not supported"
                }
            }
        }

        Log.d(TAG, "Sensors started")
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        heartRateService.stopListening()
        stopVoiceRecognition()
        Log.d(TAG, "Sensors stopped")
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
    }
}
