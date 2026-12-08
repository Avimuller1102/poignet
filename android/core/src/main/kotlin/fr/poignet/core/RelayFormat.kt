package fr.poignet.core

import kotlinx.serialization.Serializable
import java.security.SecureRandom

/**
 * « Relais iPhone » : transforme notifications et appels en messages ntfy (https://ntfy.sh, logiciel libre).
 *
 * Principe : l'app gratuite « ntfy » de l'App Store, installée sur l'iPhone jumelé à la montre, reçoit ces
 * messages. watchOS recopie alors les alertes de l'iPhone sur la montre, comme pour n'importe quelle app :
 * écran éteint, app Poignet fermée, sans compte Apple payant et sans réinstallation tous les 7 jours.
 * L'iPhone doit rester allumé et connecté à Internet (il peut rester à la maison) ; la montre reçoit les
 * alertes par Bluetooth près de l'iPhone, sinon par Wi-Fi (connu, ou point d'accès du téléphone Android).
 *
 * Ce module ne fait que la mise en forme (testée) ; l'envoi HTTP est dans l'app Android.
 */
object RelayFormat {
    /** Corps JSON publié à la racine du serveur ntfy (POST https://ntfy.sh/). */
    @Serializable
    data class NtfyMessage(
        val topic: String,
        val title: String,
        val message: String,
        /** 1 à 5. Sur iPhone : 3 = normale, 4 = « urgente » (time-sensitive), 5 = urgente aussi (critique si autorisé). */
        val priority: Int = 3,
        val tags: List<String> = emptyList(),
    )

    data class Prefs(
        val notifications: Boolean = true,
        val calls: Boolean = true,
        /** Ne transmet ni le texte des messages ni le titre (seulement l'app) : rien de lisible ne transite par le serveur. */
        val discreet: Boolean = false,
    )

    /** Taille maximale d'un message ntfy : 4 096 octets. On garde une large marge (texte UTF-8 multi-octets). */
    private const val MAX_BODY_CHARS = 900

    private val TOPIC = Regex("^[-_A-Za-z0-9]{16,64}$")

    /** Nom de canal valide et difficile à deviner (le nom du canal fait office de mot de passe sur ntfy.sh). */
    fun isValidTopic(topic: String) = TOPIC.matches(topic)

    fun newTopic(random: java.util.Random = SecureRandom()): String {
        val alphabet = "abcdefghijkmnpqrstuvwxyz23456789" // sans 0/o/1/l : plus facile à recopier sur l'iPhone
        return "poignet-" + (1..20).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    fun from(msg: Msg, topic: String, prefs: Prefs): NtfyMessage? = when (msg) {
        is Notif -> if (prefs.notifications) notif(msg, topic, prefs.discreet) else null
        is CallEvent -> if (prefs.calls) call(msg, topic) else null
        else -> null
    }

    private fun notif(n: Notif, topic: String, discreet: Boolean): NtfyMessage? {
        // Mise à jour discrète d'une notification déjà affichée : pas de nouvelle alerte sur l'iPhone.
        if (n.silent) return null
        if (discreet) {
            val what = when (n.cat) { "msg", "social" -> "Nouveau message"; "email" -> "Nouvel e-mail"; else -> "Nouvelle notification" }
            return NtfyMessage(topic, title = n.app.ifBlank { "Téléphone" }, message = what)
        }
        val title = when {
            n.title.isBlank() -> n.app
            n.app.isBlank() || n.title.contains(n.app, ignoreCase = true) -> n.title
            else -> "${n.title} · ${n.app}"
        }
        val body = n.body.trim().ifBlank { if (n.title.isBlank()) "Nouvelle notification" else n.app.ifBlank { "Nouvelle notification" } }
        return NtfyMessage(topic, title = title.take(120), message = shorten(body))
    }

    private fun call(c: CallEvent, topic: String): NtfyMessage? {
        val who = callerLabel(c)
        val via = when (c.src) {
            "gsm" -> ""
            "whatsapp" -> " WhatsApp"; "telegram" -> " Telegram"; "signal" -> " Signal"; "messenger" -> " Messenger"
            "instagram" -> " Instagram"; "meet" -> " Meet"; "discord" -> " Discord"; "zoom" -> " Zoom"; "viber" -> " Viber"
            "skype" -> " Skype"; "teams" -> " Teams"
            else -> " (application)"
        }
        return when (c.state) {
            // Priorité 5 : sonnerie même en mode « urgent », et bannière immédiate au poignet.
            "ringing" -> NtfyMessage(topic, title = "Appel$via entrant", message = who, priority = 5, tags = listOf("telephone_receiver"))
            "missed" -> NtfyMessage(topic, title = "Appel$via manqué", message = who, priority = 4, tags = listOf("x"))
            else -> null
        }
    }

    fun callerLabel(c: CallEvent): String = when {
        c.name.isNotBlank() && c.num.isNotBlank() -> "${c.name}\n${c.num}"
        c.name.isNotBlank() -> c.name
        c.num.isNotBlank() -> c.num
        else -> "Numéro masqué"
    }

    private fun shorten(s: String) = if (s.length <= MAX_BODY_CHARS) s else s.take(MAX_BODY_CHARS - 1).trimEnd() + "…"
}
