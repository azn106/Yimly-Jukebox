# Yimly Jukebox ↔ Yimzo end-to-end integration audit

**Audit date:** 2026-12-06  
**Reference application:** `RobinHORT/Yimly-Music` (read-only reference; not modified)  
**Android client:** `azn106/Yimly-Jukebox`  
**Backend:** `azn106/Yimzo`

## Purpose and boundary

Yimly Jukebox must preserve the useful music-library, playback, queue, playlist, lyrics and download experience of OG Yimly Music while using Yimzo as its only backend.

The Android client communicates with Yimzo over HTTPS API and authenticated media-stream requests. It must not connect directly to PostgreSQL, Redis, BullMQ or the audio-engine service. Source search found no PostgreSQL/JDBC/Redis client integration in the Android repository.

OG Yimly Music was inspected for behaviour and tests only. No files in that repository were changed.

## API contract audit

The active Android calls have matching Yimzo routes and compatible response/request shapes.

| Capability | Jukebox calls | Yimzo contract | Result |
|---|---|---|---|
| Authentication | `POST /api/auth/login`, `GET /api/auth/me`, `POST /api/auth/logout` | Login returns `{ user }` and sets `yimsta_token`; `/me` returns `{ user }`; logout revokes and clears the cookie | Matched |
| Catalogue | `GET /api/songs` with query/limit/offset and artist/album filters; `GET /api/songs/:id`; `GET /api/albums`; `GET /api/artists` | Paginated song DTOs and album/artist collections | Matched |
| Playback | `GET /api/songs/:id/audio?variant=original` or `variant=instrumental` | Authenticated audio stream route with range support | Matched |
| Song artwork | `GET /api/songs/:id/artwork` | Raw image response for saved/embedded song artwork | Matched |
| Playlists | `GET/POST /api/playlists`, `GET /api/playlists/:id`, `PATCH /api/playlists/:id`, `DELETE /api/playlists/:id` | Playlist collection, detail and CRUD | Matched |
| Playlist songs | `POST /api/playlists/:id/songs`, `DELETE /api/playlists/:id/songs/:songId` | Song membership add/remove | Matched |
| Playlist artwork | `POST /api/playlists/:id/cover`, `DELETE /api/playlists/:id/cover` | Upload/remove playlist cover; detail returns relative cover route | Matched |
| Playlist sharing | `POST /api/playlists/:id/share`, `GET /api/users/lookup?username=...` | Share by user ID list; detail includes `sharedUsers` and `sharedUserIds` | Matched for view-only sharing |
| Favourites | `GET /api/favorites`, `POST /api/favorites/:songId`, `DELETE /api/favorites/:songId` | Favourite song ID list and add/remove routes | Matched |
| Lyrics | `GET /api/songs/:id/lyrics`, `PUT /api/songs/:id/lyrics`, `DELETE /api/songs/:id/lrc` | Lyrics DTO, format-aware save, LRC deletion alias | Matched |
| Lyrics offsets | `PUT /api/songs/:id/lyrics/offset` | Format-aware LRC/eLRC offset update | Matched |
| Downloads | `POST /api/downloader/resolve`, `POST /api/downloader/jobs`, `GET /api/downloader/jobs`, `DELETE /api/downloader/jobs/:jobId` | Resolve, create/list and cancel download jobs | Matched |
| Song deletion | `DELETE /api/songs/:id` | Authenticated admin-only non-destructive soft delete | Matched |

### Deliberate contract differences from OG

- Jukebox does not call the old `/api/search` route. It searches the locally synced catalogue and uses Yimzo's downloader resolver for external tracks.
- Playlist detail returns songs and shared users in one response, so Jukebox does not need separate `/collaborators` routes.
- Jukebox creates downloads through `POST /api/downloader/jobs` and cancels through `DELETE /api/downloader/jobs/:jobId`; it does not call OG's old downloader start/retry endpoints.
- Jukebox streams with authenticated `variant=original|instrumental` URLs. Its declared stream-ticket method is not used.
- Karaoke room/session APIs are not called by Jukebox; this is the music client, not the OG karaoke-room client.

## Behavioural parity review

A direct source comparison against OG found these important user-experience files are byte-for-byte identical:

- `PlaybackQueueManager.kt`
- `YimlySessionCallback.kt`
- `YimlyPlaybackService.kt`
- `PlaybackClient.kt`
- `PlaybackSnapshotRepository.kt`
- `LyricsView.kt`
- `FullscreenLyricsDialog.kt`
- `SettingsScreen.kt`

`PlaylistDetailScreen.kt` differs only in the sharing-permission choice: OG offers View Only / Can Edit, while Jukebox currently explains that shared users are view-only.

