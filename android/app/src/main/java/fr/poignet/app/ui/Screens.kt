package fr.poignet.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController
import fr.poignet.app.PoignetApp
import fr.poignet.app.data.Journal
import fr.poignet.app.features.HealthWriter
import fr.poignet.app.link.LinkService
import fr.poignet.core.AppMode
import fr.poignet.core.Transport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(14.dp).background(color, CircleShape))

private fun ago(ms: Long): String {
    if (ms <= 0) return "jamais"
    val s = (System.currentTimeMillis() - ms) / 1000
    return when { s < 10 -> "à l'instant"; s < 60 -> "il y a ${s}s"; s < 3600 -> "il y a ${s / 60} min"; else -> DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms)) }
}

// ───────────────────────── Tableau de bord ─────────────────────────

@Composable
fun DashboardScreen(m: Modifier) {
    val ctx = LocalContext.current
    val st by LinkService.state.collectAsState()
    val store = PoignetApp.instance.store
    val watch by store.watch.collectAsState()
    val features by store.features.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(5000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick

    val recent = System.currentTimeMillis() - watch.lastSeen < 120_000
    val tg by store.telegram.collectAsState()
    val tgSt by fr.poignet.app.relay.TelegramRelay.status.collectAsState()
    val (color, label) = when {
        st.bleConnected -> Color(0xFF2E7D32) to "Connectée en Bluetooth"
        recent && st.lastTransport == Transport.LAN -> Color(0xFF1565C0) to "Connectée en Wi-Fi local"
        // Relais Telegram (sans l'app Poignet de la montre) : c'est lui qui compte.
        st.running && tg.enabled && tg.chatId != 0L && !store.isPaired -> when {
            tgSt.lastError != null -> Color(0xFFC62828) to "Relais Telegram : ${tgSt.lastError}"
            !tgSt.listening -> Color(0xFFEF8F00) to "Relais Telegram : en attente d'Internet"
            else -> Color(0xFF2E7D32) to "Relais Telegram actif"
        }
        st.running && tg.enabled && tg.chatId == 0L && !store.isPaired -> Color(0xFFEF8F00) to "Relais Telegram : association à terminer (Réglages)"
        st.running && st.apns == "prêt" -> Color(0xFFEF8F00) to "En veille — livraison par push Apple"
        st.running -> Color(0xFFEF8F00) to "En attente de la montre"
        else -> Color(0xFFC62828) to "Service arrêté"
    }
    Column(m.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Poignet", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.12f))) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(color); Spacer(Modifier.width(10.dp)); Text(label, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                Spacer(Modifier.height(8.dp))
                Text("${watch.name.ifBlank { "Apple Watch" }}${if (watch.model.isNotBlank()) " · ${watch.model} · watchOS ${watch.os}" else ""}")
                if (tg.enabled && !store.isPaired) Text(
                    "Les lignes ci-dessous concernent l'app Poignet de la montre (facultative). Avec le relais Telegram, " +
                        "les alertes passent par l'app Telegram de la montre. Montre qui ne vibre pas : Réglages › Relais Telegram › « Facultatif / à savoir ».",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 4.dp),
                )
                Text("Dernier contact : ${ago(watch.lastSeen)}${st.lastTransport?.let { " (${it.label})" } ?: ""}")
                Text("Batterie montre : ${if (watch.battery >= 0) "${watch.battery} %${if (watch.charging) " ⚡" else ""}" else "inconnue"}")
                Text("Bluetooth : ${st.ble} · Wi-Fi local : ${if (st.lanRunning) st.lanAddresses.firstOrNull() ?: "pas de réseau" else "arrêté"} · Push : ${st.apns}")
                Text("Aujourd'hui : ${st.forwardedToday} notification(s), ${st.pushesToday} push · file : ${st.queue}", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { LinkService.testNotification(ctx) }, modifier = Modifier.weight(1f)) { Text("Notification test") }
            OutlinedButton(onClick = { LinkService.findWatch(ctx) }, modifier = Modifier.weight(1f)) { Text("Faire vibrer la montre") }
        }
        Section("Fonctionnalités") {
            FeatureMatrix.items.forEach { f ->
                val enabled = f.toggle?.let { it(features) } ?: true
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(when (f.status) { FeatureStatus.WORKING -> Color(0xFF2E7D32); FeatureStatus.EXPERIMENTAL -> Color(0xFFEF8F00); FeatureStatus.BLOCKED -> Color(0xFF9E9E9E) })
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name + if (!enabled) " (désactivé)" else "", fontWeight = FontWeight.SemiBold)
                        Text(f.note, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Text("Vert : implémenté et testé côté logiciel · Orange : implémenté, à valider sur une vraie montre · Gris : bloqué par Apple/Android", style = MaterialTheme.typography.labelSmall)
        }
    }
}

