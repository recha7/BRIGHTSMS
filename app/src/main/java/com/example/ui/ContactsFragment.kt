package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.ContactsContract
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.MainActivity
import com.example.R
import com.example.data.BrightSmsDbHelper
import com.example.data.ContactWithDetails
import com.example.data.NavIds
import com.example.ui.qr.QrScannerActivity
import com.example.util.DevicePhoneContact
import com.example.util.PhoneAndCsvHelper
import com.example.util.PhoneContactsHelper
import com.example.util.QrContactParser
import com.example.util.TimeWindowHelper
import com.google.android.material.chip.Chip
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.BufferedReader
import java.io.InputStreamReader

class ContactsFragment : Fragment() {
    private lateinit var root: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var selectionBar: TextView

    private var searchQuery = ""
    private var activeFilter = "All"
    private var lastFilteredIds: List<Long> = emptyList()

    private val csvLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()
        }.onSuccess { text ->
            if (text.isNotBlank()) showImportSummary(BrightSmsDbHelper.getInstance(ctx).importCsvText(text))
        }.onFailure {
            Toast.makeText(ctx, "Could not read CSV file.", Toast.LENGTH_SHORT).show()
        }
    }

    private val qrLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val raw = result.data?.getStringExtra(QrScannerActivity.EXTRA_QR_RESULT).orEmpty()
        val ctx = context ?: return@registerForActivityResult
        val parsed = QrContactParser.parse(raw)
        if (parsed == null) {
            Toast.makeText(ctx, "QR code did not contain a valid Kenyan phone number or vCard.", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        BrightSmsDbHelper.getInstance(ctx).addOrMergeContact(
            rawName = parsed.name,
            rawPhone = parsed.phone,
            categoryNames = emptyList(),
            notes = parsed.notes,
            consent = false,
            consentDate = "",
            consentSource = "",
            consentMethod = ""
        ).onSuccess {
            Toast.makeText(ctx, "QR imported: ${parsed.name.ifBlank { parsed.phone }} (No consent yet).", Toast.LENGTH_LONG).show()
            renderList()
        }.onFailure {
            Toast.makeText(ctx, it.message ?: "Import failed.", Toast.LENGTH_LONG).show()
        }
    }

    private val singlePickLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        val ctx = context ?: return@registerForActivityResult
        val picked = PhoneContactsHelper.readPickedPhoneContact(ctx, uri)
        if (picked != null) {
            showImportSummary(BrightSmsDbHelper.getInstance(ctx).importPhoneContacts(listOf(picked)))
        } else {
            Toast.makeText(ctx, "Selected number is not a valid Kenyan mobile number.", Toast.LENGTH_SHORT).show()
        }
    }

    private val contactsPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showBulkPhonePicker()
        else Toast.makeText(context, "Permission denied. Use Contact Picker, CSV, or QR instead.", Toast.LENGTH_LONG).show()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.c(ctx, R.color.bright_surface))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.c(ctx, R.color.bright_card))
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10))
        }

        val (searchTil, searchEdit) = UiKit.textField(ctx, "Search name, +254…, or category", searchQuery)
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                renderList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        header.addView(searchTil)

        // Import toolbar: Add, CSV, Phone, QR
        val actionsRow = UiKit.hRow(ctx, 8, 4)
        actionsRow.addView(UiKit.primaryButton(ctx, "+ Add") { showContactEditor(null) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actionsRow.addView(UiKit.hSpace(ctx, 6))
        actionsRow.addView(UiKit.outlinedButton(ctx, "CSV") { showCsvImportDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actionsRow.addView(UiKit.hSpace(ctx, 6))
        actionsRow.addView(UiKit.outlinedButton(ctx, "Phone") { startPhoneImport() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        actionsRow.addView(UiKit.hSpace(ctx, 6))
        actionsRow.addView(UiKit.outlinedButton(ctx, "QR") {
            qrLauncher.launch(Intent(ctx, QrScannerActivity::class.java))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(actionsRow)

        // Filter chips
        val chipScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val filters = listOf("All", "Consented", "No Consent", "Opted Out") +
            BrightSmsDbHelper.getInstance(ctx).getAllCategories().map { it.name }
        filters.forEach { label ->
            val chip = Chip(ctx).apply {
                text = label
                isCheckable = true
                isChecked = activeFilter == label
                setOnClickListener {
                    activeFilter = label
                    for (i in 0 until chipRow.childCount) {
                        (chipRow.getChildAt(i) as? Chip)?.let { c -> c.isChecked = c.text == label }
                    }
                    renderList()
                }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        header.addView(chipScroll)

        // Selection bar
        val selRow = UiKit.hRow(ctx, 4, 0)
        selectionBar = TextView(ctx).apply {
            textSize = 12f
            setTextColor(UiKit.c(ctx, R.color.bright_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        selRow.addView(selectionBar)
        selRow.addView(UiKit.outlinedButton(ctx, "All") {
            val main = activity as? MainActivity ?: return@outlinedButton
            main.selectedContactIds.addAll(lastFilteredIds)
            renderList()
        })
        selRow.addView(UiKit.hSpace(ctx, 4))
        selRow.addView(UiKit.outlinedButton(ctx, "Clear") {
            val main = activity as? MainActivity ?: return@outlinedButton
            main.selectedContactIds.clear()
            renderList()
        })
        selRow.addView(UiKit.hSpace(ctx, 4))
        selRow.addView(UiKit.outlinedButton(ctx, "Save List") { showSaveListDialog() })
        selRow.addView(UiKit.hSpace(ctx, 4))
        selRow.addView(UiKit.primaryButton(ctx, "Send") {
            (activity as? MainActivity)?.openTab(NavIds.COMPOSE)
        })
        header.addView(selRow)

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
        renderList()
    }

    private fun renderList() {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val main = activity as? MainActivity
        val selected = main?.selectedContactIds ?: mutableSetOf()
        val optOutPhones = db.getOptOutPhones()

        val filtered = db.getAllContactsWithDetails().filter { d ->
            val isOptOut = d.contact.phone in optOutPhones
            val matchSearch = searchQuery.isBlank() ||
                d.contact.name.contains(searchQuery, true) ||
                d.contact.phone.contains(searchQuery.replace(" ", ""), true) ||
                d.categories.any { it.name.contains(searchQuery, true) }
            val matchFilter = when (activeFilter) {
                "All" -> true
                "Consented" -> d.contact.consent && !isOptOut
                "No Consent" -> !d.contact.consent && !isOptOut
                "Opted Out" -> isOptOut
                else -> d.categories.any { it.name.equals(activeFilter, true) }
            }
            matchSearch && matchFilter
        }
        lastFilteredIds = filtered.map { it.contact.id }
        selectionBar.text = "${selected.size} sel / ${filtered.size} shown"

        listContainer.removeAllViews()
        if (filtered.isEmpty()) {
            val (emptyCard, inner) = UiKit.card(ctx, 18)
            inner.addView(UiKit.heading(ctx, "No matching contacts", 16f))
            inner.addView(UiKit.body(ctx, "Add manually, import a CSV (Appendix A format), pick from phone contacts, or scan a QR code."))
            listContainer.addView(emptyCard)
            return
        }

        filtered.forEach { d ->
            val isOptOut = d.contact.phone in optOutPhones
            val (card, inner) = UiKit.card(ctx, 10)
            val row = UiKit.hRow(ctx)
            val cb = CheckBox(ctx).apply {
                isChecked = d.contact.id in selected
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(d.contact.id) else selected.remove(d.contact.id)
                    selectionBar.text = "${selected.size} sel / ${filtered.size} shown"
                }
            }
            row.addView(cb)

            val info = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showContactDetail(d, isOptOut) }
            }
            info.addView(UiKit.heading(ctx, d.contact.name.ifBlank { "(Blank -> \"there\")" }, 15f))
            info.addView(UiKit.mono(ctx, PhoneAndCsvHelper.formatPhoneDisplay(d.contact.phone), 12f))
            if (d.categories.isNotEmpty()) {
                info.addView(UiKit.body(ctx, d.categories.joinToString(" · ") { it.name }, 11f))
            }
            row.addView(info)

            val (pillText, bgRes, fgRes) = when {
                isOptOut -> Triple("Opted Out", R.color.bright_red_container, R.color.bright_red_on_container)
                d.contact.consent -> Triple("Consented", R.color.bright_green_container, R.color.bright_green_on_container)
                else -> Triple("No Consent", R.color.bright_amber_container, R.color.bright_amber_on_container)
            }
            row.addView(UiKit.pill(ctx, pillText, UiKit.c(ctx, bgRes), UiKit.c(ctx, fgRes)))
            inner.addView(row)
            listContainer.addView(card)
        }
    }

    private fun startPhoneImport() {
        val ctx = context ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            showBulkPhonePicker()
        } else {
            AlertDialog.Builder(ctx)
                .setTitle("Import Phone Contacts")
                .setMessage("Bright SMS reads contact names and numbers only so you can tick which people to import. It never edits or uploads your phone contacts.")
                .setPositiveButton("Allow & Pick") { _, _ -> contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) }
                .setNegativeButton("Single Picker") { _, _ ->
                    singlePickLauncher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                }
                .show()
        }
    }

    private fun showBulkPhonePicker() {
        val ctx = context ?: return
        val deviceContacts = PhoneContactsHelper.readAllPhoneContacts(ctx)
        if (deviceContacts.isEmpty()) {
            Toast.makeText(ctx, "No valid Kenyan mobile numbers found in phone contacts.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = deviceContacts.map { "${it.name.ifBlank { "(Unnamed)" }} · ${it.normalizedPhone}" }.toTypedArray()
        val checked = BooleanArray(deviceContacts.size)
        AlertDialog.Builder(ctx)
            .setTitle("Pick Phone Contacts (Start as No Consent)")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Import Selected") { _, _ ->
                val chosen = deviceContacts.filterIndexed { i, _ -> checked[i] }
                if (chosen.isNotEmpty()) showImportSummary(BrightSmsDbHelper.getInstance(ctx).importPhoneContacts(chosen))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCsvImportDialog() {
        val ctx = context ?: return
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 18), UiKit.dp(ctx, 8), UiKit.dp(ctx, 18), 0)
        }
        val (til, input) = UiKit.textField(ctx, "Paste CSV (name,phone,category,consent,consent_date,consent_source)", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 5)
        box.addView(UiKit.body(ctx, "Use semicolons (;) for multiple categories. Opt-outs are never overwritten."))
        val row = UiKit.hRow(ctx, 8, 4)
        row.addView(UiKit.outlinedButton(ctx, "Pick CSV File") { csvLauncher.launch(arrayOf("text/*", "text/csv")) })
        row.addView(UiKit.hSpace(ctx, 8))
        row.addView(UiKit.outlinedButton(ctx, "Load Sample") { input.setText(PhoneAndCsvHelper.SAMPLE_CSV_APPENDIX_A) })
        box.addView(row)
        box.addView(til)

        AlertDialog.Builder(ctx)
            .setTitle("Import CSV")
            .setView(box)
            .setPositiveButton("Import Rows") { _, _ ->
                val text = input.text?.toString().orEmpty()
                if (text.isNotBlank()) showImportSummary(BrightSmsDbHelper.getInstance(ctx).importCsvText(text))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showImportSummary(summary: com.example.util.ImportSummary) {
        val ctx = context ?: return
        val msg = buildString {
            appendLine("Imported: ${summary.imported}")
            appendLine("Merged duplicates: ${summary.mergedDuplicates}")
            appendLine("Kept opted out: ${summary.keptOptedOut}")
            appendLine("Rejected: ${summary.rejected}")
            if (summary.rejections.isNotEmpty()) {
                appendLine()
                summary.rejections.take(8).forEach { appendLine("Line ${it.lineNumber}: ${it.reason}") }
            }
        }
        AlertDialog.Builder(ctx)
            .setTitle("Import Summary")
            .setMessage(msg.trim())
            .setPositiveButton("Done") { _, _ -> renderList() }
            .show()
    }

    private fun showContactEditor(existing: ContactWithDetails?) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val isOptOut = existing?.let { db.isOptedOut(it.contact.phone) } ?: false

        val scroll = ScrollView(ctx)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 18), UiKit.dp(ctx, 8), UiKit.dp(ctx, 18), 0)
        }
        val (nTil, nEdit) = UiKit.textField(ctx, "Name (blank becomes \"there\")", existing?.contact?.name.orEmpty())
        val (pTil, pEdit) = UiKit.textField(ctx, "Phone (07…, 01…, 254…, or 9 digits)", existing?.contact?.phone.orEmpty(), InputType.TYPE_CLASS_PHONE)
        pEdit.isEnabled = existing == null
        val (cTil, cEdit) = UiKit.textField(ctx, "Categories (separate with ;)", existing?.categories?.joinToString("; ") { it.name }.orEmpty())
        val (ntTil, ntEdit) = UiKit.textField(ctx, "Notes", existing?.contact?.notes.orEmpty())
        val consentSwitch = SwitchMaterial(ctx).apply {
            text = if (isOptOut) "Opt-in consent (currently opted out)" else "Recorded marketing consent"
            isChecked = existing?.contact?.consent ?: false
        }
        val (dTil, dEdit) = UiKit.textField(ctx, "Consent date (YYYY-MM-DD)", TimeWindowHelper.currentDayKeyEat())
        val (sTil, sEdit) = UiKit.textField(ctx, "Consent source (e.g. Signed form)", "Signed form")
        val (mTil, mEdit) = UiKit.textField(ctx, "Consent method (e.g. In-person, SMS)", "In-person")

        listOf(nTil, pTil, cTil, ntTil, consentSwitch, dTil, sTil, mTil).forEach { box.addView(it) }
        scroll.addView(box)

        AlertDialog.Builder(ctx)
            .setTitle(if (existing == null) "Add Contact" else "Edit Contact")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val cats = cEdit.text?.toString().orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() }
                db.addOrMergeContact(
                    rawName = nEdit.text?.toString().orEmpty(),
                    rawPhone = pEdit.text?.toString().orEmpty(),
                    categoryNames = cats,
                    notes = ntEdit.text?.toString().orEmpty(),
                    consent = consentSwitch.isChecked,
                    consentDate = dEdit.text?.toString().orEmpty(),
                    consentSource = sEdit.text?.toString().orEmpty(),
                    consentMethod = mEdit.text?.toString().orEmpty(),
                    allowOptInOverride = isOptOut && consentSwitch.isChecked
                ).onSuccess {
                    renderList()
                }.onFailure {
                    Toast.makeText(ctx, it.message ?: "Invalid contact.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showContactDetail(detail: ContactWithDetails, isOptOut: Boolean) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val history = if (detail.consentRecords.isEmpty()) "No consent records yet."
        else detail.consentRecords.take(5).joinToString("\n") {
            "${if (it.granted) "Granted" else "Opted out"} · ${it.date} · ${it.source} (${it.method})"
        }
        val msg = "${PhoneAndCsvHelper.formatPhoneDisplay(detail.contact.phone)}\n" +
            (if (detail.contact.notes.isNotBlank()) "${detail.contact.notes}\n\n" else "\n") +
            "Consent Log:\n$history"

        AlertDialog.Builder(ctx)
            .setTitle(detail.contact.name.ifBlank { "Contact" })
            .setMessage(msg)
            .setPositiveButton("Edit") { _, _ -> showContactEditor(detail) }
            .setNeutralButton(if (isOptOut) "Re-Opt In" else "Mark Opt-Out") { _, _ ->
                db.updateContactConsent(
                    detail.contact.id,
                    granted = isOptOut,
                    source = if (isOptOut) "New recorded request" else "Manual opt-out",
                    method = "In-app"
                )
                renderList()
            }
            .setNegativeButton("More") { _, _ ->
                AlertDialog.Builder(ctx)
                    .setTitle(detail.contact.phone)
                    .setItems(arrayOf("Delete contact (keeps opt-out)", "Erase details (removal request)")) { _, which ->
                        if (which == 0) db.deleteContact(detail.contact.id)
                        else db.handleRemovalRequest(detail.contact.id)
                        (activity as? MainActivity)?.selectedContactIds?.remove(detail.contact.id)
                        renderList()
                    }
                    .show()
            }
            .show()
    }

    private fun showSaveListDialog() {
        val ctx = context ?: return
        val main = activity as? MainActivity ?: return
        if (main.selectedContactIds.isEmpty()) {
            Toast.makeText(ctx, "Select at least one contact first.", Toast.LENGTH_SHORT).show()
            return
        }
        val (til, input) = UiKit.textField(ctx, "List name (e.g. December offers)")
        AlertDialog.Builder(ctx)
            .setTitle("Save ${main.selectedContactIds.size} Contact(s) as List")
            .setView(til)
            .setPositiveButton("Save") { _, _ ->
                BrightSmsDbHelper.getInstance(ctx).createList(input.text?.toString().orEmpty(), main.selectedContactIds)
                    .onSuccess { Toast.makeText(ctx, "List saved.", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Error.", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
