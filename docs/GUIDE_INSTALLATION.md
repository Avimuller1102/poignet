# Guide d'installation (français)

Durée : environ 45 minutes la première fois. Aucune réinitialisation de la montre, aucun root, aucun jailbreak.

## Quelle installation choisir ?

- **Montre seule, sans iPhone ni ordinateur** : installez l'APK, puis Réglages › **Relais Telegram** sur le
  téléphone (6 étapes guidées, environ 5 minutes). Voir [Solutions gratuites](SOLUTIONS_GRATUITES.md#0-relais-telegram--la-montre-seule-sans-iphone-ni-ordinateur).
- **Avec un iPhone resté à la maison** : installez l'APK, puis Réglages › **Relais iPhone** sur le téléphone.
  Notifications et appels au poignet app fermée, gratuitement et sans réinstallation. Voir
  [Solutions gratuites](SOLUTIONS_GRATUITES.md). Les étapes ci-dessous ne sont alors pas nécessaires.
- **Avec l'app montre** (réponses, décrocher, musique…) : suivez la suite. Sans Mac, utilisez le **PC Windows**
  (étape 2 bis).

## Démarrage rapide (3 étapes)

1. **Téléphone** : installez l'APK Poignet (dernière version : onglet *Releases* du dépôt GitHub), ouvrez-le,
   touchez **« Tout autoriser en une fois »**, puis suivez l'assistant.
2. **Mac** (emprunté une heure suffit) + **l'iPhone auquel la montre est jumelée**, branché en USB :
   double-cliquez sur **« Installer Poignet sur la montre.command »**. Il vérifie Xcode, télécharge ce qui manque,
   détecte votre compte Apple, trouve la montre, compile et installe. Il vous dit quoi faire s'il bloque.
3. **Montre** : ouvrez Poignet › « Commencer » › scannez le QR code avec le téléphone › vérifiez le code à 6 chiffres.

Ensuite : l'app Android se met à jour **toute seule depuis ses Réglages** (voir « Mises à jour »), et watchOS se met
à jour **depuis la montre**. Le Mac et l'iPhone ne resservent que pour réinstaller l'app montre.

## Ce qu'il vous faut

| Élément | Rôle | Après l'installation |
|---|---|---|
| Votre Apple Watch (watchOS 10 ou plus, modèle GPS ou Cellular) | — | — |
| **Un iPhone auquel la montre est jumelée** (le vôtre, ou un iPhone prêté/ancien) | Activation de la montre et relais d'installation pour Xcode | Peut rester éteint dans un tiroir. Nécessaire à nouveau pour chaque réinstallation de l'app montre (pas pour les mises à jour de watchOS) |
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

1. Téléchargez `Poignet-x.y.z.apk` sur le téléphone : dépôt GitHub › *Releases* › dernière version
   (ou copiez-le par câble USB / Google Drive).
2. Ouvrez-le ; autorisez « Installer des applications inconnues » pour l'app qui l'ouvre (Mes fichiers, Chrome…).
3. Si Play Protect avertit : « Plus de détails » → « Installer quand même » (l'APK n'est pas publié sur le Play Store).
4. Ouvrez Poignet : « Tout autoriser en une fois », puis les deux réglages spéciaux (accès aux notifications,
   fonctionnement en arrière-plan) via leurs boutons « Autoriser ».

## Étape 2 — Installer l'app montre (Mac + iPhone, une fois)

**Important : il faut l'iPhone auquel la montre est jumelée.** Un autre iPhone obligerait à effacer la montre pour
la rejumeler : ne le faites pas sans en mesurer les conséquences (contenu de la montre effacé, rejumelage avec le
même identifiant Apple).

1. Sur le Mac : installez **Xcode** depuis l'App Store (gratuit, ~10 Go), ouvrez-le une fois, puis
   Xcode › Réglages (⌘,) › **Comptes** › « + » › **votre** identifiant Apple.
2. Récupérez le projet : page GitHub du dépôt › bouton vert **Code** › *Download ZIP*, puis décompressez.
3. Branchez l'iPhone au Mac en USB, déverrouillé (répondez « Se fier »). Montre au poignet, déverrouillée.
4. Double-cliquez sur **« Installer Poignet sur la montre.command »**.
   Si macOS refuse (« développeur non identifié ») : clic droit › Ouvrir › Ouvrir. Si rien ne se passe :
   ouvrez le Terminal, tapez `bash ` puis glissez le fichier dans la fenêtre, et Entrée.
5. Suivez les messages. Le programme vous demandera, si nécessaire, d'activer le **mode développeur**
   (iPhone puis montre : Réglages › Confidentialité et sécurité › Mode développeur ; l'option apparaît une
   fois l'appareil connecté à Xcode) et d'attendre que Xcode « prépare » la montre la première fois.
6. Fini : l'app Poignet est sur la montre. Si elle affiche « développeur non approuvé » :
   Réglages › Général › VPN et gestion de l'appareil › faire confiance à votre identifiant Apple.

Le programme choisit tout seul la bonne variante (compte gratuit ou payant) et génère un identifiant d'app unique,
conservé pour les réinstallations suivantes. Pour les utilisateurs avancés : `scripts/build-watch.sh`.

## Étape 2 bis — Sans Mac : installer depuis un PC Windows (WatchBridge)

1. Sur le PC : double-cliquez sur **« Installer Poignet sur la montre (Windows).cmd »** (dossier du dépôt
   téléchargé : bouton vert **Code** › *Download ZIP*). Il installe si besoin l'app « Apple Devices » (pilote de
   l'iPhone), télécharge WatchBridge et `Poignet.ipa`, crée le raccourci **« Renouveler Poignet (montre) »** sur le
   Bureau et ouvre WatchBridge avec les instructions.
2. Première fois : iPhone jumelé branché en USB et déverrouillé (« Se fier »), « Set up Wi-Fi », préparation du mode
   développeur de la montre (activer, redémarrer, confirmer), identifiant Apple, choix de `Poignet.ipa`, installer.
3. Chaque semaine (la montre prévient la veille) : raccourci › iPhone (Wi-Fi) › Installer. Deux minutes, sans câble.

Avec cette installation, le mode « Toujours actif » n'est pas disponible (WatchBridge ne fournit pas l'autorisation
Santé) : utilisez le relais iPhone pour les notifications app fermée.

## Étape 2 ter — Mac à la maison : renouvellement automatique

Après l'étape 2, lancez une fois `./scripts/renouvellement-auto-mac.sh` dans le Terminal (et cochez « Connect via
network » pour l'iPhone dans Xcode › Window › Devices and Simulators). Le Mac renouvelle l'app tous les 4 à 5 jours,
seul, par le Wi-Fi ; il vous notifie en cas de problème. Désactivation : `./scripts/renouvellement-auto-mac.sh --retirer`.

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

## Mises à jour

### App Android : depuis le téléphone, sans câble
Poignet vérifie deux fois par jour s'il existe une nouvelle version et vous envoie une notification.
Réglages › **Mise à jour de l'app** › « Rechercher » › **« Installer maintenant »**.
- Le jumelage et les réglages sont **conservés** ; la liaison se coupe quelques secondes pendant l'installation,
  puis le service redémarre et la montre se reconnecte toute seule.
- La première fois, Android demande d'autoriser Poignet à « Installer des applis inconnues », puis de confirmer.
  Sur Android 12 et plus, les mises à jour suivantes peuvent s'installer sans confirmation.
- Sécurité : Poignet refuse un fichier qui ne serait pas signé par la même clé que l'app installée (et Android
  le refuserait de toute façon).