// ───────────────────────── Notifications ─────────────────────────

@Composable
fun NotificationSettingsScreen(m: Modifier) {
    val store = PoignetApp.instance.store
    val policy by store.policy.collectAsState()
    val apps = remember { store.knownApps.toList().sortedBy { it.second.lowercase() } }
    LazyColumn(m.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Notifications", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
            Section("Général") {
                ToggleRow("Transférer les notifications", checked = policy.enabled) { v -> store.updatePolicy { it.copy(enabled = v) } }
                ToggleRow("Discrètes si j'utilise le téléphone", "Comme sur iPhone : pas de vibration au poignet quand le téléphone est déverrouillé.", policy.silentWhenPhoneInUse) { v -> store.updatePolicy { it.copy(silentWhenPhoneInUse = v) } }
                ToggleRow("Heures calmes 22 h – 7 h", "Notifications livrées sans vibration.", policy.quietStart != null) { v ->
                    store.updatePolicy { if (v) it.copy(quietStart = 22 * 60, quietEnd = 7 * 60) else it.copy(quietStart = null, quietEnd = null) }
                }
                ToggleRow("Nouvelles applications activées", "Mode par défaut des applications jamais vues.", policy.defaultMode != AppMode.OFF) { v ->
                    store.updatePolicy { it.copy(defaultMode = if (v) AppMode.ALL else AppMode.OFF) }
                }
            }
            Text("Par application", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            if (apps.isEmpty()) Text("Les applications apparaîtront ici dès leur première notification.", style = MaterialTheme.typography.bodySmall)
        }
        items(apps, key = { it.first }) { (pkg, label) ->
            val mode = policy.perApp[pkg] ?: if (pkg in fr.poignet.core.KnownApps.DEFAULT_OFF || pkg in fr.poignet.core.KnownApps.SYNCED_ELSEWHERE) AppMode.OFF else policy.defaultMode
            var open by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label)
                    Text(pkg, style = MaterialTheme.typography.labelSmall)
                }
                Box {
                    AssistChip(onClick = { open = true }, label = { Text(modeLabel(mode)) })
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        AppMode.entries.forEach { md ->
                            DropdownMenuItem(text = { Text(modeLabel(md)) }, onClick = { store.setAppMode(pkg, md); open = false })
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun modeLabel(m: AppMode) = when (m) {
    AppMode.ALL -> "Toutes"; AppMode.CONVERSATIONS_ONLY -> "Messages seulement"; AppMode.SILENT -> "Sans vibration"; AppMode.OFF -> "Désactivée"
}

// ───────────────────────── Appels ─────────────────────────

@Composable
fun CallSettingsScreen(m: Modifier) {
    val store = PoignetApp.instance.store
    val calls by store.calls.collectAsState()
    val policy by store.policy.collectAsState()
    var newReply by remember { mutableStateOf("") }
    Column(m.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Appels", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Section("Sur la montre") {
            ToggleRow("Signaler les appels", "Nom, numéro et photo ; vibration et sonnerie de la montre.", calls.forwardCalls) { v -> store.updateCalls { it.copy(forwardCalls = v) } }
            ToggleRow("Appels WhatsApp, Telegram, Signal…", "Détectés via leurs notifications ; décrocher/refuser si l'app le permet.", policy.forwardVoipCalls) { v -> store.updatePolicy { it.copy(forwardVoipCalls = v) } }
            ToggleRow("Photo de l'appelant", checked = calls.showCallerPhoto) { v -> store.updateCalls { it.copy(showCallerPhoto = v) } }
            ToggleRow("Haut-parleur en décrochant depuis la montre", "Expérimental : Android peut l'ignorer selon le modèle.", calls.speakerOnAnswer) { v -> store.updateCalls { it.copy(speakerOnAnswer = v) } }
        }
        Section("Audio des appels") {
            Text("La conversation ne peut pas passer par le micro et le haut-parleur de la montre : Android réserve l'audio des appels aux applications système, et watchOS ne laisse pas une app tierce servir de kit mains libres. Décrochez depuis la montre et parlez dans le téléphone ou des écouteurs Bluetooth.", style = MaterialTheme.typography.bodySmall)
        }
        Section("Réponses rapides par SMS") {
            calls.quickReplies.forEachIndexed { i, r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r, Modifier.weight(1f))
                    TextButton(onClick = { store.updateCalls { it.copy(quickReplies = it.quickReplies.filterIndexed { j, _ -> j != i }) } }) { Text("Retirer") }
                }
            }
            OutlinedTextField(newReply, { newReply = it }, label = { Text("Nouvelle réponse") }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { if (newReply.isNotBlank()) store.updateCalls { it.copy(quickReplies = it.quickReplies + newReply.trim()) }; newReply = "" }) { Text("Ajouter") }
        }
    }
}

