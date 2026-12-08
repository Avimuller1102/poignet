package fr.poignet.app.notif

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import fr.poignet.app.PoignetApp
import fr.poignet.app.data.Journal
import fr.poignet.app.link.LinkService
import fr.poignet.core.ActionInput
import fr.poignet.core.B64
import fr.poignet.core.CallEvent
import fr.poignet.core.Decision
import fr.poignet.core.KnownApps
import fr.poignet.core.NotificationInput
import fr.poignet.core.NotificationPolicy
import fr.poignet.core.Remove
import fr.poignet.core.StyledMessage
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * Lit les notifications Android (autorisation « Accès aux notifications ») et les transmet à la montre.
 * Exécute aussi, à la demande de la montre, les actions des notifications (réponse, marquer comme lu…).
 */
class NotificationBridge : NotificationListenerService() {
    private val policy = NotificationPolicy()
    /** id transmis -> clé Android de la notification. */
    private val forwarded = ConcurrentHashMap<String, String>()
    /** Appels VoIP en cours : id d'appel -> (clé, action décrocher, action refuser). */
    private val voipCalls = ConcurrentHashMap<String, Triple<String, Int?, Int?>>()

    override fun onListenerConnected() {
        instance = this
        Journal.i("notif", "accès aux notifications actif")
        if (PoignetApp.instance.store.isActive) LinkService.start(this)
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        Journal.w("notif", "accès aux notifications interrompu par le système")
        // Android peut couper l'écoute (économie d'énergie) : on demande une reconnexion.
        requestRebind(ComponentName(this, NotificationBridge::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (sbn.packageName == packageName) return
        val store = PoignetApp.instance.store
        if (!store.isActive) return

        // Relais Telegram : les messages du bot sont pour la montre. Sur le téléphone, on les masque et on ne
        // les renvoie jamais (sinon boucle infinie).
        val tg = store.telegram.value
        if (tg.enabled && sbn.packageName in fr.poignet.core.TelegramFormat.TELEGRAM_PACKAGES && fr.poignet.core.TelegramFormat.isOwnBotNotification(
                sbn.packageName, sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(), tg.botName, allText(sbn.notification))) {
            runCatching { cancelNotification(sbn.key) }
            return
        }

        if (sbn.packageName in KnownApps.DIALERS) {
            // Notification d'appel du téléphone : on garde ses boutons Répondre/Refuser comme voie de secours.
            if (sbn.notification.category == Notification.CATEGORY_CALL) dialerCallKey = sbn.key
            return
        }

        var importance = 3
        rankingMap?.let { map ->
            val r = Ranking()
            if (map.getRanking(sbn.key, r)) importance = r.importance
        }
        val label = appLabel(sbn.packageName)
        noteApp(sbn.packageName, label)
        val input = toInput(sbn, label, importance)
        val minute = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        when (val d = policy.decide(input, store.policy.value, minute, phoneInUse())) {
            is Decision.Forward -> {
                forwarded[d.notif.id] = sbn.key
                val img = if (d.notif.conv) avatar(sbn) else null
                LinkService.deliver(this, d.notif.copy(img = img))
                Journal.d("notif", "transmise : ${sbn.packageName} (${d.notif.cat}${if (d.notif.silent) ", discrète" else ""})")
            }
            is Decision.VoipCall -> {
                if (!store.calls.value.forwardCalls) return
                voipCalls[d.call.cid] = Triple(sbn.key, d.answerAction, d.declineAction)
                LinkService.deliver(this, d.call.copy(photo = avatar(sbn)))
                Journal.i("notif", "appel ${d.call.src} signalé à la montre")
            }
            is Decision.Skip -> Journal.d("notif", "ignorée ${sbn.packageName} : ${d.reason}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        if (sbn.packageName in KnownApps.DIALERS && sbn.key == dialerCallKey) dialerCallKey = null
        policy.forget(sbn.key)
        val id = policy.idFor(sbn.key)
        val cid = policy.cidFor(sbn.key)
        val ended = policy.callEnded(sbn.key)
        val known = voipCalls.remove(cid)
        val src = KnownApps.VOIP[sbn.packageName] ?: "other"
        val name = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        when {
            // La sonnerie a disparu : manqué… sauf si l'app la remplace par « appel en cours » dans les 3 s.
            ended == "pending" -> android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                if (policy.confirmMissed(sbn.key)) LinkService.deliver(this, CallEvent(cid = cid, state = "missed", src = src, name = name))
            }, 3000)
            ended != null || known != null -> LinkService.deliver(this, CallEvent(cid = cid, state = "ended", src = src, name = name))
        }
        if (forwarded.remove(id) != null && reason != REASON_LISTENER_CANCEL) {
            LinkService.deliver(this, Remove(id))
        }
    }

    // ───────────── commandes venant de la montre ─────────────

    fun dismiss(id: String) {
        val key = forwarded.remove(id) ?: return
        runCatching { cancelNotification(key) }
    }

    /** Exécute l'action n° [index] ; [text] remplit le champ de réponse (RemoteInput) s'il existe. */
    fun runAction(id: String, index: Int, text: String?): Boolean {
        val key = forwarded[id] ?: voipCalls[id]?.first ?: return false.also { Journal.w("notif", "action : notification introuvable") }
        val sbn = activeNotifications?.firstOrNull { it.key == key } ?: return false
        val action = sbn.notification.actions?.getOrNull(index) ?: return false
        return fire(action, text)
    }

    fun markRead(id: String): Boolean {
        val key = forwarded[id] ?: return false
        val sbn = activeNotifications?.firstOrNull { it.key == key } ?: return false
        val action = sbn.notification.actions?.firstOrNull {
            it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ ||
                it.title?.toString()?.lowercase()?.let { t -> "lu" in t.split(' ') || "read" in t } == true
        }
        return if (action != null) fire(action, null) else { dismiss(id); true }
    }

    fun voipAnswer(cid: String, accept: Boolean): Boolean {
        val (key, ans, dec) = voipCalls[cid] ?: return false
        val idx = (if (accept) ans else dec) ?: return false
        val sbn = activeNotifications?.firstOrNull { it.key == key } ?: return false
        val action = sbn.notification.actions?.getOrNull(idx) ?: return false
        return fire(action, null)
    }

    /** Boutons Répondre/Refuser de l'app Téléphone (voie de secours si TelecomManager échoue). */
    fun dialerAction(accept: Boolean): Boolean {
        val key = dialerCallKey ?: return false
        val sbn = activeNotifications?.firstOrNull { it.key == key } ?: return false
        val actions = sbn.notification.actions ?: return false
        val a = actions.firstOrNull { act ->
            val t = act.title?.toString()?.lowercase().orEmpty()
            if (accept) act.semanticAction == Notification.Action.SEMANTIC_ACTION_CALL || "répondre" in t || "answer" in t || "accepter" in t
            else "refuser" in t || "decline" in t || "rejeter" in t || "raccrocher" in t || "end" in t
        } ?: return false
        return fire(a, null)
    }

    fun activeIds(): List<String> {
        val live = activeNotifications?.map { it.key }?.toSet() ?: return forwarded.keys.toList()
        forwarded.entries.removeIf { it.value !in live }
        return forwarded.keys.toList()
    }

    private fun fire(action: Notification.Action, text: String?): Boolean = try {
        val inputs = action.remoteInputs
        if (text != null && inputs != null && inputs.isNotEmpty()) {
            val intent = Intent()
            val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
            RemoteInput.addResultsToIntent(inputs, intent, results)
            RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            action.actionIntent.send(this, 0, intent)
        } else {
            action.actionIntent.send()
        }
        Journal.i("notif", "action exécutée${if (text != null) " (avec réponse)" else ""}")
        true
    } catch (e: PendingIntent.CanceledException) {
        Journal.w("notif", "action expirée")
        false
    }

    // ───────────── conversion ─────────────

    private fun toInput(sbn: StatusBarNotification, label: String, importance: Int): NotificationInput {
        val n = sbn.notification
        val x = n.extras
        val msgs = (x.getParcelableArray(Notification.EXTRA_MESSAGES) ?: emptyArray<Parcelable>())
            .mapNotNull { (it as? Bundle) }
            .mapNotNull { b ->
                val text = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
                val sender = b.getCharSequence("sender")?.toString()
                    ?: (b.get("sender_person") as? android.app.Person)?.name?.toString() ?: ""
                StyledMessage(sender, text, b.getLong("time"))
            }
        val template = x.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val selfName = runCatching {
            val person = if (android.os.Build.VERSION.SDK_INT >= 33) x.getParcelable(Notification.EXTRA_MESSAGING_PERSON, android.app.Person::class.java)
            else @Suppress("DEPRECATION") x.getParcelable<android.app.Person>(Notification.EXTRA_MESSAGING_PERSON)
            person?.name?.toString() ?: x.getCharSequence("android.selfDisplayName")?.toString()
        }.getOrNull().orEmpty()
        return NotificationInput(
            key = sbn.key, pkg = sbn.packageName, appLabel = label,
            title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty(),
            text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty(),
            bigText = x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty(),
            conversationTitle = x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty(),
            messages = msgs,
            category = when (n.category) {
                Notification.CATEGORY_MESSAGE -> "msg"; Notification.CATEGORY_EMAIL -> "email"; Notification.CATEGORY_CALL -> "call"
                Notification.CATEGORY_MISSED_CALL -> "missed_call"; Notification.CATEGORY_SOCIAL -> "social"; Notification.CATEGORY_EVENT -> "event"
                Notification.CATEGORY_REMINDER -> "reminder"; Notification.CATEGORY_ALARM -> "alarm"; else -> n.category
            },
            importance = importance,
            postTime = sbn.postTime,
            isOngoing = sbn.isOngoing,
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isForegroundService = n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            isLocalOnly = n.flags and Notification.FLAG_LOCAL_ONLY != 0,
            isMediaStyle = template.contains("MediaStyle"),
            isCallStyle = template.contains("CallStyle"),
            callType = n.extras?.getInt("android.callType", 0) ?: 0,
            actions = n.actions?.map { a ->
                ActionInput(
                    label = a.title?.toString().orEmpty(),
                    hasRemoteInput = a.remoteInputs?.any { it.allowFreeFormInput } == true,
                    choices = a.remoteInputs?.flatMap { it.choices?.map { c -> c.toString() } ?: emptyList() } ?: emptyList(),
                    semantic = a.semanticAction,
                )
            } ?: emptyList(),
            selfName = selfName,
        )
    }

    /** Petite image (avatar) en JPEG ~64 px, pour rester sous la limite des push APNs. */
    private fun avatar(sbn: StatusBarNotification): String? = runCatching {
        if (!PoignetApp.instance.store.calls.value.showCallerPhoto) return null
        val icon: Icon = sbn.notification.getLargeIcon() ?: return null
        val d = icon.loadDrawable(this) ?: return null
        val bmp = if (d is BitmapDrawable && d.bitmap != null) d.bitmap else {
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).let { d.setBounds(0, 0, 96, 96); d.draw(it) } }
        }
        val small = Bitmap.createScaledBitmap(bmp, 64, 64, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 70, out)
        out.toByteArray().takeIf { it.size < 2500 }?.let { B64.encode(it) }
    }.getOrNull()

