package com.example.ui.qr

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Camera
import android.os.Bundle
import android.view.SurfaceHolder
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.databinding.ActivityQrScannerBinding
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * API-19-compatible Camera1 + ZXing QR scanner (works on Android 4.4.4 through latest Android).
 * Always offers a manual Paste Text fallback so no device is ever stuck.
 */
@Suppress("DEPRECATION")
class QrScannerActivity : AppCompatActivity(), SurfaceHolder.Callback, Camera.PreviewCallback {
    companion object {
        const val EXTRA_QR_RESULT = "extra_qr_result"
    }

    private lateinit var binding: ActivityQrScannerBinding
    private var camera: Camera? = null
    private val reader = MultiFormatReader()
    private var decoded = false
    private var lastScanTime = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQrScannerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnCloseQr.setOnClickListener {
            setResult(Activity.RESULT_CANCELED)
            finish()
        }
        binding.btnPasteQr.setOnClickListener { showManualPasteDialog() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            binding.qrStatusText.text = "Camera permission not granted. Tap Paste Text to enter a number or vCard."
            return
        }

        binding.cameraPreview.holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
        try {
            val cam = Camera.open()
            camera = cam
            cam.setDisplayOrientation(90)
            cam.setPreviewDisplay(holder)
            cam.setPreviewCallback(this)
            cam.parameters?.let { params ->
                if (params.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true) {
                    params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                    cam.parameters = params
                }
            }
            cam.startPreview()
        } catch (_: Exception) {
            binding.qrStatusText.text = "Camera unavailable on this device. Tap Paste Text instead."
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        releaseCamera()
    }

    override fun onPreviewFrame(data: ByteArray?, camera: Camera?) {
        if (decoded || data == null || camera == null) return
        val now = System.currentTimeMillis()
        if (now - lastScanTime < 220L) return
        lastScanTime = now

        try {
            val size = camera.parameters.previewSize
            val source = PlanarYUVLuminanceSource(data, size.width, size.height, 0, 0, size.width, size.height, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val result = reader.decodeWithState(bitmap)
            if (!result.text.isNullOrBlank()) {
                decoded = true
                returnResult(result.text)
            }
        } catch (_: Exception) {
            // No QR in this frame; continue scanning
        } finally {
            reader.reset()
        }
    }

    private fun showManualPasteDialog() {
        val input = EditText(this).apply {
            hint = "Phone number (+2547...) or BEGIN:VCARD text"
            minLines = 3
        }
        AlertDialog.Builder(this)
            .setTitle("Paste Phone or vCard")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) returnResult(text)
                else Toast.makeText(this, "Enter a phone number or vCard text.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun returnResult(text: String) {
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_QR_RESULT, text))
        finish()
    }

    private fun releaseCamera() {
        try {
            camera?.setPreviewCallback(null)
            camera?.stopPreview()
            camera?.release()
        } catch (_: Exception) {
        } finally {
            camera = null
        }
    }

    override fun onPause() {
        releaseCamera()
        super.onPause()
    }
}
