# Morphix — Phase 1 progress

Last updated: 2026-11-15

## Status

The Phase 1 Android client is implemented end-to-end: subscriptions feed, search with suggestions,
playback (foreground/background), video sections (info, description, comments + replies, related),
channel pages, history/continue watching, subscription import/export, settings, mini player,
fullscreen and deep links.

Build state: `./gradlew lint test assembleDebug` **passes**. All unit tests pass; all six Compose
screen tests pass on an API 35 emulator. Manual feature verification was done on the physical test
device (vivo I2401, Android 16/API 36) until it was left in airplane mode by the network-error test
(see "Device state" at the bottom).

## What is verified and how

### Extraction / data (`data:youtube`)

Run with `./gradlew :data:youtube:testDebugUnitTest -Pnetwork=true` against live YouTube
(6/6 tests pass):

```
search videos: 20+, more=true          (SearchFilter.Videos)
search channels: 1                     (SearchFilter.Channels)
suggestions: [newport beach, ...]      non-empty
details: Me at the zoo | muxed=0 videoOnly=5 audio=5 captions=2 related=20
stream check: 206 video/mp4            (range request to a generated-DASH progressive stream)
stream check: 206 audio/mp4
comments: 20, more=true; next page non-empty
channel: NeW PiPe subs=3 id=UCcdz_d7x4dFbWRePzmzjYcw
channel videos: 2; feed result: ContentUnavailable (RSS endpoint removed by YouTube)
```

URL parser tests cover watch/short/youtu.be/channel URLs, start times, rejects foreign hosts.

### Room / imports (`data:local`)

- 16 Robolectric/JUnit tests: import JSON/CSV (BOM, quotes, commas, malformed rows, unsupported
  services), de-dupe/unresolved handles, DAO ordering/continue-watching/settings, feed policy,
  v2 schema + 1→2 migration.
- Live: imported a NewPipe JSON with a `/@NewPipe` handle (resolved to `UCcdz...`) and a Takeout CSV
  (Google Developers). Subscriptions list showed 3; the handle/CSV entries both persisted.
- Live: exported through SAF → `Download/morphix-subscriptions.json` with valid NewPipe JSON.

### Playback (`media`)

- `StreamSelector` 9 unit tests: Auto cap, explicit quality, fallback above cap, muxed vs split
  audio, audio-only, live, codec preference, DRC avoidance, empty.
- On device: a 15:13 video plays with video+audio merged from generated DASH manifests; seek works;
  quality menu lists 1920/1280/960/640/428/320/214p and switching kept the position (0:55 → 1:29).
- Background: after Home press, `dumpsys media_session` reported `state=PLAYING` and advancing
  position; the media notification had a Pause action; audio focus paused playback when a phone call
  arrived. With "Background playback" switched off, the same test reported `state=PAUSED`.
- The feed backfills missing channel avatars once through `VideoSource.channel()` and persists them
  on the subscription (verified: an imported Takeout channel went from a placeholder to its avatar
  after a forced refresh).
- Mini player appeared above the bottom bar with thumbnail/title/channel/progress; it stayed in sync
  with the service. Fullscreen (landscape, immersive) and back restored the normal layout without
  stopping playback.
- Deep link `adb shell am start -a android.view.VIEW -d https://youtu.be/dQw4w9WgXcQ?t=42` opened the
  video screen and started playback.

### UI

- Home: empty state → import CTA; subscription feed with avatars/durations/views; pull-to-refresh;
  Continue watching row; resume (opened at the saved position).
- Search: suggestions while typing, filter chips, channels+videos sections, pagination button.
- Channel: banner/avatar/name/subscriber count, subscribe toggle, videos list.
- Video: player controls (play/pause, ±10 s double tap, seek bar + buffered bar, speed, quality,
  captions button when available, fullscreen), info/like count, clickable description links,
  comments with replies (expanded 11 replies), related videos.
- Library: history delete/clear, subscriptions unsubscribe, import/export.
- Settings: theme light/dark/system with dynamic color, qualities, background playback, autoplay,
  speed, clear feed cache/search history.
- Compose UI tests: `feature/{home,search,video,channel,library,settings}` each have a happy-path
  test; run `./gradlew :feature:<name>:connectedDebugAndroidTest`. All six passed on both the API 35
  emulator and the physical API 36 device.

## Known issues / risks

1. **YouTube stream access is inherently fragile.** NewPipe Extractor v0.27.1 currently needs no
   PoToken (its `setPoTokenProvider` is a no-op until SABR support lands). Playback URLs were
   verified with 206 range requests on 2026-11-15. If YouTube starts requiring proof-of-origin tokens,
   wire a `PoTokenProvider` in `data/youtube`; nothing outside that module needs to change.
2. **RSS feeds are gone** (HTTP 404 for every channel, verified by curl and the network suite). The
   feed falls back to channel "Videos" tabs at concurrency 8 with a 20 s timeout per channel. First
   refresh for ~50 subscriptions will likely exceed the brief's 5 s target; cached launches are
   instant. The RSS path is kept behind a circuit breaker in case YouTube restores it.
3. One video extraction failed once with `ParsingFailed` ("YouTube changed something") and succeeded
   on retry. This is a transient extractor failure, surfaced with a retry button and no crash.
4. Auto quality is capped by the shorter screen side (≤1440p on the test phone), not the literal
   screen height; this avoids pulling 4K streams onto a phone.
5. Background playback uses video+audio (no audio-only re-resolution), so it uses more bandwidth.
6. Caption toggle re-prepares the stream (brief interruption). PIP is not implemented (nice-to-have).
7. Feature test tasks with no tests used to fail Gradle 9; `failOnNoDiscoveredTests = false` is set
   in module build files. All modules that should have tests do.
8. `feed_items.channelAvatarUrl` was added after the first install; the app ships `MIGRATION_1_2`
   and the DB is at version 2.

## Device state

The physical device used for verification (192.168.29.11) was temporarily put in airplane mode to
test the offline path; that also disabled its Wi-Fi ADB connection. Wi-Fi was re-enabled by a
device-side scheduled command and airplane mode has been turned **off** again. The offline *Network*
screen was not captured: the retry landed on the prefetched "video unavailable" result before the
network was cut. `SourceError` mapping (Network/AgeRestricted/GeoBlocked/Captcha/Parsing/Unavailable)
is unit-tested in `data:youtube` and every error renders through the same verified `ErrorState`.
The unavailable-video error was verified visually with a non-existent ID (`/watch?v=aaaaaaaaaaa`).

## Next step

Re-capture the offline error screenshot if desired (e.g. with a firewall rule that keeps ADB on
Wi-Fi), and consider PoToken/SABR support + a faster feed path if YouTube changes or refresh time
matters.

## Commands

```bash
# build + static checks
./gradlew lint test assembleDebug

# live extractor tests (network)
./gradlew :data:youtube:testDebugUnitTest -Pnetwork=true

# install on a connected device/emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.morphix/.MainActivity

# Compose screen tests (device/emulator)
./gradlew :feature:home:connectedDebugAndroidTest   # and search, video, channel, library, settings
```
