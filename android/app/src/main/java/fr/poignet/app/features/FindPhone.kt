package fr.poignet.app.features

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import fr.poignet.app.PoignetApp
import fr.poignet.app.R
import fr.poignet.app.data.Journal
import fr.poignet.app.link.LinkService
import fr.poignet.core.RingState

/** « Faire sonner mon téléphone » : sonnerie d'alarme à plein volume (même en mode silencieux) + vibration. */
object FindPhone {
    private var player: MediaPlayer? = null
    private var savedVolume = -1
    private val handler = Handler(Looper.getMainLooper())
    private const val NOTIF_ID = 42
    val isRinging get() = player != null

    fun start(ctx: Context) {
        if (player != null) return
        val am = ctx.getSystemService(AudioManager::class.java)
        savedVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(ctx, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrElse { Journal.e("find", "lecture impossible", it); null }
        vibrator(ctx).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0))
        val stop = PendingIntent.getBroadcast(ctx, 0, Intent(ctx, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        ctx.getSystemService(NotificationManager::class.java).notify(
            NOTIF_ID,
            NotificationCompat.Builder(ctx, PoignetApp.CH_ALERTS)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Votre montre recherche ce téléphone")
                .setContentText("Touchez pour arrêter la sonnerie")
                .setContentIntent(stop).addAction(0, "Arrêter", stop).setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_MAX).build(),
        )
        handler.postDelayed({ stop(ctx) }, 90_000) // arrêt automatique
        LinkService.deliver(ctx, RingState(true))
        Journal.i("find", "le téléphone sonne")
    }

    fun stop(ctx: Context) {
        handler.removeCallbacksAndMessages(null)
        player?.runCatching { stop(); release() }
        player = null
        vibrator(ctx).cancel()
        if (savedVolume >= 0) runCatching { ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) }
        savedVolume = -1
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
        LinkService.deliver(ctx, RingState(false))
    }

    private fun vibrator(ctx: Context): Vibrator =
        if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)

    class StopReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stop(context)
    }
}
