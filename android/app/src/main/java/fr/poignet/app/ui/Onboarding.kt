package fr.poignet.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import fr.poignet.app.PoignetApp
import fr.poignet.app.data.Journal
import fr.poignet.app.link.LinkService
import fr.poignet.app.notif.NotificationBridge
import fr.poignet.core.PairKeys
import fr.poignet.core.PairingPayload

/** Assistant de connexion initiale en 5 étapes. */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    val steps = 5
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp)) {
        LinearProgressIndicator(progress = { (step + 1f) / steps }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            when (step) {
                0 -> WelcomeStep()
                1 -> PermissionsStep()
                2 -> PairStep(onPaired = { step = 3 })
                3 -> PushStep()
                else -> DoneStep()
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (step > 0) TextButton(onClick = { step-- }) { Text("Retour") } else Spacer(Modifier)
            // Lus comme états Compose : le bouton se réactive dès qu'un relais est activé ou la montre jumelée.
            val store = PoignetApp.instance.store
            val relayOn = store.relay.collectAsState().value.enabled
            val tgOn = store.telegram.collectAsState().value.enabled
            val canNext = step != 2 || relayOn || tgOn || store.isPaired
            Button(enabled = canNext, onClick = { if (step < steps - 1) step++ else onDone() }) {
                Text(if (step < steps - 1) "Continuer" else "Terminer")
            }
        }
    }
}

@Composable
private fun Title(t: String) = Text(t, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))

@Composable
private fun Para(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 10.dp))

@Composable
private fun WelcomeStep() {
    Title("Bienvenue dans Poignet")
    Para("Poignet relie votre Apple Watch à ce téléphone Android : notifications, réponses, appels (alerte, décrocher, refuser, rappeler), musique, batterie, calendrier, contacts, localisation du téléphone, appareil photo et santé.")
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Avant de commencer", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("• L'app Poignet doit être installée sur la montre (voir le guide : un Mac avec Xcode et l'iPhone auquel la montre est jumelée sont nécessaires une seule fois).")
            Text("• La montre reste jumelée à cet iPhone : aucune réinitialisation, aucun contournement du verrouillage d'activation.")
            Text("• Une fois installée, l'iPhone peut rester éteint ou à la maison. Avec un compte Apple gratuit, l'app montre expire au bout de 7 jours et doit être réinstallée depuis le Mac (iPhone à proximité).")
        }
    }
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Ce qui n'est pas possible", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Parler au téléphone directement par la montre lors d'un appel GSM : Android interdit aux applications de capter l'audio d'un appel, et watchOS réserve la téléphonie à l'iPhone. Vous décrochez depuis la montre ; la conversation passe par le téléphone ou vos écouteurs.")
        }
    }
}

@Composable
private fun PermissionsStep() {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    fun granted(vararg p: String) = p.all { ContextCompat.checkSelfPermission(ctx, it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

    Title("Autorisations")
    Para("Chaque autorisation active une fonction. Vous pourrez les modifier plus tard.")
    @Suppress("UNUSED_EXPRESSION") refresh
    val all = buildList {
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_ADVERTISE); add(Manifest.permission.BLUETOOTH_CONNECT) }
        else add(Manifest.permission.ACCESS_FINE_LOCATION)
        addAll(listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CALENDAR, Manifest.permission.CAMERA))
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    // Un seul bouton : toutes les autorisations Android d'un coup, puis les deux réglages spéciaux.
    if (!granted(*all)) Button(onClick = { launcher.launch(all) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text("Tout autoriser en une fois")
    }
    PermRow("Accès aux notifications", "Indispensable : notifications, réponses, musique.", NotificationBridge.isEnabled(ctx)) {
        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
    val bt = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    PermRow("Appareils à proximité (Bluetooth)", "Liaison directe avec la montre.", granted(*bt)) { launcher.launch(bt) }
    val phone = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
    PermRow("Téléphone, journal d'appels, contacts", "Nom de l'appelant, décrocher/refuser, appeler, historique.", granted(*phone)) { launcher.launch(phone) }
    PermRow("SMS", "Répondre par SMS à un appel manqué.", granted(Manifest.permission.SEND_SMS)) { launcher.launch(arrayOf(Manifest.permission.SEND_SMS)) }
    if (!granted(Manifest.permission.SEND_SMS, Manifest.permission.READ_CALL_LOG) || !NotificationBridge.isEnabled(ctx)) RestrictedHelp()
    PermRow("Calendrier", "Agenda et rappels sur la montre.", granted(Manifest.permission.READ_CALENDAR)) { launcher.launch(arrayOf(Manifest.permission.READ_CALENDAR)) }
    PermRow("Appareil photo", "Scanner le QR code et télécommande photo.", granted(Manifest.permission.CAMERA)) { launcher.launch(arrayOf(Manifest.permission.CAMERA)) }
    val pm = ctx.getSystemService(PowerManager::class.java)
    PermRow("Mises à jour automatiques", "Poignet installe lui-même ses nouvelles versions depuis GitHub : plus rien à retélécharger.",
        ctx.packageManager.canRequestPackageInstalls()) {
        ctx.startActivity(fr.poignet.app.features.Updater.installPermissionIntent(ctx))
    }
    PermRow("Fonctionner en arrière-plan", "Empêche Samsung de mettre Poignet en veille (écran éteint).", pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
    }
}

/**
 * Android 13+ bloque SMS, journal d'appels et accès aux notifications pour une app installée hors Play Store
 * (« L'appli s'est vu refuser l'accès… »). Le déblocage est manuel, une seule fois.
 */
@Composable
fun RestrictedHelp() {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("Message « accès refusé » ou réglage grisé ?", fontWeight = FontWeight.SemiBold)
            Text(
                "C'est normal pour une app installée hors Play Store. Une seule fois : touchez le bouton ci-dessous › ⋮ (en haut à droite) › " +
                    "« Autoriser les paramètres restreints » › confirmez avec votre code. Revenez ici et touchez à nouveau « Autoriser ». " +
                    "Si le ⋮ n'apparaît pas : touchez d'abord « Autoriser » sur la ligne SMS une fois, puis revenez.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }, modifier = Modifier.padding(top = 6.dp)) { Text("Ouvrir les infos de Poignet") }
        }
    }
}

@Composable
fun PermRow(title: String, why: String, ok: Boolean, onFix: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text((if (ok) "✅ " else "⬜ ") + title, fontWeight = FontWeight.SemiBold)
                Text(why, style = MaterialTheme.typography.bodySmall)
            }
            if (!ok) OutlinedButton(onClick = onFix) { Text("Autoriser") }
        }
    }
}

