package fr.poignet.app.features

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import fr.poignet.app.PoignetApp
import fr.poignet.app.R
import fr.poignet.app.data.Journal
import fr.poignet.app.link.LinkService
import fr.poignet.core.B64
import fr.poignet.core.CameraCmd
import fr.poignet.core.CameraState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Télécommande photo : la montre affiche un aperçu basse résolution (~1 image/s) et déclenche
 * l'obturateur (avec retardateur). Android interdit l'usage de la caméra en arrière-plan :
 * cette activité doit être au premier plan sur le téléphone.
 */
class CameraRemoteActivity : ComponentActivity() {
    private var capture: ImageCapture? = null
    private var lens = CameraSelector.DEFAULT_BACK_CAMERA
    private var lastFrame = 0L
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private lateinit var previewView: PreviewView
    private lateinit var countdown: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        previewView = PreviewView(this)
        countdown = TextView(this).apply { textSize = 72f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER }
        setContentView(FrameLayout(this).apply { addView(previewView); addView(countdown) })
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            LinkService.deliver(this, CameraState("error", msg = "Autorisation Appareil photo manquante sur le téléphone"))
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        } else bind()
        lifecycleScope.launch { commands.collect { handle(it) } }
        active = true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) bind()
    }

    private fun bind() {
        lifecycleScope.launch {
            val provider = ProcessCameraProvider.awaitInstance(this@CameraRemoteActivity)
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(analysisExecutor) { img ->
                val now = System.currentTimeMillis()
                if (now - lastFrame >= 1000) {
                    lastFrame = now
                    runCatching {
                        val bmp = img.toBitmap()
                        val rotated = android.graphics.Matrix().apply { postRotate(img.imageInfo.rotationDegrees.toFloat()) }
                        val full = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, rotated, true)
                        val w = 160
                        val small = Bitmap.createScaledBitmap(full, w, w * full.height / full.width, true)
                        val out = ByteArrayOutputStream()
                        small.compress(Bitmap.CompressFormat.JPEG, 45, out)
                        LinkService.deliver(this@CameraRemoteActivity, CameraState("open", frame = B64.encode(out.toByteArray())))
                    }
                }
                img.close()
            }
            runCatching {
                provider.unbindAll()
                provider.bindToLifecycle(this@CameraRemoteActivity, lens, preview, capture, analysis)
                LinkService.deliver(this@CameraRemoteActivity, CameraState("open"))
            }.onFailure { Journal.e("photo", "caméra indisponible", it); LinkService.deliver(this@CameraRemoteActivity, CameraState("error", msg = "Caméra indisponible")) }
        }
    }

    private fun handle(c: CameraCmd) {
        when (c.cmd) {
            "shutter" -> {
                val delay = (c.v ?: 0).coerceIn(0, 10)
                if (delay == 0) shoot() else object : CountDownTimer(delay * 1000L, 1000) {
                    override fun onTick(left: Long) { countdown.text = ((left + 999) / 1000).toString() }
                    override fun onFinish() { countdown.text = ""; shoot() }
                }.start()
            }
            "flip" -> {
                lens = if (lens == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                bind()
            }
            "close" -> finish()
        }
    }

    private fun shoot() {
        val cap = capture ?: return
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "Poignet_${System.currentTimeMillis()}.jpg")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Poignet")
        }
        val opts = ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        cap.takePicture(opts, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                Journal.i("photo", "photo enregistrée dans Images/Poignet")
                LinkService.deliver(this@CameraRemoteActivity, CameraState("captured"))
            }
            override fun onError(exception: ImageCaptureException) {
                LinkService.deliver(this@CameraRemoteActivity, CameraState("error", msg = "Échec de la prise de vue"))
            }
        })
    }

    override fun onDestroy() {
        active = false
        analysisExecutor.shutdown()
        LinkService.deliver(this, CameraState("closed"))
        super.onDestroy()
    }

    companion object {
        val commands = MutableSharedFlow<CameraCmd>(extraBufferCapacity = 8)
        @Volatile var active = false
            private set

        /** Ouvre la télécommande ; si Android bloque l'ouverture en arrière-plan, propose une notification. */
        fun open(ctx: Context) {
            val intent = Intent(ctx, CameraRemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (active) return
            if (Settings.canDrawOverlays(ctx)) {
                runCatching { ctx.startActivity(intent); return }
            }
            val pi = PendingIntent.getActivity(ctx, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            ctx.getSystemService(NotificationManager::class.java).notify(
                43,
                NotificationCompat.Builder(ctx, PoignetApp.CH_ALERTS).setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Appareil photo à distance").setContentText("Touchez pour ouvrir l'appareil photo commandé par la montre")
                    .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setFullScreenIntent(pi, false).build(),
            )
            LinkService.deliver(ctx, CameraState("needs_user", msg = "Déverrouillez le téléphone et touchez la notification"))
        }
    }
}
