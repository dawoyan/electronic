package com.musicintime.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.data.BtDeviceMapping
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.data.LibrarySong
import com.musicintime.data.PENDING_MAC_PREFIX
import com.musicintime.data.PlaybackState
import com.musicintime.playback.AppState
import com.musicintime.playback.MediaUri
import com.musicintime.workout.WorkoutSettingsStore
import com.musicintime.workout.WorkoutTimer
import com.musicintime.workout.musicVolumeFor
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Owns the ExoPlayer + MediaSession for the app's whole life.
 *
 * **Bluetooth connection lifecycle policy (deliberate, see README "Bluetooth
 * lifecycle" section):**
 *  - A Bluetooth *connection* only makes playback available — it loads the right
 *    device's queue/track/position into the player and leaves it PAUSED. It never
 *    calls `play()`. This matters for car head units (e.g. Toyota Bluetooth Audio):
 *    the phone auto-connects long before the user picks "Bluetooth Audio" and
 *    presses Play on the dash, and that later Play is delivered as an AVRCP /
 *    MediaSession command, not a new "device connected" event.
 *  - A Bluetooth *disconnection* pauses and persists state but does **not** clear
 *    the queue or destroy the player/session — so the MediaSession keeps reporting
 *    a valid "current item, PAUSED" state that a later Play command can resume.
 *  - Only an explicit user Play action (tapping a row/genre/artist in the app, or a
 *    hardware/AVRCP Play command reaching the MediaSession) ever sets
 *    `playWhenReady = true` / requests audio focus.
 *  - If the OS kills this service/process entirely while disconnected, the last
 *    active device's queue+position is restored — paused — the next time the
 *    service is created for any reason, including a `MediaButtonReceiver` wake-up
 *    from a hardware Play press with the app fully closed.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null
    private var overlapPlayer: ExoPlayer? = null
    private var workoutVolume = 1f
    private var overlapJob: kotlinx.coroutines.Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var a2dp: BluetoothA2dp? = null
    private var activeMac: String? = null
    private var saveTicker: kotlinx.coroutines.Job? = null
    private var sessionPlayer: VolumeKeyPlayer? = null

    /** Dynamic receiver: while the service is alive, catch clean A2DP disconnects. */
    private val a2dpReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothA2dp.EXTRA_STATE, -1)
            val device: BluetoothDevice? =
                intent.getParcelableExtraCompat(BluetoothDevice.EXTRA_DEVICE)
            val mac = device?.address ?: return
            when (state) {
                BluetoothProfile.STATE_DISCONNECTED -> {
                    DebugLog.log(context, "BT_DISCONNECTED $mac (A2DP, dynamic receiver)")
                    DebugLog.setBtState(context, "disconnected")
                    notifyDeviceDisconnected(context, mac, mac)
                }
                BluetoothProfile.STATE_CONNECTED -> {
                    DebugLog.log(context, "BT_CONNECTED $mac (A2DP, dynamic receiver)")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        DebugLog.log(this, "PLAYER_CREATED")

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus= */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                DebugLog.log(this@PlaybackService, "CURRENT_MEDIA_ITEM ${mediaItem?.mediaId?.let(MediaUri::displayName)}")
                scope.launch { persistState() }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                DebugLog.log(this@PlaybackService, if (isPlaying) "PLAY_REQUEST" else "PAUSE_REQUEST")
                if (isPlaying) {
                    startSaveTicker()
                } else {
                    saveTicker?.cancel()
                    scope.launch { persistState() }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Play/pause intent (not buffering or a track change): the gym timer
                // follows it when "Pause with the music" is on.
                WorkoutTimer.onMusicPlaying(playWhenReady)
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                    DebugLog.log(this@PlaybackService, "AUDIO_FOCUS_LOSS")
                } else if (playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    DebugLog.log(this@PlaybackService, "AUDIO_FOCUS_GAIN")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val name = when (playbackState) {
                    Player.STATE_IDLE -> "idle"
                    Player.STATE_BUFFERING -> "buffering"
                    Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"
                    else -> playbackState.toString()
                }
                DebugLog.log(this@PlaybackService, "Player state: $name")
            }

            override fun onPlayerError(error: PlaybackException) {
                val item = player.currentMediaItem?.localConfiguration?.uri
                DebugLog.log(
                    this@PlaybackService,
                    "Player error [${error.errorCodeName}] on $item: ${error.message}",
                )
                val path = player.currentMediaItem?.mediaId
                val missing = error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                if (path != null && missing && !MediaUri.exists(this@PlaybackService, path)) skipMissing(path)
            }
        })

        // Wrapped so "Volume Button Control" can route the hardware volume keys to the
        // workout timer (see VolumeKeyPlayer); a plain pass-through when it's off.
        sessionPlayer = VolumeKeyPlayer(player, this)
        val sessionPlayer = sessionPlayer!!
        WorkoutTimer.musicKeys = sessionPlayer
        WorkoutTimer.init(this)
        sessionPlayer.interceptKeys = WorkoutSettingsStore.current.volumeButtons
        scope.launch {
            WorkoutSettingsStore.settings.collect {
                sessionPlayer.interceptKeys = it.volumeButtons
                GymKeysRoute.set(this@PlaybackService, it.volumeButtons)
            }
        }
        mediaSession = MediaSession.Builder(this, sessionPlayer).build()
        // Gym timer: music up for the workout, down for the rest (the player's own
        // volume — the phone volume and the bells are untouched), faded over 1.5 s.
        scope.launch {
            kotlinx.coroutines.flow.combine(WorkoutTimer.state, WorkoutSettingsStore.settings) { st, s ->
                musicVolumeFor(st, s)
            }.distinctUntilChanged().collectLatest { target -> fadeMusicTo(target) }
        }
        startWorkoutTransitions()
        DebugLog.log(this, "MEDIA_SESSION_CREATED")
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setNotificationId(NOTIF_ID)
                .setChannelId(CHANNEL_ID)
                .build()
                .apply { setSmallIcon(R.drawable.ic_notification) },
        )

        BluetoothAdapter.getDefaultAdapter()?.getProfileProxy(
            this,
            object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (profile == BluetoothProfile.A2DP) a2dp = proxy as BluetoothA2dp
                }

                override fun onServiceDisconnected(profile: Int) {
                    if (profile == BluetoothProfile.A2DP) a2dp = null
                }
            },
            BluetoothProfile.A2DP,
        )

        ContextCompat.registerReceiver(
            this,
            a2dpReceiver,
            IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        // Whatever device was last active (persisted, survives process death) gets its
        // queue + track + position loaded back into the player, PAUSED. This is what
        // lets a hardware/AVRCP Play command — arriving via MediaButtonReceiver even
        // after the app was fully killed — resume the right thing immediately.
        restoreLastSessionPaused()

        DebugLog.log(this, "PlaybackService created")
    }

    private suspend fun fadeMusicTo(target: Float) {
        val from = workoutVolume
        if (from == target) return
        DebugLog.log(this, "Workout music volume → ${(target * 100).toInt()}%")
        val steps = 30
        for (i in 1..steps) {
            workoutVolume = from + (target - from) * i / steps
            player.volume = workoutVolume
            delay(50)
        }
    }

    /** Keep the outgoing song playing briefly while the main player starts the next. */
    private fun startWorkoutTransitions() {
        overlapJob = scope.launch {
            var preparedId: String? = null
            while (true) {
                delay(100)
                val current = player.currentMediaItem
                val nextIndex = player.nextMediaItemIndex
                val duration = player.duration
                if (!WorkoutTimer.isEnabled || !player.isPlaying || current == null ||
                    nextIndex == C.INDEX_UNSET || duration == C.TIME_UNSET || duration < 8_000) {
                    overlapPlayer?.let { it.release() }
                    overlapPlayer = null
                    preparedId = null
                    continue
                }
                val remaining = duration - player.currentPosition
                if (remaining in 3_000..15_000 && preparedId != current.mediaId) {
                    overlapPlayer?.release()
                    overlapPlayer = ExoPlayer.Builder(this@PlaybackService).build().apply {
                        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                        volume = 0f
                        setMediaItem(current)
                        prepare()
                    }
                    preparedId = current.mediaId
                }
                val tail = overlapPlayer
                if (remaining in 1..3_000 && preparedId == current.mediaId &&
                    tail?.playbackState == Player.STATE_READY) {
                    tail.seekTo(player.currentPosition)
                    tail.volume = workoutVolume
                    tail.play()
                    player.seekTo(nextIndex, 0)
                    // The main player remains the session owner. The tail covers its
                    // buffering and fades out as the next song takes over.
                    val started = android.os.SystemClock.elapsedRealtime()
                    while (android.os.SystemClock.elapsedRealtime() - started < 3_000 &&
                        WorkoutTimer.isEnabled && player.playWhenReady &&
                        player.currentMediaItemIndex == nextIndex) {
                        val fraction = (android.os.SystemClock.elapsedRealtime() - started) / 3000f
                        tail.volume = workoutVolume * (1f - fraction.coerceIn(0f, 1f))
                        delay(50)
                    }
                    tail.release()
                    overlapPlayer = null
                    preparedId = null
                }
            }
        }
    }

    /** Synchronous by design: must finish before a race-prone media-button dispatch. */
    private fun restoreLastSessionPaused() {
        AppState.init(this)
        val mac = AppState.active.value?.mac
        if (mac == null) {
            DebugLog.log(this, "RESTORE: no last-active device, nothing to restore")
            return
        }
        val loaded = runBlocking(Dispatchers.IO) {
            val db = AppDatabase.get(this@PlaybackService)
            val entries = db.playlistDao().forDevice(mac)
            if (entries.isEmpty()) return@runBlocking null
            val ps = db.playbackStateDao().forDevice(mac)
            val idx = ps?.lastFilePath
                ?.let { last -> entries.indexOfFirst { it.filePath == last } }
                ?.takeIf { it >= 0 } ?: 0
            val pos = if (entries.getOrNull(idx)?.filePath == ps?.lastFilePath) ps?.lastPositionMs ?: 0L else 0L
            val songs = db.librarySongDao().all().associateBy { it.filePath }
            Restored(entries.map { it.filePath }, idx, pos, songs)
        }
        if (loaded == null) {
            DebugLog.log(this, "RESTORE: no saved queue for $mac")
            return
        }
        activeMac = mac
        applyQueuePaused(loaded.paths, loaded.songs, loaded.index, loaded.positionMs)
        DebugLog.log(this, "RESTORED_POSITION ${loaded.positionMs}ms")
    }

    private data class Restored(
        val paths: List<String>,
        val index: Int,
        val positionMs: Long,
        val songs: Map<String, LibrarySong>,
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RESUME_MUSIC -> {
                enterForegroundSafetyNet()
                if (player.mediaItemCount == 0) {
                    DebugLog.log(this, "Resume from widget: nothing loaded")
                    exitForegroundSafetyNet()
                } else {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    player.play()
                }
            }

            ACTION_DEVICE_CONNECTED -> {
                enterForegroundSafetyNet()
                val mac = intent.getStringExtra(EXTRA_MAC) ?: return START_NOT_STICKY
                val name = intent.getStringExtra(EXTRA_NAME) ?: mac
                val simulated = intent.getBooleanExtra(EXTRA_SIMULATED, false)
                DebugLog.log(this, "BT_CONNECTED $name ($mac)")
                scope.launch { safely("connect") { handleConnect(mac, name, simulated) } }
            }

            ACTION_DEVICE_DISCONNECTED -> {
                val mac = intent.getStringExtra(EXTRA_MAC)
                DebugLog.log(this, "BT_DISCONNECTED $mac")
                scope.launch { safely("disconnect") { handleDisconnect(mac) } }
            }

            ACTION_PLAY_GENRE -> {
                enterForegroundSafetyNet()
                val genre = intent.getStringExtra(EXTRA_GENRE)
                if (genre == null) {
                    exitForegroundSafetyNet()
                } else {
                    scope.launch { safely("play genre") { handlePlayGenre(genre) } }
                }
            }

            ACTION_PLAY_ARTIST -> {
                enterForegroundSafetyNet()
                val artist = intent.getStringExtra(EXTRA_ARTIST)
                if (artist == null) {
                    exitForegroundSafetyNet()
                } else {
                    scope.launch { safely("play artist") { handlePlayArtist(artist) } }
                }
            }

            ACTION_PLAY_COLLECTION -> {
                enterForegroundSafetyNet()
                val id = intent.getLongExtra(EXTRA_COLLECTION_ID, -1L)
                val name = intent.getStringExtra(EXTRA_COLLECTION_NAME)
                if (id < 0 || name == null) {
                    exitForegroundSafetyNet()
                } else {
                    scope.launch { safely("play collection") { handlePlayCollection(id, name) } }
                }
            }

            ACTION_PLAY_QUEUE -> {
                enterForegroundSafetyNet()
                val mac = intent.getStringExtra(EXTRA_MAC)
                val index = intent.getIntExtra(EXTRA_INDEX, 0)
                if (mac == null) {
                    exitForegroundSafetyNet()
                } else {
                    scope.launch { safely("play queue") { handlePlayQueue(mac, index) } }
                }
            }

            ACTION_CONTEXT_TRIGGER -> {
                enterForegroundSafetyNet()
                val category = intent.getStringExtra(EXTRA_CATEGORY)
                if (category == null) {
                    exitForegroundSafetyNet()
                } else {
                    scope.launch { safely("auto context") { handleContextTrigger(category, intent.getLongExtra(EXTRA_RULE_ID, -1L).takeIf { it >= 0 }) } }
                }
            }

            ACTION_REMOVE_LIVE -> {
                val path = intent.getStringExtra(EXTRA_PATH)
                val mac = intent.getStringExtra(EXTRA_MAC)
                if (path != null) scope.launch { safely("remove live") { handleRemoveLive(mac, path) } }
            }

            ACTION_SYNC_QUEUE_ORDER -> {
                // Not a foreground start: only meaningful if the service is already
                // alive and playing this mac's queue, so a DB-only reorder (rating)
                // doesn't leave the live player's item order stale without having to
                // interrupt whatever is currently playing.
                val mac = intent.getStringExtra(EXTRA_MAC)
                val paths = intent.getStringArrayExtra(EXTRA_PATHS)?.toList()
                if (mac != null && paths != null) {
                    scope.launch { safely("sync order") { handleSyncQueueOrder(mac, paths) } }
                }
            }
        }
        // Also handles Intent.ACTION_MEDIA_BUTTON (AVRCP play/pause/next/... forwarded
        // by MediaButtonReceiver, or from the notification) via the session's default
        // command dispatch — e.g. a Play command just calls player.play() on whatever
        // is already loaded (restored above), which is exactly the desired behavior.
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        DebugLog.log(this, "MEDIA_SESSION_DESTROYED")
        DebugLog.log(this, "PLAYER_RELEASED")
        DebugLog.log(this, "PlaybackService destroyed")
        saveTicker?.cancel()
        overlapJob?.cancel()
        overlapPlayer?.release()
        overlapPlayer = null
        if (WorkoutTimer.musicKeys === sessionPlayer) WorkoutTimer.musicKeys = null
        GymKeysRoute.set(this, false)
        runCatching { unregisterReceiver(a2dpReceiver) }
        a2dp?.let { BluetoothAdapter.getDefaultAdapter()?.closeProfileProxy(BluetoothProfile.A2DP, it) }
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = super.onBind(intent)

    // --- connect / disconnect ------------------------------------------------

    private suspend fun handleConnect(mac: String, name: String, simulated: Boolean = false) {
        val db = AppDatabase.get(this)

        if (!simulated && !confirmA2dp(mac)) {
            DebugLog.log(this, "Could not confirm A2DP for $mac after retries — standing down")
            exitForegroundSafetyNet()
            return
        }
        DebugLog.setBtState(this, "connected: $name" + if (simulated) " (simulated)" else "")
        DebugLog.log(this, "Confirmed A2DP audio device $name ($mac)" + if (simulated) " [simulated]" else "")

        reconcilePending(db, mac, name)

        val mapping = db.btDeviceDao().byMac(mac)
        val entries = db.playlistDao().forDevice(mac)
        DebugLog.log(
            this,
            "Device lookup $mac: mapping=${if (mapping != null) "'${mapping.deviceName}'" else "NONE"}, " +
                "${entries.size} saved track(s)",
        )
        AppState.setConnected(this, mac, mapping?.deviceName ?: name, mapping?.category)

        // A connection only makes playback AVAILABLE — load the right queue/track/
        // position and leave it paused. It never calls play(): that's reserved for an
        // explicit user action or a hardware/AVRCP Play command hitting the session.
        if (entries.isNotEmpty()) {
            // Already loaded (e.g. restored at service creation, or this device never
            // actually disconnected live) — don't reset it. Checked by actual content,
            // not just a matching count: two different devices' queues could easily be
            // the same size, which isn't enough to prove it's THIS device's queue.
            if (activeMac == mac && player.mediaItemCount == entries.size &&
                entries.map { it.filePath }
                    .let { paths -> (0 until player.mediaItemCount).all { player.getMediaItemAt(it).mediaId == paths[it] } }
            ) {
                DebugLog.log(this, "Known device $mac already loaded — leaving as is")
                return
            }
            val ps = db.playbackStateDao().forDevice(mac)
            val startIdx = ps?.lastFilePath
                ?.let { last -> entries.indexOfFirst { it.filePath == last } }
                ?.takeIf { it >= 0 } ?: 0
            val startPos = if (entries.getOrNull(startIdx)?.filePath == ps?.lastFilePath) {
                ps?.lastPositionMs ?: 0L
            } else {
                0L
            }
            DebugLog.log(this, "Known device: ${entries.size} tracks, load paused idx=$startIdx pos=${startPos}ms")
            activeMac = mac
            playPaths(db, entries.map { it.filePath }, startIdx, startPos, autoplay = false)
        } else {
            // Unknown device (no queue of its own yet): never auto-play, but if it's
            // pre-tagged via CSV with an activity/place (e.g. "Driving") that matches
            // an existing genre name, start there instead of the plain default/random
            // fallback — see BtDeviceMapping.activityTag. Only applies to a device's
            // very first connection; once it has its own queue, this is skipped above
            // and the device's own remembered genre/position takes over as before.
            val tag = mapping?.activityTag
            val taggedGenre = tag?.let { t ->
                db.librarySongDao().distinctGenres().firstOrNull { it.equals(t, ignoreCase = true) }
            }
            val taggedPaths = taggedGenre?.let { db.librarySongDao().pathsForGenre(it) }.orEmpty()
            val global = db.playbackStateDao().forDevice(DEFAULT_BT_MAC)
            val globalEntries = db.playlistDao().forDevice(DEFAULT_BT_MAC)
            activeMac = mac
            when {
                taggedPaths.isNotEmpty() -> {
                    DebugLog.log(
                        this,
                        "New device tagged '$tag' -> genre '$taggedGenre': ${taggedPaths.size} tracks, loaded paused",
                    )
                    db.btDeviceDao().upsert(
                        (mapping ?: BtDeviceMapping(mac, name)).copy(deviceName = name, category = taggedGenre),
                    )
                    db.playlistDao().replaceDevice(mac, taggedPaths)
                    db.playbackStateDao().upsert(PlaybackState(mac, taggedPaths.first(), 0L))
                    AppState.setActive(this, mac, name, taggedGenre, connected = true)
                    playPaths(db, taggedPaths, 0, 0L, autoplay = false)
                }

                globalEntries.isNotEmpty() -> {
                    // No queue of its own, so it falls back to the shared default queue —
                    // but it must not inherit *another* device's place in it. Prefer this
                    // device's own remembered spot (it can have one from an earlier
                    // session even without its own PlaylistEntry rows); only then the
                    // default queue's own last position.
                    val own = db.playbackStateDao().forDevice(mac)
                    val ps = own ?: global
                    val idx = ps?.lastFilePath
                        ?.let { last -> globalEntries.indexOfFirst { it.filePath == last } }
                        ?.takeIf { it >= 0 } ?: 0
                    val pos = if (globalEntries.getOrNull(idx)?.filePath == ps?.lastFilePath) {
                        ps?.lastPositionMs ?: 0L
                    } else {
                        0L
                    }
                    DebugLog.log(
                        this,
                        "Unknown device: default queue loaded paused at idx=$idx " +
                            "(from ${if (own != null) "this device's own saved position" else "the default queue"})",
                    )
                    playPaths(db, globalEntries.map { it.filePath }, idx, pos, autoplay = false)
                }

                else -> {
                    val random = db.librarySongDao().randomPath()
                    if (random == null) {
                        DebugLog.log(this, "Unknown device: library empty, nothing to load")
                        activeMac = null
                        exitForegroundSafetyNet()
                    } else {
                        DebugLog.log(this, "Unknown device: loaded a random track, paused")
                        playPaths(db, listOf(random), 0, 0L, autoplay = false)
                    }
                }
            }
        }
    }

    private suspend fun handleDisconnect(mac: String?) {
        if (activeMac == null) {
            DebugLog.log(this, "Disconnect for $mac but nothing active")
            exitForegroundSafetyNet()
            return
        }
        if (mac != null && mac != activeMac) {
            DebugLog.log(this, "Disconnect for $mac ignored (active is $activeMac)")
            return
        }
        // Headphones gone: a volume-key hold must not keep the session "active".
        sessionPlayer?.endHold()
        // Pause and persist, but deliberately do NOT clearMediaItems()/stop()/release the
        // session: the MediaSession must keep reporting a valid "current item, PAUSED"
        // state so a later hardware/AVRCP Play command (or reopening the app) can resume
        // it. The player/session may still be reaped by the OS while backgrounded —
        // that's covered by restoreLastSessionPaused() the next time this service is
        // created for any reason.
        withContext(Dispatchers.Main) { player.pause() }
        persistState()
        DebugLog.log(this, "Device $activeMac disconnected — paused, state saved, backgrounding (queue kept)")
        AppState.setDisconnected()
        exitForegroundSafetyNet()
    }

    private suspend fun handlePlayGenre(genre: String) =
        playFilter("genre", genre, AppDatabase.get(this).librarySongDao().pathsForGenre(genre))

    private suspend fun handlePlayArtist(artist: String) =
        playFilter("artist", artist, AppDatabase.get(this).librarySongDao().pathsForArtist(artist))

    private suspend fun handlePlayCollection(id: Long, name: String) =
        playFilter("collection", name, AppDatabase.get(this).collectionDao().songPaths(id), collectionId = id)

    /**
     * A GPS place/speed rule fired (see [[PlaceRule]] / [[ContextTriggerReceiver]]).
     * Only acts as a *fallback*: skipped outright if a Bluetooth device is currently
     * connected (that already drives its own queue/activityTag) or if auto mode has
     * been turned off (e.g. by a manual genre/artist pick overriding it — see
     * [[AutoMode]]).
     */
    private suspend fun handleContextTrigger(category: String, ruleId: Long?) {
        if (AppState.active.value?.connected == true) {
            DebugLog.log(this, "Auto-context '$category' skipped — a BT device is connected")
            exitForegroundSafetyNet()
            return
        }
        if (!com.musicintime.context.AutoMode.isEnabled(this)) {
            DebugLog.log(this, "Auto-context '$category' skipped — auto mode is off")
            exitForegroundSafetyNet()
            return
        }
        val db = AppDatabase.get(this)
        if (category.startsWith("collection:")) {
            val id = category.removePrefix("collection:").toLongOrNull()
            val collection = db.collectionDao().all().firstOrNull { it.id == id }
            if (collection == null) {
                DebugLog.log(this, "Auto-context collection unavailable: '$category'")
                exitForegroundSafetyNet()
                return
            }
            playFilter("auto", collection.name, db.collectionDao().songPaths(collection.id),
                collectionId = collection.id, userInitiated = false, ruleId = ruleId)
            return
        }
        val genre = db.librarySongDao().distinctGenres().firstOrNull { it.equals(category, ignoreCase = true) }
        if (genre == null) {
            DebugLog.log(this, "Auto-context '$category' — no genre named '$category', nothing to do")
            exitForegroundSafetyNet()
            return
        }
        DebugLog.log(this, "Auto-context triggered: '$category' -> genre '$genre'")
        playFilter("auto", genre, db.librarySongDao().pathsForGenre(genre), userInitiated = false, ruleId = ruleId)
    }

    /**
     * Loads a genre / artist selection as the queue **for whichever device is
     * connected** (so each device keeps its own last genre/artist and resumes it on
     * reconnect), or the default/unknown queue when nothing is connected. This is an
     * explicit Play action (tapped in the app, a launcher shortcut, or a GPS
     * place/speed auto-context trigger), so unlike a bare BT connection, it DOES
     * autoplay. [userInitiated] is false only for the auto-context path above — a
     * genuine manual pick turns [[AutoMode]] back off, since it's the user
     * overriding whatever auto-context chose (see the class doc on AutoMode).
     */
    private suspend fun playFilter(
        kind: String,
        value: String,
        rawPaths: List<String>,
        userInitiated: Boolean = true,
        collectionId: Long? = null,
        ruleId: Long? = null,
    ) {
        val db = AppDatabase.get(this)
        if (rawPaths.isEmpty()) {
            DebugLog.log(this, "Play $kind '$value' — no songs, nothing to do")
            exitForegroundSafetyNet()
            return
        }
        // Liked songs are always on top by default, not only after an explicit
        // rating change — see QueueEditor.applyBaseOrder.
        val paths = com.musicintime.playback.QueueEditor.applyRuleOrder(this, ruleId, rawPaths)

        val active = AppState.active.value
        val connected = active?.connected == true
        val mac = if (connected) active!!.mac else DEFAULT_BT_MAC
        val name = when {
            mac == DEFAULT_BT_MAC -> "Default queue"
            else -> active?.name ?: db.btDeviceDao().byMac(mac)?.deviceName ?: mac
        }

        DebugLog.log(this, "Play $kind '$value': ${paths.size} tracks -> $name")
        db.btDeviceDao().upsert(BtDeviceMapping(mac, name, value))
        db.playlistDao().replaceDevice(mac, paths)
        db.playbackStateDao().upsert(PlaybackState(mac, paths.first(), 0L))
        com.musicintime.playback.PlayHistory.record(this, kind, value)
        com.musicintime.playback.GenreShortcuts.refresh(this, db)

        activeMac = mac
        AppState.setActive(this, mac, name, value, connected, collectionId, ruleId)
        playPaths(db, paths, 0, 0L, autoplay = true)

        if (userInitiated && com.musicintime.context.AutoMode.isEnabled(this)) {
            com.musicintime.context.AutoMode.setEnabled(this, false)
            DebugLog.log(this, "Auto mode turned off — manual $kind selection overrides it")
            com.musicintime.context.ContextMonitor.refresh(this)
        }
    }

    /** Explicit "play this queue starting here" user action — autoplays. */
    private suspend fun handlePlayQueue(mac: String, index: Int) {
        val db = AppDatabase.get(this)
        val entries = db.playlistDao().forDevice(mac)
        if (entries.isEmpty()) {
            DebugLog.log(this, "Play queue for $mac — empty, nothing to do")
            exitForegroundSafetyNet()
            return
        }
        val mapping = db.btDeviceDao().byMac(mac)
        val prev = AppState.active.value
        val connected = prev?.connected == true && prev.mac == mac
        activeMac = mac
        AppState.setActive(
            this, mac, mapping?.deviceName ?: "Default queue", mapping?.category, connected,
        )
        val start = index.coerceIn(0, entries.size - 1)
        DebugLog.log(this, "Play queue for $mac from index $start (${entries.size} tracks)")
        playPaths(db, entries.map { it.filePath }, start, 0L, autoplay = true)
    }

    /**
     * Reorders the *live* player's items to match [targetPaths] (a DB-only reorder,
     * e.g. a ❤/💩 re-sort) — using `moveMediaItem`, which does not interrupt
     * whatever is currently playing or reset its position. A no-op unless this mac's
     * queue is the one actually loaded right now.
     */
    private suspend fun handleSyncQueueOrder(mac: String, targetPaths: List<String>) {
        if (activeMac != mac) return
        withContext(Dispatchers.Main) {
            if (player.mediaItemCount != targetPaths.size) return@withContext
            val current = (0 until player.mediaItemCount)
                .map { player.getMediaItemAt(it).mediaId }
                .toMutableList()
            if (current.toSet() != targetPaths.toSet()) return@withContext
            // Only reorder the *upcoming* tail (everything after whatever's
            // currently playing) to match the new rating order, so auto-advance
            // picks the right next track. Never move the currently-playing item
            // itself, and never move anything into a slot at or before it:
            // moving the live "current" item was observed to make the player
            // jump to a different track (e.g. right as a queue finishes/ends),
            // which is worse than leaving the already-played prefix unsorted.
            // Tap-to-play doesn't depend on this order at all — it matches by
            // media id (see NowPlayingFragment.playFromQueue).
            val curId = player.currentMediaItem?.mediaId
            val curIndex = curId?.let { current.indexOf(it) } ?: -1
            val tailStart = curIndex + 1
            var slot = tailStart
            for (path in targetPaths) {
                if (path == curId) continue
                val from = current.indexOf(path)
                if (from < tailStart) continue // already played / before current — leave alone
                if (from != slot) {
                    player.moveMediaItem(from, slot)
                    current.add(slot, current.removeAt(from))
                }
                slot++
            }
        }
        DebugLog.log(this, "Reordered live queue for $mac to match ${targetPaths.size} tracks")
    }

    /**
     * Takes [path] out of the *live* player (a song removed from the queue / a
     * collection, or deleted from the phone). If it is the one playing, the player
     * moves straight on to the next song. [mac] null = whatever queue is loaded.
     */
    private suspend fun handleRemoveLive(mac: String?, path: String) {
        if (mac != null && activeMac != mac) return
        withContext(Dispatchers.Main) { removeLiveItems(path) }
    }

    /** Main thread. @return how many items were removed. */
    private fun removeLiveItems(path: String): Int {
        var removed = 0
        val wasPlaying = player.playWhenReady
        for (i in player.mediaItemCount - 1 downTo 0) {
            if (player.getMediaItemAt(i).mediaId == path) {
                player.removeMediaItem(i)
                removed++
            }
        }
        if (removed > 0) {
            if (player.mediaItemCount > 0 && player.playbackState == Player.STATE_IDLE) player.prepare()
            player.playWhenReady = wasPlaying && player.mediaItemCount > 0
            DebugLog.log(this, "Removed ${MediaUri.displayName(path)} from live queue")
        }
        return removed
    }

    /**
     * The current song can't be opened (deleted outside the app, moved, …):
     * forget it everywhere and go on with the next one instead of staying silent.
     */
    private fun skipMissing(path: String) {
        val wasPlaying = player.playWhenReady
        scope.launch {
            withContext(Dispatchers.IO) {
                val db = AppDatabase.get(this@PlaybackService)
                db.playlistDao().deleteEverywhere(path)
                db.collectionDao().removeSongEverywhere(path)
                db.librarySongDao().delete(path)
            }
            withContext(Dispatchers.Main) {
                if (removeLiveItems(path) > 0 && player.mediaItemCount > 0) {
                    player.prepare()
                    player.playWhenReady = wasPlaying
                }
            }
        }
    }

    /** Drops the foreground/notification without touching the queue or the session. */
    private fun exitForegroundSafetyNet() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (player.mediaItemCount == 0) {
            DebugLog.log(this, "Nothing loaded — stopping service")
            stopSelf()
        }
    }

    // --- playback ----------------------------------------------------------

    private suspend fun playPaths(
        db: AppDatabase,
        paths: List<String>,
        startIndex: Int,
        positionMs: Long,
        autoplay: Boolean,
    ) {
        val songs = db.librarySongDao().all().associateBy { it.filePath }
        withContext(Dispatchers.Main) {
            applyQueuePaused(paths, songs, startIndex, positionMs)
            if (autoplay) player.playWhenReady = true
        }
    }

    /** Sets the queue into the player, prepared, PAUSED. Must run on the main thread. */
    private fun applyQueuePaused(paths: List<String>, songs: Map<String, LibrarySong>, startIndex: Int, positionMs: Long) {
        val items = paths.map { path -> buildItem(path, songs[path]) }
        val idx = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        player.setMediaItems(items, idx, positionMs)
        player.prepare()
        player.playWhenReady = false
        DebugLog.log(this, "QUEUE_SIZE ${items.size}")
        DebugLog.log(this, "CURRENT_INDEX $idx")
    }

    private fun buildItem(path: String, song: LibrarySong?): MediaItem {
        val uri: Uri = MediaUri.resolve(this, path)
        val md = MediaMetadata.Builder()
            .setTitle(song?.title ?: MediaUri.displayName(path))
            .setArtist(song?.artist)
            .setGenre(song?.genre)
            .build()
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaId(path)
            .setMediaMetadata(md)
            .build()
    }

    private fun startSaveTicker() {
        saveTicker?.cancel()
        saveTicker = scope.launch {
            while (true) {
                delay(10_000)
                persistState()
            }
        }
    }

    /**
     * Persistence strategy: called on media-item change, on every play/pause toggle,
     * on disconnect, and every 10s while actually playing — never on every position
     * tick, so this is cheap and bounded.
     */
    private suspend fun persistState() {
        val mac = activeMac ?: return
        val path = player.currentMediaItem?.mediaId ?: return
        val pos = player.currentPosition.coerceAtLeast(0)
        withContext(Dispatchers.IO) {
            // Writes ONLY this device's own slot. An earlier version also mirrored every
            // save into DEFAULT_BT_MAC ("so an unknown device can resume whatever was
            // last playing globally") — that leaked one device's track/position into the
            // shared slot, so connecting a *different*, queue-less device (e.g. gym
            // headphones after the home speaker) resumed the other device's song. The
            // default slot now only reflects genuine default-queue playback, i.e. when
            // activeMac IS DEFAULT_BT_MAC, which this same line already covers.
            AppDatabase.get(this@PlaybackService).playbackStateDao()
                .upsert(PlaybackState(mac, path, pos))
        }

        DebugLog.setBtState(this, "${if (player.isPlaying) "playing" else "paused"}: ${MediaUri.displayName(path)}")
    }

    /**
     * Runs [block], logging (instead of silently swallowing) any exception so a bug
     * shows up in the Debug Log rather than leaving the "Connecting…" notification
     * stuck forever with no clue why.
     */
    private suspend fun safely(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            DebugLog.log(this, "Error during $what: ${e.javaClass.simpleName}: ${e.message}")
            exitForegroundSafetyNet()
        }
    }

    // --- bluetooth helpers ------------------------------------------------

    private suspend fun confirmA2dp(mac: String): Boolean {
        repeat(6) { attempt ->
            val proxy = a2dp
            if (proxy != null) {
                val connected = try {
                    proxy.connectedDevices.any { it.address.equals(mac, ignoreCase = true) }
                } catch (_: SecurityException) {
                    return true // permission already vetted in the receiver; best effort
                }
                if (connected) return true
            }
            DebugLog.log(this, "A2DP not confirmed yet for $mac (attempt ${attempt + 1})")
            delay(700)
        }
        return false
    }

    private suspend fun reconcilePending(db: AppDatabase, realMac: String, name: String) {
        val pendingKey = PENDING_MAC_PREFIX + name
        val pending = db.btDeviceDao().byMac(pendingKey)
            ?: db.btDeviceDao().byName(name)?.takeIf { it.macAddress.startsWith(PENDING_MAC_PREFIX) }
            ?: return
        if (db.btDeviceDao().byMac(realMac) != null) {
            // Real mapping already exists; just drop the placeholder.
            db.btDeviceDao().delete(pending.macAddress)
            return
        }
        DebugLog.log(this, "Reconciling placeholder ${pending.macAddress} -> $realMac")
        db.playlistDao().rekey(pending.macAddress, realMac)
        db.playbackStateDao().rekey(pending.macAddress, realMac)
        db.btDeviceDao().delete(pending.macAddress)
        db.btDeviceDao().upsert(pending.copy(macAddress = realMac))
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.notification_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply { description = getString(R.string.notification_channel_desc) },
                )
            }
        }
    }

    private fun enterForegroundSafetyNet() {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Connecting…")
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, notif, type) }
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIF_ID = 1001

        const val ACTION_DEVICE_CONNECTED = "com.musicintime.DEVICE_CONNECTED"
        const val ACTION_DEVICE_DISCONNECTED = "com.musicintime.DEVICE_DISCONNECTED"
        const val ACTION_PLAY_GENRE = "com.musicintime.PLAY_GENRE"
        const val ACTION_PLAY_ARTIST = "com.musicintime.PLAY_ARTIST"
        const val ACTION_PLAY_COLLECTION = "com.musicintime.PLAY_COLLECTION"
        const val ACTION_PLAY_QUEUE = "com.musicintime.PLAY_QUEUE"
        const val ACTION_SYNC_QUEUE_ORDER = "com.musicintime.SYNC_QUEUE_ORDER"
        const val ACTION_REMOVE_LIVE = "com.musicintime.REMOVE_LIVE"
        const val EXTRA_PATH = "path"
        const val ACTION_CONTEXT_TRIGGER = "com.musicintime.CONTEXT_TRIGGER"
        const val ACTION_RESUME_MUSIC = "com.musicintime.RESUME_MUSIC"

        /** Plays whatever is loaded (the last session is restored on start), e.g. from the gym widget. */
        fun resumeMusic(context: Context) {
            runCatching { start(context) { action = ACTION_RESUME_MUSIC } }
                .onFailure { DebugLog.log(context, "Resume music not allowed from here: ${it.message}") }
        }
        const val EXTRA_MAC = "mac"
        const val EXTRA_NAME = "name"
        const val EXTRA_GENRE = "genre"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_COLLECTION_ID = "collectionId"
        const val EXTRA_COLLECTION_NAME = "collectionName"
        const val EXTRA_INDEX = "index"
        const val EXTRA_SIMULATED = "simulated"
        const val EXTRA_PATHS = "paths"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_RULE_ID = "ruleId"

        /** A GPS place/speed rule fired — see [[ContextTriggerReceiver]]. */
        fun autoContextTrigger(context: Context, category: String, ruleId: Long) = start(context) {
            action = ACTION_CONTEXT_TRIGGER
            putExtra(EXTRA_CATEGORY, category)
            putExtra(EXTRA_RULE_ID, ruleId)
        }

        fun playGenre(context: Context, genre: String) = start(context) {
            action = ACTION_PLAY_GENRE
            putExtra(EXTRA_GENRE, genre)
        }

        fun playArtist(context: Context, artist: String) = start(context) {
            action = ACTION_PLAY_ARTIST
            putExtra(EXTRA_ARTIST, artist)
        }

        fun playCollection(context: Context, id: Long, name: String) = start(context) {
            action = ACTION_PLAY_COLLECTION
            putExtra(EXTRA_COLLECTION_ID, id)
            putExtra(EXTRA_COLLECTION_NAME, name)
        }

        private inline fun start(context: Context, block: Intent.() -> Unit) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PlaybackService::class.java).apply(block),
            )
        }

        fun playQueueAt(context: Context, mac: String, index: Int) {
            val i = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_PLAY_QUEUE
                putExtra(EXTRA_MAC, mac)
                putExtra(EXTRA_INDEX, index)
            }
            ContextCompat.startForegroundService(context, i)
        }

        /** Removes a song from the loaded player (if the service is alive); [mac] null = any queue. */
        fun removeFromLive(context: Context, path: String, mac: String?) {
            val i = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_REMOVE_LIVE
                putExtra(EXTRA_PATH, path)
                mac?.let { putExtra(EXTRA_MAC, it) }
            }
            runCatching { context.startService(i) }
        }

        /** Re-orders the live player to match a DB-only reorder, without interrupting playback. */
        fun syncQueueOrder(context: Context, mac: String, orderedPaths: List<String>) {
            val i = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_SYNC_QUEUE_ORDER
                putExtra(EXTRA_MAC, mac)
                putExtra(EXTRA_PATHS, orderedPaths.toTypedArray())
            }
            runCatching { context.startService(i) }
        }

        fun notifyDeviceConnected(context: Context, mac: String, name: String, simulated: Boolean = false) {
            val i = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_DEVICE_CONNECTED
                putExtra(EXTRA_MAC, mac)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_SIMULATED, simulated)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun notifyDeviceDisconnected(context: Context, mac: String, name: String) {
            val i = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_DEVICE_DISCONNECTED
                putExtra(EXTRA_MAC, mac)
                putExtra(EXTRA_NAME, name)
            }
            // Not a foreground start — service is (or should be) already running.
            runCatching { context.startService(i) }
        }
    }
}

@Suppress("DEPRECATION")
private inline fun <reified T> Intent.getParcelableExtraCompat(key: String): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        getParcelableExtra(key) as? T
    }
