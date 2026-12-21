# Music in Time

Native Android app (Kotlin, Views + ViewBinding) that auto-plays music based on which
Bluetooth **audio** device (A2DP) is connected. Each Bluetooth device has its own
persistent playlist and playback position. No AI/ML at runtime — pure
Bluetooth-event-driven playback.

- minSdk 26 · targetSdk / compileSdk 36 · Java 17
- Jetpack: Room, Lifecycle, ViewBinding
- Playback: AndroidX Media3 (ExoPlayer + MediaSession)

## Build

```bash
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

### Versioning

`versionCode` / `versionName` live in `version.properties` and are read by
`app/build.gradle.kts`. Before producing a new APK:

```bash
./gradlew :app:bumpVersion   # versionCode +1, versionName patch +1
```

Then update `CHANGELOG.md` with a one-line entry and run `assembleDebug`.

## How it works

### Bluetooth lifecycle (v1.0.15+: connect ≠ play)

**A Bluetooth connection alone never starts audio.** It only makes playback
*available*: the right device's queue, current track and saved position are loaded
into the player, prepared, and left **paused**. Actual playback starts only from an
explicit user action — tapping a row/genre/artist in the app, or a hardware/AVRCP
**Play** command from the connected device (car head unit, headset button, etc.)
reaching the `MediaSession`.

This matters most for car head units (this app is used with a Toyota RAV4): the
phone auto-connects the moment you get in, long before you pick "Bluetooth Audio"
on the dash and press Play — that later Play is delivered as a media-session/AVRCP
command, not a new "device connected" event, and by the time it arrives the old
design had usually already torn the session down.

| Event | Behavior |
|---|---|
| Known BT audio device connects | Loads that device's `PlaylistEntry` list at `PlaybackState.lastFilePath`/`lastPositionMs` (or index 0 if none yet) into the player, prepared, **paused**. If it's already loaded (e.g. restored at service start), left untouched. |
| Unknown BT audio device connects | Loads the default queue (`__default__`) if it has entries, else the last global track, else a random `LibrarySong` — prepared, **paused**. **No playlist is auto-created.** |
| BT audio device disconnects | Pauses, saves `filePath` + position to `PlaybackState`, drops the foreground notification — but does **not** clear the queue, stop the player, or destroy the `MediaSession`. The session keeps reporting a valid "current item, PAUSED" state. |
| Same device reconnects | Recognizes the queue is already loaded and leaves it as is (no reset, no autoplay). |
| Hardware/AVRCP Play (car, headset button, notification) | Dispatched by Media3's default `MediaSession` command handling straight to `player.play()` on whatever is already loaded — resumes at the saved track/position. Requests audio focus only now, not on connect. |
| Explicit in-app Play (tap a queue row, a genre/artist, a launcher shortcut) | Autoplays immediately, as before — this is a real user action, not a bare connection. |
| Process/service killed while disconnected | The next time the service is created for **any** reason (including a media-button wake via `MediaButtonReceiver` with the app fully closed), it restores the last-active device's queue/index/position from Room — paused — before anything can call `play()`. |
| App opened with nothing connected | Shows the last active device's state, or an empty state. |

**Detection.** A manifest `BroadcastReceiver` listens for `ACTION_ACL_CONNECTED` /
`ACTION_ACL_DISCONNECTED` (these are on the implicit-broadcast allow-list and, on
Android 12+, require `BLUETOOTH_CONNECT`, which also exempts the background
foreground-service-start restriction). The receiver only does a cheap device-class
pre-filter, then hands off to `PlaybackService`, which **confirms the A2DP audio
profile** via the `BluetoothA2dp` proxy (`BluetoothProfile.ServiceListener` +
`connectedDevices`) before doing anything — so BT mice/keyboards are ignored.
`PlaybackService` also dynamically registers a receiver for
`BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED` while it is alive.

**Media-button wake-up.** `androidx.media3.session.MediaButtonReceiver` is declared
in the manifest for `ACTION_MEDIA_BUTTON`. This is the standard Media3 mechanism
that lets a hardware/AVRCP media-key press restart `PlaybackService` even after the
app/process was fully killed — the system holds a `PendingIntent` to this receiver
(registered when the `MediaSession` was built) independent of the process being
alive. `PlaybackService.onCreate()` always restores the last-active device's queue
paused *before* returning, so whichever command triggered the cold start (a BT
connect, or the media button itself) has something valid to act on.

**Audio focus.** `ExoPlayer` is built with explicit `AudioAttributes` (media/music)
and `handleAudioFocus = true`. Focus is requested only when `playWhenReady` becomes
true (an actual play), never merely from preparing a paused queue — so connecting
never grabs focus, and a `PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS` pauses
playback on a real focus loss (call, another app) without touching the queue.

**Debug Log tags** (Settings → Open Debug Log) for this lifecycle:
`BT_CONNECTED`, `BT_DISCONNECTED`, `MEDIA_SESSION_CREATED`, `MEDIA_SESSION_DESTROYED`,
`PLAYER_CREATED`, `PLAYER_RELEASED`, `PLAY_REQUEST`, `PAUSE_REQUEST`,
`AUDIO_FOCUS_GAIN`, `AUDIO_FOCUS_LOSS`, `CURRENT_MEDIA_ITEM`, `QUEUE_SIZE`,
`CURRENT_INDEX`, `SAVED_POSITION`, `RESTORED_POSITION`.

Devices are identified by **MAC address**; the name is stored only for display/CSV.

**Known platform limitation.** Whether a *fully killed* process actually gets woken
by a real car's AVRCP Play command depends on the phone's Bluetooth/media stack (OS
version and OEM) retaining the `MediaButtonReceiver` `PendingIntent` association —
this isn't something an app can fully guarantee. What the app does guarantee: it
never destroys its own session/queue while it's still alive (the disconnect no
longer tears anything down), and whenever it IS woken — by BT connect, media button,
or reopening the app — the last state is restored before any Play can happen.

### Battery optimization

On first launch the app explains why and offers to exclude itself from battery
optimization. On Samsung/Xiaomi/etc. this is required or the OS kills the receiver
when the app is closed. Re-triggerable from Settings is not wired; re-run from
system settings if declined.

### Data model (Room)

`BtDeviceMapping(macAddress PK, deviceName, category?)`,
`PlaylistEntry(btMac + filePath PK, orderIndex)`,
`PlaybackState(btMac PK, lastFilePath?, lastPositionMs)`,
`LibrarySong(filePath PK, size, genre?, title?, artist?, rating)`.

`LibrarySong` is a cache built from `MediaStore.Audio` (never raw filesystem
walking); refreshed on launch and from Settings → "Refresh music library".

**Schema version: 2** (`AppDatabase`). Bumping it requires a real
`androidx.room.migration.Migration`, added via `.addMigrations(...)` — schema
changes on a user's phone must not silently wipe their playlists/genres/ratings via
`fallbackToDestructiveMigration()`, which stays only as the last-resort fallback for
paths with no explicit migration.

Sentinels: `__default__` (default/unknown queue), `pending:<device-name>`
(placeholder mapping from CSV import, reconciled to a real MAC the next time a
device with that exact name connects).

## CSV formats

### Songs CSV (`Export songs CSV` / `Import genres`)

```
file-name,size,genre,song-title,artist
```

Export writes `file-name` as the full `MediaStore.Audio.Media.DATA` path and also
refreshes the `LibrarySong` cache.

**Import genres** is deliberately loose so a spreadsheet / ChatGPT round-trip still
works:
- `file-name` may be the full path **or** just the base filename (matched to the
  library by name; a name that hits several files updates all of them);
- a plain 2-column `name,genre` file you typed by hand is accepted;
- column order doesn't matter when a header row is present — the `genre` column is
  located by name;
- header row optional; UTF-8 BOM and `\r\n` tolerated;
- an **empty** genre cell **clears** that song's genre.

It updates only the `genre` column. Result: `Updated genre for N of M songs.` plus a
sample of filenames that matched nothing. Genre edits (here or in the in-app editor)
survive a library refresh — see "Edit song genres" above.

### Headset-tied CSV (`Export headset-tied CSV` / `Import headset-tied CSV`)

```
headset-name,activity,songs
"My Car",Driving,"song1.mp3;song2.mp3;song3.mp3"
```

One row per `BtDeviceMapping`; `songs` is a semicolon-delimited list of **basenames**
inside a single quoted cell (standard CSV has no nested arrays — this is the agreed
format for both directions). Export always writes the `headset-name,activity,songs`
header; import is tolerant of the older 2-column `headset-name,songs` files too (no
header needed there — column count alone disambiguates).

`activity` is the device's place/activity tag (e.g. `Driving`, `Gym`) — see
"Place/activity tags" below. A blank cell clears the tag; omitting the column
entirely (legacy 2-column import) leaves an existing tag untouched.

Import, per row: match `headset-name` to `BtDeviceMapping.deviceName` (create a
`pending:<name>` placeholder + notify the user if none), then **replace** that
device's entire `PlaylistEntry` list in the given order. Basenames are resolved
against `LibrarySong`; unresolved names are kept verbatim and counted.
Summary: `Updated playlists for N devices, M unresolved filenames.`

### Place/activity tags (`Settings → Edit device tags`)

Each `BtDeviceMapping` can carry an `activityTag` — a free-text place/activity
label such as `Driving` or `Gym`, set either through the headset-tied CSV's
`activity` column or in-app via **Settings → Edit device tags** (autocompletes
against your existing genre names). You can pre-tag a device by name before it's
ever connected (via CSV, or by adding it in this screen — well, the screen only
lists devices already known to the app, so pre-tagging an unconnected device is
CSV-only today), same `pending:<name>` mechanism as the songs list.

The tag only matters **the very first time** that device connects with an empty
queue: if the tag case-insensitively matches an existing genre name, that genre's
songs load (paused, per the connect-≠-autoplay rule above) instead of the plain
default/random fallback. From then on the device behaves exactly as any other
known device — it remembers whatever genre/artist was last playing on it (its
`category`) and resumes that on every future reconnect, whether that's still the
tagged genre or something you picked manually afterward. In effect: the tag picks
the *starting* playlist for that place/activity, and your last actual choice for
that device always wins after that — matching how per-device resume already works
elsewhere in the app.

## GPS place/speed auto-context ("Auto")

The **BT device tag** described above only fires the first time a *specific*
device connects. For places or activities with no dedicated Bluetooth device —
or to catch "driving" even before/without a BT connection — there's a second,
independent layer: **Settings → Edit places (GPS)** plus the **Auto (place/speed)**
toggle in the main ⋮ menu.

- **Place rules**: arriving within a radius of a saved lat/lng (geofencing).
- **Speed rules**: GPS speed crossing above a km/h threshold (e.g. "Driving").
- Each rule has a `category` matched case-insensitively against a genre name,
  same convention as `activityTag`.

**Off by default.** Turning "Auto" on requests location permission: foreground
first, then — on Android 10+ — background, which Android hands off to its own
"Allow all the time / only while using the app / ask every time / don't allow"
settings screen rather than a single popup (expect a context switch there, not
just a dialog). `ContextMonitor.refresh()` then registers geofences (Play
services `GeofencingClient`) and, if any speed rules exist, a coarse
(~30–60s) location request (`FusedLocationProviderClient`), both delivered to
`ContextTriggerReceiver`, which forwards a match to
`PlaybackService.autoContextTrigger()`.

**Priority order**: a connected, tagged BT device always wins — the trigger is
skipped outright if anything is connected. **Unlike** a BT connection or a
device's first-connect tag bootstrap, a fired place/speed rule **plays
immediately** (autoplay), since actually arriving somewhere or crossing a
speed threshold is a deliberate, hard-to-fake signal — there's no "the phone
paired before I was ready" failure mode here the way there is for Bluetooth.

**A manual genre/artist pick — in-app, a launcher shortcut, or a
BT-device-tag bootstrap — turns Auto back off**, since that's the user
overriding whatever auto-context chose; flip it back on from the menu to
resume. Registrations are re-synced on every app launch (they don't survive a
process restart) and after any rule edit or Auto toggle.

## Launcher long-press shortcuts (top genres)

Long-pressing the app icon shows up to 3 dynamic shortcuts, one per most common
`genre` in `LibrarySong` (by song count). Tapping "Play &lt;genre&gt;":

- loads that genre's songs (shuffled, capped at 500) into the `__default__` queue,
  replacing its current contents,
- starts foreground playback immediately,
- opens the app on the Now Playing screen.

It never touches a known device's playlist or saved position — genre playback is
always the default/unknown queue. Shortcuts are rebuilt on app launch and after
Settings → Refresh library / Import genres / Export songs CSV (anything that can
change genre data). Genres come from the `Import genres` CSV workflow.

## Now Playing / Queue screen

- Header: album art (embedded picture via `MediaMetadataRetriever`, `playback/AlbumArt`;
  falls back to a placeholder), current track (bold title / italic artist, different
  fonts on purpose), the bound device + category, play/pause, and **❤ / 💩 rating**
  buttons for the currently playing track (tap again to clear a rating).
- **Rating a song re-sorts the current queue immediately**: liked (❤) songs move to
  the top, disliked (💩) songs move to the bottom (stable otherwise). **Shuffle is
  rating-weighted**, not uniform — liked songs are much more likely to land early,
  disliked songs much more likely to land late, while staying random
  (`QueueEditor.sortByRating` / `QueueEditor.shuffle`, Efraimidis–Spirakis weighted
  sampling). Queue rows show a ❤/💩 badge when rated. Rating lives on `LibrarySong`
  (global per song, not per-queue), so it follows a song into every queue it's in.
- When the queue came from a genre/artist selection, that name is shown **once**, big,
  as a section header above the queue — rows don't repeat it, only whatever differs
  per song (artist for a genre queue, genre for an artist queue).
- Queue rows: small album-art thumbnail, bold title / italic artist, already-played
  rows dimmed, the current row bold with a dot, upcoming rows below.
- **Swipe a row left** → red background → **permanently deletes** that `PlaylistEntry`
  (`btMac` + `filePath`). It does not return on reconnect.
- **Tap a queue row** → jump to that track (seeks the running player, or starts the
  queue from that row via `PlaybackService` `PLAY_QUEUE`).
- **Long-press a queue row** → **Set genre…** (updates the `LibrarySong`, or creates
  one for an orphan entry so it shows up in the genre tools) or **Remove from queue**.
- **⋮ → Shuffle queue** → `QueueEditor.shuffle` rewrites `orderIndex` in random order,
  keeping the current track first; reloads the player if it was playing.
- **Add** (FAB) → chooser:
  - **From music library** (`LibraryPickerActivity`) — searchable, checkbox list of
    every `.mp3` in the `LibrarySong` cache, with a "Select all" toggle and a
    selected/total counter. Stores the real library path (reliable playback).
  - **Browse a folder** — `ACTION_OPEN_DOCUMENT_TREE` to grant a folder, then
    `FolderPickerActivity` lists every `.mp3` inside it recursively (depth ≤ 10,
    ≤ 8000 files) with the same checkbox / select-all UI. Non-audio files are never
    shown; the tree grant is persisted. Files matched to a `LibrarySong` by name are
    stored by real path, otherwise by `content://` URI.
  New `PlaylistEntry` rows go to the currently connected device, or the `__default__`
  queue if nothing is connected — which is also what the Now Playing screen shows
  while nothing is connected, so added songs are always visible.
