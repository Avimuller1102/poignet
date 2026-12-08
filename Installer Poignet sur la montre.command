#!/bin/bash
# ─────────────────────────────────────────────────────────────────────────────
#  Installe l'app Poignet sur votre Apple Watch — à lancer sur un Mac (double-clic).
#  Il faut : Xcode (App Store), votre identifiant Apple ajouté dans Xcode, et l'iPhone
#  AUQUEL LA MONTRE EST JUMELÉE branché au Mac en USB, montre au poignet, déverrouillée.
#  Relancez simplement ce fichier pour mettre à jour ou réinstaller (compte gratuit : tous les 7 jours).
#  Option : --verifier  -> compile pour le simulateur sans signature (contrôle, aucune montre requise).
#  Option : --auto      -> renouvellement sans aucune question (lancé par scripts/renouvellement-auto-mac.sh) :
#                          ne fait rien si le dernier renouvellement réussi a moins de 4 jours.
# ─────────────────────────────────────────────────────────────────────────────
set -uo pipefail
cd "$(dirname "$0")/watch" || exit 1
WATCH_DIR="$(pwd)"
TOOLS="$WATCH_DIR/.outils"
MODE="${1:-}"
AUTO=0; [ "$MODE" = "--auto" ] && AUTO=1
STAMP="$TOOLS/dernier-renouvellement"
notifier() { [ "$AUTO" = 1 ] && osascript -e "display notification \"$1\" with title \"Poignet\"" >/dev/null 2>&1; true; }

bleu() { printf "\n\033[1;34m▶ %s\033[0m\n" "$*"; }
ok()   { printf "\033[1;32m✔ %s\033[0m\n" "$*"; }
info() { printf "  %s\n" "$*"; }
stop() {
  printf "\n\033[1;31m✖ %s\033[0m\n" "$*"
  notifier "Renouvellement de l'app montre impossible : $*"
  [ "$MODE" = "--verifier" ] || [ "$AUTO" = 1 ] || read -r -p "Appuyez sur Entrée pour fermer…" _
  exit 1
}
attendre() {
  [ "$MODE" = "--verifier" ] && return
  [ "$AUTO" = 1 ] && stop "Intervention nécessaire : lancez l'installeur à la main une fois."
  read -r -p "  Puis appuyez sur Entrée pour continuer…" _
}

[ "$(uname)" = "Darwin" ] || stop "Ce programme doit être lancé sur un Mac."
if [ "$AUTO" = 1 ]; then
  echo "── $(date) : renouvellement automatique"
  if [ -f "$STAMP" ] && [ -z "$(find "$STAMP" -mtime +3 2>/dev/null)" ]; then echo "Dernier renouvellement récent : rien à faire."; exit 0; fi
fi

# 1. Xcode ────────────────────────────────────────────────────────────────────
bleu "1/6 Vérification de Xcode"
if ! xcodebuild -version >/dev/null 2>&1; then
  info "Xcode n'est pas installé (gratuit, environ 10 Go). L'App Store va s'ouvrir sur Xcode :"
  info "installez-le, ouvrez-le une fois, puis relancez ce programme."
  open "macappstore://apps.apple.com/app/xcode/id497799835" 2>/dev/null
  stop "Xcode requis."
fi
ok "$(xcodebuild -version | head -1)"
if ! xcodebuild -checkFirstLaunchStatus >/dev/null 2>&1; then
  [ "$AUTO" = 1 ] && stop "Xcode doit finir son installation : ouvrez-le une fois."
  info "Finalisation de l'installation de Xcode (mot de passe administrateur du Mac demandé)…"
  sudo xcodebuild -license accept && sudo xcodebuild -runFirstLaunch || stop "Ouvrez Xcode une fois, acceptez la licence, puis relancez."
