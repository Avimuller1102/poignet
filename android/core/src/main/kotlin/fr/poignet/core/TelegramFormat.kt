package fr.poignet.core

/**
 * « Relais Telegram » : la montre seule, sans iPhone ni ordinateur, gratuitement.
 *
 * Principe : depuis juin 2026, l'app Telegram officielle existe en app Apple Watch **autonome** (watchOS 26) :
 * connectée à Internet (Wi-Fi connu, point d'accès du téléphone ou forfait), elle reçoit ses notifications
 * directement des serveurs de Telegram, iPhone éteint ou absent. Elle s'installe depuis l'App Store de la
 * montre et ne s'expire jamais (rien à renouveler tous les 7 jours).
 *
 * Le téléphone Android envoie chaque notification et chaque appel, par l'API Bot gratuite de Telegram, à un
 * bot personnel créé par l'utilisateur (@BotFather). La conversation avec ce bot s'affiche alors au poignet.
 *
 * Ce module ne fait que la mise en forme et les contrôles (testés) ; l'envoi HTTP est dans l'app Android.
 */
object TelegramFormat {
    /** [buttons] : boutons sous le message (texte affiché, donnée renvoyée). [cid] : appel concerné. */
    data class Out(
        val text: String,
        val silent: Boolean = false,
        val buttons: List<List<Pair<String, String>>> = emptyList(),
        val cid: String? = null,
        /** Notification Android d'origine (pour y répondre ou la marquer comme lue depuis la montre). */
        val notifId: String? = null,
        /** Action Android qui accepte une réponse écrite (RemoteInput), si la notification en a une. */
        val replyAction: Int? = null,
        /** Réponses rapides proposées en boutons (même ordre que les boutons « q|i »). */
        val quick: List<String> = emptyList(),
        /** Titre de la conversation (« Maman · WhatsApp »), pour confirmer à qui part une réponse. */
        val label: String = "",
    )

    /** Réponses rapides par défaut quand Android n'en suggère pas (courtes : faciles à toucher au poignet). */
    val DEFAULT_QUICK = listOf("👍", "OK", "J'arrive", "Je te rappelle")

    /** Commande reçue de la montre pour un appel. */
    sealed interface Command {
        data object Accept : Command
        data object Reject : Command
        data object Silence : Command
        /** Refuser l'appel (s'il sonne) et envoyer ce SMS à l'appelant. */
        data class Sms(val text: String) : Command
    }

    /** Applications Telegram Android dont on masque, sur le téléphone, les notifications du bot (anti-boucle). */
    val TELEGRAM_PACKAGES = setOf(
        "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.messenger.beta",
        "org.telegram.plus", "org.thunderdog.challegram", "tw.nekomimi.nekogram", "xyz.nextalone.nagram",
        "org.telegram.mdgram", "org.forkclient.messenger",
    )

    /** Jeton fourni par @BotFather : « 123456789:AA… ». */
    private val TOKEN = Regex("^[0-9]{5,16}:[A-Za-z0-9_-]{30,64}$")

    fun isValidToken(token: String) = TOKEN.matches(token.trim())

    /** Limite de l'API Bot : 4 096 caractères par message. On garde une marge. */
    private const val MAX_CHARS = 1500

    fun from(msg: Msg, prefs: RelayFormat.Prefs, quickReplies: List<String> = emptyList()): Out? = when (msg) {
        is Notif -> if (prefs.notifications) notif(msg, prefs.discreet) else null
        is CallEvent -> if (prefs.calls) call(msg, quickReplies) else null
        else -> null
    }

    /** Aide affichée sous un appel entrant, pour les apps montre qui n'affichent pas les boutons. */
    const val CALL_HINT = "Répondez 1 pour décrocher, 2 pour refuser, 3 pour couper la sonnerie, ou écrivez un texte : il part en SMS."
    const val CALL_HINT_NO_SMS = "Répondez 1 pour décrocher, 2 pour refuser, 3 pour couper la sonnerie."

    /** Donnée d'un bouton (64 octets maximum côté Telegram). « * » = l'appel qui sonne. */
    private fun data(cmd: String, cid: String, extra: String = ""): String {
        val d = "$cmd|$cid$extra"
        return if (d.toByteArray().size <= 64) d else "$cmd|*$extra"
    }

