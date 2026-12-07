# Audit des projets existants

Méthode : chaque dépôt a été cloné et analysé (code, historique git, issues, dépendances, licence).
Les README n'ont pas été pris pour argent comptant : les affirmations ont été vérifiées dans le code.

## Synthèse

| Projet | Licence réelle | Approche | Root Android | Jailbreak | Réinitialisation montre | Appels audio | Réutilisable ici |
|---|---|---|---|---|---|---|---|
| LordixDemon/apple_watch_connector | **Aucune** (fichier LICENSE absent → tous droits réservés) | Réimplémentation du jumelage natif Apple (IDS/Bluetooth Classic) | Oui (Magisk) **ou** dongle Bluetooth USB-OTG | Non | **Oui** (montre effacée puis jumelée au téléphone Android) | Non implémentés | **Non** (pas de licence) |
| zw87652015/OpiConnect | **PolyForm Shield 1.0.0** (clause de non-concurrence ; anciens commits sous GPL-3) | App montre ouverte en BLE + serveur relais APNs | Non | Non | Non | Non | **Non** pour le code actuel (non-concurrence) ; idées générales seulement |
| seemoo-lab/watchwitch | GPL-3.0 | Recherche : réimplémentation du protocole Apple (Alloy/IDS) | Oui | **Oui (iPhone jailbreaké)** pour extraire les clés | Non | Non | Non (exige jailbreak + root ; cassé à partir de watchOS 10 : chiffrement ESP à IV implicite) |
| spirosrap/watchbridge | **MIT** | Android envoie directement des push APNs à une app montre | Non | Non | Non | Non | **Oui** : génération du JWT ES256 et conversion de signature DER → JOSE reprises avec attribution |
| WearBridge | MIT | Sens inverse (notifications iPhone ANCS → montre Wear OS) | — | — | — | — | Non pertinent (mauvais sens) |
| KeepMyWatch (keepmywatch.com) | Commercial (≈ 9,99 $ achat unique) | Relais par Internet ; montre configurée d'abord avec un iPhone | Non | Non | Non | Non (alertes seulement) | Non (code fermé) ; confirme la faisabilité « app montre + relais » |

## Détails

### apple_watch_connector
- Seul projet visant le **jumelage natif** (la montre croit parler à un iPhone). Exige : Android rooté (accès HCI Bluetooth bas niveau) ou un adaptateur Bluetooth USB, et une montre effacée.
- Testé par l'auteur sur watchOS 26.2. Appels et audio : absents du code.
- Sans fichier de licence, le code n'est **pas** réutilisable légalement. Il contredit en outre deux contraintes du projet (sans root, sans réinitialisation).

### OpiConnect
- Architecture proche de la nôtre (app watchOS + BLE + push), mais dépend d'un **serveur relais** opéré par l'auteur pour les push.
- Licence PolyForm Shield : interdit d'utiliser le code pour un produit concurrent. Rien n'en a été repris.

### WatchWitch
- Excellent travail de recherche (TU Darmstadt), mais nécessite un iPhone jailbreaké pour récupérer les clés de jumelage et un Android rooté. Incompatible watchOS 10+. Hors contraintes.

### WatchBridge
- Montre que l'envoi APNs **direct depuis Android** est possible : pas de serveur tiers, mais il faut un **compte Apple Developer payant** (clé .p8).
- Repris (MIT, crédité dans `LICENCES.md` et en tête de `Apns.kt`) : signature JWT ES256, conversion DER → R||S.

### KeepMyWatch
- Produit commercial : l'app montre reçoit les notifications via un relais Internet. Mêmes limites de fond que nous (pas d'audio d'appel, pas de remplacement de l'iPhone pour la configuration).

## Conclusion de l'audit

Aucune solution existante ne respecte simultanément : sans root, sans jailbreak, sans réinitialisation,
sans serveur tiers. Poignet a donc été écrit **de zéro**, avec une seule brique tierce reprise (WatchBridge, MIT).
Le jumelage natif (seul moyen d'obtenir l'expérience « iPhone » complète, y compris l'audio d'appel)
est écarté : il exige root ou matériel supplémentaire, une réinitialisation, et du code sans licence.
