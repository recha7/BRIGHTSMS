package com.example

import androidx.multidex.MultiDexApplication
import com.example.data.AppSettingsStore
import com.example.data.BrightSmsDbHelper
import com.example.util.NotificationHelper

class BrightSmsApp : MultiDexApplication() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)

        // Crash-safe startup recovery: mark any interrupted SENDING message UNKNOWN
        // so it is never auto-resent. Only auto-resume QUEUED items if user explicitly enabled it.
        val db = BrightSmsDbHelper.getInstance(this)
        val settings = AppSettingsStore.getInstance(this).getSettings()
        val (paused, unknown) = db.recoverInterruptedQueue()
        if (paused > 0 || unknown > 0) {
            db.logAuditEvent(
                type = "RECOVERY",
                summary = "Startup queue recovery completed",
                details = "Paused campaigns: $paused, interrupted messages marked Unknown: $unknown. Auto-resume enabled: ${settings.autoResumeAfterRestart}"
            )
        }
    }
}
