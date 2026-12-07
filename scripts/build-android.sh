#!/usr/bin/env bash
# Construit l'APK release signé et le copie dans dist/.
# Au premier lancement, crée une clé de signature locale (android/keystore/poignet.jks) : GARDEZ-LA,
# sans elle les mises à jour exigeront de désinstaller l'app (et de refaire le jumelage).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
KS="$ROOT/android/keystore"
mkdir -p "$KS" "$ROOT/dist"
if [ ! -f "$KS/release.properties" ]; then
  PASS="$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)"
  keytool -genkeypair -v -keystore "$KS/poignet.jks" -alias poignet -keyalg EC -groupname secp256r1 -sigalg SHA256withECDSA \
    -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=Poignet, O=Poignet, C=FR" >/dev/null 2>&1
  printf 'storeFile=keystore/poignet.jks\nstorePassword=%s\nkeyAlias=poignet\nkeyPassword=%s\n' "$PASS" "$PASS" > "$KS/release.properties"
  chmod 600 "$KS/release.properties" "$KS/poignet.jks"
  echo "Clé de signature créée dans $KS (à sauvegarder)."
fi
cd "$ROOT/android"
./gradlew -q :app:assembleRelease
VER="$(grep -m1 versionName app/build.gradle.kts | sed -E 's/.*"(.*)".*/\1/')"
cp app/build/outputs/apk/release/app-release.apk "$ROOT/dist/Poignet-$VER.apk"
(cd "$ROOT/dist" && sha256sum "Poignet-$VER.apk" > "Poignet-$VER.apk.sha256")
echo "APK : $ROOT/dist/Poignet-$VER.apk"
