# TV Lyrics (Android TV)

Shows synced lyrics on top of the YouTube app on Android TV.

## Build (no PC tools needed)
Upload this folder to a GitHub repository. The workflow in `.github/workflows/build.yml`
builds the APK automatically: open the **Actions** tab → latest run → download **TVLyrics-apk**.

## Install & set up
1. Install the APK on the TV (USB stick + file manager, or "Send Files to TV").
2. Grant two permissions once with ADB:
```
adb connect <TV-IP>
adb shell settings put secure enabled_accessibility_services com.tvlyrics.app/com.tvlyrics.app.LyricsService
adb shell settings put secure accessibility_enabled 1
adb shell cmd notification allow_listener com.tvlyrics.app/com.tvlyrics.app.MediaListener
```
3. Open TV Lyrics once to check both show ON, then play a song in YouTube.

## Remote
Press the control button (default: Menu, changeable in the app):
◀ ▶ timing · ▲ ▼ move box · OK hide/show · BACK done.

Lyrics come from LRCLIB (lrclib.net).
