package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.R
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.MessageEntity
import com.example.data.MessageStatus
import com.example.sms.InboxStopScanner
import com.example.util.PhoneAndCsvHelper
import com.example.util.TimeWindowHelper
import com.google.android.material.chip.Chip
import java.io.OutputStreamWriter

class HistoryFragment : Fragment() {
    private lateinit var listContainer: LinearLayout
    private var activeTab = "MESSAGES" // MESSAGES, AUDIT
    private var messageFilter = "ALL"
    private var auditFilter = "ALL"

    private val readSmsLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runInboxStopScan()
        else Toast.makeText(context, "READ_SMS denied. New STOP replies are still blocked if RECEIVE_SMS is allowed.", Toast.LENGTH_LONG).show()
    }

    private val exportCsvLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        runCatching {
            val csv = BrightSmsDbHelper.getInstance(ctx).exportAuditCsv()
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                OutputStreamWriter(out, Charsets.UTF_8).use { w -> w.write(csv) }
            }
        }.onSuccess {
            BrightSmsDbHelper.getInstance(ctx).logAuditEvent(AuditType.EDIT, "Exported audit CSV")
            Toast.makeText(ctx, "Audit & message CSV exported.", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.c(ctx, R.color.bright_surface))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.c(ctx, R.color.bright_card))
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10))
        }

        val titleRow = UiKit.hRow(ctx)
        titleRow.addView(UiKit.heading(ctx, "History & Audit", 20f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(UiKit.outlinedButton(ctx, "Export CSV") {
            exportCsvLauncher.launch("bright_sms_audit_${TimeWindowHelper.currentDayKeyEat()}.csv")
        })
        header.addView(titleRow)

        val actionRow = UiKit.hRow(ctx, 8, 4)
        actionRow.addView(UiKit.primaryButton(ctx, "Scan Inbox STOP") { requestInboxScan() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actionRow.addView(UiKit.hSpace(ctx, 8))
        actionRow.addView(UiKit.outlinedButton(ctx, "Retry All Failed") {
            val count = BrightSmsDbHelper.getInstance(ctx).retryAllFailed()
            Toast.makeText(ctx, "Re-queued $count failed message(s).", Toast.LENGTH_SHORT).show()
            render()
        })
        header.addView(actionRow)

        val modeRow = UiKit.hRow(ctx, 4, 2)
        val msgChip = Chip(ctx).apply {
            text = "Messages"
            isCheckable = true
            isChecked = activeTab == "MESSAGES"
        }
        val auditChip = Chip(ctx).apply {
            text = "Audit Log"
            isCheckable = true
            isChecked = activeTab == "AUDIT"
        }
        msgChip.setOnClickListener {
            activeTab = "MESSAGES"
            msgChip.isChecked = true
            auditChip.isChecked = false
            render()
        }
        auditChip.setOnClickListener {
            activeTab = "AUDIT"
            msgChip.isChecked = false
            auditChip.isChecked = true
            render()
        }
        modeRow.addView(msgChip)
        modeRow.addView(UiKit.hSpace(ctx, 8))
        modeRow.addView(auditChip)
        header.addView(modeRow)

        root.addView(header)
        root.addView(UiKit.divider(ctx, 0))

        val scroll = ScrollView(ctx)
        listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 28))
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        listContainer.removeAllViews()

        if (activeTab == "MESSAGES") {
            addFilterChips(
                listOf("ALL", MessageStatus.QUEUED, MessageStatus.SENT, MessageStatus.DELIVERED, MessageStatus.FAILED, MessageStatus.UNKNOWN, MessageStatus.SKIPPED_OPT_OUT),
                messageFilter
            ) {
                messageFilter = it
                render()
            }
            val msgs = db.getAllMessages().filter { messageFilter == "ALL" || it.status == messageFilter }
            if (msgs.isEmpty()) {
                val (c, inner) = UiKit.card(ctx, 16)
                inner.addView(UiKit.heading(ctx, "No messages match filter", 15f))
                inner.addView(UiKit.body(ctx, "Queue a campaign from Compose to track sent, delivered, failed, and unknown outcomes."))
                listContainer.addView(c)
                return
            }
            msgs.take(200).forEach { m -> renderMessageCard(m) }
        } else {
            addFilterChips(
                listOf("ALL", AuditType.SEND, AuditType.FAILURE, AuditType.REPLY, AuditType.OPT_OUT, AuditType.EDIT, AuditType.AUTOMATION, AuditType.BACKUP, AuditType.RECOVERY),
                auditFilter
            ) {
                auditFilter = it
                render()
            }
            val events = db.getAuditEvents(auditFilter)
            if (events.isEmpty()) {
                val (c, inner) = UiKit.card(ctx, 16)
                inner.addView(UiKit.heading(ctx, "No audit events", 15f))
                inner.addView(UiKit.body(ctx, "Sends, failures, STOP replies, edits, and automation changes appear here."))
                listContainer.addView(c)
                return
            }
            events.forEach { ev ->
                val (c, inner) = UiKit.card(ctx, 10)
                val top = UiKit.hRow(ctx)
                top.addView(UiKit.heading(ctx, ev.summary, 14f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val (bg, fg) = when (ev.type) {
                    AuditType.FAILURE, AuditType.OPT_OUT -> R.color.bright_red_container to R.color.bright_red_on_container
                    AuditType.SEND -> R.color.bright_green_container to R.color.bright_green_on_container
                    AuditType.RECOVERY -> R.color.bright_amber_container to R.color.bright_amber_on_container
                    else -> R.color.chip_neutral_bg to R.color.bright_text_primary
                }
                top.addView(UiKit.pill(ctx, ev.type, UiKit.c(ctx, bg), UiKit.c(ctx, fg)))
                inner.addView(top)
                if (ev.details.isNotBlank()) inner.addView(UiKit.body(ctx, ev.details, 12f))
                inner.addView(UiKit.mono(ctx, TimeWindowHelper.formatDateTimeEat(ev.timestamp), 11f))
                listContainer.addView(c)
            }
        }
    }

    private fun addFilterChips(items: List<String>, selected: String, onPick: (String) -> Unit) {
        val ctx = context ?: return
        val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEach { label ->
            row.addView(Chip(ctx).apply {
                text = label.replace('_', ' ')
                isCheckable = true
                isChecked = label == selected
                setOnClickListener { onPick(label) }
            })
        }
        scroll.addView(row)
        listContainer.addView(scroll)
        listContainer.addView(UiKit.space(ctx, 8))
    }

    private fun renderMessageCard(m: MessageEntity) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val (card, inner) = UiKit.card(ctx, 12)
        val top = UiKit.hRow(ctx)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(UiKit.heading(ctx, "${m.recipientName} · ${PhoneAndCsvHelper.formatPhoneDisplay(m.phone)}", 14f))
        col.addView(UiKit.mono(ctx, "${m.parts} pt(s) · sent ${m.partsSent}/${m.parts} · del ${m.partsDelivered}/${m.parts}", 11f))
        top.addView(col)
        val (bg, fg) = when (m.status) {
            MessageStatus.DELIVERED, MessageStatus.SENT -> R.color.bright_green_container to R.color.bright_green_on_container
            MessageStatus.FAILED, MessageStatus.SKIPPED_OPT_OUT, MessageStatus.SKIPPED_NO_CONSENT -> R.color.bright_red_container to R.color.bright_red_on_container
            MessageStatus.UNKNOWN, MessageStatus.SENDING -> R.color.bright_amber_container to R.color.bright_amber_on_container
            else -> R.color.chip_neutral_bg to R.color.bright_text_primary
        }
        top.addView(UiKit.pill(ctx, m.status, UiKit.c(ctx, bg), UiKit.c(ctx, fg)))
        inner.addView(top)
        inner.addView(UiKit.body(ctx, m.text, 12f))
        if (m.error.isNotBlank()) inner.addView(UiKit.body(ctx, "Note: ${m.error}", 11f, R.color.bright_red))
        inner.addView(UiKit.mono(ctx, TimeWindowHelper.formatDateTimeEat(m.timestamp), 11f))

        if (m.status == MessageStatus.FAILED || m.status == MessageStatus.UNKNOWN) {
            val row = UiKit.hRow(ctx, 8, 0)
            row.addView(UiKit.outlinedButton(ctx, "Retry") {
                db.retryMessage(m.id)
                render()
            })
            if (m.status == MessageStatus.UNKNOWN) {
                row.addView(UiKit.hSpace(ctx, 6))
                row.addView(UiKit.outlinedButton(ctx, "Mark Sent") {
                    db.updateMessageStatus(m.id, MessageStatus.SENT, "", TimeWindowHelper.currentDayKeyEat())
                    render()
                })
                row.addView(UiKit.hSpace(ctx, 6))
                row.addView(UiKit.outlinedButton(ctx, "Delivered") {
                    db.updateMessageStatus(m.id, MessageStatus.DELIVERED, "", TimeWindowHelper.currentDayKeyEat())
                    render()
                })
            }
            inner.addView(row)
        }
        listContainer.addView(card)
    }

    private fun requestInboxScan() {
        val ctx = context ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            runInboxStopScan()
        } else {
            AlertDialog.Builder(ctx)
                .setTitle("Scan Old SMS Inbox for STOP")
                .setMessage("Bright SMS reads existing inbox messages locally on your phone only to find STOP replies and add them to your permanent opt-out list. Nothing is uploaded.")
                .setPositiveButton("Allow & Scan") { _, _ -> readSmsLauncher.launch(Manifest.permission.READ_SMS) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun runInboxStopScan() {
        val ctx = context ?: return
        InboxStopScanner.scanForStopReplies(ctx)
            .onSuccess { res ->
                AlertDialog.Builder(ctx)
                    .setTitle("Inbox STOP Scan Complete")
                    .setMessage(
                        "Scanned messages: ${res.scannedMessages}\n" +
                            "New opt-outs added: ${res.newOptOutsAdded}\n" +
                            "Already opted out: ${res.alreadyOptedOut}"
                    )
                    .setPositiveButton("Done") { _, _ -> render() }
                    .show()
            }
            .onFailure {
                Toast.makeText(ctx, it.message ?: "Scan failed.", Toast.LENGTH_LONG).show()
            }
    }
}
