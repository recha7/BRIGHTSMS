package com.example.ui

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.R
import com.example.util.SmsHandoffHelper

class PermissionsFragment : Fragment() {
    private lateinit var content: LinearLayout

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Toast.makeText(
            context,
            if (granted) "Permission granted." else "Permission denied. Open App Settings to change later.",
            Toast.LENGTH_SHORT
        ).show()
        render()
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
        content.removeAllViews()

        content.addView(UiKit.heading(ctx, "Permissions & Access", 20f))
        content.addView(UiKit.body(
            ctx,
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                "Android ${Build.VERSION.RELEASE} grants permissions at install time. All permissions below are shown for transparency."
            } else {
                "Bright SMS requests each permission only when needed and works safely when refused."
            }
        ))
        content.addView(UiKit.space(ctx, 8))
        content.addView(UiKit.outlinedButton(ctx, "Open Android App Settings") { SmsHandoffHelper.openAppSettings(ctx) })
        content.addView(UiKit.space(ctx, 10))

        val items = listOf(
            PermSpec("Send SMS", Manifest.permission.SEND_SMS, "Required for Automatic background SIM queue. If refused, use Assisted mode.", true),
            PermSpec("Receive SMS", Manifest.permission.RECEIVE_SMS, "Detects incoming replies and automatically adds STOP to your permanent opt-out list.", true),
            PermSpec("Read SMS (Optional)", Manifest.permission.READ_SMS, "Scans older inbox messages for STOP replies. Nothing is edited or deleted.", true),
            PermSpec("Contacts (Optional)", Manifest.permission.READ_CONTACTS, "Bulk-imports phone contacts. If refused, use CSV, manual entry, QR, or single picker.", true),
            PermSpec("Camera (Optional)", Manifest.permission.CAMERA, "Scans QR codes containing phone numbers or vCards. Paste fallback works without camera.", true),
            PermSpec("Phone State (SIM)", Manifest.permission.READ_PHONE_STATE, "Lists dual-SIM slots on Android 5.1+. If refused, the default SIM is used.", true),
            PermSpec(
                "Notifications",
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null,
                "Shows queue progress and STOP reply alerts on Android 13+.",
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            )
        )

        items.forEach { spec ->
            val granted = spec.permission == null ||
                ContextCompat.checkSelfPermission(ctx, spec.permission) == PackageManager.PERMISSION_GRANTED
            addPermCard(
                title = spec.title,
                statusText = when {
                    spec.permission == null -> "Not required"
                    granted -> "Granted"
                    else -> "Denied"
                },
                isOk = granted,
                description = spec.description,
                showRequest = spec.canRequest && spec.permission != null && !granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M,
                onRequest = { spec.permission?.let { permLauncher.launch(it) } }
            )
        }

        // Exact Alarms (Android 12+)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val exactOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am?.canScheduleExactAlarms() == true else true
        addPermCard(
            title = "Exact Alarms (Scheduling)",
            statusText = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> "Built-in"
                exactOk -> "Allowed"
                else -> "Approximate only"
            },
            isOk = exactOk,
            description = "Fires scheduled campaigns at the exact minute on Android 12+. Falls back safely to inexact alarms if disabled.",
            showRequest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !exactOk,
            onRequest = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:${ctx.packageName}")
                    }
                    runCatching { startActivity(intent) }
                }
            }
        )

        // Boot Completed (install-time normal permission)
        val bootOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECEIVE_BOOT_COMPLETED) == PackageManager.PERMISSION_GRANTED
        addPermCard(
            title = "Run After Restart",
            statusText = if (bootOk) "Granted" else "Unavailable",
            isOk = bootOk,
            description = "Re-arms scheduled alarms and checks interrupted queues safely after a phone restart.",
            showRequest = false,
            onRequest = {}
        )

        val (tipCard, tipInner) = UiKit.card(ctx, 12, R.color.bright_teal)
        tipInner.addView(UiKit.heading(ctx, "Side-loaded APK Tip (Android 13–15)", 13f, R.color.bright_teal))
        tipInner.addView(UiKit.body(
            ctx,
            "If SMS switches are grayed out after installing the APK directly, open App Settings → tap the three dots (⋮) → Allow restricted settings. On Samsung devices also set Battery to Unrestricted.",
            12f
        ))
        content.addView(tipCard)
    }

    private fun addPermCard(
        title: String,
        statusText: String,
        isOk: Boolean,
        description: String,
        showRequest: Boolean,
        onRequest: () -> Unit
    ) {
        val ctx = context ?: return
        val (card, inner) = UiKit.card(ctx, 12)
        val top = UiKit.hRow(ctx)
        top.addView(UiKit.heading(ctx, title, 14f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(UiKit.pill(
            ctx,
            statusText,
            UiKit.c(ctx, if (isOk) R.color.bright_green_container else R.color.bright_red_container),
            UiKit.c(ctx, if (isOk) R.color.bright_green_on_container else R.color.bright_red_on_container)
        ))
        inner.addView(top)
        inner.addView(UiKit.body(ctx, description, 12f))
        if (showRequest) {
            inner.addView(UiKit.space(ctx, 6))
            inner.addView(UiKit.primaryButton(ctx, "Request Permission") { onRequest() })
        }
        content.addView(card)
    }

    private data class PermSpec(
        val title: String,
        val permission: String?,
        val description: String,
        val canRequest: Boolean
    )
}
