# Audit du code : corrections apportées

Relecture complète des deux applications (Android et montre), à la recherche de ce qui empêcherait
un fonctionnement fiable sur le matériel réel. Chaque correction est accompagnée, quand c'est testable
sans montre, d'un test automatisé.

## Bugs sérieux (perte ou duplication de données)

| # | Problème | Effet constaté | Correction | Test |
|---|---|---|---|---|
| 1 | Un push APNs faisait avancer l'accusé de réception de la montre | Le téléphone oubliait des éléments jamais livrés (agenda, contacts, état) plus anciens que le push | L'accusé n'avance que par les canaux ordonnés (Bluetooth, Wi-Fi) ; les séquences reçues par push sont mémorisées à part (`pushSeen`) | `testPushDoesNotAdvanceAckButDirectReplayDoes` |
| 2 | Un élément déjà reçu par push, puis renvoyé par Wi-Fi, n'était pas accusé | Le téléphone le renvoyait sans fin (boucle de long-polling) | Toute enveloppe authentique reçue par un canal ordonné est accusée, même doublon ou type inconnu | idem |
| 3 | Échec d'envoi BLE côté téléphone : la file d'envoi était vidée mais considérée comme envoyée | Messages perdus si un élément plus récent était ensuite accusé | Après échec ou déconnexion, tout ce qui n'est pas accusé repart (la montre ignore les doublons) | — (radio) |
| 4 | Déconnexion BLE côté montre pendant un envoi | Réponse, refus d'appel ou « effacer » perdus | Les messages non confirmés retournent dans la boîte d'envoi persistante | — (radio) |

## Bugs fonctionnels

| # | Problème | Correction |
|---|---|---|
| 5 | N'importe quel appareil BLE à proximité qui se connectait remplaçait la montre comme destinataire | La montre n'est retenue qu'à son abonnement aux indications ; MTU mémorisé par appareil |
| 6 | Vos propres réponses (envoyées depuis la montre) revenaient en notification au poignet | Les messages de l'utilisateur (MessagingStyle) sont filtrés (test `ownRepliesAreNotForwarded`) |
| 7 | Android 11+ : nom des applications remplacé par leur identifiant (« com.whatsapp ») | Déclaration `<queries>` des applications du lanceur |
| 8 | Météo périodique lancée sur le fil principal : toujours en échec (`NetworkOnMainThreadException`) | Exécution en arrière-plan |
| 9 | Messages montants traités en parallèle : ordre « répondre puis effacer » non garanti | File montante séquentielle |
| 10 | Chaque ouverture de l'app montre en Wi-Fi déclenchait un push inutile (budget push watchOS gaspillé) | Pas de push pour les réponses à la montre elle-même |
| 11 | Notification déjà affichée par Bluetooth, puis reçue par push : nouvelle sonnerie | L'extension remplace sans son ni vibration |
| 12 | Appel « en attente » (`held`) : l'écran d'appel se fermait | État pris en charge |
| 13 | Appel reçu par push puis traité bien plus tard : écran d'appel fantôme | États « sonne » de plus de 2 minutes ignorés |
| 14 | Contenu déchiffré par l'extension non pris en compte si l'app était au premier plan | Boîte de réception absorbée à chaque présentation |
| 15 | Action « Marquer comme lu » détectée à tort (« Plus d'options » contient « lu ») | Comparaison par mot entier |
| 16 | Constante Android 11 (« hameçonnage ») prise pour « refuser l'appel » | Refus reconnu au libellé uniquement |
| 17 | Rejumelage avec une autre montre : le service gardait l'ancienne clé | Redémarrage immédiat du service et remise à zéro de l'anti-rejeu |
| 18 | Dissociation incomplète côté montre (séquences, adresses, boîte d'envoi conservées) | Remise à zéro complète |
| 19 | Jeton push périmé (app montre réinstallée) : échecs répétés | Jeton effacé sur réponse 410 ; la montre en renvoie un à l'ouverture |
| 20 | Santé : lots accumulés hors liaison, pouvant évincer des réponses de la boîte d'envoi | Envoi seulement liaison établie |
| 21 | Double vibration à l'arrivée d'une notification app ouverte | Vibration laissée au système |
| 22 | Jumelage impossible si le Bluetooth ne trouve pas le téléphone | Saisie de l'IP du téléphone dès l'écran de jumelage |
| 23 | Syntaxe `TextFieldLink` à fermetures multiples ambiguë | Arguments explicites |
| 24 | Serveur Wi-Fi : 4 fils seulement, saturables par des long-polls abandonnés | 8 fils |

## Ce qui reste non vérifiable ici

La compilation de l'app montre exige Xcode. Le fichier `.github/workflows/build.yml` la réalise
gratuitement sur un Mac de GitHub Actions dès que le projet est poussé sur GitHub (variantes compte payant
et gratuit, sans signature), en plus des tests Kotlin et Swift et de la construction de l'APK.

## Deuxième passe

| # | Problème | Correction |
|---|---|---|
| 25 | Le Bundle ID de l'app montre devait être recopié à la main côté Android ; une faute bloquait tous les push | La montre l'annonce elle-même (`hello.bid`) ; la saisie manuelle n'est plus qu'un repli |
| 26 | Jeton push obtenu après la connexion : le téléphone ne le recevait qu'à la connexion suivante | La montre renvoie son identité dès qu'elle obtient un jeton |
| 27 | Requêtes HTTP vers une adresse IP brute pas couvertes de façon fiable par l'exception ATS « réseau local » | Exception ATS générale (contenu déjà chiffré de bout en bout) |
| 28 | Variante compte gratuit : capacité HealthKit pas garantie pour une équipe personnelle, risque d'échec de signature | Retirée de la variante gratuite (la santé est alors indisponible, sans plantage) |
| 29 | Télécommande photo : écran vide pendant « photo prise » | La dernière image reste affichée |

Vérifications faites dans cette passe :
- La bibliothèque QR de la montre (`swift-qrcode-generator` 2.0.2) existe bien dans cette version. Elle a été compilée et exécutée sous Linux avec le code exact de l'écran de jumelage : QR de version 5 (37 × 37 modules), lisible sur l'écran de la montre.
- Les fichiers XcodeGen (`project.yml`, `project-free.yml`) sont analysés comme YAML valide, avec les capacités attendues.
- Toutes les sources de l'app montre passent l'analyse syntaxique Swift.

## Troisième passe

| # | Problème | Correction | Test |
|---|---|---|---|
| 30 | Après un redémarrage du service, si l'horloge du téléphone avait reculé (correction automatique de l'heure), les nouveaux messages pouvaient recevoir des numéros inférieurs à ceux déjà accusés par la montre, et être purgés sans livraison | Dernier numéro attribué conservé entre redémarrages ; un accusé de la montre plus élevé relève aussi le compteur | `downlinkSeqSurvivesRestartAndClockGoingBack` |
| 31 | Saisie manuelle du code de jumelage : taper « 0 » pour « O », « 1 » pour « I » ou « 8 » pour « B » faisait échouer le code | Ces chiffres, absents de l'alphabet du code, sont corrigés automatiquement (Kotlin et Swift) | `manualCodeToleratesConfusableCharacters` |
| 32 | Guide : pas d'explication pour avoir Internet sur la montre en déplacement | Nouvelle étape 6 (point d'accès du téléphone, pourquoi pas le Bluetooth, automatisation) | — |

Relus sans anomalie bloquante : cryptographie et enveloppes (Kotlin, Swift), fragmentation BLE et lots Wi-Fi,
format de jumelage, journal (aucun contenu de message), diagnostic, assistant de premier lancement, scanner QR,
télécommande photo.
