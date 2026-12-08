package fr.poignet.app.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import fr.poignet.app.PoignetApp
import fr.poignet.app.link.LanServer
import fr.poignet.app.link.LinkService
import fr.poignet.app.notif.NotificationBridge

enum class CheckLevel { OK, WARN, FAIL, INFO }

data class Check(val title: String, val level: CheckLevel, val detail: String, val fix: (() -> Intent)? = null, val fixLabel: String = "Corriger")

/** Diagnostic automatique : vérifie tout ce qui conditionne la fiabilité, propose une correction. */
object Diagnostics {
    private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    fun appSettings(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

    fun run(ctx: Context): List<Check> {
        val store = PoignetApp.instance.store
        val st = LinkService.state.value
        val w = store.watch.value
        val out = ArrayList<Check>()
        val model = "${Build.MANUFACTURER} ${Build.MODEL}"
        out += Check("Téléphone", CheckLevel.INFO, "$model — Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            if (Build.MODEL.startsWith("SM-A16")) " — Galaxy A16 détecté" else "")

        val relay = store.relay.value
        val relayStatus = fr.poignet.app.relay.IphoneRelay.status.value
        out += when {
            !relay.enabled -> Check("Relais iPhone", if (store.isActive) CheckLevel.INFO else CheckLevel.WARN,
                "Désactivé. Recommandé : notifications et appels au poignet app montre fermée, gratuitement (Réglages › Relais iPhone).")
            relayStatus.lastError != null -> Check("Relais iPhone", CheckLevel.FAIL, "Dernier envoi en échec : ${relayStatus.lastError}")
            relayStatus.lastOk > 0 -> Check("Relais iPhone", CheckLevel.OK, "Actif (${relayStatus.sentToday} envoi(s) aujourd'hui)")
            else -> Check("Relais iPhone", CheckLevel.INFO, "Actif — touchez « Envoyer un test » dans Réglages › Relais iPhone pour vérifier.")
        }

        val tg = store.telegram.value
        val tgStatus = fr.poignet.app.relay.TelegramRelay.status.value
        out += when {
            !tg.enabled -> Check("Relais Telegram", CheckLevel.INFO, "Désactivé. Montre seule, sans iPhone ni ordinateur : Réglages › Relais Telegram.")
            tg.chatId == 0L -> Check("Relais Telegram", CheckLevel.WARN, "Activé mais pas encore associé : terminez les étapes dans Réglages › Relais Telegram.")
            !tgStatus.listening -> Check("Relais Telegram", CheckLevel.WARN, "Envoi actif, mais l'écoute de la montre (réponses, boutons) est arrêtée : vérifiez Internet ; elle reprend au prochain message.")
            tgStatus.lastError != null -> Check("Relais Telegram", CheckLevel.FAIL, "Dernier envoi en échec : ${tgStatus.lastError}")
            tgStatus.lastOk > 0 -> Check("Relais Telegram", CheckLevel.OK, "Actif (${tgStatus.sentToday} envoi(s) aujourd'hui)")
            else -> Check("Relais Telegram", CheckLevel.INFO, "Actif — touchez « Envoyer un test » pour vérifier.")
        }

        out += if (store.isPaired) Check("Jumelage", CheckLevel.OK, "Montre jumelée${if (w.model.isNotBlank()) " (${w.model}, watchOS ${w.os})" else ""}")
        else Check("Jumelage", if (store.anyRelay) CheckLevel.INFO else CheckLevel.FAIL,
            if (store.anyRelay) "App Poignet de la montre non jumelée (facultative avec un relais : elle ajoute réponses, musique, etc.)."
            else "Aucune montre jumelée : activez le relais Telegram (montre seule) ou le relais iPhone, ou scannez le QR code de l'app Poignet de la montre.")

        out += if (st.running) Check("Service en arrière-plan", CheckLevel.OK, "Actif")
        else Check("Service en arrière-plan", CheckLevel.FAIL, "Arrêté", { Intent(ctx, MainActivity::class.java).putExtra("restart", true) }, "Redémarrer")

        out += if (NotificationBridge.isEnabled(ctx)) Check("Accès aux notifications", CheckLevel.OK, "Accordé")
        else Check("Accès aux notifications", CheckLevel.FAIL, "Indispensable pour transférer les notifications et piloter la musique. Réglage grisé : Infos de l'appli › ⋮ › « Autoriser les paramètres restreints ».",
            { Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) })

        val restricted = "Si Android affiche « accès refusé » : Infos de l'appli › ⋮ › « Autoriser les paramètres restreints », puis réessayez."
        out += if (ctx.has(Manifest.permission.SEND_SMS)) Check("SMS", CheckLevel.OK, "Réponse SMS aux appels possible")
        else Check("SMS", CheckLevel.WARN, "Sans elle, pas de réponse SMS depuis la montre. $restricted", { appSettings(ctx) }, "Infos de l'appli")
        out += if (ctx.has(Manifest.permission.ANSWER_PHONE_CALLS) && ctx.has(Manifest.permission.READ_PHONE_STATE)) Check("Appels", CheckLevel.OK, "Décrocher / refuser depuis la montre possible")
        else Check("Appels", CheckLevel.WARN, "Sans elle, ni appels annoncés ni décrocher depuis la montre. $restricted", { appSettings(ctx) }, "Infos de l'appli")

        val pm = ctx.getSystemService(PowerManager::class.java)
        out += if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) Check("Optimisation de la batterie", CheckLevel.OK, "Poignet n'est pas mis en veille")
        else Check("Optimisation de la batterie", CheckLevel.FAIL,
            "Samsung peut endormir Poignet : autorisez « Non restreinte » et ajoutez Poignet aux « Applications jamais en veille ».",
            { Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")) })

        if (Build.VERSION.SDK_INT >= 33) out += if (ctx.has(Manifest.permission.POST_NOTIFICATIONS)) Check("Notifications de Poignet", CheckLevel.OK, "Autorisées")
        else Check("Notifications de Poignet", CheckLevel.WARN, "Nécessaires pour la notification de service et la recherche du téléphone.", { appSettings(ctx) })

        val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        out += when {
            bt == null -> Check("Bluetooth LE", CheckLevel.FAIL, "Pas d'adaptateur Bluetooth")
            Build.VERSION.SDK_INT >= 31 && !ctx.has(Manifest.permission.BLUETOOTH_ADVERTISE) -> Check("Bluetooth LE", CheckLevel.FAIL, "Autorisation « Appareils à proximité » manquante", { appSettings(ctx) })
            !bt.isEnabled -> Check("Bluetooth LE", CheckLevel.WARN, "Bluetooth désactivé : liaison directe impossible", { Intent(Settings.ACTION_BLUETOOTH_SETTINGS) })
            !bt.isMultipleAdvertisementSupported -> Check("Bluetooth LE", CheckLevel.FAIL, "Ce téléphone ne peut pas annoncer en BLE (mode périphérique)")
            else -> Check("Bluetooth LE", if (st.bleConnected) CheckLevel.OK else CheckLevel.INFO, "Liaison : ${st.ble}")
        }

        val addrs = LanServer.localAddresses()
        out += when {
            !store.features.value.lan -> Check("Wi-Fi local", CheckLevel.INFO, "Désactivé dans les réglages")
            addrs.isEmpty() -> Check("Wi-Fi local", CheckLevel.WARN, "Ni Wi-Fi ni point d'accès actif : la montre ne peut pas joindre le téléphone en direct hors Bluetooth.",
                { Intent(Settings.ACTION_WIFI_SETTINGS) })
            else -> Check("Wi-Fi local", if (st.lanRunning) CheckLevel.OK else CheckLevel.FAIL, "Adresses : ${addrs.joinToString { "$it:${LanServer.PORT}" }}")
        }

        out += when {
            store.apnsP8 == null -> Check("Push Apple (APNs)", CheckLevel.WARN, "Non configuré : sans push, la montre ne reçoit rien quand son app Poignet est fermée (contrainte watchOS).")
            w.apnsToken.isBlank() -> Check("Push Apple (APNs)", CheckLevel.WARN, "Clé importée, mais la montre n'a pas encore transmis son jeton : ouvrez Poignet sur la montre près du téléphone.")
            st.apns.startsWith("erreur") -> Check("Push Apple (APNs)", CheckLevel.FAIL, st.apns)
            else -> Check("Push Apple (APNs)", CheckLevel.OK, "Prêt (${if (w.apnsEnv == "prod") "production" else "sandbox"})")
        }

        val phonePerms = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CONTACTS)
        val missing = phonePerms.filterNot { ctx.has(it) }
        out += if (missing.isEmpty()) Check("Appels", CheckLevel.OK, "Détection, nom de l'appelant, décrocher/refuser depuis la montre")
        else Check("Appels", CheckLevel.WARN, "Autorisations manquantes : ${missing.joinToString { it.substringAfterLast('.') }}", { appSettings(ctx) })

        out += if (w.lastSeen > 0) {
            val ago = (System.currentTimeMillis() - w.lastSeen) / 60000
            Check("Dernier contact avec la montre", if (ago < 60) CheckLevel.OK else CheckLevel.WARN,
                if (ago < 1) "à l'instant via ${st.lastTransport?.label ?: "?"}" else "il y a $ago min")
        } else Check("Dernier contact avec la montre", CheckLevel.WARN, "Jamais : ouvrez Poignet sur la montre, Bluetooth activé, près du téléphone.")

        if (w.battery >= 0) out += Check("Batterie de la montre", if (w.battery > 15) CheckLevel.INFO else CheckLevel.WARN, "${w.battery} %")
        out += Check("File d'attente", if (st.queue < 100) CheckLevel.INFO else CheckLevel.WARN, "${st.queue} élément(s) en attente de livraison")
        return out
    }

    fun asText(checks: List<Check>) = checks.joinToString("\n") { "[${it.level}] ${it.title} : ${it.detail}" }
}
