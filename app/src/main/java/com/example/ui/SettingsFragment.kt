package com.example.ui

import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import com.example.MainActivity
import com.example.R
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.NavIds
import com.example.util.PhoneAndCsvHelper
import com.example.util.SecurityAndBackupHelper
import com.example.util.SimHelper
import com.example.util.TimeWindowHelper
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.ByteArrayOutputStream

class SettingsFragment : Fragment() {
    private lateinit var content: LinearLayout
    private var pendingBackupPassword: String = ""

    private val saveBackupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        val pw = pendingBackupPassword
        pendingBackupPassword = ""
        BrightSmsDbHelper.getInstance(ctx).exportEncryptedBackup(pw)
            .onSuccess { bytes ->
                runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                }.onSuccess {
                    val label = TimeWindowHelper.formatDateTimeEat(System.currentTimeMillis())
                    AppSettingsStore.getInstance(ctx).setLastBackupLabel(label)
                    BrightSmsDbHelper.getInstance(ctx).logAuditEvent(AuditType.BACKUP, "Encrypted backup created", label)
                    Toast.makeText(ctx, "Encrypted backup saved.", Toast.LENGTH_SHORT).show()
                    render()
                }.onFailure {
                    Toast.makeText(ctx, "Failed to write file.", Toast.LENGTH_LONG).show()
                }
            }
            .onFailure {
                Toast.makeText(ctx, it.message ?: "Backup failed.", Toast.LENGTH_LONG).show()
            }
    }

    private val openBackupLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        val bytes = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out)
                out.toByteArray()
            }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            Toast.makeText(ctx, "Could not read backup file.", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        val (til, pwInput) = UiKit.textField(ctx, "Backup password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        AlertDialog.Builder(ctx)
            .setTitle("Decrypt & Restore Backup")
            .setMessage("Existing permanent opt-outs are always preserved. Active queues restore paused.")
            .setView(til)
            .setPositiveButton("Restore") { _, _ ->
                BrightSmsDbHelper.getInstance(ctx).restoreEncryptedBackup(bytes, pwInput.text?.toString().orEmpty())
                    .onSuccess { s ->
                        AlertDialog.Builder(ctx)
                            .setTitle("Restore Complete")
                            .setMessage("Contacts: ${s.contactsRestored}\nLists: ${s.listsRestored}\nOpt-outs preserved: ${s.optOutsTotal}\nCampaigns paused: ${s.campaignsPaused}\nMarked Unknown: ${s.messagesMarkedUnknown}")
                            .setPositiveButton("Done") { _, _ -> render() }
                            .show()
                    }
                    .onFailure {
                        Toast.makeText(ctx, it.message ?: "Restore failed.", Toast.LENGTH_LONG).show()
                    }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val (scroll, inner) = UiKit.screenScroll(requireContext())
        content = inner
        return scroll
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val ctx = context ?: return
        val prefs = AppSettingsStore.getInstance(ctx)
        val settings = prefs.getSettings()
        val db = BrightSmsDbHelper.getInstance(ctx)
        val main = activity as? MainActivity
        content.removeAllViews()

        content.addView(UiKit.heading(ctx, "Settings", 20f))
        content.addView(UiKit.body(ctx, "Bright SMS v1.1 (Personal APK) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"))
        content.addView(UiKit.space(ctx, 10))

        // Navigation & Appearance
        val (navCard, navInner) = UiKit.card(ctx)
        navInner.addView(UiKit.heading(ctx, "Navigation & Display", 15f))
        val navRow = UiKit.hRow(ctx, 8, 4)
        navRow.addView(UiKit.primaryButton(ctx, "Edit Navigation") { main?.showEditNavigationDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        navRow.addView(UiKit.hSpace(ctx, 8))
        navRow.addView(UiKit.outlinedButton(ctx, "Permissions") { main?.openTab(NavIds.PERMISSIONS) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        navInner.addView(navRow)
        navInner.addView(SwitchMaterial(ctx).apply {
            text = "Dark Mode"
            isChecked = settings.darkTheme
            setOnCheckedChangeListener { _, checked ->
                prefs.setDarkTheme(checked)
                AppCompatDelegate.setDefaultNightMode(
                    if (checked) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
                )
            }
        })
        content.addView(navCard)

        // Sending Rules, Pace, Quiet Hours, Default SIM
        val (sendCard, sendInner) = UiKit.card(ctx)
        sendInner.addView(UiKit.heading(ctx, "Sending Pace, Cap & Quiet Hours", 15f))
        val (capTil, capEdit) = UiKit.textField(ctx, "Daily SMS-part cap (1–1000, resets at midnight EAT)", settings.dailyCapParts.toString(), InputType.TYPE_CLASS_NUMBER)
        val (paceTil, paceEdit) = UiKit.textField(ctx, "Sending pace in seconds (1–3600; Android limits apply)", settings.paceSeconds.toString(), InputType.TYPE_CLASS_NUMBER)
        val (footTil, footEdit) = UiKit.textField(ctx, "Opt-out footer text", settings.optOutFooterText)
        sendInner.addView(capTil)
        sendInner.addView(paceTil)
        sendInner.addView(footTil)

        val quietSwitch = SwitchMaterial(ctx).apply {
            text = "Enable optional quiet hours (OFF by default)"
            isChecked = settings.quietHoursEnabled
        }
        sendInner.addView(quietSwitch)
        val (qsTil, qsEdit) = UiKit.textField(ctx, "Quiet start hour (0–23 EAT)", settings.quietStartHour.toString(), InputType.TYPE_CLASS_NUMBER)
        val (qeTil, qeEdit) = UiKit.textField(ctx, "Quiet end hour (0–23 EAT)", settings.quietEndHour.toString(), InputType.TYPE_CLASS_NUMBER)
        sendInner.addView(qsTil)
        sendInner.addView(qeTil)

        val autoResumeSwitch = SwitchMaterial(ctx).apply {
            text = "Auto-resume queued campaigns after restart"
            isChecked = settings.autoResumeAfterRestart
        }
        sendInner.addView(autoResumeSwitch)

        val sims = SimHelper.getAvailableSims(ctx)
        sendInner.addView(UiKit.body(ctx, "Default SIM for Automatic mode:", 12f))
        val simSpinner = Spinner(ctx)
        simSpinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, sims.map { it.label })
        simSpinner.setSelection(sims.indexOfFirst { it.subscriptionId == settings.defaultSubscriptionId }.coerceAtLeast(0))
        simSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                prefs.setDefaultSubscriptionId(sims[position].subscriptionId)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        sendInner.addView(simSpinner)

        sendInner.addView(UiKit.space(ctx, 8))
        sendInner.addView(UiKit.primaryButton(ctx, "Save Sending Settings") {
            val cap = (capEdit.text?.toString()?.toIntOrNull() ?: 100).coerceIn(1, 1000)
            val pace = (paceEdit.text?.toString()?.toIntOrNull() ?: 60).coerceIn(1, 3600)
            val qStart = (qsEdit.text?.toString()?.toIntOrNull() ?: 22).coerceIn(0, 23)
            val qEnd = (qeEdit.text?.toString()?.toIntOrNull() ?: 7).coerceIn(0, 23)
            prefs.setDailyCap(cap)
            prefs.setPaceSeconds(pace)
            prefs.setQuietHours(quietSwitch.isChecked, qStart, qEnd)
            prefs.setAutoResume(autoResumeSwitch.isChecked)
            prefs.setOptOutFooter(settings.includeOptOutFooter, footEdit.text?.toString().orEmpty())
            db.logAuditEvent(AuditType.EDIT, "Updated sending settings", "Cap=$cap, pace=${pace}s, quiet=${quietSwitch.isChecked}, autoResume=${autoResumeSwitch.isChecked}")
            Toast.makeText(ctx, "Sending settings saved.", Toast.LENGTH_SHORT).show()
            render()
        })
        content.addView(sendCard)

        // Permanent Opt-Out List
        val optOuts = db.getAllOptOuts()
        val (optCard, optInner) = UiKit.card(ctx)
        val optHead = UiKit.hRow(ctx)
        optHead.addView(UiKit.heading(ctx, "Permanent Opt-Out List (${optOuts.size})", 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        optHead.addView(UiKit.outlinedButton(ctx, "Record STOP") { showAddOptOutDialog() })
        optInner.addView(optHead)
        if (optOuts.isEmpty()) {
            optInner.addView(UiKit.body(ctx, "No opted-out numbers recorded yet.", 12f))
        } else {
            optOuts.take(8).forEach { o ->
                val row = UiKit.hRow(ctx, 4, 0)
                row.addView(UiKit.body(ctx, "${PhoneAndCsvHelper.formatPhoneDisplay(o.phone)} · ${o.source}", 12f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(UiKit.outlinedButton(ctx, "Re-Opt In") {
                    db.reOptInNumber(o.phone, "New documented request", "Settings")
                    render()
                })
                optInner.addView(row)
            }
            if (optOuts.size > 8) optInner.addView(UiKit.body(ctx, "+${optOuts.size - 8} more blocked numbers.", 11f))
        }
        content.addView(optCard)

        // Categories Manager
        val categories = db.getAllCategories()
        val (catCard, catInner) = UiKit.card(ctx)
        val catHead = UiKit.hRow(ctx)
        catHead.addView(UiKit.heading(ctx, "Categories (${categories.size})", 15f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        catHead.addView(UiKit.outlinedButton(ctx, "+ Add") { showAddCategoryDialog() })
        catInner.addView(catHead)
        catInner.addView(UiKit.body(ctx, categories.joinToString(" · ") { it.name }.ifBlank { "None yet" }, 12f))
        content.addView(catCard)

        // Security: PIN Lock + Biometric
        val (secCard, secInner) = UiKit.card(ctx)
        secInner.addView(UiKit.heading(ctx, "PIN Lock & Auto-Lock", 15f))
        secInner.addView(UiKit.body(
            ctx,
            if (settings.appLockEnabled) "Enabled — locks automatically when you switch apps." else "Disabled — set a 4–8 digit PIN to protect client data.",
            12f
        ))
        val secRow = UiKit.hRow(ctx, 8, 4)
        secRow.addView(UiKit.primaryButton(ctx, if (settings.hasPinConfigured) "Change PIN" else "Set PIN") { showSetPinDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (settings.hasPinConfigured) {
            secRow.addView(UiKit.hSpace(ctx, 8))
            secRow.addView(UiKit.outlinedButton(ctx, if (settings.appLockEnabled) "Disable" else "Enable") {
                prefs.setAppLockEnabled(!settings.appLockEnabled)
                render()
            })
            secRow.addView(UiKit.hSpace(ctx, 8))
            secRow.addView(UiKit.outlinedButton(ctx, "Lock Now") {
                (activity as? FragmentActivity)?.let { PinLockController.showIfNeeded(it) {} }
            })
        }
        secInner.addView(secRow)

        val act = activity as? FragmentActivity
        if (settings.hasPinConfigured && act != null && PinLockController.isBiometricReady(act)) {
            secInner.addView(SwitchMaterial(ctx).apply {
                text = "Allow Fingerprint / Biometric unlock"
                isChecked = settings.biometricEnabled
                setOnCheckedChangeListener { _, checked -> prefs.setBiometricEnabled(checked) }
            })
        }
        content.addView(secCard)

        // Encrypted Backup & Restore
        val (bkCard, bkInner) = UiKit.card(ctx)
        bkInner.addView(UiKit.heading(ctx, "Encrypted Backup & Restore", 15f))
        bkInner.addView(UiKit.body(
            ctx,
            "AES-256-GCM (.bsms). Last backup: ${settings.lastBackupLabel.ifBlank { "Never" }}",
            12f
        ))
        val bkRow = UiKit.hRow(ctx, 8, 0)
        bkRow.addView(UiKit.primaryButton(ctx, "Create Backup") { promptBackupPassword() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bkRow.addView(UiKit.hSpace(ctx, 8))
        bkRow.addView(UiKit.outlinedButton(ctx, "Restore File") { openBackupLauncher.launch(arrayOf("*/*")) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bkInner.addView(bkRow)
        content.addView(bkCard)
    }

    private fun showAddOptOutDialog() {
        val ctx = context ?: return
        val (til, input) = UiKit.textField(ctx, "Phone number (STOP)", "", InputType.TYPE_CLASS_PHONE)
        AlertDialog.Builder(ctx)
            .setTitle("Add Permanent Opt-Out")
            .setView(til)
            .setPositiveButton("Block") { _, _ ->
                BrightSmsDbHelper.getInstance(ctx).addPermanentOptOut(input.text?.toString().orEmpty(), "Manual STOP entry")
                    .onSuccess { render() }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Invalid phone", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddCategoryDialog() {
        val ctx = context ?: return
        val (til, input) = UiKit.textField(ctx, "Category name")
        AlertDialog.Builder(ctx)
            .setTitle("New Category")
            .setView(til)
            .setPositiveButton("Add") { _, _ ->
                BrightSmsDbHelper.getInstance(ctx).addCategory(input.text?.toString().orEmpty())
                    .onSuccess { render() }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Error", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showSetPinDialog() {
        val ctx = context ?: return
        val (til, input) = UiKit.textField(ctx, "New PIN (4–8 digits)", "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        AlertDialog.Builder(ctx)
            .setTitle("Set App Lock PIN")
            .setView(til)
            .setPositiveButton("Save PIN") { _, _ ->
                val pin = input.text?.toString().orEmpty()
                if (pin.length !in 4..8 || !pin.all { it.isDigit() }) {
                    Toast.makeText(ctx, "PIN must be 4 to 8 digits.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val salt = SecurityAndBackupHelper.generateSaltBase64()
                val hash = SecurityAndBackupHelper.hashPin(pin, salt)
                AppSettingsStore.getInstance(ctx).setPin(hash, salt, enabled = true)
                BrightSmsDbHelper.getInstance(ctx).logAuditEvent(AuditType.EDIT, "PIN lock updated")
                Toast.makeText(ctx, "PIN lock enabled.", Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptBackupPassword() {
        val ctx = context ?: return
        val (til, input) = UiKit.textField(ctx, "Backup password (min 6 chars)", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        AlertDialog.Builder(ctx)
            .setTitle("Protect Backup File")
            .setMessage("Remember this password — it cannot be recovered if lost.")
            .setView(til)
            .setPositiveButton("Choose Save Location") { _, _ ->
                val pw = input.text?.toString().orEmpty()
                if (pw.length < 6) {
                    Toast.makeText(ctx, "Use at least 6 characters.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                pendingBackupPassword = pw
                saveBackupLauncher.launch("bright_sms_backup_${TimeWindowHelper.currentDayKeyEat()}.bsms")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
