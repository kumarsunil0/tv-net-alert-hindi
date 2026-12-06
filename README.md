# TV Net Alert Hindi

A lightweight background helper for **Android TV / Google TV** that displays a large-font **Hindi (`Devanagari`)** alert overlay whenever Wi-Fi is disconnected or connected without working internet. Designed for elderly or Hindi-reading TV users (e.g., parents watching live IPTV) so they can immediately see and describe whether the Wi-Fi or the internet is down.

---

## Features

- **Two clear, high-contrast Hindi alerts** rendered with system Devanagari fonts:
  - **Wi-Fi not connected** *(red border)*:
    - **वाई-फ़ाई (Wi-Fi) कनेक्ट नहीं है**
    - कृपया वाई-फ़ाई या राउटर चेक करें
  - **Wi-Fi connected, no working internet** *(amber border, checks `NET_CAPABILITY_VALIDATED`)*:
    - **इंटरनेट नहीं चल रहा है**
    - वाई-फ़ाई जुड़ा है, लेकिन इंटरनेट काम नहीं कर रहा है
- **Works everywhere:** Shows over the launcher and over any open streaming/IPTV app (`TYPE_APPLICATION_OVERLAY`).
- **Auto-hides automatically:** Dismisses itself within seconds as soon as Wi-Fi and validated internet return—no remote presses needed.
- **Auto-hides in TV Settings:** Automatically hides while `com.android.tv.settings` is in the foreground so you can switch Wi-Fi networks unobstructed.
- **Non-blocking & no launcher clutter:** Uses `FLAG_NOT_FOCUSABLE` (never steals D-pad/Home focus) and declares no launcher icon.
- **Starts at boot:** Automatically starts via `BootReceiver` on `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` with an initial startup grace period (14 s on boot, 8 s on disconnect) so normal Wi-Fi reconnects don't flash.

---

## Installation (over ADB)

1. Download the APK from [Releases](https://github.com/kumarsunil0/tv-net-alert-hindi/releases/latest) (or build via GitHub Actions).
2. Connect to your Android TV device over ADB and install:

```sh
adb connect <TV_IP>:5555
adb install -r tv-net-alert-hindi-v1.0.0.apk
```

3. Grant the required permissions and start the background monitor:

```sh
adb shell appops set com.kumarsunil.netalerthindi SYSTEM_ALERT_WINDOW allow
adb shell appops set com.kumarsunil.netalerthindi GET_USAGE_STATS allow
adb shell am start-foreground-service -n com.kumarsunil.netalerthindi/.NetworkWatchService
```

---

## Testing the Overlays (Optional)

You can preview both Hindi alerts on your TV without turning off Wi-Fi:

```sh
# Preview "Wi-Fi not connected"
adb shell am start-foreground-service -n com.kumarsunil.netalerthindi/.NetworkWatchService --es preview no_wifi

# Preview "No internet"
adb shell am start-foreground-service -n com.kumarsunil.netalerthindi/.NetworkWatchService --es preview no_internet

# Return to live monitoring
adb shell am start-foreground-service -n com.kumarsunil.netalerthindi/.NetworkWatchService --es preview clear
```

---

## Uninstall

```sh
adb uninstall com.kumarsunil.netalerthindi
```

---

## Tech Specs

- **Package ID:** `com.kumarsunil.netalerthindi`
- **Min SDK / Target SDK:** `26` (Android 8.0) / `34` (Android 14)
- **Tested on:** Xiaomi Mi TV Stick (`MiTV-AESP0` / `aquaman`, Android TV 9, `1920x1080` at `320 dpi`)
- **Dependencies:** Pure Android SDK (no third-party libraries)