// ───────────────────────── Diagnostic & journal ─────────────────────────

@Composable
fun DiagnosticScreen(m: Modifier) {
    val ctx = LocalContext.current
    var checks by remember { mutableStateOf(Diagnostics.run(ctx)) }
    val entries by Journal.entries.collectAsState()
    LaunchedEffect(Unit) { while (true) { delay(3000); checks = Diagnostics.run(ctx) } }
    LazyColumn(m.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Diagnostic", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 12.dp))
        }
        items(checks, key = { it.title }) { c ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when (c.level) { CheckLevel.OK -> "✅"; CheckLevel.WARN -> "⚠️"; CheckLevel.FAIL -> "❌"; CheckLevel.INFO -> "ℹ️" }, fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.title, fontWeight = FontWeight.SemiBold)
                    Text(c.detail, style = MaterialTheme.typography.bodySmall)
                }
                c.fix?.let { f -> TextButton(onClick = { runCatching { ctx.startActivity(f().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text(c.fixLabel) } }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val f = Journal.export(ctx, Diagnostics.asText(checks))
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Exporter le journal"))
                }) { Text("Exporter le journal") }
                OutlinedButton(onClick = { Journal.clear(ctx) }) { Text("Effacer") }
                OutlinedButton(onClick = { LinkService.restart(ctx) }) { Text("Reconnecter") }
            }
            Text("Journal technique (aucun contenu de message n'y est enregistré)", fontWeight = FontWeight.Bold)
        }
        items(entries.reversed().take(300)) { e ->
            Text(Journal.format(e), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                color = when (e.level) { Journal.Level.ERROR -> MaterialTheme.colorScheme.error; Journal.Level.WARN -> Color(0xFFB26A00); else -> MaterialTheme.colorScheme.onSurface })
        }
    }
}

// ───────────────────────── Réglages ─────────────────────────

