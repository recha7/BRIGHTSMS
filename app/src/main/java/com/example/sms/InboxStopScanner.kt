package com.example.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.example.data.BrightSmsDbHelper
import com.example.util.PhoneAndCsvHelper

data class InboxScanResult(
    val scannedMessages: Int,
    val newOptOutsAdded: Int,
    val alreadyOptedOut: Int
)

object InboxStopScanner {
    fun scanForStopReplies(context: Context): Result<InboxScanResult> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return Result.failure(SecurityException("READ_SMS permission is required to scan your SMS inbox."))
        }
        return runCatching {
            val db = BrightSmsDbHelper.getInstance(context)
            var scanned = 0
            var added = 0
            var existing = 0

            val projection = arrayOf("address", "body", "date")
            context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                projection,
                null,
                null,
                "date DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex("address")
                val bodyIdx = cursor.getColumnIndex("body")
                while (cursor.moveToNext()) {
                    scanned++
                    val addr = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    if (PhoneAndCsvHelper.isStopKeyword(body)) {
                        val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(addr) ?: continue
                        if (db.isOptedOut(normalized)) {
                            existing++
                        } else {
                            db.addPermanentOptOut(normalized, "Old SMS inbox STOP scan")
                            db.logReply(normalized, body, true)
                            added++
                        }
                    }
                }
            }
            InboxScanResult(scanned, added, existing)
        }
    }
}
