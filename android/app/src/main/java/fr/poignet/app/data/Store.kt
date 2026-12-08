package fr.poignet.app.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import fr.poignet.core.AppMode
import fr.poignet.core.B64
import fr.poignet.core.PolicyPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Chiffrement local des secrets (clé de jumelage, clé APNs .p8) par une clé AES matérielle
 * de l'Android Keystore, non exportable. Le fichier de préférences ne contient que du chiffré.
 */
object KeyVault {
    private const val ALIAS = "poignet-vault-v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun wrap(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return B64.encode(c.iv) + "." + B64.encode(c.doFinal(plain))
    }

    fun unwrap(s: String): ByteArray? = runCatching {
        val (iv, ct) = s.split('.').let { B64.decode(it[0]) to B64.decode(it[1]) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        c.doFinal(ct)
    }.getOrNull()
}

@Serializable
data class CallPrefs(
    val forwardCalls: Boolean = true,
    val showCallerPhoto: Boolean = true,
    val quickReplies: List<String> = listOf(
        "Je ne peux pas répondre, je te rappelle.",
        "En réunion, je te rappelle plus tard.",
        "J'arrive.",
        "Envoie-moi un message.",
    ),
    /** Quand on décroche depuis la montre : activer le haut-parleur du téléphone si possible. */
    val speakerOnAnswer: Boolean = false,
)

@Serializable
data class FeaturePrefs(
    val calendar: Boolean = true,
    val contacts: Boolean = true,
    val media: Boolean = true,
    val weather: Boolean = false,
    val health: Boolean = false,
    val alarms: Boolean = true,
    val lan: Boolean = true,
    val ble: Boolean = true,
    val push: Boolean = true,
)

@Serializable
data class WatchInfo(
    val name: String = "",
    val model: String = "",
    val os: String = "",
    val appVersion: String = "",
    val apnsToken: String = "",
    val apnsEnv: String = "dev",
    /** Bundle ID annoncé par l'app montre (prioritaire sur la saisie manuelle). */
    val bundleId: String = "",
    val battery: Int = -1,
    val charging: Boolean = false,
    val lastSeen: Long = 0,
)

@Serializable
data class ApnsSettings(
    val teamId: String = "",
    val keyId: String = "",
    val bundleId: String = "fr.poignet.watch",
    val sandbox: Boolean = true,
)

/** Relais iPhone (app ntfy) : voir fr.poignet.core.RelayFormat. */
@Serializable
data class RelayPrefs(
    val enabled: Boolean = false,
    val server: String = Store.DEFAULT_NTFY,
    val topic: String = "",
    val notifications: Boolean = true,
    val calls: Boolean = true,
    val discreet: Boolean = false,
    /** Pas de doublon : quand l'app Poignet de la montre est connectée en direct, elle affiche déjà tout. */
    val skipWhenWatchAppConnected: Boolean = true,
)

/** Relais Telegram (montre seule, sans iPhone) : voir fr.poignet.core.TelegramFormat. */
@Serializable
data class TelegramPrefs(
    val enabled: Boolean = false,
    /** Conversation privée avec le bot (obtenue après « Démarrer » dans Telegram). 0 = pas encore associée. */
    val chatId: Long = 0,
    /** Nom affiché du bot : sert à masquer ses notifications sur le téléphone (anti-boucle). */
    val botName: String = "",
    val botUsername: String = "",
    val notifications: Boolean = true,
    val calls: Boolean = true,
    val discreet: Boolean = false,
    val skipWhenWatchAppConnected: Boolean = true,
    /** Message lu ou effacé sur le téléphone : effacé aussi de la conversation de la montre. */
    val cleanRead: Boolean = true,
)

/** Préférences de l'application ; les secrets passent par [KeyVault]. */
class Store(ctx: Context) {
    companion object {
        const val DEFAULT_NTFY = "https://ntfy.sh"
    }

    private val sp: SharedPreferences = ctx.getSharedPreferences("poignet", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private inline fun <reified T> read(key: String, def: T): T =
        sp.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() } ?: def

    private inline fun <reified T> write(key: String, v: T) = sp.edit().putString(key, json.encodeToString(v)).apply()

    private val _policy = MutableStateFlow(read("policy", PolicyPrefs()))
    val policy: StateFlow<PolicyPrefs> = _policy
    fun updatePolicy(f: (PolicyPrefs) -> PolicyPrefs) { _policy.value = f(_policy.value); write("policy", _policy.value) }
    fun setAppMode(pkg: String, mode: AppMode) = updatePolicy { it.copy(perApp = it.perApp + (pkg to mode)) }

    private val _calls = MutableStateFlow(read("calls", CallPrefs()))
    val calls: StateFlow<CallPrefs> = _calls
    fun updateCalls(f: (CallPrefs) -> CallPrefs) { _calls.value = f(_calls.value); write("calls", _calls.value) }

