# Changelog

All notable changes to NymBrows. Versions follow `MAJOR.MINOR.PATCH`; tags are `vX.Y.Z`.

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
