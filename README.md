# TapLock (Android Accessibility Double-Tap Lock)

Generated configuration:
- Package name: `com.taplock.accessibility`
- Active zone: `full-screen`
- Double-tap window: `280 ms`
- Touch slop radius: `24 dp`
- Strategy: `API 28+ GLOBAL_ACTION_LOCK_SCREEN`
- Home-screen guard: `true`
- Allow on lock screen: `true`
- Haptic feedback: `true`

## Build an Installable APK Without Android Studio (GitHub Actions)

1. Create a new GitHub repository and upload all files from this ZIP (including `.github/workflows/build-apk.yml`).
2. Open the **Actions** tab on GitHub and wait ~2 minutes for **Build Debug APK** to finish.
3. Download the **app-debug.apk** artifact and install it on your Android device (API 28+).

## Running in Android Studio

1. Open this folder as an existing project in Android Studio.
2. Sync Gradle and install on an Android device running API 28+.
3. Open **TapLock** and tap **Open Accessibility Settings**.
4. Select **Downloaded apps → TapLock** and turn the service on.
5. Double tap your configured zone to turn the screen off while keeping fingerprint/biometric unlock working (on Android 9+).

## Fast Enable via ADB (Development)

```bash
adb shell settings put secure enabled_accessibility_services com.taplock.accessibility/com.taplock.accessibility.service.DoubleTapLockService
adb shell settings put secure accessibility_enabled 1
```

## Privacy & Play Store Note

This service declares `android:canRetrieveWindowContent="false"` and never inspects UI text or user input fields. If you distribute on Google Play, include a prominent in-app disclosure explaining that the Accessibility API is used solely to detect double-tap gestures and invoke `GLOBAL_ACTION_LOCK_SCREEN`.
