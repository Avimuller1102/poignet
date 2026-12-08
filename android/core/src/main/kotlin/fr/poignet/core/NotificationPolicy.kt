package fr.poignet.core

import kotlinx.serialization.Serializable

/** Représentation indépendante d'Android d'une notification (remplie par le NotificationListenerService). */
data class NotificationInput(
    val key: String,
    val pkg: String,
    val appLabel: String,
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val conversationTitle: String = "",
    /** Messages d'un MessagingStyle (expéditeur, texte, horodatage). */
    val messages: List<StyledMessage> = emptyList(),
    val category: String? = null,
    val importance: Int = 3,
    val postTime: Long = 0,
    val isOngoing: Boolean = false,
    val isGroupSummary: Boolean = false,
    val isForegroundService: Boolean = false,
    val isLocalOnly: Boolean = false,
    val isMediaStyle: Boolean = false,
    val isCallStyle: Boolean = false,
    /** Notification.CallStyle (Android 12+) : 1 = entrant, 2 = en cours / sortant, 3 = filtrage ; 0 = inconnu. */
    val callType: Int = 0,
    val actions: List<ActionInput> = emptyList(),
    /** Nom de l'utilisateur dans un MessagingStyle (ses propres messages ne sont pas renvoyés au poignet). */
    val selfName: String = "",
)

data class StyledMessage(val sender: String, val text: String, val time: Long)
data class ActionInput(val label: String, val hasRemoteInput: Boolean, val choices: List<String> = emptyList(), val semantic: Int = 0)

@Serializable
enum class AppMode { ALL, CONVERSATIONS_ONLY, SILENT, OFF }

@Serializable
data class PolicyPrefs(
    val enabled: Boolean = true,
    val perApp: Map<String, AppMode> = emptyMap(),
    /** Mode des applications jamais vues. */
    val defaultMode: AppMode = AppMode.ALL,
    /** Heures calmes en minutes depuis minuit (début/fin) ; null = désactivées. */
    val quietStart: Int? = null,
    val quietEnd: Int? = null,
    /** Comme sur iPhone : ne pas vibrer au poignet si le téléphone est en cours d'utilisation. */
    val silentWhenPhoneInUse: Boolean = true,
    val forwardVoipCalls: Boolean = true,
)

sealed class Decision {
    data class Forward(val notif: Notif) : Decision()
    data class VoipCall(val call: CallEvent, val answerAction: Int?, val declineAction: Int?) : Decision()
    data class Skip(val reason: String) : Decision()
}

object KnownApps {
    /** Applications téléphone : les appels GSM sont gérés par le module d'appels, pas par les notifications. */
    val DIALERS = setOf(
        "com.samsung.android.incallui", "com.samsung.android.dialer", "com.android.server.telecom",
        "com.google.android.dialer", "com.android.dialer", "com.android.incallui",
    )
    val SMS = setOf(
        "com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.mms",
    )
    val VOIP = mapOf(
        "com.whatsapp" to "whatsapp", "com.whatsapp.w4b" to "whatsapp",
        "org.telegram.messenger" to "telegram", "org.telegram.messenger.web" to "telegram", "org.telegram.messenger.beta" to "telegram",
        "org.thoughtcrime.securesms" to "signal", "im.molly.app" to "signal", "com.microsoft.teams" to "teams",
        "com.facebook.orca" to "messenger", "com.instagram.android" to "instagram",
        "com.skype.raider" to "skype", "com.google.android.apps.tachyon" to "meet",
        "com.discord" to "discord", "us.zoom.videomeetings" to "zoom", "com.viber.voip" to "viber",
    )
    val MESSAGING = VOIP.keys + SMS + setOf("com.google.android.apps.dynamite", "com.slack", "com.microsoft.teams")
    val EMAIL = setOf("com.google.android.gm", "com.samsung.android.email.provider", "com.microsoft.office.outlook")

    /** Bruit système désactivé par défaut (l'utilisateur peut le réactiver). */
    val DEFAULT_OFF = setOf(
        "android", "com.android.systemui", "com.samsung.android.lool", "com.android.vending",
        "com.google.android.gms", "com.samsung.android.app.smartcapture", "com.sec.android.app.launcher",
        "com.android.providers.downloads", "com.samsung.android.da.daagent", "com.google.android.apps.photos",
    )

