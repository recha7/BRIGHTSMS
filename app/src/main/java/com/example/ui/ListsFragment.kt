package com.example.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.example.MainActivity
import com.example.R
import com.example.data.BrightSmsDbHelper
import com.example.data.NavIds
import com.example.data.SavedListWithMembers

class ListsFragment : Fragment() {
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

    private fun render() {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val main = activity as? MainActivity
        val optOuts = db.getOptOutPhones()
        content.removeAllViews()

        val head = UiKit.hRow(ctx, 0, 12)
        head.addView(UiKit.heading(ctx, "Saved Lists", 20f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(UiKit.primaryButton(ctx, "+ New List") { showCreateListDialog() })
        content.addView(head)

        val lists = db.getAllListsWithMembers()
        if (lists.isEmpty()) {
            val (c, inner) = UiKit.card(ctx, 18)
            inner.addView(UiKit.heading(ctx, "No saved lists yet", 16f))
            inner.addView(UiKit.body(ctx, "Group recurring audiences like VIP clients or monthly promos."))
            content.addView(c)
            return
        }

        lists.forEach { lm ->
            val ready = lm.members.count { it.consent && it.phone !in optOuts }
            val (card, inner) = UiKit.card(ctx)
            val top = UiKit.hRow(ctx)
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(UiKit.heading(ctx, lm.list.name, 16f))
            col.addView(UiKit.body(ctx, "${lm.members.size} member(s) · $ready ready to send", 12f))
            top.addView(col)
            top.addView(UiKit.pill(ctx, "$ready ready", UiKit.c(ctx, R.color.bright_green_container), UiKit.c(ctx, R.color.bright_green_on_container)))
            inner.addView(top)

            val btns = UiKit.hRow(ctx, 10, 0)
            btns.addView(UiKit.outlinedButton(ctx, "Members") { showMembersDialog(lm) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            btns.addView(UiKit.hSpace(ctx, 6))
            btns.addView(UiKit.outlinedButton(ctx, "Rename") { showRenameDialog(lm) })
            btns.addView(UiKit.hSpace(ctx, 6))
            btns.addView(UiKit.primaryButton(ctx, "Send") {
                main?.composeListId = lm.list.id
                main?.openTab(NavIds.COMPOSE)
            })
            inner.addView(btns)
            inner.addView(UiKit.space(ctx, 6))
            inner.addView(UiKit.outlinedButton(ctx, "Delete List", R.color.bright_red) {
                AlertDialog.Builder(ctx)
                    .setTitle("Delete \"${lm.list.name}\"?")
                    .setMessage("Contacts themselves are not deleted.")
                    .setPositiveButton("Delete") { _, _ -> db.deleteList(lm.list.id); render() }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
            content.addView(card)
        }
    }

    private fun showCreateListDialog() {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val main = activity as? MainActivity
        val (til, input) = UiKit.textField(ctx, "List name")
        AlertDialog.Builder(ctx)
            .setTitle("New Saved List")
            .setView(til)
            .setPositiveButton("Create") { _, _ ->
                db.createList(input.text?.toString().orEmpty(), main?.selectedContactIds ?: emptySet())
                    .onSuccess { render() }
                    .onFailure { Toast.makeText(ctx, it.message ?: "Error", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameDialog(lm: SavedListWithMembers) {
        val ctx = context ?: return
        val (til, input) = UiKit.textField(ctx, "New list name", lm.list.name)
        AlertDialog.Builder(ctx)
            .setTitle("Rename List")
            .setView(til)
            .setPositiveButton("Save") { _, _ ->
                BrightSmsDbHelper.getInstance(ctx).renameList(lm.list.id, input.text?.toString().orEmpty())
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMembersDialog(lm: SavedListWithMembers) {
        val ctx = context ?: return
        val db = BrightSmsDbHelper.getInstance(ctx)
        val allContacts = db.getAllContactsWithDetails()
        val existingIds = lm.members.map { it.id }.toSet()
        val checked = BooleanArray(allContacts.size) { allContacts[it].contact.id in existingIds }
        val labels = allContacts.map { "${it.contact.name.ifBlank { "(No name)" }} · ${it.contact.phone}" }.toTypedArray()

        AlertDialog.Builder(ctx)
            .setTitle("Members · ${lm.list.name}")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Save Members") { _, _ ->
                allContacts.forEachIndexed { idx, detail ->
                    val cid = detail.contact.id
                    if (checked[idx] && cid !in existingIds) db.addContactsToList(lm.list.id, setOf(cid))
                    if (!checked[idx] && cid in existingIds) db.removeContactFromList(lm.list.id, cid)
                }
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
