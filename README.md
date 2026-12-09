# Bro_wser

Super lightweight, fast Kotlin browser for low-end Android devices (4GB RAM and below).

- Zero third-party libraries (system WebView + Kotlin only), tiny APK
- Built-in ad/tracker blocker, data saver (block images), desktop mode
- Material 3 Expressive UI with Monet (Material You) colours, light/dark, spring and emphasized motion
- Tabs: one wide tab-count bar at the bottom. Tap it for a Chrome-style tab grid (page shrinks into its card, swipe a card away to close), swipe the bar left/right to slide to the older/newer tab. Background tabs are loaded lazily and freed when RAM is low
- Video downloader (Menu > Download video) and blob:/data: downloads
- Fast built-in downloader (16 connections), file uploads, fullscreen video
- Per-site settings: location, camera and microphone allow/block, clear site data
- Multiple profiles with fully separate cookies, logins and storage (Android 9+)
- Frees memory automatically when the system is low on RAM

## Install

APK builds automatically via GitHub Actions on every push to `main` — download it from **Releases**.

## Release signing

Releases are signed with a private keystore stored in repository secrets:

| Secret | Value |
| --- | --- |
| `KEYSTORE_BASE64` | base64 of the `.jks` keystore |
| `KEYSTORE_PASSWORD` | keystore password |
| `KEY_ALIAS` | key alias |
| `KEY_PASSWORD` | key password |

If these are missing, the build falls back to the debug key (the APK installs but can't update a differently signed install).
