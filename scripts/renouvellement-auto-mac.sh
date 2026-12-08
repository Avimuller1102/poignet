#!/usr/bin/env bash
# Renouvellement 100 % automatique de l'app montre (compte Apple gratuit = signature de 7 jours), sur un Mac
# qui reste allumé à la maison. Installe une tâche macOS (LaunchAgent) qui lance toutes les 6 heures
# « Installer Poignet sur la montre.command --auto » ; celui-ci ne recompile que si le dernier renouvellement
# réussi date de plus de 4 jours. En cas d'échec (iPhone éteint, autre Wi-Fi…), nouvel essai 6 h plus tard,
# et une notification macOS vous prévient.
#
# Prérequis (une fois) : avoir réussi une installation normale avec l'installeur ; dans Xcode › Window ›
# Devices and Simulators, cocher « Connect via network » pour l'iPhone ; iPhone et Mac sur le même Wi-Fi.
#   ./scripts/renouvellement-auto-mac.sh            -> active
#   ./scripts/renouvellement-auto-mac.sh --retirer  -> désactive
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LABEL="fr.poignet.renouvellement"
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
LOG="$HOME/Library/Logs/Poignet-renouvellement.log"
[ "$(uname)" = "Darwin" ] || { echo "À lancer sur le Mac qui installe l'app montre."; exit 1; }

launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
if [ "${1:-}" = "--retirer" ]; then
  rm -f "$PLIST"; echo "Renouvellement automatique désactivé."; exit 0
fi
[ -f "$ROOT/watch/Local.xcconfig" ] || { echo "Faites d'abord une installation normale (double-clic sur « Installer Poignet sur la montre.command »)."; exit 1; }

mkdir -p "$(dirname "$PLIST")" "$(dirname "$LOG")"
cat > "$PLIST" <<XML
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key>
  <array>
    <string>/bin/bash</string>
    <string>$ROOT/Installer Poignet sur la montre.command</string>
    <string>--auto</string>
  </array>
  <key>StartInterval</key><integer>21600</integer>
  <key>RunAtLoad</key><true/>
  <key>StandardOutPath</key><string>$LOG</string>
  <key>StandardErrorPath</key><string>$LOG</string>
</dict>
</plist>
XML
launchctl bootstrap "gui/$(id -u)" "$PLIST"
echo "Renouvellement automatique activé : vérification toutes les 6 h, renouvellement tous les 4 à 5 jours."
echo "Journal : $LOG   ·   Pour désactiver : $0 --retirer"
echo "Conseil : Réglages Système › Batterie (ou Économiseur d'énergie) › empêcher la mise en veille automatique."
