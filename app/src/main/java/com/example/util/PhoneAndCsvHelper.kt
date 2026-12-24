package com.example.util

/**
 * Kenyan phone number normalization, STOP detection, and RFC-4180 CSV parser
 * implementing Bright SMS 2.0 Section 04 & Appendix A.
 */
data class ParsedCsvContact(
    val lineNumber: Int,
    val name: String,
    val phone: String,
    val categories: List<String>,
    val consent: Boolean,
    val consentDate: String,
    val consentSource: String
)

data class CsvRejection(
    val lineNumber: Int,
    val rawLine: String,
    val reason: String
)

data class CsvParseResult(
    val contacts: List<ParsedCsvContact>,
    val rejections: List<CsvRejection>
)

data class ImportSummary(
    val imported: Int,
    val mergedDuplicates: Int,
    val keptOptedOut: Int,
    val rejected: Int,
    val rejections: List<CsvRejection>
)

object PhoneAndCsvHelper {

    const val SAMPLE_CSV_APPENDIX_A =
        "name,phone,category,consent,consent_date,consent_source\n" +
            "Jane Mwangi,0712345678,Regular;VIP,yes,2026-12-01,signed form\n" +
            "Otieno Brian,0112345678,Returning,yes,2026-12-10,SMS reply\n" +
            "Kevin Kiprop,0700123456,New,no,,"

    /**
     * Converts Kenyan numbers to E.164 (+254XXXXXXXXX):
     * - 07XXXXXXXX / 01XXXXXXXX (10 digits)
     * - 2547XXXXXXXX / 2541XXXXXXXX (12 digits)
     * - +2547XXXXXXXX / +2541XXXXXXXX
     * - 9-digit numbers starting with 7 or 1
     * Rejects all other malformed inputs.
     */
    fun normalizeKenyaPhone(raw: String): String? {
        val cleaned = raw.trim()
            .replace(" ", "")
            .replace("-", "")
            .replace("(", "")
            .replace(")", "")
            .replace(".", "")

        if (cleaned.isEmpty()) return null

        val digitsOnly = if (cleaned.startsWith("+")) cleaned.substring(1) else cleaned
        if (!digitsOnly.all { it.isDigit() }) return null

        return when {
            cleaned.startsWith("+254") && digitsOnly.length == 12 &&
                (digitsOnly[3] == '7' || digitsOnly[3] == '1') -> "+$digitsOnly"

            !cleaned.startsWith("+") && digitsOnly.startsWith("254") && digitsOnly.length == 12 &&
                (digitsOnly[3] == '7' || digitsOnly[3] == '1') -> "+$digitsOnly"

            !cleaned.startsWith("+") && digitsOnly.length == 10 &&
                (digitsOnly.startsWith("07") || digitsOnly.startsWith("01")) ->
                "+254${digitsOnly.substring(1)}"

            !cleaned.startsWith("+") && digitsOnly.length == 9 &&
                (digitsOnly.startsWith("7") || digitsOnly.startsWith("1")) ->
                "+254$digitsOnly"

            else -> null
        }
    }

    fun formatPhoneDisplay(e164: String): String {
        val normalized = normalizeKenyaPhone(e164) ?: return e164
        if (normalized.length == 13 && normalized.startsWith("+254")) {
            val part1 = normalized.substring(4, 7)
            val part2 = normalized.substring(7, 10)
            val part3 = normalized.substring(10, 13)
            return "+254 $part1 $part2 $part3"
        }
        return normalized
    }

    /**
     * Matches STOP in any letter case while ignoring whitespace.
     */
    fun isStopKeyword(messageText: String): Boolean {
        val compact = messageText.filterNot { it.isWhitespace() }
        return compact.equals("STOP", ignoreCase = true)
    }

    /**
     * Parses CSV following Appendix A:
     * name,phone,category,consent,consent_date,consent_source
     * Supports semicolon-separated multiple categories, BOM stripping, and quoted fields.
     */
    fun parseContactsCsv(csvContent: String): CsvParseResult {
        val sanitized = csvContent.removePrefix("\uFEFF")
        val rawLines = sanitized.split(Regex("\\r?\\n"))

        var headerMap: Map<String, Int>? = null
        val contacts = mutableListOf<ParsedCsvContact>()
        val rejections = mutableListOf<CsvRejection>()

        rawLines.forEachIndexed { idx, originalLine ->
            val lineNumber = idx + 1
            if (originalLine.isBlank()) return@forEachIndexed

            val fields = parseCsvLine(originalLine)
            if (headerMap == null) {
                val lowerHeaders = fields.map { it.trim().lowercase() }
                if (lowerHeaders.contains("phone")) {
                    headerMap = lowerHeaders.withIndex().associate { (i, name) -> name to i }
                    return@forEachIndexed
                } else {
                    // Assume Appendix A positional order if no header row
                    headerMap = mapOf(
                        "name" to 0,
                        "phone" to 1,
                        "category" to 2,
                        "consent" to 3,
                        "consent_date" to 4,
                        "consent_source" to 5
                    )
                }
            }

            val map = headerMap!!
            fun fieldAt(key: String): String {
                val pos = map[key] ?: return ""
                return fields.getOrNull(pos)?.trim().orEmpty()
            }

            val rawPhone = fieldAt("phone")
            val normalizedPhone = normalizeKenyaPhone(rawPhone)
            if (normalizedPhone == null) {
                rejections.add(
                    CsvRejection(
                        lineNumber = lineNumber,
                        rawLine = originalLine.take(120),
                        reason = if (rawPhone.isBlank()) "Missing phone number" else "Invalid number '$rawPhone'"
                    )
                )
                return@forEachIndexed
            }

            val name = fieldAt("name")
            val categories = fieldAt("category")
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }

            val rawConsent = fieldAt("consent").lowercase()
            val consent = rawConsent == "yes" || rawConsent == "true" || rawConsent == "1"
            val consentDate = if (consent) fieldAt("consent_date") else ""
            val consentSource = if (consent) fieldAt("consent_source") else ""

            contacts.add(
                ParsedCsvContact(
                    lineNumber = lineNumber,
                    name = name,
                    phone = normalizedPhone,
                    categories = categories,
                    consent = consent,
                    consentDate = consentDate,
                    consentSource = consentSource
                )
            )
        }

        return CsvParseResult(contacts = contacts, rejections = rejections)
    }

    fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result.add(current.toString())
        return result
    }
}
