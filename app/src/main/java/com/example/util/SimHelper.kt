package com.example.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat

data class SimOption(
    val subscriptionId: Int,
    val label: String
)

/**
 * Dual-SIM selector and SmsManager factory supporting Android 4.4.4 (API 19) through latest Android.
 */
object SimHelper {

    fun getAvailableSims(context: Context): List<SimOption> {
        val defaultOption = listOf(SimOption(-1, "System Default SIM"))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            return defaultOption
        }
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return defaultOption

        return try {
            @SuppressLint("MissingPermission")
            val list = SubscriptionManager.from(context).activeSubscriptionInfoList.orEmpty()
            if (list.isEmpty()) defaultOption
            else defaultOption + list.map { info ->
                val carrier = info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: "Carrier"
                val slot = info.simSlotIndex + 1
                SimOption(info.subscriptionId, "SIM $slot · $carrier")
            }
        } catch (_: Exception) {
            defaultOption
        }
    }

    @Suppress("DEPRECATION")
    fun getSmsManager(context: Context, subscriptionId: Int): SmsManager {
        return try {
            when {
                subscriptionId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    val base = context.getSystemService(SmsManager::class.java)
                    base?.createForSubscriptionId(subscriptionId) ?: SmsManager.getDefault()
                }
                subscriptionId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 -> {
                    SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
                }
                else -> SmsManager.getDefault()
            }
        } catch (_: Exception) {
            SmsManager.getDefault()
        }
    }
}
