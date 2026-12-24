package com.example.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.example.data.BrightSmsDbHelper

class SmsResultReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SENT = "com.example.action.SMS_PART_SENT"
        const val ACTION_DELIVERED = "com.example.action.SMS_PART_DELIVERED"
        const val EXTRA_MESSAGE_ID = "extra_message_id"
        const val EXTRA_PART_INDEX = "extra_part_index"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)
        if (messageId <= 0L) return
        val db = BrightSmsDbHelper.getInstance(context)

        when (intent.action) {
            ACTION_SENT -> {
                if (resultCode == Activity.RESULT_OK) {
                    db.recordPartSentResult(messageId, true, "")
                } else {
                    val reason = when (resultCode) {
                        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Carrier generic failure"
                        SmsManager.RESULT_ERROR_NO_SERVICE -> "No mobile service"
                        SmsManager.RESULT_ERROR_NULL_PDU -> "Null PDU"
                        SmsManager.RESULT_ERROR_RADIO_OFF -> "Radio off / airplane mode"
                        else -> "Send error code $resultCode"
                    }
                    db.recordPartSentResult(messageId, false, reason)
                }
            }
            ACTION_DELIVERED -> {
                db.recordPartDeliveredResult(messageId, resultCode == Activity.RESULT_OK)
            }
        }
    }
}
