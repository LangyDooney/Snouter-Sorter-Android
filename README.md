# Snouter Sorter — standalone Android wrapper

This is a separate Android Studio project for a sideloadable APK. It does **not** use Floot's native-build / app-store connection flow.

The app is a small Android WebView shell around the published Snouter Sorter site:

- Site: https://snouter-sorter.floot.app/
- App label: Snouter Sorter
- Application ID: `org.explodingbacon.snouter`
- Minimum Android API: 19 (Android 4.4); actual compatibility depends on the Kindle's WebView/browser engine.
- The wrapper now keeps a private on-device cache of the app document and same-origin static web assets (up to approximately 40 MB). After a successful online launch, those files can be served from local storage when the network is unavailable. The cache is retained in the app's private files directory and is not shared with other apps.

**This only makes the app shell load offline.** Sign-in, inventory API requests, and edits still require a connection until the separate Floot web-app work adds local inventory storage and queued synchronization. The wrapper deliberately does not cache authenticated API responses.

## Build with Android Studio

1. Install Android Studio on a Windows, macOS, or Linux computer.
2. Open this folder (`SnouterSorter-Android`) as an existing project.
3. Allow Android Studio to download the Gradle and Android SDK components it requests.
4. Choose **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. When the build finishes, choose **locate**. The debug APK will be at:
   `app/build/outputs/apk/debug/app-debug.apk`
6. Copy that APK to the Kindle Fire and install it. On Fire OS, allow installation from the file manager/browser that opens the APK if prompted.

## Command-line build

With JDK 17+ and Android SDK Platform 35 installed, and Gradle 8.9 available:

```bash
gradle assembleDebug
```

The output is the same `app/build/outputs/apk/debug/app-debug.apk`.

## Kindle compatibility note

The exact Kindle Fire model and Fire OS version are not known yet. This project uses API 19 as its install minimum to maximize reach, but older Kindle WebView versions may not support the modern web features used by the live site. Once the Fire is available, check **Settings → Device Options → System Updates** (menu names vary) and its model / Fire OS version. We can adjust the APK after identifying it.

## Behavior and limitations

- Requires internet access for sign-in, inventory data, and synchronization. The app shell/static resources can load offline after they have been cached during an online launch.
- Uses the device's Android System WebView for rendering.
- Links outside `snouter-sorter.floot.app` open in the device browser.
- The app requests internet access only; it does not ask for contacts, camera, microphone, or location.
- CSV downloads are handed to Android's Download Manager.


## Offline cache behavior

- Launch the app at least once while online so the HTML shell, scripts, styles, and same-origin static assets can be cached.
- When offline, cached static files are served from the app's private storage. API/auth endpoints are never cached.
- The cache refreshes from the network when online and is trimmed when it exceeds roughly 40 MB.
- If the app's code changes, open it online once to refresh the cached version.
\n\n### v6 cache fix\n\nVersion 5 caches same-origin app-shell and static-resource URLs even when they contain query strings, and logs cache writes, offline hits, and network misses under the Android log tag `SnouterOfflineCache`. If offline loading still fails, capture `adb logcat -s SnouterOfflineCache` after one online launch and one offline launch.\n
\n### v6 threading fix

Android WebView calls `shouldInterceptRequest` on a background thread. v5 incorrectly called
`webView.getSettings()` and `CookieManager.getCookie()` from that thread, causing every
intercepted request to fail. v6 snapshots the user-agent and cookies on the UI thread and
uses only those plain strings during interception. It also logs cache directory creation
and cache-write failures.

Build and install v6, launch while online, then check `adb logcat -s SnouterOfflineCache`
for `CACHED ...` messages. A healthy run should produce multiple cache entries.
