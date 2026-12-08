package fr.poignet.app.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.poignet.app.PoignetApp
import fr.poignet.app.link.LinkService
import fr.poignet.app.relay.TelegramRelay
import fr.poignet.core.TelegramFormat
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Relais Telegram : la montre seule (sans iPhone ni ordinateur), via l'app Telegram autonome de l'Apple Watch.
 * Utilisé dans l'assistant de démarrage et dans Réglages.
 */
@Composable
fun TelegramCard() {
    val ctx = LocalContext.current
    val store = PoignetApp.instance.store
    val scope = rememberCoroutineScope()
    val p by store.telegram.collectAsState()
    val st by TelegramRelay.status.collectAsState()
    var token by remember { mutableStateOf(store.telegramToken.orEmpty()) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }

    Text(
        "Gratuit, sans iPhone et sans ordinateur. L'app Telegram de l'Apple Watch fonctionne seule (watchOS 26) : ce téléphone " +
            "lui envoie vos notifications et appels par un bot Telegram personnel. Elle s'installe depuis l'App Store de la montre " +
            "et ne s'expire jamais. La montre doit avoir Internet : Wi-Fi connu, point d'accès de ce téléphone, ou forfait.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Activer le relais Telegram", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Switch(checked = p.enabled, onCheckedChange = { on ->
            store.updateTelegram { it.copy(enabled = on) }
            if (on) LinkService.start(ctx) else if (!store.isActive) LinkService.stop(ctx)
        })
    }
    if (!p.enabled) return

    Text("Une seule fois, environ 5 minutes :", fontWeight = FontWeight.Bold)
    TgStep("1", "Sur la montre : App Store › cherchez « Telegram » › Obtenir. Ouvrez-la : un QR code s'affiche. " +
        "Sur ce téléphone : Telegram › Paramètres › Appareils › « Associer un appareil », et scannez-le.") {
        Text("Si l'app officielle refuse sans iPhone : « TGWatch » ou « Pigeon for Telegram » (App Store de la montre, lecture gratuite) se connectent aussi par QR code.",
            style = MaterialTheme.typography.bodySmall)
    }
    TgStep("2", "Sur ce téléphone, dans Telegram : ouvrez @BotFather, envoyez /newbot, nommez-le « Poignet », choisissez un identifiant finissant par « bot ». Copiez le jeton qu'il donne.") {
        TextButton(onClick = { open(ctx, "https://t.me/BotFather") }) { Text("Ouvrir @BotFather") }
    }
    TgStep("3", "Collez le jeton ici :")
    OutlinedTextField(
        value = token, onValueChange = { token = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text("Jeton du bot (123456789:AA…)") },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { paste(ctx)?.let { token = it.trim() } }) { Text("Coller") }
        Button(enabled = !busy && TelegramFormat.isValidToken(token), onClick = {
            busy = true
            scope.launch {
                when (val r = TelegramRelay.check(token)) {
                    is TelegramRelay.Setup.Ok -> {
                        // Même bot déjà associé (simple re-vérification) : on garde l'association.
                        val same = store.telegramToken?.trim() == token && p.botUsername == r.username && p.chatId != 0L
                        store.telegramToken = token
                        store.updateTelegram { it.copy(botName = r.name, botUsername = r.username, chatId = if (same) it.chatId else 0) }
                        if (same) {
                            info = "✅ Bot « ${r.name} » toujours associé."
                            TelegramRelay.start(store)
                        } else {
                            info = "✅ Bot « ${r.name} » trouvé. Ouvrez-le et touchez « Démarrer » : l'association se fait toute seule."
                            TelegramRelay.beginLinking(store)
                        }
                    }
                    is TelegramRelay.Setup.Error -> info = "⚠️ ${r.why}"
                    else -> {}
                }
                busy = false
            }
        }) { Text("Vérifier") }
    }
    if (p.botUsername.isNotBlank()) {
        TgStep("4", "Ouvrez votre bot et touchez « Démarrer ». Poignet s'associe tout seul et vous envoie le mode d'emploi sur la montre.") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    if (p.chatId == 0L) TelegramRelay.beginLinking(store)
                    open(ctx, "https://t.me/${p.botUsername}?start=poignet")
                }) { Text("Ouvrir @${p.botUsername}") }
                Text(
                    when {
                        p.chatId != 0L -> "✅ Associé"
                        st.linkingUntil > System.currentTimeMillis() -> "⏳ En attente de « Démarrer »…"
                        else -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    TgStep("5", "Envoyer un test (bouton ci-dessous) : « Test réussi ✅ » doit arriver sur la montre. C'est tout, le reste est facultatif.")
    Text("Facultatif / à savoir :", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
    TgStep("•", "Le test arrive dans la conversation du bot mais la montre ne vibre pas ? Envoyez un test sans ouvrir d'app sur la montre, " +
        "puis balayez le cadran de haut en bas. Si le test est dans le Centre de notifications : montre › Réglages › Notifications › Telegram › " +
        "« Autoriser les notifications » (pas « Envoyer au Centre »), et désactivez le « Résumé programmé ». S'il n'y est pas : c'est l'iPhone jumelé " +
        "qui garde les alertes. Éteignez-le s'il ne sert plus, ou dans l'app Watch de l'iPhone › Notifications › Telegram › « Recopier les alertes », " +
        "Telegram connecté sur l'iPhone, et écran de l'iPhone verrouillé. Dernier recours : l'app « TG Watch for Telegram » (gratuite) gère ses propres alertes.")
    TgStep("•", "Alertes en retard ? Samsung : Paramètres › Applications › Poignet › Batterie › Non restreinte (pareil pour Telegram). " +
        "Point d'accès du Samsung : réglez sa coupure automatique sur « Jamais ». Montre : mode économie d'énergie coupé. " +
        "Comparez l'heure de « Dernier envoi » ci-dessous avec l'heure de la vibration : si elle est juste, le retard vient de la montre ou d'Internet.")
    TgStep("•", "Ce téléphone : Poignet efface tout seul les notifications du bot. Pour qu'il ne sonne même pas : Telegram › conversation du bot › " +
        "touchez son nom en haut › Notifications › Personnaliser › Son : Aucun, Vibration : Désactivée. Ce réglage ne concerne que les appareils Android.")
    TgStep("•", "iPad (et autres appareils Telegram) : si vous ne voulez pas y voir les messages du bot, sur l'iPad : Réglages › Notifications › Telegram › désactivez " +
        "« Autoriser les notifications » (seulement si Telegram sur l'iPad ne vous sert pas pour vos discussions). " +
        "Ne mettez jamais la conversation du bot en sourdine dans Telegram : la sourdine vaut pour tous vos appareils, montre comprise. " +
        "Sur un ordinateur : Telegram Desktop › Paramètres › Notifications › décochez « Notifications sur ordinateur ».")
    TgStep("•", "Pour lire le texte complet des messages au poignet : montre › Réglages › Notifications › désactivez « Toucher pour afficher la notification complète ». " +
        "Dans Telegram, laissez « Aperçu des messages » activé. Le mode discret de Poignet (Options) doit rester désactivé, c'est le réglage par défaut.")
    TgStep("•", "Répondre aux messages (WhatsApp, SMS, Messenger…) : touchez une réponse rapide 💬 sous le message, ou « Répondre » sur le message puis dictez. " +
        "Sans « Répondre », votre texte part à la dernière conversation reçue (moins de 15 min). Poignet confirme toujours à qui c'est parti. « ✓ Lu » marque comme lu.")
    TgStep("•", "Appels : ✅ Décrocher, ❌ Refuser, 🔕 Silence ou réponse SMS (ou répondez 1, 2, 3, ou un texte). Après un appel manqué, un texte part en SMS. " +
        "La conversation se fait sur le téléphone : haut-parleur automatique, ou vos écouteurs Bluetooth s'ils sont connectés. La commande « /sonner » fait sonner le téléphone.")
    TgStep("•", "Hors de chez vous, donnez Internet à la montre : point d'accès de ce téléphone (guide d'installation, étape 6) ou forfait de la montre.")
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp)) }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = p.chatId != 0L, onClick = { TelegramRelay.test(store) }) { Text("Envoyer un test") }
        OutlinedButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Masquer les options" else "Options") }
    }
    val state = when {
        p.chatId == 0L -> "Pas encore associé."
        st.lastError != null -> "⚠️ ${st.lastError}"
        !st.listening -> "⚠️ Écoute de la montre arrêtée (pas d'Internet ?). Elle reprend toute seule."
        st.lastOk > 0 -> "✅ Dernier envoi : ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(st.lastOk))} · ${st.sentToday} aujourd'hui"
        else -> "Prêt. Aucun envoi pour l'instant."
    }
    Text(state, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))

    if (advanced) {
        TgToggle("Notifications des applications", null, p.notifications) { v -> store.updateTelegram { it.copy(notifications = v) } }
        TgToggle("Appels (qui appelle, appels manqués)", null, p.calls) { v -> store.updateTelegram { it.copy(calls = v) } }
        TgToggle("Mode discret", "N'envoie que le nom de l'application (« Nouveau message »), jamais le contenu.", p.discreet) { v ->
            store.updateTelegram { it.copy(discreet = v) }
        }
        TgToggle("Effacer de la montre ce qui est lu sur le téléphone", null, p.cleanRead) { v -> store.updateTelegram { it.copy(cleanRead = v) } }
        TgToggle("Pas de doublon avec l'app montre", "Quand l'app Poignet de la montre est connectée en direct, le relais se tait.", p.skipWhenWatchAppConnected) { v ->
            store.updateTelegram { it.copy(skipWhenWatchAppConnected = v) }
        }
        Text(
            "Confidentialité : les messages d'un bot ne sont pas chiffrés de bout en bout ; ils passent par les serveurs de Telegram " +
                "comme vos discussions ordinaires (« cloud »). Pour ne rien y exposer : mode discret. Ne partagez jamais le jeton du bot.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun TgStep(n: String, text: String, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Text("$n.", fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
        Column {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            extra?.invoke()
        }
    }
}

@Composable
private fun TgToggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun paste(ctx: Context): String? =
    ctx.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()

private fun open(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
