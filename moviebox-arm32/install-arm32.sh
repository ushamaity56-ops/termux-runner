#!/usr/bin/env bash
# MovieBox-TUI installer for 32-bit ARM Termux (armv7 / armv7l).
#
# Unofficial community build of MovieBox-TUI v0.1.31, built from the exact
# same upstream source (mesamirh/MovieBox-Tui, tag v0.1.31) with zero code
# changes — only compiled for armv7-linux-androideabi instead of arm64.
# The official installer only ships an arm64 Termux asset and rejects
# 32-bit phones; this installer exists for those phones.
#
# Usage (on a 32-bit phone, inside Termux):
#   curl -fsSL <URL-of-this-script> | bash
#
# The tarball URL can be overridden:
#   MOVIEBOX_TARBALL_URL="https://example.com/MovieBox_Android_arm32.tar.gz" \
#       curl -fsSL <URL-of-this-script> | bash
#
# The tarball is hosted permanently in the WATCHIND repo
# (ushamaity56-ops/termux-runner, moviebox-arm32/ on the improve-ui branch),
# stored base64-encoded in 9 parts because the upload tooling cannot push
# binaries or large files. This installer downloads the parts, joins and
# decodes them, and verifies the
# SHA-256 below before installing. No expiry.
# If you override MOVIEBOX_TARBALL_URL, point it at a direct .tar.gz link
# (no base64); the SHA-256 below must still match.
set -euo pipefail

APP_NAME="MovieBox-Tui"
BIN_NAME="moviebox-tui"
VERSION="v0.1.31"
EXPECTED_SHA256="6083ea009586d939c5bca197fede78aca965d65bd5062cbb2717df9267cbd292"
PARTS_BASE_URL="https://raw.githubusercontent.com/ushamaity56-ops/termux-runner/improve-ui/moviebox-arm32"
PART_COUNT=9
TARBALL_URL="${MOVIEBOX_TARBALL_URL:-}"
FILE="MovieBox_Android_arm32.tar.gz"

log()  { printf "  %s %s\n" "→" "$1"; }
ok()   { printf "  %s %s\n" "✔" "$1"; }
fail() { printf "  %s %s\n" "✖" "$1" >&2; exit 1; }

command -v curl >/dev/null 2>&1 || fail "curl is required but not installed. Run: pkg install -y curl"
command -v tar >/dev/null 2>&1 || fail "tar is required but not installed. Run: pkg install -y tar"

ARCH="$(uname -m)"
IS_TERMUX=0
if [ -n "${PREFIX:-}" ] && [[ "$PREFIX" == *com.termux* ]]; then
    IS_TERMUX=1
fi

if [ "$IS_TERMUX" -eq 1 ]; then
    case "$ARCH" in
        # armv8l = 64-bit ARM chip running a 32-bit Android userspace
        # (e.g. Redmi A3) - the 32-bit armv7 binary is the right one.
        armv7l|armv7|arm|armv8l) log "Detected Android Termux (arm32, $ARCH)" ;;
        aarch64|arm64)
            fail "This is a 64-bit phone ($ARCH). Use the official installer instead: curl -fsSL https://raw.githubusercontent.com/mesamirh/MovieBox-Tui/main/install.sh | bash"
            ;;
        *) fail "Unsupported Termux architecture ($ARCH). Only 32-bit ARM (armv7) is supported by this installer." ;;
    esac
    INSTALL_DIR="$PREFIX/bin"
else
    log "Not running under Termux (arch $ARCH) — installing to ~/.local/bin"
    INSTALL_DIR="$HOME/.local/bin"
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

log "[1/3] Downloading $FILE ..."
if [ -n "$TARBALL_URL" ]; then
    curl -fsSL "$TARBALL_URL" -o "$TMP_DIR/$FILE" \
        || fail "Download failed from MOVIEBOX_TARBALL_URL. Check the link and try again."
else
    : > "$TMP_DIR/$FILE.b64"
    i=0
    while [ "$i" -lt "$PART_COUNT" ]; do
        part=$(printf "%02d" "$i")
        curl -fsSL "$PARTS_BASE_URL/$FILE.$part.b64part" >> "$TMP_DIR/$FILE.b64" \
            || fail "Download failed (part $part). Check your internet connection and try again."
        i=$((i + 1))
    done
    if command -v base64 >/dev/null 2>&1; then
        base64 -d "$TMP_DIR/$FILE.b64" > "$TMP_DIR/$FILE" \
            || fail "Could not decode the downloaded file. Try again."
    elif command -v openssl >/dev/null 2>&1; then
        openssl base64 -d -in "$TMP_DIR/$FILE.b64" -out "$TMP_DIR/$FILE" \
            || fail "Could not decode the downloaded file. Try again."
    else
        fail "No base64 or openssl found to decode the download. Run: pkg install -y coreutils"
    fi
fi
ok "[1/3] Downloaded"

log "[2/3] Verifying SHA-256 checksum ..."
ACTUAL_SHA=""
if command -v sha256sum >/dev/null 2>&1; then
    ACTUAL_SHA=$(sha256sum "$TMP_DIR/$FILE" | awk '{print $1}')
elif command -v openssl >/dev/null 2>&1; then
    ACTUAL_SHA=$(openssl dgst -sha256 "$TMP_DIR/$FILE" | awk '{print $NF}')
else
    fail "No sha256sum or openssl found to verify the download."
fi
[ "$ACTUAL_SHA" = "$EXPECTED_SHA256" ] \
    || fail "Checksum mismatch! Expected $EXPECTED_SHA256 but got $ACTUAL_SHA. The download may be corrupt — delete it and try again."
ok "[2/3] Checksum verified"

log "[3/3] Installing to $INSTALL_DIR ..."
mkdir -p "$INSTALL_DIR"
tar -xzf "$TMP_DIR/$FILE" -C "$TMP_DIR"
[ -f "$TMP_DIR/$BIN_NAME" ] || fail "The downloaded archive did not contain $BIN_NAME."
cp "$TMP_DIR/$BIN_NAME" "$INSTALL_DIR/$BIN_NAME"
chmod 755 "$INSTALL_DIR/$BIN_NAME"
ok "[3/3] Installed to $INSTALL_DIR/$BIN_NAME"

if "$INSTALL_DIR/$BIN_NAME" --version >/dev/null 2>&1; then
    ok "$APP_NAME $VERSION is ready. Run it with: $BIN_NAME"
else
    printf "\n  ⚠ Installed, but the --version smoke test failed on this device.\n" >&2
    printf "    If you are on a 32-bit phone, try running '%s' directly — if it still fails,\n" "$BIN_NAME" >&2
    printf "    your phone may not be 32-bit ARM after all. Check with: uname -m\n" >&2
    exit 1
fi
