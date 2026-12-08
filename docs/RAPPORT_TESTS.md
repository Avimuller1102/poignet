# Rapport de tests

Environnement de test : conteneur Linux x86_64, JDK 21, Android SDK 36, Swift 6.4.3 (Linux).
**Aucune Apple Watch, aucun iPhone, aucun Mac et aucun téléphone Android physique n'étaient disponibles.**
Pas d'émulateur Android (pas d'accélération matérielle). Pas de Xcode : l'app montre n'a **pas** été compilée.

Commande : `./scripts/test-all.sh` (dernier passage : 0 échec).

## 0. Mise à jour « tout gratuit » (décembre 2026)

Environnement : conteneur Linux, JDK 21, Android SDK 36 ; ni Swift, ni Xcode, ni PowerShell.

| Élément | Résultat |
|---|---|
| Noyau Kotlin (`./gradlew :core:test`) | **Réussi** : tous les tests, dont 10 nouveaux (`RelayFormatTest`) |
| App Android (`:app:assembleDebug`) | **Réussi** (APK produit) |
| Android Lint (`:app:lintDebug`) | **0 erreur** (avertissements de style uniquement) |
| Scripts Bash (installeur Mac, `build-ipa.sh`, `renouvellement-auto-mac.sh`) | Syntaxe vérifiée (`bash -n`) |
| Workflows GitHub (`build.yml`, `release.yml`) | YAML valide |
| App montre (Toujours actif, rappels d'expiration), app iPhone conteneur, IPA | **Non compilés ici** (pas de Xcode) : compilés par GitHub Actions (macOS) à chaque envoi |
| Installeur Windows (PowerShell) | Relu, **non exécuté** |

Détails des choix et corrections : [AUDIT_GRATUIT.md](AUDIT_GRATUIT.md).

## 1. Tests logiciels exécutés et réussis

### Noyau Kotlin — 39 tests JUnit (module `android/core`)

| Suite | Tests | Ce qui est vérifié |
|---|---|---|
| CryptoTest | 8 | HKDF (vecteur RFC 5869 n°1), AES-GCM aller-retour, refus si sens/clé/données altérés, Base32, séquences monotones même si l'horloge recule, anti-rejeu, formats QR et code manuel |
| ProtocolTest | 15 | Codage JSON de tous les messages, tolérance aux types/champs inconnus, file descendante (fusion, acquittement), fragmentation BLE (plusieurs MTU, perte de fragment), lots Wi-Fi, HTTP minimal sur **vraie socket**, refus des requêtes trop grosses, long-polling, JWT APNs et charges push, moteur de liaison de bout en bout avec montre simulée, numérotation conservée après redémarrage et recul d'horloge, saisie tolérante du code manuel |
| PolicyTest | 8 | Filtrage des notifications : conversations (seuls les nouveaux messages, jamais vos propres réponses), dédoublonnage (même contenu, même SMS via deux apps), heures calmes, appels WhatsApp → appel VoIP, identifiants stables, groupes |
| LanIntegrationTest | 6 | Serveur Wi-Fi réel sur socket TCP : hello + réception, purge par acquittement, long-polling (réveil < 5 s), clé incorrecte → 401, rejeu → 401, chemin/corps invalides |
| VectorsTest / SwiftVectorsTest | 2 | Écriture des vecteurs pour Swift ; relecture de 13 messages produits par Swift |

### Noyau Swift — 12 tests XCTest (paquet `watch/PoignetCore`, sous Linux avec swift-crypto)

| Suite | Tests | Ce qui est vérifié |
|---|---|---|
| InteropTests | 5 | Dérivation de clés, formats de jumelage, enveloppes, fragments et messages **identiques octet par octet** aux vecteurs Kotlin |
| CoreTests | 5 | Altérations détectées, aller-retour des messages, anti-doublon multi-canal et boîte d'envoi de `WatchLink`, accusés de réception (push vs canaux ordonnés), temporisation |
| SwiftVectorWriter | 1 | Production des vecteurs relus par Kotlin |
| LiveLanTests | 1 | **Échange réel** : client Swift (`WatchLink` + `URLSession`) ↔ serveur Kotlin (`LanHttpServer`) sur socket ; réception notification + appel, rejet du doublon, envoi `callcmd` + `dismiss`, purge |

### Application Android
- Compilation debug et release (R8, minification) : **réussie**. APK signé, signature vérifiée par `apksigner`.
- Android Lint : 0 erreur après correction (1 erreur `WrongConstant` corrigée) ; avertissements restants non bloquants (dépendances plus récentes disponibles, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` assumé pour une app hors Play Store, orientation fixe des écrans de scan).
- Manifeste empaqueté vérifié (`aapt2 dump badging`) : permissions, SDK cible 36.

### Application montre
- Analyse syntaxique Swift (`swiftc -parse`) de tous les fichiers de l'app et de l'extension : **réussie**.
- La logique protocolaire qu'elle utilise (PoignetCore) est testée ci-dessus.
- **Compilée avec succès par Xcode 16.4** (GitHub Actions, macOS, simulateur watchOS, sans signature) : variante compte payant (app + extension de notifications) et variante compte gratuit. Seuls deux avertissements non bloquants (mode Swift 6) subsistent. Compilation pour une vraie montre (signée) : à faire sur un Mac avec votre compte Apple.

## 2. Tests nécessitant du matériel réel — NON effectués

| Test | Matériel | Statut |
|---|---|---|
| Compilation Xcode de l'app montre et de l'extension | Mac + Xcode | **Fait** (GitHub Actions, simulateur) ; compilation signée pour la montre : à faire |
| Installation sur Apple Watch, affichage du QR, jumelage avec le Galaxy A16 | Montre + iPhone + Mac + A16 | **À faire** |
| Liaison BLE réelle (connexion, MTU, reconnexion, arrière-plan) | Montre + A16 | **À faire** |
| Liaison Wi-Fi locale et point d'accès Samsung | Montre + A16 | **À faire** |
| Push APNs réel, déchiffrement par l'extension, écran éteint | Montre + compte payant + A16 | **À faire** |
| Appel GSM entrant : alerte, décrocher, refuser, SMS | Montre + A16 + SIM | **À faire** |
| Appel WhatsApp entrant | Montre + A16 | **À faire** |
| Réponse à SMS / WhatsApp / Telegram / Gmail | Montre + A16 | **À faire** |
| Démarrage automatique après redémarrage du téléphone, survie One UI la nuit | A16 | **À faire** |
| Consommation batterie sur 24 h | Montre + A16 | **À faire** |
| Health Connect, appareil photo, musique, météo | Montre + A16 | **À faire** |
| Relais iPhone : alerte au poignet iPhone proche, puis iPhone loin (montre en Wi-Fi / point d'accès) | Montre + iPhone + A16 | **À faire** |
| Toujours actif : réception écran éteint pendant 1 h, autonomie sur une journée | Montre + A16 | **À faire** |
| Installation et réinstallation par WatchBridge (Windows) | PC + iPhone + montre | **À faire** |
| Renouvellement automatique Mac (LaunchAgent, Wi-Fi) | Mac + iPhone + montre | **À faire** |

**Aucune fonctionnalité n'est déclarée validée sur matériel.** Le statut affiché dans l'app (onglet Accueil)
est « Expérimental » pour toutes les fonctions qui dépendent de la radio ou du système.

## Procédure de recette proposée (sur matériel)

1. `./scripts/test-all.sh` sur le Mac (tous les tests ci-dessus) puis `./scripts/build-watch.sh`.
2. Jumelage : codes identiques ; Diagnostic tout vert.
3. App montre ouverte : SMS → < 2 s ; supprimer sur la montre → disparaît du téléphone ; inversement.
4. Appel entrant → écran d'appel, refuser depuis la montre ; puis décrocher depuis la montre.
5. Couper le Bluetooth → bascule Wi-Fi (indicateur vert) ; couper le Wi-Fi → « Push seulement ».
6. App montre fermée, téléphone verrouillé 1 h → envoyer un SMS ; redémarrer le téléphone → idem.
7. Relais iPhone : Réglages › Relais iPhone › « Envoyer un test » (iPhone à côté, puis iPhone à la maison et montre
   sur le point d'accès du Samsung) ; appel entrant → « Appel entrant — nom, numéro » au poignet en < 5 s.
8. Toujours actif (installation Mac) : activer, baisser le poignet 30 min, SMS puis appel → reçus ; noter la batterie
   perdue en 1 h.
9. Exporter le journal et noter les délais observés dans ce rapport.
