#!/usr/bin/env bash
# Lance tous les tests logiciels exécutables sans matériel Apple.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
echo "== 1. Noyau Kotlin (JVM) : crypto, protocole, politiques, intégration sockets =="
(cd "$ROOT/android" && ./gradlew -q :core:test)
echo "== 2. Noyau Swift : interopérabilité avec les vecteurs Kotlin =="
if command -v swift >/dev/null; then
  cp "$ROOT/protocol/test-vectors.json" "$ROOT/watch/PoignetCore/Tests/PoignetCoreTests/test-vectors.json"
  (cd "$ROOT/watch/PoignetCore" && POIGNET_SWIFT_VECTORS="$ROOT/protocol/swift-vectors.json" swift test 2>&1 | grep -E "Executed .* tests" | tail -1)
  echo "== 3. Kotlin relit les messages produits par Swift =="
  (cd "$ROOT/android" && ./gradlew -q :core:test --tests 'fr.poignet.core.SwiftVectorsTest' --rerun)
  echo "== 4. Échange réel Swift <-> Kotlin sur socket =="
  "$ROOT/scripts/test-interop-lan.sh"
else
  echo "(swift absent : étapes 2-4 ignorées)"
fi
echo "== 5. Compilation de l'application Android + lint =="
(cd "$ROOT/android" && ./gradlew -q :app:assembleDebug :app:lintDebug)
echo "Tous les tests logiciels sont passés. Les tests sur Apple Watch réelle restent à faire (voir docs/RAPPORT_TESTS.md)."
