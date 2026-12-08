# Tout gratuit, sans réinstaller sans cesse : les trois solutions

Deux règles d'Apple compliquent l'utilisation gratuite d'une app tierce sur la montre :

1. **Signature de 7 jours** : avec un identifiant Apple gratuit, une app installée par un développeur expire au bout de 7 jours.
2. **Pas de réveil app fermée** : watchOS ne réveille une app tierce fermée que par un push Apple (APNs), réservé aux comptes Developer payants (99 $/an).

Poignet propose quatre solutions gratuites. Elles se combinent.

| | Relais Telegram (recommandé) | Relais iPhone | App montre + « Toujours actif » | App montre seule |
|---|---|---|---|---|
| Notifications app fermée, écran éteint | ✅ | ✅ | ✅ (tant que le mode tourne) | ❌ (app ouverte) |
| Qui appelle (nom, numéro) | ✅ | ✅ | ✅ | ✅ (app ouverte) |
| Décrocher / refuser depuis la montre | ✅ boutons (on parle au téléphone ou aux écouteurs) | ❌ | ✅ | ✅ |
| Contenu complet des notifications | ✅ | ✅ | ✅ | ✅ |
| Répondre aux messages (WhatsApp, SMS…) | ✅ | ❌ | ✅ | ✅ |
| Musique, agenda, météo… | ❌ | ❌ | ✅ | ✅ |
| Expire tous les 7 jours | **Jamais** (App Store) | **Jamais** (App Store) | Oui : renouvellement automatique (Mac) ou en 2 clics (PC) | Idem |
| Batterie de la montre | Normale | Normale | Nettement plus sollicitée | Normale |
| Il faut | **La montre connectée à Internet, c'est tout** | iPhone allumé et connecté | Mac ou PC + iPhone pour installer | Idem |
| Contenu des messages | Passe par Telegram (comme une discussion « cloud »), sauf mode discret | Passe par ntfy.sh, sauf mode discret ou serveur personnel | Chiffré de bout en bout | Chiffré de bout en bout |

**Recommandation** : le relais Telegram, pour que la montre ne dépende que du téléphone Android (et d'Internet).
L'iPhone n'a servi qu'une fois, pour activer la montre.

## 0. Relais Telegram : la montre seule, sans iPhone ni ordinateur

Depuis juin 2026, Telegram a une app Apple Watch **native et autonome** (watchOS 26 ou plus récent) : une fois
connectée, elle reçoit ses notifications directement des serveurs de Telegram par le Wi-Fi ou le forfait de la
montre, sans iPhone. Elle s'installe depuis l'**App Store de la montre** et n'expire jamais.

Poignet en fait un tuyau : le téléphone Android envoie chaque notification et chaque appel, par l'API Bot gratuite
de Telegram, à **votre propre bot**. La conversation avec ce bot s'affiche au poignet.

**Réglage** (téléphone › Poignet › Réglages › **Relais Telegram**, environ 5 minutes, une seule fois) :

1. Montre : App Store › « Telegram » › Obtenir. L'app affiche un QR code. Sur le téléphone Android : Telegram ›
   Paramètres › Appareils › « Associer un appareil », et scannez-le.
2. Téléphone : dans Telegram, ouvrez **@BotFather**, envoyez `/newbot`, appelez-le « Poignet », copiez le jeton.
3. Collez le jeton dans Poignet › « Vérifier ».
4. « Ouvrir @votre_bot » › **Démarrer**. Poignet s'associe tout seul et envoie le mode d'emploi sur la montre.
5. Pour que le téléphone ne sonne pas en double : conversation du bot › Notifications › Personnaliser › son
   « Aucun ». **Ne coupez pas** ses notifications (la coupure est synchronisée : la montre serait muette aussi).
   Poignet masque de toute façon les messages du bot sur le téléphone et ne les renvoie jamais (pas de boucle).
6. Texte complet au poignet : montre › Réglages › Notifications › désactivez « Toucher pour afficher la
   notification complète » ; laissez « Aperçu des messages » activé dans Telegram et le mode discret de Poignet
   désactivé (par défaut). Vous lisez alors « Maman · WhatsApp — Tu rentres à quelle heure ? ».
7. Dehors : point d'accès du téléphone (guide d'installation, étape 6), ou forfait de la montre.

**Répondre aux messages depuis la montre** (WhatsApp, SMS, Messenger, Signal… toute app qui propose « Répondre »
dans sa notification Android) :
- touchez une **réponse rapide 💬** sous le message (suggestions d'Android, puis 👍 / OK / J'arrive) ;
- ou **« Répondre »** sur le message dans Telegram, puis dictez ou écrivez : la réponse part dans la bonne
  conversation, via l'app d'origine (WhatsApp répond comme WhatsApp) ;
