# Relay

Relay is a personal Android app that hosts uploaded static websites from your phone. One site is served at a time on `127.0.0.1` and on your Wi-Fi or hotspot address. Relay can also hand an uploaded site directly to another Relay user on the same WLAN, after you approve the request.

Sites stay on the phones that hold them. There are no accounts, no cloud service, no analytics and no internet dependency for hosting or sharing.

## What it does

- **Host static sites** from a ZIP file or a folder containing `index.html` at its root.
- **Serve on localhost and WLAN** from `0.0.0.0`. The default port is `8080`; any port from `1024` to `65535` can be set in Settings.
- **Show both addresses** on the Home screen while the server is running: `http://127.0.0.1:<port>` for this phone and `http://<wlan-ip>:<port>` for other devices on the same Wi-Fi or hotspot.
- **Keep a site library** with multiple sites. Tap one to choose which site is hosted.
- **Share uploaded sites over WLAN** with other Relay users on the same network. The sender approves every request before a download starts.
- **Lock received sites from sharing.** A site received from another phone can be hosted on this phone, but it cannot be shared onward from Relay.
- **Start and stop from a home screen widget** without opening the app.
- **Stop automatically when idle**, optionally, after a configurable number of quiet minutes.

## Requirements

- Android 8.0 (API 26) or newer.
- Other viewers and Relay senders need to be on the same Wi-Fi network or hotspot as the hosting phone.
- To share or receive sites, both phones must have Relay installed.

## Install

Grab the latest signed APK from the repository's **Releases** page:

`https://github.com/Zerotracex-Stuff/web-phn/releases`

The repository is private, so only the owner and collaborators can open releases. Share the APK file directly with other Relay users. On the phone, open the downloaded APK and allow installing from that source when Android asks.

- The release build uses `com.zerotracex.relay`. A debug build uses `com.zerotracex.relay.debug`, so both can sit side by side.
- Future release builds will be signed with the same key and can be installed over this one. If the signing key ever changes, uninstall the old release first.
- On Android 13 and newer, Relay asks for notification permission when you first start the server. Notifications are used for the foreground server notice and incoming share-request approvals; Relay works without granting them, but share requests are easier to notice when notifications are allowed.

## Using Relay

### Add and host a site

1. Open **Sites**, tap **Add site**, and choose **Upload ZIP file** or **Upload folder**.
2. The archive or folder needs an `index.html` at its root. If the whole site sits inside one top-level folder, Relay uses that folder's contents. Archives larger than 300 MB or with more than 4,000 files are rejected.
3. Tap a site in the library to select it. Tap **Start server** on **Home**.
4. The Home status plate shows the local and WLAN addresses with copy and open actions.

Only one site is hosted at a time. Static files are served directly from the site folder, with directory URLs falling back to `index.html` and missing extension-less paths falling back to `index.html`. The special `/__relay/` path is reserved for Relay's sharing endpoints.

### Share a site

Sharing requires the server to be running and the selected or chosen site to be an uploaded site.

1. On the sender phone, choose **Share** for an uploaded site (from Home or Sites). Relay advertises the share on the local network using DNS-SD service type `_relay._tcp.` and shows **Sharing over WLAN** on Home.
2. On the receiver phone, open **Receive a site** from Home. Relay looks for nearby senders on the same Wi-Fi or hotspot. If discovery is unavailable, enter the sender's `IP:port` (the WLAN address shown on the sender's Home screen) instead.
3. Tap the sender and **Ask**. The sender gets an in-app approval dialog and a notification. Nothing downloads unless the sender allows it. Requests expire after a short wait and can be denied.
4. After approval, the receiver downloads a ZIP stream from the sender and adds it to the library as a **received** site with the sender's device name.
5. A received site can be selected and hosted from Home like any other site, but its share controls are locked and the share endpoints refuse it.

Sharing is intentionally local and simple: traffic is plain HTTP on the local network, with no accounts, hashing, signatures or cloud relay. Use it on networks you trust. Senders should stop sharing when they are done.

### Home screen widget

Long-press an empty spot on the home screen, open **Widgets**, and drag **Relay** into place. The widget shows the selected site, whether the server is running, and starts or stops the server without opening the app. If no site is selected, the widget opens Relay so you can add one.

### Settings