fi
if ! xcrun --sdk watchos --show-sdk-path >/dev/null 2>&1; then
  info "Téléchargement des composants watchOS de Xcode (plusieurs Go, patience)…"
  xcodebuild -downloadPlatform watchOS || stop "Téléchargement impossible : Xcode › Réglages › Composants › watchOS."
fi
ok "Composants watchOS présents"

# 2. XcodeGen (outil qui génère le projet Xcode) ──────────────────────────────
bleu "2/6 Outil de génération du projet"
XCODEGEN="$(command -v xcodegen || true)"
if [ -z "$XCODEGEN" ]; then
  XCODEGEN="$TOOLS/xcodegen/bin/xcodegen"
  if [ ! -x "$XCODEGEN" ]; then
    info "Téléchargement de XcodeGen (logiciel libre, ~10 Mo)…"
    mkdir -p "$TOOLS" && rm -rf "$TOOLS/xcodegen" "$TOOLS/xcodegen.zip"
    curl -fsSL -o "$TOOLS/xcodegen.zip" "https://github.com/yonaskolb/XcodeGen/releases/latest/download/xcodegen.zip" \
      && unzip -q "$TOOLS/xcodegen.zip" -d "$TOOLS" || stop "Téléchargement de XcodeGen impossible (connexion Internet ?)."
    xattr -dr com.apple.quarantine "$TOOLS/xcodegen" 2>/dev/null
  fi
fi
"$XCODEGEN" --version >/dev/null 2>&1 || stop "XcodeGen ne démarre pas."
ok "XcodeGen prêt"

# Mode contrôle : compilation simulateur sans compte ni montre ────────────────
if [ "$MODE" = "--verifier" ]; then
  bleu "Contrôle : compilation pour le simulateur (variantes payante et gratuite)"
  [ -f Local.xcconfig ] || cp Local.xcconfig.example Local.xcconfig
  for spec in project.yml project-free.yml; do
    "$XCODEGEN" generate --spec "$spec" --quiet || stop "Génération ($spec) impossible."
    xcodebuild -quiet -project Poignet.xcodeproj -scheme Poignet -destination 'generic/platform=watchOS Simulator' \
      CODE_SIGNING_ALLOWED=NO build || stop "Compilation ($spec) en échec."
    ok "$spec compile"
  done
  exit 0
fi

# 3. Compte Apple ─────────────────────────────────────────────────────────────
bleu "3/6 Votre compte Apple dans Xcode"
read_teams() {
  defaults export com.apple.dt.Xcode - 2>/dev/null | plutil -convert json -o - - 2>/dev/null | xcrun python3 -c '
import json, sys
try: d = json.load(sys.stdin)
except Exception: sys.exit(0)
seen = set()
for account, teams in (d.get("IDEProvisioningTeams") or {}).items():
    for t in teams or []:
        tid = t.get("teamID")
        if not tid or tid in seen: continue
        seen.add(tid)
        free = 1 if (t.get("isFreeProvisioningTeam") or "Personal Team" in (t.get("teamName") or "")) else 0
        name = t.get("teamName") or ""
        print(tid + "\t" + str(free) + "\t" + name)
' 2>/dev/null
}
TEAMS="$(read_teams)"
while [ -z "$TEAMS" ]; do
  info "Aucun compte Apple trouvé dans Xcode. Xcode va s'ouvrir :"
  info "  Xcode › Réglages… (⌘,) › Comptes › « + » › Apple ID › connectez-vous avec VOTRE identifiant Apple."
  [ "$AUTO" = 1 ] || open -a Xcode
  attendre
  TEAMS="$(read_teams)"
done
COUNT="$(printf "%s\n" "$TEAMS" | wc -l | tr -d ' ')"
CHOICE=1
SAVED_TEAM="$(sed -n 's/^DEVELOPMENT_TEAM *= *//p' Local.xcconfig 2>/dev/null | tail -1)"
if [ "$AUTO" = 1 ] && [ -n "$SAVED_TEAM" ]; then
  CHOICE="$(printf "%s\n" "$TEAMS" | awk -F'\t' -v t="$SAVED_TEAM" '$1==t { print NR; exit }')"
  [ -n "$CHOICE" ] || stop "L'équipe $SAVED_TEAM n'est plus dans Xcode › Réglages › Comptes."
