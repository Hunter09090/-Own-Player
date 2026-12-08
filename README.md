# Own Player 2.0 🎧

Premium dark, offline-first Android media player built with Kotlin, Jetpack Compose and AndroidX Media3.

## Features
- Local music, video, and picture libraries with album/artist browsing and picture folder filters
- Favorites, recent items and playlists
- Background audio through MediaSessionService
- Subtitle loading and alternate audio track selection
- Full-screen photo viewer with pinch zoom, swipe navigation, slideshow, favorites, and metadata
- Picture-in-Picture and system equalizer entry point
- Sleep timer, shuffle and repeat
- Video gestures: swipe seek, volume/brightness, pinch zoom
- Double-tap seek with configurable interval
- Hold for temporary 2× playback speed with haptic feedback
- Configurable player-controls auto-hide
- Auto-play next video and configurable resume threshold
- AES-GCM encrypted Private Vault with PIN, biometric/device credential unlock, and encrypted import/export

## Build
Use Android Studio with JDK 17 and Android SDK 35, or run the GitHub Actions workflow to build a debug APK.

Private Vault recovery-key backup, a dedicated file manager, advanced subtitle styling, and additional themes remain on the roadmap. Vault export authenticates the complete encrypted payload before writing to the selected destination; temporary plaintext cleanup is best-effort because flash storage does not guarantee secure erasure.