    private val labels = ConcurrentHashMap<String, String>()
    private fun appLabel(pkg: String) = labels.getOrPut(pkg) {
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    private fun noteApp(pkg: String, label: String) {
        val store = PoignetApp.instance.store
        val known = store.knownApps
        if (known[pkg] != label) store.knownApps = known + (pkg to label)
    }

    private fun phoneInUse(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = ContextCompat.getSystemService(this, KeyguardManager::class.java)
        return pm.isInteractive && km?.isKeyguardLocked == false
    }

    companion object {
        @Volatile var instance: NotificationBridge? = null
            private set
        @Volatile var dialerCallKey: String? = null

        fun isEnabled(ctx: Context): Boolean =
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

        fun component(ctx: Context) = ComponentName(ctx, NotificationBridge::class.java)
    }

    /** Tout le texte d'une notification (titre, texte, lignes, messages), pour y chercher la marque du bot. */
    private fun allText(n: Notification): String = runCatching {
        val e = n.extras ?: return@runCatching ""
        buildString {
            append(e.getCharSequence(Notification.EXTRA_TEXT)); append('\n')
            append(e.getCharSequence(Notification.EXTRA_BIG_TEXT)); append('\n')
            e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { append(it); append('\n') }
            androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages?.forEach { append(it.text); append('\n') }
        }
    }.getOrDefault("")
}