elif [ "$COUNT" -gt 1 ]; then
  [ "$AUTO" = 1 ] && stop "Plusieurs équipes Apple : lancez l'installeur à la main une fois pour choisir."
  info "Plusieurs équipes trouvées :"
  printf "%s\n" "$TEAMS" | awk -F'\t' '{ printf "    %d) %s %s\n", NR, $3, ($2=="1" ? "(gratuit)" : "(payant)") }'
  read -r -p "  Numéro de l'équipe à utiliser [1] : " CHOICE; CHOICE="${CHOICE:-1}"
fi
LINE="$(printf "%s\n" "$TEAMS" | sed -n "${CHOICE}p")"
TEAM_ID="$(printf "%s" "$LINE" | cut -f1)"; FREE="$(printf "%s" "$LINE" | cut -f2)"
[ -n "$TEAM_ID" ] || stop "Choix invalide."
if [ "$FREE" = "1" ]; then
  ok "Compte gratuit ($TEAM_ID) : app valable 7 jours, fonctionne app ouverte (pas de push)."
  SPEC="project-free.yml"
else
  ok "Compte développeur payant ($TEAM_ID) : app valable 1 an, notifications app fermée possibles."
  SPEC="project.yml"
fi

# Identifiant unique de l'app, conservé d'une installation à l'autre
BUNDLE_ID="$(sed -n 's/^BUNDLE_ID *= *//p' Local.xcconfig 2>/dev/null | tail -1)"
if [ -z "$BUNDLE_ID" ] || [ "$BUNDLE_ID" = "com.votrenom.poignet" ]; then
  BUNDLE_ID="com.poignet.w$(LC_ALL=C tr -dc 'a-z0-9' </dev/urandom | head -c 8)"
fi
printf "// Généré par l'installeur. Ne pas partager.\nDEVELOPMENT_TEAM = %s\nBUNDLE_ID = %s\n" "$TEAM_ID" "$BUNDLE_ID" > Local.xcconfig
ok "Identifiant de l'app : $BUNDLE_ID"

# 4. Montre ───────────────────────────────────────────────────────────────────
bleu "4/6 Recherche de la montre"
find_watch() {
  local f; f="$(mktemp)"
  xcrun devicectl list devices --json-output "$f" >/dev/null 2>&1
  xcrun python3 - "$f" <<'PY' 2>/dev/null
import json, sys
try: d = json.load(open(sys.argv[1]))
except Exception: sys.exit(0)
for dev in d.get("result", {}).get("devices", []):
    hp = dev.get("hardwareProperties", {}); dp = dev.get("deviceProperties", {})
    if "watch" in (hp.get("platform", "") + hp.get("deviceType", "")).lower():
        print(dev.get("identifier", "") + "\t" + hp.get("udid", "") + "\t" + dp.get("name", "Apple Watch"))
        break
PY
  rm -f "$f"
}
WATCH="$(find_watch)"
while [ -z "$WATCH" ]; do
  info "Montre introuvable. Vérifiez :"
  info "  1. L'iPhone AUQUEL LA MONTRE EST JUMELÉE est branché au Mac en USB, déverrouillé,"
  info "     et vous avez répondu « Se fier » sur l'iPhone."
  info "  2. Mode développeur activé : iPhone › Réglages › Confidentialité et sécurité › Mode développeur,"
  info "     puis sur la montre : Réglages › Confidentialité et sécurité › Mode développeur (redémarrage)."
  info "  3. Montre au poignet, déverrouillée, sur son chargeur si possible."
  info "  4. La première fois : Xcode › Window › Devices and Simulators doit afficher la montre (peut prendre"
  info "     quelques minutes : « Preparing Apple Watch »)."
  [ "$AUTO" = 1 ] || open -a Xcode
  attendre
  WATCH="$(find_watch)"
