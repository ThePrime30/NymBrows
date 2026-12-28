# NymBrows

**NymBrows: the fast, private Android browser.**

**Website:** https://theprime30.github.io/NymBrows/ · [Download the latest APK](https://github.com/ThePrime30/NymBrows/releases/latest) · [Feedback & support (Telegram)](https://t.me/+bIfZ6ErS90UwZjhl) · Instagram [@_vexo69](https://www.instagram.com/_vexo69/) · X [@xos71](https://x.com/xos71) · Email xos71@hotmail.com

**Topics:** `android` `browser` `privacy` `adblock` `open-source` `kotlin` `jetpack-compose` `webview` `android-browser` `ad-blocker` `privacy-browser` `hls-downloader`

Keywords: NymBrows, Android browser, private browser, ad blocker, tracker blocker, open-source browser, Kotlin, Jetpack Compose, HLS video downloader, picture-in-picture.

## Overview

NymBrows is a web browser for Android 6.0 and newer. It blocks ads and trackers, translates web pages, finds the videos on a page and downloads them (HLS streams included), plays them in its own player with picture-in-picture and background playback, and can lock your private data behind your fingerprint or screen lock.

It is written in Kotlin with Jetpack Compose (Material 3) around Android System WebView, the Chromium-based engine your phone already keeps up to date. The interface uses a "liquid glass" look with real backdrop blur on Android 12+.

NymBrows is free and open source under GPL-3.0. It has no ads, no analytics and no NymBrows server.

## Screenshots

<!-- Put screenshots in docs/screenshots/ and reference them here, e.g.
<img src="docs/screenshots/home.png" width="240" alt="Home screen"> -->
_Screenshots coming soon._

## How it works

### Rendering engine

- Every tab is an Android System WebView, so pages render with the Chromium engine that Google updates on your phone.
- Background tabs are paused unless they play media, only the visible tab pre-renders, and JavaScript timers pause while the app is in the background.
- NymBrows sends the engine's real Android WebView user agent with its own, matching Client Hints (`Sec-CH-UA`, `navigator.userAgentData`), so the UA string, brands and version always agree. Only Google's sign-in pages get a Chrome-like UA (with matching Chrome client hints, same real version), because Google refuses embedded-browser sign-in; "Desktop site" uses a desktop UA. Where the WebView supports it, no `X-Requested-With` header is sent.
- **Trusted sites** are left untouched: no scripts are injected, nothing is blocked, JavaScript, DOM storage and third-party cookies stay on and OAuth pop-ups work. They are GitHub (including `githubassets.com`), the sign-in pages of Google, Microsoft, Apple, X, Facebook and Instagram, and captcha / bot-check providers (hCaptcha, reCAPTCHA, Arkose Labs / octocaptcha, Cloudflare challenges). Requests to those hosts are never blocked on any page.
- WebView remote debugging is off in release builds.

### Filter lists (NymShield)

- The ad and tracker blocker is built from **EasyList**, **EasyPrivacy** and **uBlock filters**; **AdGuard Base** can be switched on. A compiled copy ships inside the app.
- On first launch and then every 3 days (Android WorkManager; optionally only on Wi-Fi or unmetered networks), NymBrows downloads the official lists, compiles them into its own compact format and swaps them in without a restart. If an update fails, the current lists stay.
- **Network blocking:** each request is checked before it is sent. Host rules match the host and all its parent domains, path rules match parts of the URL, and a pop-up list stops ad pop-ups and redirects.
- **Cosmetic filtering:** generic element-hiding CSS, plus generic `#id` / `.class` rules applied only when that id or class actually appears on the page (a small page script reports them), plus per-site hiding rules with exceptions.
- **Your rules:** add your own filters (`||host^`, `@@||host^` exceptions, `||host/path`, URL parts, `host##selector`, `##selector`, `!` comments) or long-press an element and block it with the element picker. Shields can be turned off per site, and a block log shows what was blocked on the current page.

### Scriptlets

