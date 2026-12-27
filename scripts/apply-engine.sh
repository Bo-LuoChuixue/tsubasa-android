#!/usr/bin/env bash
# Applies the Android port onto a tsubasa source tree checked out at v312.25.
#   usage: scripts/apply-engine.sh [path/to/tsubasa-src]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${1:-${TSUBASA_SRC:-$ROOT/../tsubasa-src}}"

if [ ! -f "$SRC/go.mod" ] || ! grep -q "module github.com/AFK-in-RL/tsubasa" "$SRC/go.mod"; then
    echo "error: $SRC is not a tsubasa checkout" >&2
    exit 1
fi

mkdir -p "$SRC/mobile"
# tun.FromFD: wrap a VpnService-provided descriptor in the regular Device.
cp "$ROOT/engine/tun_fd_linux.go" "$SRC/tun/tun_fd_linux.go"
cp "$ROOT/engine/tun_fd_other.go" "$SRC/tun/tun_fd_other.go"
# mobile/engine.go: gomobile-facing engine (Start/Stop/Status/Logs/...).
cp "$ROOT/engine/engine.go" "$SRC/mobile/engine.go"

echo "engine patches applied to $SRC"
