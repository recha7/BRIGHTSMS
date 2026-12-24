package com.example.util

import kotlin.math.ceil

enum class SmsEncoding {
    GSM7,
    UCS2
}

data class SmsPartInfo(
    val encoding: SmsEncoding,
    val charCount: Int,
    val unitCount: Int,
    val parts: Int,
    val singleLimit: Int,
    val multiPartLimit: Int,
    val remainingInCurrentPart: Int
)

object SmsTextHelper {
    const val DEFAULT_OPT_OUT_LINE = "Reply STOP to opt out."

    private val GSM7_BASIC = setOf(
        '@', '£', '$', '¥', 'è', 'é', 'ù', 'ì', 'ò', 'Ç', '\n', 'Ø', 'ø', '\r', 'Å', 'å',
        'Δ', '_', 'Φ', 'Γ', 'Λ', 'Ω', 'Π', 'Ψ', 'Σ', 'Θ', 'Ξ', 'Æ', 'æ', 'ß', 'É', ' ',
        '!', '"', '#', '¤', '%', '&', '\'', '(', ')', '*', '+', ',', '-', '.', '/',
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', ':', ';', '<', '=', '>', '?',
        '¡', 'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M', 'N', 'O',
        'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', 'Ä', 'Ö', 'Ñ', 'Ü', '§',
        '¿', 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o',
        'p', 'q', 'r', 's', 't', 'u', 'v', 'w', 'x', 'y', 'z', 'ä', 'ö', 'ñ', 'ü', 'à'
    )

    private val GSM7_EXTENDED = setOf('^', '{', '}', '\\', '[', '~', ']', '|', '€', '\u000C')

    fun personalizeMessage(
        template: String,
        recipientName: String,
        includeOptOutLine: Boolean,
        optOutLine: String = DEFAULT_OPT_OUT_LINE
    ): String {
        val displayName = recipientName.trim().ifEmpty { "there" }
        var text = template.replace(Regex("\\{name\\}", RegexOption.IGNORE_CASE), displayName).trim()
        if (includeOptOutLine && optOutLine.isNotBlank()) {
            val alreadyContains = text.contains("STOP", ignoreCase = true) &&
                text.contains("opt out", ignoreCase = true)
            if (!alreadyContains) {
                text = if (text.isEmpty()) optOutLine else "$text\n$optOutLine"
            }
        }
        return text
    }

    fun calculateSmsParts(text: String): SmsPartInfo {
        if (text.isEmpty()) {
            return SmsPartInfo(
                encoding = SmsEncoding.GSM7,
                charCount = 0,
                unitCount = 0,
                parts = 0,
                singleLimit = 160,
                multiPartLimit = 153,
                remainingInCurrentPart = 160
            )
        }

        var isGsm7 = true
        var septets = 0
        for (ch in text) {
            when {
                ch in GSM7_BASIC -> septets += 1
                ch in GSM7_EXTENDED -> septets += 2
                else -> {
                    isGsm7 = false
                    break
                }
            }
        }

        return if (isGsm7) {
            val singleLimit = 160
            val multiLimit = 153
            val parts = if (septets <= singleLimit) 1 else ceil(septets.toDouble() / multiLimit).toInt()
            val maxCapacity = if (parts == 1) singleLimit else parts * multiLimit
            SmsPartInfo(
                encoding = SmsEncoding.GSM7,
                charCount = text.length,
                unitCount = septets,
                parts = parts,
                singleLimit = singleLimit,
                multiPartLimit = multiLimit,
                remainingInCurrentPart = (maxCapacity - septets).coerceAtLeast(0)
            )
        } else {
            val singleLimit = 70
            val multiLimit = 67
            val utf16Units = text.length
            val parts = if (utf16Units <= singleLimit) 1 else ceil(utf16Units.toDouble() / multiLimit).toInt()
            val maxCapacity = if (parts == 1) singleLimit else parts * multiLimit
            SmsPartInfo(
                encoding = SmsEncoding.UCS2,
                charCount = text.length,
                unitCount = utf16Units,
                parts = parts,
                singleLimit = singleLimit,
                multiPartLimit = multiLimit,
                remainingInCurrentPart = (maxCapacity - utf16Units).coerceAtLeast(0)
            )
        }
    }

    fun <T> splitIntoBatches(items: List<T>, batchSize: Int): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        val safeSize = batchSize.coerceAtLeast(1)
        return items.chunked(safeSize)
    }
}
