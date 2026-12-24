package com.example.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.util.BackupPayload
import com.example.util.DevicePhoneContact
import com.example.util.ImportSummary
import com.example.util.PhoneAndCsvHelper
import com.example.util.RestoreSummary
import com.example.util.SecurityAndBackupHelper
import com.example.util.SmsTextHelper
import com.example.util.TimeWindowHelper

/**
 * Pure SQLiteOpenHelper database (API 19 through latest Android, zero KSP/Compose dependency).
 * Preserves full compatibility with Release 1.0 bright_sms.db schema (v1 -> v2 migration).
 */
class BrightSmsDbHelper(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        const val DATABASE_NAME = "bright_sms.db"
        const val DATABASE_VERSION = 2

        @Volatile
        private var INSTANCE: BrightSmsDbHelper? = null

        fun getInstance(context: Context): BrightSmsDbHelper {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BrightSmsDbHelper(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createCoreTablesV1(db)
        upgradeV1ToV2(db)
        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            upgradeV1ToV2(db)
        }
    }

    private fun createCoreTablesV1(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS contacts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL DEFAULT '',
                phone TEXT NOT NULL UNIQUE,
                consent INTEGER NOT NULL DEFAULT 0,
                notes TEXT NOT NULL DEFAULT '',
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS categories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS contact_categories (
                contactId INTEGER NOT NULL,
                categoryId INTEGER NOT NULL,
                PRIMARY KEY (contactId, categoryId),
                FOREIGN KEY (contactId) REFERENCES contacts(id) ON DELETE CASCADE,
                FOREIGN KEY (categoryId) REFERENCES categories(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS lists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS list_members (
                listId INTEGER NOT NULL,
                contactId INTEGER NOT NULL,
                PRIMARY KEY (listId, contactId),
                FOREIGN KEY (listId) REFERENCES lists(id) ON DELETE CASCADE,
                FOREIGN KEY (contactId) REFERENCES contacts(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS consent_records (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                contactId INTEGER NOT NULL,
                date TEXT NOT NULL,
                source TEXT NOT NULL,
                method TEXT NOT NULL,
                granted INTEGER NOT NULL DEFAULT 1,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS opt_outs (
                phone TEXT PRIMARY KEY,
                date TEXT NOT NULL,
                source TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS templates (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                messageText TEXT NOT NULL,
                updatedAt INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS campaigns (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                templateTitle TEXT NOT NULL,
                listName TEXT NOT NULL,
                batchSize INTEGER NOT NULL,
                includeOptOutFooter INTEGER NOT NULL DEFAULT 1,
                totalParts INTEGER NOT NULL DEFAULT 0,
                createdAt INTEGER NOT NULL,
                status TEXT NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS batches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                campaignId INTEGER NOT NULL,
                number INTEGER NOT NULL,
                size INTEGER NOT NULL,
                status TEXT NOT NULL,
                FOREIGN KEY (campaignId) REFERENCES campaigns(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                campaignId INTEGER NOT NULL,
                batchId INTEGER NOT NULL,
                contactId INTEGER NOT NULL,
                recipientName TEXT NOT NULL,
                phone TEXT NOT NULL,
                text TEXT NOT NULL,
                parts INTEGER NOT NULL,
                status TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                error TEXT NOT NULL DEFAULT '',
                dayKey TEXT NOT NULL DEFAULT '',
                FOREIGN KEY (campaignId) REFERENCES campaigns(id) ON DELETE CASCADE,
                FOREIGN KEY (batchId) REFERENCES batches(id) ON DELETE CASCADE
            )
        """.trimIndent())
    }

    private fun upgradeV1ToV2(db: SQLiteDatabase) {
        addColumnIfMissing(db, "campaigns", "mode", "TEXT NOT NULL DEFAULT 'AUTO'")
        addColumnIfMissing(db, "campaigns", "scheduledAt", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "campaigns", "subscriptionId", "INTEGER NOT NULL DEFAULT -1")
        addColumnIfMissing(db, "campaigns", "autoResume", "INTEGER NOT NULL DEFAULT 0")

        addColumnIfMissing(db, "messages", "subscriptionId", "INTEGER NOT NULL DEFAULT -1")
        addColumnIfMissing(db, "messages", "partsSent", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "messages", "partsDelivered", "INTEGER NOT NULL DEFAULT 0")

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS audit_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                type TEXT NOT NULL,
                summary TEXT NOT NULL,
                details TEXT NOT NULL DEFAULT '',
                timestamp INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS reply_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                phone TEXT NOT NULL,
                body TEXT NOT NULL,
                isStop INTEGER NOT NULL DEFAULT 0,
                timestamp INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_dayKey ON messages(dayKey)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_messages_status ON messages(status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_audit_timestamp ON audit_events(timestamp)")
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, def: String) {
        var exists = false
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0 && c.getString(nameIdx).equals(column, ignoreCase = true)) {
                    exists = true
                    break
                }
            }
        }
        if (!exists) {
            db.execSQL("ALTER TABLE $table ADD COLUMN $column $def")
        }
    }

    private fun seedDefaults(db: SQLiteDatabase) {
        listOf("Regular", "VIP", "Returning", "New").forEach { cat ->
            val cv = ContentValues().apply { put("name", cat) }
            db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
        val now = System.currentTimeMillis()
        listOf(
            "Monthly Offer" to "Hi {name}, thank you for choosing Bright Solutions! Our new monthly packages are ready. Reply for details.",
            "Friendly Check-In" to "Hi {name}, we hope everything is going smoothly on your end. Reach out anytime if Bright Solutions can help you.",
            "Renewal Reminder" to "Hi {name}, this is a quick reminder from Bright Solutions to review your upcoming service renewal. Reply if you need help."
        ).forEach { (title, body) ->
            val cv = ContentValues().apply {
                put("title", title)
                put("messageText", body)
                put("updatedAt", now)
            }
            db.insert("templates", null, cv)
        }
    }

    // --- Contacts & Categories ---

    fun getAllContactsWithDetails(): List<ContactWithDetails> {
        val db = readableDatabase
        val contacts = getAllContactsInternal(db)
        val catsById = getAllCategoriesInternal(db).associateBy { it.id }
        val contactCats = mutableMapOf<Long, MutableList<CategoryEntity>>()
        db.rawQuery("SELECT contactId, categoryId FROM contact_categories", null).use { c ->
            while (c.moveToNext()) {
                val cid = c.getLong(0)
                val catId = c.getLong(1)
                catsById[catId]?.let { cat ->
                    contactCats.getOrPut(cid) { mutableListOf() }.add(cat)
                }
            }
        }
        val consentMap = mutableMapOf<Long, MutableList<ConsentRecordEntity>>()
        db.rawQuery("SELECT id, contactId, date, source, method, granted, createdAt FROM consent_records ORDER BY createdAt DESC", null).use { c ->
            while (c.moveToNext()) {
                val rec = ConsentRecordEntity(
                    id = c.getLong(0),
                    contactId = c.getLong(1),
                    date = c.getString(2),
                    source = c.getString(3),
                    method = c.getString(4),
                    granted = c.getInt(5) == 1,
                    createdAt = c.getLong(6)
                )
                consentMap.getOrPut(rec.contactId) { mutableListOf() }.add(rec)
            }
        }
        return contacts.map {
            ContactWithDetails(
                contact = it,
                categories = contactCats[it.id].orEmpty().sortedBy { cat -> cat.name.lowercase() },
                consentRecords = consentMap[it.id].orEmpty()
            )
        }
    }

    private fun getAllContactsInternal(db: SQLiteDatabase): List<ContactEntity> {
        val out = mutableListOf<ContactEntity>()
        db.rawQuery("SELECT id, name, phone, consent, notes, createdAt, updatedAt FROM contacts ORDER BY name COLLATE NOCASE ASC, id ASC", null).use { c ->
            while (c.moveToNext()) out.add(c.toContact())
        }
        return out
    }

    fun getContactByPhone(phone: String): ContactEntity? {
        readableDatabase.rawQuery("SELECT id, name, phone, consent, notes, createdAt, updatedAt FROM contacts WHERE phone = ? LIMIT 1", arrayOf(phone)).use { c ->
            return if (c.moveToFirst()) c.toContact() else null
        }
    }

    fun getContactById(id: Long): ContactEntity? {
        readableDatabase.rawQuery("SELECT id, name, phone, consent, notes, createdAt, updatedAt FROM contacts WHERE id = ? LIMIT 1", arrayOf(id.toString())).use { c ->
            return if (c.moveToFirst()) c.toContact() else null
        }
    }

    private fun Cursor.toContact() = ContactEntity(
        id = getLong(0),
        name = getString(1),
        phone = getString(2),
        consent = getInt(3) == 1,
        notes = getString(4),
        createdAt = getLong(5),
        updatedAt = getLong(6)
    )

    fun getAllCategories(): List<CategoryEntity> = getAllCategoriesInternal(readableDatabase)

    private fun getAllCategoriesInternal(db: SQLiteDatabase): List<CategoryEntity> {
        val out = mutableListOf<CategoryEntity>()
        db.rawQuery("SELECT id, name FROM categories ORDER BY name COLLATE NOCASE ASC", null).use { c ->
            while (c.moveToNext()) out.add(CategoryEntity(c.getLong(0), c.getString(1)))
        }
        return out
    }

    fun ensureCategory(db: SQLiteDatabase, rawName: String): Long {
        val clean = rawName.trim()
        db.rawQuery("SELECT id FROM categories WHERE LOWER(name) = LOWER(?) LIMIT 1", arrayOf(clean)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        val cv = ContentValues().apply { put("name", clean) }
        return db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun addCategory(name: String): Result<Unit> {
        val clean = name.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Enter a category name."))
        return runCatching {
            ensureCategory(writableDatabase, clean)
            logAuditEvent(AuditType.EDIT, "Added category", clean)
        }
    }

    fun deleteCategory(categoryId: Long) {
        writableDatabase.delete("categories", "id = ?", arrayOf(categoryId.toString()))
        logAuditEvent(AuditType.EDIT, "Deleted category", "id=$categoryId")
    }

    fun addOrMergeContact(
        rawName: String,
        rawPhone: String,
        categoryNames: List<String>,
        notes: String,
        consent: Boolean,
        consentDate: String,
        consentSource: String,
        consentMethod: String,
        allowOptInOverride: Boolean = false
    ): Result<Long> {
        val phone = PhoneAndCsvHelper.normalizeKenyaPhone(rawPhone)
            ?: return Result.failure(IllegalArgumentException("Invalid Kenyan phone number (use 07…, 01…, 254…, +254…, or 9 digits)."))

        return runCatching {
            val db = writableDatabase
            db.beginTransaction()
            try {
                if (isOptedOutInternal(db, phone) && consent && allowOptInOverride) {
                    db.delete("opt_outs", "phone = ?", arrayOf(phone))
                }
                val optedOut = isOptedOutInternal(db, phone)
                val effectiveConsent = if (optedOut) false else consent
                val now = System.currentTimeMillis()
                val existing = getContactByPhoneInternal(db, phone)

                val contactId = if (existing == null) {
                    val cv = ContentValues().apply {
                        put("name", rawName.trim())
                        put("phone", phone)
                        put("consent", if (effectiveConsent) 1 else 0)
                        put("notes", notes.trim())
                        put("createdAt", now)
                        put("updatedAt", now)
                    }
                    db.insertOrThrow("contacts", null, cv)
                } else {
                    val mergedConsent = if (optedOut) false else (effectiveConsent || existing.consent)
                    val cv = ContentValues().apply {
                        put("name", rawName.trim().ifEmpty { existing.name })
                        put("consent", if (mergedConsent) 1 else 0)
                        put("notes", notes.trim().ifEmpty { existing.notes })
                        put("updatedAt", now)
                    }
                    db.update("contacts", cv, "id = ?", arrayOf(existing.id.toString()))
                    existing.id
                }

                db.delete("contact_categories", "contactId = ?", arrayOf(contactId.toString()))
                categoryNames.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.forEach { cat ->
                    val catId = ensureCategory(db, cat)
                    if (catId > 0) {
                        val ref = ContentValues().apply {
                            put("contactId", contactId)
                            put("categoryId", catId)
                        }
                        db.insertWithOnConflict("contact_categories", null, ref, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }

                if (effectiveConsent) {
                    val rec = ContentValues().apply {
                        put("contactId", contactId)
                        put("date", consentDate.ifBlank { TimeWindowHelper.currentDayKeyEat() })
                        put("source", consentSource.ifBlank { "Manual entry" })
                        put("method", consentMethod.ifBlank { "In-app record" })
                        put("granted", 1)
                        put("createdAt", now)
                    }
                    db.insert("consent_records", null, rec)
                }

                db.setTransactionSuccessful()
                logAuditEvent(AuditType.EDIT, if (existing == null) "Added contact" else "Updated contact", "$rawName ($phone)")
                contactId
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun getContactByPhoneInternal(db: SQLiteDatabase, phone: String): ContactEntity? {
        db.rawQuery("SELECT id, name, phone, consent, notes, createdAt, updatedAt FROM contacts WHERE phone = ? LIMIT 1", arrayOf(phone)).use { c ->
            return if (c.moveToFirst()) c.toContact() else null
        }
    }

    fun updateContactConsent(contactId: Long, granted: Boolean, source: String, method: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val contact = getContactById(contactId) ?: return
            val today = TimeWindowHelper.currentDayKeyEat()
            val now = System.currentTimeMillis()
            if (granted) {
                db.delete("opt_outs", "phone = ?", arrayOf(contact.phone))
                db.update("contacts", ContentValues().apply {
                    put("consent", 1)
                    put("updatedAt", now)
                }, "id = ?", arrayOf(contactId.toString()))
            } else {
                db.insertWithOnConflict("opt_outs", null, ContentValues().apply {
                    put("phone", contact.phone)
                    put("date", today)
                    put("source", source.ifBlank { "Manual opt-out" })
                    put("createdAt", now)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                db.update("contacts", ContentValues().apply {
                    put("consent", 0)
                    put("updatedAt", now)
                }, "id = ?", arrayOf(contactId.toString()))
            }
            db.insert("consent_records", null, ContentValues().apply {
                put("contactId", contactId)
                put("date", today)
                put("source", source.ifBlank { if (granted) "Customer request" else "Manual opt-out" })
                put("method", method.ifBlank { "Manual record" })
                put("granted", if (granted) 1 else 0)
                put("createdAt", now)
            })
            db.setTransactionSuccessful()
            logAuditEvent(
                if (granted) AuditType.EDIT else AuditType.OPT_OUT,
                if (granted) "Consent granted" else "Contact opted out",
                "${contact.phone} · $source"
            )
        } finally {
            db.endTransaction()
        }
    }

    fun deleteContact(contactId: Long) {
        val db = writableDatabase
        val existing = getContactById(contactId)
        db.delete("consent_records", "contactId = ?", arrayOf(contactId.toString()))
        db.delete("contacts", "id = ?", arrayOf(contactId.toString()))
        if (existing != null) {
            logAuditEvent(AuditType.EDIT, "Deleted contact (opt-out preserved)", existing.phone)
        }
    }

    fun handleRemovalRequest(contactId: Long) {
        val db = writableDatabase
        val existing = getContactById(contactId) ?: return
        db.beginTransaction()
        try {
            db.insertWithOnConflict("opt_outs", null, ContentValues().apply {
                put("phone", existing.phone)
                put("date", TimeWindowHelper.currentDayKeyEat())
                put("source", "Data removal request")
                put("createdAt", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.delete("consent_records", "contactId = ?", arrayOf(contactId.toString()))
            db.delete("contacts", "id = ?", arrayOf(contactId.toString()))
            db.setTransactionSuccessful()
            logAuditEvent(AuditType.OPT_OUT, "Data removal request completed", "${existing.phone} kept on opt-out list")
        } finally {
            db.endTransaction()
        }
    }

    // --- Opt-Outs ---

    fun getAllOptOuts(): List<OptOutEntity> {
        val out = mutableListOf<OptOutEntity>()
        readableDatabase.rawQuery("SELECT phone, date, source, createdAt FROM opt_outs ORDER BY createdAt DESC", null).use { c ->
            while (c.moveToNext()) out.add(OptOutEntity(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    fun getOptOutPhones(): Set<String> = getAllOptOuts().map { it.phone }.toSet()

    fun isOptedOut(phone: String): Boolean = isOptedOutInternal(readableDatabase, phone)

    private fun isOptedOutInternal(db: SQLiteDatabase, phone: String): Boolean {
        db.rawQuery("SELECT 1 FROM opt_outs WHERE phone = ? LIMIT 1", arrayOf(phone)).use { c ->
            return c.moveToFirst()
        }
    }

    fun addPermanentOptOut(rawPhone: String, source: String): Result<String> {
        val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(rawPhone)
            ?: return Result.failure(IllegalArgumentException("Invalid Kenyan phone number."))
        return runCatching {
            val db = writableDatabase
            val today = TimeWindowHelper.currentDayKeyEat()
            val now = System.currentTimeMillis()
            db.beginTransaction()
            try {
                db.insertWithOnConflict("opt_outs", null, ContentValues().apply {
                    put("phone", normalized)
                    put("date", today)
                    put("source", source.ifBlank { "STOP reply" })
                    put("createdAt", now)
                }, SQLiteDatabase.CONFLICT_IGNORE)
                val existing = getContactByPhoneInternal(db, normalized)
                if (existing != null) {
                    db.update("contacts", ContentValues().apply {
                        put("consent", 0)
                        put("updatedAt", now)
                    }, "id = ?", arrayOf(existing.id.toString()))
                    db.insert("consent_records", null, ContentValues().apply {
                        put("contactId", existing.id)
                        put("date", today)
                        put("source", source.ifBlank { "STOP reply" })
                        put("method", "Opt-out list")
                        put("granted", 0)
                        put("createdAt", now)
                    })
                }
                db.setTransactionSuccessful()
                logAuditEvent(AuditType.OPT_OUT, "Permanent opt-out added", "$normalized · $source")
                normalized
            } finally {
                db.endTransaction()
            }
        }
    }

    fun reOptInNumber(phone: String, source: String, method: String) {
        val db = writableDatabase
        val today = TimeWindowHelper.currentDayKeyEat()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("opt_outs", "phone = ?", arrayOf(phone))
            val existing = getContactByPhoneInternal(db, phone)
            if (existing != null) {
                db.update("contacts", ContentValues().apply {
                    put("consent", 1)
                    put("updatedAt", now)
                }, "id = ?", arrayOf(existing.id.toString()))
                db.insert("consent_records", null, ContentValues().apply {
                    put("contactId", existing.id)
                    put("date", today)
                    put("source", source.ifBlank { "New opt-in request" })
                    put("method", method.ifBlank { "Recorded request" })
                    put("granted", 1)
                    put("createdAt", now)
                })
            }
            db.setTransactionSuccessful()
            logAuditEvent(AuditType.EDIT, "Re-opted in with new request", "$phone · $source")
        } finally {
            db.endTransaction()
        }
    }

    // --- CSV & Phone Imports ---

    fun importCsvText(csvContent: String): ImportSummary {
        val parsed = PhoneAndCsvHelper.parseContactsCsv(csvContent)
        var imported = 0
        var merged = 0
        var keptOptOut = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            parsed.contacts.forEach { row ->
                val isOptOut = isOptedOutInternal(db, row.phone)
                if (isOptOut) keptOptOut++
                val effectiveConsent = if (isOptOut) false else row.consent
                val existing = getContactByPhoneInternal(db, row.phone)
                val now = System.currentTimeMillis()

                val contactId = if (existing == null) {
                    imported++
                    db.insertOrThrow("contacts", null, ContentValues().apply {
                        put("name", row.name)
                        put("phone", row.phone)
                        put("consent", if (effectiveConsent) 1 else 0)
                        put("notes", "")
                        put("createdAt", now)
                        put("updatedAt", now)
                    })
                } else {
                    merged++
                    val newConsent = if (isOptOut) false else (existing.consent || effectiveConsent)
                    db.update("contacts", ContentValues().apply {
                        put("name", existing.name.ifBlank { row.name })
                        put("consent", if (newConsent) 1 else 0)
                        put("updatedAt", now)
                    }, "id = ?", arrayOf(existing.id.toString()))
                    existing.id
                }

                row.categories.forEach { cat ->
                    val catId = ensureCategory(db, cat)
                    if (catId > 0) {
                        db.insertWithOnConflict("contact_categories", null, ContentValues().apply {
                            put("contactId", contactId)
                            put("categoryId", catId)
                        }, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }

                if (effectiveConsent) {
                    db.insert("consent_records", null, ContentValues().apply {
                        put("contactId", contactId)
                        put("date", row.consentDate.ifBlank { TimeWindowHelper.currentDayKeyEat() })
                        put("source", row.consentSource.ifBlank { "CSV import" })
                        put("method", "CSV import")
                        put("granted", 1)
                        put("createdAt", now)
                    })
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        logAuditEvent(
            AuditType.EDIT,
            "CSV imported",
            "Imported $imported, merged $merged, kept opted out $keptOptOut, rejected ${parsed.rejections.size}"
        )
        return ImportSummary(imported, merged, keptOptOut, parsed.rejections.size, parsed.rejections)
    }

    fun importPhoneContacts(selected: List<DevicePhoneContact>): ImportSummary {
        var imported = 0
        var merged = 0
        var keptOptOut = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            selected.forEach { dc ->
                val isOptOut = isOptedOutInternal(db, dc.normalizedPhone)
                if (isOptOut) keptOptOut++
                val existing = getContactByPhoneInternal(db, dc.normalizedPhone)
                val now = System.currentTimeMillis()
                if (existing == null) {
                    imported++
                    db.insert("contacts", null, ContentValues().apply {
                        put("name", dc.name)
                        put("phone", dc.normalizedPhone)
                        put("consent", 0)
                        put("notes", "Imported from phone/QR (consent required)")
                        put("createdAt", now)
                        put("updatedAt", now)
                    })
                } else {
                    merged++
                    db.update("contacts", ContentValues().apply {
                        put("name", existing.name.ifBlank { dc.name })
                        if (isOptOut) put("consent", 0)
                        put("updatedAt", now)
                    }, "id = ?", arrayOf(existing.id.toString()))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        logAuditEvent(AuditType.EDIT, "Contacts imported", "Imported $imported, merged $merged")
        return ImportSummary(imported, merged, keptOptOut, 0, emptyList())
    }

    // --- Saved Lists ---

    fun getAllListsWithMembers(): List<SavedListWithMembers> {
        val db = readableDatabase
        val lists = mutableListOf<SavedListEntity>()
        db.rawQuery("SELECT id, name, createdAt FROM lists ORDER BY createdAt DESC, name COLLATE NOCASE ASC", null).use { c ->
            while (c.moveToNext()) lists.add(SavedListEntity(c.getLong(0), c.getString(1), c.getLong(2)))
        }
        val contactsById = getAllContactsInternal(db).associateBy { it.id }
        val membersMap = mutableMapOf<Long, MutableList<ContactEntity>>()
        db.rawQuery("SELECT listId, contactId FROM list_members", null).use { c ->
            while (c.moveToNext()) {
                contactsById[c.getLong(1)]?.let { contact ->
                    membersMap.getOrPut(c.getLong(0)) { mutableListOf() }.add(contact)
                }
            }
        }
        return lists.map { SavedListWithMembers(it, membersMap[it.id].orEmpty()) }
    }

    fun createList(name: String, contactIds: Set<Long>): Result<Long> {
        val clean = name.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Enter a list name."))
        return runCatching {
            val db = writableDatabase
            val listId = db.insertOrThrow("lists", null, ContentValues().apply {
                put("name", clean)
                put("createdAt", System.currentTimeMillis())
            })
            contactIds.forEach { cid ->
                db.insertWithOnConflict("list_members", null, ContentValues().apply {
                    put("listId", listId)
                    put("contactId", cid)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            logAuditEvent(AuditType.EDIT, "Created list", "$clean (${contactIds.size} members)")
            listId
        }
    }

    fun renameList(listId: Long, newName: String): Result<Unit> {
        val clean = newName.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Enter a list name."))
        return runCatching {
            writableDatabase.update("lists", ContentValues().apply { put("name", clean) }, "id = ?", arrayOf(listId.toString()))
            logAuditEvent(AuditType.EDIT, "Renamed list", clean)
        }
    }

    fun deleteList(listId: Long) {
        writableDatabase.delete("lists", "id = ?", arrayOf(listId.toString()))
        logAuditEvent(AuditType.EDIT, "Deleted list", "id=$listId")
    }

    fun addContactsToList(listId: Long, contactIds: Set<Long>) {
        val db = writableDatabase
        contactIds.forEach { cid ->
            db.insertWithOnConflict("list_members", null, ContentValues().apply {
                put("listId", listId)
                put("contactId", cid)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun removeContactFromList(listId: Long, contactId: Long) {
        writableDatabase.delete("list_members", "listId = ? AND contactId = ?", arrayOf(listId.toString(), contactId.toString()))
    }

    // --- Templates ---

    fun getAllTemplates(): List<TemplateEntity> {
        val out = mutableListOf<TemplateEntity>()
        readableDatabase.rawQuery("SELECT id, title, messageText, updatedAt FROM templates ORDER BY updatedAt DESC, title COLLATE NOCASE ASC", null).use { c ->
            while (c.moveToNext()) out.add(TemplateEntity(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    fun saveTemplate(id: Long, title: String, messageText: String): Result<Long> {
        val cleanTitle = title.trim()
        val cleanText = messageText.trim()
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("Enter a template title."))
        if (cleanText.isEmpty()) return Result.failure(IllegalArgumentException("Enter template message text."))
        return runCatching {
            val db = writableDatabase
            val cv = ContentValues().apply {
                put("title", cleanTitle)
                put("messageText", cleanText)
                put("updatedAt", System.currentTimeMillis())
            }
            val savedId = if (id > 0) {
                db.update("templates", cv, "id = ?", arrayOf(id.toString()))
                id
            } else {
                db.insertOrThrow("templates", null, cv)
            }
            logAuditEvent(AuditType.EDIT, if (id > 0) "Updated template" else "Created template", cleanTitle)
            savedId
        }
    }

    fun deleteTemplate(id: Long) {
        writableDatabase.delete("templates", "id = ?", arrayOf(id.toString()))
        logAuditEvent(AuditType.EDIT, "Deleted template", "id=$id")
    }

    // --- Campaigns, Batches & Messages ---

    fun getAllCampaigns(): List<CampaignEntity> {
        val out = mutableListOf<CampaignEntity>()
        readableDatabase.rawQuery(
            "SELECT id, name, templateTitle, listName, batchSize, includeOptOutFooter, totalParts, createdAt, status, mode, scheduledAt, subscriptionId, autoResume FROM campaigns ORDER BY createdAt DESC",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(c.toCampaign())
        }
        return out
    }

    fun getCampaignById(id: Long): CampaignEntity? {
        readableDatabase.rawQuery(
            "SELECT id, name, templateTitle, listName, batchSize, includeOptOutFooter, totalParts, createdAt, status, mode, scheduledAt, subscriptionId, autoResume FROM campaigns WHERE id = ? LIMIT 1",
            arrayOf(id.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.toCampaign() else null
        }
    }

    private fun Cursor.toCampaign() = CampaignEntity(
        id = getLong(0),
        name = getString(1),
        templateTitle = getString(2),
        listName = getString(3),
        batchSize = getInt(4),
        includeOptOutFooter = getInt(5) == 1,
        totalParts = getInt(6),
        createdAt = getLong(7),
        status = getString(8),
        mode = getString(9),
        scheduledAt = getLong(10),
        subscriptionId = getInt(11),
        autoResume = getInt(12) == 1
    )

    fun getActiveOrPausedCampaign(): CampaignEntity? {
        val all = getAllCampaigns()
        return all.firstOrNull { it.status == CampaignStatus.ACTIVE }
            ?: all.firstOrNull { it.status == CampaignStatus.SCHEDULED }
            ?: all.firstOrNull { it.status == CampaignStatus.PAUSED || it.status == CampaignStatus.READY }
    }

    fun getAllBatches(): List<BatchEntity> {
        val out = mutableListOf<BatchEntity>()
        readableDatabase.rawQuery("SELECT id, campaignId, number, size, status FROM batches ORDER BY campaignId DESC, number ASC", null).use { c ->
            while (c.moveToNext()) out.add(BatchEntity(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getString(4)))
        }
        return out
    }

    fun getAllMessages(): List<MessageEntity> {
        val out = mutableListOf<MessageEntity>()
        readableDatabase.rawQuery(
            "SELECT id, campaignId, batchId, contactId, recipientName, phone, text, parts, status, timestamp, error, dayKey, subscriptionId, partsSent, partsDelivered FROM messages ORDER BY timestamp DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) out.add(c.toMessage())
        }
        return out
    }

    fun getMessageById(id: Long): MessageEntity? {
        readableDatabase.rawQuery(
            "SELECT id, campaignId, batchId, contactId, recipientName, phone, text, parts, status, timestamp, error, dayKey, subscriptionId, partsSent, partsDelivered FROM messages WHERE id = ? LIMIT 1",
            arrayOf(id.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.toMessage() else null
        }
    }

    fun getNextQueuedMessage(campaignId: Long): MessageEntity? {
        readableDatabase.rawQuery(
            "SELECT id, campaignId, batchId, contactId, recipientName, phone, text, parts, status, timestamp, error, dayKey, subscriptionId, partsSent, partsDelivered FROM messages WHERE campaignId = ? AND status = ? ORDER BY batchId ASC, id ASC LIMIT 1",
            arrayOf(campaignId.toString(), MessageStatus.QUEUED)
        ).use { c ->
            return if (c.moveToFirst()) c.toMessage() else null
        }
    }

    private fun Cursor.toMessage() = MessageEntity(
        id = getLong(0),
        campaignId = getLong(1),
        batchId = getLong(2),
        contactId = getLong(3),
        recipientName = getString(4),
        phone = getString(5),
        text = getString(6),
        parts = getInt(7),
        status = getString(8),
        timestamp = getLong(9),
        error = getString(10),
        dayKey = getString(11),
        subscriptionId = getInt(12),
        partsSent = getInt(13),
        partsDelivered = getInt(14)
    )

    data class PreviewRecipient(
        val contactId: Long,
        val name: String,
        val phone: String,
        val text: String,
        val parts: Int,
        val batchNumber: Int
    )

    fun createCampaignFromRecipients(
        name: String,
        templateTitle: String,
        listName: String,
        batchSize: Int,
        includeOptOutFooter: Boolean,
        mode: String,
        scheduledAt: Long,
        subscriptionId: Int,
        autoResume: Boolean,
        recipients: List<PreviewRecipient>
    ): Result<Long> {
        if (recipients.isEmpty()) return Result.failure(IllegalArgumentException("No eligible recipients remaining."))
        return runCatching {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val status = if (scheduledAt > now) CampaignStatus.SCHEDULED else CampaignStatus.ACTIVE
            db.beginTransaction()
            try {
                if (status == CampaignStatus.ACTIVE) {
                    db.update("campaigns", ContentValues().apply { put("status", CampaignStatus.PAUSED) }, "status = ?", arrayOf(CampaignStatus.ACTIVE))
                }
                val totalParts = recipients.sumOf { it.parts }
                val campaignId = db.insertOrThrow("campaigns", null, ContentValues().apply {
                    put("name", name.ifBlank { templateTitle.ifBlank { "SMS Campaign" } })
                    put("templateTitle", templateTitle.ifBlank { "Custom SMS" })
                    put("listName", listName.ifBlank { "Selected" })
                    put("batchSize", batchSize.coerceAtLeast(1))
                    put("includeOptOutFooter", if (includeOptOutFooter) 1 else 0)
                    put("totalParts", totalParts)
                    put("createdAt", now)
                    put("status", status)
                    put("mode", mode)
                    put("scheduledAt", scheduledAt)
                    put("subscriptionId", subscriptionId)
                    put("autoResume", if (autoResume) 1 else 0)
                })

                val grouped = SmsTextHelper.splitIntoBatches(recipients, batchSize.coerceAtLeast(1))
                grouped.forEachIndexed { idx, batchList ->
                    val batchId = db.insertOrThrow("batches", null, ContentValues().apply {
                        put("campaignId", campaignId)
                        put("number", idx + 1)
                        put("size", batchList.size)
                        put("status", if (idx == 0 && status == CampaignStatus.ACTIVE) BatchStatus.ACTIVE else BatchStatus.PENDING)
                    })
                    batchList.forEach { r ->
                        db.insertOrThrow("messages", null, ContentValues().apply {
                            put("campaignId", campaignId)
                            put("batchId", batchId)
                            put("contactId", r.contactId)
                            put("recipientName", r.name)
                            put("phone", r.phone)
                            put("text", r.text)
                            put("parts", r.parts)
                            put("status", MessageStatus.QUEUED)
                            put("timestamp", now)
                            put("error", "")
                            put("dayKey", "")
                            put("subscriptionId", subscriptionId)
                            put("partsSent", 0)
                            put("partsDelivered", 0)
                        })
                    }
                }
                db.setTransactionSuccessful()
                logAuditEvent(
                    AuditType.AUTOMATION,
                    if (status == CampaignStatus.SCHEDULED) "Campaign scheduled" else "Campaign queued",
                    "$name · ${recipients.size} recipient(s), $totalParts part(s), mode=$mode"
                )
                campaignId
            } finally {
                db.endTransaction()
            }
        }
    }

    fun updateCampaignStatus(campaignId: Long, status: String) {
        val db = writableDatabase
        if (status == CampaignStatus.ACTIVE) {
            db.update("campaigns", ContentValues().apply { put("status", CampaignStatus.PAUSED) }, "status = ?", arrayOf(CampaignStatus.ACTIVE))
        }
        db.update("campaigns", ContentValues().apply { put("status", status) }, "id = ?", arrayOf(campaignId.toString()))
        logAuditEvent(AuditType.AUTOMATION, "Campaign status -> $status", "campaignId=$campaignId")
    }

    fun pauseAllActiveCampaigns() {
        writableDatabase.update(
            "campaigns",
            ContentValues().apply { put("status", CampaignStatus.PAUSED) },
            "status = ?",
            arrayOf(CampaignStatus.ACTIVE)
        )
    }

    fun updateMessageStatus(
        messageId: Long,
        status: String,
        error: String = "",
        dayKey: String = ""
    ) {
        val db = writableDatabase
        val existing = getMessageById(messageId) ?: return
        val cv = ContentValues().apply {
            put("status", status)
            put("timestamp", System.currentTimeMillis())
            put("error", error)
            if (dayKey.isNotEmpty()) put("dayKey", dayKey)
        }
        db.update("messages", cv, "id = ?", arrayOf(messageId.toString()))
        refreshCampaignState(db, existing.campaignId)
    }

    fun recordPartSentResult(messageId: Long, success: Boolean, error: String) {
        val db = writableDatabase
        val msg = getMessageById(messageId) ?: return
        val newSent = if (success) msg.partsSent + 1 else msg.partsSent
        val newStatus = when {
            !success -> MessageStatus.FAILED
            newSent >= msg.parts && msg.status != MessageStatus.DELIVERED -> MessageStatus.SENT
            else -> msg.status
        }
        val dayKey = msg.dayKey.ifEmpty { TimeWindowHelper.currentDayKeyEat() }
        db.update("messages", ContentValues().apply {
            put("partsSent", newSent)
            put("status", newStatus)
            put("error", if (success) msg.error else error)
            put("dayKey", dayKey)
            put("timestamp", System.currentTimeMillis())
        }, "id = ?", arrayOf(messageId.toString()))
        if (!success) {
            logAuditEvent(AuditType.FAILURE, "SMS part failed", "${msg.phone}: $error")
        } else if (newStatus == MessageStatus.SENT) {
            logAuditEvent(AuditType.SEND, "SMS sent", "${msg.recipientName} (${msg.phone}) · ${msg.parts} part(s)")
        }
        refreshCampaignState(db, msg.campaignId)
    }

    fun recordPartDeliveredResult(messageId: Long, success: Boolean) {
        val db = writableDatabase
        val msg = getMessageById(messageId) ?: return
        val newDel = if (success) msg.partsDelivered + 1 else msg.partsDelivered
        val newStatus = if (newDel >= msg.parts) MessageStatus.DELIVERED else msg.status
        db.update("messages", ContentValues().apply {
            put("partsDelivered", newDel)
            put("status", newStatus)
            put("timestamp", System.currentTimeMillis())
        }, "id = ?", arrayOf(messageId.toString()))
        if (newStatus == MessageStatus.DELIVERED) {
            logAuditEvent(AuditType.SEND, "SMS delivered", "${msg.recipientName} (${msg.phone})")
        }
        refreshCampaignState(db, msg.campaignId)
    }

    fun retryMessage(messageId: Long) {
        val db = writableDatabase
        val msg = getMessageById(messageId) ?: return
        db.update("messages", ContentValues().apply {
            put("status", MessageStatus.QUEUED)
            put("error", "")
            put("dayKey", "")
            put("partsSent", 0)
            put("partsDelivered", 0)
            put("timestamp", System.currentTimeMillis())
        }, "id = ?", arrayOf(messageId.toString()))
        db.update("batches", ContentValues().apply { put("status", BatchStatus.ACTIVE) }, "id = ?", arrayOf(msg.batchId.toString()))
        db.update("campaigns", ContentValues().apply { put("status", CampaignStatus.ACTIVE) }, "id = ?", arrayOf(msg.campaignId.toString()))
        logAuditEvent(AuditType.SEND, "Message queued for retry", "${msg.recipientName} (${msg.phone})")
    }

    fun retryAllFailed(): Int {
        val db = writableDatabase
        val failed = getAllMessages().filter { it.status == MessageStatus.FAILED }
        failed.forEach { retryMessage(it.id) }
        return failed.size
    }

    fun recoverInterruptedQueue(): Pair<Int, Int> {
        val db = writableDatabase
        val paused = db.update("campaigns", ContentValues().apply { put("status", CampaignStatus.PAUSED) }, "status = ?", arrayOf(CampaignStatus.ACTIVE))
        val unknown = db.update("messages", ContentValues().apply {
            put("status", MessageStatus.UNKNOWN)
            put("error", "Interrupted before confirmation — verify before resending")
            put("timestamp", System.currentTimeMillis())
        }, "status = ?", arrayOf(MessageStatus.SENDING))
        return paused to unknown
    }

    private fun refreshCampaignState(db: SQLiteDatabase, campaignId: Long) {
        var openCount = 0
        db.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE campaignId = ? AND status IN (?, ?)",
            arrayOf(campaignId.toString(), MessageStatus.QUEUED, MessageStatus.SENDING)
        ).use { c ->
            if (c.moveToFirst()) openCount = c.getInt(0)
        }
        if (openCount == 0) {
            db.update("campaigns", ContentValues().apply { put("status", CampaignStatus.COMPLETED) }, "id = ?", arrayOf(campaignId.toString()))
            db.update("batches", ContentValues().apply { put("status", BatchStatus.COMPLETED) }, "campaignId = ?", arrayOf(campaignId.toString()))
        }
    }

    fun getPartsUsedOnDay(dayKey: String = TimeWindowHelper.currentDayKeyEat()): Int {
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(parts), 0) FROM messages WHERE dayKey = ? AND status IN ('SENT','DELIVERED','SENDING','UNKNOWN')",
            arrayOf(dayKey)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getStatusCount(status: String): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM messages WHERE status = ?", arrayOf(status)).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    // --- Replies & Audit Log ---

    fun logReply(phone: String, body: String, isStop: Boolean) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.insert("reply_logs", null, ContentValues().apply {
            put("phone", phone)
            put("body", body.take(500))
            put("isStop", if (isStop) 1 else 0)
            put("timestamp", now)
        })
        logAuditEvent(
            if (isStop) AuditType.OPT_OUT else AuditType.REPLY,
            if (isStop) "STOP reply detected" else "Incoming SMS reply",
            "$phone: ${body.take(120)}"
        )
    }

    fun logAuditEvent(type: String, summary: String, details: String = "") {
        runCatching {
            writableDatabase.insert("audit_events", null, ContentValues().apply {
                put("type", type)
                put("summary", summary)
                put("details", details.take(600))
                put("timestamp", System.currentTimeMillis())
            })
        }
    }

    fun getAuditEvents(typeFilter: String? = null): List<AuditEventEntity> {
        val out = mutableListOf<AuditEventEntity>()
        val sql = if (typeFilter.isNullOrBlank() || typeFilter == "ALL") {
            "SELECT id, type, summary, details, timestamp FROM audit_events ORDER BY timestamp DESC LIMIT 500"
        } else {
            "SELECT id, type, summary, details, timestamp FROM audit_events WHERE type = ? ORDER BY timestamp DESC LIMIT 500"
        }
        val args = if (typeFilter.isNullOrBlank() || typeFilter == "ALL") null else arrayOf(typeFilter)
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(AuditEventEntity(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
        }
        return out
    }

    fun exportAuditCsv(): String {
        val sb = StringBuilder()
        sb.append("timestamp_eat,type,summary,details\n")
        fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
        getAuditEvents().forEach { e ->
            sb.append("${esc(TimeWindowHelper.formatDateTimeEat(e.timestamp))},${esc(e.type)},${esc(e.summary)},${esc(e.details)}\n")
        }
        sb.append("\n# Messages\ntimestamp_eat,recipient,phone,parts,status,error\n")
        getAllMessages().forEach { m ->
            sb.append("${esc(TimeWindowHelper.formatDateTimeEat(m.timestamp))},${esc(m.recipientName)},${esc(m.phone)},${m.parts},${esc(m.status)},${esc(m.error)}\n")
        }
        return sb.toString()
    }

    // --- Encrypted Backup & Safe Restore ---

    fun exportEncryptedBackup(password: String): Result<ByteArray> = runCatching {
        val db = readableDatabase
        val contacts = getAllContactsInternal(db)
        val categories = getAllCategoriesInternal(db)
        val contactCats = mutableListOf<ContactCategoryCrossRef>()
        db.rawQuery("SELECT contactId, categoryId FROM contact_categories", null).use { c ->
            while (c.moveToNext()) contactCats.add(ContactCategoryCrossRef(c.getLong(0), c.getLong(1)))
        }
        val lists = mutableListOf<SavedListEntity>()
        db.rawQuery("SELECT id, name, createdAt FROM lists", null).use { c ->
            while (c.moveToNext()) lists.add(SavedListEntity(c.getLong(0), c.getString(1), c.getLong(2)))
        }
        val listMembers = mutableListOf<ListMemberCrossRef>()
        db.rawQuery("SELECT listId, contactId FROM list_members", null).use { c ->
            while (c.moveToNext()) listMembers.add(ListMemberCrossRef(c.getLong(0), c.getLong(1)))
        }
        val consentRecords = mutableListOf<ConsentRecordEntity>()
        db.rawQuery("SELECT id, contactId, date, source, method, granted, createdAt FROM consent_records", null).use { c ->
            while (c.moveToNext()) consentRecords.add(ConsentRecordEntity(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getInt(5) == 1, c.getLong(6)))
        }
        val payload = BackupPayload(
            contacts = contacts,
            categories = categories,
            contactCategories = contactCats,
            lists = lists,
            listMembers = listMembers,
            consentRecords = consentRecords,
            optOuts = getAllOptOuts(),
            templates = getAllTemplates(),
            campaigns = getAllCampaigns(),
            batches = getAllBatches(),
            messages = getAllMessages()
        )
        SecurityAndBackupHelper.encryptBackup(payload, password)
    }

    fun restoreEncryptedBackup(bytes: ByteArray, password: String): Result<RestoreSummary> = runCatching {
        val payload = SecurityAndBackupHelper.decryptBackup(bytes, password)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingOptOuts = getAllOptOuts()
            val mergedPhones = (existingOptOuts.map { it.phone } + payload.optOuts.map { it.phone }).toSet()

            db.delete("messages", null, null)
            db.delete("batches", null, null)
            db.delete("campaigns", null, null)
            db.delete("list_members", null, null)
            db.delete("lists", null, null)
            db.delete("contact_categories", null, null)
            db.delete("categories", null, null)
            db.delete("consent_records", null, null)
            db.delete("contacts", null, null)
            db.delete("templates", null, null)

            (payload.optOuts + existingOptOuts).forEach {
                db.insertWithOnConflict("opt_outs", null, ContentValues().apply {
                    put("phone", it.phone)
                    put("date", it.date)
                    put("source", it.source)
                    put("createdAt", it.createdAt)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }

            payload.categories.forEach {
                db.insertWithOnConflict("categories", null, ContentValues().apply {
                    put("id", it.id)
                    put("name", it.name)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            payload.contacts.forEach {
                val consent = if (it.phone in mergedPhones) false else it.consent
                db.insertWithOnConflict("contacts", null, ContentValues().apply {
                    put("id", it.id)
                    put("name", it.name)
                    put("phone", it.phone)
                    put("consent", if (consent) 1 else 0)
                    put("notes", it.notes)
                    put("createdAt", it.createdAt)
                    put("updatedAt", it.updatedAt)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            payload.contactCategories.forEach {
                db.insertWithOnConflict("contact_categories", null, ContentValues().apply {
                    put("contactId", it.contactId)
                    put("categoryId", it.categoryId)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            payload.lists.forEach {
                db.insertWithOnConflict("lists", null, ContentValues().apply {
                    put("id", it.id)
                    put("name", it.name)
                    put("createdAt", it.createdAt)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            payload.listMembers.forEach {
                db.insertWithOnConflict("list_members", null, ContentValues().apply {
                    put("listId", it.listId)
                    put("contactId", it.contactId)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            payload.consentRecords.forEach {
                db.insertWithOnConflict("consent_records", null, ContentValues().apply {
                    put("id", it.id)
                    put("contactId", it.contactId)
                    put("date", it.date)
                    put("source", it.source)
                    put("method", it.method)
                    put("granted", if (it.granted) 1 else 0)
                    put("createdAt", it.createdAt)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            payload.templates.forEach {
                db.insertWithOnConflict("templates", null, ContentValues().apply {
                    put("id", it.id)
                    put("title", it.title)
                    put("messageText", it.messageText)
                    put("updatedAt", it.updatedAt)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            var pausedCount = 0
            payload.campaigns.forEach {
                val safeStatus = if (it.status == CampaignStatus.ACTIVE || it.status == CampaignStatus.READY) {
                    pausedCount++
                    CampaignStatus.PAUSED
                } else it.status
                db.insertWithOnConflict("campaigns", null, ContentValues().apply {
                    put("id", it.id)
                    put("name", it.name)
                    put("templateTitle", it.templateTitle)
                    put("listName", it.listName)
                    put("batchSize", it.batchSize)
                    put("includeOptOutFooter", if (it.includeOptOutFooter) 1 else 0)
                    put("totalParts", it.totalParts)
                    put("createdAt", it.createdAt)
                    put("status", safeStatus)
                    put("mode", it.mode)
                    put("scheduledAt", it.scheduledAt)
                    put("subscriptionId", it.subscriptionId)
                    put("autoResume", if (it.autoResume) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            payload.batches.forEach {
                db.insertWithOnConflict("batches", null, ContentValues().apply {
                    put("id", it.id)
                    put("campaignId", it.campaignId)
                    put("number", it.number)
                    put("size", it.size)
                    put("status", it.status)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            var unknownCount = 0
            payload.messages.forEach {
                val safeStatus = if (it.status == MessageStatus.SENDING) {
                    unknownCount++
                    MessageStatus.UNKNOWN
                } else it.status
                db.insertWithOnConflict("messages", null, ContentValues().apply {
                    put("id", it.id)
                    put("campaignId", it.campaignId)
                    put("batchId", it.batchId)
                    put("contactId", it.contactId)
                    put("recipientName", it.recipientName)
                    put("phone", it.phone)
                    put("text", it.text)
                    put("parts", it.parts)
                    put("status", safeStatus)
                    put("timestamp", it.timestamp)
                    put("error", it.error)
                    put("dayKey", it.dayKey)
                    put("subscriptionId", it.subscriptionId)
                    put("partsSent", it.partsSent)
                    put("partsDelivered", it.partsDelivered)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
            val summary = RestoreSummary(payload.contacts.size, payload.lists.size, getAllOptOuts().size, pausedCount, unknownCount)
            logAuditEvent(AuditType.BACKUP, "Backup restored", "Contacts=${summary.contactsRestored}, opt-outs=${summary.optOutsTotal}")
            summary
        } finally {
            db.endTransaction()
        }
    }
}
