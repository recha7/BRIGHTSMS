package com.example.util

import android.os.Build
import android.util.Base64
import com.example.data.BatchEntity
import com.example.data.CampaignEntity
import com.example.data.CampaignStatus
import com.example.data.CategoryEntity
import com.example.data.ConsentRecordEntity
import com.example.data.ContactCategoryCrossRef
import com.example.data.ContactEntity
import com.example.data.ListMemberCrossRef
import com.example.data.MessageEntity
import com.example.data.MessageStatus
import com.example.data.OptOutEntity
import com.example.data.SavedListEntity
import com.example.data.SendMode
import com.example.data.TemplateEntity
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

data class BackupPayload(
    val contacts: List<ContactEntity>,
    val categories: List<CategoryEntity>,
    val contactCategories: List<ContactCategoryCrossRef>,
    val lists: List<SavedListEntity>,
    val listMembers: List<ListMemberCrossRef>,
    val consentRecords: List<ConsentRecordEntity>,
    val optOuts: List<OptOutEntity>,
    val templates: List<TemplateEntity>,
    val campaigns: List<CampaignEntity>,
    val batches: List<BatchEntity>,
    val messages: List<MessageEntity>
)

data class RestoreSummary(
    val contactsRestored: Int,
    val listsRestored: Int,
    val optOutsTotal: Int,
    val campaignsPaused: Int,
    val messagesMarkedUnknown: Int
)

/**
 * API 19+ safe PIN hashing and AES-256-GCM encrypted backup helper.
 * Uses PBKDF2WithHmacSHA256 on API 26+ and safely falls back to PBKDF2WithHmacSHA1 on API 19–25.
 */
object SecurityAndBackupHelper {
    private val UTF8: Charset = Charset.forName("UTF-8")
    private val MAGIC_HEADER_V11 = "BSMS11EN".toByteArray(UTF8)
    private val MAGIC_HEADER_V2 = "BSMS2ENC".toByteArray(UTF8)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val BACKUP_KDF_ITERATIONS = 50_000
    private const val PIN_KDF_ITERATIONS = 30_000
    private const val KEY_BITS = 256

    private val random = SecureRandom()

