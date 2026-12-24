package com.example.ui

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.MainActivity
import com.example.R
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.ContactEntity
import com.example.data.NavIds
import com.example.data.SendMode
import com.example.sms.CampaignScheduler
import com.example.sms.SmsQueueService
import com.example.util.PhoneAndCsvHelper
import com.example.util.SimHelper
import com.example.util.SimOption
import com.example.util.SmsHandoffHelper
import com.example.util.SmsTextHelper
import com.example.util.TimeWindowHelper
import com.google.android.material.chip.Chip
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import java.util.Calendar

class ComposeFragment : Fragment() {
    private lateinit var content: LinearLayout

    private var campaignName = ""
    private var messageBody = ""
    private var templateTitle = "Custom SMS"
    private var audienceType = "SELECTED" // SELECTED, LIST, CATEGORY, ALL
    private var selectedListId: Long = -1L
    private var selectedCategoryName: String = ""
    private var batchSize = 30
    private var customBatchText = "30"
    private var includeOptOut = true
    private var sendMode = SendMode.AUTO
    private var scheduledAtMillis: Long = 0L
    private var selectedSubId: Int = -1
    private var autoResume = false

    private var counterView: TextView? = null
    private var audienceSummaryView: TextView? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val (scroll, inner) = UiKit.screenScroll(requireContext())
        content = inner
        return scroll
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        val main = activity as? MainActivity
        val settings = AppSettingsStore.getInstance(ctx).getSettings()

        includeOptOut = settings.includeOptOutFooter
        sendMode = settings.sendMode
        selectedSubId = settings.defaultSubscriptionId
        autoResume = settings.autoResumeAfterRestart

