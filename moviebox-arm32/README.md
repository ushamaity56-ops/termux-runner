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

- MovieBox-TUI **v0.1.31**, built from the exact upstream source
  (mesamirh/MovieBox-Tui, tag v0.1.31) with zero code changes, compiled for
  armv7-linux-androideabi instead of arm64. (Upstream v0.1.31 added a Linux
  armv7 build, but its Termux installer is still arm64-only, so this custom
  32-bit Termux build is still needed.)
- `MovieBox_Android_arm32.tar.gz` SHA-256:
  `6083ea009586d939c5bca197fede78aca965d65bd5062cbb2717df9267cbd292`
- Previous build (fallback): MovieBox-TUI v0.1.30 tarball SHA-256 was
  `9c25f80dce4f7592ed9266bb0bd6913ecf932055d9799982095ba20df545f433`.
  If v0.1.31 misbehaves on your phone, the v0.1.30 build can be restored
  from git history (commit `a145c33` and earlier on this branch).

## Manual install (32-bit phone, inside Termux)

```bash
curl -fsSL https://raw.githubusercontent.com/ushamaity56-ops/termux-runner/improve-ui/moviebox-arm32/install-arm32.sh | bash
```
