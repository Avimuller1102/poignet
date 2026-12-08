package fr.poignet.app.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import fr.poignet.app.PoignetApp
import fr.poignet.app.data.Journal
import fr.poignet.app.notif.NotificationBridge
import fr.poignet.core.B64
import fr.poignet.core.CallEvent
import fr.poignet.core.CallLogItem
import java.io.ByteArrayOutputStream

private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

/**
 * Surveille les appels téléphoniques (réseau mobile) et les signale à la montre.
 * Limite Android : une application tierce ne peut PAS capter ni injecter l'audio d'un appel GSM
 * (sources VOICE_CALL/VOICE_DOWNLINK réservées aux apps système). La montre sert donc
 * de télécommande d'appel ; la conversation se fait sur le téléphone ou ses écouteurs Bluetooth.
 */
class CallMonitor(private val ctx: Context, private val emit: (CallEvent) -> Unit, private val onLogChanged: () -> Unit) {
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    private var lastState = TelephonyManager.CALL_STATE_IDLE
    private var current: CallEvent? = null
    private var wasAnswered = false

    @Suppress("DEPRECATION")
    private val listener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) = handle(state, phoneNumber.orEmpty())
    }

    @Suppress("DEPRECATION")
    fun start() {
        if (!ctx.has(Manifest.permission.READ_PHONE_STATE)) {
            Journal.w("appels", "autorisation Téléphone manquante : appels non surveillés")
            return
        }
        runCatching { tm?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
            .onSuccess { Journal.i("appels", "surveillance des appels active") }
            .onFailure { Journal.e("appels", "surveillance impossible", it) }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        runCatching { tm?.listen(listener, PhoneStateListener.LISTEN_NONE) }
    }

    /** Appel en attente (deuxième appel qui sonne pendant une communication). */
    private var waiting: CallEvent? = null

    private fun handle(state: Int, number: String) {
        if (state == lastState && state != TelephonyManager.CALL_STATE_RINGING) return
        val now = System.currentTimeMillis()
        val out = ArrayList<CallEvent>()
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> {
                if (state == lastState && (current?.state == "ringing" || waiting != null)) return // même appel signalé deux fois
                val (name, photo) = Contacts.lookup(ctx, number)
                val ev = CallEvent(cid = "gsm-$now", state = "ringing", src = "gsm", name = name, num = number, photo = photo, since = now,
                    canAnswer = ctx.has(Manifest.permission.ANSWER_PHONE_CALLS))
                if (lastState == TelephonyManager.CALL_STATE_OFFHOOK && current != null) {
                    waiting = ev // double appel : la communication en cours continue
                } else {
                    wasAnswered = false
                    current = ev
                }
                rejectedByUs = false
                out += ev
                Journal.i("appels", "appel entrant${if (number.isEmpty()) " (numéro masqué ou autorisation Journal d'appels absente)" else ""}")
            }
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                val w = waiting
                val c = current
                when {
                    // Fin de la sonnerie d'un double appel : décroché (mise en attente) ou refusé, Android ne le dit pas.
                    // On ferme simplement l'alerte (« terminé ») sans annoncer d'appel manqué.
                    w != null -> { out += w.copy(state = "ended", photo = null); waiting = null }
                    c != null && lastState == TelephonyManager.CALL_STATE_RINGING -> {
                        wasAnswered = true
                        current = c.copy(state = "active", since = now); out += current!!
                    }
                    else -> {
                        // Appel que VOUS passez : « dialing », jamais « entrant ».
                        val (name, photo) = Contacts.lookup(ctx, number)
                        current = CallEvent(cid = "gsm-$now", state = "dialing", src = "gsm", name = name, num = number, photo = photo, since = now, canAnswer = false)
                        out += current!!
                    }
                }
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                waiting?.let { out += it.copy(state = if (rejectedByUs) "ended" else "missed", photo = null) }
                waiting = null
                current?.let { c ->
                    val unanswered = lastState == TelephonyManager.CALL_STATE_RINGING && !wasAnswered && c.state == "ringing"
                    // Refusé volontairement (montre ou téléphone via Poignet) : pas « manqué ».
                    out += c.copy(state = if (unanswered && !rejectedByUs) "missed" else "ended", photo = null)
                }
                current = null
                rejectedByUs = false
            }
        }
        lastState = state
        out.forEach(emit)
        if (state == TelephonyManager.CALL_STATE_IDLE) onLogChanged()
    }
}

/** Refus demandé par Poignet (montre) : l'appel qui se termine n'est pas « manqué ». */
@Volatile var rejectedByUs = false

object Contacts {
    /** Nom et miniature (JPEG base64url) d'un numéro, si l'autorisation Contacts est accordée. */
    fun lookup(ctx: Context, number: String): Pair<String, String?> {
        if (number.isBlank() || !ctx.has(Manifest.permission.READ_CONTACTS)) return "" to null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use "" to null
                val name = c.getString(0).orEmpty()
                val photo = if (PoignetApp.instance.store.calls.value.showCallerPhoto) c.getString(1)?.let { thumb(ctx, Uri.parse(it)) } else null
                name to photo
            } ?: ("" to null)
        }.getOrDefault("" to null)
    }

    private fun thumb(ctx: Context, uri: Uri): String? = runCatching {
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val small = Bitmap.createScaledBitmap(bmp, 64, 64, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
        out.toByteArray().takeIf { it.size < 2500 }?.let { B64.encode(it) }
    }.getOrNull()
}

