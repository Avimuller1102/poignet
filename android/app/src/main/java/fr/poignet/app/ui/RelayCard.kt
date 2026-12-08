package fr.poignet.app.ui

import android.content.ClipData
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.poignet.app.PoignetApp
import fr.poignet.app.data.Store
import fr.poignet.app.link.LinkService
import fr.poignet.app.relay.IphoneRelay
import fr.poignet.core.RelayFormat
import java.text.DateFormat
import java.util.Date

/**
 * Réglage du relais iPhone : notifications et appels au poignet, app montre fermée, sans compte payant.
 * Utilisé dans l'assistant de démarrage et dans Réglages.
 */
@Composable
fun RelayCard() {
    val ctx = LocalContext.current
    val store = PoignetApp.instance.store
    val p by store.relay.collectAsState()
    val st by IphoneRelay.status.collectAsState()
    var advanced by remember { mutableStateOf(false) }
    var server by remember(p.server) { mutableStateOf(p.server) }
    var token by remember { mutableStateOf(store.relayToken.orEmpty()) }

    Text(
        "Recommandé et 100 % gratuit. Vos notifications et appels arrivent sur la montre même app Poignet fermée et écran éteint, " +
            "sans compte Apple payant et sans réinstallation. Il faut l'iPhone jumelé à la montre, allumé et connecté à Internet " +
            "(il peut rester à la maison, sur son chargeur).",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Activer le relais iPhone", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Switch(checked = p.enabled, onCheckedChange = { on ->
            store.updateRelay { it.copy(enabled = on, topic = if (RelayFormat.isValidTopic(it.topic)) it.topic else RelayFormat.newTopic()) }
            if (on) LinkService.start(ctx) else if (!store.isActive) LinkService.stop(ctx)
        })
    }
    if (!p.enabled) return

    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Nom du canal (à recopier sur l'iPhone)", style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(p.topic, fontFamily = FontFamily.Monospace, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { copy(ctx, p.topic) }) { Text("Copier") }
                TextButton(onClick = { share(ctx, p.topic, p.server) }) { Text("Envoyer à l'iPhone") }
            }
        }
    }
    Text("Sur l'iPhone (une seule fois, 3 minutes) :", fontWeight = FontWeight.Bold)
    Step("1", "Installez l'app gratuite « ntfy » depuis l'App Store.") {
        TextButton(onClick = { open(ctx, "https://apps.apple.com/app/ntfy/id1625396347") }) { Text("Lien App Store (à ouvrir sur l'iPhone)") }
    }
    Step("2", "Ouvrez ntfy, touchez « + », saisissez le nom du canal ci-dessus, puis « Subscribe ». Acceptez les notifications.")
    Step("3", "iPhone › Réglages › Notifications › ntfy : activez « Notifications urgentes » (Time Sensitive), pour que les appels passent même en mode Concentration.")
    Step("4", "iPhone › app Watch › Notifications › ntfy : « Recopier les alertes de l'iPhone ».")
    Step("5", "Laissez l'iPhone allumé, verrouillé, branché, en Wi-Fi. Loin de l'iPhone, la montre doit avoir le Wi-Fi : Wi-Fi connu, ou point d'accès de ce téléphone (guide d'installation, étape 6).")
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { IphoneRelay.test(store) }) { Text("Envoyer un test") }
        OutlinedButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Masquer les options" else "Options") }
    }
    val state = when {
        st.lastError != null -> "⚠️ ${st.lastError}"
        st.lastOk > 0 -> "✅ Dernier envoi : ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(st.lastOk))} · ${st.sentToday} aujourd'hui"
        else -> "Aucun envoi pour l'instant."
    }
    Text(state, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))

    if (advanced) {
        Spacer(Modifier.height(8.dp))
        Toggle("Notifications des applications", null, p.notifications) { v -> store.updateRelay { it.copy(notifications = v) } }
        Toggle("Appels (qui appelle, appels manqués)", null, p.calls) { v -> store.updateRelay { it.copy(calls = v) } }
        Toggle(
            "Mode discret",
            "N'envoie que le nom de l'application (« Nouveau message »), jamais le contenu. À activer si vous ne voulez rien de lisible sur le serveur.",
            p.discreet,
        ) { v -> store.updateRelay { it.copy(discreet = v) } }
        Toggle(
            "Pas de doublon avec l'app montre",
            "Quand l'app Poignet de la montre est connectée en direct, elle affiche déjà tout : le relais se tait.",
            p.skipWhenWatchAppConnected,
        ) { v -> store.updateRelay { it.copy(skipWhenWatchAppConnected = v) } }
        OutlinedTextField(
            value = server, onValueChange = { server = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Serveur ntfy") }, supportingText = { Text("Par défaut ${Store.DEFAULT_NTFY}. Serveur personnel possible.") },
        )
        OutlinedTextField(
            value = token, onValueChange = { token = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Jeton d'accès (facultatif)") },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                store.updateRelay { it.copy(server = server.trim().ifBlank { Store.DEFAULT_NTFY }) }
                store.relayToken = token.trim()
            }) { Text("Enregistrer") }
            TextButton(onClick = { store.updateRelay { it.copy(topic = RelayFormat.newTopic()) } }) { Text("Nouveau nom de canal") }
        }
        Text(
            "Confidentialité : le contenu transite chiffré (HTTPS) par le serveur ntfy.sh, qui peut techniquement le lire " +
                "(l'app ntfy pour iPhone ne gère pas le chiffrement de bout en bout). Le nom du canal, long et aléatoire, sert de mot de passe : " +
                "ne le partagez pas. Pour ne rien exposer : mode discret, ou votre propre serveur ntfy.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Step(n: String, text: String, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Text("$n.", fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
        Column {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            extra?.invoke()
        }
    }
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun copy(ctx: Context, s: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Canal ntfy", s))
}

private fun share(ctx: Context, topic: String, server: String) {
    val text = "Canal Poignet pour l'app ntfy (iPhone) : $topic\nServeur : $server\nApp : https://apps.apple.com/app/ntfy/id1625396347"
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Envoyer à l'iPhone"))
}

private fun open(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
