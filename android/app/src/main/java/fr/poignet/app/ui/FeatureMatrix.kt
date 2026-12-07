package fr.poignet.app.ui

import fr.poignet.app.data.FeaturePrefs

enum class FeatureStatus { WORKING, EXPERIMENTAL, BLOCKED }

data class Feature(val name: String, val status: FeatureStatus, val note: String, val toggle: ((FeaturePrefs) -> Boolean)? = null)

/**
 * Matrice honnête affichée dans l'app. WORKING = logique implémentée ET couverte par des tests
 * automatisés ; la validation sur une vraie Apple Watch reste nécessaire pour tout ce qui touche la radio.
 */
object FeatureMatrix {
    val items = listOf(
        Feature("Notifications de toutes les apps", FeatureStatus.EXPERIMENTAL, "Filtrage, dédoublonnage, chiffrement testés ; livraison radio à valider sur montre"),
        Feature("Répondre (dictée, clavier, réponses rapides)", FeatureStatus.EXPERIMENTAL, "Via l'action « Répondre » de l'app Android d'origine"),
        Feature("Synchronisation suppression / lecture", FeatureStatus.EXPERIMENTAL, "Dans les deux sens ; différée si la montre est hors liaison"),
        Feature("Alerte d'appel (nom, numéro, photo)", FeatureStatus.EXPERIMENTAL, "Appels GSM + WhatsApp/Telegram/Signal via notifications"),
        Feature("Décrocher / refuser / appeler depuis la montre", FeatureStatus.EXPERIMENTAL, "TelecomManager + boutons de l'app Téléphone en secours"),
        Feature("Parler dans la montre pendant un appel GSM", FeatureStatus.BLOCKED, "Audio d'appel réservé aux apps système Android ; téléphonie watchOS réservée à l'iPhone"),
        Feature("Historique des appels", FeatureStatus.EXPERIMENTAL, "Journal d'appels Android"),
        Feature("Musique et volume", FeatureStatus.EXPERIMENTAL, "Toute app qui publie une session multimédia", { it.media }),
        Feature("Batterie téléphone / montre", FeatureStatus.EXPERIMENTAL, "Mise à jour à chaque changement"),
        Feature("Faire sonner le téléphone / la montre", FeatureStatus.EXPERIMENTAL, "Volume max, même en silencieux"),
        Feature("Calendrier et rappels", FeatureStatus.EXPERIMENTAL, "14 jours, rappels locaux sur la montre", { it.calendar }),
        Feature("Contacts", FeatureStatus.EXPERIMENTAL, "Pour l'affichage et les appels depuis la montre", { it.contacts }),
        Feature("Prochaine alarme", FeatureStatus.EXPERIMENTAL, "Lecture seule : Android n'expose pas la liste des alarmes", { it.alarms }),
        Feature("Santé → Health Connect", FeatureStatus.EXPERIMENTAL, "Pas, FC, calories, distance, sommeil, entraînements", { it.health }),
        Feature("Appareil photo à distance", FeatureStatus.EXPERIMENTAL, "Aperçu ~1 image/s, retardateur ; l'écran du téléphone doit s'allumer"),
        Feature("Météo", FeatureStatus.EXPERIMENTAL, "Open-Meteo, sans compte", { it.weather }),
        Feature("Notifications natives app fermée sans compte développeur", FeatureStatus.BLOCKED, "watchOS : seules les apps avec push APNs (compte payant) sont réveillées"),
        Feature("Remplacer l'iPhone pour l'activation de la montre", FeatureStatus.BLOCKED, "Activation et installation de l'app montre exigent un iPhone (une fois) ; les mises à jour watchOS se font depuis la montre"),
    )
}
