# Limitations et leurs causes

Classement : **Opérationnel** = implémenté et couvert par des tests automatisés (logiciel) ; **Expérimental** =
implémenté, dépend d'un comportement radio/système qui doit être validé sur une vraie montre ;
**Bloqué** = impossible sans root, jailbreak ou API privée.

## Bloqué

| Fonction | Cause |
|---|---|
| Parler dans la montre pendant un appel GSM | Android réserve la capture de l'audio d'appel (`CAPTURE_AUDIO_OUTPUT`, source `VOICE_CALL`/`VOICE_DOWNLINK`) aux applications système ; watchOS n'expose aucun profil audio Bluetooth (HFP) aux apps tierces et sa téléphonie est réservée à l'iPhone jumelé. La montre sert de **télécommande** (décrocher, refuser, raccrocher, SMS) ; l'audio reste sur le téléphone ou un casque. |
| Parler dans la montre pendant un appel WhatsApp | WhatsApp ne permet pas d'autre terminal audio qu'un périphérique Bluetooth du téléphone. |
| Notifications « natives » iPhone (synchronisation système, Ne pas déranger miroir, cadrans/complications de l'iPhone) | Réservées au jumelage natif Apple. |
| Activation de la montre et installation de l'app montre sans iPhone | Exigence d'Apple ; aucun contournement n'est tenté. (Les mises à jour de watchOS, elles, se font depuis la montre.) |
| Liste complète des alarmes Android | Android n'expose que la **prochaine** alarme (`AlarmManager.getNextAlarmClock`). |

## Contourné gratuitement

| Limite Apple | Contournement | Contrepartie |
|---|---|---|
| Montre seule, sans iPhone ni ordinateur | **Relais Telegram** : bot Telegram personnel → app Telegram autonome de la montre (watchOS 26) | Montre connectée à Internet ; répondre aux messages et décrocher/refuser depuis la montre, mais la conversation se fait sur le téléphone (haut-parleur ou écouteurs) ; contenu lisible par Telegram comme toute discussion « cloud » (sauf mode discret) ; fonctionnement iPhone éteint à vérifier chez vous (bouton « Envoyer un test ») |
| Réception app fermée sans compte payant (pas de push APNs) | **Relais iPhone** : l'app ntfy de l'iPhone reçoit les alertes, watchOS les recopie sur la montre | iPhone allumé et connecté ; pas de décrochage depuis la montre ; contenu lisible par ntfy.sh (sauf mode discret / serveur personnel) |
| Idem | **Toujours actif** : séance d'entraînement jamais enregistrée qui garde l'app en vie | Batterie ; une seule séance à la fois ; indisponible avec une installation WatchBridge |
| Signature de 7 jours (compte gratuit) | Mac : renouvellement automatique (`renouvellement-auto-mac.sh`) ; PC : WatchBridge en 2 clics ; rappel sur la montre la veille | Mac ou PC allumé, iPhone sur le même Wi-Fi |

## Expérimental (à valider sur montre)

| Fonction | Point à vérifier sur matériel réel |
|---|---|
| Liaison BLE | Stabilité de Core Bluetooth sur watchOS quand l'app passe en arrière-plan ; débit pour les images |
| Liaison Wi-Fi locale | Accès URLSession vers une IP privée (réglage « Réseau local » de watchOS), point d'accès Samsung |
| Push APNs | Délai réel, comportement en mode Économie d'énergie de la montre |
| Décrocher / refuser | `TelecomManager.acceptRingingCall`/`endCall` sur One UI ; repli sur les actions de la notification d'appel |
| Appels WhatsApp/Telegram | Détection fondée sur la notification d'appel de chaque app ; libellés susceptibles de changer |
| Répondre aux messages | Dépend de l'action « Répondre » (RemoteInput) exposée par chaque app |
| Synchronisation lu/supprimé | « Marquer comme lu » n'existe que si l'app d'origine propose cette action |
| Appareil photo | L'écran du téléphone doit pouvoir s'allumer (Android 10+ restreint le lancement d'activités en arrière-plan) |
| Santé → Health Connect | Correspondance des types et unités ; Health Connect doit être installé/à jour |
| Haut-parleur pendant un appel | Bascule audio non garantie sur toutes les surcouches |
| Relais iPhone loin de l'iPhone (montre GPS en Wi-Fi) | Recopie des alertes de l'iPhone par Internet : documentée par Apple pour les montres Cellular, à vérifier en Wi-Fi |
| Toujours actif | Maintien de la liaison Bluetooth en arrière-plan pendant la séance (le Wi-Fi local prend le relais sinon) ; autonomie réelle |
| Installation WatchBridge | Outil jeune (0.1.x) ; installation sur la montre validée par son auteur sur quelques combinaisons iOS/watchOS |

## Contraintes de fonctionnement

- **App montre ouverte** : liaison directe Bluetooth/Wi-Fi, latence < 1 s.
- **App montre fermée** : push (compte payant), ou relais iPhone / Toujours actif (gratuits). Les données volumineuses (contacts, agenda) se synchronisent à l'ouverture.
- **Vibration continue d'appel** : watchOS n'autorise pas une app à vibrer en boucle en arrière-plan ; app fermée, c'est la notification système (son/vibration de catégorie « sensible au temps ») qui alerte.
- **Compte gratuit** : l'app montre expire tous les 7 jours : renouvellement automatique (Mac) ou WatchBridge (PC), rappel la veille sur la montre.
- **Taille des push** : 4 Ko chez Apple ; les images ne passent que par Bluetooth/Wi-Fi.
- **Confidentialité** : Apple voit qu'un push est envoyé à la montre (horodatage, taille), jamais son contenu (chiffré de bout en bout).
