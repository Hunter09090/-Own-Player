# Own Player — Ultimate Edition Roadmap

**Product goal:** Ultimate Edition  
**Priority model:** Balanced (playback, library, privacy, usability, and performance advance together)  
**Platform:** Android, Kotlin, Jetpack Compose, AndroidX Media3  
**Baseline audited:** 2026-12-06

## Product principles
- Offline-first; local media remains on the device unless the user explicitly exports or streams it.
- No feature is complete merely because a button or screen exists: behavior, permissions, lifecycle, error states, and build must be checked.
- Prefer Android system APIs and scoped access over broad storage permissions.
- Keep playback reliable while adding library and privacy features.
- Be explicit about data-loss risks, especially for encrypted Vault content.

## Release roadmap

### Phase 0 — Stabilization and architecture
- [x] Audit current repository and identify existing functionality.
- [x] Document architecture and release gates.
- [ ] Disable incompatible automatic cloud backup for Keystore-bound Vault data.
- [ ] Harden Vault import/export against partial files and failed streams.
- [ ] Add automated tests for metadata storage, media sorting, and Vault stream handling.
- [ ] Split the large activity/composable into feature-focused components.

### Phase 1 — Unified media library
- [x] Music, video, and picture MediaStore queries.
- [x] Favorites, recent history, playlists, and search (current implementation).
- [x] Video sort and grid/list toggle (current implementation).
- [ ] Add album/artist/genre/folder views for music.
- [ ] Add picture albums/folders and image viewer.
- [ ] Add file metadata, robust empty/permission-denied states, and refresh lifecycle.
- [ ] Add library filters, consistent sorting, and persistent view preferences.

### Phase 2 — Playback experience
- [x] Media3 playback service and background audio session.
- [x] Basic resume position, shuffle/repeat, sleep timer, subtitle picker, audio track picker, PiP entry point.
- [x] Video gestures, configurable seek interval, auto-next, and playback speed hold (current implementation).
- [ ] Verify seek-bar and controller touch behavior on physical devices.
- [ ] Add playback speed selector (0.25×–4×), frame/fit controls, and playback queue.
- [ ] Improve subtitle format detection, selection, and error feedback.
- [ ] Add music queue, album art, lock-screen metadata, and headset behavior.
- [ ] Add gapless/crossfade only where supported and tested.

### Phase 3 — Pictures and file management
- [ ] Full-screen image viewer with pinch zoom and swipe navigation.
- [ ] Albums/folders, slideshow, favorites, share, rename, delete, and metadata.
- [ ] File browser using Storage Access Framework.
- [ ] Copy/move/rename/delete with conflict handling and progress.
- [ ] ZIP/Unzip and storage usage summary.

### Phase 4 — Private Vault
- [x] AES-GCM encryption backed by Android Keystore (initial implementation).
- [ ] PIN setup, verification, throttling, and auto-lock.
- [ ] Biometric unlock with device credential fallback.
- [ ] Original filename/type metadata stored safely inside encrypted content.
- [ ] Atomic import, authenticated export, and secure deletion limitations explained.
- [ ] Encrypted backup/restore with explicit recovery-key strategy.
- [ ] Clear warning: uninstall/data clear or loss of Keystore key can make Vault data unrecoverable.

### Phase 5 — Audio tools and personalization
- [x] System equalizer entry point and basic service effects (device-dependent).
- [ ] In-app equalizer UI with bands/presets and capability checks.
- [ ] Bass/virtualizer controls with device capability checks.
- [ ] Dark/light themes, accent colors, language resources (Bangla/English).
- [ ] Home screen layout, accessibility, landscape and large-screen polish.

### Phase 6 — Advanced connectivity
- [ ] Cast/Chromecast and DLNA after dependency/device validation.
- [ ] Network playback and SMB browsing with explicit credentials and permission handling.
- [ ] Metadata/subtitle discovery with privacy-preserving opt-in.
- [ ] Widgets and Android Auto where platform policy and device support allow.

### Phase 7 — Release hardening
- [ ] Unit/instrumentation tests and static analysis.
- [ ] Android 8–15 compatibility matrix (including Android 14 target device).
- [ ] Permission denial, revoked permission, empty library, corrupt media, low storage, and process-death tests.
- [ ] Battery/background playback and notification behavior tests.
- [ ] Vault threat review and backup/restore test.
- [ ] Final signed/reproducible APK build, artifact verification, and release notes.

## Definition of done
A feature is done only when its UI, behavior, permission model, lifecycle, error handling, and relevant tests/build have been checked. Device-only behaviors must be marked as awaiting physical-device verification until actually tested.

## Current known limitations
- The main screen is concentrated in MainActivity.kt; modularization is needed before the app grows further.
- Pictures are currently listed but do not yet have a full gallery viewer.
- Files is not yet a dedicated file manager.
- Vault currently has encryption but no PIN/biometric gate or user-managed recovery flow.
- Equalizer availability and PiP behavior depend on Android/device support.