    /** Calendrier/horloge : déjà synchronisés sous forme de données, inutile de doubler les alertes. */
    val SYNCED_ELSEWHERE = setOf(
        "com.samsung.android.calendar", "com.google.android.calendar", "com.sec.android.app.clockpackage",
        "com.google.android.deskclock",
    )
}

/**
 * Décide ce qui part vers la montre. Sans état Android : entièrement testé en JVM.
 * Gère : filtres par application, heures calmes, déduplication (même clé, même contenu, ou même
 * message reçu par deux applications SMS), extraction des seuls nouveaux messages d'une conversation.
 */
class NotificationPolicy(private val clock: () -> Long = System::currentTimeMillis) {
    private val lastFingerprint = LinkedHashMap<String, Pair<Int, Long>>()
    private val lastMessageTime = HashMap<String, Long>()
    private val crossApp = LinkedHashMap<Int, Long>()

    fun idFor(key: String): String = B64.encode(sha256(key.toByteArray(Charsets.UTF_8))).take(16)

    @Synchronized
    fun decide(n: NotificationInput, prefs: PolicyPrefs, minuteOfDay: Int, phoneInUse: Boolean): Decision {
        if (!prefs.enabled) return Decision.Skip("transfert désactivé")
        if (n.pkg in KnownApps.DIALERS) return Decision.Skip("appel géré par le module téléphonie")
        val mode = prefs.perApp[n.pkg] ?: if (n.pkg in KnownApps.DEFAULT_OFF || n.pkg in KnownApps.SYNCED_ELSEWHERE) AppMode.OFF else prefs.defaultMode
        if (mode == AppMode.OFF) return Decision.Skip("application désactivée")

        val isCall = n.category == "call" || n.isCallStyle
        if (isCall && prefs.forwardVoipCalls && n.pkg in KnownApps.VOIP) {
            val answer = n.actions.indexOfFirst { it.semantic == SEMANTIC_CALL || it.label.lowercase().let { l -> l.contains("répondre") || l.contains("repondre") || l.contains("answer") || l.contains("accept") || l.contains("décrocher") } }
            val decline = n.actions.indexOfFirst { it.semantic == SEMANTIC_DECLINE || it.label.lowercase().let { l -> l.contains("refuser") || l.contains("decline") || l.contains("raccrocher") || l.contains("hang") || l.contains("ignore") } }
            val src = KnownApps.VOIP[n.pkg] ?: "other"
            val name = n.title.ifBlank { n.appLabel }
            // Entrant seulement si Android le dit (CallStyle), ou s'il y a un bouton « Répondre » et rien qui indique
            // un appel sortant / en cours. Un appel que VOUS passez (« Appel sortant », « Sonnerie… ») n'est jamais
            // annoncé comme entrant.
            val incoming = when (n.callType) {
                1 -> true
                2, 3 -> false
                else -> answer >= 0 && looksIncoming((n.text + " " + n.bigText).lowercase())
            }
            if (!incoming) {
                if (answeredKeys.contains(n.key)) return Decision.Skip("appel en cours déjà signalé")
                // Appel entrant décroché (sur le téléphone ou ailleurs) : même notification, ou nouvelle notification
                // « en cours » de la même app (Telegram, WhatsApp… changent parfois d'identifiant). On le signale une fois,
                // avec l'identifiant de l'appel qui sonnait.
                val origin = when {
                    ringing.containsKey(n.key) -> n.key
                    else -> ringing.entries.firstOrNull { it.value == n.pkg }?.key
                        ?: pendingMissed.entries.firstOrNull { it.value.first == n.pkg && clock() - it.value.second < 10_000 }?.key
                }
                if (origin != null) {
                    ringing.remove(origin); pendingMissed.remove(origin)
                    val cid = cidFor(origin)
                    answeredKeys += n.key
                    alias[n.key] = cid
                    return Decision.VoipCall(CallEvent(cid = cid, state = "active", src = src, name = name, since = n.postTime, canAnswer = false),
                        null, decline.takeIf { it >= 0 })
                }
                return Decision.Skip("appel sortant ou en cours : rien à annoncer")
            }
            val fp = ("call" + n.key).hashCode()
            val prev = lastFingerprint[n.key]
            if ((n.isOngoing || ringing.containsKey(n.key)) && prev != null && prev.first == fp) return Decision.Skip("appel déjà signalé")
            remember(n.key, fp)
            ringing[n.key] = n.pkg
            return Decision.VoipCall(
                CallEvent(cid = idFor(n.key), state = "ringing", src = src, name = name, since = n.postTime, canAnswer = answer >= 0),
                answer.takeIf { it >= 0 }, decline.takeIf { it >= 0 },
            )
        }

        // L'appel manqué est déjà signalé par Poignet lui-même (« Appel WhatsApp manqué ») : pas de doublon.
        if (n.category == "missed_call" && prefs.forwardVoipCalls && n.pkg in KnownApps.VOIP) return Decision.Skip("appel manqué déjà signalé")
        if (n.isOngoing) return Decision.Skip("notification permanente")
        if (n.isGroupSummary) return Decision.Skip("résumé de groupe")
        if (n.isForegroundService) return Decision.Skip("service de premier plan")
        if (n.isMediaStyle) return Decision.Skip("lecteur multimédia (géré par la télécommande)")
        if (n.importance in 0..2) return Decision.Skip("importance faible")

        val conv = n.messages.isNotEmpty() || n.category == "msg" || n.pkg in KnownApps.MESSAGING
        if (mode == AppMode.CONVERSATIONS_ONLY && !conv) return Decision.Skip("seules les conversations sont transférées")

        // Corps : seulement les nouveaux messages d'une conversation.
        val body: String
        val title: String
        if (n.messages.isNotEmpty()) {
            // Conversation jamais vue (premier message, ou Poignet redémarré) : seulement ce qui est récent, pas tout
            // l'historique non lu.
            val since = lastMessageTime[n.key] ?: (n.postTime - 60_000).coerceAtLeast(0)
            val newer = n.messages.filter { it.time > since }.ifEmpty { if (lastMessageTime.containsKey(n.key)) emptyList() else n.messages.takeLast(1) }
            if (newer.isEmpty()) return Decision.Skip("mise à jour sans nouveau message")
            lastMessageTime[n.key] = newer.maxOf { it.time }
            // MessagingStyle : un expéditeur absent désigne l'utilisateur (sauf si l'app n'indique jamais d'expéditeur).
            val appUsesSenders = n.messages.any { it.sender.isNotBlank() }
            val fresh = newer.filterNot { m ->
                (appUsesSenders && m.sender.isBlank()) || (n.selfName.isNotBlank() && m.sender == n.selfName)
            }
            if (fresh.isEmpty()) return Decision.Skip("votre propre message (réponse envoyée)")
            val group = n.conversationTitle.isNotBlank()
            body = fresh.takeLast(5).joinToString("\n") { if (group) "${it.sender} : ${it.text}" else it.text }
            title = n.conversationTitle.ifBlank { fresh.last().sender.ifBlank { n.title } }
            if (lastMessageTime.size > 500) lastMessageTime.remove(lastMessageTime.keys.first())
        } else {
            body = n.bigText.ifBlank { n.text }
            title = n.title
        }
        if (title.isBlank() && body.isBlank()) return Decision.Skip("vide")

        val fp = (n.pkg + "\u0000" + title + "\u0000" + body).hashCode()
        val now = clock()
        val prev = lastFingerprint[n.key]
        if (prev != null && prev.first == fp && now - prev.second < 10 * 60_000) return Decision.Skip("doublon (même contenu)")
        // Même SMS affiché par deux applications de messagerie (ex. Samsung Messages + Google Messages).
        if (n.pkg in KnownApps.SMS) {
            val cross = (title + "\u0000" + body).hashCode()
            val seen = crossApp[cross]
            if (seen != null && now - seen < 60_000 && prev == null) return Decision.Skip("doublon (autre application SMS)")
            crossApp[cross] = now
            if (crossApp.size > 200) crossApp.remove(crossApp.keys.first())
        }
        remember(n.key, fp)

        val quiet = inQuietHours(prefs, minuteOfDay)
        val silent = mode == AppMode.SILENT || quiet || (prefs.silentWhenPhoneInUse && phoneInUse)
        return Decision.Forward(
            Notif(
                id = idFor(n.key), pkg = n.pkg, app = n.appLabel,
                title = title.take(200), body = body.take(1500), time = n.postTime,
                cat = category(n), conv = conv,
                acts = n.actions.mapIndexedNotNull { i, a ->
                    if (a.label.isBlank()) null else NotifAction(i, a.label.take(40), a.hasRemoteInput, a.choices.take(6))
                }.take(4),
                silent = silent,
            ),
        )
    }

