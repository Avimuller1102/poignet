#!/usr/bin/env bash
# Fabrique dist/Poignet-<version>.ipa pour WatchBridge (installation depuis un PC, sans Mac chez vous).
# À lancer sur macOS avec Xcode 15+ (le workflow GitHub « build » le fait gratuitement sur un Mac de GitHub).
# Le paquet n'est PAS signé : WatchBridge le signe avec votre identifiant Apple au moment d'installer.
#   ./scripts/build-ipa.sh [version]
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${1:-dev}"
cd "$ROOT/watch"
[ "$(uname)" = "Darwin" ] || { echo "Xcode n'existe que sur macOS : lancez ce script sur un Mac ou laissez GitHub Actions le faire."; exit 1; }
XCODEGEN="$(command -v xcodegen || true)"
if [ -z "$XCODEGEN" ]; then
  mkdir -p .outils
  [ -x .outils/xcodegen/bin/xcodegen ] || { curl -fsSL -o .outils/xcodegen.zip https://github.com/yonaskolb/XcodeGen/releases/latest/download/xcodegen.zip && unzip -q -o .outils/xcodegen.zip -d .outils; }
  XCODEGEN="$PWD/.outils/xcodegen/bin/xcodegen"
fi
"$XCODEGEN" generate --spec project-ipa.yml --quiet
DD="$ROOT/watch/build/ipa"
rm -rf "$DD"
common=(-project Poignet.xcodeproj -configuration Release -derivedDataPath "$DD" CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY=)
[ "$VERSION" = "dev" ] || common+=(MARKETING_VERSION="${VERSION#v}")
xcodebuild -quiet "${common[@]}" -scheme Poignet -destination 'generic/platform=watchOS' build
xcodebuild -quiet "${common[@]}" -scheme PoignetHost -destination 'generic/platform=iOS' build
HOST="$DD/Build/Products/Release-iphoneos/Poignet.app"
WATCH="$DD/Build/Products/Release-watchos/Poignet.app"
[ -d "$HOST" ] && [ -d "$WATCH" ] || { echo "Produits introuvables ($HOST, $WATCH)"; exit 1; }
STAGE="$(mktemp -d)"
mkdir -p "$STAGE/Payload"
cp -R "$HOST" "$STAGE/Payload/Poignet.app"
mkdir -p "$STAGE/Payload/Poignet.app/Watch"
cp -R "$WATCH" "$STAGE/Payload/Poignet.app/Watch/Poignet.app"
# Contrôles : ce que WatchBridge vérifie avant d'installer.
plist() { /usr/libexec/PlistBuddy -c "Print :$2" "$1/Info.plist"; }
H_ID="$(plist "$STAGE/Payload/Poignet.app" CFBundleIdentifier)"
W_ID="$(plist "$STAGE/Payload/Poignet.app/Watch/Poignet.app" CFBundleIdentifier)"
W_COMP="$(plist "$STAGE/Payload/Poignet.app/Watch/Poignet.app" WKCompanionAppBundleIdentifier)"
[[ "$W_ID" == "$H_ID".* ]] || { echo "Identifiant montre ($W_ID) non préfixé par $H_ID"; exit 1; }
[ "$W_COMP" = "$H_ID" ] || { echo "WKCompanionAppBundleIdentifier ($W_COMP) ≠ $H_ID"; exit 1; }
if /usr/libexec/PlistBuddy -c "Print :WKWatchOnly" "$STAGE/Payload/Poignet.app/Watch/Poignet.app/Info.plist" >/dev/null 2>&1; then
  echo "WKWatchOnly ne doit pas figurer dans l'app montre d'un paquet avec app iPhone"; exit 1
fi
mkdir -p "$ROOT/dist"
OUT="$ROOT/dist/Poignet-${VERSION#v}.ipa"
rm -f "$OUT"
(cd "$STAGE" && /usr/bin/zip -qry "$OUT" Payload)
rm -rf "$STAGE"
echo "IPA prêt : $OUT ($(du -h "$OUT" | cut -f1)) — hôte $H_ID, montre $W_ID"
