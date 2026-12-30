# Relay

[![Website](https://img.shields.io/badge/Website-Visit-A63E1C?style=flat-square&logo=googlechrome&logoColor=white)](https://zerotracex-stuff.github.io/Relay/)
[![Download APK](https://img.shields.io/badge/Download-APK-1B1A17?style=flat-square&logo=android&logoColor=white)](https://github.com/Zerotracex-Stuff/Relay/releases/latest/download/relay-latest.apk)
[![License: MIT](https://img.shields.io/badge/License-MIT-1B1A17?style=flat-square)](LICENSE)

Relay is a personal Android app that hosts uploaded static websites from your phone, with an optional small backend that runs inside the same server. Several sites can be served at the same time, each at its own custom `.local` subdomain (for example `http://portfolio.local`) on one port, `80` by default. Relay also answers its WLAN IP and `127.0.0.1` with a small directory page that lists the hosted sites. It can hand an uploaded site directly to another Relay user on the same WLAN, after you approve the request.

**The address is the point.** Your phone's IP changes whenever you switch Wi-Fi, join a hotspot or the router hands out a new lease — a typed IP link breaks every time. Relay gives each site a stable `.local` name instead, so you never have to check the IP again or send someone a new number. Because the browser sees the same origin every time, cookies, logins, `localStorage`, IndexedDB and service-worker caches stay put across network changes and restarts. Share `http://portfolio.local` once and keep using it.

Sites stay on the phones that hold them. There are no accounts, no cloud service, no analytics and no internet dependency for hosting or sharing.

Project page: `https://zerotracex-stuff.github.io/Relay/` (source in [`docs/`](docs/)).

## What it does

- **Custom, stable `.local` subdomains** — every site gets its own name like `http://portfolio.local` that stays the same when the phone's IP changes, so there is no new address to look up, type or share.
- **Your browser data stays put** — cookies, logins, `localStorage`, IndexedDB and cached assets are tied to the site's origin, which never moves. No re-logging in, no wiped preferences, no lost progress after a Wi-Fi switch.
- **Host static sites** from a ZIP file or a folder containing `index.html` at its root.
- **Add a tiny encrypted backend** — put `backend/server.js` and an optional `backend/secrets.json` next to your site files. Relay moves the backend out of the public folder, stores it encrypted with Android Keystore, and runs it in-process on API requests. No extra server, port or background service.
- **Host several sites at once** on one Ktor server. Requests are routed by the HTTP `Host` header, so each hosted site answers at its own `.local` name on the same port.
- **Per-site `.local` hostname** derived from the site or folder name, editable only on the phone that originally uploaded the site. Received sites keep the sender's hostname locked. Name clashes are resolved with numbers: `x`, then `x2`, `x3`, and so on.
- **Turn hosting on or off per site** from the Sites screen. The server runs while at least one site is turned on.
- **Built-in mDNS responder** (no JmDNS) that publishes an `A` record for every hosted `.local` name and an `_http._tcp` service (SRV + TXT) for each site on `224.0.0.251:5353`, with probing, announcements, goodbyes on stop/rename, and clean re-announcement when the Wi-Fi or hotspot address changes.
- **Port `80` by default**, so links are plain `http://name.local`. Ports `1024` to `65535` are also allowed; links then include `:port`. If the phone refuses port `80`, Relay says so clearly and suggests picking another port.
- **Home shows every hosted site's address** (`http://name.local` or `http://name.local:<port>`) with copy and open actions, plus the IP fallback and an on-phone link. Opening the IP address or `localhost` in a browser shows a directory of hosted sites.
- **Works without Wi-Fi too.** With no Wi-Fi or hotspot at all, Home lists each site as `http://name.localhost` (or with `:port`); Android and Chrome resolve any `*.localhost` name to loopback, so the site opens on the phone itself even on mobile data or airplane mode, with root-absolute asset paths intact. When the phone shares its data as a Wi-Fi hotspot, Relay announces `.local` names on the hotspot interface so other devices that join the hotspot can use them. `http://127.0.0.1` also lists the hosted sites.
- **Keep a site library** with multiple sites.
- **Share uploaded sites over WLAN** with other Relay users on the same network. The sender approves every request before a download starts, and the site's `.local` hostname travels with it. If the site has a backend, its code and keys are sealed in an end-to-end encrypted envelope for the receiving phone and the receiver gets a locked **Protected backend included** card with no open, edit, export or re-share controls.
- **Lock received sites.** A site received from another phone keeps its hostname, can be hosted on this phone, and cannot be renamed or shared onward from Relay.
- **Automatic renumbering on LAN conflicts.** If another device already answers for a `.local` name on the network, Relay moves the site to the next free numbered name and says so in a notice.
- **Start and stop from a home screen widget** without opening the app; the widget shows how many sites are hosted.
- **Stop automatically when idle**, optionally, after a configurable number of quiet minutes.

## Requirements

- Android 8.0 (API 26) or newer.
- Other viewers and Relay senders need to be on the same Wi-Fi network or hotspot as the hosting phone.
- `.local` names rely on mDNS on the viewing device. Modern phones, Macs, Windows 10+ and Linux desktops generally resolve `.local`; if a device does not, use the IP address shown on Home.
- To share or receive sites, both phones must have Relay installed.

## Install

Download the latest signed APK directly:

`https://github.com/Zerotracex-Stuff/Relay/releases/latest/download/relay-latest.apk`

Or pick a version from the repository's **Releases** page: `https://github.com/Zerotracex-Stuff/Relay/releases`

On the phone, open the downloaded APK and allow installing from that source when Android asks.

- The release build uses `com.zerotracex.relay`. A debug build uses `com.zerotracex.relay.debug`, so both can sit side by side.
- Future release builds will be signed with the same key and can be installed over this one. If the signing key ever changes, uninstall the old release first.
- On Android 13 and newer, Relay asks for notification permission when you first start the server. Notifications are used for the foreground server notice and incoming share-request approvals; Relay works without granting them, but share requests are easier to notice when notifications are allowed.

## Using Relay

### Add and host sites

1. Open **Sites**, tap **Add site**, and choose **Upload ZIP file** or **Upload folder**.
2. The archive or folder needs an `index.html` at its root. If the whole site sits inside one top-level folder, Relay uses that folder's contents. Archives larger than 300 MB or with more than 4,000 files are rejected.
3. Each site gets a `.local` hostname derived from its name, such as `portfolio.local`. Lowercase letters, numbers and hyphens are allowed, up to 63 characters before `.local`. Tap **Change** next to the name to rename an uploaded site. If the name is already used in your library, Relay adds the next free number (`name2`, `name3`, …) and tells you.
4. Use the **Host on this phone** switch on each site card to choose which sites are hosted. New uploads and received sites start turned on. **Start server** on **Home** runs the server while at least one site is turned on.
5. The Home status plate lists every hosted site's `http://name.local` address (or `http://name.local:<port>` when the port is not 80) with copy and open actions, and shows the IP fallback for devices that do not resolve `.local` names.

All hosted sites share one port. Relay routes a request to a site by its `Host` header (case-insensitive, ignoring any port and trailing dot). Opening the IP address or `localhost` with no site hostname shows a directory page listing the hosted sites. Static files are served directly from each site's folder, with directory URLs falling back to `index.html` and missing extension-less paths falling back to `index.html`. The special `/__relay/` path is reserved for Relay's sharing endpoints and stays IP-addressed.

While the server is running, Relay's built-in mDNS responder announces each hosted name on the local network with an `A` record pointing at the phone's current Wi-Fi/hotspot IPv4 address and an `_http._tcp` service entry pointing at the server port. It probes a name before claiming it, defends it while active, sends goodbye packets (TTL 0) when a site is stopped or renamed, and refreshes announcements periodically. When the Wi-Fi or hotspot address changes, Relay updates the mDNS records in place without restarting the HTTP server. If another device on the network already answers for a name, Relay moves that site to the next numbered name and shows a notice.

### Add a small backend

A backend is optional. A site with only static files works exactly as before.

Upload structure:

```
my-site/
  index.html
  app.js
  backend/
    server.js
    secrets.json   # optional
```

- Public site files stay at the root of the ZIP or folder.
- `backend/server.js` is required for a backend. On upload, Relay moves the whole `backend/` folder out of the public site files into encrypted private storage.
- `backend/secrets.json` is an optional flat JSON object of name/value strings. Keys are injected as `env.NAME` and are never served as static files. You can also add, replace or remove keys later from the site card in Relay; values are masked in the UI and stored encrypted.
- Public requests to `/backend/...` and hidden dotfiles/dot-directories are blocked.

`backend/server.js` uses a small Worker-style contract. There is no `listen()`, no Node modules, no filesystem or raw sockets. Export a default object with an async `fetch(request, env)` handler and return a `Response`, or `null` to let Relay serve the static file as fallback:

```js
export default {
  async fetch(request, env) {
    if (request.path === "/api/hello") {
      return Response.json({
        ok: true,
        hasKey: Boolean(env.API_KEY),
        name: request.query.name
      });
    }
    return null;
  }
};
```

`request` carries `method`, `path`, `query`, `headers`, `body` and `url`. `Response` helpers include `new Response(body, init)` and `Response.json(value, init)`. Outbound HTTPS API calls use a synchronous Worker-style `fetch(url, init)`; plain HTTP, private/local hosts, redirects and oversized payloads are rejected.

Backends are lazy and capped: requests run only when a page calls them, one request per site at a time, up to 4 backends concurrently, with a 3 second execution timeout, 1 MB request bodies, 2 MB responses, 512 KB outbound API responses and limited stack/depth. There are no cron jobs, WebSockets or long-running workers. JavaScript runs under Mozilla Rhino with a restricted class shutter and instruction-count timeout.

#### Encryption and sharing

- **At rest:** `server.js` and secrets are stored in app-private files encrypted with AES-GCM using a key held in Android Keystore. They are decrypted only in memory while handling a request.
- **In public:** backend files live outside the public site folder; secrets are only passed to the sandbox as `env` bindings.
- **When shared:** static files still stream over plain HTTP on the local network, but a backend and its keys are wrapped in an end-to-end encrypted envelope for the receiving phone's one-time EC P-256 key (ECDH + AES-256-GCM). Both phones show the same short verification code before approval, and the receiver's copy is locked in Relay as **Protected backend included** — it can host and run the backend, but cannot open, edit, export or re-share it.

This protects backend files and keys from other devices, share recipients, and casual file access. Like any client-side protection, it cannot cryptographically stop the owner of a rooted device or a modified APK from extracting keys from memory while the backend runs.

### Share a site

Sharing requires the server to be running and the site to be an uploaded site.

1. On the sender phone, choose **Share** for an uploaded site (from Home when one site is shareable, or from Sites). Relay advertises the share on the local network using DNS-SD service type `_relay._tcp.` and shows **Sharing over WLAN** on Home.
2. On the receiver phone, open **Receive a site** from Home. Relay looks for nearby senders on the same Wi-Fi or hotspot. If discovery is unavailable, enter the sender's `IP` or `IP:port` (the IP fallback shown on the sender's Home screen) instead.
3. Tap the sender and **Ask**. The sender gets an in-app approval dialog and a notification. Nothing downloads unless the sender allows it. Requests expire after a short wait and can be denied.
4. After approval, the receiver downloads a ZIP stream from the sender and adds it to the library as a **received** site with the sender's device name. The sender's `.local` hostname travels with the site, so the receiver hosts those files at the same address. If that name is already taken on the receiver, the copy is automatically numbered (`name2`, …) and the app says so.
5. A received site can be turned on and hosted like any other site, but its hostname and share controls are locked, and the share endpoints refuse it. Only the original uploader can rename the hostname.

Sharing is intentionally local and simple: static traffic is plain HTTP on the local network, with no accounts or cloud relay. A site's backend and keys are encrypted end-to-end for the approved receiving phone. Use it on networks you trust, and stop sharing when you are done.

### Home screen widget

Long-press an empty spot on the home screen, open **Widgets**, and drag **Relay** into place. The widget shows how many sites are hosted (or the site's name when just one is hosted), whether the server is running, and starts or stops the server without opening the app. If no site is turned on to host, the widget opens Relay so you can pick one.

### Settings

- **Port**: `80` by default, or any port from `1024` to `65535`. On port `80`, `.local` links need no port number. If the server is running when you save a new port, Relay restarts it on the new port. If the port is already in use, Relay reports it and stops instead of leaving a half-started server. If the phone refuses port `80` (some manufacturers restrict privileged ports), Relay shows a clear message with a **Change port** button that opens the port dialog, and all links then include `:port`.
- **Idle auto-stop**: off by default. Turning it on uses 15 minutes until changed. Presets are 5, 15, 30 and 60 minutes; a custom value from `1` to `1440` minutes is also supported. Page requests, active WLAN transfers, open approval requests, time with Relay visible on screen and the idle timer waiting all count as activity. When the idle time runs out, the server, share and foreground service stop, and the Home screen explains why.

## How it is built

- Kotlin and Jetpack Compose with Material 3, single `app` module.
- `minSdk 26`, `compileSdk` / `targetSdk 35`, Java 17 toolchain.
- **Ktor CIO** embedded HTTP server; **OkHttp** for WLAN sharing and outbound backend API calls; **Mozilla Rhino 1.8.0** for in-process JavaScript backends; Android **NSD** for local share discovery; **DataStore Preferences** for sites and settings; **DocumentFile** for folder uploads.
- A dependency-free mDNS/DNS wire codec and a small responder over a single `MulticastSocket` (`224.0.0.251:5353`) with a `WifiManager.MulticastLock`. It is custom rather than JmDNS because JmDNS publishes only one hostname per instance and auto-renames silently.
- A foreground service (`RelayService`) owns the server, the mDNS responder, the NSD share registration and the idle timer. The UI talks to it with intents and observes a shared runtime snapshot. It watches for network changes with a `ConnectivityManager` callback and a 3-second WLAN address poll fallback.
- The home screen widget reads a small state file and sends start/stop intents through a `BroadcastReceiver`.

### Project layout

```
app/src/main/java/com/zerotracex/relay/
  backend/   bundle validation, encrypted vault, Rhino runtime, backend path rules
  data/      models, DataStore persistence, ZIP/folder import and path safety
  mdns/      DNS/mDNS wire codec and the multi-hostname mDNS responder
  net/       hostname rules, collision numbering, URL formatting and Host-header routing
  server/    Ktor HTTP server, share session manager, activity tracker, idle policy, port probe
  share/     NSD discovery, HTTP share client and protected-backend ECDH envelope
  service/   foreground service, notification helper, network helpers, runtime snapshot
  ui/        Compose screens, view model, design system and custom line icons
  widget/    widget provider, action receiver and widget state
  MainActivity.kt
```

## Building and releasing with GitHub Actions

The project is set up so the heavy work happens in GitHub Actions, not on a local machine. The workflows never upload build artifacts with `actions/upload-artifact`; the release workflow attaches the signed APK directly to a GitHub Release.

- **`.github/workflows/ci.yml`** runs on pushes, pull requests and manual dispatches: `./gradlew testDebugUnitTest lintDebug`.
- **`.github/workflows/release.yml`** runs on tags matching `v*` or by manual dispatch with a version input. It rebuilds the tests, assembles a signed release APK, verifies it with `apksigner`, publishes `relay-<version>.apk` plus a fixed-name `relay-latest.apk` asset, and marks the release latest. The website and README download buttons point at `releases/latest/download/relay-latest.apk` so they always fetch the newest APK directly. The version code comes from `github.run_number`; the version name is the tag without its leading `v` (for example `v2` gives `2`).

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

Or run the **Release APK** workflow manually from the Actions tab and provide a version name. The workflow creates or updates the GitHub Release at `https://github.com/Zerotracex-Stuff/Relay/releases`.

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
- `.local` names are only announced while the server is running on Wi-Fi, a hotspot or Ethernet. Devices on the network must speak mDNS to resolve them; the IP fallback always works. Without Wi-Fi or hotspot, use the on-phone `http://name.localhost` link (or `http://127.0.0.1`) — Android's system resolver does not send `.local` lookups over mobile data, and other devices have no network path to the phone until a hotspot is turned on.
- Port `80` is standard for `.local` web links, but a few Android manufacturers restrict privileged ports. Relay reports this clearly and works the same on any port from `1024` to `65535`, with `:port` in the links.
- Static site sharing is plain HTTP on the local network; a site's backend and keys are encrypted end-to-end for the approved receiver. Treat local sharing as a trusted-LAN feature.
- Backend JavaScript is sandboxed and resource-capped, but it can call allowed public HTTPS APIs using the keys you provide. Only install backends you trust, and remember a rooted device or modified APK can read keys from memory while hosting.
- Deleting a site removes its copied files from the phone.

## Credits and licenses

- Built with [Jetpack Compose](https://developer.android.com/jetpack/compose), [Ktor](https://ktor.io/) and [OkHttp](https://square.github.io/okhttp/).
- Bundled typefaces: **Space Grotesk** and **JetBrains Mono**, both under the SIL Open Font License 1.1. License texts are in `app/src/main/assets/licenses/`.
- Interface direction informed by the [unslop](https://github.com/heydamir/unslop) approach by Damir Sokolovsky (CC BY 4.0): warm paper and ink surfaces, one signal accent, a single rich status plate, quiet hairline chrome and a consistent custom line icon set.

## License

Relay is released under the [MIT License](LICENSE). Copyright (c) 2026 zerotracex.
