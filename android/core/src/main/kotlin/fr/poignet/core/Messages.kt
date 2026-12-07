package fr.poignet.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Messages applicatifs (JSON UTF-8, discriminant "t"). Ils voyagent toujours chiffrés dans une [Envelope].
 * Champs courts : la liaison BLE transporte ~180 octets par fragment.
 * Les types inconnus sont ignorés (compatibilité ascendante).
 */
const val PROTOCOL_VERSION = 1

@Serializable
sealed class Msg

// ───────────────────────── Téléphone -> montre ─────────────────────────

@Serializable @SerialName("welcome")
data class Welcome(
    val v: Int = PROTOCOL_VERSION,
    val phone: String = "",
    val ver: String = "",
    /** Adresses "ip:port" du serveur local du téléphone (Wi-Fi / point d'accès). */
    val lan: List<String> = emptyList(),
    /** Plus haute séquence montre->téléphone reçue (accusé de réception). */
    val ack: Long = 0,
) : Msg()

@Serializable
data class NotifAction(
    val i: Int,
    val l: String,
    /** L'action accepte du texte (RemoteInput). */
    val input: Boolean = false,
    /** Réponses suggérées par Android (Smart Reply) ou l'utilisateur. */
    val sugg: List<String> = emptyList(),
)

@Serializable @SerialName("notif")
data class Notif(
    val id: String,
    val pkg: String,
    val app: String,
    val title: String = "",
    val body: String = "",
    val time: Long = 0,
    /** msg | email | social | call | event | other */
    val cat: String = "other",
    val conv: Boolean = false,
    /** Miniature JPEG base64url (avatar ou image jointe), facultative. */
    val img: String? = null,
    val acts: List<NotifAction> = emptyList(),
    /** Mise à jour discrète (pas de vibration). */
    val silent: Boolean = false,
) : Msg()

@Serializable @SerialName("remove")
data class Remove(val id: String) : Msg()

@Serializable @SerialName("sync")
data class SyncIds(val ids: List<String>) : Msg()

@Serializable @SerialName("status")
data class PhoneStatus(
    val bat: Int,
    val chg: Boolean,
    /** normal | vibrate | silent */
    val ringer: String = "normal",
    val dnd: Boolean = false,
) : Msg()

@Serializable @SerialName("call")
data class CallEvent(
    val cid: String,
    /** ringing | dialing | active | held | ended | missed */
    val state: String,
    /** gsm | whatsapp | telegram | signal | messenger | other */
    val src: String = "gsm",
    val name: String = "",
    val num: String = "",
    val photo: String? = null,
    val since: Long = 0,
    /** Les commandes accept/reject sont exécutables depuis la montre. */
    val canAnswer: Boolean = true,
) : Msg()

@Serializable
data class CallLogItem(val name: String = "", val num: String, val type: String, val time: Long, val dur: Long = 0)

@Serializable @SerialName("calllog")
data class CallLog(val items: List<CallLogItem>) : Msg()

@Serializable
data class Contact(val n: String, val p: List<String>, val fav: Boolean = false)

@Serializable @SerialName("contacts")
data class Contacts(val part: Int, val of: Int, val h: String, val items: List<Contact>) : Msg()

@Serializable
data class CalEvent(
    val k: String,
    val title: String,
    val s: Long,
    val e: Long,
    val ad: Boolean = false,
    val loc: String = "",
    val cal: String = "",
    val col: Int = 0,
    val rm: List<Int> = emptyList(),
)

@Serializable @SerialName("cal")
data class CalendarSync(val h: String, val from: Long, val to: Long, val ev: List<CalEvent>) : Msg()

@Serializable @SerialName("alarm")
data class NextAlarm(val at: Long? = null, val pkg: String = "") : Msg()

@Serializable @SerialName("media")
data class MediaState(
    val on: Boolean,
    val app: String = "",
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val vol: Float = 0f,
) : Msg()

@Serializable @SerialName("weather")
data class Weather(
    val place: String,
    val temp: Double,
    /** Code météo WMO. */
    val code: Int,
    val hi: Double,
    val lo: Double,
    val at: Long,
) : Msg()

