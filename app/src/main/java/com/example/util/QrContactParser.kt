package com.example.util

data class ParsedQrContact(
    val name: String,
    val phone: String,
    val notes: String = ""
)

/**
 * Parses QR scan payloads containing either:
 * - vCard (BEGIN:VCARD ... FN: / N: / TEL: / ORG: / NOTE:)
 * - tel: or smsto: URI
 * - plain Kenyan phone number (07…, 01…, 254…, +254…, or 9 digits)
 */
object QrContactParser {
    fun parse(raw: String): ParsedQrContact? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        if (text.contains("BEGIN:VCARD", ignoreCase = true)) {
            var fn = ""
            var nFallback = ""
            var phoneRaw = ""
            var org = ""
            var note = ""

            text.split(Regex("\\r?\\n")).forEach { line ->
                val trimmed = line.trim()
                val colon = trimmed.indexOf(':')
                if (colon <= 0) return@forEach
                val key = trimmed.substring(0, colon).uppercase()
                val value = trimmed.substring(colon + 1).trim()
                when {
                    key == "FN" || key.startsWith("FN;") -> fn = value
                    key == "N" || key.startsWith("N;") -> {
                        val parts = value.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                        if (parts.size >= 2) nFallback = "${parts[1]} ${parts[0]}".trim()
                        else if (parts.isNotEmpty()) nFallback = parts[0]
                    }
                    (key == "TEL" || key.startsWith("TEL;")) && phoneRaw.isEmpty() -> {
                        phoneRaw = value
                    }
                    key == "ORG" || key.startsWith("ORG;") -> org = value
                    key == "NOTE" || key.startsWith("NOTE;") -> note = value
                }
            }

            val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(phoneRaw) ?: return null
            val notes = listOf(org, note).filter { it.isNotBlank() }.joinToString(" · ")
            return ParsedQrContact(
                name = fn.ifBlank { nFallback },
                phone = normalized,
                notes = notes.ifBlank { "Imported via QR vCard" }
            )
        }

        // URI forms: tel:+2547..., smsto:+2547...
        val candidate = when {
            text.startsWith("tel:", ignoreCase = true) -> text.substring(4)
            text.startsWith("smsto:", ignoreCase = true) -> text.substring(6).substringBefore("?")
            text.startsWith("sms:", ignoreCase = true) -> text.substring(4).substringBefore("?")
            else -> text
        }
        val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(candidate) ?: return null
        return ParsedQrContact(name = "", phone = normalized, notes = "Imported via QR scan")
    }
}
