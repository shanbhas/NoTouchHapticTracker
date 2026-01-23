package com.example.notouchhaptictracker.presentation

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * HapticManager - Manages all haptic feedback patterns for the mood tracker app
 *
 * Patterns:
 * - MOOD: Gentle, ascending pattern (positive connotation)
 * - STRESS: More urgent, alerting pattern
 * - NUMBERS 1-5: Distinct pulse counts
 */
class HapticManager(context: Context) {

    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
        vibratorManager.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    companion object {
        // Timing constants (milliseconds)
        private const val SHORT_PULSE = 80L
        private const val MEDIUM_PULSE = 150L
        private const val LONG_PULSE = 300L
        private const val GAP_SHORT = 80L
        private const val GAP_MEDIUM = 150L
        private const val GAP_LONG = 300L

        // Amplitude constants (0-255)
        private const val AMPLITUDE_LIGHT = 100
        private const val AMPLITUDE_MEDIUM = 180
        private const val AMPLITUDE_STRONG = 255
        private const val AMPLITUDE_OFF = 0
    }

    /**
     * MOOD Query Pattern
     *
     * Description: Two gentle pulses followed by a rising longer pulse
     * Feel: "tap-tap...buzzz" - friendly and inviting
     *
     * Timeline:
     * [tap 80ms] [gap 80ms] [tap 80ms] [gap 150ms] [buzz 300ms]
     */
    fun vibrateMoodQuery() {
        val timings = longArrayOf(
            0,              // Start immediately
            SHORT_PULSE,    // First tap
            GAP_SHORT,      // Short pause
            SHORT_PULSE,    // Second tap
            GAP_MEDIUM,     // Medium pause
            LONG_PULSE      // Rising buzz
        )
        val amplitudes = intArrayOf(
            AMPLITUDE_OFF,
            AMPLITUDE_MEDIUM,
            AMPLITUDE_OFF,
            AMPLITUDE_MEDIUM,
            AMPLITUDE_OFF,
            AMPLITUDE_STRONG
        )

        vibrate(timings, amplitudes)
    }

    /**
     * STRESS Query Pattern
     *
     * Description: Three quick pulses, pause, then two longer alert pulses
     * Feel: "dit-dit-dit...dahh-dahh" - more urgent, attention-grabbing
     *
     * Timeline:
     * [dit 50ms] [gap 50ms] [dit 50ms] [gap 50ms] [dit 50ms] [gap 200ms] [dahh 200ms] [gap 100ms] [dahh 200ms]
     */
    fun vibrateStressQuery() {
        val timings = longArrayOf(
            0,      // Start immediately
            50L,    // Dit 1
            50L,    // Gap
            50L,    // Dit 2
            50L,    // Gap
            50L,    // Dit 3
            200L,   // Longer pause
            200L,   // Dahh 1
            100L,   // Gap
            200L    // Dahh 2
        )
        val amplitudes = intArrayOf(
            AMPLITUDE_OFF,
            AMPLITUDE_STRONG,
            AMPLITUDE_OFF,
            AMPLITUDE_STRONG,
            AMPLITUDE_OFF,
            AMPLITUDE_STRONG,
            AMPLITUDE_OFF,
            AMPLITUDE_MEDIUM,
            AMPLITUDE_OFF,
            AMPLITUDE_MEDIUM
        )

        vibrate(timings, amplitudes)
    }

    /**
     * Number Pattern (1-5)
     *
     * Vibrates N distinct pulses where N = the number being communicated
     * Each pulse is clearly separated so user can count them
     *
     * @param number The number to vibrate (1-5)
     */
    fun vibrateNumber(number: Int) {
        if (number !in 1..5) return

        val timings = mutableListOf<Long>()
        val amplitudes = mutableListOf<Int>()

        // Start delay
        timings.add(0L)
        amplitudes.add(AMPLITUDE_OFF)

        for (i in 1..number) {
            // Pulse ON
            timings.add(MEDIUM_PULSE)
            amplitudes.add(AMPLITUDE_STRONG)

            // Gap between pulses (not after the last one)
            if (i < number) {
                timings.add(GAP_LONG)
                amplitudes.add(AMPLITUDE_OFF)
            }
        }

        vibrate(timings.toLongArray(), amplitudes.toIntArray())
    }

    /**
     * Confirmation vibration - quick acknowledgment that input was received
     */
    fun vibrateConfirmation() {
        val effect = VibrationEffect.createOneShot(100, AMPLITUDE_STRONG)
        vibrator.vibrate(effect)
    }

    /**
     * Error/Cancel vibration - indicates something went wrong or was cancelled
     */
    fun vibrateError() {
        val timings = longArrayOf(0, 100, 100, 100)
        val amplitudes = intArrayOf(0, AMPLITUDE_LIGHT, 0, AMPLITUDE_LIGHT)
        vibrate(timings, amplitudes)
    }

    /**
     * Success vibration - task completed successfully
     */
    fun vibrateSuccess() {
        val timings = longArrayOf(0, 50, 50, 150)
        val amplitudes = intArrayOf(0, AMPLITUDE_MEDIUM, 0, AMPLITUDE_STRONG)
        vibrate(timings, amplitudes)
    }

    /**
     * Preview all patterns (for testing/debugging)
     * Plays mood pattern, stress pattern, then numbers 1-5 with delays
     */
    suspend fun previewAllPatterns() {
        vibrateMoodQuery()
        kotlinx.coroutines.delay(1500)

        vibrateStressQuery()
        kotlinx.coroutines.delay(1500)

        for (i in 1..5) {
            vibrateNumber(i)
            kotlinx.coroutines.delay(1000 + (i * 200L))
        }
    }

    private fun vibrate(timings: LongArray, amplitudes: IntArray) {
        val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
        vibrator.vibrate(effect)
    }

    /**
     * Cancel any ongoing vibration
     */
    fun cancel() {
        vibrator.cancel()
    }

    /**
     * Check if the device has a vibrator
     */
    fun hasVibrator(): Boolean = vibrator.hasVibrator()

    /**
     * Check if the device supports amplitude control
     */
    fun hasAmplitudeControl(): Boolean = vibrator.hasAmplitudeControl()
}
