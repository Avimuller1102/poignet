package fr.poignet.app.link

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import fr.poignet.app.PoignetApp
import fr.poignet.app.R
import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store
import fr.poignet.app.features.CameraRemoteActivity
import fr.poignet.app.features.DataSync
import fr.poignet.app.features.FindPhone
import fr.poignet.app.features.HealthWriter
import fr.poignet.app.features.MediaBridge
import fr.poignet.app.notif.NotificationBridge
import fr.poignet.app.telephony.CallController
import fr.poignet.app.telephony.CallMonitor
import fr.poignet.app.ui.MainActivity
import fr.poignet.core.Ack
import fr.poignet.core.ApnsPayloads
import fr.poignet.core.CallCmd
import fr.poignet.app.relay.IphoneRelay
import fr.poignet.core.CallEvent
import fr.poignet.core.CallLog
import fr.poignet.core.CameraCmd
import fr.poignet.core.CameraState
import fr.poignet.core.DataRequest
import fr.poignet.core.Dismiss
import fr.poignet.core.FindPhone as FindPhoneMsg
import fr.poignet.core.FindWatch
import fr.poignet.core.HealthBatch
import fr.poignet.core.Hello
import fr.poignet.core.LinkEngine
import fr.poignet.core.MarkRead
import fr.poignet.core.MediaCmd
import fr.poignet.core.Msg
import fr.poignet.core.Notif
import fr.poignet.core.PairKeys
import fr.poignet.core.Ping
import fr.poignet.core.Remove
import fr.poignet.core.ReplayGuard
import fr.poignet.core.RunAction
import fr.poignet.core.SyncIds
import fr.poignet.core.Transport
import fr.poignet.core.WatchStatus
import fr.poignet.core.Welcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** État observé par l'interface (temps réel). */
data class LinkState(
    val running: Boolean = false,
    val paired: Boolean = false,
    val ble: String = "arrêté",
    val bleConnected: Boolean = false,
    val lanAddresses: List<String> = emptyList(),
    val lanRunning: Boolean = false,
    val apns: String = "non configuré",
    val lastSeen: Long = 0,
    val lastTransport: Transport? = null,
    val queue: Int = 0,
    val forwardedToday: Int = 0,
    val pushesToday: Int = 0,
)

/**
 * Service de premier plan (type « appareil connecté ») : maintient les liaisons avec la montre écran éteint,
 * redémarre après un redémarrage du téléphone, et route chaque message vers le meilleur canal disponible :
 *   1. BLE si l'app montre est ouverte et connectée,
 *   2. Wi-Fi local si la montre interroge le téléphone (même réseau ou point d'accès),
 *   3. push APNs chiffré sinon (réveille la montre même app fermée ; nécessite un compte développeur payant).
 */
