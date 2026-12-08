# Audit « tout gratuit, tout automatique » (décembre 2026)

Objectif : supprimer, sans compte Apple payant, les deux limites « rien app fermée » et « réinstaller tous les
7 jours », en privilégiant des briques open source, puis vérifier que l'ensemble tient debout.

## Pistes étudiées

| Piste | Verdict | Raison (vérifiée dans le code ou la documentation) |
|---|---|---|
| **ntfy** (app iPhone libre + serveur ntfy.sh) | **Retenue : relais iPhone** | Les alertes de l'iPhone sont recopiées sur la montre par watchOS, app fermée, sans signature à renouveler. Code de l'app iOS lu : priorité 4–5 → notification « urgente » (time-sensitive), titre et texte affichés. Boutons d'action : exécutés au premier plan **sur l'iPhone** (`options: [.foreground]`) → inutilisables pour décrocher depuis la montre, donc non utilisés |
| **WatchBridge** (MIT) | **Retenue : installation depuis Windows/Linux** | Installe une app montre avec un identifiant Apple gratuit, Wi-Fi après un premier branchement USB |
| Renouvellement automatique de WatchBridge | **Non disponible pour la montre** | `src-tauri/src/renewal/live.rs` : `install_watch` renvoie `WatchNotSupported` ; `require_phone_archive` refuse les IPA avec `Watch/`. Sa documentation le confirme (« automatic Watch renewal is not supported »). D'où : rappel sur la montre + raccourci Windows, ou Mac automatique |
| Autorisations accordées par WatchBridge | **Base seulement** | `isideload` signe avec les droits du profil généré ; seuls App Groups et « increased memory » sont activés sur l'App ID : **pas de HealthKit**, donc pas de séance d'entraînement |
| **Xcode + LaunchAgent macOS** | **Retenue : renouvellement 100 % automatique** | Xcode accorde HealthKit aux comptes gratuits (tableau « Supported capabilities » d'Apple, colonne *Apple Developer*) ; `xcodebuild -allowProvisioningUpdates` régénère le profil de 7 jours sans intervention |
| **Séance HealthKit** (`HKWorkoutSession`) | **Retenue : mode « Toujours actif »** | Seul moyen documenté par Apple de garder une app tierce en vie écran éteint sans push. Coût batterie réel |
| `WKExtendedRuntimeSession` | Écartée | Sessions courtes (≤ 1 h) qui ne peuvent pas se relancer seules en arrière-plan |
| SideStore / AltStore / iLoader | Écartés | Renouvellent des apps **iPhone** ; aucune prise en charge documentée des apps montre |
| Apple Watch Companion (jumelage natif Android) | Écarté | Root obligatoire, seul le OnePlus 13 accepté, notifications non fonctionnelles (octobre 2026) |
| Services de « signature d'un an » | Écartés | Certificats d'entreprise détournés, révoqués, et accès à tous vos messages |
| SMS Telebot, ntfy-relay (Android → ntfy) | Alternatives citées | Font le même relais ; intégré à Poignet pour profiter de ses filtres, des noms de contacts et éviter les doublons |

## Problèmes trouvés et corrigés

| # | Problème | Effet | Correction |
|---|---|---|---|
| 1 | Le service Android refusait de tourner sans montre jumelée | Relais impossible sans l'app montre | Mode « relais iPhone seul » : service sans Bluetooth/Wi-Fi local, surveillance des appels et notifications active |
| 2 | L'assistant Android imposait le jumelage de la montre | Impossible de terminer l'installation avec le relais seul | Étape « Montre » : relais iPhone ou jumelage, au choix |
| 3 | Notifications et appels reçus deux fois (app montre + relais) | Doublons au poignet | Le relais se tait quand l'app montre est connectée en direct (réglable) |
| 4 | Serveur ntfy saturé (HTTP 429) | Perte silencieuse | Pause de 10 min des notifications ordinaires ; appels toujours envoyés (3 essais) ; erreur visible dans Réglages et Diagnostic |
| 5 | Message trop long pour ntfy (4 096 octets) | Refus du serveur | Texte tronqué à 900 caractères (test sur texte UTF-8 multi-octets) |
| 6 | `setActive(false)` coupait toutes les liaisons dès que l'écran de la montre s'éteint | Aucune réception écran éteint, même avec une séance active | Liaisons conservées tant que « Toujours actif » tourne |
| 7 | Vibration d'appel seulement app au premier plan | Appel manqué écran éteint | Vibration aussi pendant « Toujours actif » (autorisée par watchOS pendant un entraînement) |
| 8 | Variante gratuite sans HealthKit | Interrupteur « Santé → Health Connect » sans effet, mode « Toujours actif » impossible | HealthKit ajouté (accepté pour les comptes gratuits) ; si Apple le refusait, l'installeur recompile sans |
| 9 | Paquet incompatible avec WatchBridge (app montre seule, `WKWatchOnly`) | Installation sans Mac impossible | `project-ipa.yml` (app iPhone conteneur + app montre), `build-ipa.sh` contrôle les identifiants exigés par WatchBridge ; IPA publié avec chaque version et en artefact CI |
| 10 | Aucun avertissement avant l'expiration de 7 jours | App qui disparaît sans prévenir | Date lue dans le profil embarqué ; notifications la veille et 3 h avant ; date affichée dans les Réglages de la montre |
| 11 | Installation WatchBridge : « Toujours actif » échouerait sans explication | Confusion | Autorisation détectée dans le profil ; interrupteur grisé avec explication |
| 12 | Séance « Toujours actif » perdue après un plantage | Mode arrêté en silence | `handleActiveWorkoutRecovery` récupère la séance ; arrêt imposé par watchOS → notification « touchez pour relancer » |

## Vérifié ici

- 10 nouveaux tests du formatage du relais (titres, mode discret, troncature < 4 096 octets, appels, numéros masqués,
  préférences, noms de canal) ; ensemble des tests du noyau Kotlin : **réussis**.
- Compilation de l'app Android et Android Lint : voir [rapport de tests](RAPPORT_TESTS.md).
- Syntaxe des scripts Bash (`bash -n`) et des workflows GitHub (YAML).

## Non vérifiable ici (pas de Mac, de montre ni d'iPhone)

- Compilation de l'app montre et du paquet IPA : faite automatiquement par GitHub Actions (macOS) à chaque envoi.
- Script PowerShell Windows : relu, non exécuté.
- Sur matériel : recopie des alertes ntfy sur une montre GPS loin de l'iPhone ; autonomie en « Toujours actif » ;
  installation réelle par WatchBridge. Procédure : [rapport de tests](RAPPORT_TESTS.md#procédure-de-recette-proposée-sur-matériel).
