# Changelog

## 1.0.48 (versionCode 49) — workout log
- **🏋 Workout log:** every gym timer session (switched on, then off) is saved —
  date, start–end time, sets done (sets cleared with ↺ Reset still count) and how long
  it ran with pauses left out, plus the workout/rest settings used. A toast confirms
  "Workout logged". Sessions under a minute with no sets are skipped.
- Log screen (⋮ → 🏋 Workout log, or Settings → Workout log): 🔥 days-in-a-row streak,
  this week / this month / all time totals, then day by day. Long-press a session to
  delete it (with Undo). ⋮ → share or save the log as CSV.

## 1.0.47 (versionCode 48) — headphone battery on the gym widget
- **Connected Bluetooth headphones' battery** shows on the home-screen gym widget
  ("🎧 72%") and top-right on the big timer screen. Under 30 % it's **red and
  blinking** so you know to charge. Only headphones/earbuds count (not car audio or
  speakers); headphones that don't report battery over Bluetooth show nothing.
  Read the way Android's own Bluetooth settings do (needs Nearby devices permission).
- Settings → **"Add the gym timer widget to the home screen"** button.

## 1.0.46 (versionCode 47) — no gap between songs during a workout
- While the gym timer runs, the end of a song overlaps the start of the next for
  ~3 s (the outgoing song fades out at the workout volume), so the music never drops
  out between tracks.

## 1.0.45 (versionCode 46) — timer screen over the lock screen whenever it runs, big countdown in the notification
- **The big timer screen now comes over the lock screen whenever the screen goes off
  while the timer runs** (not only at the countdown / when started in the app), and
  stays on. Pressing power while the big screen is showing is respected: the screen
  goes off, and the timer is there again when you wake the phone.
- **Timer notification shows a big countdown** (phase, sets, MM:SS counting by itself,
  bigger when expanded) — visible on the lock screen; tapping it opens the big screen.

