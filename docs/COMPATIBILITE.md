# Compatibilité

## Apple Watch

L'app montre cible **watchOS 10 minimum**. Elle ne dépend pas du modèle cellulaire : les modèles **GPS seuls** sont pleinement concernés.

| Modèle | watchOS 10+ | Pris en charge | Remarque |
|---|---|---|---|
| Series 0, 1, 2, 3 | Non | **Non** | Bloquées à watchOS 4/6/8 |
| Series 4, Series 5, SE (1re gén.) | Oui (bloquées à watchOS 10) | Oui | Pas de mise à jour au-delà de watchOS 10 |
| Series 6, 7, 8, 9, 10 et suivantes | Oui | Oui | |
| SE (2e gén.) et suivantes | Oui | Oui | |
| Ultra, Ultra 2 et suivantes | Oui | Oui | |

> Statut : **compatibilité théorique** (SDK et API utilisés). Aucun modèle n'a été testé physiquement : voir `RAPPORT_TESTS.md`.

Différences selon le modèle : clavier QWERTY à l'écran (Series 7+ et Ultra) ; sur les autres, saisie par dictée, griffonnage ou émojis.

## Téléphone Android

| Élément | Exigence |
|---|---|
| Version | Android 10 (API 29) minimum ; cible Android 16 (API 36) |
| Testé en compilation | Oui (APK construit, lint) |
| Samsung Galaxy A16 / One UI | Conçu pour : exclusion de l'optimisation de batterie, application « jamais en veille », service de premier plan `connectedDevice`. **Non testé sur l'appareil.** |
| Bluetooth | BLE avec mode périphérique (annonce LE) ; à confirmer sur l’appareil par l’écran Diagnostic de l’app. |
| Root | Non requis |

## Matériel et comptes pour l'installation

| Besoin | Obligatoire ? | Pourquoi |
|---|---|---|
| iPhone | **Oui, une fois** | Une Apple Watch ne peut être activée et configurée que par un iPhone (ou le jumelage natif, écarté). Les mises à jour de watchOS, elles, se font depuis la montre (watchOS 6 et plus), en Wi-Fi, sans iPhone. |
| Mac + Xcode | **Oui, pour installer l'app montre** | Apple n'autorise pas d'autre méthode d'installation pour une app non publiée sur l'App Store |
| Compte Apple gratuit | Possible | App installée pour **7 jours** ; à réinstaller ensuite depuis le Mac. Pas de push : l'app ne reçoit rien quand elle est fermée. |
| Compte Apple Developer (99 $/an) | Recommandé | Installation valable 1 an, push APNs (notifications app fermée, écran éteint) |
