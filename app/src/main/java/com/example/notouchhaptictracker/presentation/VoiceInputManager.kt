package com.example.notouchhaptictracker.presentation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/**
 * VoiceInputManager - Handles speech recognition for number input
 *
 * Recognizes spoken numbers 1-5 in various forms:
 * - Digits: "1", "2", etc.
 * - Words: "one", "two", etc.
 * - Common misrecognitions: "won", "too", "to", "for", etc.
 */
class VoiceInputManager(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false
    private var onNumberRecognized: ((Int) -> Unit)? = null
    private var onError: ((Int) -> Unit)? = null

    companion object {
        private const val TAG = "VoiceInputManager"

        // Number word mappings including common misrecognitions
        private val NUMBER_WORDS = mapOf(
            // One
            "1" to 1, "one" to 1, "won" to 1, "wan" to 1,
            // Two
            "2" to 2, "two" to 2, "to" to 2, "too" to 2, "tu" to 2,
            // Three
            "3" to 3, "three" to 3, "tree" to 3, "free" to 3,
            // Four
            "4" to 4, "four" to 4, "for" to 4, "fore" to 4, "ford" to 4,
            // Five
            "5" to 5, "five" to 5, "fife" to 5, "hive" to 5
        )
    }

    /**
     * Initialize the speech recognizer
     * @return true if speech recognition is available
     */
    fun initialize(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.e(TAG, "Speech recognition not available on this device")
            return false
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(createRecognitionListener())
        }

        Log.d(TAG, "Speech recognizer initialized")
        return true
    }

    /**
     * Start listening for voice input
     * @param targetNumber Optional: if set, only this number will trigger callback
     * @param onRecognized Callback when a valid number (1-5) is recognized
     * @param onErrorCallback Optional error callback
     */
    fun startListening(
        targetNumber: Int? = null,
        onRecognized: (Int) -> Unit,
        onErrorCallback: ((Int) -> Unit)? = null
    ) {
        if (speechRecognizer == null) {
            Log.e(TAG, "Speech recognizer not initialized")
            return
        }

        if (isListening) {
            Log.w(TAG, "Already listening, stopping first")
            stopListening()
        }

        onNumberRecognized = { number ->
            if (targetNumber == null || number == targetNumber) {
                onRecognized(number)
            }
        }
        onError = onErrorCallback

        val intent = createRecognitionIntent()

        try {
            speechRecognizer?.startListening(intent)
            isListening = true
            Log.d(TAG, "Started listening for voice input")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start listening", e)
            onError?.invoke(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /**
     * Stop listening for voice input
     */
    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            isListening = false
            Log.d(TAG, "Stopped listening")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping listener", e)
        }
    }

    /**
     * Release resources
     */
    fun destroy() {
        stopListening()
        speechRecognizer?.destroy()
        speechRecognizer = null
        Log.d(TAG, "Speech recognizer destroyed")
    }

    /**
     * Check if currently listening
     */
    fun isListening(): Boolean = isListening

    private fun createRecognitionIntent(): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

            // Optimize for short utterances (single words/numbers)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
        }
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {

            override fun onReadyForSpeech(params: Bundle?) {
                Log.d(TAG, "Ready for speech")
            }

            override fun onBeginningOfSpeech() {
                Log.d(TAG, "Speech started")
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Volume level changed - could be used for visual feedback
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                // Audio buffer received
            }

            override fun onEndOfSpeech() {
                Log.d(TAG, "Speech ended")
                isListening = false
            }

            override fun onError(error: Int) {
                Log.e(TAG, "Recognition error: ${getErrorText(error)}")
                isListening = false
                onError?.invoke(error)
            }

            override fun onResults(results: Bundle?) {
                Log.d(TAG, "Final results received")
                processResults(results)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                Log.d(TAG, "Partial results received")
                processResults(partialResults)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {
                Log.d(TAG, "Event: $eventType")
            }
        }
    }

    private fun processResults(results: Bundle?) {
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)

        if (matches.isNullOrEmpty()) {
            Log.d(TAG, "No matches found")
            return
        }

        Log.d(TAG, "Recognition results: $matches")

        // Check each result for a number
        for (match in matches) {
            val number = parseNumber(match)
            if (number != null) {
                Log.d(TAG, "Recognized number: $number from '$match'")
                onNumberRecognized?.invoke(number)
                return
            }
        }
    }

    /**
     * Parse spoken text to extract a number 1-5
     * @return The recognized number, or null if not found
     */
    fun parseNumber(text: String): Int? {
        val normalized = text.lowercase().trim()

        // Check for direct number match
        val directNumber = normalized.toIntOrNull()
        if (directNumber != null && directNumber in 1..5) {
            return directNumber
        }

        // Check word mappings
        for ((word, number) in NUMBER_WORDS) {
            if (normalized.contains(word)) {
                return number
            }
        }

        return null
    }

    private fun getErrorText(errorCode: Int): String {
        return when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
            SpeechRecognizer.ERROR_CLIENT -> "Client side error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
            SpeechRecognizer.ERROR_NETWORK -> "Network error"
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
            SpeechRecognizer.ERROR_NO_MATCH -> "No match found"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
            SpeechRecognizer.ERROR_SERVER -> "Server error"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout"
            else -> "Unknown error: $errorCode"
        }
    }
}