    private val _features = MutableStateFlow(read("features", FeaturePrefs()))
    val features: StateFlow<FeaturePrefs> = _features
    fun updateFeatures(f: (FeaturePrefs) -> FeaturePrefs) { _features.value = f(_features.value); write("features", _features.value) }

    private val _watch = MutableStateFlow(read("watch", WatchInfo()))
    val watch: StateFlow<WatchInfo> = _watch
    fun updateWatch(f: (WatchInfo) -> WatchInfo) { _watch.value = f(_watch.value); write("watch", _watch.value) }

    private val _apns = MutableStateFlow(read("apns", ApnsSettings()))
    val apns: StateFlow<ApnsSettings> = _apns
    fun updateApns(f: (ApnsSettings) -> ApnsSettings) { _apns.value = f(_apns.value); write("apns", _apns.value) }

    private val _relay = MutableStateFlow(read("relay", RelayPrefs()))
    val relay: StateFlow<RelayPrefs> = _relay
    fun updateRelay(f: (RelayPrefs) -> RelayPrefs) { _relay.value = f(_relay.value); write("relay", _relay.value) }

    /** Jeton d'accès facultatif (serveur ntfy personnel protégé). */
    var relayToken: String?
        get() = sp.getString("relayToken", null)?.let { KeyVault.unwrap(it)?.toString(Charsets.UTF_8) }
        set(v) { sp.edit().apply { if (v.isNullOrBlank()) remove("relayToken") else putString("relayToken", KeyVault.wrap(v.toByteArray())) }.apply() }

    private val _telegram = MutableStateFlow(read("telegram", TelegramPrefs()))
    val telegram: StateFlow<TelegramPrefs> = _telegram
    fun updateTelegram(f: (TelegramPrefs) -> TelegramPrefs) { _telegram.value = f(_telegram.value); write("telegram", _telegram.value) }

    /** Jeton du bot Telegram (fourni par @BotFather). */
    var telegramToken: String?
        get() = sp.getString("tgToken", null)?.let { KeyVault.unwrap(it)?.toString(Charsets.UTF_8) }
        set(v) { sp.edit().apply { if (v.isNullOrBlank()) remove("tgToken") else putString("tgToken", KeyVault.wrap(v.toByteArray())) }.apply() }

    var masterKey: ByteArray?
        get() = sp.getString("master", null)?.let { KeyVault.unwrap(it) }
        set(v) { sp.edit().apply { if (v == null) remove("master") else putString("master", KeyVault.wrap(v)) }.apply() }

    var apnsP8: String?
        get() = sp.getString("p8", null)?.let { KeyVault.unwrap(it)?.toString(Charsets.UTF_8) }
        set(v) { sp.edit().apply { if (v == null) remove("p8") else putString("p8", KeyVault.wrap(v.toByteArray())) }.apply() }

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    /** Dernière séquence téléphone → montre attribuée (survit aux redémarrages du service). */
    var lastDownlinkSeq: Long
        get() = sp.getLong("downSeq", 0)
        set(v) = sp.edit().putLong("downSeq", v).apply()

    /** Dernière mise à jour déjà signalée (évite de notifier deux fois la même). */
    var lastUpdateNotified: Int
        get() = sp.getInt("updNotified", 0)
        set(v) = sp.edit().putInt("updNotified", v).apply()

    /** Mises à jour automatiques depuis GitHub (téléchargées et installées sans rien faire). */
    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(v) = sp.edit().putBoolean("autoUpdate", v).apply()

    /** Dernière version dont l'installation automatique a été tentée (évite de boucler sur un échec). */
    var lastAutoUpdateTried: Int
        get() = sp.getInt("autoUpdTried", 0)
        set(v) = sp.edit().putInt("autoUpdTried", v).apply()

    var highestUplinkSeq: Long
        get() = sp.getLong("upSeq", 0)
        set(v) = sp.edit().putLong("upSeq", v).apply()

    /** Applications vues au moins une fois (pour la liste des réglages). */
    var knownApps: Map<String, String>
        get() = read("apps", emptyMap())
        set(v) = write("apps", v)

    val isPaired get() = sp.contains("master")

    /** Le service doit tourner : app montre jumelée, relais iPhone ou relais Telegram (cumulables). */
    val isActive get() = isPaired || _relay.value.enabled || _telegram.value.enabled

    /** Au moins un relais Internet (iPhone ou Telegram) est actif. */
    val anyRelay get() = _relay.value.enabled || _telegram.value.enabled

    fun unpair() {
        sp.edit().remove("master").remove("watch").remove("upSeq").remove("downSeq").apply()
        _watch.value = WatchInfo()
    }
}
