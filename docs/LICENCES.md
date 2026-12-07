# Licences

Poignet est publié sous licence **MIT** (fichier `LICENSE` à la racine).

## Code tiers repris

| Origine | Licence | Utilisation |
|---|---|---|
| spirosrap/watchbridge | MIT | Génération du JWT ES256 pour APNs et conversion de signature DER → JOSE (`android/core/.../Apns.kt`, attribution dans le commentaire de l’objet) |

Aucun code n'a été repris de apple_watch_connector (aucune licence), OpiConnect (PolyForm Shield, non-concurrence)
ni WatchWitch (GPL-3, et approche incompatible).

## Dépendances

| Dépendance | Licence |
|---|---|
| AndroidX (core, activity, Compose, Material 3, lifecycle, CameraX, Health Connect client) | Apache 2.0 |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache 2.0 |
| OkHttp 4 (Square) | Apache 2.0 |
| ZXing core | Apache 2.0 |
| swift-crypto (Apple, tests Linux uniquement ; CryptoKit sur la montre) | Apache 2.0 |
| fwcd/swift-qrcode-generator | MIT |

## Services

| Service | Conditions |
|---|---|
| Apple Push Notification service | Compte Apple Developer ; contenu chiffré de bout en bout par Poignet |
| Open-Meteo (météo) | Gratuit pour usage non commercial, sans clé ; attribution CC BY 4.0 des données |

## Marques

Apple, Apple Watch, iPhone, watchOS et Xcode sont des marques d'Apple Inc. Samsung et Galaxy sont des marques de
Samsung Electronics. Poignet n'est ni affilié ni approuvé par ces sociétés.
