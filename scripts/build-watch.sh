#!/usr/bin/env bash
# À exécuter sur un Mac avec Xcode 15+ (watchOS 10 SDK) et XcodeGen (brew install xcodegen).
# Génère Poignet.xcodeproj, compile, et installe sur la montre si un appareil est indiqué.
#   ./scripts/build-watch.sh                 -> compilation pour le simulateur
#   ./scripts/build-watch.sh device          -> compilation pour une vraie montre (signature requise)
#   FREE=1 ./scripts/build-watch.sh device   -> variante compte Apple gratuit (sans push, signature 7 jours)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/watch"
[ "$(uname)" = "Darwin" ] || { echo "Xcode n'existe que sur macOS : impossible de compiler l'app montre ici."; exit 1; }
command -v xcodegen >/dev/null || { echo "Installez XcodeGen : brew install xcodegen"; exit 1; }
[ -f Local.xcconfig ] || { cp Local.xcconfig.example Local.xcconfig; echo "Local.xcconfig créé : renseignez DEVELOPMENT_TEAM puis relancez."; exit 1; }
if [ "${FREE:-0}" = "1" ]; then xcodegen generate --spec project-free.yml; else xcodegen generate; fi
if [ "${1:-}" = "device" ]; then
  xcodebuild -project Poignet.xcodeproj -scheme Poignet -configuration Release -destination 'generic/platform=watchOS' -allowProvisioningUpdates build
  echo "Ensuite : Xcode > Window > Devices and Simulators, choisir la montre, puis Product > Run sur la cible Poignet."
else
  xcodebuild -project Poignet.xcodeproj -scheme Poignet -configuration Debug -destination 'generic/platform=watchOS Simulator' build
fi