@Composable
private fun PairStep(onPaired: () -> Unit) {
    val ctx = LocalContext.current
    val store = PoignetApp.instance.store
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sas by remember { mutableStateOf(store.masterKey?.let { PairKeys(it).verificationCode }) }

    fun accept(text: String) {
        val p = PairingPayload.parse(text)
        if (p == null) { error = "Code non reconnu. Vérifiez qu'il vient bien de l'app Poignet sur la montre."; return }
        val changed = store.masterKey?.contentEquals(p.master) != true
        store.masterKey = p.master
        store.updateWatch { it.copy(name = p.watchName) }
        if (changed) {
            // Nouvelle clé : on repart d'un anti-rejeu vierge et on (re)démarre le service tout de suite,
            // pour que la montre confirme le jumelage sans attendre la fin de l'assistant.
            store.highestUplinkSeq = 0
            LinkService.restart(ctx)
        }
        sas = PairKeys(p.master).verificationCode
        error = null
        Journal.i("jumelage", "montre jumelée (identifiant ${PairKeys(p.master).pairId})")
    }

    val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringExtra(QrScanActivity.EXTRA)?.let { accept(it) }
    }

    Title("Montre")
    Card(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Montre seule, sans iPhone ni ordinateur (recommandé)", fontWeight = FontWeight.Bold)
            TelegramCard()
        }
    }
    Card(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Ou : relais iPhone (iPhone allumé à la maison)", fontWeight = FontWeight.Bold)
            RelayCard()
        }
    }
    Text("App Poignet sur la montre (facultative)", fontWeight = FontWeight.Bold)
    Para("Elle ajoute les réponses aux messages, le décrochage, la musique, l'agenda… Sans compte Apple payant, elle ne reçoit qu'ouverte (ou en mode « Toujours actif »). Vous pouvez la jumeler plus tard.")
    Para("Sur la montre, ouvrez Poignet : un QR code s'affiche. Il contient une clé secrète unique, échangée uniquement par la caméra — jamais par Internet.")
    Button(onClick = { scan.launch(Intent(ctx, QrScanActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("Scanner le QR code de la montre") }
    Spacer(Modifier.height(16.dp))
    Text("Ou saisissez le code affiché sous le QR code :", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("XXXX-XXXX-…") }, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { accept(code) }) { Text("Valider le code") }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    sas?.let {
        Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Code de vérification", fontWeight = FontWeight.Bold)
                Text(it.chunked(3).joinToString(" "), fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Text("Il doit être identique à celui affiché sur la montre.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Button(onClick = onPaired) { Text("Les codes correspondent") }
            }
        }
    }
}

@Composable
private fun PushStep() {
    Title("Notifications montre fermée (facultatif)")
    Para("watchOS ne laisse une app tierce communiquer qu'au premier plan. Pour recevoir notifications et appels quand l'app Poignet est fermée (cas normal), le téléphone doit envoyer un « push » Apple chiffré.")
    Para("Cela exige un compte Apple Developer payant (99 €/an) et une clé APNs (.p8). Sans compte payant, Poignet fonctionne seulement quand l'app est ouverte sur la montre.")
    Para("Vous pouvez configurer la clé maintenant ou plus tard dans Réglages › Push Apple.")
    ApnsConfigCard()
}

@Composable
private fun DoneStep() {
    Title("C'est prêt")
    Para("Gardez Bluetooth activé. Quand la montre et le téléphone sont sur le même Wi-Fi (ou quand la montre utilise le point d'accès du téléphone), la liaison passe aussi par le Wi-Fi.")
    Para("Conseil Samsung : Paramètres › Batterie › Limites d'utilisation en arrière-plan › Applications jamais en veille › ajoutez Poignet.")
    Para("Le tableau de bord affiche l'état de la connexion en temps réel ; l'onglet Diagnostic détecte et corrige les problèmes courants.")
}
