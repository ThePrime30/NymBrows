# Changelog

All notable changes to NymBrows. Versions follow `MAJOR.MINOR.PATCH`; tags are `vX.Y.Z`.

## [1.5.5] - 2027-01-01 (versionCode 16; replaces versionCode 15) - Glass crash fix
### Fixed
- The app no longer closes by itself when a web page is open (or after browsing a while) with Settings › Glass
  style set to "Light frost" or "Frosted" (reported on a Redmi 15C, HyperOS / Android 16, MediaTek / Mali GPU).
  The live WebView was the source of the Haze backdrop blur: every frame its GPU draw functor was recorded a
  second time into an off-screen layer and blurred with RenderEffect, which crashed the render thread (a native
  crash, no Java exception) on some GPUs. A web page is now never a blur source. On web pages the toolbars,
  media pills and sheets use the tinted glass (the same look as when blur is paused while scrolling); real blur
  stays on the home page. "Clear" is unchanged. The page host is outside the blur layer, so switching between
  the home page and a web page never moves, resizes or re-attaches the page.
### Added
- Settings › About › View crash log: shows the saved crash log (uncaught Java exceptions, plus Android's record of
  native crashes and WebView renderer exits on Android 11+) with Share and Clear. It stays in the app's private
  storage; nothing is sent unless you share it.

## [1.5.4] - 2026-12-30 (versionCode 15; replaces versionCode 14) - Google Search
### Fixed
- Google Search no longer keeps showing "Our systems have detected unusual traffic… I'm not a robot". Since
  1.5.3 every page was sent a "Google Chrome" identity (Chrome Mobile UA, "Google Chrome" Sec-CH-UA brands,
  model "K") from an engine that is an Android WebView, and Google's pages also got NymBrows' API-patching
  scripts (canvas / WebGL / audio fingerprint noise, navigator overrides, fetch / XHR / history / window.open
  hooks). Google's bot check read that as automation. On Google's own sites (google.com and its country
  domains, consent, news …) NymBrows now behaves like a stock WebView: the engine's real UA and Client Hints,
  no API-patching scripts, and no request blocking on their pages. Google's "unusual traffic" page itself and
  reCAPTCHA are trusted (nothing injected or blocked). Back / forward apply the right identity before the page
  is requested. Google sign-in, YouTube's identity, the sticky player keeper and YouTube ad pruning are
  unchanged; the YouTube ad scriptlet now also checks that it runs on YouTube before it hooks anything.

## [1.5.3] - 2026-12-29 (versionCode 14; replaces versionCode 13) - WebView compatibility
### Fixed (versionCode 14)
- YouTube player no longer disappears when you scroll a watch page: m.youtube.com pins its player at the top only
  while its own check says the player is shorter than 60 % of the window, and it re-checks only when one of its
  inputs changes. When that check ran while the player still had its fullscreen size (leaving fullscreen in the
  WebView, or the screen turning back from landscape), YouTube unpinned the player and never pinned it again, so
  it scrolled away and the top of the screen showed the feed. NymBrows now re-applies YouTube's own rule once the
  layout has settled (after fullscreen, resize, rotation, navigation, and when a scroll starts): on a portrait
  watch page with the sticky player enabled, outside fullscreen, it restores YouTube's own "sticky-player" state.
  It never changes sizes or styles, and in landscape the player still scrolls with the page as in Chrome. The
  YouTube support script also can no longer stop early when it runs before the page has an <html> element.
