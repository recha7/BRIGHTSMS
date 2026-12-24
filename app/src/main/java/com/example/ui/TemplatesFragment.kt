package com.example.ui

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.example.MainActivity
import com.example.R
import com.example.data.BrightSmsDbHelper
import com.example.data.NavIds
import com.example.data.TemplateEntity
import com.example.util.SmsTextHelper

class TemplatesFragment : Fragment() {
    private lateinit var listContainer: LinearLayout
    private var query = ""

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
        val topRow = UiKit.hRow(ctx)
        topRow.addView(UiKit.heading(ctx, "Templates", 20f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(UiKit.primaryButton(ctx, "+ New") { showTemplateEditor(null) })
        header.addView(topRow)

        val (til, search) = UiKit.textField(ctx, "Search templates…", query)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                query = s?.toString().orEmpty()
                render()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        header.addView(til)
        root.addView(header)
        root.addView(UiKit.divider(ctx, 0))

        val scroll = ScrollView(ctx)
        listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 28))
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
        val main = activity as? MainActivity
        listContainer.removeAllViews()

        val templates = db.getAllTemplates().filter {
            query.isBlank() || it.title.contains(query, true) || it.messageText.contains(query, true)
        }
        if (templates.isEmpty()) {
            val (c, inner) = UiKit.card(ctx, 18)
            inner.addView(UiKit.heading(ctx, "No matching templates", 16f))
            inner.addView(UiKit.body(ctx, "Tap + New to create a reusable SMS message with {name} personalization."))
            listContainer.addView(c)
            return
        }

        templates.forEach { t ->
            val parts = SmsTextHelper.calculateSmsParts(SmsTextHelper.personalizeMessage(t.messageText, "Jane", true))
            val (card, inner) = UiKit.card(ctx)
            val top = UiKit.hRow(ctx)
            top.addView(UiKit.heading(ctx, t.title, 16f).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(UiKit.pill(ctx, "${parts.parts} pt(s) · ${parts.encoding}", UiKit.c(ctx, R.color.bright_green_container), UiKit.c(ctx, R.color.bright_green_on_container)))
            inner.addView(top)
            inner.addView(UiKit.body(ctx, t.messageText, 13f))

            val row1 = UiKit.hRow(ctx, 10, 4)
            row1.addView(UiKit.primaryButton(ctx, "Use") {
                main?.composeTemplateText = t.messageText
                main?.composeTemplateTitle = t.title
                main?.openTab(NavIds.COMPOSE)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            row1.addView(UiKit.hSpace(ctx, 6))
            row1.addView(UiKit.outlinedButton(ctx, "Edit") { showTemplateEditor(t) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row1.addView(UiKit.hSpace(ctx, 6))
            row1.addView(UiKit.outlinedButton(ctx, "Duplicate") {
                db.saveTemplate(0L, "${t.title} (Copy)", t.messageText)
                render()
            })
            inner.addView(row1)
            inner.addView(UiKit.outlinedButton(ctx, "Delete", R.color.bright_red) {
                AlertDialog.Builder(ctx)
                    .setTitle("Delete Template?")
                    .setMessage("Delete \"${t.title}\"? This cannot be undone.")
                    .setPositiveButton("Delete") { _, _ -> db.deleteTemplate(t.id); render() }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            listContainer.addView(card)
        }
    }

    private fun showTemplateEditor(existing: TemplateEntity?) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(ctx, 18), UiKit.dp(ctx, 8), UiKit.dp(ctx, 18), 0)
        }
        val (titleTil, titleEdit) = UiKit.textField(ctx, "Template title", existing?.title.orEmpty())
        val (bodyTil, bodyEdit) = UiKit.textField(ctx, "Message text", existing?.messageText.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 4)
        val counter = UiKit.mono(ctx, "", 12f, R.color.bright_green)

        fun updateCounter() {
            val info = SmsTextHelper.calculateSmsParts(SmsTextHelper.personalizeMessage(bodyEdit.text?.toString().orEmpty(), "Jane", true))
            counter.text = "${info.unitCount} chars · ${info.parts} part(s) · ${info.encoding} (incl. opt-out line)"
        }
        updateCounter()
        bodyEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateCounter()
            override fun afterTextChanged(s: Editable?) {}
        })

        box.addView(titleTil)
        box.addView(UiKit.space(ctx, 6))
        box.addView(UiKit.outlinedButton(ctx, "Insert {name}") {
            bodyEdit.text?.insert(bodyEdit.selectionStart.coerceAtLeast(0), "{name}")
        })
        box.addView(bodyTil)
        box.addView(UiKit.space(ctx, 6))
        box.addView(counter)

        AlertDialog.Builder(ctx)
            .setTitle(if (existing == null) "New Template" else "Edit Template")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                db.saveTemplate(existing?.id ?: 0L, titleEdit.text?.toString().orEmpty(), bodyEdit.text?.toString().orEmpty())
                    .onSuccess { render() }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Error", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