@Serializable @SerialName("findwatch")
data class FindWatch(val on: Boolean = true) : Msg()

@Serializable @SerialName("ring")
data class RingState(val on: Boolean) : Msg()

@Serializable @SerialName("cam")
data class CameraState(
    /** closed | open | captured | error | needs_user */
    val state: String,
    val frame: String? = null,
    val msg: String = "",
) : Msg()

// ───────────────────────── Montre -> téléphone ─────────────────────────

@Serializable @SerialName("hello")
data class Hello(
    val v: Int = PROTOCOL_VERSION,
    /** Jeton APNs hexadécimal de l'app montre (absent si push non disponible). */
    val token: String? = null,
    /** dev | prod (environnement APNs). */
    val env: String = "dev",
    val model: String = "",
    val os: String = "",
    val bat: Int = -1,
    val ver: String = "",
    /** Plus haute séquence téléphone->montre reçue : le téléphone purge sa file jusque-là. */
    val since: Long = 0,
    /** Empreintes des données déjà en cache (évite les renvois). */
    val calH: String = "",
    val ctH: String = "",
    /** Identifiant (bundle ID) de l'app montre : sujet APNs, évite une saisie manuelle sur le téléphone. */
    val bid: String = "",
) : Msg()

@Serializable @SerialName("ack")
data class Ack(val upTo: Long) : Msg()

@Serializable @SerialName("dismiss")
data class Dismiss(val id: String) : Msg()

@Serializable @SerialName("read")
data class MarkRead(val id: String) : Msg()

@Serializable @SerialName("action")
data class RunAction(val id: String, val i: Int, val text: String? = null) : Msg()

@Serializable @SerialName("findphone")
data class FindPhone(val on: Boolean) : Msg()

@Serializable @SerialName("mediacmd")
data class MediaCmd(
    /** toggle | play | pause | next | prev | vol */
    val cmd: String,
    val v: Float? = null,
) : Msg()

@Serializable @SerialName("callcmd")
data class CallCmd(
    /** accept | reject | end | silence | dial | sms */
    val cmd: String,
    val cid: String? = null,
    val num: String? = null,
    val text: String? = null,
) : Msg()

@Serializable @SerialName("req")
data class DataRequest(
    /** calllog | contacts | cal | weather | status | all */
    val what: String,
) : Msg()

@Serializable
data class HealthSample(
    /** steps | hr | energy | distance | sleep | workout | spo2 | rhr */
    val k: String,
    val s: Long,
    val e: Long,
    val v: Double,
    val u: String = "",
    /** Pour sleep : stade (awake|rem|core|deep|asleep) ; pour workout : type. */
    val x: String = "",
)

@Serializable @SerialName("health")
data class HealthBatch(val items: List<HealthSample>, val anchor: String = "") : Msg()

@Serializable @SerialName("camcmd")
data class CameraCmd(
    /** open | shutter | close | flip | timer */
    val cmd: String,
    val v: Int? = null,
) : Msg()

@Serializable @SerialName("watchstat")
data class WatchStatus(val bat: Int, val chg: Boolean = false) : Msg()

@Serializable @SerialName("ping")
data class Ping(val at: Long = 0) : Msg()

object MsgCodec {
    val json = Json {
        classDiscriminator = "t"
        ignoreUnknownKeys = true
        encodeDefaults = false
        explicitNulls = false
    }

    fun encode(m: Msg): ByteArray = json.encodeToString(Msg.serializer(), m).toByteArray(Charsets.UTF_8)

    /** Null si le JSON est invalide ou le type inconnu (on ignore silencieusement). */
    fun decode(b: ByteArray): Msg? = runCatching { json.decodeFromString(Msg.serializer(), String(b, Charsets.UTF_8)) }.getOrNull()

    fun typeOf(b: ByteArray): String? = runCatching {
        json.parseToJsonElement(String(b, Charsets.UTF_8)).jsonObject["t"]?.jsonPrimitive?.content
    }.getOrNull()

    fun raw(b: ByteArray): JsonObject? = runCatching { json.parseToJsonElement(String(b, Charsets.UTF_8)).jsonObject }.getOrNull()
}
