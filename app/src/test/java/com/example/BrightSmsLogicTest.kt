package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BatchEntity
import com.example.data.BrightSmsDbHelper
import com.example.data.CampaignEntity
import com.example.data.CampaignStatus
import com.example.data.CategoryEntity
import com.example.data.ConsentRecordEntity
import com.example.data.ContactCategoryCrossRef
import com.example.data.ContactEntity
import com.example.data.ListMemberCrossRef
import com.example.data.MessageEntity
import com.example.data.MessageStatus
import com.example.data.NavIds
import com.example.data.OptOutEntity
import com.example.data.SavedListEntity
import com.example.data.SendMode
import com.example.data.TemplateEntity
import com.example.util.BackupPayload
import com.example.util.PhoneAndCsvHelper
import com.example.util.QrContactParser
import com.example.util.SecurityAndBackupHelper
import com.example.util.SmsEncoding
import com.example.util.SmsTextHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BrightSmsLogicTest {

    @Test
    fun normalizeKenyaPhone_handlesAllValidFormats() {
        assertEquals("+254712345678", PhoneAndCsvHelper.normalizeKenyaPhone("0712345678"))
        assertEquals("+254112345678", PhoneAndCsvHelper.normalizeKenyaPhone("0112 345 678"))
        assertEquals("+254712345678", PhoneAndCsvHelper.normalizeKenyaPhone("254712345678"))
        assertEquals("+254712345678", PhoneAndCsvHelper.normalizeKenyaPhone("+254-712-345-678"))
        assertEquals("+254712345678", PhoneAndCsvHelper.normalizeKenyaPhone("712345678"))
        assertEquals("+254112345678", PhoneAndCsvHelper.normalizeKenyaPhone("112345678"))
    }

    @Test
    fun normalizeKenyaPhone_rejectsMalformedNumbers() {
        assertNull(PhoneAndCsvHelper.normalizeKenyaPhone(""))
        assertNull(PhoneAndCsvHelper.normalizeKenyaPhone("0201234567"))
        assertNull(PhoneAndCsvHelper.normalizeKenyaPhone("07123"))
        assertNull(PhoneAndCsvHelper.normalizeKenyaPhone("abc"))
        assertNull(PhoneAndCsvHelper.normalizeKenyaPhone("512345678"))
    }

    @Test
    fun isStopKeyword_ignoresCaseAndSpaces() {
        assertTrue(PhoneAndCsvHelper.isStopKeyword("STOP"))
        assertTrue(PhoneAndCsvHelper.isStopKeyword("  stop  "))
        assertTrue(PhoneAndCsvHelper.isStopKeyword("S t O p"))
        assertFalse(PhoneAndCsvHelper.isStopKeyword("please stop messaging"))
    }

    @Test
    fun parseContactsCsv_appendixAAndRejections() {
        val csv = PhoneAndCsvHelper.SAMPLE_CSV_APPENDIX_A + "\nBad Row,1234,New,no,,"
        val result = PhoneAndCsvHelper.parseContactsCsv(csv)
        assertEquals(3, result.contacts.size)
        assertEquals(1, result.rejections.size)
        assertEquals(listOf("Regular", "VIP"), result.contacts[0].categories)
        assertTrue(result.contacts[0].consent)
        assertEquals("+254112345678", result.contacts[1].phone)
        assertFalse(result.contacts[2].consent)
    }

    @Test
    fun smsPartsAndPersonalization_gsm7AndUnicode() {
        val blankNameMsg = SmsTextHelper.personalizeMessage("Hi {name}, welcome!", "", true)
        assertTrue(blankNameMsg.startsWith("Hi there, welcome!"))
        assertTrue(blankNameMsg.contains("Reply STOP to opt out."))

        val gsm7Single = SmsTextHelper.calculateSmsParts("A".repeat(160))
        assertEquals(SmsEncoding.GSM7, gsm7Single.encoding)
        assertEquals(1, gsm7Single.parts)

        val gsm7Multi = SmsTextHelper.calculateSmsParts("A".repeat(161))
        assertEquals(2, gsm7Multi.parts)

        // "Hello 😊" is 8 UTF-16 code units (emoji is a 2-unit surrogate pair)
        val unicodeSingle = SmsTextHelper.calculateSmsParts("Hello 😊" + "A".repeat(62))
        assertEquals(SmsEncoding.UCS2, unicodeSingle.encoding)
        assertEquals(1, unicodeSingle.parts)

        val unicodeMulti = SmsTextHelper.calculateSmsParts("Hello 😊" + "A".repeat(63))
        assertEquals(SmsEncoding.UCS2, unicodeMulti.encoding)
        assertEquals(2, unicodeMulti.parts)
    }

    @Test
    fun splitIntoBatches_matchesManualExamples() {
        val hundred = (1..100).toList()
        assertEquals(List(50) { 2 }, SmsTextHelper.splitIntoBatches(hundred, 2).map { it.size })
        assertEquals(listOf(30, 30, 30, 10), SmsTextHelper.splitIntoBatches(hundred, 30).map { it.size })
        assertEquals(listOf(40, 40, 20), SmsTextHelper.splitIntoBatches(hundred, 40).map { it.size })

        val five = (1..5).toList()
        assertEquals(listOf(2, 2, 1), SmsTextHelper.splitIntoBatches(five, 2).map { it.size })
    }

    @Test
    fun qrContactParser_supportsVcardUriAndRawNumber() {
        val vcard = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Recha Otieno
            TEL;TYPE=CELL:0712 345 678
            ORG:Bright Solutions
            END:VCARD
        """.trimIndent()
        val parsedVcard = QrContactParser.parse(vcard)
        assertNotNull(parsedVcard)
        assertEquals("Recha Otieno", parsedVcard!!.name)
        assertEquals("+254712345678", parsedVcard.phone)
        assertTrue(parsedVcard.notes.contains("Bright Solutions"))

        val parsedTel = QrContactParser.parse("tel:+254112345678")
        assertNotNull(parsedTel)
        assertEquals("+254112345678", parsedTel!!.phone)

        val parsedSms = QrContactParser.parse("smsto:0722000111?body=Hi")
        assertNotNull(parsedSms)
        assertEquals("+254722000111", parsedSms!!.phone)

        val parsedRaw = QrContactParser.parse("712345678")
        assertNotNull(parsedRaw)
        assertEquals("+254712345678", parsedRaw!!.phone)

        assertNull(QrContactParser.parse("https://example.com"))
    }

    @Test
    fun encryptedBackup_roundTripAndRecoverySafety() {
        val payload = BackupPayload(
            contacts = listOf(ContactEntity(id = 1, name = "Jane", phone = "+254712345678", consent = true)),
            categories = listOf(CategoryEntity(id = 1, name = "VIP")),
            contactCategories = listOf(ContactCategoryCrossRef(1, 1)),
            lists = listOf(SavedListEntity(id = 1, name = "Offers")),
            listMembers = listOf(ListMemberCrossRef(1, 1)),
            consentRecords = listOf(ConsentRecordEntity(id = 1, contactId = 1, date = "2026-12-01", source = "form", method = "signed")),
            optOuts = listOf(OptOutEntity(phone = "+254700111222", date = "2026-12-10", source = "STOP")),
            templates = listOf(TemplateEntity(id = 1, title = "Offer", messageText = "Hi {name}")),
            campaigns = listOf(
                CampaignEntity(
                    id = 1, name = "Dec", templateTitle = "Offer", listName = "Offers",
                    batchSize = 30, status = CampaignStatus.ACTIVE, mode = SendMode.AUTO,
                    scheduledAt = 0L, subscriptionId = 2, autoResume = true
                )
            ),
            batches = listOf(BatchEntity(id = 1, campaignId = 1, number = 1, size = 1, status = "ACTIVE")),
            messages = listOf(
                MessageEntity(
                    id = 1, campaignId = 1, batchId = 1, contactId = 1, recipientName = "Jane",
                    phone = "+254712345678", text = "Hi Jane", parts = 1, status = MessageStatus.SENDING,
                    subscriptionId = 2, partsSent = 0, partsDelivered = 0
                )
            )
        )

        val encrypted = SecurityAndBackupHelper.encryptBackup(payload, "StrongPass123")
        assertEquals("BSMS11EN", String(encrypted.copyOfRange(0, 8), Charsets.UTF_8))

        val restored = SecurityAndBackupHelper.decryptBackup(encrypted, "StrongPass123")
        assertEquals(1, restored.contacts.size)
        assertEquals(1, restored.optOuts.size)
        assertEquals(SendMode.AUTO, restored.campaigns.first().mode)
        assertTrue(restored.campaigns.first().autoResume)
        assertEquals(2, restored.campaigns.first().subscriptionId)
        // Active campaigns must come back PAUSED and mid-send messages UNKNOWN
        assertEquals(CampaignStatus.PAUSED, restored.campaigns.first().status)
        assertEquals(MessageStatus.UNKNOWN, restored.messages.first().status)

        val wrongPassword = runCatching {
            SecurityAndBackupHelper.decryptBackup(encrypted, "WrongPass999")
        }
        assertTrue(wrongPassword.isFailure)
    }

    @Test
    fun pinHashing_verifiesCorrectPinAndRejectsWrongPin() {
        val salt = SecurityAndBackupHelper.generateSaltBase64()
        val hash = SecurityAndBackupHelper.hashPin("2468", salt)
        assertNotNull(hash)
        assertTrue(hash.startsWith("s256:") || hash.startsWith("s1:"))
        assertTrue(SecurityAndBackupHelper.verifyPin("2468", hash, salt))
        assertFalse(SecurityAndBackupHelper.verifyPin("1357", hash, salt))
    }

    @Test
    fun navLayout_savesRenamesReordersAndKeepsSettingsReachable() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = AppSettingsStore(ctx)
        store.resetNavLayout()

        val custom = NavIds.defaultLayout().map {
            when (it.id) {
                NavIds.SETTINGS -> it.copy(visible = false, label = "Config")
                NavIds.COMPOSE -> it.copy(label = "Send", order = 0, pinned = true)
                else -> it
            }
        }
        store.saveNavLayout(custom)
        val loaded = store.getNavLayout()
        val settings = loaded.first { it.id == NavIds.SETTINGS }
        assertTrue(settings.visible)
        assertEquals("Config", settings.label)
        assertEquals("Send", loaded.first { it.id == NavIds.COMPOSE }.label)

        store.resetNavLayout()
        assertEquals("Settings", store.getNavLayout().first { it.id == NavIds.SETTINGS }.label)
    }

    @Test
    fun sqliteDb_enforcesPermanentOptOutAndRecoverySafetyAndAuditExport() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.deleteDatabase(BrightSmsDbHelper.DATABASE_NAME)
        val db = BrightSmsDbHelper(ctx)

        val cid = db.addOrMergeContact("Alice", "0712345678", listOf("VIP"), "note", true, "2026-12-20", "Form", "Signed").getOrThrow()
        assertTrue(db.getContactById(cid)!!.consent)

        // STOP opt-out persists even if contact is deleted and re-imported via CSV
        db.addPermanentOptOut("0712345678", "STOP reply").getOrThrow()
        db.deleteContact(cid)
        assertTrue(db.isOptedOut("+254712345678"))
        val summary = db.importCsvText("name,phone,category,consent,consent_date,consent_source\nAlice,0712345678,VIP,yes,2026-12-21,CSV")
        assertEquals(1, summary.keptOptedOut)
        assertFalse(db.getContactByPhone("+254712345678")!!.consent)

        // Create campaign, simulate mid-send crash, confirm UNKNOWN recovery
        val bobId = db.addOrMergeContact("Bob", "0722111222", listOf("Regular"), "", true, "2026-12-20", "Form", "Signed").getOrThrow()
        val campId = db.createCampaignFromRecipients(
            name = "Test Camp",
            templateTitle = "Promo",
            listName = "Selected",
            batchSize = 2,
            includeOptOutFooter = true,
            mode = SendMode.AUTO,
            scheduledAt = 0L,
            subscriptionId = -1,
            autoResume = false,
            recipients = listOf(BrightSmsDbHelper.PreviewRecipient(bobId, "Bob", "+254722111222", "Hi Bob", 1, 1))
        ).getOrThrow()
        val next = db.getNextQueuedMessage(campId)!!
        db.updateMessageStatus(next.id, MessageStatus.SENDING)
        val (paused, unknown) = db.recoverInterruptedQueue()
        assertEquals(1, paused)
        assertEquals(1, unknown)
        assertEquals(MessageStatus.UNKNOWN, db.getMessageById(next.id)!!.status)
        assertEquals(CampaignStatus.PAUSED, db.getCampaignById(campId)!!.status)

        db.logAuditEvent(AuditType.REPLY, "Test reply", "+254722111222: Thanks")
        val csv = db.exportAuditCsv()
        assertTrue(csv.contains("timestamp_eat,type,summary,details"))
        assertTrue(csv.contains("Test reply"))
        db.close()
    }
}
