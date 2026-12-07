#!/usr/bin/env bash
# Test d'intégration croisé RÉEL : serveur Wi-Fi local Kotlin <-> client Swift (WatchLink + URLSession), en loopback.
# Ne remplace pas un test sur montre : il valide le protocole, la crypto et le long-polling, pas watchOS.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PORT="${PORT:-47399}"
REPORT="$ROOT/android/core/build/lan-demo.txt"
command -v swift >/dev/null || { echo "swift introuvable : test croisé ignoré"; exit 0; }

cd "$ROOT/android"
./gradlew -q :core:lanDemoServer -PlanPort="$PORT" -PlanReport="$REPORT" > "$ROOT/android/core/build/lan-demo.log" 2>&1 &
SERVER=$!
trap 'kill $SERVER 2>/dev/null || true' EXIT
for _ in $(seq 1 120); do grep -q "PRET" "$ROOT/android/core/build/lan-demo.log" 2>/dev/null && break; sleep 1; done
grep -q "PRET" "$ROOT/android/core/build/lan-demo.log" || { cat "$ROOT/android/core/build/lan-demo.log"; echo "serveur non démarré"; exit 1; }

cd "$ROOT/watch/PoignetCore"
POIGNET_LAN_PORT="$PORT" swift test --filter LiveLanTests 2>&1 | tail -5
wait $SERVER || true
echo "--- Messages reçus par le serveur Kotlin ---"
cat "$REPORT"
grep -q "^hello via LAN" "$REPORT" && grep -q "^callcmd via LAN" "$REPORT" && grep -q "^dismiss via LAN" "$REPORT"
echo "Interop Wi-Fi local Swift <-> Kotlin : OK"
