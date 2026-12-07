# Guide d'installation (français)

Durée : environ 45 minutes la première fois. Aucune réinitialisation de la montre, aucun root, aucun jailbreak.

## Ce qu'il vous faut

| Élément | Rôle | Après l'installation |
|---|---|---|
| Votre Apple Watch (watchOS 10 ou plus, modèle GPS ou Cellular) | — | — |
| **Un iPhone auquel la montre est jumelée** (le vôtre, ou un iPhone prêté/ancien) | Activation de la montre et relais d'installation pour Xcode | Peut rester éteint dans un tiroir. Nécessaire à nouveau pour les mises à jour de watchOS et chaque réinstallation |
| **Un Mac** avec Xcode 15 ou plus récent | Compile et installe l'app montre | Nécessaire seulement pour réinstaller/mettre à jour |
| Un compte Apple (gratuit) **ou** Apple Developer (99 $/an) | Signature de l'app | Voir tableau ci-dessous |
| Le Samsung Galaxy A16 | — | — |

| | Compte gratuit | Compte Apple Developer payant |
|---|---|---|
| Durée de validité de l'app montre | **7 jours**, puis réinstallation depuis le Mac | 1 an |
| Notifications quand l'app montre est fermée / écran éteint | **Non** (watchOS ne réveille une app que par push APNs) | **Oui** |
| Appels entrants app fermée | Non | Oui |
| Fonctionnement app ouverte (Bluetooth / Wi-Fi) | Oui | Oui |

> Si la montre n'est jumelée à aucun iPhone, elle doit d'abord être configurée avec un iPhone : c'est une
> exigence d'Apple, que Poignet ne contourne pas. **Ne réinitialisez pas la montre** : ce n'est pas nécessaire.
> Si vous le faisiez quand même, tout son contenu serait effacé et il faudrait la rejumeler à un iPhone avec
> le même identifiant Apple (le verrouillage d'activation reste actif).

## Étape 1 — Installer l'app Android

1. Copiez `Poignet-1.0.0.apk` sur le téléphone (câble USB, Google Drive…).
2. Ouvrez-le ; autorisez « Installer des applications inconnues » pour l'app qui l'ouvre (Mes fichiers, Chrome…).
3. Si Play Protect avertit : « Plus de détails » → « Installer quand même » (l'APK n'est pas publié sur le Play Store).

## Étape 2 — Installer l'app montre (sur le Mac)

1. Installez Xcode (App Store) et XcodeGen : `brew install xcodegen`.
2. Dans Xcode → Réglages → Comptes, ajoutez votre identifiant Apple.
3. Copiez `watch/Local.xcconfig.example` en `watch/Local.xcconfig` et renseignez :
   - `DEVELOPMENT_TEAM` : identifiant d'équipe (Xcode → Réglages → Comptes → votre équipe) ;
   - `BUNDLE_ID` : un identifiant unique à vous, par ex. `com.prenomnom.poignet`.
4. Sur l'iPhone : Réglages → Confidentialité et sécurité → **Mode développeur** → activer (redémarrage). Puis sur la
   montre : Réglages → Confidentialité et sécurité → Mode développeur → activer.
5. Branchez l'iPhone au Mac, montre au poignet et déverrouillée, à proximité.
6. Lancez :
   - compte payant : `./scripts/build-watch.sh device`
   - compte gratuit : `FREE=1 ./scripts/build-watch.sh device`
7. Ouvrez `watch/Poignet.xcodeproj`, choisissez la cible **Poignet** et votre montre comme destination, puis **Product → Run**.
   La première fois, sur la montre : Réglages → Général → VPN et gestion de l'appareil → faire confiance au développeur.

## Étape 3 — Jumeler la montre et le téléphone

1. Ouvrez **Poignet** sur le téléphone : l'assistant demande les autorisations (notifications, téléphone, contacts,
   agenda, appareils à proximité, caméra). Chaque autorisation est expliquée ; vous pouvez en refuser certaines.
2. Ouvrez **Poignet** sur la montre → « Commencer » : un QR code s'affiche.
3. Sur le téléphone, « Scanner le QR code de la montre » (ou saisissez le code affiché sous le QR).
4. Vérifiez que le **code à 6 chiffres** est identique sur les deux écrans, puis « Les codes correspondent ».

## Étape 4 (compte payant) — Activer les notifications app fermée

1. Sur developer.apple.com → Certificates, IDs & Profiles → **Keys** → créer une clé avec « Apple Push Notifications service (APNs) ». Téléchargez le fichier `.p8` (une seule fois possible).
2. Copiez le `.p8` sur le téléphone. Dans Poignet → Réglages → Push Apple : importez-le, saisissez le **Key ID**,
   le **Team ID** et le **même identifiant d'app** que `BUNDLE_ID`.
3. Ouvrez Poignet sur la montre près du téléphone : elle transmet son jeton. L'écran Diagnostic doit afficher « Push Apple : Prêt ».
4. Testez : verrouillez le téléphone, fermez l'app montre, envoyez-vous un SMS.

