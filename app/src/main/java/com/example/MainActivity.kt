package com.example

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import com.example.data.AppSettingsStore
import com.example.data.AuditType
import com.example.data.BrightSmsDbHelper
import com.example.data.NavIds
import com.example.data.NavItemConfig
import com.example.ui.ComposeFragment
import com.example.ui.ContactsFragment
import com.example.ui.HistoryFragment
import com.example.ui.HomeFragment
import com.example.ui.ListsFragment
import com.example.ui.PermissionsFragment
import com.example.ui.PinLockController
import com.example.ui.SettingsFragment
import com.example.ui.TemplatesFragment
import com.example.ui.UiKit
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigationrail.NavigationRailView
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private lateinit var toolbar: MaterialToolbar
    private var bottomNav: BottomNavigationView? = null
    private var navRail: NavigationRailView? = null

    private var currentTabId: String = NavIds.HOME
    private var wasInBackground: Boolean = false
    private val menuIdToNavId = mutableMapOf<Int, String>()
    private val overflowItems = mutableListOf<NavItemConfig>()

    // Shared cross-fragment selection / compose handoff state
    val selectedContactIds: MutableSet<Long> = mutableSetOf()
    var composeListId: Long? = null
    var composeTemplateText: String = ""
    var composeTemplateTitle: String = ""

    companion object {
        private const val STATE_TAB = "state_current_tab"
        private const val MORE_MENU_ID = 9999
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = AppSettingsStore.getInstance(this)
        AppCompatDelegate.setDefaultNightMode(
            if (prefs.getSettings().darkTheme) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        bottomNav = findViewById(R.id.bottomNav)
        navRail = findViewById(R.id.navRail)

        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MORE_MENU_ID -> {
                    showEditNavigationDialog()
                    true
                }
                else -> false
            }
        }

        if (savedInstanceState != null) {
            currentTabId = savedInstanceState.getString(STATE_TAB, NavIds.HOME)
        }

        rebuildNavigation()
        openTab(currentTabId)

        // Lock immediately on cold start if PIN is enabled
        PinLockController.showIfNeeded(this) {}
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, currentTabId)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            wasInBackground = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (wasInBackground) {
            wasInBackground = false
            PinLockController.showIfNeeded(this) {}
        }
    }

    fun openTab(tabId: String) {
        val layout = AppSettingsStore.getInstance(this).getNavLayout()
        val cfg = layout.firstOrNull { it.id == tabId }
        currentTabId = tabId
        toolbar.title = cfg?.label ?: getString(R.string.app_name)

        val fragment: Fragment = when (tabId) {
            NavIds.HOME -> HomeFragment()
            NavIds.CONTACTS -> ContactsFragment()
            NavIds.LISTS -> ListsFragment()
            NavIds.TEMPLATES -> TemplatesFragment()
            NavIds.COMPOSE -> ComposeFragment()
            NavIds.HISTORY -> HistoryFragment()
            NavIds.PERMISSIONS -> PermissionsFragment()
            NavIds.SETTINGS -> SettingsFragment()
            else -> HomeFragment()
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment, tabId)
            .commitAllowingStateLoss()

        syncNavSelection(tabId)
    }

    private fun syncNavSelection(tabId: String) {
        val matchId = menuIdToNavId.entries.firstOrNull { it.value == tabId }?.key ?: return
        bottomNav?.let { bn ->
            bn.setOnItemSelectedListener(null)
            if (bn.menu.findItem(matchId) != null) bn.selectedItemId = matchId
            attachBottomNavListener(bn)
        }
        navRail?.let { nr ->
            nr.setOnItemSelectedListener(null)
            if (nr.menu.findItem(matchId) != null) nr.selectedItemId = matchId
            attachRailListener(nr)
        }
    }

    private fun rebuildNavigation() {
        val layout = AppSettingsStore.getInstance(this).getNavLayout()
        val visibleOrdered = layout
            .filter { it.visible || it.id == NavIds.SETTINGS }
            .sortedWith(compareByDescending<NavItemConfig> { it.pinned }.thenBy { it.order })

        menuIdToNavId.clear()
        overflowItems.clear()

        // Ensure Settings is always present directly or in More
        val isTabletRail = navRail != null
        val maxPrimary = if (isTabletRail) 7 else 4

        val menu = bottomNav?.menu ?: navRail?.menu ?: return
        menu.clear()

        val shownDirectly = if (visibleOrdered.size <= (if (isTabletRail) 7 else 5)) {
            visibleOrdered
        } else {
            val head = visibleOrdered.take(maxPrimary).toMutableList()
            val tail = visibleOrdered.drop(maxPrimary).toMutableList()
            overflowItems.addAll(tail)
            head
        }

        shownDirectly.forEachIndexed { idx, item ->
            val mId = idx + 1
            menuIdToNavId[mId] = item.id
            menu.add(Menu.NONE, mId, idx, item.label).setIcon(iconForNav(item.id))
        }

        if (overflowItems.isNotEmpty()) {
            menu.add(Menu.NONE, MORE_MENU_ID, shownDirectly.size, "More").setIcon(R.drawable.ic_nav_more)
        }

        // Toolbar action shortcut to customize navigation
        toolbar.menu.clear()
        toolbar.menu.add(Menu.NONE, MORE_MENU_ID, 0, "Edit Nav")
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)

        bottomNav?.let { attachBottomNavListener(it) }
        navRail?.let { attachRailListener(it) }
        syncNavSelection(currentTabId)
    }

    private fun attachBottomNavListener(bn: BottomNavigationView) {
        bn.setOnItemSelectedListener { item -> handleNavItemClick(item.itemId, bn) }
    }

    private fun attachRailListener(nr: NavigationRailView) {
        nr.setOnItemSelectedListener { item -> handleNavItemClick(item.itemId, nr) }
    }

    private fun handleNavItemClick(itemId: Int, anchor: View): Boolean {
        if (itemId == MORE_MENU_ID) {
            showOverflowMenu(anchor)
            return false
        }
        val target = menuIdToNavId[itemId] ?: return false
        openTab(target)
        return true
    }

    private fun showOverflowMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        overflowItems.forEachIndexed { idx, cfg ->
            popup.menu.add(Menu.NONE, idx + 1, idx, cfg.label)
        }
        val editId = overflowItems.size + 10
        popup.menu.add(Menu.NONE, editId, overflowItems.size + 1, "Edit Navigation…")
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == editId) {
                showEditNavigationDialog()
            } else {
                val chosen = overflowItems.getOrNull(item.itemId - 1)
                if (chosen != null) openTab(chosen.id)
            }
            true
        }
        popup.show()
    }

    fun showEditNavigationDialog() {
        val prefs = AppSettingsStore.getInstance(this)
        val working = prefs.getNavLayout().toMutableList()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(UiKit.dp(this@MainActivity, 14), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 14), UiKit.dp(this@MainActivity, 8))
        }
        scroll.addView(container)

        fun rebuildEditor() {
            container.removeAllViews()
            container.addView(UiKit.body(this, "Pin items to keep them on the bar. Rename, hide, or reorder items. Settings always stays reachable.", 12f))
            container.addView(UiKit.space(this, 8))

            working.forEachIndexed { idx, item ->
                val isSettings = item.id == NavIds.SETTINGS
                val (card, inner) = UiKit.card(this, 10)

                val top = UiKit.hRow(this)
                top.addView(UiKit.heading(this, item.label, 14f).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                top.addView(UiKit.outlinedButton(this, "Rename") {
                    val (til, edit) = UiKit.textField(this, "Label", item.label)
                    AlertDialog.Builder(this)
                        .setTitle("Rename \"${item.label}\"")
                        .setView(til)
                        .setPositiveButton("Apply") { _, _ ->
                            val newLabel = edit.text?.toString()?.trim().orEmpty()
                            if (newLabel.isNotEmpty()) {
                                working[idx] = item.copy(label = newLabel.take(18))
                                rebuildEditor()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                })
                inner.addView(top)

                val toggles = UiKit.hRow(this, 4, 4)
                toggles.addView(SwitchMaterial(this).apply {
                    text = if (isSettings) "Always shown" else "Visible"
                    isChecked = if (isSettings) true else item.visible
                    isEnabled = !isSettings
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnCheckedChangeListener { _, checked -> working[idx] = working[idx].copy(visible = checked) }
                })
                toggles.addView(SwitchMaterial(this).apply {
                    text = "Pin"
                    isChecked = item.pinned
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnCheckedChangeListener { _, checked -> working[idx] = working[idx].copy(pinned = checked) }
                })
                inner.addView(toggles)

                val orderRow = UiKit.hRow(this, 2, 0)
                orderRow.addView(UiKit.outlinedButton(this, "Move Up") {
                    if (idx > 0) {
                        val tmp = working[idx - 1]
                        working[idx - 1] = working[idx]
                        working[idx] = tmp
                        rebuildEditor()
                    }
                }.apply { isEnabled = idx > 0 })
                orderRow.addView(UiKit.hSpace(this, 8))
                orderRow.addView(UiKit.outlinedButton(this, "Move Down") {
                    if (idx < working.lastIndex) {
                        val tmp = working[idx + 1]
                        working[idx + 1] = working[idx]
                        working[idx] = tmp
                        rebuildEditor()
                    }
                }.apply { isEnabled = idx < working.lastIndex })
                inner.addView(orderRow)

                container.addView(card)
            }
        }

        rebuildEditor()

        AlertDialog.Builder(this)
            .setTitle("Edit Navigation")
            .setView(scroll)
            .setPositiveButton("Save Layout") { _, _ ->
                prefs.saveNavLayout(working)
                BrightSmsDbHelper.getInstance(this).logAuditEvent(AuditType.EDIT, "Navigation layout saved")
                rebuildNavigation()
                openTab(currentTabId)
                Toast.makeText(this, "Navigation layout saved.", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Reset Default") { _, _ ->
                prefs.resetNavLayout()
                BrightSmsDbHelper.getInstance(this).logAuditEvent(AuditType.EDIT, "Navigation reset to default")
                rebuildNavigation()
                openTab(currentTabId)
                Toast.makeText(this, "Navigation reset to default.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun iconForNav(id: String): Int = when (id) {
        NavIds.HOME -> R.drawable.ic_nav_home
        NavIds.CONTACTS -> R.drawable.ic_nav_contacts
        NavIds.LISTS -> R.drawable.ic_nav_lists
        NavIds.TEMPLATES -> R.drawable.ic_nav_templates
        NavIds.COMPOSE -> R.drawable.ic_nav_compose
        NavIds.HISTORY -> R.drawable.ic_nav_history
        NavIds.PERMISSIONS -> R.drawable.ic_nav_permissions
        NavIds.SETTINGS -> R.drawable.ic_nav_settings
        else -> R.drawable.ic_nav_home
    }
}
