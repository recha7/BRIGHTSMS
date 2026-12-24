package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.util.SmsTextHelper
import org.json.JSONArray
import org.json.JSONObject

data class AppSettings(
    val automationEnabled: Boolean = true,
    val sendMode: String = SendMode.AUTO,
    val dailyCapParts: Int = 100,
    val paceSeconds: Int = 60,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 7,
    val autoResumeAfterRestart: Boolean = false,
    val defaultSubscriptionId: Int = -1,
    val includeOptOutFooter: Boolean = true,
    val optOutFooterText: String = SmsTextHelper.DEFAULT_OPT_OUT_LINE,
    val testPhoneNumber: String = "",
    val appLockEnabled: Boolean = false,
    val pinHash: String = "",
    val pinSalt: String = "",
    val biometricEnabled: Boolean = false,
    val lastBackupLabel: String = "",
    val darkTheme: Boolean = false
) {
    val hasPinConfigured: Boolean get() = pinHash.isNotEmpty() && pinSalt.isNotEmpty()
}

class AppSettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("bright_sms_v11_prefs", Context.MODE_PRIVATE)

    companion object {
        @Volatile
        private var INSTANCE: AppSettingsStore? = null

        fun getInstance(context: Context): AppSettingsStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppSettingsStore(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    fun getSettings(): AppSettings = AppSettings(
        automationEnabled = prefs.getBoolean("automation_enabled", true),
        sendMode = prefs.getString("send_mode", SendMode.AUTO) ?: SendMode.AUTO,
        dailyCapParts = prefs.getInt("daily_cap_parts", 100).coerceIn(1, 1000),
        paceSeconds = prefs.getInt("pace_seconds", 60).coerceIn(1, 3600),
        quietHoursEnabled = prefs.getBoolean("quiet_hours_enabled", false),
        quietStartHour = prefs.getInt("quiet_start_hour", 22).coerceIn(0, 23),
        quietEndHour = prefs.getInt("quiet_end_hour", 7).coerceIn(0, 23),
        autoResumeAfterRestart = prefs.getBoolean("auto_resume_after_restart", false),
        defaultSubscriptionId = prefs.getInt("default_sub_id", -1),
        includeOptOutFooter = prefs.getBoolean("include_opt_out", true),
        optOutFooterText = prefs.getString("opt_out_text", SmsTextHelper.DEFAULT_OPT_OUT_LINE)
            ?: SmsTextHelper.DEFAULT_OPT_OUT_LINE,
        testPhoneNumber = prefs.getString("test_phone", "") ?: "",
        appLockEnabled = prefs.getBoolean("app_lock_enabled", false),
        pinHash = prefs.getString("pin_hash", "") ?: "",
        pinSalt = prefs.getString("pin_salt", "") ?: "",
        biometricEnabled = prefs.getBoolean("biometric_enabled", false),
        lastBackupLabel = prefs.getString("last_backup_label", "") ?: "",
        darkTheme = prefs.getBoolean("dark_theme", false)
    )

    fun setAutomationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("automation_enabled", enabled).apply()
    }

    fun setSendMode(mode: String) {
        prefs.edit().putString("send_mode", mode).apply()
    }

    fun setDailyCap(parts: Int) {
        prefs.edit().putInt("daily_cap_parts", parts.coerceIn(1, 1000)).apply()
    }

    fun setPaceSeconds(seconds: Int) {
        prefs.edit().putInt("pace_seconds", seconds.coerceIn(1, 3600)).apply()
    }

    fun setQuietHours(enabled: Boolean, startHour: Int, endHour: Int) {
        prefs.edit()
            .putBoolean("quiet_hours_enabled", enabled)
            .putInt("quiet_start_hour", startHour.coerceIn(0, 23))
            .putInt("quiet_end_hour", endHour.coerceIn(0, 23))
            .apply()
    }

    fun setAutoResume(enabled: Boolean) {
        prefs.edit().putBoolean("auto_resume_after_restart", enabled).apply()
    }

    fun setDefaultSubscriptionId(subId: Int) {
        prefs.edit().putInt("default_sub_id", subId).apply()
    }

    fun setOptOutFooter(include: Boolean, text: String) {
        prefs.edit()
            .putBoolean("include_opt_out", include)
            .putString("opt_out_text", text.trim().ifEmpty { SmsTextHelper.DEFAULT_OPT_OUT_LINE })
            .apply()
    }

    fun setTestPhone(phone: String) {
        prefs.edit().putString("test_phone", phone.trim()).apply()
    }

    fun setPin(hash: String, salt: String, enabled: Boolean) {
        prefs.edit()
            .putString("pin_hash", hash)
            .putString("pin_salt", salt)
            .putBoolean("app_lock_enabled", enabled)
            .apply()
    }

    fun setAppLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("app_lock_enabled", enabled).apply()
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("biometric_enabled", enabled).apply()
    }

    fun setLastBackupLabel(label: String) {
        prefs.edit().putString("last_backup_label", label).apply()
    }

    fun setDarkTheme(enabled: Boolean) {
        prefs.edit().putBoolean("dark_theme", enabled).apply()
    }

    // --- Customizable Navigation Layout ---

    fun getNavLayout(): List<NavItemConfig> {
        val raw = prefs.getString("nav_layout_json", null) ?: return NavIds.defaultLayout()
        return try {
            val arr = JSONArray(raw)
            val defaults = NavIds.defaultLayout().associateBy { it.id }
            val loaded = mutableListOf<NavItemConfig>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (!defaults.containsKey(id)) continue
                loaded.add(
                    NavItemConfig(
                        id = id,
                        label = o.optString("label", defaults[id]!!.label).ifBlank { defaults[id]!!.label },
                        visible = if (id == NavIds.SETTINGS) true else o.optBoolean("visible", true),
                        pinned = o.optBoolean("pinned", defaults[id]!!.pinned),
                        order = o.optInt("order", i)
                    )
                )
            }
            // Guarantee every known destination exists and Settings is always reachable
            defaults.values.forEach { d ->
                if (loaded.none { it.id == d.id }) loaded.add(d.copy(order = loaded.size))
            }
            loaded.sortedBy { it.order }
        } catch (_: Exception) {
            NavIds.defaultLayout()
        }
    }

    fun saveNavLayout(items: List<NavItemConfig>) {
        val arr = JSONArray()
        items.forEachIndexed { idx, item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("label", item.label.trim().ifBlank { item.id.replaceFirstChar { it.uppercase() } })
                put("visible", if (item.id == NavIds.SETTINGS) true else item.visible)
                put("pinned", item.pinned)
                put("order", idx)
            })
        }
        prefs.edit().putString("nav_layout_json", arr.toString()).apply()
    }

    fun resetNavLayout() {
        prefs.edit().remove("nav_layout_json").apply()
    }
}