- YouTube ads are blocked again, the way uBlock Origin does it, without touching playback: ad data is removed
  from YouTube's own responses before the page and player read them (JSON.parse, fetch json/text and XHR
  responses of youtubei player / next / browse / search / reel requests, and the initial page data): adPlacements,
  playerAds, adSlots and adBreakHeartbeatParams (also inside playerResponse), and promoted / ad-slot / in-feed /
  statement-banner / search-ad renderers in feeds, watch-next lists and search. A response without ads is
  returned exactly as received; a pruned one stays valid JSON (YouTube's ")]}'" prefix kept), and no body is
  ever emptied. Leftover ad slots are hidden with ad-only CSS that can never match the player or its container.
  Nothing is blocked on the network on YouTube (youtubei, googlevideo, ytimg and ad requests all pass), there
  are no speed-ups, no seeking and no play() calls; the only fallback is pressing YouTube's own Skip button
  when the player is in its ad state. Runs with "Aggressive blocking" (on by default) and respects the YouTube
  shield switch. Ad blocking on all other sites is unchanged.
- Android treats NymBrows as a full browser: besides http/https links, the default-browser role and the Custom
  Tabs service (already there), it now also opens web links sent with a MIME type (text/html, text/plain,
  application/xhtml+xml), local HTML / XHTML documents from file managers and other apps (copied into
  NymBrows' private storage and opened from there), system search requests (ACTION_SEARCH) and "Search with
  NymBrows" in the text-selection menu (PROCESS_TEXT). Settings › General › Set as default browser now says when
  NymBrows already is the default browser.

### Fixed (versionCode 13)
- Startup crash loop (screen jumping, then the app closing within seconds of start, every start, on HyperOS /
  Android 16): the refresh rate is now asked for once per window and only when the choice changes (it was
  re-applied on every resume, and on screens that list several modes at the same rate it could pick a different
  twin mode than the current one); the status bar is hidden or shown only when it is not already in that state,
  and the re-hide after a focus change is debounced; the system bar icon colours are only updated when they
  change; the bottom spacer for the floating bar is added or removed at most 3 times per page and its height is
  only written when it changes. Safe Browsing is enabled once per WebView, before its first page, instead of on
  every settings change. "Max available" stays the default refresh rate.
- Crash-loop safe start: after a native crash (or a WebView renderer exit that took the app down) within 30 s of
  start, the next start opens a new tab instead of your tabs, uses the system refresh rate for that session,
  skips the incognito profile and Safe Browsing setup, and says so with a short notice that offers "Restore tabs"
  (they come back unloaded). Your tabs stay saved meanwhile. Two clean starts end safe mode.
- YouTube "Something went wrong" a few minutes into a video: nothing on a YouTube page is intercepted or blocked
  any more (ad, stats and ad-break requests the player waits for were answered with an empty response), requests
  to YouTube and Google video hosts are never blocked on any site, the YouTube ad scriptlet is gone (it rewrote the
  player's data and sped up its ads), the fingerprint shield and video ad skip never run on YouTube, and the
  "never resume a video I paused" guard only acts on a pause that follows a real tap or key (a scroll no longer
  counts) and never on YouTube's own pauses. Without Client Hints support (WebView compatibility mode) pages get the
  engine's own user agent, so the user agent and Sec-CH-UA always name the same browser and version; X-Requested-With
  is sent to no site in every mode. YouTube's "Open app" prompts stay hidden; YouTube is still only played by its own
  page player.
- WebView 160 compatibility: the app could close right after a page loaded with the newest Android System
  WebView (160.x). The user agent and its Client Hints (user-agent metadata) are no longer re-applied on every
  navigation, only when the UA profile changes. Plus 7 more fixes from the audit: the incognito WebView profile
  is now set before any other call on a new WebView; document-start script handlers are never called after
  their WebView was destroyed (crashed tab / theme rebuild) and their origin rules are validated and
  de-duplicated; renderer priority is set only when it changes and is never waived; every evaluateJavascript
  goes through a guard (no destroyed WebView, no oversized script, callback errors caught); Safe Browsing is
  enabled through androidx.webkit behind its feature check; the reader view's WebView is destroyed when the
  reader closes; the incognito profile is deleted only once no incognito WebView is left.
- Crash hardening: WebView callbacks, page-bridge calls, saved settings and startup steps are guarded, a crashed
  page renderer is handled instead of taking the whole app down, and a page that keeps crashing is not reloaded
  in a loop.
- YouTube sees a normal browser: the default user agent is a clean Chrome Mobile UA (no "; wv", no
  "Version/4.0") with the WebView's Chrome major version and matching Client Hints, X-Requested-With is sent to no
  site, YouTube's "Open app" / "Open in YouTube app" prompts are hidden, and an intent:// or vnd.youtube: jump that
  YouTube triggers without a tap is never followed.
- Strict video targeting: Download, Save to Playlist, Float and Fullscreen use only the video you tapped or the
  one clearly on screen. When two videos are equally visible, or a stream can't be matched to the video for sure,
  NymBrows says it couldn't detect the video instead of guessing.
### Added
- Readable native crash log: Android's tombstone is decoded (signal, fault address, abort message, causes, the
  crashing thread's full backtrace with offsets, libraries and build IDs, Chromium's last log lines, and the
  other threads' names) instead of raw bytes, kept below 15 KB, and shared as a .txt file attachment.
- Breadcrumbs: the last 60 app steps with millisecond timestamps (activity lifecycle, tab restore, WebView
  create / load / page start / finish, script injections, refresh-rate applies, status bar changes, orientation,
  window size and inset changes, renderer exits) are kept in a small memory-mapped file that survives a native
  crash, and are part of the crash log.
- Automatic WebView compatibility mode (Settings › About): turns on by itself after a native crash, a crash
  within 60 s of start or a WebView renderer exit, and uses only basic WebView features (no profiles, no
  document-start scripts, no renderer priority, no Client Hints overrides). It turns off by itself after a
  WebView update.
- Exit-reason crash log: Android's own exit reasons (ApplicationExitInfo, Android 11+) for the last 3 exits, with
  the native tombstone / ANR trace (capped at 64 KB) for crashes the Java handler never sees. Every log names the
  WebView package and version. The next launch after a crash offers "Share crash log"; it is also in
  Settings › About.
- YouTube fullscreen: the first tap on fullscreen works, wide videos turn to landscape, and a small overlay
  (Lock, Rotate, Float) appears; Lock blocks every touch on the video until you unlock it.
### Changed
- Pure black (AMOLED) websites: near-black grey surfaces (neutral greys up to #363636) become black on all search
  engines, so Google's #303134 search box turns black too.
- Video ad skip is on by default.
- Smoother scrolling.
- The highest refresh rate the screen offers is used by default (at the current resolution).
- Empty-state text in Playlist, Downloads, History and Bookmarks is centered and padded.

## [1.5.5] - 2026-12-29 (versionCode 11)
### Fixed
- The app could close by itself right after the first page loaded. WebView callbacks and page-bridge calls now
  accept null values and are guarded, a crashed page renderer is handled instead of taking the whole app down
  (and a page that keeps crashing is not reloaded in a loop), a saved setting of the wrong type falls back to its
  default, and the startup steps are guarded. If the app did crash, the next launch restores tabs without loading
  them and opens a new tab (safe start), so you can get in and share the log.
### Added
- Crash log: a crash writes its stack trace, app/Android/WebView versions and recent caught errors to a file, and
  the next launch offers "Share crash log". It is also in Settings › About.
### Changed
- Empty-state text in Playlist, Downloads, History and Bookmarks is centered and padded.

## [1.5.4] - 2026-12-29 (versionCode 10)
### Fixed
- Fullscreen videos (YouTube and every other site) turn to landscape when the video is wider than tall; portrait
  videos and Shorts stay portrait. The system bars stay hidden (swipe to show them briefly) and the previous
  orientation and bars come back when fullscreen ends.
### Added
- Settings › Customization › Auto-rotate fullscreen video (on by default).

## [1.5.3] - 2026-12-29 (versionCode 9)
### Fixed
- Instagram / Facebook reels: Download, Save to Playlist, Float and Fullscreen now use the video that is on screen.
  At the moment of the tap NymBrows measures every `<video>` and picks the one with the largest visible area (at
  least 50 % visible, not hidden or covered), preferring one that is playing and moving. Its file is taken from
  what feeds that exact element (its own MediaSource, including streamed and copied responses) or, failing that,
  from a unique match of the reel's Meta asset id and duration, never from "the newest file fetched" (which was
  usually the next, preloaded reel). Audio is paired by the same asset id. If it can't be told for sure, NymBrows
  says "Couldn't detect this video, play it for a second and try again". The cached video is reset on every
  reel / page change.
- Instagram reel → player opens the exact reel on screen and starts from the page's current position.
- YouTube pause needed several taps: nothing NymBrows injects calls `play()` / `load()` or seeks a content video any
  more; the ad scriptlet only touches the player that is in its ad state (and restores it exactly); the error
  watchdog only reloads for an error that stays visible while nothing plays; the page-fullscreen helper no longer
  calls `play()`. A guard on YouTube refuses any `play()` on a video the user just paused until the user touches
  the page again. YouTube's own long press (2x speed) is no longer taken by NymBrows' video menu.
- The video pill only takes touches inside its own bounds. On YouTube it shows Float and Fullscreen only and docks
  top-right, clear of the video's centre (its own remembered position). On Instagram / Facebook it is compact and
  sits on the right above the like / comment column and the bottom bar. The new default applies once to everyone.
- The player opens inside NymBrows' own task (one card in Recents). Back returns to the page; a player that floated
  (picture-in-picture) returns to the browser when closed or expanded. A new video replaces a floating one.
### Added
- New download sheet: the one video on screen with a frame and its duration, an editable title (the file name),
  qualities as radio rows (resolution label, size, dimensions, bitrate, codec; video + audio first, audio only
  last), Files (Download/NymBrows or any folder you pick) or Private (inside NymBrows, behind the Data Vault),
  Add to Playlist, and one Download button. The player's ⋮ › Download opens the same sheet.
- Player options sheet (⋮): subtitles, quality chips from the stream (2160p…), playback speed, repeat (off / one),
  sleep timer (15 / 30 / 45 / 60 min or end of video), background play and Download. New bottom row: touch lock,
  rotate, rotation lock, aspect (Fit / Fill / Zoom), audio only and picture-in-picture.
- Pre-roll video-ad skipping on other video sites (with Aggressive blocking, never on YouTube or sign-in sites):
  VAST / VMAP ad tags, IMA ad requests and common video-ad servers are blocked, and a light script presses a
  visible "Skip ad" in an ad player or ends a short recognised ad. It never touches a paused video or a video
  outside an ad player. Switch per site in the shield panel ("Skip video ads").
- Faster downloads: direct files download over up to 16 parallel HTTP Range connections (default 8, Settings ›
  Media & player), straight into one file, with pause / resume per part; single connection when a server does not
  allow ranges or refuses parallel requests. HLS downloads use 8 parallel segments by default (1–16). One shared
  HTTP/2 connection pool and 256 KB buffers; progress updates 4 times a second.

## [1.5.2] - 2026-12-28 (versionCode 8)
### Fixed
- YouTube "Something went wrong. Refresh or try again later": NymBrows sent a Chrome user agent that did not match
  the WebView engine behind it, and YouTube cut such players off. Pages now get the engine's real WebView user agent
  with its own matching Client Hints (`Sec-CH-UA`, `navigator.userAgentData`). Google sign-in keeps a Chrome-like UA
  (consistent brands and the same real version); YouTube embed errors 101 / 150 / 152 / 153 fall back to the
  desktop UA once. If the YouTube player still shows an error, the page reloads once.
- Gentler YouTube ad scriptlet: no more rewriting of YouTube's network responses, no seeking inside the player, no
  page-wide MutationObserver; playback-tracking requests are no longer blocked.
- GitHub sign-in "Access is temporarily restricted - We detected unusual activity": besides the consistent user
  agent, a new trusted-sites list (GitHub and `githubassets.com`, Google / Microsoft / Apple / X / Facebook /
  Instagram sign-in, hCaptcha, reCAPTCHA, Arkose Labs / octocaptcha, Cloudflare challenges) gets no blocking and no
  injected scripts at all (no fingerprint or navigator overrides), with JavaScript, DOM storage and third-party
  cookies on. Requests to these hosts are never blocked on other pages either. WebView debugging stays off in release.
- YouTube's header no longer turns blank or see-through while scrolling: its translucent top and bottom bars are
  drawn solid, and the status-bar colour only follows solid page colours. The page never moves or resizes while
  scrolling; the bars float over it.
- Instagram / Facebook videos play with sound in the NymBrows player: the separate video-only and audio-only
  streams are paired and played together (Media3 MergingMediaSource), and downloads mux both into one MP4.
- The download sheet and the player show only the video that is playing (the visible, playing `<video>`) and its
  audio, instead of every stream the page loaded.
- Landscape: the player and the download sheet lay out correctly in both orientations.
### Added
- Settings › Customization: Pure black websites (off by default; uses a site's own dark mode first, per-site
  exceptions, plus ⋯ › Pure black on this site), Pure black browser UI, Hide N logo on home page, Floating video
  pill on / off and Reset video pill position.
- Floating video pill: sits higher by default so it clears a site's bottom navigation (Instagram), long-press and
  drag to move it, position remembered; a small × hides it on the current page.
- Player ⋮ menu with Download (video + audio), playback speed, background play, and audio / subtitle tracks in portrait.
### Changed
- Smoother player: SurfaceView-based PlayerView, hardware decoders first with decoder fallback, tuned buffers for a
  fast start without stalls, live keyframe scrubbing with an exact final seek, audio focus handling, screen kept on
  while playing, rotation without recreating the player.
- Smoother YouTube / Instagram / Facebook: the visible tab's renderer gets top priority, the generic cosmetic-filter
  DOM scanner is skipped on these single-page apps, and the media watcher uses no observers or timers.

## [1.5.1] - 2026-12-28 (versionCode 7)
### Added
- Update checker: once a day on launch (only when online), NymBrows asks GitHub for the latest release and offers
  it with the release notes. "Update now" downloads the APK with progress, verifies that it is signed with the same
  certificate as the installed app, then opens the system installer (asks for "Install unknown apps" if needed and
  continues when you come back). "Later" and "Skip this version"; releases marked `[critical]` or below
  `min-supported` cannot be dismissed.
- Settings › About: "Check for updates" and an "Auto-check for updates" switch (on by default).
### Changed
- Open-source release under GPL-3.0. Release signing is read from `keystore.properties` or environment variables;
  a plain clone builds unsigned / debug APKs.
- New permission: `REQUEST_INSTALL_PACKAGES` (only used to install NymBrows updates you confirm).

## [1.5] (versionCode 6)
- App logins through NymBrows as default browser / Custom Tabs provider (compact login tab that returns to the app).
- Sign-in pages are left alone (no injected scripts or blocking); Google sign-in fixes with a system-browser fallback.
- Liquid-glass video pill; refresh-rate control and FPS counter; hide bars with an edge handle.
- Faster tabs (background tabs paused, baseline profile, R8 full mode).
- minSdk lowered from 26 to 23 (Android 6.0+); new icon and 8 alternate app icons; Telegram community row.

## [1.4]
- Edge-to-edge pages with page-coloured status bar.
- Built-in translator (Microsoft / Google / Yandex / LibreTranslate / MyMemory / offline ML Kit).
- Video toolbar, quality sheet, own download manager (HLS, AES-128, remux to MP4), playlist.
- Player with background playback, resume position, PiP.
- Fingerprint protection, Secure DNS, Data Vault, block log, custom filter rules, element picker, userscripts.

## [1.3], [1.2], [1.1], [1.0]
- Earlier releases (published before the source was open).