## 1.0.44 (versionCode 45) — big always-on timer screen
- **While the timer runs the screen stays on** (Settings → "Keep the screen on while
  the timer runs", on by default) — the app and the timer screen don't sleep.
- **Big high-contrast timer screen:** black background, huge white MM:SS, phase in
  colour (WORKOUT green, REST blue, NEXT SET yellow, PAUSED grey), the countdown's
  last seconds as a big yellow number, "GO!" at the start bell, sets done, and big
  Ⅱ / ↺ / ■ buttons. Opens when you switch the timer on in the app, when you tap
  the countdown in the player bar, and over the lock screen at the countdown — and
  then stays until you stop the timer or press Back. Checked at large text size.
- Setting off = the old behaviour: only the countdown wakes the screen, then it sleeps.

## 1.0.43 (versionCode 44) — resume after a pause in the rest = preparation countdown
- Paused during the rest (or the NEXT SET wait) and started again — from the widget,
  the notification, the app, Volume Up or by playing the music — the timer now goes
  to the **preparation countdown** (preparation time, e.g. 20 s; the countdown beeps
  if that's 0), not the rest of the rest. Sets done are kept. If less than that was
  left, it keeps the shorter time. Paused during the workout part: carries on from
  the same second.

## 1.0.42 (versionCode 43) — widget plays the music, lock-screen volume keys, skip rest, reset ding
- **Widget ▶ now starts the music too** (and Ⅱ pauses it), same as the timer
  notification's Pause/Resume and the volume keys. If the player isn't running it
  is started with the last queue. Checked: notification Resume started the music.
- **Fixed: volume keys did nothing on the lock screen / with the app in the
  background (Android 14+).** Android only gives the keys to an app's media session
  if the app also has a media route of its own; while Volume Button Control is on
  the app publishes and selects a logical "Gym timer keys" route (no permission,
  audio unaffected). Checked on Android 16: lock screen Vol Down pauses, Vol Up plays.
- **Fixed: the lock-screen player didn't start the music** after a Volume-Down
  pause — it showed ⏸ and a tap kept it paused. A tap now plays.
- **Volume Up while resting = "ready":** skips to the countdown — beeps start at once,
  music fades up to the workout level, start bell after the beeps. Not in the first
  10 s after a bell. Music also comes up for every normal countdown.
- **Reset dings** (one bell strike) — from the widget, the notification (now "↺ Reset",
  same as the widget's) and the app's ↺.

## 1.0.40 — configurable preparation time
- Set the preparation countdown before starting or resetting a workout; the start bell marks the end of the countdown.

## 1.0.37 (versionCode 38) — volume keys pause/play the music, layout fixes
- **Fixed: gym timer bar broke on large text** ("reset" wrapped letter by letter).
  Now two rows: phase + big countdown; sets done, ↺ reset, ⏸/▶ (real icons),
  ON/OFF. Checked at 130% font + larger display size; Settings and the countdown
  screen checked too (field labels shortened, ranges in helper text; countdown
  digits auto-fit; black status bar).
- **Fixed: the countdown screen never appeared** — the notification was marked
  silent, which makes Android drop the full-screen intent. Verified: screen wakes
  for 3-2-1, shows GO!, closes.
- **Volume Down pauses the music too, Volume Up plays it** (with the timer). After
  a Volume-Down pause the session stays the one that gets the volume keys (for up to
  an hour), so Volume Up resumes from the lock screen too.
- **Fixed: garbled song tags** (Cyrillic etc. shown as "ÐÑÐ·..." or "Ìóç...") —
  repaired when the library is read.

## 1.0.36 (versionCode 37) — music volume by phase, reset sets
- **Music louder in the workout, quieter in the rest:** Settings → "Music volume
  during workout" (100%) and "during rest" (50%). It fades over 1.5 s when the phase
  changes. Uses the player's own volume, so the phone volume and the bells are
  untouched; gym sets without a workout part use the workout level; off/paused = 100%.
- **↺ reset** next to "N sets done" in the player bar clears the counter (the timer
  keeps going), with Undo.

## 1.0.35 (versionCode 36) — countdown screen, sets done
- **Screen wakes for the countdown:** if the phone is asleep or locked when the
  countdown before a start bell begins, a big 5-4-3-2-1 shows over the lock screen,
  then "GO! Set N"; it closes 2 s after the bell and the phone goes back to sleep.
  Tap to close early. Settings → "Wake the screen for the countdown" (on). Not shown
  while you're using the phone. Lasts as many seconds as the countdown beeps.
  Android 14+: if full-screen notifications are off for the app, Settings offers to
  open that page; without it the lock screen still lights up with the timer notification.
- **Sets done:** counted on the player bar ("3 sets done"), in the notification and
  on the countdown screen. A set counts at the finish bell (interval training) or at
  the next start bell (gym sets). Pausing keeps it; after OFF the bar shows the last
  session's total until you start again.

## 1.0.34 (versionCode 35) — gym timer pauses
- **Pausing the song pauses the gym timer**; playing it again resumes from the same
  second (Settings → "Pause the timer when the song is paused", on by default).
  Track changes don't pause it. The music never turns the timer on or off.
- **Volume Down now pauses** the timer (was: off); **Volume Up resumes** it, or
  starts it if it's off. Turn it off with the ON/OFF button or the notification.
- Player bar: ⏸/▶ button, amber dot and "· PAUSED" while paused. Notification
  shows "Paused at MM:SS" with Resume / Stop.
- While paused the ringing bell/countdown stops, nothing is scheduled and the wake
  lock is released; on resume every bell moves by exactly the paused time.

## 1.0.33 (versionCode 34) — countdown beeps, boxing-ring start bell
- **Countdown beeps:** a short pip every second in the last 5 seconds before each
  start bell (Settings → "Countdown beeps", 0–10, 0 = off). They wait until the
  previous bell has finished, don't duck the music, and a late one (phone asleep)
  is dropped rather than played out of time. None before the very first bell —
  that one rings the moment you switch the timer on.
- **Start bell is now a boxing-ring bell:** a big brass bell struck three times
  fast, "DING-DING-DING", repeated for the bell's length.

## 1.0.32 (versionCode 33) — Gym Workout Timer
- **New: 🏋 gym timer bar in the player** — green/grey dot, phase (WORKOUT / REST,
  or NEXT SET when Workout Duration is 0), MM:SS countdown, ON/OFF button.
  ON rings the start bell straight away and starts a new cycle; OFF cancels every
  bell and resets the countdown. Music is never paused or restarted. Long-press the
  bar for its settings.
- **Settings → Gym Workout Timer**: Interval (120 s), Workout Duration (0 s; > 0 adds
  a different finish bell), Start/Finish Bell Duration (5 s), Bell Volume, ▶ test
  buttons, Volume Button Control. Saved; the timer itself is always off after a restart.
- Bells are synthesised: a bright "ding-ding-ding" start bell and a lower falling
  chime for finish. They play over the music (yours or another app's), which is
  ducked while a bell rings and comes back by itself; Bluetooth works. A new bell
  cuts the previous one — never two at once.
- Runs with the screen locked, app minimised, music paused/changed, Bluetooth
  (dis)connected: its own foreground notification (with a countdown and Stop) and a
  wake lock while on. Deadlines on the monotonic clock — no drift.
- **Volume Button Control**: Up = on (doesn't restart a running timer), Down = off.
  In the app always; on the lock screen / in other apps while Music in Time is
  playing. Use the volume panel's slider for music volume while it's on.

## 1.0.28 (versionCode 29) — fixed: place and connected Bluetooth device not recognised
- **Fixed: Auto (place/speed) did nothing with "Allow only while using the app".**
  It needed "Allow all the time" and quietly stayed off without it. Now
  "while using" is enough: every time you open the app it takes a location fix
  and, if you've arrived at a saved place, plays its genre. "Allow all the
  time" still adds firing with the app closed (geofences/speed); the app says
  so and offers a Settings button.
- **New: ⋮ → 📍 Where am I?** shows which saved place you're at (or how far the
  nearest one is, and the fix accuracy). The fix's own error (up to 100 m) is
  added to a place's radius so a fuzzy indoor fix still counts.
- **Fixed: an already-connected Bluetooth device wasn't seen.** Only a
  connect *as it happens* was heard, so a device connected before the app was
  installed/updated/opened, or before Nearby devices permission was given,
  never loaded. Opening the app now asks Android which audio device is
  connected and loads it (paused), and clears a stale "connected" state.

## 1.0.25 (versionCode 26) — fixed: a new device inherited another device's song; 10s song preview
- **Fixed: connecting a second device resumed the first one's song.** Connecting
  the gym headphones after the home speaker started playing whatever the
  speaker was last on. Root cause: every position save was *mirrored* into the
  shared default-queue slot ("so an unknown device can resume whatever was last
  playing globally"), so the speaker's track/position leaked into the slot a
  queue-less device reads on connect. Each device now writes **only its own
  slot**; the shared slot reflects genuine default-queue playback only.
- **A device with no queue of its own now prefers its own remembered spot**
  before falling back to the default queue's — so returning to the gym
  headphones picks up where *they* left off, not where anything else did.
  The Debug Log now says which of the two it used.
- Process-death/AVRCP resume is unaffected: that path always read the
  device's own slot, never the shared one.
- **New: 10-second preview in the song lists.** A ▶ button on each row in
  Search songs / Edit song genres (and the "+ → From music library" and
  folder pickers) plays ~10 seconds of that track so you can tell which song
  it is before setting its genre or adding it to a collection. Tap again to
  stop; tapping another row switches. It uses a separate player and takes
  only *transient* audio focus, so whatever is really playing pauses and
  resumes by itself — the real queue, its saved position and the notification
  are never touched. Leaving the screen stops it.
- Verified on-device: played on a simulated "HomeSpeaker" for 12s and
  confirmed the shared slot never moved (stayed on Adara while the speaker
  advanced to Merope); connected a brand-new "GymPhones" and it loaded Adara,
  **not** Merope; played on it, reconnected, and it resumed its own track
  (Upsilon) with the log confirming "from this device's own saved position".
  Preview measured at 10.07s from focus request to automatic release, with a
  short track correctly ending on its own instead.

## 1.0.24 (versionCode 25) — pick-from-a-list genre setter, play a Collection, + adds to it
- **Setting a song's genre is now a pick-from-a-list dialog**, not a text field
  with autocomplete — tap a genre to apply it immediately, no typing needed.
  "+ New genre…" is still there as an explicit fallback for a genre that
  doesn't exist yet. Same dialog everywhere it's used (Now Playing queue,
  search/edit-genres screen, bulk edit).
- **Play a Collection like a genre**: main ⋮ menu → **Collections** opens a
  browse-and-play list (search by name, tap to play) — the same treatment
  Genres/Artists already had. Settings → Collections is still where you
  create/rename/delete/manage songs; this new menu entry is for playing one.
- **Genres and Collections browse screens now both have "+" and search**:
  add a new genre or collection right from the list (capped at 5 for
  collections), and filter the list by typing — Artists keeps just search,
  since artists aren't user-created.
- **The "+" add button now also feeds the playing Collection**: if a
  Collection is currently playing, "+" adds picked songs to both the live
  queue *and* that collection (dialog title changes to say so), so a
  collection can grow from whatever you're already doing instead of only
  through its own "Add to collection…" long-press flow.
- Verified on-device: picked a genre from the list with one tap; played the
  "Gym" collection (its exact 2 songs loaded and started playing); tapped +
  while it played and added a library song — landed in both the live queue
  and `CollectionEntry` for Gym, confirmed by database and the confirmation
  toast ("Added 1 song(s) to the default queue and the collection").

## 1.0.23 (versionCode 24) — Collections, and a proper song search
- **Settings → Collections**: create / rename / delete up to 5 named
  collections (e.g. "Roadtrip", "Gym"). Tap one to see/manage its songs
  (swipe left to remove a song from it — the file itself is never touched).
  New `Collection` / `CollectionEntry` tables, Room v5→v6.
- **Long-press any song → "Add to collection…"** (queue rows, and the song
  search/genre-edit list below) — pick an existing collection, or create the
  first one right there if none exist yet, capped at 5 either way.
- **"Search songs"** is now in the main ⋮ menu, not just tucked under
  Settings — same screen as Edit song genres, now also matching by
  **filename**, not just title/artist/genre. From a result: tap to set genre,
  long-press for "Add to collection…" or "Delete from device…".
- Verified on-device: created all 5 collections and confirmed the 6th is
  blocked with a message; renamed and deleted a collection; searched by a
  filename fragment that didn't match the song's title and found it; added a
  song to a collection from the queue's long-press menu and confirmed the
  right song/collection pairing landed in the database.
- No playback integration yet (no "Play collection" action) — this release
  is purely organizing/tagging, same as genres before shortcuts existed for
  them. Say the word if you want that wired up next.

## 1.0.22 (versionCode 23) — deferred rating reorder, orphans, add genre, permanent delete
- **Fixed: rating a song no longer reorders the queue immediately.** That could
  make a played song jump into the "upcoming" part of the queue and get
  replayed, or an unplayed one jump behind the play head and get skipped. Now
  a ❤/💩 tap only updates the badge/header right away; the rating-grouped
  order is applied fresh the next time this queue is (re)built (a new
  genre/artist pick, an auto-context trigger) — no in-progress "already
  played" boundary to disturb, so it can't misfire.
- **"No genre" filter** in Settings → Edit song genres — a chip showing the
  count, tap it to see only the songs with no genre and reassign them.
- **Settings → Add genre**: pre-create a genre name before any song uses it,
  so it's immediately selectable in the song genre picker, device tags, and
  GPS place rules. New `Genre` table, Room v4→v5.
- **Permanently delete a song from the phone**, with a confirmation dialog —
  from the Now Playing queue's row menu, or long-press a row in Edit song
  genres. Removes it from every device's queue and the library too. On
  Android 11+, the system shows its own delete confirmation as well.
- Investigated a report of a BT device not being recognized and playing
  another device's last song: found and fixed a real gap — the "is this
  device's queue already loaded" check only compared track *count*, not
  actual content, so two different devices with same-sized queues could in
  theory be confused for each other. Also added clearer Debug Log lines for
  device lookups. Couldn't fully reproduce the original scenario locally —
  if it recurs, the Debug Log (Settings → Open Debug Log → share) right after
  it happens would help pin down anything this didn't already cover.

## 1.0.21 (versionCode 22) — ratings actually obeyed, two-mode shuffle, drag to reorder
- **Fixed: liked songs now stay on top by default, not only right after you tap
  ❤.** Every freshly loaded queue (a genre, an artist, an auto-context trigger)
  is now grouped by rating up front — liked first, then unrated, then disliked
  — instead of only re-sorting the moment you rate something.
- **Shuffle now alternates two strict modes on every tap** instead of one
  probabilistic "weighted" shuffle that could still land a disliked song near
  the top:
  - **1st tap — grouped**: liked/unrated/disliked stay in strict tiers (liked
    always literally on top), each tier shuffled only within itself.
  - **2nd tap — full**: every song shuffled together, ratings ignored
    entirely, on purpose.
  - Alternates back and forth on each further tap. No longer reloads/restarts
    playback to apply — re-syncs the live player's upcoming order in place,
    same non-interrupting mechanism a rating re-sort uses.
- **Drag to reorder**: each queue row has a ☰ handle — drag it to manually
  rearrange the queue. Persists immediately and re-syncs the live player the
  same non-interrupting way, so it never plays the wrong song afterward
  (same identity-based safeguards as the rating-reorder fix in 1.0.18).
- Verified on-device: a freshly loaded genre starts with all liked songs on
  top with no manual action; shuffle taps 1/2/3 alternate grouped → full →
  grouped exactly; dragging a row moves it in both the DB and the live
  player's queue, confirmed via the debug log with no playback jump.

## 1.0.20 (versionCode 21) — GPS place/speed auto-context, fully hands-free
- **New "Auto (place/speed)" toggle** in the main ⋮ menu — the GPS fallback for
  when no [[activityTag]]-tagged Bluetooth device is connected. Off by default;
  turning it on asks for location permission (foreground, then "Allow all the
  time" on Android 10+, in the OS's own settings-page flow — not a single popup).
- **New Settings → Edit places (GPS)**: define **place** rules (arrive within a
  radius of a saved lat/lng — "Use current location" button fills it in) or
  **speed** rules (crossing above a km/h threshold — e.g. "Driving"), each tied
  to a genre name, same as device tags. New `PlaceRule` table, Room v3→v4.
  Registered via the Play services Geofencing + FusedLocationProvider APIs
  (`play-services-location`), delivered to a new `ContextTriggerReceiver`.
- **This one actually plays**, unlike a bare BT connection or device-tag
  bootstrap: arriving somewhere or crossing a speed threshold is a strong,
  deliberate signal, so it starts the matching genre immediately — no tap
  needed. Skipped entirely if a Bluetooth device is currently connected (device
  wins) or if Auto is off.
- **A manual genre/artist pick (in-app, launcher shortcut, or an
  activityTag-tagged device's first connect) turns Auto back off** — it's the
  user overriding whatever auto-context chose. Turn it back on from the menu
  to resume; it stays off until you do.
- Re-registers geofences/speed monitoring on every app start (OS registrations
  don't survive a process restart) and after any rule edit or Auto toggle.
- Verified end-to-end on-device: granted both permission steps, added a
  20 km/h "Car → Rock" speed rule, fired the trigger — genre loaded and
  **started playing** automatically; manually playing a different genre right
  after correctly flipped Auto off (confirmed in the debug log and the menu
  label updating live).

## 1.0.19 (versionCode 20) — place/activity device tags ("Driving", "Gym", …)
- **New: `BtDeviceMapping.activityTag`** — tag a Bluetooth device with a
  place/activity label (e.g. "Driving" for the car, "Gym" for workout earbuds).
  The **first time** that device ever connects (empty queue), if the tag
  case-insensitively matches an existing genre name, that genre's songs load —
  paused, same connect-≠-autoplay rule as everything else. After that, the
  device behaves exactly as any other: it remembers and resumes whatever
  genre/artist was last playing on it (manually picked or not), same as before.
  Room schema v2→v3, real (non-destructive) migration.
- **New Settings → Edit device tags** screen: tap any known Bluetooth device to
  set/clear its tag, with autocomplete from your existing genres. Devices that
  were only pre-registered by name (CSV, not yet connected) show up too.
- **Headset-tied CSV gained an `activity` column**:
  `headset-name,activity,songs` (was `headset-name,songs`). Export always
  writes the new 3-column header; import still accepts the old 2-column format
  with no header. A blank `activity` cell clears the tag; omitting the column
  (legacy files) leaves any existing tag alone.
- No GPS/speed detection in this release — device-based tagging only. A
  location-based fallback (for places with no dedicated BT device, or a
  speed-based "driving" rule) is designed but not yet built.

## 1.0.18 (versionCode 19) — fixed: wrong song plays after rating re-sorts the queue
- **Bug**: after rating a song (❤/💩) reordered the queue, tapping a row could play a
  *different* track than the one tapped — the row's on-screen position had moved,
  but the tap handler was still trusting the old position to pick which track to
  play instead of the track itself.
- **Fix A**: tapping a row now finds that exact track in the live player by its
  file path, not by its list position, so it always plays what you tapped.
- **Fix B**: rating a song also nudges the live player's *upcoming* track order to
  match the new sort (so auto-advance goes to the right next track too), without
  touching the currently-playing track — an earlier attempt at this moved the
  playing track itself and could make playback silently jump to a different song;
  caught during testing and fixed before release.
- Verified: rate the currently-playing track (including the edge case where it's
  last in the queue) → playback stays on it; tap any other row → exactly that
  track plays.

## 1.0.17 (versionCode 18)
- ❤ / 💩 rating buttons made bigger (36dp → 52dp, 18sp → 30sp) and spaced further
  apart (24dp gap) so they're easier to tap and tell apart.

## 1.0.16 (versionCode 17) — like / dislike ratings
- **❤ / 💩 rating buttons** next to play/pause in the Now Playing header, for the
  currently playing track. Tap again to clear.
- Rating a song **immediately re-sorts the current queue**: liked songs move to the
  top, disliked songs move to the bottom (stable — otherwise keeps existing order).
- **Shuffle is now rating-weighted**, not uniform: liked songs are far more likely
  to land early, disliked songs far more likely to land late (weighted random
  sampling without replacement) — still random, just biased. Verified over repeated
  trials: a disliked song averaged position 13/15, a liked song averaged position
  4/15 (uniform would average ~7.5).
- Queue rows show a ❤/💩 badge for rated songs.
- `LibrarySong` gained a `rating` column (Room schema v1→v2, real migration — not
  destructive — so existing playlists/genres/positions are preserved on update).

## 1.0.15 (versionCode 16) — Bluetooth/car playback architecture fix
- **Behavior change: a Bluetooth connection no longer starts playback by itself.**
  Connecting now loads the right device's queue/track/position and leaves the
  player **paused**; only an explicit user Play (in-app, or a hardware/AVRCP Play
  from the connected device) actually plays. Fixes the Toyota-RAV4-style scenario
  where the phone auto-connects long before the user picks "Bluetooth Audio" and
  presses Play on the dash.
- **Disconnecting no longer destroys the session.** It pauses, saves position, and
  drops the notification, but keeps the queue and `MediaSession` alive (previously:
  `player.stop()` + `clearMediaItems()` + `stopSelf()` — the actual root cause of
  "reconnect doesn't know what was playing").
- **Added `androidx.media3.session.MediaButtonReceiver`** so a hardware/AVRCP Play
  command can restart the service and resume the previous track even after the
  process was fully killed. `PlaybackService.onCreate()` now always restores the
  last-active device's queue/index/position (paused) before anything else can run.
- Explicit AudioAttributes + `handleAudioFocus = true`; focus is requested only when
  actual playback is requested, never on a bare connection.
- New Debug Log tags for this lifecycle: `BT_CONNECTED`, `BT_DISCONNECTED`,
  `MEDIA_SESSION_CREATED/DESTROYED`, `PLAYER_CREATED/RELEASED`, `PLAY_REQUEST`,
  `PAUSE_REQUEST`, `AUDIO_FOCUS_GAIN/LOSS`, `CURRENT_MEDIA_ITEM`, `QUEUE_SIZE`,
  `CURRENT_INDEX`, `SAVED_POSITION`, `RESTORED_POSITION`.
- Verified end-to-end via simulated BT connect/disconnect/reconnect and a full
  process-kill + hardware-Play-key test (see chat for the exact log traces).

## 1.0.14 (versionCode 15)
- Removed the duplicate play control: the play-triangle badges on the art/thumbnails
  (added last build) are gone — there's one play/pause button, on the right, as
  before.
- `PlaybackService` connect/disconnect/play handlers now catch and log any error to
  the Debug Log instead of silently hanging (helps diagnose a stuck "Connecting…"
  notification, if that ever happens).
- Re-verified end-to-end: connect → play a genre → disconnect (position saved) →
  reconnect **resumes the exact track and position**. This has been the behavior
  since v1.0.11 (per-device `BtDeviceMapping` + `PlaylistEntry` + `PlaybackState`
  table) — if it's still not resuming on a real device, share the Debug Log
  (Settings → Open Debug Log → ⋮ → Share log) right after a reconnect.

## 1.0.13 (versionCode 14)
- **Album art thumbnails**: small in each queue row, bigger in the Now Playing
  header, loaded from the file's embedded picture (falls back to the note-icon
  placeholder when a file has none).
- **Title vs. artist are now visually distinct**: song titles in bold
  `sans-serif-medium`, artist names in italic `sans-serif-condensed` — in both the
  queue rows and the header.
- **Genre/artist selection name shown once**, big, as a section header above the
  queue instead of being repeated in every row's subtitle; rows now only show what
  differs per song (artist for a genre queue, genre for an artist queue).
- Fixed a crash (`LruCache.put` null value) when a song has no embedded album art.
- Added a play/pause triangle badge on the album art itself (header, and a small one
  on each queue thumbnail) as an extra play/pause affordance.

## 1.0.12 (versionCode 13)
- Launcher long-press shortcuts are now the **last 3 genres / artists you played**
  (most recent first), including artist shortcuts. Falls back to the 3 most common
  library genres until you've played something.

## 1.0.11 (versionCode 12)
- **Genre / artist selection is now per-device.** Picking a genre or artist while a
  Bluetooth device is connected makes it that device's queue and remembers it as the
  device's context. Reconnecting the device resumes that genre/artist at the exact
  track and position it left off — each device keeps its own. (With nothing
  connected it still goes to the default queue.)
- Debug Log: **Simulate connect / Simulate disconnect** buttons to test the
  Bluetooth flow (and per-device resume) without a real device.

## 1.0.10 (versionCode 11)
- **Shuffle queue** (⋮ → Shuffle queue): randomly reorders the current queue in
  place (the currently-playing track stays first so playback doesn't jump). If
  something is playing it reloads in the new order; if idle it just reshuffles.
- **Long-press a queue row** → context menu: **Set genre…** or **Remove from
  queue**. Setting a genre on an "orphan" song (one not in the music library — e.g.
  a file added from a folder that MediaStore hasn't indexed) creates a library
  entry for it, so it then appears in Settings → Edit song genres and in the Genres
  list.
- Library refresh no longer deletes those manually-added song entries.

## 1.0.9 (versionCode 10)
- CSV import pickers (Import genres / Import headset-tied CSV) now filter to
  CSV / text files instead of showing everything — audio files are hidden, while
  CSVs that a file manager labels as ms-excel / octet-stream still show.

## 1.0.8 (versionCode 9)
- **Import genres CSV is far more tolerant.** Now accepts: the `file-name` column as
  a full path OR just a base filename; a 2-column `name,genre` file you typed by
  hand; any column order (the genre column is found from the header); a header row or
  none; a UTF-8 BOM and `\r\n` endings. An empty genre cell clears that song's genre.
  The result message lists a few filenames that matched no song.
- CSV import file pickers no longer hide files that a file manager reports as
  `octet-stream` / `ms-excel` instead of `text/csv`.

## 1.0.7 (versionCode 8)
- **Edit song genres in-app** (Settings → Edit song genres): searchable song list,
  tap a song to set / change / clear its genre (autocomplete from existing genres),
  or check several songs and set them all at once. Edits stick across a library
  refresh — MediaStore's genre now only seeds new songs; after that the genre is
  yours.
- **Play by artist**: ⋮ → Artists lists every artist with a song count, tap to play
  all of theirs (same as ⋮ → Genres, which is unchanged).

## 1.0.6 (versionCode 7)
- **Fixed: songs added while no device is connected didn't appear.** The Now Playing
  screen showed the last-connected (disconnected) device's queue while "Add" wrote to
  the default queue. Both now agree — when nothing is connected, the screen shows the
  default queue (label: "Default queue · last: <name> (not connected)").
- **"Add" → "From music library"**: searchable, checkbox list of every MP3 in the
  indexed library with a "Select all" toggle. Replaces the raw system file picker
  (which showed non-MP3s on some devices). "Browse a folder" still available.
- **⋮ → Genres**: full list of every genre in the library with song counts, tap to
  play — not just the 3 launcher shortcuts.

## 1.0.5 (versionCode 6)
- **Tap a queue row to jump to that track.** If nothing is loaded yet, it starts
  the queue from that row (new `PlaybackService` PLAY_QUEUE action).
- **"Add from a folder" now opens an in-app MP3 picker**: after you grant a folder,
  it lists only the MP3s inside it (recursively), each with a checkbox, plus a
  "Select all" toggle and a live selected/total count. Non-audio files are never
  shown.
- Fixed the "+" button and other controls overlapping the navigation bar on
  gesture- and 3-button-nav devices (per-view inset handling on the main screen).

## 1.0.4 (versionCode 5)
- **Fixed playback of songs added via the file/folder picker.** SAF `content://`
  URIs were being wrapped in `Uri.fromFile(...)`, producing a garbage path that
  ExoPlayer silently failed on ("playing" but stuck at 0 ms). `MediaUri` now passes
  `content://` / `file://` URIs straight through.
- Music library scan no longer filters on `IS_MUSIC`, so MP3s in `Download/` (which
  MediaStore flags `IS_MUSIC = 0`) are indexed. Only system sounds (ringtone /
  notification / alarm) are excluded.
- New self-healing pass on launch and on Refresh library: playlist entries stored as
  SAF URIs are relinked to real library paths when the same file name is found in
  the (now fuller) library — fixes existing broken playlists without re-adding.
- Debug Log now records player state changes and playback errors (with the failing
  URI). Track names shown in the log/UI are decoded from URIs.

## 1.0.3 (versionCode 4)
- Fixed edge-to-edge layout on Android 15+ — content no longer draws under the
  status bar or the navigation buttons. Settings and Debug Log now use in-layout
  toolbars; all screens pad for system-bar + display-cutout insets.
- Debug Log: overflow menu with **Copy log** (to clipboard), **Share log**
  (`ACTION_SEND`), and **Save log to file** (`ACTION_CREATE_DOCUMENT`, `.txt`).
  Log text is also selectable for manual copy. Event ring buffer raised 40 → 200.

## 1.0.2 (versionCode 3)
- "Add" button now offers two choices: **Add MP3 files** (file picker filtered to
  MP3 only — `audio/mpeg`) and **Add a folder** (pick a folder via the storage
  access framework; every MP3 in it and its sub-folders is added, other file types
  skipped).

## 1.0.1 (versionCode 2)
- Launcher long-press shortcuts: up to 3 dynamic shortcuts for the most common
  genres in the library ("Play Jazz", …). Tapping one loads that genre (shuffled,
  up to 500 tracks) into the default queue and starts playback. Shortcuts refresh
  on launch and after Refresh library / Import genres / Export songs CSV.

## 1.0.0 (versionCode 1)
- Initial build.
- Bluetooth-A2DP-driven auto playback: known device resumes its own playlist at its
  saved position; unknown device plays the default queue or a random library track;
  disconnect saves position and fully stops the foreground service.
- Now Playing / Queue screen: current track + device, played/upcoming queue,
  swipe-left to permanently delete a `PlaylistEntry`, "Add" via system file picker.
- Settings: export songs CSV, export headset-tied CSV, import genres, import
  headset-tied CSV, refresh library cache, Debug Log.
- Debug Log screen: BT state, recent service lifecycle events, `PlaybackState` rows.
- Room cache of `MediaStore.Audio`; refreshed on launch and on demand.
