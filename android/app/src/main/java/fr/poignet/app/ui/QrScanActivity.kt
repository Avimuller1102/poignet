package fr.poignet.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.TextView
import android.view.Gravity
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import fr.poignet.core.PairingPayload
import java.util.concurrent.Executors

/** Lecture du QR code de jumelage affiché par la montre (ZXing, entièrement hors ligne). */
class QrScanActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true))
    }
    @Volatile private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preview = PreviewView(this)
        val hint = TextView(this).apply {
            text = "Visez le QR code affiché par Poignet sur la montre"
            setTextColor(0xFFFFFFFF.toInt()); setBackgroundColor(0x99000000.toInt()); setPadding(32, 32, 32, 32)
            gravity = Gravity.CENTER
        }
        setContentView(FrameLayout(this).apply {
            addView(preview)
            addView(hint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        })
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        }
        lifecycleScope.launch {
            val provider = ProcessCameraProvider.awaitInstance(this@QrScanActivity)
            val p = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { img ->
                if (!done) runCatching {
                    val plane = img.planes[0]
                    val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
                    val src = PlanarYUVLuminanceSource(bytes, plane.rowStride, img.height, 0, 0, img.width, img.height, false)
                    val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text
                    if (PairingPayload.parse(text) != null) {
                        done = true
                        setResult(RESULT_OK, Intent().putExtra(EXTRA, text))
                        finish()
                    }
                }
                reader.reset()
                img.close()
            }
            runCatching { provider.unbindAll(); provider.bindToLifecycle(this@QrScanActivity, CameraSelector.DEFAULT_BACK_CAMERA, p, analysis) }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) finish() else recreate()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object { const val EXTRA = "qr" }
}
