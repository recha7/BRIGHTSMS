package com.example.data

data class ContactEntity(
    val id: Long = 0,
    val name: String,
    val phone: String,
    val consent: Boolean = false,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class CategoryEntity(
    val id: Long = 0,
    val name: String
)

data class ContactCategoryCrossRef(
    val contactId: Long,
    val categoryId: Long
)

data class SavedListEntity(
    val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class ListMemberCrossRef(
    val listId: Long,
    val contactId: Long
)

data class ConsentRecordEntity(
    val id: Long = 0,
    val contactId: Long,
    val date: String,
    val source: String,
    val method: String,
    val granted: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

data class OptOutEntity(
    val phone: String,
    val date: String,
    val source: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class TemplateEntity(
    val id: Long = 0,
    val title: String,
    val messageText: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class CampaignEntity(
    val id: Long = 0,
    val name: String,
    val templateTitle: String,
    val listName: String,
    val batchSize: Int,
    val includeOptOutFooter: Boolean = true,
    val totalParts: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val status: String = CampaignStatus.READY,
    val mode: String = SendMode.AUTO,
    val scheduledAt: Long = 0L,
    val subscriptionId: Int = -1,
    val autoResume: Boolean = false
)

data class BatchEntity(
    val id: Long = 0,
    val campaignId: Long,
    val number: Int,
    val size: Int,
    val status: String = BatchStatus.PENDING
)

data class MessageEntity(
    val id: Long = 0,
    val campaignId: Long,
    val batchId: Long,
    val contactId: Long,
    val recipientName: String,
    val phone: String,
    val text: String,
    val parts: Int,
    val status: String = MessageStatus.QUEUED,
    val timestamp: Long = System.currentTimeMillis(),
    val error: String = "",
    val dayKey: String = "",
    val subscriptionId: Int = -1,
    val partsSent: Int = 0,
    val partsDelivered: Int = 0
)

data class AuditEventEntity(
    val id: Long = 0,
    val type: String,
    val summary: String,
    val details: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class ReplyLogEntity(
    val id: Long = 0,
    val phone: String,
    val body: String,
    val isStop: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

data class ContactWithDetails(
    val contact: ContactEntity,
    val categories: List<CategoryEntity> = emptyList(),
    val consentRecords: List<ConsentRecordEntity> = emptyList()
)

data class SavedListWithMembers(
    val list: SavedListEntity,
    val members: List<ContactEntity> = emptyList()
)

data class NavItemConfig(
    val id: String,
    val label: String,
    val visible: Boolean = true,
    val pinned: Boolean = false,
    val order: Int = 0
)

object NavIds {
    const val HOME = "home"
    const val CONTACTS = "contacts"
    const val LISTS = "lists"
    const val TEMPLATES = "templates"
    const val COMPOSE = "compose"
    const val HISTORY = "history"
    const val PERMISSIONS = "permissions"
    const val SETTINGS = "settings"

    fun defaultLayout(): List<NavItemConfig> = listOf(
        NavItemConfig(HOME, "Home", visible = true, pinned = true, order = 0),
        NavItemConfig(CONTACTS, "Contacts", visible = true, pinned = true, order = 1),
        NavItemConfig(COMPOSE, "Compose", visible = true, pinned = true, order = 2),
        NavItemConfig(HISTORY, "History", visible = true, pinned = true, order = 3),
        NavItemConfig(SETTINGS, "Settings", visible = true, pinned = true, order = 4),
        NavItemConfig(LISTS, "Lists", visible = true, pinned = false, order = 5),
        NavItemConfig(TEMPLATES, "Templates", visible = true, pinned = false, order = 6),
        NavItemConfig(PERMISSIONS, "Permissions", visible = true, pinned = false, order = 7)
    )
}

object SendMode {
    const val AUTO = "AUTO"
    const val ASSISTED = "ASSISTED"
}

object CampaignStatus {
    const val READY = "READY"
    const val SCHEDULED = "SCHEDULED"
    const val ACTIVE = "ACTIVE"
    const val PAUSED = "PAUSED"
    const val STOPPED = "STOPPED"
    const val COMPLETED = "COMPLETED"
}

object BatchStatus {
    const val PENDING = "PENDING"
    const val ACTIVE = "ACTIVE"
    const val PAUSED = "PAUSED"
    const val STOPPED = "STOPPED"
    const val COMPLETED = "COMPLETED"
}

object MessageStatus {
    const val QUEUED = "QUEUED"
    const val SENDING = "SENDING"
    const val SENT = "SENT"
    const val DELIVERED = "DELIVERED"
    const val FAILED = "FAILED"
    const val UNKNOWN = "UNKNOWN"
    const val SKIPPED_OPT_OUT = "SKIPPED_OPT_OUT"
    const val SKIPPED_NO_CONSENT = "SKIPPED_NO_CONSENT"
}

object AuditType {
    const val SEND = "SEND"
    const val FAILURE = "FAILURE"
    const val REPLY = "REPLY"
    const val OPT_OUT = "OPT_OUT"
    const val EDIT = "EDIT"
    const val AUTOMATION = "AUTOMATION"
    const val BACKUP = "BACKUP"
    const val RECOVERY = "RECOVERY"
}