class LinkService : LifecycleService() {
    private lateinit var store: Store
    private var engine: LinkEngine? = null
    private var ble: BleServer? = null
    private val lan = LanServer({ engine })
    private lateinit var apns: ApnsSender
    private var calls: CallMonitor? = null
    private lateinit var callController: CallController
    private var media: MediaBridge? = null
    private lateinit var health: HealthWriter
    private val main = Handler(Looper.getMainLooper())
    private val bleSentUpTo = AtomicLong(0)
    private var lastStatus: fr.poignet.core.PhoneStatus? = null
    private var lastLan = emptyList<String>()
    private var forwardedToday = 0
    private var pushesToday = 0
    /** Messages montants traités un par un, dans l'ordre d'arrivée (ex. « répondre » puis « effacer »). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val uplink = Dispatchers.IO.limitedParallelism(1)

    override fun onCreate() {
        super.onCreate()
        store = PoignetApp.instance.store
        apns = ApnsSender(store)
        callController = CallController(this)
        // Relais Telegram : ce que vous faites sur la montre (boutons, réponses, commandes).
        fr.poignet.app.relay.TelegramRelay.actions = object : fr.poignet.app.relay.TelegramRelay.Actions {
            override fun call(cmd: fr.poignet.core.TelegramFormat.Command, c: fr.poignet.core.CallEvent): Boolean = when (cmd) {
                fr.poignet.core.TelegramFormat.Command.Accept -> callController.accept(c.cid, speakerIfNoHeadset = true)
                fr.poignet.core.TelegramFormat.Command.Reject -> callController.reject(c.cid)
                fr.poignet.core.TelegramFormat.Command.Silence -> callController.silence()
                is fr.poignet.core.TelegramFormat.Command.Sms -> {
                    // Refuser l'appel seulement si le SMS peut vraiment partir.
                    val canSms = c.src == "gsm" && c.num.isNotBlank()
                    if (canSms && c.state == "ringing") callController.reject(c.cid)
                    canSms && callController.sms(c.num, cmd.text)
                }
            }
            override fun reply(notifId: String, action: Int, text: String) =
                fr.poignet.app.notif.NotificationBridge.instance?.runAction(notifId, action, text) == true
            override fun markRead(notifId: String) = fr.poignet.app.notif.NotificationBridge.instance?.markRead(notifId) == true
            override fun ring(on: Boolean) { main.post { if (on) FindPhone.start(this@LinkService) else FindPhone.stop(this@LinkService) } }
            override fun status(): String {
                val st = DataSync.status(this@LinkService)
                val ringer = when (st.ringer) { "silent" -> "silencieux"; "vibrate" -> "vibreur"; else -> "sonnerie" }
                return "📱 Téléphone : batterie ${if (st.bat >= 0) "${st.bat} %" else "?"}${if (st.chg) " (en charge)" else ""}, $ringer${if (st.dnd) ", Ne pas déranger" else ""}."
            }
        }
        health = HealthWriter(this)
        goForeground("Démarrage…")
        instance = this
        val master = store.masterKey
        if (master == null && !store.anyRelay) {
            Journal.w("liaison", "aucune montre jumelée ni relais : service arrêté")
            stopSelf()
            return
        }
        // Sans app montre jumelée : mode « relais iPhone seul » (pas de Bluetooth ni de serveur Wi-Fi).
        if (master != null) engine = LinkEngine(
            PairKeys(master),
            queue = fr.poignet.core.DownlinkQueue(initialSeq = store.lastDownlinkSeq),
            upGuard = ReplayGuard().apply { restore(store.highestUplinkSeq) },
            onMessage = { m, via -> lifecycleScope.launch(uplink) { onMessage(m, via) } },
            onRejected = { why, via -> Journal.w("liaison", "${via.label} : $why") },
        )
        if (fr.poignet.app.relay.TelegramRelay.ready(store)) fr.poignet.app.relay.TelegramRelay.start(store)
        if (engine != null) startTransports() else {
            Journal.i("liaison", "mode relais seul (iPhone/Telegram)")
            goForeground(if (store.telegram.value.enabled) "Relais vers la montre actif" else "Relais iPhone actif")
        }
        startCollectors()
        pending.toList().also { pending.clear() }.forEach { deliverInternal(it) }
        lifecycleScope.launch { watchdog() }
        Journal.i("liaison", "service démarré")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY // relancé par Android s'il est tué
    }

    override fun onDestroy() {
        instance = null
        fr.poignet.app.relay.TelegramRelay.actions = null
        fr.poignet.app.relay.TelegramRelay.stop()
        ble?.stop()
        lan.stop()
        calls?.stop()
        media?.stop()
        runCatching { unregisterReceiver(receiver) }
        runCatching { contentResolver.unregisterContentObserver(observer) }
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(netCallback) }
        _state.value = _state.value.copy(running = false, ble = "arrêté", bleConnected = false, lanRunning = false)
        Journal.i("liaison", "service arrêté")
        super.onDestroy()
    }

    // ───────────── démarrage ─────────────

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun startTransports() {
        val f = store.features.value
        if (f.ble) {
            if (Build.VERSION.SDK_INT < 31 || (has(Manifest.permission.BLUETOOTH_ADVERTISE) && has(Manifest.permission.BLUETOOTH_CONNECT))) {
                ble = BleServer(
                    this,
                    onMessage = { env -> engine?.handleUplink(env, Transport.BLE) },
                    onLinkChange = { connected, subscribed ->
                        // Nouvelle liaison : tout ce qui n'est pas accusé repart (la montre ignore les doublons).
                        if (!connected || !subscribed) bleSentUpTo.set(0)
                        if (connected && subscribed) pumpBle()
                        publish()
                    },
                    // Posté sur le fil principal : évite un interblocage entre les verrous du serveur BLE et du service.
                    onSendFailed = { main.post { bleSentUpTo.set(0); pumpBle() } },
                ).also { if (!it.start()) Journal.w("ble", "BLE indisponible (Bluetooth désactivé ?)") }
            } else Journal.w("ble", "autorisations Bluetooth manquantes")
        }
        if (f.lan) lan.start()
        publish()
    }

    private fun startCollectors() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (has(Manifest.permission.READ_CALENDAR)) contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, observer)
        if (has(Manifest.permission.READ_CONTACTS)) contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(netCallback)
        calls = CallMonitor(this, { ev -> deliverInternal(ev) }, { main.postDelayed({ sendCallLog() }, 2500) }).also { it.start() }
        if (store.features.value.media && NotificationBridge.isEnabled(this)) media = MediaBridge(this) { deliverInternal(it) }.also { it.start() }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED, AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val s = DataSync.status(c)
                    val prev = lastStatus
                    if (prev == null || prev.bat != s.bat || prev.chg != s.chg || prev.ringer != s.ringer) {
                        lastStatus = s
                        deliverInternal(s)
                    }
                    if (i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) == 15) Journal.i("batterie", "batterie du téléphone faible")
                }
                android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED -> if (store.features.value.alarms) deliverInternal(DataSync.nextAlarm(c))
                android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED -> main.postDelayed({ ble?.stop(); startTransports() }, 1500)
            }
        }
    }

    private val resync = Runnable {
        lifecycleScope.launch(Dispatchers.IO) {
            if (store.features.value.calendar) DataSync.calendar(this@LinkService)?.let { deliverInternal(it) }
            if (store.features.value.contacts) DataSync.contacts(this@LinkService).forEach { deliverInternal(it) }
        }
    }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(resync)
            main.postDelayed(resync, 5000)
        }
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { main.postDelayed({ onNetworkChanged() }, 1500) }
        override fun onLost(network: Network) { main.postDelayed({ onNetworkChanged() }, 1500) }
    }

    private fun onNetworkChanged() {
        fr.poignet.app.relay.TelegramRelay.kick() // réponses de la montre : écoute relancée aussitôt sur le nouveau réseau
        val addrs = LanServer.localAddresses()
        if (addrs != lastLan) {
            lastLan = addrs
            Journal.i("lan", if (addrs.isEmpty()) "aucun réseau local" else "adresses locales : ${addrs.size}")
            if (store.features.value.lan && !lan.isRunning) lan.start()
            deliverInternal(welcome())
        }
        publish()
    }

    private suspend fun watchdog() {
        var tick = 0
        while (lifecycleScope.isActive) {
            delay(60_000)
            tick++
            if (engine != null && store.features.value.lan && !lan.isRunning) lan.start()
            if (engine != null && store.features.value.ble && ble == null) startTransports()
            if (tick % 30 == 0 && store.features.value.weather) {
                lifecycleScope.launch(Dispatchers.IO) { DataSync.weather(this@LinkService)?.let { deliverInternal(it) } } // réseau : hors fil principal
            }
            store.highestUplinkSeq = engine?.highestUplinkSeq ?: 0
            if (tick % 180 == 1) lifecycleScope.launch(Dispatchers.IO) { autoUpdate() } // toutes les 3 h (et au démarrage)
            publish()
        }
    }

    /**
     * Mise à jour automatique depuis GitHub : téléchargement, contrôle de la signature, installation. Android 12+
     * l'installe sans rien demander dès que Poignet s'est déjà mis à jour une fois lui-même ; la toute première fois
     * (app installée depuis « Mes fichiers »), une notification demande un seul toucher. Jamais pendant un appel.
     */
    private fun autoUpdate() {
        val U = fr.poignet.app.features.Updater
        val c = U.check() as? fr.poignet.app.features.Updater.Check.Available ?: return
        val rel = c.release
        val inCall = runCatching {
            @Suppress("DEPRECATION")
            getSystemService(android.telephony.TelephonyManager::class.java).callState != android.telephony.TelephonyManager.CALL_STATE_IDLE
        }.getOrDefault(true) ||
            // Appel WhatsApp / Telegram en cours : l'audio est en mode « communication ».
            getSystemService(android.media.AudioManager::class.java)?.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
        var failed = false
        if (store.autoUpdate && U.canInstall(this) && !inCall && store.lastAutoUpdateTried != rel.versionCode) {
            store.lastAutoUpdateTried = rel.versionCode
            val ok = runCatching {
                val f = U.download(this, rel) {}
                if (!U.sameSigner(this, f)) error("signature différente")
                Journal.i("mise à jour", "installation automatique de la version ${rel.versionName}")
                U.install(this, f)
            }
            if (ok.isSuccess) return
            Journal.w("mise à jour", "installation automatique impossible : ${ok.exceptionOrNull()?.message}")
            failed = true
        }
        if (store.lastUpdateNotified == rel.versionCode) return
        store.lastUpdateNotified = rel.versionCode
        val pi = PendingIntent.getActivity(this, 9, Intent(this, MainActivity::class.java).putExtra("tab", 4), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val how = when {
            !U.canInstall(this) -> "Touchez, puis autorisez « Installer des applis inconnues » pour Poignet : les suivantes s'installeront seules."
            failed -> "L'installation automatique a échoué. Touchez › Installer maintenant. Sur Samsung, si rien ne se passe : " +
                "Paramètres › Sécurité et confidentialité › Bloqueur automatique, désactivez-le le temps de la mise à jour."
            else -> "Réglages › Mise à jour de l'app › Installer maintenant"
        }
        getSystemService(android.app.NotificationManager::class.java).notify(44,
            NotificationCompat.Builder(this, PoignetApp.CH_ALERTS).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Mise à jour de Poignet ${rel.versionName} disponible")
                .setContentText(how).setStyle(NotificationCompat.BigTextStyle().bigText(how))
                .setContentIntent(pi).setAutoCancel(true).build())
        Journal.i("mise à jour", "version ${rel.versionName} disponible")
    }

    // ───────────── routage descendant ─────────────

    private fun welcome() = Welcome(
        phone = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
        ver = fr.poignet.app.BuildConfig.VERSION_NAME,
        lan = if (store.features.value.lan) LanServer.localAddresses().map { "$it:${LanServer.PORT}" } else emptyList(),
        ack = engine?.highestUplinkSeq ?: 0,
    )

    private fun isLive(): Boolean = ble?.isReady == true || lan.activeWaiters.get() > 0

    /** [allowPush] = false pour les réponses à la montre elle-même (elle est joignable, inutile de la réveiller). */
    fun deliverInternal(msg: Msg, allowPush: Boolean = true) {
        // « Transférer les appels » désactivé : aucun appel ne part vers la montre, quelle que soit la liaison.
        if (msg is CallEvent && !store.calls.value.forwardCalls) return
        // Relais iPhone : indépendant de l'app montre (fonctionne même sans elle).
        if (allowPush) {
            val direct = engine != null && isLive()
            IphoneRelay.offer(store, msg, watchAppConnected = direct)
            fr.poignet.app.relay.TelegramRelay.offer(store, msg, watchAppConnected = direct)
        }
        val e = engine ?: return publish()
        if (msg is Notif) forwardedToday++
        val item = e.enqueue(msg) ?: return publish()
        store.lastDownlinkSeq = item.seq
        if (ble?.isReady == true) pumpBle()
        if (!allowPush || !store.features.value.push || !pushWorthy(msg)) return publish()
        lifecycleScope.launch(Dispatchers.IO) {
            // Laisse d'abord une chance aux liaisons directes ; push si rien n'a été accusé.
            delay(if (isLive()) 4000 else 400)
            if (e.queue.contains(item.seq)) push(item)
        }
        publish()
    }

    private fun pushWorthy(m: Msg) = when (m) {
        is Notif, is Remove, is FindWatch -> true
        is CallEvent -> store.calls.value.forwardCalls
        is Welcome -> m.lan.isNotEmpty()
        else -> false
    }

    private fun push(item: fr.poignet.core.DownlinkQueue.Item) {
        val e = engine ?: return
        if (!apns.isConfigured) return
        val now = System.currentTimeMillis() / 1000
        val msg = item.msg
        val alert = msg is Notif || msg is FindWatch || (msg is CallEvent && (msg.state == "ringing" || msg.state == "missed"))
        var req = if (alert) ApnsPayloads.alert(e.seal(item), msg, now) else ApnsPayloads.background(e.seal(item), now)
        if (req == null && msg is Notif) {
            // Trop gros pour APNs (4 Ko) : on retire l'image puis on tronque, en gardant la même séquence.
            val slim = msg.copy(img = null, body = msg.body.take(600))
            req = ApnsPayloads.alert(e.sealDirect(slim, item.seq), slim, now)
        }
        if (req == null && msg is CallEvent) {
            val slim = msg.copy(photo = null)
            req = ApnsPayloads.alert(e.sealDirect(slim, item.seq), slim, now)
        }
        if (req == null) return Journal.w("apns", "message trop volumineux pour un push")
        val r = apns.send(req)
        if (r.ok) pushesToday++
        publish()
    }

    @Synchronized
    private fun pumpBle() {
        val e = engine ?: return
        val b = ble ?: return
        if (!b.isReady) return
        for (it in e.queue.pending(bleSentUpTo.get(), 50)) {
            if (!b.send(e.seal(it))) break
            bleSentUpTo.set(it.seq)
        }
    }

    // ───────────── messages montants ─────────────

    private suspend fun onMessage(m: Msg, via: Transport) {
        store.updateWatch { it.copy(lastSeen = System.currentTimeMillis()) }
        when (m) {
            is Hello -> onHello(m, via)
            is Ack, is Ping -> {}
            is Dismiss -> NotificationBridge.instance?.dismiss(m.id)
            is MarkRead -> NotificationBridge.instance?.markRead(m.id)
            is RunAction -> NotificationBridge.instance?.runAction(m.id, m.i, m.text)
            is FindPhoneMsg -> main.post { if (m.on) FindPhone.start(this) else FindPhone.stop(this) }
            is MediaCmd -> main.post { media?.handle(m) }
            is CallCmd -> handleCall(m)
            is DataRequest -> handleRequest(m.what)
            is HealthBatch -> if (store.features.value.health) health.write(m.items, store.watch.value.model)
            is CameraCmd -> main.post {
                if (m.cmd == "open") CameraRemoteActivity.open(this) else CameraRemoteActivity.commands.tryEmit(m)
            }
            is WatchStatus -> store.updateWatch { it.copy(battery = m.bat, charging = m.chg) }
            else -> Journal.d("liaison", "message ignoré : ${m::class.simpleName}")
        }
        if (via == Transport.BLE) pumpBle()
        publish()
    }

    private fun onHello(h: Hello, via: Transport) {
        Journal.i("liaison", "montre présente via ${via.label}")
        store.updateWatch {
            it.copy(
                model = h.model.ifBlank { it.model }, os = h.os.ifBlank { it.os }, appVersion = h.ver,
                apnsToken = h.token ?: it.apnsToken, apnsEnv = h.env, battery = if (h.bat >= 0) h.bat else it.battery,
                bundleId = h.bid.ifBlank { it.bundleId },
            )
        }
        if (via == Transport.BLE) bleSentUpTo.set(h.since)
        val ctx = this
        deliverInternal(welcome(), allowPush = false)
        deliverInternal(SyncIds(NotificationBridge.instance?.activeIds() ?: emptyList()))
        deliverInternal(DataSync.status(ctx).also { lastStatus = it })
        media?.let { deliverInternal(it.current()) }
        if (store.features.value.alarms) deliverInternal(DataSync.nextAlarm(ctx))
        lifecycleScope.launch(Dispatchers.IO) {
            if (store.features.value.calendar) DataSync.calendar(ctx)?.takeIf { it.h != h.calH }?.let { deliverInternal(it) }
            if (store.features.value.contacts) DataSync.contacts(ctx).takeIf { it.firstOrNull()?.h != h.ctH }?.forEach { deliverInternal(it) }
            if (store.features.value.weather) DataSync.weather(ctx)?.let { deliverInternal(it) }
        }
        if (FindPhone.isRinging) deliverInternal(fr.poignet.core.RingState(true))
    }

    private fun handleCall(c: CallCmd) {
        when (c.cmd) {
            "accept" -> callController.accept(c.cid)
            "reject", "end" -> callController.reject(c.cid)
            "silence" -> callController.silence()
            "dial" -> c.num?.let { callController.dial(it) }
            "sms" -> if (c.num != null && c.text != null) callController.sms(c.num!!, c.text!!)
        }
    }

    private fun handleRequest(what: String) {
        if (what == "calllog" || what == "all") sendCallLog()
        if (what == "status" || what == "all") deliverInternal(DataSync.status(this))
        if (what == "cal" || what == "all") DataSync.calendar(this)?.let { deliverInternal(it) }
        if (what == "contacts" || what == "all") DataSync.contacts(this).forEach { deliverInternal(it) }
        if ((what == "weather" || what == "all") && store.features.value.weather) {
            lifecycleScope.launch(Dispatchers.IO) { DataSync.weather(this@LinkService)?.let { deliverInternal(it) } } // ne bloque pas la file montante
        }
        if (what == "media" || what == "all") media?.let { deliverInternal(it.current()) }
    }

    private fun sendCallLog() = deliverInternal(CallLog(callController.callLog()))

    // ───────────── état & notification permanente ─────────────

    private fun publish() {
        val e = engine
        val w = store.watch.value
        val s = LinkState(
            running = true, paired = store.isPaired,
            ble = when { ble == null -> "désactivé"; ble?.isReady == true -> "connecté"; else -> "en attente de la montre" },
            bleConnected = ble?.isReady == true,
            lanAddresses = LanServer.localAddresses(), lanRunning = lan.isRunning,
            apns = when {
                !apns.isConfigured -> if (w.apnsToken.isBlank()) "jeton montre inconnu" else "clé APNs non configurée"
                apns.lastResult?.ok == false -> "erreur : ${ApnsPayloads.humanReason(apns.lastResult!!.reason)}"
                else -> "prêt"
            },
            lastSeen = w.lastSeen, lastTransport = e?.lastTransport, queue = e?.queue?.size ?: 0,
            forwardedToday = forwardedToday, pushesToday = pushesToday,
        )
        if (s.copy(lanAddresses = emptyList()) != _state.value.copy(lanAddresses = emptyList()) || s.lanAddresses != _state.value.lanAddresses) {
            val changedLink = s.bleConnected != _state.value.bleConnected || s.lastTransport != _state.value.lastTransport
            _state.value = s
            if (changedLink) goForeground(summary(s))
        }
    }

    private fun summary(s: LinkState): String = when {
        engine == null && store.telegram.value.enabled -> "Relais Telegram actif"
        engine == null -> "Relais iPhone actif"
        s.bleConnected -> "Montre connectée (Bluetooth)"
        s.lastTransport == Transport.LAN && System.currentTimeMillis() - s.lastSeen < 120_000 -> "Montre connectée (Wi-Fi local)"
        s.apns == "prêt" -> "En veille — notifications par push"
        else -> "En attente de la montre"
    }

    private fun goForeground(text: String) {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, PoignetApp.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Poignet").setContentText(text)
            .setOngoing(true).setContentIntent(pi).setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE).build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(1, n)
        } catch (e: Exception) {
            // Sans premier plan, Android tuerait l'app au bout de quelques secondes : on s'arrête proprement.
            Journal.e("liaison", "passage au premier plan refusé (ouvrez Poignet pour relancer)", e)
            stopSelf()
        }
    }

    companion object {
        @Volatile private var instance: LinkService? = null
        private val pending = java.util.concurrent.ConcurrentLinkedQueue<Msg>()
        private val _state = MutableStateFlow(LinkState())
        val state: StateFlow<LinkState> = _state

        fun start(ctx: Context) {
            if (instance != null) return
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, LinkService::class.java))
            } catch (e: Exception) {
                // Android 12+ : démarrage en arrière-plan refusé si l'app est soumise à l'optimisation de batterie.
                Journal.e("liaison", "démarrage du service refusé par Android", e)
            }
        }

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, LinkService::class.java))

        fun restart(ctx: Context) {
            stop(ctx)
            Handler(Looper.getMainLooper()).postDelayed({ start(ctx) }, 800)
        }

        /** Point d'entrée unique pour envoyer un message à la montre. */
        fun deliver(ctx: Context, msg: Msg) {
            val s = instance
            if (s != null) s.deliverInternal(msg)
            else if (PoignetApp.instance.store.isActive) {
                if (pending.size < 100) pending.add(msg)
                start(ctx.applicationContext)
            }
        }

        fun testNotification(ctx: Context) = deliver(
            ctx, Notif(id = "test-${System.currentTimeMillis()}", pkg = ctx.packageName, app = "Poignet", title = "Test",
                body = "Si vous lisez ceci sur la montre, la liaison fonctionne ✅", time = System.currentTimeMillis(), cat = "other"),
        )

        fun findWatch(ctx: Context) = deliver(ctx, FindWatch(true))
        fun requestCamera(ctx: Context) = deliver(ctx, CameraState("closed"))
    }
}

/** Relance automatique après un redémarrage du téléphone ou une mise à jour de l'app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Seulement les vrais événements système (le récepteur est exporté) ; LOCKED_BOOT : stockage chiffré pas encore prêt.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Journal.i("démarrage", "événement ${intent.action?.substringAfterLast('.')}")
        if (PoignetApp.instance.store.isActive) LinkService.start(context)
    }
}