    /** Appels entrants qui sonnent : clé -> application. */
    private val ringing = HashMap<String, String>()
    /** Notifications d'appels en cours (décrochés). */
    private val answeredKeys = HashSet<String>()
    /** Clé d'une notification « en cours » -> identifiant de l'appel qui sonnait (cid stable pour la montre). */
    private val alias = HashMap<String, String>()
    /** Appels dont la sonnerie a disparu : manqués, sauf si une notification « en cours » arrive juste après. */
    private val pendingMissed = HashMap<String, Pair<String, Long>>()

    @Synchronized
    fun cidFor(key: String): String = alias[key] ?: idFor(key)

    /**
     * Fin d'une notification d'appel VoIP : « pending » si l'appel sonnait (manqué, à confirmer par [confirmMissed]
     * après un court délai : l'app a pu remplacer la sonnerie par une notification « en cours »), « ended » s'il était
     * décroché, null sinon (appel sortant : rien à dire à la montre).
     */
    @Synchronized
    fun callEnded(key: String): String? {
        ringing.remove(key)?.let { pkg -> pendingMissed[key] = pkg to clock(); return "pending" }
        if (answeredKeys.remove(key)) { alias.remove(key); return "ended" }
        return null
    }

    /** true : l'appel est bien manqué (aucune notification « en cours » ne l'a repris entre-temps). */
    @Synchronized
    fun confirmMissed(key: String): Boolean = pendingMissed.remove(key) != null

