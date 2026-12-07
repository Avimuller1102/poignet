package fr.poignet.app.features

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import fr.poignet.app.data.Journal
import fr.poignet.app.notif.NotificationBridge
import fr.poignet.core.MediaCmd
import fr.poignet.core.MediaState
import kotlin.math.roundToInt

/** Télécommande multimédia : lecture/pause, piste suivante/précédente, volume (Couronne Digital Crown). */
class MediaBridge(private val ctx: Context, private val emit: (MediaState) -> Unit) {
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var last: MediaState? = null
    private val debounce = Runnable { publish() }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> attach(list?.firstOrNull()) }

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = schedule()
        override fun onMetadataChanged(metadata: MediaMetadata?) = schedule()
        override fun onSessionDestroyed() = attach(null)
    }

    fun start() {
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, NotificationBridge.component(ctx), main)
            attach(msm.getActiveSessions(NotificationBridge.component(ctx)).firstOrNull())
        } catch (e: SecurityException) {
            Journal.w("media", "accès aux notifications requis pour la télécommande")
        }
    }

    fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        controller?.unregisterCallback(cb)
        controller = null
    }

    private fun attach(c: MediaController?) {
        if (c?.sessionToken == controller?.sessionToken) return
        controller?.unregisterCallback(cb)
        controller = c
        c?.registerCallback(cb, main)
        schedule()
    }

    private fun schedule() {
        main.removeCallbacks(debounce)
        main.postDelayed(debounce, 300)
    }

    fun current(): MediaState {
        val c = controller ?: return MediaState(on = false, vol = volume())
        val md = c.metadata
        val appLabel = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(c.packageName, 0)).toString() }.getOrDefault(c.packageName)
        return MediaState(
            on = true, app = appLabel,
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().take(120),
            artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty().take(120),
            playing = c.playbackState?.state == PlaybackState.STATE_PLAYING,
            vol = volume(),
        )
    }

    private fun volume(): Float {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    private fun publish() {
        val s = current()
        if (s != last) { last = s; emit(s) }
    }

    fun handle(cmd: MediaCmd) {
        val t = controller?.transportControls
        when (cmd.cmd) {
            "play" -> t?.play() ?: key(KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> t?.pause() ?: key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "toggle" -> if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) t?.pause() else t?.play() ?: key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> t?.skipToNext() ?: key(KeyEvent.KEYCODE_MEDIA_NEXT)
            "prev" -> t?.skipToPrevious() ?: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "vol" -> cmd.v?.let { v ->
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (v.coerceIn(0f, 1f) * max).roundToInt(), 0)
            }
            "volup" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            "voldown" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
        }
        schedule()
    }

    private fun key(code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
