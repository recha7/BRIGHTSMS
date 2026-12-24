package com.example.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.data.BrightSmsDbHelper
import com.example.util.NotificationHelper
import com.example.util.PhoneAndCsvHelper

/**
 * Automatic incoming SMS reply detector (API 19+).
 * Normalizes sender number, logs every reply, and permanently opts out any STOP reply.
 */
class StopSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val db = BrightSmsDbHelper.getInstance(context)
        try {
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (msgs.isNullOrEmpty()) return
            val grouped = linkedMapOf<String, StringBuilder>()
            msgs.forEach { sms ->
                val sender = sms.originatingAddress.orEmpty()
                val body = sms.messageBody.orEmpty()
                grouped.getOrPut(sender) { StringBuilder() }.append(body)
            }
            grouped.forEach { (sender, bodyBuilder) ->
                val fullBody = bodyBuilder.toString().trim()
                val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(sender) ?: sender
                val isStop = PhoneAndCsvHelper.isStopKeyword(fullBody)
                db.logReply(normalized, fullBody, isStop)
                if (isStop) {
                    db.addPermanentOptOut(normalized, "Auto STOP SMS reply")
                    NotificationHelper.notifyAlert(
                        context,
                        NotificationHelper.CHANNEL_REPLIES,
                        NotificationHelper.NOTIF_REPLY_ID,
                        "STOP Opt-Out Recorded",
                        "$normalized was permanently opted out."
                    )
                }
            }
        } catch (_: Exception) {
            // Never crash receiver on malformed PDU
        }
    }
}
