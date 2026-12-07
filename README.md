# Poignet — Apple Watch ↔ téléphone Android

Poignet relie une **Apple Watch** (GPS ou Cellular, watchOS 10+) à un **téléphone Android** (conçu pour le
Samsung Galaxy A16) : notifications de toutes les apps avec réponse, alertes et contrôle des appels, musique,
agenda, contacts, batterie, recherche du téléphone, météo, appareil photo, santé vers Health Connect.

- Sans root Android, sans jailbreak, **sans réinitialiser la montre**, sans toucher au verrouillage d'activation.
- Sans serveur tiers ni abonnement Poignet : liaison directe Bluetooth LE, Wi-Fi local, et push Apple envoyés
  directement par le téléphone (optionnel).
- Tout est chiffré de bout en bout (AES-256-GCM, clé générée sur la montre, transmise uniquement par QR code).

## Ce qu'il faut savoir avant tout

| | |
|---|---|
| **iPhone** | Indispensable **une fois** : la montre doit être configurée avec un iPhone (exigence Apple), qui sert aussi de relais pour installer l'app montre. Ensuite il peut rester éteint. Les mises à jour de watchOS se font **depuis la montre** (Réglages › Général › Mise à jour logicielle, en Wi-Fi). |
| **Mac + Xcode** | Indispensable pour installer l'app montre (pas de publication App Store). |
| **Compte Apple gratuit** | L'app montre fonctionne **quand elle est ouverte** et doit être réinstallée tous les **7 jours**. |
| **Compte Apple Developer (99 $/an)** | Notifications et appels **app fermée, écran éteint** (push APNs), installation valable 1 an. |
| **Audio des appels** | **Impossible** de parler dans la montre lors d'un appel GSM ou WhatsApp (interdit par Android et watchOS aux apps tierces). La montre décroche/refuse ; vous parlez au téléphone ou dans un casque. |

## Contenu

| Dossier | Contenu |
|---|---|
| `android/core` | Protocole, cryptographie, files, politiques de notification, serveur Wi-Fi (Kotlin JVM, testé) |
| `android/app` | App Android (Kotlin, Jetpack Compose, interface en français) |
| `watch/PoignetCore` | Protocole côté montre (Swift, testé sous Linux contre Kotlin) |
| `watch/App`, `watch/NotificationService`, `watch/Shared` | App watchOS (SwiftUI) et extension de notifications |
| `watch/project.yml`, `project-free.yml` | Projets XcodeGen (compte payant / gratuit) |
| `scripts/` | `build-android.sh`, `build-watch.sh`, `test-all.sh`, `test-interop-lan.sh` |
| `docs/` | Documentation (voir ci-dessous) |
| `dist/` | APK construit (non versionné) |

## Documentation

- [Guide d'installation](docs/GUIDE_INSTALLATION.md)
- [Architecture](docs/ARCHITECTURE.md) · [Protocole](docs/PROTOCOLE.md)
- [Audit des projets existants](docs/AUDIT.md) · [Audit du code et corrections](docs/AUDIT_CODE.md)
- [Compatibilité](docs/COMPATIBILITE.md) · [Limitations](docs/LIMITATIONS.md)
- [Rapport de tests](docs/RAPPORT_TESTS.md) · [Licences](docs/LICENCES.md)

## État

| Catégorie | Fonctions |
|---|---|
| **Opérationnel (tests logiciels)** | Jumelage et chiffrement, protocole Kotlin ↔ Swift, anti-doublon multi-canal, filtrage des notifications, serveur Wi-Fi local, génération des push APNs, compilation de l'APK |
| **Expérimental (à valider sur montre)** | Toutes les fonctions utilisateur : notifications, réponses, appels (alerte, décrocher, refuser, composer, historique), musique, volume, batteries, localiser, agenda, contacts, alarme, météo, appareil photo, santé |
| **Bloqué** | Audio d'appel sur la montre ; réception app fermée sans compte payant ; configuration initiale de la montre sans iPhone |

Aucune fonctionnalité n'a encore été testée sur une vraie Apple Watch : voir le [rapport de tests](docs/RAPPORT_TESTS.md).

## Construire

```bash
./scripts/test-all.sh          # tests (JVM + Swift si présent) + compilation Android
./scripts/build-android.sh     # APK release signé -> dist/
./scripts/build-watch.sh       # sur Mac : projet Xcode + compilation de l'app montre
```

Sans Mac : poussez le dépôt sur GitHub, le workflow `build` compile l'app montre sur un Mac de GitHub Actions
(gratuit pour un dépôt public ou dans le quota gratuit d'un dépôt privé) et fournit l'APK en artefact.

Licence : MIT. Code tiers : voir [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
