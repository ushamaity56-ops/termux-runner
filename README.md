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

## Important Install Order on Android
1. **Install Termux from F-Droid FIRST** (`https://f-droid.org/packages/com.termux/`).
2. **Install `app-debug.apk` SECOND** (so Android registers Termux's `com.termux.permission.RUN_COMMAND` permission).
3. In **Termux Link Runner**, tap **Termux Setup → Copy & Open Termux**, paste once in Termux, and press Enter:
   ```bash
   mkdir -p ~/.termux && grep -q 'allow-external-apps' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties; termux-reload-settings
   ```
4. Grant the `Run commands in Termux environment` permission prompt when asked.

## How to Build the `.apk`
1. Push [termux-link-runner-android](.) to a GitHub repo.
2. Open **Actions → Build Android APK → Run workflow**.
3. Download `termux-link-runner-debug-apk` (`app-debug.apk`), or build locally in Android Studio.