        if (main != null) {
            if (main.composeTemplateText.isNotBlank()) {
                messageBody = main.composeTemplateText
                templateTitle = main.composeTemplateTitle.ifBlank { "Template" }
                if (campaignName.isBlank()) campaignName = templateTitle
                main.composeTemplateText = ""
                main.composeTemplateTitle = ""
            }
            if (main.composeListId != null) {
                audienceType = "LIST"
                selectedListId = main.composeListId ?: -1L
                main.composeListId = null
            } else if (audienceType == "SELECTED" && main.selectedContactIds.isEmpty()) {
                audienceType = "ALL"
            }
        }
        render()
    }

    private fun resolveAudience(): Triple<String, List<ContactEntity>, Int> {
        val ctx = context ?: return Triple("Empty", emptyList(), 0)
        val db = BrightSmsDbHelper.getInstance(ctx)
        val main = activity as? MainActivity
        val optOutPhones = db.getOptOutPhones()
        val allDetails = db.getAllContactsWithDetails()

        val (label, rawContacts) = when (audienceType) {
            "SELECTED" -> {
                val ids = main?.selectedContactIds ?: emptySet()
                "Selected (${ids.size})" to allDetails.filter { it.contact.id in ids }.map { it.contact }
            }
            "LIST" -> {
                val lm = db.getAllListsWithMembers().firstOrNull { it.list.id == selectedListId }
                (lm?.list?.name ?: "Saved List") to lm?.members.orEmpty()
            }
            "CATEGORY" -> {
                val cat = selectedCategoryName
                "Category: $cat" to allDetails.filter { d ->
                    d.categories.any { it.name.equals(cat, ignoreCase = true) }
                }.map { it.contact }
            }
            else -> {
                "All Consented Contacts" to allDetails.map { it.contact }
            }
        }

        // Remove duplicates by normalized phone, enforce recorded consent & permanent opt-out suppression
        val deduped = rawContacts.distinctBy { it.phone }
        val eligible = deduped.filter { it.consent && it.phone !in optOutPhones }
        val blockedCount = deduped.size - eligible.size
        return Triple(label, eligible, blockedCount)
    }

    private fun render() {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val settings = AppSettingsStore.getInstance(ctx).getSettings()
        val main = activity as? MainActivity
        content.removeAllViews()

        content.addView(UiKit.heading(ctx, "Compose Campaign", 20f))
        content.addView(UiKit.body(ctx, "Choose audience, batch size, mode, schedule, then preview every recipient before sending."))
        content.addView(UiKit.space(ctx, 10))

        // 1. Campaign & Audience Card
        val (audCard, audInner) = UiKit.card(ctx)
        audInner.addView(UiKit.heading(ctx, "1. Audience", 15f))

        val (nameTil, nameEdit) = UiKit.textField(ctx, "Campaign name (e.g. December Offers)", campaignName)
        nameEdit.addTextChangedListener(simpleWatcher { campaignName = it })
        audInner.addView(nameTil)

        val audScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 4))
        }
        val audRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val selCount = main?.selectedContactIds?.size ?: 0
        listOf(
            "SELECTED" to "Selected ($selCount)",
            "LIST" to "Saved List",
            "CATEGORY" to "Category",
            "ALL" to "All Consented"
        ).forEach { (key, label) ->
            audRow.addView(Chip(ctx).apply {
                text = label
                isCheckable = true
                isChecked = audienceType == key
                setOnClickListener {
                    audienceType = key
                    render()
                }
            })
        }
        audScroll.addView(audRow)
        audInner.addView(audScroll)

        if (audienceType == "LIST") {
            val lists = db.getAllListsWithMembers()
            if (lists.isEmpty()) {
                audInner.addView(UiKit.body(ctx, "No saved lists yet. Create one in Lists or Contacts.", 12f, R.color.bright_amber))
            } else {
                if (lists.none { it.list.id == selectedListId }) selectedListId = lists.first().list.id
                val spinner = Spinner(ctx)
                spinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, lists.map { "${it.list.name} (${it.members.size})" })
                spinner.setSelection(lists.indexOfFirst { it.list.id == selectedListId }.coerceAtLeast(0))
                spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedListId = lists[position].list.id
                        refreshAudienceSummary()
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
                audInner.addView(spinner)
            }
        } else if (audienceType == "CATEGORY") {
            val cats = db.getAllCategories()
            if (cats.isEmpty()) {
                audInner.addView(UiKit.body(ctx, "No categories yet. Add them in Settings.", 12f, R.color.bright_amber))
            } else {
                if (cats.none { it.name == selectedCategoryName }) selectedCategoryName = cats.first().name
                val spinner = Spinner(ctx)
                spinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, cats.map { it.name })
                spinner.setSelection(cats.indexOfFirst { it.name == selectedCategoryName }.coerceAtLeast(0))
                spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        selectedCategoryName = cats[position].name
                        refreshAudienceSummary()
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
                audInner.addView(spinner)
            }
        }

        audienceSummaryView = UiKit.body(ctx, "", 12f, R.color.bright_green)
        audInner.addView(audienceSummaryView)
        content.addView(audCard)

        // 2. Message & Template Card
        val (msgCard, msgInner) = UiKit.card(ctx)
        val msgHead = UiKit.hRow(ctx)
        msgHead.addView(UiKit.heading(ctx, "2. Message", 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        msgHead.addView(UiKit.outlinedButton(ctx, "Load Template") { showTemplatePicker() })
        msgInner.addView(msgHead)

        val (bodyTil, bodyEdit) = UiKit.textField(
            ctx,
            "Message text (use {name} for personalization)",
            messageBody,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            4
        )
        msgInner.addView(bodyTil)

        val toolRow = UiKit.hRow(ctx, 6, 4)
        toolRow.addView(UiKit.outlinedButton(ctx, "Insert {name}") {
            val pos = bodyEdit.selectionStart.coerceAtLeast(0)
            bodyEdit.text?.insert(pos, "{name}")
        })
        toolRow.addView(UiKit.hSpace(ctx, 8))
        toolRow.addView(UiKit.outlinedButton(ctx, "Clear") {
            bodyEdit.setText("")
            messageBody = ""
            templateTitle = "Custom SMS"
            refreshCounter(settings.optOutFooterText)
        })
        msgInner.addView(toolRow)

        val optOutSwitch = SwitchMaterial(ctx).apply {
            text = "Append opt-out footer (\"${settings.optOutFooterText}\")"
            isChecked = includeOptOut
            setOnCheckedChangeListener { _, checked ->
                includeOptOut = checked
                refreshCounter(settings.optOutFooterText)
            }
        }
        msgInner.addView(optOutSwitch)

        counterView = UiKit.mono(ctx, "", 12f, R.color.bright_green)
        msgInner.addView(counterView)

        bodyEdit.addTextChangedListener(simpleWatcher {
            messageBody = it
            refreshCounter(settings.optOutFooterText)
        })
        content.addView(msgCard)

        // 3. Batches, Mode, SIM & Schedule Card
        val (optCard, optInner) = UiKit.card(ctx)
        optInner.addView(UiKit.heading(ctx, "3. Batches, Mode & Schedule", 15f))
        optInner.addView(UiKit.body(ctx, "Batch size:", 12f))

        val batchRow = UiKit.hRow(ctx, 4, 6)
        listOf(2, 30, 40).forEach { size ->
            batchRow.addView(Chip(ctx).apply {
                text = "$size"
                isCheckable = true
                isChecked = batchSize == size
                setOnClickListener {
                    batchSize = size
                    customBatchText = size.toString()
                    render()
                }
            })
            batchRow.addView(UiKit.hSpace(ctx, 6))
        }
        val (customTil, customEdit) = UiKit.textField(ctx, "Custom", customBatchText, InputType.TYPE_CLASS_NUMBER)
        customTil.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        customEdit.addTextChangedListener(simpleWatcher {
            customBatchText = it
            val parsed = it.toIntOrNull()
            if (parsed != null && parsed in 1..500) batchSize = parsed
        })
        batchRow.addView(customTil)
        optInner.addView(batchRow)

        optInner.addView(UiKit.divider(ctx, 6))
        optInner.addView(UiKit.body(ctx, "Sending mode:", 12f))
        val modeRow = UiKit.hRow(ctx, 4, 6)
        modeRow.addView(Chip(ctx).apply {
            text = "Automatic (SIM)"
            isCheckable = true
            isChecked = sendMode == SendMode.AUTO
            setOnClickListener { sendMode = SendMode.AUTO; render() }
        })
        modeRow.addView(UiKit.hSpace(ctx, 8))
        modeRow.addView(Chip(ctx).apply {
            text = "Assisted (SMS App)"
            isCheckable = true
            isChecked = sendMode == SendMode.ASSISTED
            setOnClickListener { sendMode = SendMode.ASSISTED; render() }
        })
        optInner.addView(modeRow)

        if (sendMode == SendMode.AUTO) {
            val sims: List<SimOption> = SimHelper.getAvailableSims(ctx)
            optInner.addView(UiKit.body(ctx, "SIM card:", 12f))
            val simSpinner = Spinner(ctx)
            simSpinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, sims.map { it.label })
            simSpinner.setSelection(sims.indexOfFirst { it.subscriptionId == selectedSubId }.coerceAtLeast(0))
            simSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedSubId = sims[position].subscriptionId
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            optInner.addView(simSpinner)

            optInner.addView(SwitchMaterial(ctx).apply {
                text = "Auto-resume this campaign after restart"
                isChecked = autoResume
                setOnCheckedChangeListener { _, checked -> autoResume = checked }
            })
        }

        optInner.addView(UiKit.divider(ctx, 6))
        optInner.addView(UiKit.body(
            ctx,
            if (scheduledAtMillis > System.currentTimeMillis()) {
                "Scheduled: ${TimeWindowHelper.formatDateTimeEat(scheduledAtMillis)}"
            } else {
                "Schedule: Send immediately (no fixed window; optional quiet hours are in Settings)"
            },
            12f,
            if (scheduledAtMillis > System.currentTimeMillis()) R.color.bright_teal else R.color.bright_text_secondary
        ))
        val schedRow = UiKit.hRow(ctx, 6, 0)
        schedRow.addView(UiKit.outlinedButton(ctx, "Pick Date & Time") { pickScheduleDateTime() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (scheduledAtMillis > 0L) {
            schedRow.addView(UiKit.hSpace(ctx, 8))
            schedRow.addView(UiKit.outlinedButton(ctx, "Send Now") {
                scheduledAtMillis = 0L
                render()
            })
        }
        optInner.addView(schedRow)
        content.addView(optCard)

        // 4. Primary Action Row: Test Send & Batch Preview
        val actRow = UiKit.hRow(ctx, 4, 8)
        actRow.addView(UiKit.outlinedButton(ctx, "Test Send") { sendTestMessage(bodyEdit) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actRow.addView(UiKit.hSpace(ctx, 8))
        actRow.addView(UiKit.primaryButton(ctx, "Preview Batches & Queue") {
            messageBody = bodyEdit.text?.toString().orEmpty()
            openBatchPreviewDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f)
        })
        content.addView(actRow)

        refreshAudienceSummary()
        refreshCounter(settings.optOutFooterText)
    }

    private fun refreshAudienceSummary() {
        val (label, eligible, blocked) = resolveAudience()
        val batches = SmsTextHelper.splitIntoBatches(eligible, batchSize.coerceAtLeast(1)).size
        audienceSummaryView?.text = "$label · ${eligible.size} eligible in $batches batch(es) · $blocked excluded (no consent / opted out)"
    }

    private fun refreshCounter(footer: String) {
        val sample = SmsTextHelper.personalizeMessage(messageBody, "Jane", includeOptOut, footer)
        val info = SmsTextHelper.calculateSmsParts(sample)
        counterView?.text = "Preview (\"Jane\"): ${info.unitCount} units · ${info.parts} part(s) · ${info.encoding} · ${info.remainingInCurrentPart} left"
    }

    private fun showTemplatePicker() {
        val ctx = context ?: return
        val templates = BrightSmsDbHelper.getInstance(ctx).getAllTemplates()
        if (templates.isEmpty()) {
            Toast.makeText(ctx, "No templates saved yet.", Toast.LENGTH_SHORT).show()
            return
        }
        val names = templates.map { it.title }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle("Choose Template")
            .setItems(names) { _, which ->
                val t = templates[which]
                messageBody = t.messageText
                templateTitle = t.title
                if (campaignName.isBlank()) campaignName = t.title
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickScheduleDateTime() {
        val ctx = context ?: return
        val cal = Calendar.getInstance(TimeWindowHelper.EAT_TIMEZONE)
        if (scheduledAtMillis > System.currentTimeMillis()) cal.timeInMillis = scheduledAtMillis
        else cal.add(Calendar.MINUTE, 15)

        DatePickerDialog(
            ctx,
            { _, year, month, day ->
                TimePickerDialog(
                    ctx,
                    { _, hour, minute ->
                        val chosen = Calendar.getInstance(TimeWindowHelper.EAT_TIMEZONE).apply {
                            set(year, month, day, hour, minute, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        if (chosen.timeInMillis <= System.currentTimeMillis()) {
                            Toast.makeText(ctx, "Pick a future date & time.", Toast.LENGTH_SHORT).show()
                        } else {
                            scheduledAtMillis = chosen.timeInMillis
                            render()
                        }
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    true
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun sendTestMessage(bodyEdit: TextInputEditText) {
        val ctx = context ?: return
        val settings = AppSettingsStore.getInstance(ctx).getSettings()
        val body = bodyEdit.text?.toString().orEmpty()
        if (body.isBlank()) {
            Toast.makeText(ctx, "Enter message text first.", Toast.LENGTH_SHORT).show()
            return
        }
        val (til, phoneInput) = UiKit.textField(ctx, "Test phone (07…, 01…, +254…)", settings.testPhoneNumber, InputType.TYPE_CLASS_PHONE)
        AlertDialog.Builder(ctx)
            .setTitle("Send Test SMS")
            .setMessage("Opens your messaging app with a personalized sample addressed to \"Test\".")
            .setView(til)
            .setPositiveButton("Open SMS App") { _, _ ->
                val normalized = PhoneAndCsvHelper.normalizeKenyaPhone(phoneInput.text?.toString().orEmpty())
                if (normalized == null) {
                    Toast.makeText(ctx, "Enter a valid Kenyan phone number.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                AppSettingsStore.getInstance(ctx).setTestPhone(normalized)
                val finalText = SmsTextHelper.personalizeMessage(body, "Test", includeOptOut, settings.optOutFooterText)
                SmsHandoffHelper.openSmsComposer(ctx, normalized, finalText)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openBatchPreviewDialog() {
        val ctx = context ?: return
        val settings = AppSettingsStore.getInstance(ctx).getSettings()
        val db = BrightSmsDbHelper.getInstance(ctx)

        if (messageBody.isBlank()) {
            Toast.makeText(ctx, "Write a message before previewing batches.", Toast.LENGTH_SHORT).show()
            return
        }
        val (listLabel, eligible, blockedCount) = resolveAudience()
        if (eligible.isEmpty()) {
            Toast.makeText(ctx, "No eligible consented recipients (excluded: $blockedCount).", Toast.LENGTH_LONG).show()
            return
        }

        val safeBatch = batchSize.coerceIn(1, 500)
        val working = eligible.mapIndexed { idx, c ->
            val finalMsg = SmsTextHelper.personalizeMessage(messageBody, c.name, includeOptOut, settings.optOutFooterText)
            val partInfo = SmsTextHelper.calculateSmsParts(finalMsg)
            BrightSmsDbHelper.PreviewRecipient(
                contactId = c.id,
                name = c.name.ifBlank { "there" },
                phone = c.phone,
                text = finalMsg,
                parts = partInfo.parts.coerceAtLeast(1),
                batchNumber = (idx / safeBatch) + 1
            )
        }.toMutableList()

        val scroll = ScrollView(ctx)
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 16), UiKit.dp(ctx, 10), UiKit.dp(ctx, 16), UiKit.dp(ctx, 12))
        }
        scroll.addView(container)

        lateinit var dialog: AlertDialog

        fun rebuildPreview() {
            container.removeAllViews()
            val totalParts = working.sumOf { it.parts }
            val batches = SmsTextHelper.splitIntoBatches(working, safeBatch)
            container.addView(UiKit.heading(ctx, "${working.size} recipient(s) · ${batches.size} batch(es) · $totalParts part(s)", 14f, R.color.bright_green))
            container.addView(UiKit.body(ctx, "Mode: $sendMode · Daily cap: ${settings.dailyCapParts} parts/day · $blockedCount excluded for consent/STOP", 11f))
            if (scheduledAtMillis > System.currentTimeMillis()) {
                container.addView(UiKit.body(ctx, "Scheduled: ${TimeWindowHelper.formatDateTimeEat(scheduledAtMillis)}", 12f, R.color.bright_teal))
            }
            if (totalParts > settings.dailyCapParts) {
                container.addView(UiKit.body(ctx, "Warning: Total parts ($totalParts) exceed your daily cap (${settings.dailyCapParts}). Auto mode will pause safely at cap and resume after midnight.", 11f, R.color.bright_amber))
            }
            container.addView(UiKit.divider(ctx, 8))

            batches.forEachIndexed { bIdx, batchItems ->
                val bParts = batchItems.sumOf { it.parts }
                container.addView(UiKit.heading(ctx, "Batch ${bIdx + 1} (${batchItems.size} recipients · $bParts parts)", 13f, R.color.bright_teal))
                container.addView(UiKit.space(ctx, 4))
                batchItems.forEach { r ->
                    val (rcard, rinner) = UiKit.card(ctx, 10)
                    val top = UiKit.hRow(ctx)
                    val infoCol = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    infoCol.addView(UiKit.heading(ctx, "${r.name} · ${PhoneAndCsvHelper.formatPhoneDisplay(r.phone)}", 13f))
                    infoCol.addView(UiKit.mono(ctx, "${r.parts} SMS part(s)", 11f, R.color.bright_green))
                    top.addView(infoCol)
                    top.addView(UiKit.outlinedButton(ctx, "Remove", R.color.bright_red) {
                        working.removeAll { it.phone == r.phone }
                        if (working.isEmpty()) dialog.dismiss() else rebuildPreview()
                    })
                    rinner.addView(top)
                    rinner.addView(UiKit.body(ctx, r.text, 12f))
                    container.addView(rcard)
                }
            }
        }

        val isScheduled = scheduledAtMillis > System.currentTimeMillis()
        dialog = AlertDialog.Builder(ctx)
            .setTitle("Batch-by-Batch Preview")
            .setView(scroll)
            .setPositiveButton(if (isScheduled) "Schedule Campaign" else "Confirm & Queue") { _, _ ->
                if (working.isEmpty()) return@setPositiveButton
                val renumbered = working.mapIndexed { idx, r -> r.copy(batchNumber = (idx / safeBatch) + 1) }
                db.createCampaignFromRecipients(
                    name = campaignName.ifBlank { templateTitle },
                    templateTitle = templateTitle,
                    listName = listLabel,
                    batchSize = safeBatch,
                    includeOptOutFooter = includeOptOut,
                    mode = sendMode,
                    scheduledAt = if (isScheduled) scheduledAtMillis else 0L,
                    subscriptionId = selectedSubId,
                    autoResume = autoResume,
                    recipients = renumbered
                ).onSuccess { cid ->
                    if (isScheduled) {
                        val ok = CampaignScheduler.scheduleCampaign(ctx, cid, scheduledAtMillis)
                        Toast.makeText(
                            ctx,
                            if (ok) "Campaign scheduled for ${TimeWindowHelper.formatDateTimeEat(scheduledAtMillis)}"
                            else "Saved as scheduled; grant Exact Alarm permission for precise timing.",
                            Toast.LENGTH_LONG
                        ).show()
                    } else if (sendMode == SendMode.AUTO) {
                        if (!settings.automationEnabled) {
                            db.pauseAllActiveCampaigns()
                            db.logAuditEvent(AuditType.AUTOMATION, "Queued while Automation OFF", "Campaign #$cid paused")
                            Toast.makeText(ctx, "Queued! Turn Master Automation ON on Home to start sending.", Toast.LENGTH_LONG).show()
                        } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                            db.pauseAllActiveCampaigns()
                            Toast.makeText(ctx, "Queued safely. Grant SEND_SMS permission to start Automatic sending.", Toast.LENGTH_LONG).show()
                            (activity as? MainActivity)?.openTab(NavIds.PERMISSIONS)
                            return@onSuccess
                        } else {
                            SmsQueueService.start(ctx, cid)
                            Toast.makeText(ctx, "Automatic queue started.", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(ctx, "Assisted queue ready on Home.", Toast.LENGTH_SHORT).show()
                    }
                    scheduledAtMillis = 0L
                    (activity as? MainActivity)?.openTab(NavIds.HOME)
                }.onFailure {
                    Toast.makeText(ctx, it.message ?: "Failed to create campaign.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Back", null)
            .create()

        rebuildPreview()
        dialog.show()
    }

    private fun simpleWatcher(onChange: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = onChange(s?.toString().orEmpty())
        override fun afterTextChanged(s: Editable?) {}
    }
}
