# Activity Share — Remote Phone Screen & Control (Wi-Fi + Internet)

An easy-to-use native Android app (Kotlin + Jetpack Compose) for viewing and controlling your other Android phone — **both over local Wi-Fi/Hotspot and remotely over the Internet (4G/5G/any Wi-Fi) via Firebase Realtime Database**.

## Features
- **Faraway Phone Internet Mode (Firebase Realtime Database):** Paste your Firebase Realtime Database URL once on both phones, pair once with the other phone's **Device Code** + **6-digit PIN**, and control your faraway phone from anywhere with **1-Tap Connect**.
- **Zero-Click Auto-Connect:** Toggle **Zero-Click Auto-Connect** to automatically connect to your paired phone (via Wi-Fi or Internet) as soon as the app launches.
- **Nearby Wi-Fi / Hotspot Auto-Discovery:** Automatically discovers phones on the same Wi-Fi/Hotspot via Android NSD for fast local streaming.
- **Remote Touch & Navigation (`AccessibilityService`):** Tap, swipe, and use **Back / Home / Recents** remotely (view-only mode works even without Accessibility enabled).

## Firebase Setup (2 Minutes — Free Tier)
1. Open [Firebase Console](https://console.firebase.google.com/) → open your project → **Realtime Database** → **Create Database**.
2. Choose **Start in test mode** (or set read/write rules for your personal testing) and copy the database URL (e.g. `https://your-project-default-rtdb.firebaseio.com`).
3. Paste that URL into **Firebase Realtime Database URL** in Activity Share on **both** phones and tap **Save Firebase URL**.

## How to Use for a Faraway Phone
1. **On the faraway phone (Host):**
   - Paste & save the Firebase URL.
   - Tap **Share This Phone** and approve Android's screen-capture prompt.
   - Optionally tap **Enable** next to **Enable Remote Touch** and turn on **Activity Share Remote Touch** in Accessibility Settings.
   - Note its **Device Code** (e.g., `a1b2c3d4`) and **6-digit PIN**.
2. **On your controller phone (Viewer):**
   - Paste & save the same Firebase URL.
   - Tap **Pair a Faraway Phone**, enter the Host's **Device Code** + **6-digit PIN**, and connect.
   - Next time, tap **1-Tap Connect** (or enable **Zero-Click Auto-Connect** to connect automatically on launch).

> **Android OS Note:** Android requires the Host phone's screen-sharing session (**Share This Phone**) to stay active in the foreground notification. If the Host phone reboots or sharing is stopped, someone on the Host phone must tap **Share This Phone** again to approve Android's system screen-capture prompt.