- **Port**: `1024` to `65535`, default `8080`. If the server is running when you save a new port, Relay restarts it on the new port. If the port is already in use, Relay reports it and stops instead of leaving a half-started server.
- **Idle auto-stop**: off by default. Turning it on uses 15 minutes until changed. Presets are 5, 15, 30 and 60 minutes; a custom value from `1` to `1440` minutes is also supported. Page requests, active WLAN transfers, open approval requests, time with Relay visible on screen and the idle timer waiting all count as activity. When the idle time runs out, the server, share and foreground service stop, and the Home screen explains why.

## How it is built

- Kotlin and Jetpack Compose with Material 3, single `app` module.
- `minSdk 26`, `compileSdk` / `targetSdk 35`, Java 17 toolchain.
- **Ktor CIO** embedded HTTP server; **OkHttp** for the receiver side of WLAN sharing; Android **NSD** for local discovery; **DataStore Preferences** for sites and settings; **DocumentFile** for folder uploads.
- A foreground service (`RelayService`) owns the server, the NSD registration and the idle timer. The UI talks to it with intents and observes a shared runtime snapshot.
- The home screen widget reads a small state file and sends start/stop intents through a `BroadcastReceiver`.

### Project layout

```
app/src/main/java/com/zerotracex/relay/
  data/      models, DataStore persistence, ZIP/folder import and path safety
  server/    Ktor HTTP server, share session manager, activity tracker, idle policy, port probe
  share/     NSD discovery and the HTTP share client
  service/   foreground service, notification helper, network helpers, runtime snapshot
  ui/        Compose screens, view model, design system and custom line icons
  widget/    widget provider, action receiver and widget state
  MainActivity.kt
```

## Building and releasing with GitHub Actions

The project is set up so the heavy work happens in GitHub Actions, not on a local machine. The workflows never upload build artifacts with `actions/upload-artifact`; the release workflow attaches the signed APK directly to a GitHub Release.

- **`.github/workflows/ci.yml`** runs on pushes, pull requests and manual dispatches: `./gradlew testDebugUnitTest lintDebug`.
- **`.github/workflows/release.yml`** runs on tags matching `v*` or by manual dispatch with a version input. It rebuilds the tests, assembles a signed release APK, verifies it with `apksigner`, renames it to `web-phn-<version>.apk`, and publishes it with `gh release create` using `--generate-notes --latest`. The version code comes from `github.run_number`; the version name is the tag without its leading `v` (for example `v0.1.0` gives `0.1.0`).

### Release signing secrets

Add these four repository secrets under **Settings → Secrets and variables → Actions**:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64 of the release keystore (`.jks`) |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Key alias inside the keystore |
| `ANDROID_KEY_PASSWORD` | Key password |

The keystore itself is never committed. Locally, `app/build.gradle.kts` reads `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` to sign release builds. Without `ANDROID_KEYSTORE_PATH`, the release variant is built unsigned and is not suitable for publishing.

### Publish a release

Tag a commit and push the tag:

```bash
git tag v0.1.0
git push origin v0.1.0
```

Or run the **Release APK** workflow manually from the Actions tab and provide a version name. The workflow creates or updates the GitHub Release at `https://github.com/Zerotracex-Stuff/web-phn/releases`.

To build locally when a development machine is available:

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew testDebugUnitTest lintDebug
./gradlew assembleDebug
```

Requires JDK 17 and Android SDK platform 35 with build-tools 35.0.0. A local debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Privacy and limits

- No accounts, analytics, telemetry, ads or cloud sync.
- Sites and settings live in app-private storage on the phone. Android backup is disabled.
- Sharing only works between Relay users on the same WLAN. There is no internet relay and no NAT traversal.
- Transfers are not encrypted beyond the local network link; treat sharing as a trusted-LAN feature.
- Deleting a site removes its copied files from the phone.

## Credits and licenses

- Built with [Jetpack Compose](https://developer.android.com/jetpack/compose), [Ktor](https://ktor.io/) and [OkHttp](https://square.github.io/okhttp/).
- Bundled typefaces: **Space Grotesk** and **JetBrains Mono**, both under the SIL Open Font License 1.1. License texts are in `app/src/main/assets/licenses/`.
- Interface direction informed by the [unslop](https://github.com/heydamir/unslop) approach by Damir Sokolovsky (CC BY 4.0): warm paper and ink surfaces, one signal accent, a single rich status plate, quiet hairline chrome and a consistent custom line icon set.