La clé `.p8` est chiffrée dans le téléphone (Android Keystore) et n'est envoyée qu'à Apple pour signer les push.

## Étape 5 — Réglages indispensables sur Samsung (One UI)

Sans eux, One UI arrête l'app en arrière-plan :
1. Réglages → Applications → Poignet → Batterie → **Non restreinte**.
2. Réglages → Batterie → Limites d'utilisation en arrière-plan → **Applications jamais en veille** → ajouter Poignet.
3. Poignet → Diagnostic : toutes les lignes doivent être vertes ou expliquées. Les boutons « Corriger » ouvrent le bon écran.
4. Facultatif : laissez le Bluetooth activé ; activez le Wi-Fi ou le **point d'accès mobile** si la montre doit rester joignable hors portée Bluetooth (la montre se connecte au point d'accès du téléphone comme à un Wi-Fi).

## Étape 6 (facultative) — Internet sur la montre grâce au point d'accès du téléphone

Sans iPhone à proximité, une Apple Watch GPS n'a Internet que par le Wi-Fi. En la connectant au **point d'accès
mobile** du Samsung, **tout** son trafic Internet passe par la 4G/5G du téléphone : recherches et réponses de Siri,
liens ouverts depuis Messages ou Mail, météo, Plans, apps qui vont sur Internet.

> Il n'y a pas d'app Safari sur l'Apple Watch : le web s'ouvre en touchant un lien (Messages, Mail) ou via Siri
> (« Dis Siri, cherche… »).

**Pourquoi pas par Bluetooth ?** Une Apple Watch ne récupère Internet par Bluetooth qu'auprès de son iPhone
jumelé, avec un protocole privé d'Apple. watchOS ne sait pas utiliser le partage de connexion Bluetooth d'Android,
et aucune app ne peut fournir Internet à tout le système de la montre. Le Bluetooth de Poignet ne transporte que les
données de Poignet (notifications, appels, musique…).

### Mise en place (une seule fois)
1. **Sur le Samsung** : Paramètres → Connexions → Point d'accès mobile et modem → Point d'accès mobile.
   - **Bande : 2,4 GHz** (la plus compatible ; indispensable pour les montres antérieures à la Series 6).
   - **Sécurité : WPA2-Personnel** (plutôt que « WPA3 uniquement »).
   - Notez le nom du réseau et le mot de passe.
2. **Sur la montre** : Réglages → Wi-Fi → choisissez le réseau du téléphone et saisissez le mot de passe.

La montre s'en souvient : ensuite, **dès que le point d'accès est allumé, elle s'y connecte toute seule**.

### Au quotidien : allumer le point d'accès
- **Volet rapide** : glissez deux fois du haut de l'écran et touchez la tuile « Point d'accès mobile »
  (ajoutez-la via le crayon ✎ si elle n'y est pas).
- **Automatique** : dans l'app **Modes et routines**, créez une routine du type « quand je me déconnecte du Wi-Fi
  de la maison → activer le point d'accès mobile ». L'action proposée dépend de la version de One UI ; si elle
  n'existe pas sur votre téléphone, utilisez la tuile du volet rapide.

Poignet ne peut pas l'allumer à votre place : Android interdit aux applications d'activer le point d'accès avec
Internet.

### Bon à savoir
- **Bonus Poignet** : sur ce point d'accès, la montre joint aussi le téléphone en Wi-Fi local. La liaison Poignet
  devient plus rapide et porte plus loin que le Bluetooth.
- **Batterie** : le point d'accès consomme sur les deux appareils, surtout le téléphone. One UI peut le couper
  automatiquement après un délai sans appareil connecté (réglage « Délai d'expiration »).
- **Data mobile** : la consommation est décomptée de votre forfait ; elle reste faible pour une montre.
- **Si l'iPhone est allumé et à proximité**, la montre passe d'abord par lui ; iPhone éteint, elle utilise le Wi-Fi.

## Dépannage

| Symptôme | Cause probable | Solution |
|---|---|---|
| Rien n'arrive quand l'app montre est fermée | Pas de push (compte gratuit ou clé non configurée) | Étape 4, ou ouvrez l'app montre |
| « Hors liaison » sur la montre, app ouverte | Bluetooth coupé / téléphone hors de portée / autre réseau Wi-Fi | Rapprocher ; même Wi-Fi ; ou saisir l'IP du téléphone dans Réglages de la montre |
| L'app montre ne s'ouvre plus après une semaine | Signature gratuite expirée | Réinstaller depuis le Mac (étape 2.6–2.7) |
| Codes de vérification différents | Mauvais QR scanné | Recommencer le jumelage |
| Le service s'arrête la nuit | Optimisation batterie Samsung | Étape 5 |
| Pas d'Internet sur la montre en déplacement | Point d'accès éteint, en 5 GHz ou en WPA3 seul | Étape 6 |

Pour signaler un problème : Poignet → Diagnostic → **Exporter le journal** (aucun contenu de message n'y figure).
