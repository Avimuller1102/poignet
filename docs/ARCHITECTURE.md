# Architecture

```
┌────────────────────── Samsung Galaxy A16 (Android, app « Poignet ») ──────────────────────┐
│ NotificationBridge (NotificationListenerService) ─┐                                       │
│ CallMonitor / CallController (Telecom)            ├─► LinkService (service de premier plan │
│ DataSync (agenda, contacts, alarme, météo)        │      « connectedDevice », redémarre    │
│ MediaBridge, FindPhone, CameraRemote, HealthWriter┘      au boot)                          │
│                                                          │                                 │
│                                   LinkEngine (module core, JVM pur, testé)                 │
│                                   file descendante + accusés + anti-rejeu + chiffrement    │
│                       ┌──────────────────┼──────────────────────┐                          │
│                 BleServer (GATT)   LanHttpServer :47320     ApnsSender (HTTP/2)            │
└───────────────────────┼──────────────────┼──────────────────────┼──────────────────────────┘
                        │ BLE              │ Wi-Fi / point d'accès│ Internet → Apple (APNs)
┌───────────────────────┼──────────────────┼──────────────────────┼──────────────────────────┐
│ Apple Watch     BLECentral         LanClient (URLSession)  NotificationService (extension) │
│ (app autonome          └────────── Hub (WatchLink, PoignetCore) ◄──────┘                    │
│  watchOS 10+)          Notifier (UNUserNotificationCenter), vues SwiftUI, HealthSync        │
└────────────────────────────────────────────────────────────────────────────────────────────┘
```

## Pourquoi cette architecture

| Option | Verdict | Raison |
|---|---|---|
| Jumelage natif Apple (IDS, Bluetooth Classic, protocoles Alloy) | Écarté | Exige root/dongle + réinitialisation + rétro-ingénierie fragile ; aucun code réutilisable sous licence |
| ANCS / AMS (profils BLE Apple) | Inapplicable | C'est l'iPhone qui les expose ; la montre en est cliente, pas serveur |
| Bluetooth Classic, HFP/A2DP vers la montre | Bloqué | watchOS n'expose aucun profil audio Bluetooth aux apps tierces |
| **BLE GATT** (téléphone périphérique, montre centrale) | Retenu | Core Bluetooth est disponible sur watchOS, **seulement app au premier plan** (ou brièvement en arrière-plan) |
| WebSocket / Network.framework sur watchOS | Bloqué | Réservé aux apps en session audio (Apple TN3135) |
| **HTTP URLSession vers l'IP locale du téléphone** | Retenu | Seule API réseau générale disponible ; long-polling pour une latence < 1 s quand l'app est ouverte |
| **Push APNs direct depuis Android** | Retenu (optionnel) | Seul moyen de réveiller la montre app fermée, écran éteint. Exige un compte Apple Developer payant ; aucun serveur intermédiaire |
| Serveur relais Internet | Écarté | Contraire à « éviter serveurs externes et abonnements » |

## Composants Android (`android/`)

- `core/` — module Kotlin JVM sans dépendance Android : `Crypto.kt`, `Pairing.kt`, `Messages.kt`,
  `Framing.kt`, `Queues.kt`, `NotificationPolicy.kt`, `Apns.kt`, `MiniHttp.kt`, `LanHttpServer.kt`, `LinkEngine.kt`.
- `app/` — `LinkService` (orchestrateur, service de premier plan type `connectedDevice`, `BootReceiver`),
  `BleServer`, `LanServer`, `ApnsSender`, `NotificationBridge`, `telephony/Calls.kt`, `features/*`, interface Compose `ui/*`.
- Secrets : clé de jumelage et clé APNs chiffrées par une clé AES-GCM de l'Android Keystore (`KeyVault`), sauvegardes désactivées.

## Composants montre (`watch/`)

- `PoignetCore/` — paquet Swift (CryptoKit sur Apple, swift-crypto sous Linux pour les tests) : même protocole, mêmes vecteurs que Kotlin.
- `App/` — `Hub` (état, routage), `BLECentral`, `LanClient`, `Notifier`, `HealthSync`, vues SwiftUI en français.
- `NotificationService/` — extension qui déchiffre le push (le serveur Apple ne voit qu'un bloc chiffré et un texte générique).
- `Shared/` — Trousseau (clé non synchronisée iCloud, `AfterFirstUnlockThisDeviceOnly`) et stockage App Group.

## Fiabilité et absence de doublons

- Chaque message descendant reçoit un **numéro de séquence** dans la file du téléphone. Quel que soit le canal
  (BLE, Wi-Fi, push), il est scellé avec ce même numéro : la montre ignore la seconde copie (`ReplayGuard`).
- La montre acquitte (`hello.since`, `ack`) ; le téléphone purge. Les éléments du même type sont **fusionnés**
  (une seule météo, un seul état d'appel par appel…), la suppression d'une notification annule son envoi s'il est en attente.
- Repli push : si un élément reste non acquitté 4 s alors qu'une liaison directe est active (0,4 s sinon), il part par APNs.
- `apns-collapse-id` = identifiant de notification = identifiant de la notification locale : remplacement, pas duplication.

## Énergie

- Android : aucun réveil périodique ; tout est événementiel (notifications, appels, diffusions système).
  Le serveur Wi-Fi est un `ServerSocket` bloquant (0 CPU au repos). Le BLE annonce en mode « équilibré » (compromis latence/batterie), puissance moyenne.
- Montre : BLE et Wi-Fi uniquement app ouverte ; sinon push (géré par le système) et rafraîchissement en arrière-plan limité par watchOS.
