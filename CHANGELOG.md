# FermataX Changelog

## [2.2.1] - 2026-11-30

### Stremio Fixes & Improvements
- **Native Playback for "Play in External Player" (#37):** Intercepts Stremio Android `intent://` external-player links on hosted Stremio Web pages and plays the extracted stream directly in FermataX's native player (ExoPlayer/VLC), fixing missing audio on streams with **AC3 / EAC3** codecs unsupported by WebView.
- **Safe Stream URL & Local Server Handling:** Validates `http`/`https` stream links (`StremioExternalPlayerLink`), maps loopback hosts (`127.0.0.1`, `localhost`, `[::1]`) and Stremio local streaming server port `11470` to `http://`, preserves WHATWG path characters (`[]{}|`), and safely rejects unsafe schemes (`javascript:`, `file:`) or extraneous intent metadata.

### IPTV, Xtream & Stalker Improvements
- **Account Validation & Catalog Retention:** Xtream source checks now reject only invalid credentials, expired, or inactive accounts instead of failing when the first channel is slow/down or connection slots are temporarily busy. Changing a panel's scheme (`http` ↔ `https`) or port now preserves existing favorites and recents.
- **Timeshift & Catch-Up Accuracy:**
  - Xtream timeshift start timestamps now use the panel timezone from `server_info` instead of assuming UTC.
  - Resuming catch-up playback skips the partial-minute overlap (`getTimeShiftStart()`) so streams do not replay up to 59 seconds or drift ahead.
  - `"Watch from beginning"` plays the full programme and automatically continues into the next on-air programme with the same catch-up delay (falling back to live only when no next programme exists or catch-up is off); time-shifted live streams continue fetching subsequent spans until live or catch-up ends.
- **Stalker Performance, Memory & Redirects:**
  - Removed the global session lock bottleneck in Stalker requests so slow channel lists or EPG fetches no longer block `create_link` or other tasks, with isolated per-task cancellation.
  - Reduced Stalker JSON parser heap usage by keeping only the 67 fields actually used by parsers instead of building full nested maps on large channel lists.
  - Enabled cross-origin (`ANY_ORIGIN`) playback redirects for CDN streams and HLS segments while stripping portal `Cookie` (MAC login), `Authorization`, `Referer`, and `Origin` headers once redirects leave the portal origin.
  - Unified Xtream and Stalker HTTP handling (`TvHttp`) with manual `http` ↔ `https` redirects (up to 5 hops) and support for panel hostnames containing underscores.
- **EPG Updates:** Delayed XMLTV re-parsing now schedules subsequent updates on success and retries on failure; Xtream now-playing metadata automatically advances to the next programme when the current one ends.

### Playback, ExoPlayer, VLC & UI Fixes
- **VOD Seeking & Engine Routing:** Stalker movies/episodes and Xtream VOD bypass the time-shift `StreamEngine` so VOD streams resolve via `create_link` and seek with proper media durations instead of epoch time.
- **ExoPlayer Hardening:** Recognized query-parameter HLS URLs (`extension=` / `output=m3u8`), armed the prepare timeout watchdog for remote Stalker playback, enabled `http` ↔ `https` redirects in `DefaultHttpDataSource`, and added readable `PlaybackException` code names, HTTP status codes, and cause chains to diagnostic logs (without logging URLs).
- **VLC Start Offset:** Fixed VLC ignoring initial item seek offsets (timeshift gaps, cue tracks) by applying `pendingPosition` on the `Playing` event.
- **Forms & Error Messages:** URL preference fields now save when focus leaves the field as well as on Next/Done (keeping dialog OK buttons enabled when adding Xtream sources); `"Failed to play"` shows the item's display name instead of its internal media ID while keeping IDs in logs.

### Phone Apps Fixes
- **Android 17 Compatibility:** Phone Apps setup detects Developer options via `adbd` state when Android 17 hides `development_settings_enabled`/`adb_enabled` from third-party apps, restores the pairing code notification, and clarifies the hint across 9 languages.
- **Car Touch Scrolling:** Restamped Android Auto touch event timestamps onto the phone clock so scrollable lists in Phone Apps scroll smoothly even when the head unit clock runs ahead.

### What's New (xFermaTube Integration)
- **A/V Sync (YouTube, Web & Stremio):** Auto microphone sync, one-time camera calibration, inaudible sync tone for protected/DRM sites, `⏱` on-video delay overlay, and YouTube player menu options (`Subtitles`, `Audio track`, `Loop video`, `Sync test`).
- **Built-in Install Source Fix:** Two-tier self-reinstall (`com.android.vending` via system installer or Wireless Debugging sharing Phone Apps ADB pairing, Android 14+) accessible from Settings, Phone Apps settings, and Readiness checks.
- **Web Browser Upgrades:** Up to 8 tabs with `[N]` switcher, `Open pages` + `Bookmarks` start page, top-edge pull-down to restore the hidden bar, and in-page `<select>` modals on the car screen.
- **Car Display Anti-Freeze & Localization:** Keep-drawing frame tick to prevent freeze when locking the phone, car-DPI layout context wrapping, and updated translations across 8 additional languages (`de`, `es`, `it`, `pt`, `ru`, `tr`, `vi`, `zh-rTW`).

Get access & Install automatically: https://fermatax.download/ enter your Gmail -> pay -> receive the install link, automatically within minutes, no manual support needed. Payments via paypal (Ko-fi).

---

## [2.2] - 2026-11-13

What's New
- Phone Apps: Run any phone app directly on your car screen (gaming, manga, streaming).
  - No-Root (Android 13+): One-tap wireless pairing via notification (no PC needed).
  - Full Root Support: Works out of the box with KernelSU, APatch, and Magisk.
  - In-Car Controls: Dedicated 52dp flat bottom bar (Back, Drawer, Phone screen off).
  - Power Saving: Phone screen turns black/sleeps automatically while running on car.

Improvements & Fixes
- Unified Theme: Single theme setting for phone and car — no reload glitches when connecting.
- Resume Video Fix: Fixed blank screen when resuming recent videos from Glass dashboard.
- VLC Audio & Subtitles: Fixed missing audio and subtitle tracks on live IPTV streams.
- Faster Web Addons: Removed background overhead on TikTok; improved YouTube stability.
- Security & Privacy: Encrypted SMB/SFTP credentials; parking photos kept private.
- New Readiness Page: Reorganized into 4 clean groups with one-click fix shortcuts.

Get access & Install automatically: https://fermatax.download/ enter your Gmail -> pay -> receive the install link, automatically within minutes, no manual support needed. Payments via paypal (Ko-fi).

---

## [2.1.1] - 2026-11-06

What's New
- Speed limits & traffic lights (Glass, Android Auto): See speed limits, next traffic light distance, and road name on the Limits & Signals card. Data from OpenStreetMap downloads over Wi-Fi near your routes; can be turned off in settings.
- Road hazard alerts: Weather card now warns of ice, fog, heavy rain/snow, and strong gusts for the next 3 hours.
- Radio-Browser: More stations and countries, plus a Languages directory, Near you folder, search, and station logos.
- Weather or navigation: Switch between navigation and weather on the navigation card; your choice is remembered.
- Units: Choose km/h + °C or mph + °F.

Improvements & Fixes
- Speed card: Fixed speed display overflow on Full HD screens; larger corner icons.
- Trip: Pause/resume moved to the phone notification; tap trip figures to reset.
- Audiobookshelf: Improved server connection and offline progress sync; fixed some book list loading issues.D
- Find Car: Info card no longer squeezes the map in landscape.
- Diagnostics: Support export now includes phone temperature, battery, and charging state.
- Performance: Removed unused code and resources for a lighter app.
- Bug fixes: Fixed a bunch of bugs so the new ones can show up sooner. 🐛

Get access & Install automatically: https://fermatax.download/ enter your Gmail -> pay -> receive the install link, automatically within minutes, no manual support needed. Payments via paypal (Ko-fi).

---

## [2.1] - 2026-10-29

### What's New & Noteworthy
- **Independent car display (Root)**: Launch and interact with apps directly on your car screen using an independent virtual display, with navigation controls, on-screen keyboard, and automatic phone screen power management.
- **Glass theme (New)**: A frosted-glass look for Android Auto and phones, with a GPS speedometer, trip computer, hourly weather, custom shortcuts and its own Day/Night switch. Features translucent acrylic cards, responsive Bento dashboard layouts, and seamless theme switching.
- **Use your phone as a remote ("Open on Car")**: Skip tracks, Play/Pause, or pick content on your phone and send it to the car screen. Essential when the car display has no touch screen.
- **Car Finder**: A map, compass radar and a photo of your parking spot help you find your car in big parking lots, with full Day and Night mode support.
- **Smoother YouTube & Stremio**: More accurate seeking, fullscreen, steering wheel buttons and SponsorBlock, plus a better ad blocker. Stremio on Android Auto now has a dedicated on-screen Back button that takes you back to FermataX (both Classic and Glass themes).
- **More stable Android Auto**: Fewer crashes and smoother cable plug/unplug during playback. Video keeps playing when Maps covers the screen. Support for 9 languages: English, Vietnamese, Russian, Spanish, Portuguese, Traditional Chinese, Turkish, German, and Italian.
- **Easier setup & support**: All permissions in one checklist, brand-specific tips to keep the app running in the background, and a diagnostics export for support (no location or personal data).

### Streamlined & Optimized
- **Removed bulky features**: ChatGPT, Google Drive, Chromecast, and offline translation removed — the app is now significantly lighter, cleaner and starts faster.
- **Consolidated Themes & Languages**: 3 refined interfaces (Glassmorphism, Material You & Classic) and 9 languages.

---

### After Updating
1. Reconnect Android Auto once so your car recognizes the new version smoothly.
2. Try fullscreen YouTube and Car Finder right in your car.
3. Play your favorite songs and enjoy the ride!

---

> Get access & Install automatically: https://fermatax.download/ enter your Gmail → pay → receive the install link, automatically within minutes, no manual support needed. Payments via paypal (Ko-fi).