    @Synchronized
    fun forget(key: String) {
        // lastMessageTime est conservé : une conversation réaffichée ne renvoie pas les anciens messages.
        lastFingerprint.remove(key)
    }

    private fun remember(key: String, fp: Int) {
        lastFingerprint[key] = fp to clock()
        if (lastFingerprint.size > 500) lastFingerprint.remove(lastFingerprint.keys.first())
    }

    private fun category(n: NotificationInput): String = when {
        n.category == "msg" || n.messages.isNotEmpty() || n.pkg in KnownApps.MESSAGING -> "msg"
        n.category == "email" || n.pkg in KnownApps.EMAIL -> "email"
        n.category == "social" -> "social"
        n.category == "event" || n.category == "reminder" || n.category == "alarm" -> "event"
        n.category == "call" || n.category == "missed_call" -> "call"
        else -> "other"
    }

    companion object {
        private val INCOMING_WORDS = listOf("entrant", "incoming", "vous appelle", "calling you", "is calling", "t'appelle", "appel de groupe entrant")
        private val OUTGOING_WORDS = listOf("sortant", "outgoing", "sonnerie", "ringing", "appel en cours", "en cours", "ongoing",
            "calling…", "calling...", "en attente de réponse", "connexion", "connecting")

        /** Texte d'une notification d'appel : entrant, sauf mention claire d'un appel sortant ou en cours. */
        fun looksIncoming(words: String): Boolean = INCOMING_WORDS.any { it in words } || OUTGOING_WORDS.none { it in words }

        /** Valeurs de Notification.Action.SEMANTIC_ACTION_* utiles. */
        const val SEMANTIC_CALL = 10
        /** Android n'a pas d'action sémantique « refuser » : valeur jamais émise, le refus est reconnu au libellé. */
        const val SEMANTIC_DECLINE = -1
        const val SEMANTIC_REPLY = 1

        fun inQuietHours(p: PolicyPrefs, minute: Int): Boolean {
            val s = p.quietStart ?: return false
            val e = p.quietEnd ?: return false
            return if (s <= e) minute in s until e else minute >= s || minute < e
        }
    }
}