- Small scripts are injected at document start (before the page's own scripts run) when "Aggressive blocking" is on:
- **YouTube ads:** removes ad entries from YouTube's player and page data as it is parsed and hides ad slots; an ad that still plays is muted and sped up until its Skip button can be pressed. It does not rewrite network responses or seek inside the player.
- **YouTube support** (independent of the blocker): YouTube's translucent header and bottom bar are drawn solid, and if the player shows an error the page reloads once.
- **Pop-up guard:** `window.open` is allowed only right after a tap on a real link or button, and only for the same site or the tapped link; blocked calls get a dummy window so pages do not fall back to redirects. Push-notification prompts are answered "denied" and invisible full-screen click-catching overlays are removed.
- Other page scripts handle the privacy signals, the fingerprint shield, media detection, the page colour for the status bar, the translator and the element picker.

### Privacy shields

- Third-party cookies are blocked by default; you can block all cookies.
- Plain `http://` page loads are upgraded to `https://`.
- Do Not Track (`DNT: 1`) and Global Privacy Control (`Sec-GPC: 1`) are sent and exposed to page scripts.
- **Fingerprint protection** (per site exceptions possible): canvas and audio readouts get tiny per-session noise, WebGL reports a generic GPU, `hardwareConcurrency` and `deviceMemory` report 4, the Battery API is refused, plugin and MIME-type lists are empty and font probing only sees generic fonts.
- **Secure DNS:** the app's own connections (translation, media downloads, HLS, quality probes) can resolve names over DNS-over-HTTPS with Cloudflare, Google, Quad9 or AdGuard. Web pages themselves load through the WebView's normal networking.
- **Incognito tabs** keep no history; where the WebView supports profiles they run in a separate profile, and their data is cleared when the last incognito tab closes.
- **Data Vault:** incognito tabs, bookmarks, history, downloads and the playlist open only after fingerprint, face or screen-lock confirmation, and lock again when NymBrows leaves the screen. It is available when the phone has a screen lock.

### Download pipeline

- A page script finds video and audio elements and links to media files. NymBrows then checks each one's size and type without downloading it and shows them in a quality sheet (MP4 / WebM files and HLS variants, with size estimates).
- **Only the video that is playing:** once a video plays, the sheet and the player use that video only (the playing, visible `<video>`), not every stream the page loaded. For Instagram and Facebook, which stream video and audio as separate files, the page script learns which two files feed the playing video; the player plays them together and the download muxes them into one MP4.
- **Direct files** download with HTTP range requests, so they can pause, resume and retry.
- **HLS streams:** NymBrows parses the master and media playlists (qualities, segments, AES-128 keys, fMP4 init sections), downloads segments in parallel (4 by default), decrypts AES-128, then merges the segments and remuxes them, with a separate audio track if there is one, into a single regular MP4.
- Media downloads run in a foreground service with a progress notification, so they continue in the background. Other files go to the Downloads folder through Android's DownloadManager.
- **Playlist:** videos saved for offline viewing live in NymBrows' own storage.

### Player

- The built-in player uses Media3 ExoPlayer on a SurfaceView with a Compose interface, hardware decoders first, buffers tuned for a fast start without stalls, live keyframe scrubbing, audio focus handling and the screen kept on while playing. Rotation never recreates the player. Tap for controls, double-tap left/right to skip 10 s, drag sideways to seek, drag up/down on the left for brightness and on the right for volume, pinch to zoom (snaps to Fit / Fill).
- It remembers where you stopped, plays a playlist queue and offers quality, audio-track and subtitle choices when the stream has them. The ⋮ menu holds Download, playback speed and background play, in portrait and landscape.
- **Background play:** a MediaSession keeps playing with the screen off, with notification and lock-screen controls.
- **Picture-in-picture** (Android 8.0+) floats a video, and "Auto picture-in-picture" floats a fullscreen video when you leave the app. While a page video plays, a glass pill offers Save to Playlist, Download, Float and Fullscreen. It sits above the site's own bottom bar; long-press it to drag it anywhere (the spot is remembered).

### Translator fallback chain

- Services: **Microsoft Translator**, **Google Translate**, **Yandex Translate**, **LibreTranslate** (your own or a public instance, optional API key), **MyMemory**, and **offline ML Kit** after you download a language pack.
- Your chosen service is tried first, then Microsoft → Google → Yandex → LibreTranslate (if a URL is set) → offline (if packs are installed) → MyMemory. A service that failed in the last 3 minutes moves to the end of the line.
- Texts are sent in batches sized for each service and cached in memory. The page script replaces only text, so links, buttons and forms keep working; **bilingual view** puts the translation under each paragraph instead. New content is translated as it appears, and **Show original** switches back.
- Automatic translation per site or per language, a never-translate list, an offer-to-translate bar and translation of selected text are included.

### Links from other apps

- NymBrows can be your default browser and is a **Custom Tabs provider**. App logins and OAuth pages open in a compact tab inside the calling app's task and return you to the app when done.
- `intent://` links (with their fallback URL or the Play Store), `market:` and other app schemes, and app links of installed apps are handed to the right app, including after server redirects.

## Features

### Browsing

- Tabs with a tab switcher, background tabs and restore tabs on start
- Incognito tabs
- 8 search engines (Google, Bing, Yahoo, DuckDuckGo, Brave Search, Startpage, Ecosia, Yandex) or a custom one, with optional search suggestions
- Home page with shortcuts and site logos
- Reader mode with text size, serif font and theme options
- Find in page, Print / save as PDF, Share, Add to Home screen
- Desktop site (per tab or for all new tabs), text size 50–200 %, night mode for web pages, JavaScript switch, pull to refresh
- Bookmarks, history, downloads and playlist screens; clear browsing data (history, cookies, cache)
- Long-press menu: open in new / background / incognito tab, copy or share link, download link or image, search image with Google Lens, play in NymBrows player, float video
- Site permission prompts for location, camera and microphone
- Simple userscripts that run on matching sites

### Ad blocking and privacy

- Ad and tracker blocking from EasyList, EasyPrivacy and uBlock filters (AdGuard Base optional), updated every 3 days
- Cosmetic filtering ("Hide ad leftovers"), custom filter rules and element picker
- Aggressive blocking: YouTube ads, pop-ups, pop-unders, ad redirects, invisible overlays, notification prompts
- Per-site shield switch and block log
- Third-party cookie blocking, block all cookies, HTTPS upgrade, Do Not Track + Global Privacy Control
- Fingerprint protection
- Secure DNS (DNS-over-HTTPS) for the app's own connections
- Data Vault biometric / screen-lock protection

### Video and downloads

- Media detection on pages and a quality sheet with size estimates
- Own download manager: pause, resume, retry, background notification
- HLS downloads with parallel segments, AES-128 decryption and remux to MP4
- Playlist for offline viewing
- Built-in player with gestures, resume position, quality / audio / subtitle pickers
- Background playback with media notification and lock-screen controls
- Picture-in-picture and auto picture-in-picture (Android 8.0+)

### Translation

- Six services with automatic fallback, including offline translation
- In-place or bilingual view, live translation of new content
- Per-site and per-language auto-translate, never-translate sites, translate selected text

### Look and display

- Liquid-glass interface: Clear, Light frost and Frosted styles, glass intensity and corner radius
- Light, dark, system and AMOLED black themes, Material You colours or your own accent colour
- **Customization** (Settings): pure black websites (prefers a site's own dark mode, per-site exceptions), pure black browser UI, hide the N logo on the home page, show / hide and reset the floating video pill
- Toolbar at the top or bottom, hide toolbar on scroll, hide status bar
- Hide bars with a movable glass edge handle
- Status-bar strip in the page's own colour
- Refresh rate: Auto, Max, any rate your screen supports, or a custom value; FPS counter; pause blur while scrolling
- 8 app icons: Obsidian, Ivory, Midnight, Ember, Aurora, Jade, Linework, Oxblood

### System integration and updates

- Default browser and Custom Tabs provider (app logins return to the app)
- Built-in update checker with signature-verified installs

## Requirements and permissions

- Android 6.0 (API 23) or newer

### Permissions

| Permission | Why |
|---|---|
| Internet, network state | Load web pages; check that a network is available before the daily update check. |
| Location (fine and coarse) | Only when a website asks for your location and you allow it. |
| Camera, microphone, modify audio settings | Only when a website asks (for example a video call) and you allow it. |
| Notifications | Download progress and media playback controls. |
| Foreground service (media playback, data sync), wake lock | Keep background playback and downloads running. |
| Biometric | Unlock the Data Vault. |
| Install shortcut | Add to Home screen. |
| Storage (Android 9 and older only) | Save downloads to the public Downloads folder. |
| Request install packages | Install a NymBrows update after you tap Update now and confirm. |

## Install

1. Open the [latest release](https://github.com/ThePrime30/NymBrows/releases/latest) on GitHub.
2. Under **Assets**, download `NymBrows-v1.5.2.apk`.
3. Open the file on your phone. If Android asks, allow your browser or file manager to install apps.
4. Open NymBrows. Later versions arrive through the built-in update checker.

## Updates

- Once a day, when the app starts and a network is available, it makes one unauthenticated request to `api.github.com/repos/ThePrime30/NymBrows/releases/latest`. You can turn this off in Settings (**Auto-check for updates**) and check by hand with **Check for updates**.
- If the release is newer than the installed version, a dialog shows the version and the release notes with **Update now**, **Later** and **Skip this version**.
- **Update now** downloads the release's `.apk` with a progress bar. Before anything is installed, the app reads the downloaded file's signing certificate and compares it with its own. A file signed with any other key is deleted and refused.
- The verified APK is handed to Android's package installer. If Android asks, allow **Install unknown apps** for the app; when you come back, the installation continues. Your data is kept.
- Offline, or when GitHub limits requests, the automatic check stays silent and tries again on a later launch.

### Publishing a release (maintainers)

Tag releases `vX.Y.Z`, attach the signed `.apk` as a release asset, and optionally add these lines to the release notes:

- `versionCode: N`: a rebuilt release with the same version name counts as newer.
- `[critical]`: the update dialog cannot be dismissed.
- `min-supported: X.Y.Z`: installs older than X.Y.Z must update; newer installs may skip.

## Privacy

NymBrows has **no analytics, no advertising SDK, no account and no NymBrows server**. It does not collect or upload your browsing data.

Your history, bookmarks, tabs, downloads and settings stay on your phone.

NymBrows itself connects only to the sites you open and to these services, for the features listed:

- Filter-list updates: `easylist.to`, `ublockorigin.github.io` and, if enabled, `filters.adtidy.org`.
- Search suggestions: the search engine you chose (turn off in Settings › Search).
- Site logos: Google's favicon service (`www.google.com/s2/favicons`) and the site's own icon (turn off with "Show site logos").
- Translation: the page text goes to the translation service in use (none when you use offline translation).
- Secure DNS: the DNS-over-HTTPS provider you picked.
- Update check: `api.github.com` once a day (can be turned off), and GitHub for the APK when you tap Update now.

## FAQ

**Is NymBrows free?**  
Yes. It is free, has no ads and is open source under GPL-3.0.

**Is NymBrows on the Google Play Store?**  
No. Official builds are published only on GitHub Releases.

**How do I install it?**  
Download the APK from the latest GitHub release and open it on your phone. See *Install* above.

**How do updates work?**  
NymBrows checks GitHub once a day when it starts. It downloads an update only when you tap Update now and refuses any APK not signed with the official NymBrows key.

**Which engine does it use?**  
Android System WebView (Chromium). Keep "Android System WebView" updated for the latest engine and security fixes.

**Which Android versions are supported?**  
Android 6.0 and newer. Picture-in-picture needs Android 8.0, real glass blur needs Android 12.

**Does it block YouTube ads?**  
With Aggressive blocking on, NymBrows removes ads from YouTube's player data and skips ads that still play. Sites change often, so this is best-effort.

**Does Secure DNS cover web pages?**  
No. It covers NymBrows' own connections (translation, downloads, HLS, quality checks). Web pages use the WebView's networking; use Android's Private DNS setting for system-wide DNS-over-TLS.

**Why does Google sign-in sometimes still refuse?**  
Google may block embedded browsers. NymBrows shows a banner to sign in through the phone's Chrome or another full browser instead.

**Can I set it as my default browser?**  
Yes: Settings › General › Set as default browser.

**I built it myself and can't install over the official app.**  
Your build is signed with a different key. Uninstall the official app first (this deletes its data).

## Building from source

Requirements: JDK 17 and the Android SDK (platform 35). The Gradle wrapper downloads Gradle 8.11.1.

```sh
git clone https://github.com/ThePrime30/NymBrows.git
cd NymBrows
./gradlew assembleDebug            # debug APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest        # JVM unit tests
./gradlew lintRelease              # Android lint (NewApi is an error)
./gradlew assembleRelease          # release APK (unsigned unless you add your own key)
```

**Release signing keys are private and are not in this repository.** An APK you build is signed with your own key
(or the debug key), so it cannot update an official install: uninstall the official app first. To sign release builds
with your own key, create `keystore.properties` in the project root (it is git-ignored):

```properties
storeFile=/absolute/path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

or set `SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.
Without them, `assembleRelease` produces an unsigned APK.

On aarch64 Linux hosts, set `android.aapt2FromMavenOverride` to an arm64 `aapt2` in `~/.gradle/gradle.properties`.
GitHub Actions (`.github/workflows/build.yml`) runs the unit tests and builds a debug APK on every push.
### Filter lists

`app/src/main/assets/adblock/` is generated from EasyList and EasyPrivacy by `tools/build_filters.py`:

```sh
curl -O https://easylist.to/easylist/easylist.txt
curl -O https://easylist.to/easylist/easyprivacy.txt
python3 tools/build_filters.py easylist.txt easyprivacy.txt app/src/main/assets/adblock
```

EasyList / EasyPrivacy © The EasyList authors (GPLv3 / CC BY-SA 3.0). App icons are generated by `tools/icons/icons.py`.

## Contact

- Instagram: [@_vexo69](https://www.instagram.com/_vexo69/) for questions, feedback and bug reports
- X: [@xos71](https://x.com/xos71)
- Email: [xos71@hotmail.com](mailto:xos71@hotmail.com)
- Feedback & support (Telegram): https://t.me/+bIfZ6ErS90UwZjhl
- Bug reports and feature requests: [GitHub Issues](https://github.com/ThePrime30/NymBrows/issues)
- Website (source in `docs/`): https://theprime30.github.io/NymBrows/

## License

NymBrows is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License v3.0 as published by the Free Software Foundation. See [LICENSE](LICENSE). Copyright © 2026 ThePrime30.
