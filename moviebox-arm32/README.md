# WATCHIND — MovieBox-TUI 32-bit ARM build (permanent hosting)

WATCHIND (formerly Termux Link Runner) installs MovieBox-TUI on both 64-bit
and 32-bit ARM phones. The official MovieBox-TUI installer only ships an
arm64 Termux asset and rejects 32-bit phones (armv7l/armv8l, e.g. Redmi A3),
so this folder permanently hosts the 32-bit build the app downloads.

## Files

- `install-arm32.sh` — installer for 32-bit ARM Termux. The WATCHIND app
  runs: `curl -fsSL https://raw.githubusercontent.com/ushamaity56-ops/termux-runner/improve-ui/moviebox-arm32/install-arm32.sh | bash`
- `MovieBox_Android_arm32.tar.gz.00.b64part` … `.08.b64part` — the tarball,
  base64-encoded and split into 9 parts because the upload tooling cannot
  push binary or large files. The installer joins, decodes and verifies the
  checksum before installing.

## Build details

- MovieBox-TUI **v0.1.30**, built from the exact upstream source
  (mesamirh/MovieBox-Tui, tag v0.1.30) with zero code changes, compiled for
  armv7-linux-androideabi instead of arm64. Verified working on a real
  32-bit phone (Redmi A3 class, armv8l) on 2026-12-15.
- `MovieBox_Android_arm32.tar.gz` SHA-256:
  `9c25f80dce4f7592ed9266bb0bd6913ecf932055d9799982095ba20df545f433`

## ⚠️ v0.1.31 rolled back (2026-12-15)

A v0.1.31 arm32 build (tarball SHA-256
`6083ea009586d939c5bca197fede78aca965d65bd5062cbb2717df9267cbd292`) was
published here briefly, but it **crashes on Termux**: the UI loads, then the
process aborts with an `ndk-context` panic ("android context ... disabled
backtrace"). v0.1.31 pulled in a dependency that expects a real Android app
context (JavaVM/Activity), which Termux does not provide. This folder was
rolled back to the working v0.1.30 build the same evening. Do not re-publish
v0.1.31 until that dependency is patched out or made Termux-safe.

## Manual install (32-bit phone, inside Termux)

```bash
curl -fsSL https://raw.githubusercontent.com/ushamaity56-ops/termux-runner/improve-ui/moviebox-arm32/install-arm32.sh | bash
```
