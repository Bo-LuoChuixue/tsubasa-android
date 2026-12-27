#!/usr/bin/env bash
# Builds app/libs/tsubasa.aar from the Go engine with gomobile.
#
# Needs: Go 1.27.5+, Android SDK + NDK (ANDROID_HOME / ANDROID_NDK_HOME), and
#   go install golang.org/x/mobile/cmd/gomobile@latest
#   go install golang.org/x/mobile/cmd/gobind@latest
#   gomobile init
#
#   usage: scripts/build-engine.sh [path/to/tsubasa-src]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${1:-${TSUBASA_SRC:-$ROOT/../tsubasa-src}}"
VERSION="${TSUBASA_VERSION:-312.25}"
OUT="$ROOT/app/libs/tsubasa.aar"
ABIS="${TSUBASA_ABIS:-android/arm64,android/arm}"

bash "$ROOT/scripts/apply-engine.sh" "$SRC"

mkdir -p "$ROOT/app/libs"
cd "$SRC"
export PATH="$(go env GOPATH)/bin:$PATH"

# Recent gomobile refuses to run unless x/mobile is in the module's dependency graph.
if ! grep -q "golang.org/x/mobile" "$SRC/go.mod"; then
    (cd "$SRC" && go get golang.org/x/mobile@latest)
fi

if ! command -v gomobile >/dev/null 2>&1; then
    echo "installing gomobile..."
    go install golang.org/x/mobile/cmd/gomobile@latest
    go install golang.org/x/mobile/cmd/gobind@latest
    gomobile init
fi

# -javapkg puts the generated bindings in com.tsubasa.engine (class Engine,
# interface Protector).
gomobile bind \
    -target "$ABIS" \
    -androidapi 26 \
    -javapkg com.tsubasa \
    -ldflags "-X github.com/AFK-in-RL/tsubasa/version.Version=$VERSION" \
    -o "$OUT" \
    ./mobile

echo "built $OUT (tsubasa $VERSION)"
