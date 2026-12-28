# Changelog

All notable changes to NymBrows. Versions follow `MAJOR.MINOR.PATCH`; tags are `vX.Y.Z`.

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