@Composable
fun SettingsScreen(m: Modifier, onRepair: () -> Unit) {
    val ctx = LocalContext.current
    val store = PoignetApp.instance.store
    val f by store.features.collectAsState()
    val health = remember { HealthWriter(ctx) }
    val scope = rememberCoroutineScope()
    var healthGranted by remember { mutableIntStateOf(-1) }
    LaunchedEffect(f.health) { healthGranted = runCatching { health.granted().size }.getOrDefault(0) }
    val healthLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { g ->
        healthGranted = g.size
    }
    Column(m.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Réglages", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Section("Montre seule, sans iPhone : relais Telegram") { TelegramCard() }
        Section("Relais iPhone") { RelayCard() }
        Section("Canaux de liaison") {
            ToggleRow("Bluetooth LE", "Direct, sans Internet, quand l'app montre est ouverte.", f.ble) { v -> store.updateFeatures { it.copy(ble = v) }; LinkService.restart(ctx) }
            ToggleRow("Wi-Fi local / point d'accès", "Direct via le réseau local, port 47320.", f.lan) { v -> store.updateFeatures { it.copy(lan = v) }; LinkService.restart(ctx) }
            ToggleRow("Push Apple (APNs)", "Réveille la montre app fermée. Chiffré de bout en bout.", f.push) { v -> store.updateFeatures { it.copy(push = v) } }
        }
        Section("Push Apple") { ApnsConfigCard() }
        Section("Données synchronisées") {
            ToggleRow("Calendrier", checked = f.calendar) { v -> store.updateFeatures { it.copy(calendar = v) } }
            ToggleRow("Contacts", checked = f.contacts) { v -> store.updateFeatures { it.copy(contacts = v) } }
            ToggleRow("Prochaine alarme", checked = f.alarms) { v -> store.updateFeatures { it.copy(alarms = v) } }
            ToggleRow("Télécommande musique", checked = f.media) { v -> store.updateFeatures { it.copy(media = v) }; LinkService.restart(ctx) }
            ToggleRow("Météo (Open-Meteo)", "Envoie une position approximative (~1 km) au service gratuit Open-Meteo.", f.weather) { v ->
                store.updateFeatures { it.copy(weather = v) }
                if (v) (ctx as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), 5)
            }
            ToggleRow("Santé → Health Connect", if (healthGranted >= 0) "$healthGranted autorisation(s) Health Connect accordée(s)" else null, f.health) { v ->
                store.updateFeatures { it.copy(health = v) }
                if (v) {
                    if (health.available()) healthLauncher.launch(health.permissions)
                    else Journal.w("santé", "Health Connect absent ou à mettre à jour")
                }
            }
        }
        Section("Appareil photo à distance") {
            Text("Ouvrez « Photo » sur la montre ; le téléphone affiche l'aperçu. Pour l'ouvrir écran verrouillé, autorisez « Afficher par-dessus les autres applications ».", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))) }) { Text("Autoriser l'affichage par-dessus") }
        }
        Section("Mise à jour de l'app") { UpdateCard() }
        Section("Montre") {
            OutlinedButton(onClick = { scope.launch { store.unpair(); LinkService.stop(ctx); onRepair() } }) { Text("Oublier cette montre et rejumeler") }
            Text("Le secret de jumelage est stocké chiffré par le Keystore matériel du téléphone et exclu des sauvegardes.", style = MaterialTheme.typography.bodySmall)
        }
        Text("Poignet ${fr.poignet.app.BuildConfig.VERSION_NAME} — logiciel libre, sans compte ni serveur.", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<String?>(null) }
    var release by remember { mutableStateOf<fr.poignet.app.features.Updater.Release?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val U = fr.poignet.app.features.Updater
    Column {
        Text("Version installée : ${fr.poignet.app.BuildConfig.VERSION_NAME} (${fr.poignet.app.BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodySmall)
        Text("Le jumelage et les réglages sont conservés ; la montre se reconnecte seule après quelques secondes.", style = MaterialTheme.typography.bodySmall)
        val store = fr.poignet.app.PoignetApp.instance.store
        var auto by remember { mutableStateOf(store.autoUpdate) }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mises à jour automatiques")
                Text("Poignet vérifie GitHub toutes les 3 h et s'installe tout seul (jamais pendant un appel). La première fois, Android demande un toucher.",
                    style = MaterialTheme.typography.bodySmall)
            }
            androidx.compose.material3.Switch(checked = auto, onCheckedChange = { auto = it; store.autoUpdate = it })
        }
        if (auto && !U.canInstall(ctx)) {
            TextButton(onClick = { ctx.startActivity(U.installPermissionIntent(ctx)) }) { Text("Autoriser l'installation des mises à jour") }
        }
        release?.let { r ->
            Text("Nouvelle version ${r.versionName} disponible (${r.size / 1_048_576 + 1} Mo)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            if (r.notes.isNotBlank()) Text(r.notes.take(600), style = MaterialTheme.typography.bodySmall)
        }
        progress?.let { androidx.compose.material3.LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = progress == null, onClick = {
                state = "Recherche…"
                scope.launch {
                    val c = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { U.check() }
                    when (c) {
                        is fr.poignet.app.features.Updater.Check.Available -> { release = c.release; state = null }
                        is fr.poignet.app.features.Updater.Check.UpToDate -> { release = null; state = "Poignet est à jour." }
                        is fr.poignet.app.features.Updater.Check.Failed -> state = c.reason
                    }
                }
            }) { Text("Rechercher") }
            release?.let { r ->
                Button(enabled = progress == null, onClick = {
                    if (!U.canInstall(ctx)) {
                        state = "Autorisez « Installer des applis inconnues » pour Poignet, puis touchez à nouveau « Installer maintenant »."
                        ctx.startActivity(U.installPermissionIntent(ctx)); return@Button
                    }
                    progress = 0f; state = "Téléchargement…"
                    scope.launch {
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val f = U.download(ctx, r) { p -> progress = p }
                                if (!U.sameSigner(ctx, f)) error("fichier non signé par la clé de Poignet : installation refusée")
                                U.install(ctx, f)
                            }
                        }
                        progress = null
                        state = result.fold({ "Installation en cours… (confirmez si Android le demande)" }, { "Échec : ${it.message}" })
                    }
                }) { Text("Installer maintenant") }
            }
        }
        state?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun ApnsConfigCard() {
    val ctx = LocalContext.current
    val store = PoignetApp.instance.store
    val a by store.apns.collectAsState()
    var team by remember { mutableStateOf(a.teamId) }
    var key by remember { mutableStateOf(a.keyId) }
    var bundle by remember { mutableStateOf(a.bundleId) }
    var hasP8 by remember { mutableStateOf(store.apnsP8 != null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            if (text != null && text.contains("PRIVATE KEY") && runCatching { fr.poignet.core.ApnsJwt.parseKey(text) }.isSuccess) {
                store.apnsP8 = text; hasP8 = true; msg = "Clé importée et chiffrée sur l'appareil."
                Regex("AuthKey_([A-Z0-9]{10})").find(uri.lastPathSegment.orEmpty())?.let { key = it.groupValues[1] }
            } else msg = "Fichier .p8 invalide."
        }
    }
    Column {
        Button(onClick = { pick.launch(arrayOf("*/*")) }) { Text(if (hasP8) "Remplacer la clé .p8" else "Importer la clé APNs (.p8)") }
        OutlinedTextField(team, { team = it.uppercase().take(10) }, label = { Text("Team ID (10 caractères)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it.uppercase().take(10) }, label = { Text("Key ID (10 caractères)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(bundle, { bundle = it.trim() }, label = { Text("Identifiant de l'app montre (automatique, annoncé par la montre)") }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { store.updateApns { it.copy(teamId = team, keyId = key, bundleId = bundle) }; msg = "Enregistré." }) { Text("Enregistrer") }
            TextButton(onClick = { LinkService.testNotification(ctx); msg = "Notification de test envoyée (voir Diagnostic)." }) { Text("Tester") }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