    private fun pbkdfAlgorithm(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"

    fun generateSaltBase64(): String {
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        return Base64.encodeToString(salt, Base64.NO_WRAP)
    }

    fun hashPin(pin: String, saltBase64: String): String {
        val alg = pbkdfAlgorithm()
        val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
        val spec = PBEKeySpec(pin.toCharArray(), salt, PIN_KDF_ITERATIONS, KEY_BITS)
        val hash = SecretKeyFactory.getInstance(alg).generateSecret(spec).encoded
        val prefix = if (alg.contains("SHA256")) "s256:" else "s1:"
        return prefix + Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    fun verifyPin(pin: String, storedHash: String, saltBase64: String): Boolean {
        if (pin.isBlank() || storedHash.isBlank() || saltBase64.isBlank()) return false
        return try {
            val (alg, rawB64) = when {
                storedHash.startsWith("s256:") -> "PBKDF2WithHmacSHA256" to storedHash.removePrefix("s256:")
                storedHash.startsWith("s1:") -> "PBKDF2WithHmacSHA1" to storedHash.removePrefix("s1:")
                else -> pbkdfAlgorithm() to storedHash
            }
            val salt = Base64.decode(saltBase64, Base64.NO_WRAP)
            val spec = PBEKeySpec(pin.toCharArray(), salt, PIN_KDF_ITERATIONS, KEY_BITS)
            val computed = SecretKeyFactory.getInstance(alg).generateSecret(spec).encoded
            val expected = Base64.decode(rawB64, Base64.NO_WRAP)
            MessageDigest.isEqual(computed, expected)
        } catch (_: Exception) {
            false
        }
    }

    fun encryptBackup(payload: BackupPayload, password: String): ByteArray {
        require(password.length >= 6) { "Backup password must be at least 6 characters." }
        val jsonBytes = serializePayload(payload).toByteArray(UTF8)

        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val algByte: Byte = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) 2 else 1
        val alg = if (algByte == 2.toByte()) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
        val key = deriveAesKey(password, salt, alg)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherText = cipher.doFinal(jsonBytes)

        val buffer = ByteBuffer.allocate(MAGIC_HEADER_V11.size + 1 + SALT_BYTES + IV_BYTES + cipherText.size)
        buffer.put(MAGIC_HEADER_V11)
        buffer.put(algByte)
        buffer.put(salt)
        buffer.put(iv)
        buffer.put(cipherText)
        return buffer.array()
    }

    fun decryptBackup(encryptedBytes: ByteArray, password: String): BackupPayload {
        require(encryptedBytes.size > MAGIC_HEADER_V2.size + SALT_BYTES + IV_BYTES + 16) {
            "Invalid or truncated backup file."
        }
        val header = encryptedBytes.copyOfRange(0, 8)
        val (alg, offsetStart) = when {
            header.contentEquals(MAGIC_HEADER_V11) -> {
                val algByte = encryptedBytes[8]
                (if (algByte == 2.toByte()) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1") to 9
            }
            header.contentEquals(MAGIC_HEADER_V2) -> "PBKDF2WithHmacSHA256" to 8
            else -> throw IllegalArgumentException("Unrecognized backup format.")
        }

        val saltStart = offsetStart
        val ivStart = saltStart + SALT_BYTES
        val cipherStart = ivStart + IV_BYTES

        val salt = encryptedBytes.copyOfRange(saltStart, ivStart)
        val iv = encryptedBytes.copyOfRange(ivStart, cipherStart)
        val cipherText = encryptedBytes.copyOfRange(cipherStart, encryptedBytes.size)
        val key = deriveAesKey(password, salt, alg)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = try {
            cipher.doFinal(cipherText)
        } catch (_: Exception) {
            throw IllegalArgumentException("Incorrect password or corrupted backup file.")
        }

        return deserializePayload(String(plainBytes, UTF8))
    }

    private fun deriveAesKey(password: String, salt: ByteArray, alg: String): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, BACKUP_KDF_ITERATIONS, KEY_BITS)
        val raw = SecretKeyFactory.getInstance(alg).generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    internal fun serializePayload(payload: BackupPayload): String {
        val root = JSONObject()
        root.put("version", 2)
        root.put("exportedAt", System.currentTimeMillis())

        root.put("contacts", JSONArray().apply {
            payload.contacts.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("name", it.name); put("phone", it.phone)
                    put("consent", it.consent); put("notes", it.notes)
                    put("createdAt", it.createdAt); put("updatedAt", it.updatedAt)
                })
            }
        })
        root.put("categories", JSONArray().apply {
            payload.categories.forEach { put(JSONObject().apply { put("id", it.id); put("name", it.name) }) }
        })
        root.put("contactCategories", JSONArray().apply {
            payload.contactCategories.forEach { put(JSONObject().apply { put("contactId", it.contactId); put("categoryId", it.categoryId) }) }
        })
        root.put("lists", JSONArray().apply {
            payload.lists.forEach { put(JSONObject().apply { put("id", it.id); put("name", it.name); put("createdAt", it.createdAt) }) }
        })
        root.put("listMembers", JSONArray().apply {
            payload.listMembers.forEach { put(JSONObject().apply { put("listId", it.listId); put("contactId", it.contactId) }) }
        })
        root.put("consentRecords", JSONArray().apply {
            payload.consentRecords.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("contactId", it.contactId); put("date", it.date)
                    put("source", it.source); put("method", it.method)
                    put("granted", it.granted); put("createdAt", it.createdAt)
                })
            }
        })
        root.put("optOuts", JSONArray().apply {
            payload.optOuts.forEach {
                put(JSONObject().apply {
                    put("phone", it.phone); put("date", it.date); put("source", it.source); put("createdAt", it.createdAt)
                })
            }
        })
        root.put("templates", JSONArray().apply {
            payload.templates.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("title", it.title); put("messageText", it.messageText); put("updatedAt", it.updatedAt)
                })
            }
        })
        root.put("campaigns", JSONArray().apply {
            payload.campaigns.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("name", it.name); put("templateTitle", it.templateTitle)
                    put("listName", it.listName); put("batchSize", it.batchSize)
                    put("includeOptOutFooter", it.includeOptOutFooter); put("totalParts", it.totalParts)
                    put("createdAt", it.createdAt); put("status", it.status)
                    put("mode", it.mode); put("scheduledAt", it.scheduledAt)
                    put("subscriptionId", it.subscriptionId); put("autoResume", it.autoResume)
                })
            }
        })
        root.put("batches", JSONArray().apply {
            payload.batches.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("campaignId", it.campaignId); put("number", it.number)
                    put("size", it.size); put("status", it.status)
                })
            }
        })
        root.put("messages", JSONArray().apply {
            payload.messages.forEach {
                put(JSONObject().apply {
                    put("id", it.id); put("campaignId", it.campaignId); put("batchId", it.batchId)
                    put("contactId", it.contactId); put("recipientName", it.recipientName)
                    put("phone", it.phone); put("text", it.text); put("parts", it.parts)
                    put("status", it.status); put("timestamp", it.timestamp); put("error", it.error)
                    put("dayKey", it.dayKey); put("subscriptionId", it.subscriptionId)
                    put("partsSent", it.partsSent); put("partsDelivered", it.partsDelivered)
                })
            }
        })
        return root.toString()
    }

    internal fun deserializePayload(jsonText: String): BackupPayload {
        val root = JSONObject(jsonText)
        fun JSONObject.optArray(name: String): JSONArray = optJSONArray(name) ?: JSONArray()

        val contacts = root.optArray("contacts").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ContactEntity(o.getLong("id"), o.optString("name", ""), o.getString("phone"),
                    o.optBoolean("consent", false), o.optString("notes", ""),
                    o.optLong("createdAt", 0L), o.optLong("updatedAt", 0L))
            }
        }
        val categories = root.optArray("categories").let { arr ->
            List(arr.length()) { i -> val o = arr.getJSONObject(i); CategoryEntity(o.getLong("id"), o.getString("name")) }
        }
        val contactCategories = root.optArray("contactCategories").let { arr ->
            List(arr.length()) { i -> val o = arr.getJSONObject(i); ContactCategoryCrossRef(o.getLong("contactId"), o.getLong("categoryId")) }
        }
        val lists = root.optArray("lists").let { arr ->
            List(arr.length()) { i -> val o = arr.getJSONObject(i); SavedListEntity(o.getLong("id"), o.getString("name"), o.optLong("createdAt", 0L)) }
        }
        val listMembers = root.optArray("listMembers").let { arr ->
            List(arr.length()) { i -> val o = arr.getJSONObject(i); ListMemberCrossRef(o.getLong("listId"), o.getLong("contactId")) }
        }
        val consentRecords = root.optArray("consentRecords").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ConsentRecordEntity(o.getLong("id"), o.getLong("contactId"), o.optString("date", ""),
                    o.optString("source", ""), o.optString("method", ""),
                    o.optBoolean("granted", true), o.optLong("createdAt", 0L))
            }
        }
        val optOuts = root.optArray("optOuts").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                OptOutEntity(o.getString("phone"), o.optString("date", ""), o.optString("source", "backup"), o.optLong("createdAt", 0L))
            }
        }
        val templates = root.optArray("templates").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                TemplateEntity(o.getLong("id"), o.getString("title"), o.getString("messageText"), o.optLong("updatedAt", 0L))
            }
        }
        val campaigns = root.optArray("campaigns").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val rawStatus = o.optString("status", CampaignStatus.PAUSED)
                val safeStatus = if (rawStatus == CampaignStatus.ACTIVE) CampaignStatus.PAUSED else rawStatus
                CampaignEntity(
                    id = o.getLong("id"), name = o.optString("name", "Restored"),
                    templateTitle = o.optString("templateTitle", ""), listName = o.optString("listName", ""),
                    batchSize = o.optInt("batchSize", 30).coerceAtLeast(1),
                    includeOptOutFooter = o.optBoolean("includeOptOutFooter", true),
                    totalParts = o.optInt("totalParts", 0), createdAt = o.optLong("createdAt", 0L),
                    status = safeStatus, mode = o.optString("mode", SendMode.AUTO),
                    scheduledAt = o.optLong("scheduledAt", 0L), subscriptionId = o.optInt("subscriptionId", -1),
                    autoResume = o.optBoolean("autoResume", false)
                )
            }
        }
        val batches = root.optArray("batches").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                BatchEntity(o.getLong("id"), o.getLong("campaignId"), o.optInt("number", 1), o.optInt("size", 1), o.optString("status", "PENDING"))
            }
        }
        val messages = root.optArray("messages").let { arr ->
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val rawStatus = o.optString("status", MessageStatus.QUEUED)
                val safeStatus = if (rawStatus == MessageStatus.SENDING) MessageStatus.UNKNOWN else rawStatus
                MessageEntity(
                    id = o.getLong("id"), campaignId = o.getLong("campaignId"), batchId = o.getLong("batchId"),
                    contactId = o.getLong("contactId"), recipientName = o.optString("recipientName", ""),
                    phone = o.getString("phone"), text = o.optString("text", ""),
                    parts = o.optInt("parts", 1), status = safeStatus,
                    timestamp = o.optLong("timestamp", 0L), error = o.optString("error", ""),
                    dayKey = o.optString("dayKey", ""), subscriptionId = o.optInt("subscriptionId", -1),
                    partsSent = o.optInt("partsSent", 0), partsDelivered = o.optInt("partsDelivered", 0)
                )
            }
        }
        return BackupPayload(contacts, categories, contactCategories, lists, listMembers, consentRecords, optOuts, templates, campaigns, batches, messages)
    }
}
