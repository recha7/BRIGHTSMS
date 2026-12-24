package com.example.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Enforces the Bright SMS sending window in East Africa Time (EAT, UTC+03:00).
 */
object TimeWindowHelper {
    val EAT_TIMEZONE: TimeZone = TimeZone.getTimeZone("Africa/Nairobi")

    fun currentDayKeyEat(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = EAT_TIMEZONE
        return sdf.format(Date(nowMillis))
    }

    fun formatDateTimeEat(millis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US)
        sdf.timeZone = EAT_TIMEZONE
        return "${sdf.format(Date(millis))} EAT"
    }

    fun currentHourEat(nowMillis: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance(EAT_TIMEZONE)
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    fun currentMinuteEat(nowMillis: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance(EAT_TIMEZONE)
        cal.timeInMillis = nowMillis
        return cal.get(Calendar.MINUTE)
    }

    fun isWithinSendingWindow(
        startHour: Int,
        endHour: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val hour = currentHourEat(nowMillis)
        val minute = currentMinuteEat(nowMillis)
        val totalMinutes = hour * 60 + minute
        val startMinutes = startHour * 60
        val endMinutes = endHour * 60
        return if (startMinutes <= endMinutes) {
            totalMinutes in startMinutes until endMinutes
        } else {
            totalMinutes >= startMinutes || totalMinutes < endMinutes
        }
    }

    fun formatWindowLabel(startHour: Int, endHour: Int): String {
        return String.format(Locale.US, "%02d:00–%02d:00 EAT", startHour, endHour)
    }

    fun formatClockEat(nowMillis: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("HH:mm", Locale.US)
        sdf.timeZone = EAT_TIMEZONE
        return "${sdf.format(Date(nowMillis))} EAT"
    }
}
