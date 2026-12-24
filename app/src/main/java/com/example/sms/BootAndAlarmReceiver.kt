package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.CampaignStatus
import com.example.data.SendMode
import com.example.util.NotificationHelper

class BootAndAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val db = BrightSmsDbHelper.getInstance(context)
        val settings = AppSettingsStore.getInstance(context).getSettings()

        when (intent.action) {
            CampaignScheduler.ACTION_RUN_SCHEDULED -> {
                val campaignId = intent.getLongExtra(CampaignScheduler.EXTRA_CAMPAIGN_ID, -1L)
                val campaign = if (campaignId > 0) db.getCampaignById(campaignId) else null
                if (campaign == null || campaign.status == CampaignStatus.STOPPED || campaign.status == CampaignStatus.COMPLETED) return

                if (campaign.mode == SendMode.AUTO && settings.automationEnabled) {
                    db.updateCampaignStatus(campaign.id, CampaignStatus.ACTIVE)
                    SmsQueueService.start(context, campaign.id)
                } else {
                    db.updateCampaignStatus(campaign.id, CampaignStatus.READY)
                    NotificationHelper.notifyAlert(
                        context,
                        NotificationHelper.CHANNEL_QUEUE,
                        2010,
                        "Scheduled Campaign Ready",
                        "${campaign.name} is ready to run in Bright SMS."
                    )
                }
            }

            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Always mark interrupted SENDING messages UNKNOWN so nothing is ever sent twice
                val (paused, unknown) = db.recoverInterruptedQueue()
                val now = System.currentTimeMillis()
                db.logAuditEvent(
                    AuditType.RECOVERY,
                    "Device boot/update recovery",
                    "Paused=$paused, markedUnknown=$unknown, autoResume=${settings.autoResumeAfterRestart}"
                )

                // Re-arm future scheduled campaigns
                db.getAllCampaigns().filter { it.status == CampaignStatus.SCHEDULED && it.scheduledAt > now }.forEach {
                    CampaignScheduler.scheduleCampaign(context, it.id, it.scheduledAt)
                }

                // Auto-resume ONLY if user enabled both auto-resume AND master Automation ON
                if (settings.autoResumeAfterRestart && settings.automationEnabled) {
                    val candidate = db.getAllCampaigns().firstOrNull {
                        it.status == CampaignStatus.PAUSED && it.mode == SendMode.AUTO && it.autoResume
                    }
                    if (candidate != null) {
                        db.updateCampaignStatus(candidate.id, CampaignStatus.ACTIVE)
                        SmsQueueService.start(context, candidate.id)
                    }
                }
            }
        }
    }
}