- sans « Répondre », un texte part à la **dernière conversation reçue** (moins de 15 minutes). Poignet confirme
  toujours « ✔️ Envoyé à Maman · WhatsApp » ;
- **✓ Lu** marque le message comme lu sur le téléphone ; un message lu sur le téléphone s'efface de la montre
  (réglable) ;
- messages vocaux : non transmis (dictez, le texte dicté part normalement).

**Appels depuis la montre** : sous « 📞 Appel entrant — Maman », des boutons **✅ Décrocher**, **❌ Refuser**,
**🔕 Silence** et vos réponses rapides par SMS (« Je te rappelle »…). Si l'app montre n'affiche pas les boutons :
répondez `1` (décrocher), `2` (refuser), `3` (silence), ou dictez un texte, qui part en SMS à l'appelant. Après un
appel manqué, un texte (ou « Répondre » sur l'appel manqué) part en SMS.

**Commandes** (menu « / » du bot) : `/sonner` fait sonner le téléphone pour le retrouver, `/stop`, `/etat`
(batterie, sonnerie), `/aide`.

**Sécurité** : seul votre compte Telegram (celui qui a touché « Démarrer ») peut commander le téléphone ; les
messages et boutons de toute autre personne sont ignorés. Ne partagez jamais le jeton du bot.

**Batterie du téléphone** : Poignet garde une seule connexion en attente vers Telegram (« interrogation longue »),
réveillée seulement quand vous touchez un bouton ou écrivez : consommation très faible. Laissez Poignet exempté de
l'optimisation de batterie (Diagnostic le vérifie).

**Limites, honnêtement** :
- Décrocher depuis la montre lance l'appel **sur le téléphone** : haut-parleur automatique, ou vos écouteurs
  Bluetooth s'ils sont connectés. Le son ne peut pas passer dans la montre : Android interdit aux apps de capter
  l'audio d'un appel, et l'Apple Watch ne se connecte pas en kit mains libres à un téléphone Android.
- Les boutons sous un message de bot dépendent de l'app montre (TGWatch les gère ; sinon, « Répondre » et
  réponses 1/2/3 fonctionnent partout).
- Une réponse n'est possible que tant que la notification est encore sur le téléphone (comme sur une montre
  Wear OS) : si vous l'avez lue ou effacée sur le téléphone, Poignet vous le dit.
- L'app officielle se présente comme autonome ; si elle exigeait un iPhone pour se connecter chez vous, les apps
  « TGWatch » et « Pigeon for Telegram » (App Store de la montre, lecture gratuite) se connectent par QR code depuis
  n'importe quel Telegram, y compris Android.
- Réception iPhone éteint : annoncée par Telegram, à confirmer chez vous avec « Envoyer un test ».
- Confidentialité : les messages d'un bot ne sont pas chiffrés de bout en bout (comme les discussions Telegram
  ordinaires). Mode discret disponible. Ne partagez jamais le jeton du bot.
- L'API Bot limite le débit (environ un message par seconde vers une même conversation) : en cas de rafale, Poignet
  fait une courte pause pour les notifications mais laisse passer les appels.

## 1. Relais iPhone (aucune installation sur la montre)

Le téléphone Android envoie chaque notification et chaque appel à l'app **ntfy** (logiciel libre, gratuite sur
l'App Store) de l'iPhone jumelé à la montre. watchOS recopie alors les alertes de l'iPhone sur la montre comme pour
n'importe quelle app : app Poignet fermée, écran éteint, batterie normale, rien à renouveler.

**Réglage** : téléphone › Poignet › Réglages › **Relais iPhone** › activer, puis suivre les 5 étapes affichées
(installer ntfy sur l'iPhone, s'abonner au nom de canal affiché, autoriser les notifications urgentes, recopier les
alertes sur la montre). Bouton « Envoyer un test » pour vérifier.

**Conditions** :
- L'iPhone reste **allumé, connecté à Internet** (Wi-Fi de la maison), verrouillé. Il peut rester dans un tiroir.
- Près de l'iPhone, la montre reçoit par Bluetooth. **Loin de l'iPhone**, il lui faut Internet : un Wi-Fi qu'elle
  connaît, ou le **point d'accès** du Samsung (guide d'installation, étape 6). Une montre Cellular avec forfait n'a
  besoin de rien. Apple documente ce fonctionnement pour les montres Cellular ; pour une montre GPS en Wi-Fi, il est
  très largement constaté mais à vérifier chez vous (bouton « Envoyer un test », iPhone loin de la montre).
