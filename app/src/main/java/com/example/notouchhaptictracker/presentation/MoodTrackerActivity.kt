package com.example.notouchhaptictracker.presentation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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

/**
 * MoodTrackerActivity - Main entry point for the mood/stress tracking watch app
 *
 * Flow:
 * 1. User taps MOOD or STRESS button
 * 2. Distinctive haptic pattern plays for that query type
 * 3. Numbers 1-5 are vibrated sequentially
 * 4. User shakes OR speaks to select their rating
 * 5. Response is confirmed and saved
 */
class MoodTrackerActivity : ComponentActivity() {

    private lateinit var hapticManager: HapticManager
    private lateinit var shakeDetector: ShakeDetector
    private lateinit var voiceInput: VoiceInputManager

    // UI State
    private val currentQuery = mutableStateOf(QueryType.NONE)
    private val currentNumber = mutableStateOf(0)
    private val isWaiting = mutableStateOf(false)
    private val statusText = mutableStateOf("Tap to start")
    private val lastResponse = mutableStateOf<Pair<QueryType, Int>?>(null)

    // Input handling
    private var inputJob: Job? = null
    private var inputReceived = mutableStateOf(false)

    enum class QueryType { NONE, MOOD, STRESS }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.all { it.value }
        if (allGranted) {
            initializeComponents()
        } else {
            statusText.value = "Permissions needed"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize managers
        hapticManager = HapticManager(this)
        shakeDetector = ShakeDetector(this)
        voiceInput = VoiceInputManager(this)

        // Check permissions
        checkPermissions()

        setContent {
            WatchUI()
        }
    }

    private fun checkPermissions() {
        val required = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.BODY_SENSORS
        )

        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            initializeComponents()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun initializeComponents() {
        // Set up shake detection
        shakeDetector.setOnShakeListener(object : ShakeDetector.OnShakeListener {
            override fun onShake() {
                if (isWaiting.value) {
                    inputReceived.value = true
                }
            }
        })

        // Initialize voice recognition
        voiceInput.initialize()

        statusText.value = "Ready! Tap M or S"
    }

    @Composable
    fun WatchUI() {
        val query by currentQuery
        val number by currentNumber
        val waiting by isWaiting
        val status by statusText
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
                    modifier = Modifier.padding(8.dp)
                ) {
                    // Query type indicator
                    QueryIndicator(query)

                    Spacer(modifier = Modifier.height(6.dp))

                    // Current number
                    if (waiting && number > 0) {
                        NumberDisplay(number)
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Status
                    Text(
                        text = status,
                        fontSize = 12.sp,
                        color = Color.Gray,
                        textAlign = TextAlign.Center
                    )

                    // Last response
                    response?.let { (type, rating) ->
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Last ${type.name}: $rating/5",
                            fontSize = 11.sp,
                            color = Color.Cyan
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Control buttons
                    if (!waiting) {
                        ControlButtons()
                    } else {
                        // Show input hint during selection
                        Text(
                            text = "🤚 Shake or 🗣 Speak",
                            fontSize = 11.sp,
                            color = Color.Yellow
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun QueryIndicator(query: QueryType) {
        val (text, color) = when (query) {
            QueryType.MOOD -> "😊 MOOD" to Color(0xFF4CAF50)
            QueryType.STRESS -> "😰 STRESS" to Color(0xFFFF5722)
            QueryType.NONE -> "Ready" to Color.White
        }

        Text(
            text = text,
            fontSize = 16.sp,
            color = color,
            textAlign = TextAlign.Center
        )
    }

    @Composable
    fun NumberDisplay(number: Int) {
        Text(
            text = "Rate: $number",
            fontSize = 22.sp,
            color = Color.Yellow,
            textAlign = TextAlign.Center
        )
    }

    @Composable
    fun ControlButtons() {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Mood button
            Button(
                onClick = { startQuery(QueryType.MOOD) },
                modifier = Modifier.size(56.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFF4CAF50)
                )
            ) {
                Text("M", fontSize = 18.sp, color = Color.White)
            }

            // Stress button
            Button(
                onClick = { startQuery(QueryType.STRESS) },
                modifier = Modifier.size(56.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFFF5722)
                )
            ) {
                Text("S", fontSize = 18.sp, color = Color.White)
            }
        }
    }

    // ==================== QUERY FLOW ====================

    private fun startQuery(type: QueryType) {
        // Cancel any existing query
        inputJob?.cancel()

        inputJob = CoroutineScope(Dispatchers.Main).launch {
            currentQuery.value = type
            statusText.value = "Asking about ${type.name.lowercase()}..."

            // Play the distinctive haptic pattern
            when (type) {
                QueryType.MOOD -> hapticManager.vibrateMoodQuery()
                QueryType.STRESS -> hapticManager.vibrateStressQuery()
                QueryType.NONE -> return@launch
            }

            // Wait for haptic to complete
            delay(if (type == QueryType.MOOD) 800 else 1000)

            // Start number selection
            runNumberSelection(type)
        }
    }

    private suspend fun runNumberSelection(type: QueryType) {
        isWaiting.value = true
        shakeDetector.start()

        for (num in 1..5) {
            currentNumber.value = num
            statusText.value = "Shake or say '$num'"
            inputReceived.value = false

            // Vibrate the number
            hapticManager.vibrateNumber(num)

            // Start voice recognition for this number
            voiceInput.startListening(
                targetNumber = num,
                onRecognized = { inputReceived.value = true }
            )

            // Wait for input or timeout
            val selected = waitForInput(timeoutMs = 2500)
            voiceInput.stopListening()

            if (selected) {
                handleSelection(type, num)
                return
            }

            // Brief pause before next number
            delay(300)
        }

        // No selection made
        finishQuery(success = false)
    }

    private suspend fun waitForInput(timeoutMs: Long): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            if (inputReceived.value) return true
            delay(50)
        }
        return false
    }

    private fun handleSelection(type: QueryType, rating: Int) {
        hapticManager.vibrateConfirmation()
        lastResponse.value = type to rating
        statusText.value = "${type.name}: $rating/5 ✓"

        Log.i("MoodTracker", "Recorded: $type = $rating")

        // Save the response
        saveResponse(type, rating)

        // Reset after delay
        CoroutineScope(Dispatchers.Main).launch {
            delay(2000)
            finishQuery(success = true)
        }
    }

    private fun finishQuery(success: Boolean) {
        shakeDetector.stop()
        isWaiting.value = false
        currentQuery.value = QueryType.NONE
        currentNumber.value = 0

        if (!success) {
            hapticManager.vibrateError()
            statusText.value = "No selection - try again"
        } else {
            statusText.value = "Tap to start"
        }
    }

    private fun saveResponse(type: QueryType, rating: Int) {
        // TODO: Implement persistence
        // Options:
        // 1. SharedPreferences for simple storage
        // 2. Room database for structured data
        // 3. DataStore for modern preferences
        // 4. Health Connect API for health data integration

        val timestamp = System.currentTimeMillis()
        Log.d("MoodTracker", "Save: $type=$rating at $timestamp")
    }

    // ==================== LIFECYCLE ====================

    override fun onResume() {
        super.onResume()
        if (isWaiting.value) {
            shakeDetector.start()
        }
    }

    override fun onPause() {
        super.onPause()
        shakeDetector.stop()
        voiceInput.stopListening()
    }

    override fun onDestroy() {
        super.onDestroy()
        inputJob?.cancel()
        voiceInput.destroy()
    }
}
