# Activity Share — One-Tap Remote Phone Screen & Control

An easy-to-use native Android app (Kotlin + Jetpack Compose) for viewing and controlling your other Android phone over the same Wi-Fi network or mobile hotspot.

## Features
- **One-Tap Connect (after 1st-time pairing):** Auto-discovers your other phone on the same Wi-Fi/hotspot using Android NSD (`_activityshare._tcp.`). After entering the 6-digit PIN once, future connections are **1 tap** (skipping the PIN).
- **Zero-Click Auto-Connect:** Toggle **Zero-Click Auto-Connect** in settings to automatically open your paired phone's screen as soon as you launch the app.
- **Live Screen Sharing (`MediaProjection`):** Streams the host phone's screen smoothly with **Smooth / Balanced / Light** quality presets and an always-visible **Stop Sharing** notification.
- **Remote Touch & Navigation (`AccessibilityService`):** Optional touch, swipe, and **Back / Home / Recents** controls from your viewer phone. (View-only mode works even without enabling Accessibility.)
- **Manual IP Fallback:** Expand **Manual IP & PIN** if your Wi-Fi blocks local discovery.

## How to Get the APK Without Local Installs (GitHub Actions)
1. Push this project folder (`C:\Users\user\.gemini\antigravity\scratch\activity-share`) to a GitHub repository (on `main` or `master`).
2. Open the **Actions** tab in your GitHub repository.
3. Click the **Build Debug APK** workflow run (or click **Run workflow**).
4. Download **ActivityShare-debug-apk** from the **Artifacts** section and install `app-debug.apk` on both Android phones (Android 8.0+).

## Or Build Locally in Android Studio
1. Open `C:\Users\user\.gemini\antigravity\scratch\activity-share` in Android Studio.
2. Wait for Gradle sync to finish, then select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.

## How to Use on Two Phones
1. Connect both phones to the **same Wi-Fi** (or turn on a **Mobile Hotspot** on one phone and connect the other).
2. On **Phone A (Host)**: Tap **Share This Phone** and approve Android's screen-capture prompt. Optionally tap **Enable** next to **Enable Remote Touch** to allow taps/swipes.
3. On **Phone B (Viewer)**: Tap **Pair** next to Phone A, enter the 6-digit PIN shown on Phone A once, and you're connected!
4. Next time, tap **1-Tap Connect** (or turn on **Zero-Click Auto-Connect** to connect automatically on launch).
