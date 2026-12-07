package fr.poignet.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import fr.poignet.app.data.Journal
import fr.poignet.app.data.Store

class PoignetApp : Application() {
    lateinit var store: Store
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        Journal.init(this)
        store = Store(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Liaison avec la montre", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Notification permanente exigée par Android pour fonctionner en arrière-plan."
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Alertes Poignet", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Recherche du téléphone, appareil photo à distance, problèmes de connexion."
            },
        )
        Journal.i("app", "démarrage ${BuildConfig.VERSION_NAME}")
    }

    companion object {
        const val CH_SERVICE = "service"
        const val CH_ALERTS = "alerts"
        lateinit var instance: PoignetApp
            private set
    }
}
