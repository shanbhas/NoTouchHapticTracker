package com.example.notouchhaptictracker.presentation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.util.Calendar

/**
 * PromptAlarmReceiver - Receives scheduled alarms and triggers mood/stress prompts
 *
 * Usage:
 * - Schedule alarms using the companion object methods
 * - The receiver will start MoodPromptService to handle the prompt
 */
class PromptAlarmReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "PromptAlarmReceiver"

        const val ACTION_PROMPT_MOOD = "com.example.notouchhaptictracker.PROMPT_MOOD"
        const val ACTION_PROMPT_STRESS = "com.example.notouchhaptictracker.PROMPT_STRESS"

        private const val REQUEST_CODE_MOOD = 1001
        private const val REQUEST_CODE_STRESS = 1002

        /**
         * Schedule a one-time mood prompt
         * @param context Application context
         * @param triggerAtMillis Time to trigger the prompt (System.currentTimeMillis() based)
         */
        fun scheduleMoodPrompt(context: Context, triggerAtMillis: Long) {
            schedulePrompt(context, ACTION_PROMPT_MOOD, REQUEST_CODE_MOOD, triggerAtMillis)
        }

        /**
         * Schedule a one-time stress prompt
         * @param context Application context
         * @param triggerAtMillis Time to trigger the prompt
         */
        fun scheduleStressPrompt(context: Context, triggerAtMillis: Long) {
            schedulePrompt(context, ACTION_PROMPT_STRESS, REQUEST_CODE_STRESS, triggerAtMillis)
        }

        /**
         * Schedule a repeating mood prompt at a specific time each day
         * @param context Application context
         * @param hourOfDay Hour (0-23)
         * @param minute Minute (0-59)
         */
        fun scheduleDailyMoodPrompt(context: Context, hourOfDay: Int, minute: Int) {
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hourOfDay)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)

                // If the time has passed today, schedule for tomorrow
                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            scheduleRepeatingPrompt(
                context,
                ACTION_PROMPT_MOOD,
                REQUEST_CODE_MOOD,
                calendar.timeInMillis,
                AlarmManager.INTERVAL_DAY
            )
        }

        /**
         * Schedule a repeating stress prompt at a specific time each day
         */
        fun scheduleDailyStressPrompt(context: Context, hourOfDay: Int, minute: Int) {
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hourOfDay)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)

                if (timeInMillis <= System.currentTimeMillis()) {
                    add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            scheduleRepeatingPrompt(
                context,
                ACTION_PROMPT_STRESS,
                REQUEST_CODE_STRESS,
                calendar.timeInMillis,
                AlarmManager.INTERVAL_DAY
            )
        }

        /**
         * Cancel all scheduled mood prompts
         */
        fun cancelMoodPrompts(context: Context) {
            cancelPrompt(context, ACTION_PROMPT_MOOD, REQUEST_CODE_MOOD)
        }

        /**
         * Cancel all scheduled stress prompts
         */
        fun cancelStressPrompts(context: Context) {
            cancelPrompt(context, ACTION_PROMPT_STRESS, REQUEST_CODE_STRESS)
        }

        /**
         * Cancel all scheduled prompts
         */
        fun cancelAllPrompts(context: Context) {
            cancelMoodPrompts(context)
            cancelStressPrompts(context)
        }

        private fun schedulePrompt(
            context: Context,
            action: String,
            requestCode: Int,
            triggerAtMillis: Long
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = createIntent(context, action)
            val pendingIntent = createPendingIntent(context, intent, requestCode)

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP,
                            triggerAtMillis,
                            pendingIntent
                        )
                    } else {
                        // Fall back to inexact alarm
                        alarmManager.setAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP,
                            triggerAtMillis,
                            pendingIntent
                        )
                    }
                } else {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent
                    )
                }
                Log.d(TAG, "Scheduled $action at $triggerAtMillis")
            } catch (e: SecurityException) {
                Log.e(TAG, "Cannot schedule exact alarm, falling back to inexact", e)
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        }

        private fun scheduleRepeatingPrompt(
            context: Context,
            action: String,
            requestCode: Int,
            triggerAtMillis: Long,
            intervalMillis: Long
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = createIntent(context, action)
            val pendingIntent = createPendingIntent(context, intent, requestCode)

            alarmManager.setRepeating(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                intervalMillis,
                pendingIntent
            )
            Log.d(TAG, "Scheduled repeating $action starting at $triggerAtMillis")
        }

        private fun cancelPrompt(context: Context, action: String, requestCode: Int) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = createIntent(context, action)
            val pendingIntent = createPendingIntent(context, intent, requestCode)

            alarmManager.cancel(pendingIntent)
            Log.d(TAG, "Cancelled $action prompts")
        }

        private fun createIntent(context: Context, action: String): Intent {
            return Intent(context, PromptAlarmReceiver::class.java).apply {
                this.action = action
            }
        }

        private fun createPendingIntent(
            context: Context,
            intent: Intent,
            requestCode: Int
        ): PendingIntent {
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) {
            Log.e(TAG, "Received null context or intent")
            return
        }

        Log.d(TAG, "Received alarm: ${intent.action}")

        val serviceIntent = Intent(context, MoodPromptService::class.java).apply {
            action = intent.action
        }

        try {
            context.startService(serviceIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start service", e)
            // On newer Android versions, may need to use foreground service
            // For Wear OS, the service should work in most cases
        }
    }
}