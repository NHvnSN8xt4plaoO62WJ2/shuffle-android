<div align="center">

# Shuffle for Android

**Find a fresh FapTap video, check the script and switch tracks without losing your place in the queue.**

[Download the signed APK](https://github.com/NHvnSN8xt4plaoO62WJ2/shuffle-android/releases/download/v1.4.1/Shuffle-1.4.1.apk) · [Release notes](https://github.com/NHvnSN8xt4plaoO62WJ2/shuffle-android/releases/tag/v1.4.1) · [Build from source](docs/BUILD.md)

Android 8.0+ &nbsp; · &nbsp; English &nbsp; · &nbsp; Handy 2 &nbsp; · &nbsp; 18+

</div>

Shuffle is an independent Android player for adults who use FapTap with a Handy. It keeps a local queue, favors recent uploads and remembers which videos and scripts you have already opened. The app needs an internet connection and a compatible Handy for the final sync check.

## Screenshots

| Home and queue | Filters and playback | Connecting Handy |
| :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="270" alt="Home screen showing the queue, playback stats and shortcuts"> | <img src="docs/screenshots/settings.png" width="270" alt="Settings with upload date, duration, tag filters and player switches"> | <img src="docs/screenshots/connection.png" width="270" alt="Player checking Handy sync with the Next control and queue count"> |

Captured on Android with an isolated test profile. The counters are sample session data.

## First run

1. Download **Shuffle-1.4.1.apk** from [Releases](https://github.com/NHvnSN8xt4plaoO62WJ2/shuffle-android/releases/latest). Open it on Android and approve installation for the source you used if prompted. Existing users can install the signed update over 1.4.
2. Connect your Handy to Wi-Fi. Open Shuffle and tap **Shuffle videos**. If the site asks for age confirmation, complete that step yourself.
3. Tap **Key** in the bottom bar, enter your own Handy connection key and tap **Save**. Shuffle passes it to FapTap in the built-in browser.
4. Wait for **Handy ready**, then tap Play. The number beside **Next** shows how many candidates have passed the background checks.

## Player controls

| Action | Gesture or control |
| --- | --- |
| Open the next pick | Swipe up or tap **Next** |
| Return to the last successfully opened video | Swipe down or tap **↶** |
| Save or remove a favorite | Double-tap the middle of the player or tap **♡** |
| Enter full screen | Tap **⛶**. Use Android Back to leave full screen. |
| Show the site, hide a video or block its creator | Tap **⋯**. Creator blocking requires creator information. |
| Change or forget a saved connection key | Tap **Key** |
| Return to the home screen | Tap **Back** |

Gestures work in player-only mode and full screen. The timeline and control areas stay available for seeking. In full-page mode, use the buttons so the page can scroll normally.

## How the queue works

- **Four concurrent checks.** While you browse in the player, Shuffle checks the video metadata, script format and action count, streaming playlist and availability of the first segment. It keeps up to **500** candidates for up to 24 hours. It does not store 500 video files.
- **Two preloaded pages.** On supported WebViews, Shuffle prepares the next two pages behind the current one. Device requests stay on hold until a page becomes active. If preloading is unavailable, the selected page loads normally.
- **One active sync check.** Shuffle keeps the player covered until it sees both playable media and a successful Handy setup response. Background checks alone cannot guarantee that a remote device will accept a script later.
- **No automatic repeats.** The picker excludes opened videos and known duplicate script IDs. The previous button and Favorites let you revisit a video deliberately. The player remembers the last 100 successful selections in the current session.
- **Newer uploads first.** Most searches use the recent catalog, with occasional random picks for variety. Recent creators get a lower priority when alternatives exist.

## Make the picks yours

Open **Settings** on the home screen. Tap **Save** to apply your changes to the queue.

| Setting | What it changes |
| --- | --- |
| Uploaded | Choose any time, the last 7 days, 30 days or 90 days. |
| Length in minutes | Set a minimum, maximum or both. Leave a field blank to remove that limit. |
| Preferred and excluded tags | Enter comma-separated FapTap tag names. Preferred tags boost a match. Excluded tags filter it out. |
| Vary creators | Reduce consecutive picks from the same creators. |
| Use watch time | Use favorites, longer watches, completions and quick skips to rank similar videos locally. |
| Show only the player | Hide the surrounding site. The **⋯** menu can switch views for the current session. |
| Open next video when this one ends | Advance to the next page after playback ends. Off by default. |
| Reconnect Handy automatically | Try the same video again after a lost connection, with up to three retries. |
| Preload the next two players | Trade additional data and memory use for faster switching. Turn this off on a limited connection. |

## Favorites, history and privacy

Open **Favorites** to replay or remove a saved video. Open **Blocklist** to unblock a video or creator. Unblocking a failed video lets Shuffle check it again. A previously watched video still follows the history rules.

**Opened** counts unique selections, including ones that failed during setup. **Watched** counts videos played for at least eight seconds or completed. **Skipped** counts shorter visits. **Failed** counts confirmed failures recorded by the player. Tap **Opened** and confirm **Clear history** to reset history and statistics. Your favorites, blocklist, queue and saved key stay in place.

Shuffle stores history, preferences and recommendations on the device. It encrypts the saved connection key using Android Keystore and passes it to FapTap for connection. FapTap can keep a separate copy in WebView storage. **Forget** removes Shuffle’s copy only. Clearing Android app storage removes both copies along with all other app data.

The app requests internet access. FapTap, its media providers and the Handy service receive the requests needed for playback. Never post a connection key, browser storage, full logs or private screenshots in an issue.

## Troubleshooting

| What you see | What to try |
| --- | --- |
| **HTTP 400** or **Failed to prepare** | Shuffle skips failed preparation attempts and blocks confirmed bad scripts. After repeated failures, check the device and connection before continuing. |
| **Offline** or no sync confirmation | Check Wi-Fi and the key. Tap the message to retry. If stopping failed, check the physical device before continuing. |
| Empty queue | Widen the date range or remove a duration or tag filter. If the site limits requests, wait two minutes. |
| Slow page switches | Update Android System WebView. Preloading depends on WebView support, network speed and available memory. |
| Video appears to start late | Version 1.4.1 holds playback during preloading and checks the starting position before revealing the player. Manual seeking remains available after setup. |

## Development

[Build and test on Windows](docs/BUILD.md) · [Player code](mobile/src/net/ftshuffle/app/ViewerActivity.java) · [Picker](mobile/src/net/ftshuffle/app/Picker.java) · [Phone tests](mobile/qa/PhoneCheck.java)

Shuffle is an independent project. It is not affiliated with or endorsed by FapTap or Handy. Site and device API changes can affect compatibility.
