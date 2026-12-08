# Termux Link Runner (Lightweight Android App)

A zero-dependency, low-RAM Android app (`minSdk 24`, `targetSdk 34`) that opens, cleans, and runs Termux links **instantly** inside real Android Termux.

## Features
- **Instant Auto-Run:** Share any link or command from Chrome/Telegram/WhatsApp to **Termux Link Runner** (or open `termux-run://...`) and it runs immediately in Termux (`Instant Run shared/opened links` toggle enabled by default).
- **1-Tap Paste & Run:** Copies from clipboard and immediately launches Termux with one tap.
- **Smart Link & Command Cleaner:**
  - GitHub `/blob/` links → `curl -fsSL <raw> | bash`
  - GitHub repo links → `pkg install -y git && git clone ...`
  - Raw `.sh` URLs → `curl -fsSL <url> | bash`
  - Fixes accidentally joined multi-line commands (e.g., separating `curl -fsSL ...` and `termux-setup-storage`).
- **Low-RAM Optimized:** Pure Android SDK views (no heavy libraries), 16 KB log cap, and lazy-loaded **Web Shell** (`WebView` only created when opened).

## Design
- **Dark-only UI:** the app is a terminal tool, so the interface is deliberately dark (`#0B0E14` background, `#3DDC84` accent) and Android is told never to auto-invert it (`android:forceDarkAllowed="false"`). There is no light theme.
- **Design tokens:** colours, spacing, corner radii and the type scale live in `app/src/main/res/values/{colors,dimens,styles}.xml`; drawables and layouts reference those tokens, never hardcoded hex.
- **Touch targets:** all native controls are at least 48dp; web-shell buttons at least 44px.
- **Launcher icon:** adaptive icon (green `>` prompt glyph on the terminal dark background) with legacy vector icons for older devices.

## MovieBox-Tui on every phone (64-bit and 32-bit)

Tapping **▶ Run MovieBox-Tui** runs a self-healing install in Termux:

1. **Already installed?** It just launches `moviebox-tui`.
2. **Broken curl?** A newer curl with an old openssl fails with
   `cannot locate symbol SSL_set_quic_tls_early_data_enabled` and the
   installer never downloads. The command checks `curl --version` first and,
   if it fails, repairs packages automatically (`pkg upgrade -y`, falling
   back to `dpkg --configure -a` + `apt update && apt upgrade -y`). If the
   mirror itself is bad, run `termux-change-repo` in Termux and pick the
   official origin repo, then upgrade again.
3. **Right installer for the phone's chip** (`uname -m`): 64-bit ARM
   (`aarch64`/`arm64`) uses the official MovieBox-TUI installer; 32-bit ARM
   (`armv7l`/`armv7`/`arm`) uses our own 32-bit build of v0.1.30 — same
   upstream source, zero code changes, only compiled for armv7
   (`armv7-linux-androideabi`). Other chips get a clear error instead of a
   confusing download failure.
4. `termux-setup-storage`, then launches the app.

**32-bit build hosting:** the arm32 tarball
(`MovieBox_Android_arm32.tar.gz`, SHA-256
`9c25f80dce4f7592ed9266bb0bd6913ecf932055d9799982095ba20df545f433`) and its
installer are hosted on a temporary file link that **expires 2026-12-10**:
`https://muse.ai/files/1540263229176211/1693450032166005/y4b1gcx0fhy2uqo0rj665f6a/MovieBox_Android_arm32.tar.gz`
— if the 32-bit install stops working after that date, re-upload the
tarball + `install-arm32.sh` and update `MOVIEBOX_ARM32_INSTALLER_URL` in
`MainActivity.java`. A permanent home (e.g. a GitHub release) still needs
someone with web access to upload the tarball, since the GitHub App used
here cannot create releases or forks.

## Important Install Order on Android
1. **Install Termux from F-Droid FIRST** (`https://f-droid.org/packages/com.termux/`).
2. **Install `app-debug.apk` SECOND** (so Android registers Termux's `com.termux.permission.RUN_COMMAND` permission).
3. In **Termux Link Runner**, tap **Termux Setup → Copy & Open Termux**, paste once in Termux, and press Enter:
   ```bash
   mkdir -p ~/.termux && grep -q 'allow-external-apps' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties; termux-reload-settings
   ```
   Without this, Termux refuses outside commands with **Error 2**
   (`RunCommandService requires allow-external-apps property to be set to true`).
4. Grant the `Run commands in Termux environment` permission prompt when asked.
5. **Android 11:** if tapping Run does nothing (the command runs silently in
   the background), also turn ON **Display over other apps** for Termux in
   Android Settings → Apps → Termux.

### Xiaomi / MIUI / HyperOS phones (e.g. Redmi A3)

Some Xiaomi phones appear to have NO "Display over other apps" permission —
it lives under a different name: **Settings → Apps → Manage apps → Termux →
Other permissions → "Display pop-up windows while running in the
background"** (also under Settings → Privacy protection → Special
permissions → Display over other apps). MIUI has a second gate: even with
the system permission granted, background pop-ups stay blocked without that
MIUI toggle. The app detects Xiaomi phones and shows this wording in its
guided setup automatically.

Also keep Termux alive on Xiaomi: set its **Battery saver to "No
restrictions"** (Settings → Apps → Termux → Battery saver) and **lock
Termux in the Recents screen** so the system does not kill it.

**Fallback that always works, on any phone:** open Termux first so it is in
the foreground, then tap Run in Termux Link Runner (or run the commands
directly inside Termux) — no overlay permission needed at all.

## How to Build the `.apk`
1. Push `termux-runner` to a GitHub repo.
2. Open **Actions → Build Android APK → Run workflow**.
3. Download `termux-link-runner-debug-apk` (`app-debug.apk`), or build locally in Android Studio.