- **⋮ → Genres** / **⋮ → Artists** (`FilterListActivity`) — every genre / artist in
  the library with a song count, tap to play all of it. If a Bluetooth device is
  connected the selection becomes **that device's** queue and is saved as its
  `category` — reconnecting the device resumes that genre/artist where it left off,
  and each device keeps its own. With nothing connected it goes to the `__default__`
  queue. The launcher long-press shortcuts are the **last 3 genres / artists you
  played** (`PlayHistory`; falls back to the 3 most common genres until you've played
  something).
- **Settings → Edit song genres** (`GenreEditorActivity`) — searchable song list;
  tap a song for a set / clear genre dialog (autocomplete from existing genres), or
  check multiple songs and set them together. Persisted: after a song is first
  indexed, `MediaLibrary.refresh` keeps the cached genre and never overwrites it
  from MediaStore, so in-app and CSV genre edits survive refreshes.

## Remote visibility / debugging

### 1. ADB over Wi‑Fi

Android 11+ (wireless debugging, no cable ever):

```bash
# On phone: Settings → Developer options → Wireless debugging → Pair device with pairing code
adb pair <phone-ip>:<pair-port>        # enter the 6-digit code
adb connect <phone-ip>:<connect-port>  # the port shown on the Wireless debugging screen
adb devices
adb logcat -s MusicInTime               # app logs (tag: MusicInTime)
adb shell dumpsys media_session
```

Android 10 and below (one-time cable to enable):

```bash
adb tcpip 5555
adb connect <phone-ip>:5555
```

### 2. In-app Debug Log

Settings → **Open Debug Log**: current BT connection state, library/mapping counts,
the last ~200 service lifecycle events with timestamps (connect / disconnect /
service start / stop / A2DP-confirm / genre playback), and every current
`PlaybackState` row. Enough to confirm what the background service is doing without
a computer.

The overflow menu has **Copy log** (clipboard), **Share log** (`ACTION_SEND` — send
it via any app) and **Save log to file** (`.txt` via `ACTION_CREATE_DOCUMENT`). The
on-screen text is also selectable.

A phone-to-computer live dashboard (in-app HTTP server) is intentionally **not**
built — ask if you want it.

## Project layout

```
app/src/main/java/com/musicintime/
  data/       Room entities, DAOs, database, MediaStore library scanner
  service/    BtConnectionReceiver, PlaybackService (Media3 MediaSessionService), DebugLog
  playback/   AppState (shared observable state), MediaUri resolver
  csv/        CsvUtils, CsvExport, CsvImport
  ui/
    nowplaying/  NowPlayingFragment, QueueAdapter
    settings/    SettingsActivity
    debug/       DebugActivity
```
