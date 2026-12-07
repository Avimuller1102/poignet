# Protocole Poignet v1

Implémenté deux fois, à l'identique : Kotlin (`android/core`) et Swift (`watch/PoignetCore`).
La conformité est vérifiée par des vecteurs de test croisés (`protocol/test-vectors.json` produit par Kotlin
et relu par Swift ; `protocol/swift-vectors.json` produit par Swift et relu par Kotlin) et par un échange réel sur socket.

## Jumelage

1. La montre génère 32 octets aléatoires (clé maîtresse) et les affiche :
   - QR code : `pgn1.<clé base64url>.<nom de la montre base64url>`
   - code manuel : 52 caractères Base32 + 4 caractères de contrôle (SHA-256), groupés par 4.
2. Le téléphone scanne. Les deux appareils dérivent par **HKDF-SHA256** (sel `poignet-v1`) :
   - `pgn/p2w` → clé AES-256 téléphone → montre ; `pgn/w2p` → clé montre → téléphone ;
   - `pgn/id` (8 octets) → identifiant de jumelage ; `pgn/sas` (4 octets) → **code de vérification à 6 chiffres** affiché des deux côtés.
3. La clé ne transite jamais par radio ni réseau : seul l'écran de la montre la montre à la caméra du téléphone.

## Enveloppe chiffrée

```
| 0x01 | sens (1 o) | seq (u64 gros-boutiste) | nonce (12 o) | texte chiffré | tag (16 o) |
  └──────────── données associées (AAD) : 10 premiers octets ────────────┘
```
- AES-256-GCM, une clé par sens (une enveloppe d'un sens ne s'ouvre pas dans l'autre).
- `seq` = millisecondes × 1000 + compteur : strictement croissant, survit aux redémarrages.
- Anti-rejeu : fenêtre de 48 h, 2048 séquences mémorisées.

## Transports

| Transport | Format |
|---|---|
| BLE GATT | Service `8a3f0001-5c1e-4b7d-9a2e-706f69676e74` ; TX `…0002` (indications, téléphone → montre) ; RX `…0003` (écriture, montre → téléphone). Fragments : `[drapeaux (bit0 suite, bit1 premier)] [id message] [données]`. |
| Wi-Fi local | `POST http://<ip téléphone>:47320/v1/x`, en-tête `X-Wait: <s>` (long-polling ≤ 25 s). Corps et réponse : suite de `[longueur u32 BE][enveloppe]`. Toute requête sans enveloppe authentique reçoit 401. |
| Push APNs | Charge `aps` générique (« Nouvelle notification ») + champ `e` = enveloppe base64url. `mutable-content: 1` ; l'extension de la montre déchiffre et remplace le texte. Limite 3000 caractères. |

## Messages (JSON, discriminant `t`)

Téléphone → montre : `welcome`, `notif`, `remove`, `sync`, `status`, `call`, `calllog`, `contacts`, `cal`, `alarm`,
`media`, `weather`, `findwatch`, `ring`, `cam`.

Montre → téléphone : `hello`, `ack`, `dismiss`, `read`, `action`, `findphone`, `mediacmd`, `callcmd`, `req`,
`health`, `camcmd`, `watchstat`, `ping`.

Les champs absents prennent leur valeur par défaut ; un type inconnu est ignoré (compatibilité ascendante).
`hello.v` porte la version du protocole.
