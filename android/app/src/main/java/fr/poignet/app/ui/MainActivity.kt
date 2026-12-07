package fr.poignet.app.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import fr.poignet.app.PoignetApp
import fr.poignet.app.link.LinkService

val Teal = Color(0xFF2BB3A6)
val Navy = Color(0xFF1E3A5F)

@Composable
fun PoignetTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(primary = Teal, secondary = Color(0xFF8FB8DE))
        else lightColorScheme(primary = Navy, secondary = Teal),
        content = content,
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = PoignetApp.instance.store
        if (store.isPaired) LinkService.start(this)
        if (intent?.getBooleanExtra("restart", false) == true) LinkService.restart(this)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        setContent {
            PoignetTheme {
                var onboarded by remember { mutableStateOf(store.onboardingDone && store.isPaired) }
                if (!onboarded) OnboardingScreen(onDone = { store.onboardingDone = true; onboarded = true; LinkService.start(this) })
                else MainScaffold(onRepair = { onboarded = false }, startTab = intent?.getIntExtra("tab", 0) ?: 0)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("restart", false)) LinkService.restart(this)
    }
}

@Composable
fun MainScaffold(onRepair: () -> Unit, startTab: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    val tabs = listOf(
        "Accueil" to Icons.Filled.Home,
        "Notifications" to Icons.Filled.Notifications,
        "Appels" to Icons.Filled.Call,
        "Diagnostic" to Icons.Filled.Build,
        "Réglages" to Icons.Filled.Settings,
    )
    Scaffold(bottomBar = {
        NavigationBar {
            tabs.forEachIndexed { i, (label, icon) ->
                NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(label, maxLines = 1) })
            }
        }
    }) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            0 -> DashboardScreen(m)
            1 -> NotificationSettingsScreen(m)
            2 -> CallSettingsScreen(m)
            3 -> DiagnosticScreen(m)
            else -> SettingsScreen(m, onRepair)
        }
    }
}