done
DEVICE_ID="$(printf "%s" "$WATCH" | cut -f1)"; UDID="$(printf "%s" "$WATCH" | cut -f2)"; NAME="$(printf "%s" "$WATCH" | cut -f3)"
ok "Montre trouvée : $NAME"

# 5. Compilation signée ───────────────────────────────────────────────────────
bleu "5/6 Compilation (quelques minutes la première fois)"
"$XCODEGEN" generate --spec "$SPEC" --quiet || stop "Génération du projet impossible."
DEST="id=$UDID"; [ -n "$UDID" ] || DEST="generic/platform=watchOS"
build_signed() {
  xcodebuild -quiet -project Poignet.xcodeproj -scheme Poignet -configuration Release -destination "$DEST" \
    -derivedDataPath "$WATCH_DIR/build" -allowProvisioningUpdates "$@" build
}
BUILT=0
if build_signed; then BUILT=1
elif [ "$FREE" = "1" ]; then
  # Rare : équipe gratuite à qui Apple refuse l'autorisation Santé. On recompile sans aucune autorisation :
  # tout fonctionne, sauf le mode « Toujours actif » (le relais iPhone reste la solution app fermée).
  info "Signature avec l'autorisation Santé refusée : nouvel essai sans (mode « Toujours actif » indisponible)."
  build_signed CODE_SIGN_ENTITLEMENTS= && BUILT=1
fi
if [ "$BUILT" != "1" ]; then
  info "Échec de la compilation signée. Causes fréquentes :"
  info "  • compte Apple non connecté dans Xcode › Réglages › Comptes ;"
  info "  • compte gratuit : limite de 3 apps installées par vous (supprimez-en une sur la montre) ;"
  info "  • montre pas encore « préparée » par Xcode (voir étape 4)."
  stop "Compilation impossible."
fi
APP="$(ls -d "$WATCH_DIR"/build/Build/Products/Release-watchos/Poignet.app 2>/dev/null | head -1)"
[ -n "$APP" ] || stop "App compilée introuvable."
ok "Compilation réussie"

# 6. Installation ─────────────────────────────────────────────────────────────
bleu "6/6 Installation sur la montre (gardez-la près de l'iPhone)"
if ! xcrun devicectl device install app --device "$DEVICE_ID" "$APP"; then
  info "L'installation automatique a échoué. Solution manuelle : Xcode va s'ouvrir sur le projet ;"
  info "choisissez « Poignet » et votre montre en haut de la fenêtre, puis ▶ (Product › Run)."
  [ "$AUTO" = 1 ] || open Poignet.xcodeproj
  stop "Installation à terminer dans Xcode."
fi
ok "Poignet est installé sur $NAME !"
mkdir -p "$TOOLS" && touch "$STAMP"
if [ "$AUTO" = 1 ]; then notifier "App montre renouvelée pour 7 jours."; exit 0; fi
cat <<TXT

  Ensuite, sur la montre :
   • Ouvrez Poignet. Si « développeur non approuvé » s'affiche : Réglages › Général ›
     VPN et gestion de l'appareil › faites confiance à votre identifiant Apple.
   • Touchez « Commencer » : un QR code s'affiche.
  Sur le téléphone Android : ouvrez Poignet et scannez ce QR code.
TXT
if [ "$FREE" = "1" ]; then
  printf "\n  Compte gratuit : l'app expire dans 7 jours (la montre vous prévient la veille)."
  printf "\n  Pour ne plus y penser : ./scripts/renouvellement-auto-mac.sh installe un renouvellement automatique"
  printf "\n  tous les 5 jours sur ce Mac (Mac allumé, iPhone sur le même Wi-Fi).\n"
fi
echo
read -r -p "Terminé. Appuyez sur Entrée pour fermer…" _
