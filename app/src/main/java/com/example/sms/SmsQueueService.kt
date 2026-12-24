package com.example.sms

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.CampaignStatus
import com.example.data.MessageStatus
import com.example.data.SendMode
import com.example.util.NotificationHelper
import com.example.util.SimHelper
import com.example.util.TimeWindowHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Automatic background SIM SMS queue service supporting Android 4.4.4 (API 19) to latest.
 * Respects Master Automation switch, optional quiet hours, daily SMS-part cap (midnight reset),
 * consent, permanent opt-out suppression, and per-part Sent/Delivery PendingIntents.
 */
class SmsQueueService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var workerJob: Job? = null

    companion object {
        const val ACTION_START = "com.example.action.QUEUE_START"
        const val ACTION_STOP = "com.example.action.QUEUE_STOP"
        const val EXTRA_CAMPAIGN_ID = "extra_campaign_id"

        fun start(context: Context, campaignId: Long) {
            val intent = Intent(context, SmsQueueService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CAMPAIGN_ID, campaignId)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // Safe fallback if system restricts background FGS launch
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SmsQueueService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            workerJob?.cancel()
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }

        val campaignId = intent?.getLongExtra(EXTRA_CAMPAIGN_ID, -1L) ?: -1L
        val notif = NotificationHelper.buildQueueNotification(this, "Bright SMS Queue", "Preparing campaign…")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NotificationHelper.NOTIF_QUEUE_ID,
                    notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NotificationHelper.NOTIF_QUEUE_ID, notif)
            }
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }

        workerJob?.cancel()
        workerJob = serviceScope.launch {
            runQueueLoop(campaignId)
        }
        return START_NOT_STICKY
    }

    private suspend fun runQueueLoop(requestedCampaignId: Long) {
        val db = BrightSmsDbHelper.getInstance(this)
        val prefs = AppSettingsStore.getInstance(this)

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BrightSms::QueueLock")
        try {
            wakeLock?.acquire(10 * 60 * 1000L)
            while (true) {
                val settings = prefs.getSettings()
                if (!settings.automationEnabled) {
                    db.pauseAllActiveCampaigns()
                    db.logAuditEvent(AuditType.AUTOMATION, "Automation OFF — queue paused", "Stopped immediately")
                    break
                }

                if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                    db.pauseAllActiveCampaigns()
                    db.logAuditEvent(AuditType.FAILURE, "SEND_SMS permission missing", "Queue paused safely")
                    NotificationHelper.notifyAlert(this, NotificationHelper.CHANNEL_QUEUE, 2005, "Bright SMS Paused", "SEND_SMS permission is required for Automatic mode.")
                    break
                }

                val campaign = if (requestedCampaignId > 0) db.getCampaignById(requestedCampaignId) else db.getActiveOrPausedCampaign()
                if (campaign == null || campaign.status != CampaignStatus.ACTIVE || campaign.mode != SendMode.AUTO) {
                    break
                }

                // Optional quiet hours (OFF by default)
                if (settings.quietHoursEnabled && TimeWindowHelper.isWithinSendingWindow(settings.quietStartHour, settings.quietEndHour)) {
                    db.updateCampaignStatus(campaign.id, CampaignStatus.PAUSED)
                    db.logAuditEvent(AuditType.AUTOMATION, "Quiet hours active", "Queue paused (${settings.quietStartHour}:00–${settings.quietEndHour}:00 EAT)")
                    NotificationHelper.notifyAlert(this, NotificationHelper.CHANNEL_QUEUE, 2006, "Bright SMS Quiet Hours", "Queue paused during configured quiet hours.")
                    break
                }

                val next = db.getNextQueuedMessage(campaign.id) ?: run {
                    db.updateCampaignStatus(campaign.id, CampaignStatus.COMPLETED)
                    NotificationHelper.notifyAlert(this, NotificationHelper.CHANNEL_QUEUE, 2007, "Campaign Complete", "${campaign.name} finished processing.")
                    break
                }

                // Daily cap resets automatically when EAT date rolls past midnight
                val todayKey = TimeWindowHelper.currentDayKeyEat()
                val usedToday = db.getPartsUsedOnDay(todayKey)
                if (usedToday + next.parts > settings.dailyCapParts) {
                    db.updateCampaignStatus(campaign.id, CampaignStatus.PAUSED)
                    db.logAuditEvent(AuditType.AUTOMATION, "Daily SMS-part cap reached", "$usedToday / ${settings.dailyCapParts} parts")
                    NotificationHelper.notifyAlert(this, NotificationHelper.CHANNEL_QUEUE, 2008, "Daily Cap Reached", "Paused at $usedToday / ${settings.dailyCapParts} parts. Resets at midnight.")
                    break
                }

                // Final safety re-check: opt-out list & recorded consent
                if (db.isOptedOut(next.phone)) {
                    db.updateMessageStatus(next.id, MessageStatus.SKIPPED_OPT_OUT, "Blocked: permanent opt-out")
                    db.logAuditEvent(AuditType.OPT_OUT, "Skipped opted-out number", next.phone)
                    continue
                }
                val contact = db.getContactByPhone(next.phone)
                if (contact == null || !contact.consent) {
                    db.updateMessageStatus(next.id, MessageStatus.SKIPPED_NO_CONSENT, "Blocked: no recorded consent")
                    db.logAuditEvent(AuditType.OPT_OUT, "Skipped contact without consent", next.phone)
                    continue
                }

                // Mark SENDING before invoking SmsManager (prevents duplicate sends on crash)
                db.updateMessageStatus(next.id, MessageStatus.SENDING, "", todayKey)
                NotificationHelper.notifyAlert(this, NotificationHelper.CHANNEL_QUEUE, NotificationHelper.NOTIF_QUEUE_ID, "Sending ${campaign.name}", "To ${next.recipientName} (${next.phone})")

                val subId = if (campaign.subscriptionId >= 0) campaign.subscriptionId else settings.defaultSubscriptionId
                val dispatchError = sendMultipartSms(next.id, next.phone, next.text, subId)
                if (dispatchError != null) {
                    db.updateMessageStatus(next.id, MessageStatus.FAILED, dispatchError, todayKey)
                    db.logAuditEvent(AuditType.FAILURE, "Dispatch exception", "${next.phone}: $dispatchError")
                }

                // Pace wait (checked every second so Automation OFF responds instantly!)
                val waitSec = settings.paceSeconds.coerceAtLeast(1)
                repeat(waitSec) {
                    if (!prefs.getSettings().automationEnabled) return@runQueueLoop
                    delay(1000L)
                }
            }
        } finally {
            if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
            stopForeground(true)
            stopSelf()
        }
    }

    private fun sendMultipartSms(messageId: Long, phone: String, body: String, subId: Int): String? {
        return try {
            val smsManager = SimHelper.getSmsManager(this, subId)
            val parts = smsManager.divideMessage(body)
            val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else PendingIntent.FLAG_UPDATE_CURRENT

            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val deliveryIntents = ArrayList<PendingIntent>(parts.size)

            parts.indices.forEach { partIndex ->
                val reqCode = ((messageId * 31) + partIndex).toInt()
                val sentIntent = Intent(this, SmsResultReceiver::class.java).apply {
                    action = SmsResultReceiver.ACTION_SENT
                    putExtra(SmsResultReceiver.EXTRA_MESSAGE_ID, messageId)
                    putExtra(SmsResultReceiver.EXTRA_PART_INDEX, partIndex)
                }
                val deliveryIntent = Intent(this, SmsResultReceiver::class.java).apply {
                    action = SmsResultReceiver.ACTION_DELIVERED
                    putExtra(SmsResultReceiver.EXTRA_MESSAGE_ID, messageId)
                    putExtra(SmsResultReceiver.EXTRA_PART_INDEX, partIndex)
                }
                sentIntents.add(PendingIntent.getBroadcast(this, reqCode, sentIntent, piFlags))
                deliveryIntents.add(PendingIntent.getBroadcast(this, reqCode + 100000, deliveryIntent, piFlags))
            }

            if (parts.size == 1) {
                smsManager.sendTextMessage(phone, null, parts[0], sentIntents[0], deliveryIntents[0])
            } else {
                smsManager.sendMultipartTextMessage(phone, null, parts, sentIntents, deliveryIntents)
            }
            null
        } catch (e: Exception) {
            e.message ?: "Failed to hand off SMS to SIM"
        }
    }

    override fun onDestroy() {
        workerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }
}
