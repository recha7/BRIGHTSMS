package com.example.sms

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.util.TimeWindowHelper

object CampaignScheduler {
    const val ACTION_RUN_SCHEDULED = "com.example.action.RUN_SCHEDULED_CAMPAIGN"
    const val EXTRA_CAMPAIGN_ID = "extra_campaign_id"

    fun scheduleCampaign(context: Context, campaignId: Long, triggerAtMillis: Long): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val intent = Intent(context, BootAndAlarmReceiver::class.java).apply {
            action = ACTION_RUN_SCHEDULED
            putExtra(EXTRA_CAMPAIGN_ID, campaignId)
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getBroadcast(context, campaignId.toInt(), intent, piFlags)

        return try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (am.canScheduleExactAlarms()) {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                    } else {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                }
                else -> {
                    am.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                }
            }
            BrightSmsDbHelper.getInstance(context).logAuditEvent(
                AuditType.AUTOMATION,
                "Scheduled alarm set",
                "Campaign #$campaignId at ${TimeWindowHelper.formatDateTimeEat(triggerAtMillis)}"
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    fun cancelSchedule(context: Context, campaignId: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, BootAndAlarmReceiver::class.java).apply {
            action = ACTION_RUN_SCHEDULED
            putExtra(EXTRA_CAMPAIGN_ID, campaignId)
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        } else PendingIntent.FLAG_NO_CREATE
        val pi = PendingIntent.getBroadcast(context, campaignId.toInt(), intent, piFlags) ?: return
        am.cancel(pi)
    }
}