- Appels : la montre affiche « Appel entrant — Maman, 06… » en priorité haute. Elle ne peut **pas** décrocher : ntfy
  exécute ses boutons sur l'iPhone, qui est verrouillé et loin. Pour décrocher au poignet, utilisez l'app montre.

**Confidentialité** : le contenu passe chiffré en HTTPS par le serveur public ntfy.sh, qui peut techniquement le lire
(l'app ntfy pour iPhone ne gère pas le chiffrement de bout en bout). Le nom de canal, long et aléatoire, sert de mot
de passe. Pour ne rien exposer : **mode discret** (seulement « WhatsApp : nouveau message ») ou **serveur ntfy
personnel** (Réglages › Relais iPhone › Options).

**Limite de débit** : le serveur public ntfy.sh limite les envois anonymes. En cas de saturation (HTTP 429), Poignet
suspend 10 minutes les notifications ordinaires mais laisse passer les appels. Pour un usage très intensif : compte
ntfy, ou serveur personnel.

Alternatives libres déjà existantes, si vous ne voulez pas de Poignet sur Android :
[SMS Telebot](https://github.com/teslor/sms-telebot) (SMS, appels et notifications vers ntfy) et
[ntfy-relay](https://github.com/eja/ntfy-relay).

## 2. Installer l'app montre sans Mac : WatchBridge (PC Windows ou Linux)

[WatchBridge](https://github.com/AdminZachary/WatchBridge) (logiciel libre, MIT) installe sur l'Apple Watch, depuis
Windows, Linux ou macOS sans Xcode, une app fournie sous forme de paquet IPA, avec votre identifiant Apple gratuit.
Après un premier branchement USB, il passe par le Wi-Fi.

1. Double-cliquez sur **« Installer Poignet sur la montre (Windows).cmd »**. Il installe le pilote Apple si besoin,
   télécharge WatchBridge et `Poignet.ipa` (publié avec chaque version), crée le raccourci « Renouveler Poignet »
   sur le Bureau, puis ouvre WatchBridge et affiche les étapes.
2. Chaque semaine, **la montre vous prévient la veille** de l'expiration : raccourci › iPhone (Wi-Fi) › Installer.
   Deux minutes, sans câble. L'iPhone doit être allumé, sur le même Wi-Fi que le PC.

Limites constatées dans le code de WatchBridge 0.1.8 :
- son **renouvellement automatique** ne gère que les apps iPhone, pas encore les apps montre (fonction volontairement
  désactivée par son auteur) : d'où le rappel sur la montre et le raccourci ;
- il ne signe qu'avec les autorisations de base : **pas d'autorisation Santé**, donc **pas de mode « Toujours
  actif »** avec cette installation. Le relais iPhone couvre ce besoin.

Le paquet IPA contient une petite app iPhone « conteneur » (exigée par WatchBridge). Ne la supprimez pas : l'app
montre partirait avec elle.

## 3. Mac allumé à la maison : renouvellement 100 % automatique

Après une première installation avec « Installer Poignet sur la montre.command », lancez une fois :

```bash
./scripts/renouvellement-auto-mac.sh
```

Une tâche macOS vérifie toutes les 6 heures et renouvelle l'app tous les 4 à 5 jours, sans aucune question, par
le Wi-Fi (cochez « Connect via network » pour l'iPhone dans Xcode › Devices and Simulators). En cas d'échec, nouvel
essai 6 heures plus tard et notification sur le Mac. Avec cette installation, le mode « Toujours actif » est
disponible (Xcode accorde l'autorisation Santé aux comptes gratuits).

## Mode « Toujours actif » (app montre)

Réglages de l'app montre › **Toujours actif**. Poignet ouvre une séance d'entraînement qui n'est jamais
enregistrée (ni dans Santé, ni dans Activité) : tant qu'elle tourne, watchOS laisse l'app connectée écran éteint, et
elle peut faire vibrer le poignet pour un appel.

- Batterie nettement plus sollicitée (capteurs d'entraînement actifs) : à mesurer chez vous.
- Lever le poignet affiche Poignet au lieu du cadran (comportement de watchOS pendant un entraînement) ; la couronne
  ramène au cadran.
- Une seule séance à la fois : lancer un entraînement dans l'app Exercice arrête Poignet ; une notification propose
  de le relancer d'un toucher.
- Après un redémarrage de la montre, ouvrez Poignet une fois pour relancer le mode.

## À éviter

Les services de « signature sans expiration » ou « certificats d'un an gratuits » utilisent des certificats
d'entreprise détournés, régulièrement révoqués. Poignet transporte tous vos messages et appels : ne confiez pas sa
signature à un inconnu.
