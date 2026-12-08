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
    data class Out(val text: String, val silent: Boolean = false)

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

    fun from(msg: Msg, prefs: RelayFormat.Prefs): Out? = when (msg) {
        is Notif -> if (prefs.notifications) notif(msg, prefs.discreet) else null
        is CallEvent -> if (prefs.calls) call(msg) else null
        else -> null
    }

    private fun notif(n: Notif, discreet: Boolean): Out? {
        if (n.silent) return null
        val m = RelayFormat.from(n, "x".repeat(16), RelayFormat.Prefs(discreet = discreet)) ?: return null
        return Out(clip("${m.title}\n${m.message}"))
    }

    private fun call(c: CallEvent): Out? {
        val m = RelayFormat.from(c, "x".repeat(16), RelayFormat.Prefs()) ?: return null
        val icon = if (c.state == "ringing") "📞" else "❌"
        return Out(clip("$icon ${m.title}\n${m.message}"))
    }

    /**
     * Notification Android venant du bot lui-même (Telegram du téléphone) : à masquer et à ne jamais
     * renvoyer, sinon chaque message reviendrait en boucle.
     */
    fun isOwnBotNotification(pkg: String, title: String?, botName: String): Boolean {
        if (pkg !in TELEGRAM_PACKAGES || botName.isBlank()) return false
        val t = title?.trim().orEmpty()
        return t.equals(botName, ignoreCase = true) || t.startsWith("$botName ", ignoreCase = true) ||
            t.startsWith("$botName:", ignoreCase = true) || t.startsWith("$botName (", ignoreCase = true)
    }

    private fun clip(s: String) = if (s.length <= MAX_CHARS) s else s.take(MAX_CHARS - 1).trimEnd() + "…"
}
