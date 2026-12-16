# Pulse v2 – Apple Music-style player for Android (built for OnePlus Nord 2T)

## Where the music comes from (all free and legal)
- **Free full songs:** Audius + Internet Archive (no setup) + Jamendo (paste a free client ID in Library → Settings; get one at devportal.jamendo.com).
- **All music · previews:** any mainstream song (iTunes catalog), 30-second preview, plus one-tap buttons that open the same song in the free YouTube Music, JioSaavn, Spotify or Gaana apps.

## Background, lock screen and the music island
- Music keeps playing when you leave the app or lock the phone (native player service).
- **Lock screen:** OxygenOS shows Pulse's player card with album art, seek bar and controls.
- **Minimized:** a black island pill appears at the top with album art and sound bars tinted from the cover.
  Tap it to expand (art, title, progress, previous/play/next); tap the song to reopen Pulse; drag the small pill to move it.
- The first time you play, allow **"Display over other apps"** for the island.
- OnePlus kills background apps aggressively: Settings → Apps → Pulse → Battery usage → **Allow background activity**
  (there is a shortcut in Library → Settings). Also lock Pulse in Recents (pull down on its card → lock).

## Get the APK
1. Create a repo on github.com (e.g. `pulse-music`).
2. On your Mac:
   ```
   cd PulseMusic
   git init && git add . && git commit -m "Pulse v2"
   git branch -M main
   git remote add origin https://github.com/<your-username>/pulse-music.git
   git push -u origin main
   ```
   (Already pushed v1? Just copy the new files in, then `git add . && git commit -m "v2" && git push`.)
3. Repo → **Actions** → "Build APK" (~4 min) → open the run → download **PulseMusic-apk** → unzip → install `app-debug.apk`.

## Files
- `app/src/main/assets/index.html` – the whole UI
- `PlayerService.java` – background playback, lock-screen card, notification
- `Island.java` – the island overlay
- `MainActivity.java` – the app window and the link between the UI and the player