### watchOS : depuis la montre
Montre en Wi-Fi (maison, ou point d'accès du téléphone, voir étape 6), sur son chargeur, batterie ≥ 50 % :
Réglages › Général › **Mise à jour logicielle**. Aucun iPhone n'est nécessaire (watchOS 6 et plus).

### App Poignet de la montre
Relancez simplement « Installer Poignet sur la montre.command » sur un Mac, iPhone jumelé branché.
Avec un compte gratuit, c'est aussi ce qui prolonge l'app de 7 jours ; avec un compte payant, une fois par an suffit.

## Dépannage

| Symptôme | Cause probable | Solution |
|---|---|---|
| Rien n'arrive quand l'app montre est fermée | Pas de push (compte gratuit ou clé non configurée) | Relais iPhone (Réglages du téléphone), mode « Toujours actif » (Réglages de la montre), ou étape 4 |
| Relais Telegram : rien sur la montre | Montre sans Internet ; app Telegram de la montre déconnectée ; conversation du bot coupée (« Désactiver les notifications ») | Bouton « Envoyer un test » ; ouvrir Telegram sur la montre ; réactiver les notifications du bot (son « Aucun » sur le téléphone suffit) ; point d'accès (étape 6) |
| Relais Telegram : le message est dans la conversation du bot, mais la montre ne vibre pas | Alertes livrées discrètement, ou gardées par l'iPhone jumelé | Envoyer un test, puis balayer le cadran vers le bas. Test présent : montre › Réglages › Notifications › Telegram › « Autoriser les notifications », Résumé programmé désactivé. Test absent : éteindre l'iPhone jumelé s'il ne sert plus, ou app Watch de l'iPhone › Notifications › Telegram › « Recopier les alertes » avec l'iPhone verrouillé. Sinon : « TG Watch for Telegram » |
| Relais Telegram : alertes en retard | Samsung endort Poignet ou Telegram ; point d'accès coupé ; économie d'énergie de la montre | Batterie « Non restreinte » pour Poignet et Telegram ; coupure du point d'accès sur « Jamais » ; comparer « Dernier envoi » avec l'heure de la vibration |
| Relais Telegram : le téléphone sonne aussi | Telegram du téléphone notifie les messages du bot | Conversation du bot › Notifications › Personnaliser : son « Aucun », vibreur désactivé |
| Relais Telegram : l'iPad (ou l'ordinateur) reçoit aussi tout | Chaque appareil connecté au compte Telegram est notifié | iPad : Réglages › Notifications › Telegram › désactiver (seulement cet iPad). Ordinateur : Telegram Desktop › Paramètres › Notifications. Jamais de sourdine sur la conversation du bot : elle couperait aussi la montre |
| Relais iPhone : rien sur la montre | iPhone éteint ou sans Internet ; recopie désactivée ; montre sans Internet loin de l'iPhone | Bouton « Envoyer un test » ; vérifier les étapes 3 à 5 de la fiche Relais ; point d'accès (étape 6) |
| « Toujours actif » s'arrête | Entraînement lancé dans l'app Exercice, ou redémarrage | Toucher la notification « Poignet en pause », ou ouvrir Poignet |
| « Hors liaison » sur la montre, app ouverte | Bluetooth coupé / téléphone hors de portée / autre réseau Wi-Fi | Rapprocher ; même Wi-Fi ; ou saisir l'IP du téléphone dans Réglages de la montre |
| L'app montre ne s'ouvre plus après une semaine | Signature gratuite expirée | Raccourci « Renouveler Poignet » (PC), installeur Mac, ou renouvellement automatique (étape 2 ter) |
| Codes de vérification différents | Mauvais QR scanné | Recommencer le jumelage |
| Le service s'arrête la nuit | Optimisation batterie Samsung | Étape 5 |
| Pas d'Internet sur la montre en déplacement | Point d'accès éteint, en 5 GHz ou en WPA3 seul | Étape 6 |

Pour signaler un problème : Poignet → Diagnostic → **Exporter le journal** (aucun contenu de message n'y figure).
