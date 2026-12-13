# Build Shuffle on Windows

The Android app is written in Java. The PowerShell script invokes the Android SDK and JDK tools directly. It does not need Android Studio or a Gradle project.

## Prerequisites

- Windows with PowerShell 7 and JDK 17
- Android SDK Platform 35, Build Tools 36.0.0 and Platform Tools
- A current Android System WebView on the test device

Set `ANDROID_HOME` to the SDK root and `JAVA_HOME` to the JDK root. Run these commands from the repository root.

```powershell
git --version
& "$env:JAVA_HOME/bin/java.exe" -version
& "$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat" "platforms;android-35" "build-tools;36.0.0" "platform-tools"
./mobile/build.ps1 -Dest ./build
Get-FileHash ./build/Shuffle-release.apk -Algorithm SHA256
```

If you installed the Android components separately, skip the `sdkmanager` command. The script also accepts `-Sdk` and `-Jdk` paths. Use the same `-Dest` directory for later builds so you keep the same signing identity.

### Dependencies

The script checks your Gradle cache and the destination's `dependencies` folder, then downloads any missing files from Google Maven or Maven Central. It checks every artifact against a pinned SHA-256 digest before use. A hash mismatch stops the build.

| Artifact | Version | Purpose |
| --- | --- | --- |
| AndroidX WebKit | 1.12.1 | Document-start scripts in WebView |
| AndroidX Annotation JVM | 1.8.1 | Compile-time annotations |
| Kotlin standard library | 1.9.0 | Compile-time annotation metadata |

The APK includes the AndroidX WebKit license under `META-INF/androidx/webkit/webkit/LICENSE.txt`.

### Signing and updates

The first build creates `shuffle.p12` and `key.dpapi` in the output directory. Protect both files and keep them out of source control. The password file uses Windows data protection, so a different Windows account or machine may not be able to read it.

A local build has its own signing identity. Android will reject it as an update to a GitHub release signed with a different certificate. Use a separate device or emulator for development. Uninstalling the release removes its local data.

## Test the optional HTTP 400 retry

With Node.js 22 installed, run `node --test mobile/tests/retry.test.js`. The tests use simulated responses and make no network requests. They cover the upload contents, cancellation, URL checks and invalid CSV data.

## Test on Android

The instrumentation suite requires Android 9 or later and a network connection. It opens real FapTap pages, uses an isolated key, database and browser profile, and simulates device responses. Use a dedicated test device. The test restarts Shuffle.

```powershell
./mobile/build.ps1 -QA -Dest ./build
$adb = "$env:ANDROID_HOME/platform-tools/adb.exe"
& $adb install --no-incremental -r ./build/Shuffle-qa.apk
& $adb shell am instrument -w net.ftshuffle.app/.PhoneCheck
```

Look for `INSTRUMENTATION_RESULT: result=PASS`. The suite covers the queue limit, concurrent picks, database migration, filters, duplicate prevention, favorites, gestures, error handling, background loading and switching players. A six-second silent WebM fixture with an audio track checks real WebView autoplay, manual pause and seeking after a simulated setup. The test asset is included only in QA builds. These tests cannot certify physical synchronization with a Handy.

After testing, install your own release build again with `adb install -r ./build/Shuffle-release.apk`. Only distribute the signed release APK. Never publish a QA APK or the contents of the build directory.