    fun callButtons(cid: String, quickReplies: List<String>): List<List<Pair<String, String>>> {
        val rows = mutableListOf(
            listOf("✅ Décrocher" to data("a", cid), "❌ Refuser" to data("r", cid)),
            listOf("🔕 Silence" to data("m", cid)),
        )
        quickReplies.take(3).forEachIndexed { i, q -> rows += listOf("💬 ${q.take(40)}" to data("s", cid, "|$i")) }
        return rows
    }

    /** Bouton touché sur la montre : (commande, cid ou « * », index de réponse rapide). */
    data class Callback(val cmd: Command?, val cid: String, val quick: Int?)

    fun parseCallback(d: String, quickReplies: List<String>): Callback? {
        val parts = d.split('|')
        if (parts.size < 2) return null
        val quick = parts.getOrNull(2)?.toIntOrNull()
        val cmd = when (parts[0]) {
            "a" -> Command.Accept
            "r" -> Command.Reject
            "m" -> Command.Silence
            "s" -> quickReplies.getOrNull(quick ?: -1)?.let { Command.Sms(it) } ?: return null
            else -> return null
        }
        return Callback(cmd, parts[1], quick)
    }

    /** Réponse écrite (ou dictée) dans la conversation du bot pendant un appel. */
    fun parseReply(text: String?): Command? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t.startsWith("/")) return null
        val k = t.lowercase().trimEnd('.', '!', ' ')
        return when (k) {
            "1", "ok", "oui", "décroche", "décrocher", "decroche", "decrocher", "répondre", "repondre", "👍", "✅", "📞" -> Command.Accept
            "2", "non", "refuse", "refuser", "raccroche", "raccrocher", "👎", "❌" -> Command.Reject
            "3", "silence", "chut", "🔕", "🤫" -> Command.Silence
            else -> Command.Sms(t.take(600))
        }
    }

    private fun notif(n: Notif, discreet: Boolean): Out? {
        // « Silencieux » (heures calmes, téléphone en main…) = envoyé sans vibrer, jamais perdu.
        val m = RelayFormat.from(n.copy(silent = false), "x".repeat(16), RelayFormat.Prefs(discreet = discreet)) ?: return null
        val reply = n.acts.firstOrNull { it.input }
        val quick = if (reply == null) emptyList() else (reply.sugg.filter { it.isNotBlank() } + DEFAULT_QUICK).distinct().take(3)
        val rows = mutableListOf<List<Pair<String, String>>>()
        if (quick.isNotEmpty()) rows += quick.mapIndexed { i, q -> "💬 ${q.take(24)}" to "q|$i" }.chunked(2)
        rows += listOf("✓ Lu" to "l")
        val label = if (discreet) n.app.ifBlank { "Téléphone" } else m.title
        return Out(clip("${m.title}\n${m.message}"), silent = n.silent, buttons = rows, notifId = n.id, replyAction = reply?.i, quick = quick, label = label)
    }

    /** Bouton touché sous une notification : réponse rapide n° [quick], ou « marquer comme lu ». */
    sealed interface NotifTap {
        data class Quick(val index: Int) : NotifTap
        data object Read : NotifTap
    }

    fun parseNotifTap(d: String): NotifTap? = when {
        d == "l" -> NotifTap.Read
        d.startsWith("q|") -> d.removePrefix("q|").toIntOrNull()?.let { NotifTap.Quick(it) }
        else -> null
    }

    /** Commandes du bot (menu « / » de Telegram). */
    enum class BotCommand(val cmd: String, val help: String) {
        HELP("aide", "Mode d'emploi"),
        STATUS("etat", "Batterie et sonnerie du téléphone"),
        RING("sonner", "Faire sonner le téléphone (le retrouver)"),
        STOP("stop", "Arrêter la sonnerie du téléphone"),
    }

    fun parseBotCommand(text: String?): BotCommand? {
        val t = text?.trim()?.lowercase() ?: return null
        if (!t.startsWith("/")) return null
        val c = t.removePrefix("/").substringBefore(' ').substringBefore('@')
        return when (c) {
            "start", "aide", "help" -> BotCommand.HELP
            "etat", "état", "status" -> BotCommand.STATUS
            "sonner", "ring", "trouver" -> BotCommand.RING
            "stop", "arreter", "arrêter" -> BotCommand.STOP
            else -> null
        }
    }

    val HELP_TEXT = """
        |Poignet est relié à cette montre ✅
        |
        |• Notifications : texte complet, comme sur le téléphone.
        |• Répondre à un message (WhatsApp, SMS…) : touchez une réponse rapide 💬, ou répondez à la notification (« Répondre ») en dictant ou en écrivant.
        |  Sans « Répondre », votre texte part à la dernière conversation reçue (moins de 15 min) ; Poignet confirme toujours à qui.
        |• ✓ Lu : marque le message comme lu sur le téléphone.
        |• Appels : ✅ Décrocher, ❌ Refuser, 🔕 Silence, ou réponse SMS. Sans boutons : 1, 2, 3 ou un texte.
        |• /sonner : faire sonner le téléphone · /stop · /etat : batterie.
    """.trimMargin()

    /** Qui reçoit un texte écrit dans la conversation du bot (hors appel qui sonne). */
    sealed interface ReplyTarget {
        data class ToNotif(val sent: Sent) : ReplyTarget
        data class ToCaller(val call: CallEvent) : ReplyTarget
        data class None(val why: String) : ReplyTarget
    }

    /** Message de notification déjà envoyé à la montre. */
    data class Sent(val notifId: String, val replyAction: Int?, val quick: List<String>, val label: String, val at: Long)

    /** Fenêtre pendant laquelle un texte sans « Répondre » part à la dernière conversation. */
    const val PLAIN_REPLY_WINDOW_MS = 15 * 60_000L

    /**
     * Choix du destinataire : la notification citée (« Répondre ») d'abord ; sinon le plus récent entre la
     * dernière conversation et le dernier appel manqué, s'il date de moins de 15 min.
     */
    fun pickReplyTarget(quoted: Sent?, lastNotif: Sent?, lastMissed: Pair<CallEvent, Long>?, now: Long): ReplyTarget {
        if (quoted != null) return if (quoted.replyAction != null) ReplyTarget.ToNotif(quoted)
        else ReplyTarget.None("Ce message ne permet pas de réponse (l'application ne la propose pas).")
        val n = lastNotif?.takeIf { it.replyAction != null && now - it.at < PLAIN_REPLY_WINDOW_MS }
        val c = lastMissed?.takeIf { now - it.second < PLAIN_REPLY_WINDOW_MS && it.first.src == "gsm" && it.first.num.isNotBlank() }
        return when {
            n != null && (c == null || n.at >= c.second) -> ReplyTarget.ToNotif(n)
            c != null -> ReplyTarget.ToCaller(c.first)
            else -> ReplyTarget.None("À qui répondre ? Utilisez « Répondre » sur la notification voulue (ou une réponse rapide 💬).")
        }
    }

    private fun call(c: CallEvent, quickReplies: List<String>): Out? {
        val m = RelayFormat.from(c, "x".repeat(16), RelayFormat.Prefs()) ?: return null
        val canSms = c.src == "gsm" && c.num.isNotBlank()
        return if (c.state == "ringing") {
            val canAct = c.canAnswer
            Out(
                clip("📞 ${m.title}\n${m.message}" + if (canAct) "\n\n" + (if (canSms) CALL_HINT else CALL_HINT_NO_SMS) else ""),
                buttons = if (canAct) callButtons(c.cid, if (canSms) quickReplies else emptyList()) else emptyList(),
                cid = c.cid,
            )
        } else {
            Out(clip("❌ ${m.title}\n${m.message}" + if (canSms) "\n\nÉcrivez un texte : il part en SMS à ${c.name.ifBlank { c.num }}." else ""), cid = c.cid)
        }
    }

    /**
     * Notification Android venant du bot lui-même (Telegram du téléphone) : à masquer et à ne jamais
     * renvoyer, sinon chaque message reviendrait en boucle.
     */
    fun isOwnBotNotification(pkg: String, title: String?, botName: String, text: String? = null): Boolean {
        if (pkg !in TELEGRAM_PACKAGES) return false
        if (text != null && MARK in text) return true // marque invisible : marche même si le bot a été renommé
        if (botName.isBlank()) return false
        val t = title?.trim().orEmpty()
        return t.equals(botName, ignoreCase = true) || t.startsWith("$botName ", ignoreCase = true) ||
            t.startsWith("$botName:", ignoreCase = true) || t.startsWith("$botName (", ignoreCase = true)
    }

    /** Caractère invisible placé au début de chaque message du bot, pour le reconnaître à coup sûr. */
    const val MARK = "\u2063"

    private fun clip(s: String) = if (s.length <= MAX_CHARS) s else s.take(MAX_CHARS - 1).trimEnd() + "…"
}