/** Exécute les commandes d'appel envoyées par la montre. */
@SuppressLint("MissingPermission")
class CallController(private val ctx: Context) {
    private val telecom = ctx.getSystemService(TelecomManager::class.java)

    /** [speakerIfNoHeadset] : décroché depuis la montre, téléphone peut-être loin de l'oreille → haut-parleur, sauf écouteurs Bluetooth. */
    fun accept(cid: String?, speakerIfNoHeadset: Boolean = false): Boolean {
        var ok = false
        if (cid != null && !cid.startsWith("gsm-")) {
            ok = NotificationBridge.instance?.voipAnswer(cid, true) == true
            if (ok && (PoignetApp.instance.store.calls.value.speakerOnAnswer || (speakerIfNoHeadset && !hasHeadset()))) {
                // L'audio VoIP s'établit après la réponse : on bascule le haut-parleur un peu plus tard.
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ speaker(true) }, 1500)
            }
            return ok
        }
        if (ctx.has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            ok = runCatching { @Suppress("DEPRECATION") telecom?.acceptRingingCall(); true }.getOrDefault(false)
        }
        if (!ok) ok = NotificationBridge.instance?.dialerAction(true) == true
        if (ok && (PoignetApp.instance.store.calls.value.speakerOnAnswer || (speakerIfNoHeadset && !hasHeadset()))) speaker(true)
        Journal.i("appels", if (ok) "appel décroché depuis la montre" else "impossible de décrocher")
        return ok
    }

    fun reject(cid: String?): Boolean {
        if (cid != null && !cid.startsWith("gsm-")) return NotificationBridge.instance?.voipAnswer(cid, false) == true
        rejectedByUs = true
        var ok = false
        if (Build.VERSION.SDK_INT >= 28 && ctx.has(Manifest.permission.ANSWER_PHONE_CALLS)) {
            ok = runCatching { @Suppress("DEPRECATION") telecom?.endCall() == true }.getOrDefault(false)
        }
        if (!ok) ok = NotificationBridge.instance?.dialerAction(false) == true
        Journal.i("appels", if (ok) "appel refusé/terminé depuis la montre" else "impossible de raccrocher")
        return ok
    }

    /** Coupe la sonnerie sans refuser l'appel. */
    fun silence(): Boolean = runCatching {
        if (ctx.has("android.permission.MODIFY_PHONE_STATE")) telecom?.silenceRinger()
        else ctx.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
        true
    }.getOrElse { Journal.w("appels", "sourdine impossible : ${it.javaClass.simpleName}"); false }

    fun dial(number: String): Boolean {
        if (!ctx.has(Manifest.permission.CALL_PHONE)) return false.also { Journal.w("appels", "autorisation Passer des appels manquante") }
        return runCatching {
            telecom?.placeCall(Uri.fromParts("tel", number, null), Bundle())
            Journal.i("appels", "appel sortant lancé depuis la montre")
            true
        }.getOrElse { Journal.e("appels", "appel sortant impossible", it); false }
    }

    fun sms(number: String, text: String): Boolean {
        if (!ctx.has(Manifest.permission.SEND_SMS)) return false
        return runCatching {
            val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
            sm.sendMultipartTextMessage(number, null, sm.divideMessage(text), null, null)
            Journal.i("appels", "SMS envoyé depuis la montre")
            true
        }.getOrElse { Journal.e("appels", "envoi SMS impossible", it); false }
    }

    private fun hasHeadset(): Boolean = runCatching {
        ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                (android.os.Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }.getOrDefault(false)

    /** Expérimental : bascule l'audio de communication vers le haut-parleur (peut être ignoré par le système). */
    private fun speaker(on: Boolean) = runCatching {
        val am = ctx.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            if (on) am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { am.setCommunicationDevice(it) }
            else am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = on
        }
    }

    fun callLog(limit: Int = 40): List<CallLogItem> {
        if (!ctx.has(Manifest.permission.READ_CALL_LOG)) return emptyList()
        return runCatching {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null, null, "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                val out = ArrayList<CallLogItem>()
                while (c.moveToNext() && out.size < limit) {
                    out += CallLogItem(
                        name = c.getString(0).orEmpty(), num = c.getString(1).orEmpty(),
                        type = when (c.getInt(2)) {
                            CallLog.Calls.INCOMING_TYPE -> "in"; CallLog.Calls.OUTGOING_TYPE -> "out"; CallLog.Calls.MISSED_TYPE -> "missed"
                            CallLog.Calls.REJECTED_TYPE -> "rejected"; CallLog.Calls.BLOCKED_TYPE -> "blocked"; else -> "other"
                        },
                        time = c.getLong(3), dur = c.getLong(4),
                    )
                }
                out
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }
}
