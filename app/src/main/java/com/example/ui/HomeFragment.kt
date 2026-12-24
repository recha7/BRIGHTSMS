package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import com.example.data.CampaignStatus
import com.example.data.MessageStatus
import com.example.data.NavIds
import com.example.data.SendMode
import com.example.sms.SmsQueueService
import com.example.util.PhoneAndCsvHelper
import com.example.util.SmsHandoffHelper
import com.example.util.TimeWindowHelper
import com.google.android.material.switchmaterial.SwitchMaterial

class HomeFragment : Fragment() {
    private lateinit var content: LinearLayout

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val (scroll, inner) = UiKit.screenScroll(requireContext())
        content = inner
        return scroll
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    fun render() {
        val ctx = context ?: return
        content.removeAllViews()
        val db = BrightSmsDbHelper.getInstance(ctx)
        val prefs = AppSettingsStore.getInstance(ctx)
        val settings = prefs.getSettings()
        val main = activity as? MainActivity

        val contacts = db.getAllContactsWithDetails()
        val optOuts = db.getAllOptOuts()
        val optPhones = optOuts.map { it.phone }.toSet()
        val consentedCount = contacts.count { it.contact.consent && it.contact.phone !in optPhones }
        val todayKey = TimeWindowHelper.currentDayKeyEat()
        val partsToday = db.getPartsUsedOnDay(todayKey)
        val failedCount = db.getStatusCount(MessageStatus.FAILED)
        val unknownCount = db.getStatusCount(MessageStatus.UNKNOWN)

        // Hero Banner Card
        val (hero, heroInner) = UiKit.card(ctx, 16, R.color.bright_green_dark)
        hero.setCardBackgroundColor(UiKit.c(ctx, R.color.bright_green))
        val heroTop = UiKit.hRow(ctx)
        heroTop.addView(UiKit.pill(
            ctx,
            if (settings.automationEnabled) "AUTOMATION ON" else "AUTOMATION OFF",
            if (settings.automationEnabled) Color.parseColor("#33FFFFFF") else UiKit.c(ctx, R.color.bright_red),
            Color.WHITE
        ))
        heroTop.addView(UiKit.hSpace(ctx, 8))
        heroTop.addView(UiKit.pill(
            ctx,
            if (settings.sendMode == SendMode.AUTO) "Auto SIM Mode" else "Assisted Mode",
            Color.parseColor("#28FFFFFF"),
            Color.WHITE
        ))
        heroInner.addView(heroTop)
        heroInner.addView(UiKit.space(ctx, 10))
        heroInner.addView(UiKit.heading(ctx, "Bright SMS 1.1", 24f).apply { setTextColor(Color.WHITE) })
        heroInner.addView(UiKit.body(ctx, "Simple. Transparent. Bright. · ${TimeWindowHelper.formatClockEat()}").apply {
            setTextColor(Color.parseColor("#E0F7EC"))
        })
        content.addView(hero)

        // Master Automation Switch & Send Mode
        val (autoCard, autoInner) = UiKit.card(ctx)
        val switchRow = UiKit.hRow(ctx)
        val switchCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        switchCol.addView(UiKit.heading(ctx, "Master Automation Switch", 15f))
        switchCol.addView(UiKit.body(ctx, if (settings.automationEnabled) "Background SIM queue allowed" else "OFF — automatic sending stopped immediately", 12f))
        switchRow.addView(switchCol)

        val masterSwitch = SwitchMaterial(ctx).apply {
            isChecked = settings.automationEnabled
            setOnCheckedChangeListener { _, isChecked ->
                prefs.setAutomationEnabled(isChecked)
                db.logAuditEvent(AuditType.AUTOMATION, if (isChecked) "Automation turned ON" else "Automation turned OFF")
                if (!isChecked) {
                    db.pauseAllActiveCampaigns()
                    SmsQueueService.stop(ctx)
                }
                render()
            }
        }
        switchRow.addView(masterSwitch)
        autoInner.addView(switchRow)

        autoInner.addView(UiKit.divider(ctx, 10))
        val modeRow = UiKit.hRow(ctx)
        modeRow.addView(UiKit.outlinedButton(
            ctx,
            if (settings.sendMode == SendMode.AUTO) "Automatic (Active)" else "Use Automatic",
            if (settings.sendMode == SendMode.AUTO) R.color.bright_green else R.color.bright_text_secondary
        ) {
            prefs.setSendMode(SendMode.AUTO)
            db.logAuditEvent(AuditType.AUTOMATION, "Send mode -> AUTO")
            render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        modeRow.addView(UiKit.hSpace(ctx, 8))
        modeRow.addView(UiKit.outlinedButton(
            ctx,
            if (settings.sendMode == SendMode.ASSISTED) "Assisted (Active)" else "Use Assisted",
            if (settings.sendMode == SendMode.ASSISTED) R.color.bright_green else R.color.bright_text_secondary
        ) {
            prefs.setSendMode(SendMode.ASSISTED)
            SmsQueueService.stop(ctx)
            db.logAuditEvent(AuditType.AUTOMATION, "Send mode -> ASSISTED")
            render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        autoInner.addView(modeRow)
        content.addView(autoCard)

        // KPI Grid (2 x 2)
        val row1 = UiKit.hRow(ctx, 0, 8)
        row1.addView(kpiCard("Contacts", "${contacts.size}", "$consentedCount consented") { main?.openTab(NavIds.CONTACTS) })
        row1.addView(UiKit.hSpace(ctx, 10))
        row1.addView(kpiCard("Parts Today", "$partsToday", "Cap ${settings.dailyCapParts} (midnight reset)") { main?.openTab(NavIds.SETTINGS) })
        content.addView(row1)

        val row2 = UiKit.hRow(ctx, 0, 12)
        row2.addView(kpiCard("Opted Out", "${optOuts.size}", "Permanent block") { main?.openTab(NavIds.SETTINGS) })
        row2.addView(UiKit.hSpace(ctx, 10))
        row2.addView(kpiCard("Failed / Unk.", "$failedCount / $unknownCount", "Audit in History") { main?.openTab(NavIds.HISTORY) })
        content.addView(row2)

        // Daily Cap Progress
        val (capCard, capInner) = UiKit.card(ctx, 12)
        val capRow = UiKit.hRow(ctx)
        capRow.addView(UiKit.heading(ctx, "Daily SMS-Part Allowance ($todayKey)", 13f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        capRow.addView(UiKit.mono(ctx, "$partsToday / ${settings.dailyCapParts}", 12f, R.color.bright_green))
        capInner.addView(capRow)
        capInner.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = settings.dailyCapParts.coerceAtLeast(1)
            progress = partsToday.coerceAtMost(max)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 10)).apply {
                topMargin = UiKit.dp(ctx, 8)
            }
        })
        capInner.addView(UiKit.body(
            ctx,
            "Pace: ${settings.paceSeconds}s/SMS · Quiet hours: ${if (settings.quietHoursEnabled) "${settings.quietStartHour}:00–${settings.quietEndHour}:00" else "OFF"} · Auto-resume: ${if (settings.autoResumeAfterRestart) "ON" else "OFF"}",
            11f
        ))
        content.addView(capCard)

        // Active Campaign Queue Card
        val active = db.getActiveOrPausedCampaign()
        val (qCard, qInner) = UiKit.card(ctx, 16, if (active != null) R.color.bright_green else R.color.bright_card_border)
        if (active == null) {
            qInner.addView(UiKit.heading(ctx, "No Active Campaign", 16f))
            qInner.addView(UiKit.body(ctx, "Import contacts with consent, create batches, preview every recipient, and send now or schedule."))
            qInner.addView(UiKit.space(ctx, 10))
            val btnRow = UiKit.hRow(ctx)
            btnRow.addView(UiKit.primaryButton(ctx, "Compose Campaign") { main?.openTab(NavIds.COMPOSE) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            btnRow.addView(UiKit.hSpace(ctx, 8))
            btnRow.addView(UiKit.outlinedButton(ctx, "Import Contacts") { main?.openTab(NavIds.CONTACTS) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            qInner.addView(btnRow)
        } else {
            val allMsgs = db.getAllMessages().filter { it.campaignId == active.id }
            val processed = allMsgs.count { it.status != MessageStatus.QUEUED && it.status != MessageStatus.SENDING }
            val next = db.getNextQueuedMessage(active.id)

            val head = UiKit.hRow(ctx)
            val titleCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(UiKit.heading(ctx, active.name, 17f))
            titleCol.addView(UiKit.body(ctx, "${active.listName} · Mode: ${active.mode} · Batch ${active.batchSize}", 12f))
            head.addView(titleCol)
            head.addView(UiKit.pill(ctx, active.status, UiKit.c(ctx, R.color.bright_green_container), UiKit.c(ctx, R.color.bright_green_on_container)))
            qInner.addView(head)

            if (active.scheduledAt > System.currentTimeMillis() && active.status == CampaignStatus.SCHEDULED) {
                qInner.addView(UiKit.body(ctx, "Scheduled for: ${TimeWindowHelper.formatDateTimeEat(active.scheduledAt)}", 12f, R.color.bright_teal))
            }

            qInner.addView(UiKit.body(ctx, "$processed of ${allMsgs.size} processed · ${active.totalParts} total part(s)", 12f))

            if (next != null) {
                qInner.addView(UiKit.divider(ctx, 8))
                qInner.addView(UiKit.body(ctx, "Next: ${next.recipientName} (${PhoneAndCsvHelper.formatPhoneDisplay(next.phone)}) · ${next.parts} pt(s)", 12f, R.color.bright_text_primary))
                qInner.addView(UiKit.body(ctx, next.text, 12f))
                qInner.addView(UiKit.space(ctx, 8))

                if (active.mode == SendMode.AUTO) {
                    qInner.addView(UiKit.primaryButton(ctx, "Start / Run Automatic Queue") {
                        if (!settings.automationEnabled) {
                            Toast.makeText(ctx, "Turn Master Automation ON first.", Toast.LENGTH_SHORT).show()
                        } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                            main?.openTab(NavIds.PERMISSIONS)
                            Toast.makeText(ctx, "Grant SEND_SMS permission first.", Toast.LENGTH_LONG).show()
                        } else {
                            db.updateCampaignStatus(active.id, CampaignStatus.ACTIVE)
                            SmsQueueService.start(ctx, active.id)
                            render()
                        }
                    }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
                } else {
                    qInner.addView(UiKit.primaryButton(ctx, "Open Next SMS in Messaging App") {
                        if (db.isOptedOut(next.phone)) {
                            db.updateMessageStatus(next.id, MessageStatus.SKIPPED_OPT_OUT, "Blocked: permanent opt-out")
                            Toast.makeText(ctx, "Skipped opted-out number.", Toast.LENGTH_SHORT).show()
                            render()
                            return@primaryButton
                        }
                        val opened = SmsHandoffHelper.openSmsComposer(ctx, next.phone, next.text)
                        if (opened) {
                            db.updateMessageStatus(next.id, MessageStatus.SENDING, "", todayKey)
                            showOutcomeDialog(next.id, next.recipientName, next.phone)
                        }
                    }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
                }
            }

            qInner.addView(UiKit.space(ctx, 8))
            val ctrlRow = UiKit.hRow(ctx)
            if (active.status == CampaignStatus.ACTIVE) {
                ctrlRow.addView(UiKit.outlinedButton(ctx, "Pause") {
                    db.updateCampaignStatus(active.id, CampaignStatus.PAUSED)
                    SmsQueueService.stop(ctx)
                    render()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            } else {
                ctrlRow.addView(UiKit.outlinedButton(ctx, "Resume") {
                    db.updateCampaignStatus(active.id, CampaignStatus.ACTIVE)
                    if (active.mode == SendMode.AUTO && settings.automationEnabled) {
                        SmsQueueService.start(ctx, active.id)
                    }
                    render()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            }
            ctrlRow.addView(UiKit.hSpace(ctx, 8))
            ctrlRow.addView(UiKit.dangerButton(ctx, "Stop") {
                db.updateCampaignStatus(active.id, CampaignStatus.STOPPED)
                SmsQueueService.stop(ctx)
                render()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            qInner.addView(ctrlRow)

            if (failedCount > 0) {
                qInner.addView(UiKit.space(ctx, 6))
                qInner.addView(UiKit.outlinedButton(ctx, "Retry $failedCount Failed Message(s)") {
                    val retried = db.retryAllFailed()
                    Toast.makeText(ctx, "Queued $retried failed message(s) for retry.", Toast.LENGTH_SHORT).show()
                    render()
                }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
            }
        }
        content.addView(qCard)

        // Quick shortcuts
        val quickRow = UiKit.hRow(ctx)
        quickRow.addView(UiKit.outlinedButton(ctx, "Edit Navigation") { main?.showEditNavigationDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        quickRow.addView(UiKit.hSpace(ctx, 8))
        quickRow.addView(UiKit.outlinedButton(ctx, "Permissions") { main?.openTab(NavIds.PERMISSIONS) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        content.addView(quickRow)
    }

    private fun kpiCard(label: String, value: String, subtitle: String, onClick: () -> Unit): View {
        val ctx = requireContext()
        val (card, inner) = UiKit.card(ctx, 12)
        card.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        card.setOnClickListener { onClick() }
        inner.addView(TextView(ctx).apply {
            text = label
            textSize = 11f
            setTextColor(UiKit.c(ctx, R.color.bright_text_secondary))
        })
        inner.addView(UiKit.mono(ctx, value, 20f, R.color.bright_text_primary).apply {
            setPadding(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 2))
        })
        inner.addView(TextView(ctx).apply {
            text = subtitle
            textSize = 11f
            setTextColor(UiKit.c(ctx, R.color.bright_text_secondary))
            maxLines = 1
        })
        return card
    }

    private fun showOutcomeDialog(messageId: Long, name: String, phone: String) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        AlertDialog.Builder(ctx)
            .setTitle("Confirm SMS Result")
            .setMessage("What happened when sending to $name (${PhoneAndCsvHelper.formatPhoneDisplay(phone)})?")
            .setPositiveButton("Mark Sent") { _, _ ->
                db.updateMessageStatus(messageId, MessageStatus.SENT, "", TimeWindowHelper.currentDayKeyEat())
                db.logAuditEvent(AuditType.SEND, "Assisted SMS sent", "$name ($phone)")
                render()
            }
            .setNeutralButton("Delivered") { _, _ ->
                db.updateMessageStatus(messageId, MessageStatus.DELIVERED, "", TimeWindowHelper.currentDayKeyEat())
                db.logAuditEvent(AuditType.SEND, "Assisted SMS delivered", "$name ($phone)")
                render()
            }
            .setNegativeButton("Failed / Unknown") { _, _ ->
                AlertDialog.Builder(ctx)
                    .setTitle("Select Outcome")
                    .setItems(arrayOf("Failed (can retry)", "Unknown (verify before resending)")) { _, which ->
                        val st = if (which == 0) MessageStatus.FAILED else MessageStatus.UNKNOWN
                        db.updateMessageStatus(messageId, st, if (which == 0) "Failed in SMS app" else "Unconfirmed — check Sent folder")
                        render()
                    }
                    .show()
            }
            .show()
    }
}
