package com.example.util

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract

data class DevicePhoneContact(
    val name: String,
    val rawPhone: String,
    val normalizedPhone: String
)

object PhoneContactsHelper {

    /**
     * Reads phone contacts after READ_CONTACTS permission is granted.
     * Never writes to or deletes phone contacts.
     */
    fun readAllPhoneContacts(context: Context): List<DevicePhoneContact> {
        val result = linkedMapOf<String, DevicePhoneContact>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} COLLATE NOCASE ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                val raw = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(raw) ?: continue
                if (!result.containsKey(normalized)) {
                    result[normalized] = DevicePhoneContact(
                        name = name,
                        rawPhone = raw,
                        normalizedPhone = normalized
                    )
                }
            }
        }
        return result.values.toList()
    }

    /**
     * Reads a single contact selected through the zero-permission system Contact Picker
     * (ACTION_PICK on ContactsContract.CommonDataKinds.Phone.CONTENT_URI).
     */
    fun readPickedPhoneContact(context: Context, contactUri: Uri): DevicePhoneContact? {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        context.contentResolver.query(contactUri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                val raw = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(raw) ?: return null
                return DevicePhoneContact(name = name, rawPhone = raw, normalizedPhone = normalized)
            }
        }
        return null
    }
}
