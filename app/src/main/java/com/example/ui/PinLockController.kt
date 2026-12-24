package com.example.ui

import android.app.Dialog
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.example.data.AppSettingsStore
import com.example.util.SecurityAndBackupHelper
import com.google.android.material.textfield.TextInputEditText

/**
 * Full-screen non-cancelable PIN lock overlay with optional Fingerprint/Biometric unlock on API 23+.
 * Triggered on cold start AND automatically when returning from background (onResume after onStop).
 */
object PinLockController {
    private var activeDialog: Dialog? = null

    fun isBiometricReady(activity: FragmentActivity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return try {
            BiometricManager.from(activity).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    fun showIfNeeded(activity: FragmentActivity, onUnlocked: () -> Unit) {
        val settings = AppSettingsStore.getInstance(activity).getSettings()
        if (!settings.appLockEnabled || !settings.hasPinConfigured) return
        if (activeDialog?.isShowing == true) return

        val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen)
        dialog.setCancelable(false)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(UiKit.c(activity, R.color.bright_surface))
            setPadding(UiKit.dp(activity, 28), UiKit.dp(activity, 32), UiKit.dp(activity, 28), UiKit.dp(activity, 32))
        }

        root.addView(UiKit.heading(activity, "Bright SMS Locked", 24f, R.color.bright_green))
        root.addView(UiKit.body(activity, "Enter your PIN to continue."))
        root.addView(UiKit.space(activity, 18))

        val (til, input) = UiKit.textField(
            activity,
            "PIN (4–8 digits)",
            "",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        root.addView(til)

        val errorLabel = TextView(activity).apply {
            setTextColor(UiKit.c(activity, R.color.bright_red))
            textSize = 13f
            setPadding(0, UiKit.dp(activity, 6), 0, UiKit.dp(activity, 10))
        }
        root.addView(errorLabel)

        root.addView(UiKit.primaryButton(activity, "Unlock") {
            val entered = input.text?.toString().orEmpty()
            if (SecurityAndBackupHelper.verifyPin(entered, settings.pinHash, settings.pinSalt)) {
                dialog.dismiss()
                activeDialog = null
                onUnlocked()
            } else {
                errorLabel.text = "Incorrect PIN. Try again."
                input.setText("")
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })

        if (settings.biometricEnabled && isBiometricReady(activity)) {
            root.addView(UiKit.space(activity, 10))
            root.addView(UiKit.outlinedButton(activity, "Use Fingerprint / Biometric") {
                launchBiometric(activity) {
                    dialog.dismiss()
                    activeDialog = null
                    onUnlocked()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }

        dialog.setContentView(root)
        activeDialog = dialog
        dialog.show()
    }

    private fun launchBiometric(activity: FragmentActivity, onSuccess: () -> Unit) {
        try {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        onSuccess()
                    }
                }
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Bright SMS")
                .setSubtitle("Verify to access contacts and campaigns")
                .setNegativeButtonText("Use PIN")
                .build()
            prompt.authenticate(info)
        } catch (_: Exception) {
            // Safe no-op; PIN remains available
        }
    }
}
