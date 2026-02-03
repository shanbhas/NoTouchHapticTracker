package com.example.notouchhaptictracker.presentation

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MoodPromptService : Service() {

    private lateinit var hapticManager: HapticManager
    private var serviceJob: Job? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    companion object {
        private const val TAG = "MoodPromptService"

        const val ACTION_PROMPT_MOOD = "com.example.notouchhaptictracker.PROMPT_MOOD"
        const val ACTION_PROMPT_STRESS = "com.example.notouchhaptictracker.PROMPT_STRESS"
        const val EXTRA_OPEN_APP = "open_app"
    }

    override fun onCreate() {
        super.onCreate()
        hapticManager = HapticManager(this)
        Log.d(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "Service started with action: ${intent?.action}")

        when (intent?.action) {
            ACTION_PROMPT_MOOD -> triggerPrompt(true, intent.getBooleanExtra(EXTRA_OPEN_APP, true))
            ACTION_PROMPT_STRESS -> triggerPrompt(false, intent.getBooleanExtra(EXTRA_OPEN_APP, true))
            else -> {
                Log.w(TAG, "Unknown action: ${intent?.action}")
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun triggerPrompt(isMood: Boolean, openApp: Boolean) {
        serviceJob = serviceScope.launch {
            if (isMood) hapticManager.vibrateMoodQuery() else hapticManager.vibrateStressQuery()
            delay(if (isMood) 1000L else 1200L)

            if (openApp) {
                val launchIntent = Intent(this@MoodPromptService, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("query_type", if (isMood) "MOOD" else "STRESS")
                }
                startActivity(launchIntent)
            }

            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceJob?.cancel()
        serviceScope.cancel()
        Log.d(TAG, "Service destroyed")
    }
}