| Area | Audit result |
|---|---|
| Login/session restore/logout | Cookie capture plus bearer/cookie requests are implemented; OG auth/streaming regression tests are now included |
| Library/catalogue sync | Paginated catalogue sync and local Room-backed browsing are implemented |
| Search | Local catalogue matching plus external track resolution; no unsupported server search endpoint |
| Playback | Media3/ExoPlayer uses the shared authenticated OkHttp client |
| Queue | Production `PlaybackQueueManager.kt` is byte-for-byte identical to the OG reference version |
| Original/instrumental selection | Fixed to use each catalogue entry's primary audio variant without changing the global instrumental toggle |
| Background playback | Existing Media3 service/session path retained; not yet physically device-tested |
| Artwork | Song, album, artist and playlist routes use the configured Yimzo server; embedded MP3 artwork import is regression-tested |
| Lyrics | LRC/eLRC parser, display, format selection and per-song offsets have regression coverage |
| Favourites | API-backed favourite IDs are reconciled into local song state |
| Playlists | CRUD, song membership, covers, public flag and view-only sharing are wired |
| Downloads | Resolve/create/list/cancel are wired; failed tracks now get one retry using a fresh Yimzo job |
| Song/lyrics deletion | Admin song soft-delete and lyrics deletion are wired; backend preserves audio/instrumental media |

## Fixes merged during this audit

### Yimzo

- **PR #12** — embedded MP3 artwork extraction/storage regression test. Merge commit `ebf2a87`.
- **PR #13** — playlist-detail song DTOs now receive the same instrumental-availability enrichment as the main catalogue. Merge commit `640b115`.

### Yimly Jukebox

- **PR #10** — keep raw relative artwork routes in Room so changing the configured server does not retain old absolute image URLs. Merge commit `96252f0`.
- **PR #12** — port stable OG playback queue, lyrics, snapshot, Compose UI and authenticated-streaming regression suites. Merge commit `f2ca065`.
- **PR #13** — prefer album artwork before artist artwork. Merge commit `e907214`.
- **PR #14** — use the primary audio variant represented by each instrumental catalogue entry while preserving the global toggle. Merge commit `c90345e`.
- **PR #15** — retry a failed download once by creating a fresh Yimzo job; cancellation during retry is carried to the replacement job. Merge commit `d8ef434`.
- **PR #16** — refresh remembered playlist-cover URLs when the configured server changes and use resolved song/album/artist artwork in automatic playlist collages. Merge commit `f3e24ae`.

## Test and build evidence

- Yimzo main CI passed after the playlist instrumental-availability fix. Its CI includes workspace build/typecheck and backend regression/integration suites.
- Jukebox CI passed for the artwork, instrumental variant, downloader retry and expanded regression-test changes.
- Jukebox CI runs `testDebugUnitTest` and `assembleDebug`, and uploads a debug APK.
- The Android test suite now includes queue-state/policy, LRC/eLRC, continuous lyrics, playback snapshot, Compose UI and authenticated-streaming/server-switching coverage.
- One imported OG Media3 scheduler test file was not retained: its test-scheduler assumptions produced uncompleted-coroutine failures in this project. The production queue manager itself is identical to OG; stable queue-state and queue-policy suites remain.
- Jukebox still has fewer specialized test files than OG. In particular, not every OG Media3 recovery, codec-reclaim and Android Auto scenario has been ported.

## Remaining gaps and verification limits

1. **Playlist editor permissions:** OG supports view/edit collaborator permissions. Yimzo/Jukebox currently support view-only sharing, and the Jukebox UI says so. Adding editor permissions requires an agreed backend data/API change and corresponding UI work; it is not silently represented as supported.
2. **Real device/live deployment:** GitHub CI does not prove login, artwork download, audio range streaming, background playback, notifications or download completion against the live Yimzo deployment on a physical Android device. Those checks remain NOT TESTED here.
3. **Artwork format breadth:** the embedded-artwork regression fixture currently exercises MP3. FLAC/M4A embedded-cover extraction should receive dedicated fixtures if those formats are part of the production library.
4. **Download process-death recovery:** active download polling is held in ViewModel memory. A forced Android process death can outlive the local polling coroutine; automatic reattachment to an already-running Yimzo job after process restart is not yet implemented.
5. **Instrumented Android tests:** CI currently runs JVM/Robolectric unit tests and APK assembly, not a connected emulator/device test suite.

## Acceptance status

- Active Jukebox-to-Yimzo API contracts: **PASS (source-level audit)**
- Core playback/queue implementation parity: **PASS at source level; selected regressions tested**
- Artwork URL/fallback fixes: **PASS in CI**
- Playlist instrumental availability: **PASS in Yimzo CI**
- Downloader retry/cancellation implementation: **PASS in Jukebox CI**
- Live production end-to-end and physical-device behaviour: **NOT TESTED**
- Playlist editor-permission parity: **NOT IMPLEMENTED**
