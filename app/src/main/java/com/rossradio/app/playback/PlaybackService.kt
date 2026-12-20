package com.rossradio.app.playback

import androidx.media3.common.Tracks
import androidx.media3.common.MediaMetadata
import com.rossradio.app.widget.PlayerWidget
import com.rossradio.app.data.db.ListeningEntity
import androidx.media3.common.PlaybackParameters
import com.rossradio.app.data.podcast.resumePositionMs
import androidx.media3.common.Timeline
import androidx.media3.common.PlaybackException
import android.net.Network
import android.net.ConnectivityManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Build
import com.rossradio.app.data.podcast.toMediaItem
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.rossradio.app.MainActivity
import com.rossradio.app.R
import com.rossradio.app.RossRadioApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays audio in the background. Media3 shows the notification, lock-screen and
 * headset controls from this session; Android Auto will browse it in Phase 5.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val podcasts by lazy { (application as RossRadioApplication).podcasts }
    private val radio by lazy { (application as RossRadioApplication).radio }
    private val library by lazy { AutoLibrary(application as RossRadioApplication) }

    /** Last search typed in the car, kept until it asks for the results. */
    private val searchResults = mutableMapOf<String, List<MediaItem>>()

    // Shown in Android Auto and in the notification while an episode plays.
    private val episodeButtons: ImmutableList<CommandButton> by lazy {
        ImmutableList.of(
            CommandButton.Builder()
                .setDisplayName("Back 10 seconds")
                .setIconResId(R.drawable.ic_seek_back)
                .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .build(),
            CommandButton.Builder()
                .setDisplayName("Forward 30 seconds")
                .setIconResId(R.drawable.ic_seek_forward)
                .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .build(),
        )
    }

    // Last known progress of the episode playing, saved to the database so the
    // next play resumes there.
    private var trackedEpisodeId: String? = null
    private var trackedPositionMs = 0L
    private var trackedDurationMs = 0L

    private var sleepJob: Job? = null
    private var sleepEndsAt = 0L
    private var exoPlayer: ExoPlayer? = null

    // Listening options (Block 4): skip silence and even volume apply to episodes only.
    private val options by lazy { getSharedPreferences("rossradio", MODE_PRIVATE) }
    private val speeds by lazy { getSharedPreferences("podcast_speed", MODE_PRIVATE) }
    private val voiceBoost = VoiceBoost()
    private var currentFeedUrl: String? = null
    private val loadControl = RadioLoadControl()
    private val podcastSettings by lazy { getSharedPreferences(com.rossradio.app.data.Settings.PODCAST_PREFS, MODE_PRIVATE) }
    private var sleepFading = false
    private var shakeListener: android.hardware.SensorEventListener? = null
    private var currentFeedEpisodeId: String? = null
    private var currentPodcastArtwork: String? = null

    // Listening statistics: seconds counted in memory, written every half minute.
    private val listening by lazy { (application as RossRadioApplication).database.listeningDao() }
    private var listenKey: String? = null
    private var listenKind = ""
    private var listenTitle = ""
    private var listenArtwork: String? = null
    private var listenSeconds = 0L
    private var listenPodcastKey: String? = null
    private var listenEpisodeTitle = ""
    private var chapters: List<Chapter> = emptyList()
    private var chaptersJob: Job? = null
    private var sleepAtEnd = false

    // Reconnecting after the network drops (a tunnel, a weak signal).
    private var retryJob: Job? = null
    private var retryAttempt = 0
    private var reconnecting = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(MEDIA_AUDIO, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .setLoadControl(loadControl)
            // Recordings are plain MP3/AAC streams saved to a file: let them seek anyway.
            .setMediaSourceFactory(
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    this,
                    androidx.media3.extractor.DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
                ),
            )
            .build()

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        exoPlayer = player
        val nowPlaying = NowPlayingPlayer(player)
        // Song history: each new on-air text, unless the station repeats the last one.
        nowPlaying.onAirListener = { station, text ->
            val songs = (application as RossRadioApplication).database.songDao()
            val row = com.rossradio.app.data.db.SongEntity(
                stationKey = station.mediaId,
                stationName = station.mediaMetadata.title?.toString().orEmpty(),
                text = text,
                playedAt = System.currentTimeMillis(),
            )
            scope.launch(Dispatchers.IO) {
                runCatching {
                    if (songs.last(row.stationKey)?.text != text) {
                        songs.insert(row)
                        songs.trim()
                    }
                }
            }
        }
        session = MediaLibrarySession.Builder(this, nowPlaying, LibraryCallback())
            .setSessionActivity(openApp)
            .build()

        // The home screen widget follows what the session shows (station + on-air text).
        session?.player?.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = refreshWidget()
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = refreshWidget()
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshWidget()
        })

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && alarmActive && !alarmSoundLogged) {
                    alarmSoundLogged = true
                    com.rossradio.app.alarm.AlarmLog.add(this@PlaybackService, "Sound started")
                }
                if (!isPlaying) {
                    saveProgress()
                    flushListening()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                saveProgress() // the previous episode, from the last tick
                track(player)
                updateButtons(mediaItem)
                onItemChanged(player, mediaItem)
                val movedOn = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                if (movedOn) {
                    // Played items leave the queue; the next episode resumes where it was left.
                    if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
                    resumeQueued(player, mediaItem)
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                saveQueue(player)
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Chapters tagged in the file win over a chapters file from the feed.
                val tagged = Chapters.fromTracks(tracks)
                if (tagged.isNotEmpty()) {
                    chaptersJob?.cancel()
                    setChapters(tagged)
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                // Each podcast remembers its own speed.
                val feed = currentFeedUrl ?: return
                if (player.currentMediaItem?.mediaId?.startsWith(Media.EPISODE_PREFIX) == true) {
                    speeds.edit().putFloat(feed, playbackParameters.speed).apply()
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyListeningOptions(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    saveProgress(ended = true)
                    playFollowingEpisode(player)
                }
                if (playbackState == Player.STATE_READY) {
                    retryAttempt = 0
                    setReconnecting(false)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (alarmActive) com.rossradio.app.alarm.AlarmLog.add(this@PlaybackService, "Player error: ${error.errorCodeName} ${error.cause?.message.orEmpty()}")
                scheduleRetry(player, error)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Headphones unplugged: remember it, to carry on when they're back.
                pausedByUnplugAt = if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    System.currentTimeMillis()
                } else 0L
                if (playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) autoSleepTimer()
                // Paused by the listener while the alarm rings: the alarm is over.
                if (!playWhenReady && alarmActive && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) stopAlarm(pause = false)
                // The listener paused or stopped: stop trying to reconnect.
                if (!playWhenReady) stopRetrying()
                // "End of episode" sleep timer: done once the episode has ended.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepAtEnd) {
                    setSleepTimer(0)
                }
            }
        })
        watchNetwork(player)
        watchHeadphones()
        applyListeningOptions(player)

        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(1_000)
                if (player.isPlaying) {
                    countListening(player)
                    track(player)
                    if (++ticks % 10 == 0) saveProgress()
                }
            }
        }
    }

    /** Seek buttons only make sense for episodes, not for live radio. */
    private fun updateButtons(item: MediaItem?) {
        val isEpisode = item?.mediaId?.startsWith(Media.EPISODE_PREFIX) == true
        session?.setCustomLayout(if (isEpisode) episodeButtons else ImmutableList.of())
    }

    /**
     * Pauses playback after [minutes]; 0 turns the timer off and [SLEEP_END_OF_ITEM]
     * pauses when the current episode ends. The end time is shared with the app.
     */
    private fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        val atEnd = minutes == SLEEP_END_OF_ITEM
        sleepAtEnd = atEnd
        exoPlayer?.pauseAtEndOfMediaItems = atEnd
        if (atEnd) {
            watchShake(false)
            sleepEndsAt = Long.MAX_VALUE
            publishExtras()
            return
        }
        scheduleSleep(if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L)
    }

    /**
     * Pauses at [endsAt] (0: no timer). The last 30 seconds fade out; shaking
     * the phone while the timer runs adds 15 minutes.
     */
    private fun scheduleSleep(endsAt: Long) {
        sleepJob?.cancel()
        sleepJob = null
        if (sleepFading) {
            sleepFading = false
            exoPlayer?.volume = 1f
        }
        sleepEndsAt = endsAt
        publishExtras()
        if (endsAt <= 0) {
            watchShake(false)
            return
        }
        watchShake(true)
        sleepJob = scope.launch {
            val fadeMs = 30_000L
            delay((endsAt - System.currentTimeMillis() - fadeMs).coerceAtLeast(0))
            val player = exoPlayer
            if (player != null && player.isPlaying) {
                sleepFading = true
                val steps = 30
                for (i in 1..steps) {
                    player.volume = 1f - i.toFloat() / steps
                    delay(fadeMs / steps)
                }
            }
            rewindForSleep()
            session?.player?.pause()
            sleepFading = false
            exoPlayer?.volume = 1f
            sleepJob = null
            sleepEndsAt = 0L
            watchShake(false)
            publishExtras()
        }
    }

    /**
     * The sleep timer is stopping an episode: you were probably asleep for the last
     * minutes, so it goes back [SLEEP_REWIND_MS] and picks up from there next time.
     */
    private fun rewindForSleep() {
        val player = exoPlayer ?: return
        if (!settings.rewindAfterSleep.value) return
        if (player.currentMediaItem?.mediaId?.startsWith(Media.EPISODE_PREFIX) != true || player.isCurrentMediaItemLive) return
        player.seekTo((player.currentPosition - SLEEP_REWIND_MS).coerceAtLeast(0))
    }

    /** At night (as set in Settings), pressing play starts the sleep timer by itself. */
    private fun autoSleepTimer() {
        if (alarmActive || sleepEndsAt != 0L || sleepAtEnd) return
        if (!settings.autoSleep.value || !settings.isAutoSleepTime()) return
        val minutes = settings.autoSleepMinutes.value
        setSleepTimer(minutes)
        android.widget.Toast.makeText(this, "Night: sleep timer $minutes min", android.widget.Toast.LENGTH_SHORT).show()
    }

    // ---- Headphones back in --------------------------------------------------------

    private var pausedByUnplugAt = 0L
    private val settings get() = (application as RossRadioApplication).settings
    private var deviceCallback: android.media.AudioDeviceCallback? = null

    /** Headphones plugged back in (wired, USB or Bluetooth) soon after unplugging paused: carry on. */
    private fun watchHeadphones() {
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return
        val headphones = buildSet {
            add(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(android.media.AudioDeviceInfo.TYPE_USB_HEADSET)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>) {
                if (addedDevices.none { it.isSink && it.type in headphones }) return
                val pausedAt = pausedByUnplugAt
                if (pausedAt == 0L || System.currentTimeMillis() - pausedAt > RESUME_WITHIN_MS) return
                if (!settings.resumeOnHeadphones.value) return
                // Bluetooth needs a moment before the sound really goes there.
                scope.launch {
                    delay(1_500)
                    val player = exoPlayer ?: return@launch
                    if (pausedByUnplugAt == pausedAt && !player.playWhenReady && player.mediaItemCount > 0) {
                        pausedByUnplugAt = 0L
                        player.play()
                    }
                }
            }
        }
        audio.registerAudioDeviceCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        deviceCallback = callback
    }

    /** Listens for a shake while the sleep timer runs. */
    private fun watchShake(on: Boolean) {
        val sensors = getSystemService(android.hardware.SensorManager::class.java) ?: return
        if (!on) {
            shakeListener?.let { sensors.unregisterListener(it) }
            shakeListener = null
            return
        }
        if (shakeListener != null) return
        val accelerometer = sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) ?: return
        var lastShake = 0L
        val listener = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(event: android.hardware.SensorEvent) {
                val (x, y, z) = Triple(event.values[0], event.values[1], event.values[2])
                val g = kotlin.math.sqrt(x * x + y * y + z * z) / android.hardware.SensorManager.GRAVITY_EARTH
                val now = System.currentTimeMillis()
                if (g > 2.6f && now - lastShake > 3_000) {
                    lastShake = now
                    extendSleep()
                }
            }

            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit
        }
        shakeListener = listener
        sensors.registerListener(listener, accelerometer, android.hardware.SensorManager.SENSOR_DELAY_UI)
    }

    private fun extendSleep() {
        if (sleepEndsAt <= 0 || sleepAtEnd) return
        scheduleSleep(maxOf(sleepEndsAt, System.currentTimeMillis()) + 15 * 60_000L)
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") getSystemService(android.os.Vibrator::class.java)
            }
            vibrator?.vibrate(android.os.VibrationEffect.createOneShot(120, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
        android.widget.Toast.makeText(this, "Sleep timer: +15 minutes", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** "Play the next episode automatically": the following unplayed episode of the same podcast. */
    private fun playFollowingEpisode(player: ExoPlayer) {
        val item = player.currentMediaItem ?: return
        if (!item.mediaId.startsWith(Media.EPISODE_PREFIX) || sleepAtEnd) return
        val feed = currentFeedUrl ?: return
        if (!podcastSettings.getBoolean("autonext:$feed", com.rossradio.app.data.podcast.isAudiobook(feed))) return
        val id = item.mediaId.removePrefix(Media.EPISODE_PREFIX)
        scope.launch {
            val finished = runCatching { podcasts.episode(id) }.getOrNull() ?: return@launch
            val next = runCatching { podcasts.episodesNow(feed) }.getOrDefault(emptyList())
                .filter { !it.completed && it.id != id && it.publishedAt > finished.publishedAt }
                .minByOrNull { it.publishedAt } ?: return@launch
            if (player.currentMediaItem?.mediaId != item.mediaId || player.playbackState != Player.STATE_ENDED) return@launch
            val resolved = library.resolve(listOf(MediaItem.Builder().setMediaId(Media.EPISODE_PREFIX + next.id).build()), 0, C.TIME_UNSET) {}
            if (resolved.mediaItems.isEmpty()) return@launch
            player.setMediaItems(resolved.mediaItems, 0, resolved.startPositionMs)
            player.prepare()
            player.play()
        }
    }

    /** Back to what is on air now, after listening behind (time shift). */
    private fun goLive() {
        val player = exoPlayer ?: return
        if (!Media.isLive(player.currentMediaItem)) return
        player.stop()
        player.prepare()
        player.play()
    }

    /** Shares the sleep timer, reconnecting state, options and chapters with the app. */
    private fun publishExtras() {
        session?.setSessionExtras(
            Bundle().apply {
                putLong(EXTRA_SLEEP_ENDS_AT, sleepEndsAt)
                putBoolean(EXTRA_RECONNECTING, reconnecting)
                putBoolean(EXTRA_SKIP_SILENCE, options.getBoolean(PREF_SKIP_SILENCE, false))
                putBoolean(EXTRA_EVEN_VOLUME, options.getBoolean(PREF_EVEN_VOLUME, false))
                Chapters.toBundle(chapters, this)
            },
        )
    }

    private fun isEpisode(player: Player) = player.currentMediaItem?.mediaId?.startsWith(Media.EPISODE_PREFIX) == true

    /** Skip silence and even volume for episodes; radio plays untouched. */
    private fun applyListeningOptions(player: ExoPlayer) {
        val episode = isEpisode(player)
        player.skipSilenceEnabled = episode && options.getBoolean(PREF_SKIP_SILENCE, false)
        voiceBoost.apply(player.audioSessionId, episode && options.getBoolean(PREF_EVEN_VOLUME, false))
    }

    /** A new item: its podcast's speed, the options, and its chapters. */
    private fun onItemChanged(player: ExoPlayer, item: MediaItem?) {
        loadControl.timeShift = Media.isLive(item)
        applyListeningOptions(player)
        chaptersJob?.cancel()
        setChapters(emptyList())
        val id = item?.mediaId?.takeIf { it.startsWith(Media.EPISODE_PREFIX) }?.removePrefix(Media.EPISODE_PREFIX)
        if (id == null) {
            currentFeedUrl = null
            if (item != null && player.playbackParameters.speed != 1f) player.setPlaybackSpeed(1f)
            return
        }
        chaptersJob = scope.launch {
            val episode = runCatching { podcasts.episode(id) }.getOrNull() ?: return@launch
            currentFeedUrl = episode.feedUrl
            currentFeedEpisodeId = id
            currentPodcastArtwork = episode.podcastArtworkUrl ?: episode.artworkUrl
            val speed = speeds.getFloat(episode.feedUrl, 1f)
            if (player.playbackParameters.speed != speed) player.setPlaybackSpeed(speed)
            val url = runCatching { podcasts.chaptersUrl(id) }.getOrNull() ?: return@launch
            val list = runCatching { Chapters.fromUrl((application as RossRadioApplication).http, url) }.getOrDefault(emptyList())
            if (list.isNotEmpty() && chapters.isEmpty() && player.currentMediaItem?.mediaId == item.mediaId) setChapters(list)
        }
    }

    private fun setChapters(list: List<Chapter>) {
        if (list == chapters) return
        chapters = list
        publishExtras()
    }

    private fun setReconnecting(value: Boolean) {
        if (reconnecting == value) return
        reconnecting = value
        publishExtras()
    }

    /**
     * After a network error while the listener wants audio, tries again with growing
     * pauses for about three minutes, and at once when the phone is back online.
     */
    private fun scheduleRetry(player: Player, error: PlaybackException) {
        val transient = error.errorCode in TRANSIENT_ERRORS
        if (!transient || !player.playWhenReady || retryAttempt >= RETRY_DELAYS_S.size) {
            stopRetrying()
            return
        }
        setReconnecting(true)
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(RETRY_DELAYS_S[retryAttempt] * 1000L)
            retryNow(player)
        }
    }

    private fun retryNow(player: Player) {
        retryJob?.cancel()
        retryJob = null
        if (player.playerError == null || !player.playWhenReady) return
        retryAttempt++
        // A live stream restarts at the live edge; an episode where it stopped.
        if (Media.isLive(player.currentMediaItem) || player.isCurrentMediaItemLive) player.seekToDefaultPosition()
        player.prepare()
    }

    private fun stopRetrying() {
        retryJob?.cancel()
        retryJob = null
        retryAttempt = 0
        setReconnecting(false)
    }

    /** A queued episode starts where the listener left it, like any other. */
    private fun resumeQueued(player: Player, item: MediaItem?) {
        val id = item?.mediaId?.takeIf { it.startsWith(Media.EPISODE_PREFIX) } ?: return
        scope.launch {
            val episode = runCatching { podcasts.episode(id.removePrefix(Media.EPISODE_PREFIX)) }.getOrNull() ?: return@launch
            val resume = episode.resumePositionMs
            if (resume > 0 && player.currentMediaItem?.mediaId == id && player.currentPosition < 5_000) {
                player.seekTo(resume)
            }
        }
    }

    /** Remembers the episodes waiting after the current one, so the queue survives a restart. */
    private fun saveQueue(player: Player) {
        val upcoming = (player.currentMediaItemIndex + 1 until player.mediaItemCount)
            .map { player.getMediaItemAt(it).mediaId }
            .filter { it.startsWith(Media.EPISODE_PREFIX) }
        getSharedPreferences("rossradio", MODE_PRIVATE).edit()
            .putString(PREF_QUEUE, upcoming.joinToString("\n"))
            .apply()
    }

    private fun watchNetwork(player: Player) {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { if (reconnecting) retryNow(player) }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }.onSuccess { networkCallback = callback }
    }

    // ---- Radio alarm -------------------------------------------------------------

    private var alarmJob: Job? = null
    private var alarmActive = false
    private var alarmSoundLogged = false
    /** False for a scheduled start: plain media, no alarm sound or notification, no fallback tone. */
    private var alarmWakes = true
    private var ringtone: android.media.Ringtone? = null
    private var ringtoneJob: Job? = null

    /**
     * Rings: sets the media volume, starts the chosen station (or My news) quietly
     * and turns it up over a minute. Without sound after 30 s (no network), the
     * phone's alarm tone plays instead. The radio stops by itself after an hour.
     */
    private fun startAlarm(target: String?, volume: Int, fade: Boolean, wakeUp: Boolean = true) {
        val player = exoPlayer ?: return
        alarmJob?.cancel()
        stopRingtone()
        alarmActive = true
        alarmWakes = wakeUp
        alarmSoundLogged = false
        val wake = getSystemService(android.os.PowerManager::class.java)
            ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "RossRadio:alarm")
            ?.apply { acquire(90_000) }
        showAlarmNotification("Starting…")
        alarmJob = scope.launch {
            try {
                val log = { what: String -> com.rossradio.app.alarm.AlarmLog.add(this@PlaybackService, what) }
                log("Looking up: ${target ?: "last station"}")
                val found = runCatching { alarmItems(target) }
                found.exceptionOrNull()?.let { log("Lookup failed: ${it.javaClass.simpleName} ${it.message.orEmpty()}") }
                val items = found.getOrNull()
                if (items == null || items.mediaItems.isEmpty()) {
                    if (wakeUp) {
                        log("Nothing to play: alarm tone")
                        ringtoneFallback()
                    } else {
                        log("Nothing to play")
                        stopAlarm(pause = false)
                    }
                    return@launch
                }
                getSystemService(android.media.AudioManager::class.java)?.takeIf { volume >= 0 }?.let { audio ->
                    // The alarm plays on the alarm stream; the media stream gets the same
                    // level so the radio carries on as loud once the alarm is stopped.
                    val streams = if (wakeUp) listOf(android.media.AudioManager.STREAM_ALARM, android.media.AudioManager.STREAM_MUSIC)
                    else listOf(android.media.AudioManager.STREAM_MUSIC)
                    for (stream in streams) {
                        val max = audio.getStreamMaxVolume(stream)
                        runCatching { audio.setStreamVolume(stream, (max * volume / 100).coerceIn(1, max), 0) }
                    }
                }
                if (wakeUp) useAlarmAudio(player, true)
                val fading = fade && wakeUp
                player.volume = if (fading) 0.05f else 1f
                player.setMediaItems(items.mediaItems, items.startIndex, items.startPositionMs)
                player.prepare()
                player.play()
                log("Playing: " + items.mediaItems.first().mediaMetadata.title + " (" + items.mediaItems.size + " item(s))")
                if (!wakeUp) {
                    // A scheduled start is ordinary listening once the sound is on.
                    launch {
                        var waited = 0
                        while (!player.isPlaying && waited < 60) {
                            delay(1_000)
                            waited++
                        }
                        log(if (player.isPlaying) "Scheduled start: playing" else "Scheduled start: no sound")
                        stopAlarm(pause = false)
                    }
                    return@launch
                }
                setSleepTimer(60)
                showAlarmNotification(items.mediaItems.first().mediaMetadata.run { albumTitle ?: title }?.toString().orEmpty())
                launch {
                    // Still connecting at 30 s: give it until 60 s. Stuck or failed: another of
                    // your stations; only if that is silent too, the alarm tone.
                    var triedBackup = false
                    while (true) {
                        delay(30_000)
                        if (alarmActive && !player.isPlaying && player.playbackState == Player.STATE_BUFFERING && player.playerError == null) {
                            log("Still connecting after 30 s, waiting")
                            delay(30_000)
                        }
                        if (!alarmActive || player.isPlaying) break
                        val backup = if (triedBackup) null else backupStation(player.currentMediaItem?.mediaId)
                        if (backup != null) {
                            triedBackup = true
                            log("No sound: trying ${backup.name}")
                            stopRetrying()
                            player.setMediaItem(backup.toMediaItem())
                            player.prepare()
                            player.play()
                            showAlarmNotification(backup.name)
                            continue
                        }
                        log("No sound (state ${player.playbackState}, error ${player.playerError?.errorCodeName ?: "none"}): alarm tone")
                        ringtoneFallback()
                        break
                    }
                }
                if (fading) {
                    val steps = 30
                    for (i in 1..steps) {
                        delay(2_000)
                        player.volume = 0.05f + 0.95f * i / steps
                    }
                }
                player.volume = 1f
            } finally {
                if (wake?.isHeld == true) wake.release()
            }
        }
    }

    private suspend fun alarmItems(target: String?): MediaSession.MediaItemsWithStartPosition? {
        val app = application as RossRadioApplication
        if (target == com.rossradio.app.alarm.AlarmConfig.TARGET_NEWS) {
            val episodes = runCatching {
                podcasts.newsEpisodes(app.settings.newsFeeds.value, refreshFirst = true, timeoutMs = 5_000)
            }.getOrDefault(emptyList())
            if (episodes.isNotEmpty()) {
                return MediaSession.MediaItemsWithStartPosition(
                    episodes.map { it.toMediaItem() },
                    0,
                    episodes.first().resumePositionMs.takeIf { it > 0 } ?: C.TIME_UNSET,
                )
            }
        }
        // A station, or (news already heard, station gone) the last one played.
        val uuid = target?.takeIf { it.startsWith(Media.RADIO_PREFIX) }?.removePrefix(Media.RADIO_PREFIX)
        val station = uuid?.let { radio.get(it) }
            ?: radio.recentNow().firstOrNull()
            ?: radio.favoritesNow().firstOrNull()
            ?: return null
        runCatching { radio.onPlayed(station) }
        return MediaSession.MediaItemsWithStartPosition(listOf(station.toMediaItem()), 0, C.TIME_UNSET)
    }

    /** Another of your stations for an alarm whose own one is silent: favourites first, then recent ones. */
    private suspend fun backupStation(currentMediaId: String?): com.rossradio.app.data.radio.Station? =
        runCatching { radio.favoritesNow() + radio.recentNow() }.getOrDefault(emptyList())
            .distinctBy { it.uuid }
            .firstOrNull { Media.RADIO_PREFIX + it.uuid != currentMediaId }

    /** No sound from the internet: the phone's own alarm tone, for up to ten minutes. */
    private fun ringtoneFallback() {
        if (ringtone?.isPlaying == true) return
        stopRetrying()
        exoPlayer?.let { it.volume = 1f; it.stop() }
        val uri = android.media.RingtoneManager.getActualDefaultRingtoneUri(this, android.media.RingtoneManager.TYPE_ALARM)
            ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM)
            ?: android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)
        ringtone = runCatching {
            android.media.RingtoneManager.getRingtone(this, uri)?.apply {
                audioAttributes = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
        }.getOrNull()
        showAlarmNotification("No connection: playing the alarm tone")
        ringtoneJob?.cancel()
        ringtoneJob = scope.launch {
            delay(10 * 60_000L)
            stopAlarm(pause = false)
        }
    }

    private fun stopRingtone() {
        ringtoneJob?.cancel()
        ringtoneJob = null
        runCatching { ringtone?.stop() }
        ringtone = null
    }

    private fun stopAlarm(pause: Boolean) {
        if (!alarmActive && ringtone == null) {
            if (pause) exoPlayer?.pause()
            return
        }
        alarmActive = false
        alarmJob?.cancel()
        alarmJob = null
        stopRingtone()
        exoPlayer?.let { useAlarmAudio(it, false) }
        exoPlayer?.volume = 1f
        if (pause) {
            exoPlayer?.pause()
            setSleepTimer(0)
        }
        // Still in the foreground with the alarm's notification (no radio started): leave it.
        if (exoPlayer?.isPlaying != true) {
            runCatching { androidx.core.app.ServiceCompat.stopForeground(this, androidx.core.app.ServiceCompat.STOP_FOREGROUND_DETACH) }
        }
        androidx.core.app.NotificationManagerCompat.from(this).cancel(ALARM_NOTIFICATION_ID)
    }

    /**
     * While the alarm rings the radio plays as an alarm: Android then sends it to the
     * speaker as well as to wired headphones, so it is heard even if they fell out.
     * Unplugging them must not pause it either. Afterwards it is ordinary media again.
     */
    private fun useAlarmAudio(player: ExoPlayer, alarm: Boolean) {
        // Media3 handles audio focus only for media: the alarm plays without asking for it
        // (it must ring anyway), ordinary listening asks for it again afterwards.
        player.setAudioAttributes(if (alarm) ALARM_AUDIO else MEDIA_AUDIO, /* handleAudioFocus = */ !alarm)
        player.setHandleAudioBecomingNoisy(!alarm)
    }

    private fun showAlarmNotification(text: String) {
        val manager = androidx.core.app.NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        runCatching { manager.notify(ALARM_NOTIFICATION_ID, alarmNotification(text, alarmWakes)) }
    }

    private fun alarmNotification(text: String, wake: Boolean = true): android.app.Notification {
        fun action(action: String, code: Int) = PendingIntent.getBroadcast(
            this, code,
            Intent(this, com.rossradio.app.alarm.AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = androidx.core.app.NotificationCompat.Builder(this, com.rossradio.app.work.Notifications.CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (wake) "Radio alarm" else "Scheduled radio")
            .setContentText(text)
            .setContentIntent(com.rossradio.app.work.Notifications.openApp(this))
            .setOnlyAlertOnce(true)
        if (!wake) return builder.setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW).build()
        return builder
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_ALARM)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setDeleteIntent(action(com.rossradio.app.alarm.AlarmReceiver.ACTION_STOP, 11))
            .addAction(0, "Stop", action(com.rossradio.app.alarm.AlarmReceiver.ACTION_STOP, 11))
            .addAction(0, "Snooze ${com.rossradio.app.alarm.Alarms.SNOOZE_MINUTES} min", action(com.rossradio.app.alarm.AlarmReceiver.ACTION_SNOOZE, 12))
            .build()
    }

    /** Called every second of playback: adds it to the station's or podcast's total. */
    private fun countListening(player: Player) {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val key: String
        val kind: String
        val title: String
        val artwork: String?
        when {
            id.startsWith(Media.RADIO_PREFIX) -> {
                key = id
                kind = ListeningEntity.RADIO
                title = item.mediaMetadata.title?.toString() ?: return
                artwork = item.mediaMetadata.artworkUri?.toString()
            }
            id.startsWith(Media.EPISODE_PREFIX) -> {
                // The podcast is looked up when the episode starts; until then, wait.
                if (currentFeedEpisodeId != id.removePrefix(Media.EPISODE_PREFIX)) return
                val feed = currentFeedUrl ?: return
                // Counted per episode too, for "most listened episodes".
                key = ListeningEntity.EPISODE + ":" + id.removePrefix(Media.EPISODE_PREFIX)
                kind = ListeningEntity.PODCAST
                title = (item.mediaMetadata.albumTitle ?: item.mediaMetadata.artist)?.toString() ?: return
                artwork = currentPodcastArtwork
                listenPodcastKey = ListeningEntity.PODCAST + ":" + feed
                listenEpisodeTitle = item.mediaMetadata.title?.toString().orEmpty()
            }
            else -> return
        }
        if (key != listenKey) {
            flushListening()
            listenKey = key
            listenKind = kind
            listenTitle = title
            listenArtwork = artwork
        }
        if (++listenSeconds >= 30) flushListening()
    }

    private fun flushListening() {
        val key = listenKey ?: return
        val seconds = listenSeconds
        if (seconds <= 0) return
        listenSeconds = 0
        val day = java.time.LocalDate.now().toEpochDay()
        val rows = if (listenKind == ListeningEntity.PODCAST) {
            val podcastKey = listenPodcastKey ?: return
            listOf(
                ListeningEntity(day, ListeningEntity.PODCAST, podcastKey, listenTitle, listenArtwork, seconds),
                ListeningEntity(day, ListeningEntity.EPISODE, key, listenEpisodeTitle, null, seconds, parentKey = podcastKey),
            )
        } else {
            listOf(ListeningEntity(day, listenKind, key, listenTitle, listenArtwork, seconds))
        }
        scope.launch {
            withContext(NonCancellable + Dispatchers.IO) { rows.forEach { runCatching { listening.add(it) } } }
        }
    }

    private fun track(player: Player) {
        val id = player.currentMediaItem?.mediaId
        if (id == null || !id.startsWith(Media.EPISODE_PREFIX)) {
            trackedEpisodeId = null
            return
        }
        trackedEpisodeId = id.removePrefix(Media.EPISODE_PREFIX)
        trackedPositionMs = player.currentPosition
        trackedDurationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
    }

    private fun saveProgress(ended: Boolean = false) {
        val player = session?.player
        // Prefer the live position when the tracked episode is still the current item.
        if (player != null && player.currentMediaItem?.mediaId == trackedEpisodeId?.let { Media.EPISODE_PREFIX + it }) {
            track(player)
        }
        val id = trackedEpisodeId ?: return
        val position = trackedPositionMs
        val duration = trackedDurationMs
        val stillPlaying = player?.currentMediaItem?.mediaId == Media.EPISODE_PREFIX + id
        scope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { podcasts.saveProgress(id, position, duration, ended, stillPlaying) }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_ALARM) {
            // Foreground first (within Android's 5 seconds), then the station.
            val foreground = runCatching {
                androidx.core.app.ServiceCompat.startForeground(
                    this,
                    ALARM_NOTIFICATION_ID,
                    alarmNotification("Starting…", wake = intent.getBooleanExtra(ARG_ALARM_WAKE, true)),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
                )
            }
            com.rossradio.app.alarm.AlarmLog.add(
                this,
                foreground.exceptionOrNull()?.let { "Foreground refused: ${it.javaClass.simpleName} ${it.message.orEmpty()}" } ?: "Player in the foreground",
            )
            startAlarm(
                intent.getStringExtra(ARG_ALARM_TARGET),
                intent.getIntExtra(ARG_ALARM_VOLUME, 50),
                intent.getBooleanExtra(ARG_ALARM_FADE, true),
                intent.getBooleanExtra(ARG_ALARM_WAKE, true),
            )
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        watchShake(false)
        stopRingtone()
        saveProgress()
        flushListening()
        session?.player?.let { p -> refreshWidget(p, playing = false) }
        voiceBoost.release()
        networkCallback?.let { cb -> runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        deviceCallback?.let { cb -> runCatching { getSystemService(android.media.AudioManager::class.java)?.unregisterAudioDeviceCallback(cb) } }
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private fun refreshWidget() {
        session?.player?.let { refreshWidget(it, it.isPlaying) }
    }

    private fun refreshWidget(player: Player, playing: Boolean) {
        val item = player.currentMediaItem ?: return
        val meta = player.mediaMetadata
        runCatching {
            PlayerWidget.update(
                this,
                title = (meta.title ?: item.mediaMetadata.title)?.toString().orEmpty(),
                subtitle = (meta.artist ?: item.mediaMetadata.artist)?.toString().orEmpty(),
                artworkUrl = (item.mediaMetadata.artworkUri ?: meta.artworkUri)?.toString(),
                isPlaying = playing,
                mediaId = item.mediaId.takeIf { it.isNotEmpty() },
            )
        }
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        // Bluetooth play button or the system media controls with nothing loaded: resume the last item.
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future<MediaSession.MediaItemsWithStartPosition> {
            val id = PlayerWidget.lastItemId(this@PlaybackService)
                ?: throw UnsupportedOperationException("Nothing to resume")
            library.resolve(listOf(MediaItem.Builder().setMediaId(id).build()), 0, C.TIME_UNSET) { station ->
                scope.launch { runCatching { radio.onPlayed(station) } }
            }
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(ACTION_SLEEP_TIMER, Bundle.EMPTY))
                .add(SessionCommand(ACTION_OPTIONS, Bundle.EMPTY))
                .add(SessionCommand(ACTION_GO_LIVE, Bundle.EMPTY))
                .apply {
                    // Only RossRadio itself (its alarm) may start or stop the alarm.
                    if (controller.packageName == packageName) {
                        add(SessionCommand(ACTION_ALARM, Bundle.EMPTY))
                        add(SessionCommand(ACTION_ALARM_STOP, Bundle.EMPTY))
                    }
                }
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_SLEEP_TIMER) {
                setSleepTimer(args.getInt(ARG_MINUTES, 0))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_ALARM && controller.packageName == packageName) {
                startAlarm(
                    args.getString(ARG_ALARM_TARGET),
                    args.getInt(ARG_ALARM_VOLUME, 50),
                    args.getBoolean(ARG_ALARM_FADE, true),
                    args.getBoolean(ARG_ALARM_WAKE, true),
                )
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_ALARM_STOP && controller.packageName == packageName) {
                stopAlarm(pause = true)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_GO_LIVE) {
                goLive()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == ACTION_OPTIONS) {
                options.edit().apply {
                    if (args.containsKey(PREF_SKIP_SILENCE)) putBoolean(PREF_SKIP_SILENCE, args.getBoolean(PREF_SKIP_SILENCE))
                    if (args.containsKey(PREF_EVEN_VOLUME)) putBoolean(PREF_EVEN_VOLUME, args.getBoolean(PREF_EVEN_VOLUME))
                }.apply()
                exoPlayer?.let(::applyListeningOptions)
                publishExtras()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootParams = LibraryParams.Builder().setExtras(library.rootExtras()).build()
            return Futures.immediateFuture(LibraryResult.ofItem(library.rootItem(), rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future<LibraryResult<ImmutableList<MediaItem>>> {
            val all = runCatching { library.children(parentId) }.getOrDefault(emptyList())
            LibraryResult.ofItemList(paged(all, page, pageSize), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future<LibraryResult<MediaItem>> {
            val item = runCatching { library.item(mediaId) }.getOrNull()
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            scope.launch {
                val results = runCatching { library.search(query) }.getOrDefault(emptyList())
                searchResults[query] = results
                session.notifySearchResultChanged(browser, query, results.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future<LibraryResult<ImmutableList<MediaItem>>> {
            val results = searchResults[query] ?: runCatching { library.search(query) }.getOrDefault(emptyList())
            LibraryResult.ofItemList(paged(results, page, pageSize), params)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Something else chosen while the alarm rings: the alarm is over.
            if (alarmActive) stopAlarm(pause = false)
            return scope.future<MediaSession.MediaItemsWithStartPosition> {
                library.resolve(mediaItems, startIndex, startPositionMs) { station ->
                    scope.launch { runCatching { radio.onPlayed(station) } }
                }
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map(Media::resolve).toMutableList())
    }

    private fun paged(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return ImmutableList.copyOf(items)
        val from = (page * pageSize).coerceAtMost(items.size)
        return ImmutableList.copyOf(items.subList(from, (from + pageSize).coerceAtMost(items.size)))
    }

    companion object {
        private val MEDIA_AUDIO = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        private val ALARM_AUDIO = AudioAttributes.Builder()
            .setUsage(C.USAGE_ALARM)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        const val ACTION_SLEEP_TIMER = "com.rossradio.app.SLEEP_TIMER"
        const val ACTION_ALARM = "com.rossradio.app.ALARM"
        const val ACTION_GO_LIVE = "com.rossradio.app.GO_LIVE"
        const val ACTION_ALARM_STOP = "com.rossradio.app.ALARM_STOP"
        const val ARG_ALARM_TARGET = "target"
        const val ARG_ALARM_VOLUME = "volume"
        const val ARG_ALARM_FADE = "fade"
        const val ARG_ALARM_WAKE = "wake"
        private const val SLEEP_REWIND_MS = 5 * 60_000L
        private const val RESUME_WITHIN_MS = 30 * 60_000L
        private const val ALARM_NOTIFICATION_ID = 4242
        const val ARG_MINUTES = "minutes"
        const val EXTRA_SLEEP_ENDS_AT = "sleepEndsAt"
        const val EXTRA_RECONNECTING = "reconnecting"
        const val EXTRA_SKIP_SILENCE = "skipSilence"
        const val EXTRA_EVEN_VOLUME = "evenVolume"
        /** Changes listening options; args carry [PREF_SKIP_SILENCE] and/or [PREF_EVEN_VOLUME]. */
        const val ACTION_OPTIONS = "com.rossradio.app.OPTIONS"
        const val PREF_SKIP_SILENCE = "skip_silence"
        const val PREF_EVEN_VOLUME = "even_volume"
        /** Sleep timer value meaning "when this episode ends". */
        const val SLEEP_END_OF_ITEM = -1
        /** Media ids of the queued episodes, one per line. */
        const val PREF_QUEUE = "up_next"

        /** Pauses between reconnection attempts, in seconds: about three and a half minutes in all. */
        private val RETRY_DELAYS_S = listOf(2, 4, 8, 15, 30, 30, 30, 30, 30, 30)

        private val TRANSIENT_ERRORS = setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_TIMEOUT,
        )
    }
}
