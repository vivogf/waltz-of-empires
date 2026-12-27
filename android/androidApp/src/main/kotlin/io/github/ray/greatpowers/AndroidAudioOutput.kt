package io.github.ray.greatpowers

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.ray.greatpowers.shared.ui.TurnCue

internal interface AudioPlayer {
    fun setLooping(loop: Boolean)
    fun setVolume(volume: Float)
    fun setOnPreparedListener(listener: (() -> Unit)?)
    fun setOnCompletionListener(listener: (() -> Unit)?)
    fun setOnErrorListener(listener: ((Int, Int) -> Boolean)?)
    fun prepareAsync()
    fun start()
    fun pause()
    fun isPlaying(): Boolean
    fun setNextMediaPlayer(next: AudioPlayer?)
    val duration: Int
    val currentPosition: Int
    fun release()
}

internal interface AudioPlatform {
    val debug: Boolean
    fun rawResourceId(name: String): Int
    fun newPlayer(raw: Int): AudioPlayer
    fun logDebug(message: String)
    fun logWarn(message: String, error: Throwable? = null)
    fun requestFocus(onFocusChange: (FocusChange) -> Unit): Boolean
    fun abandonFocus()
}

private const val TAG = "WaltzAudio"

internal class AndroidAudioOutput(
    private val onFocusChange: (FocusChange) -> Unit,
    private val onCueEnd: () -> Unit,
    private val platform: AudioPlatform,
) : AudioOutput {
    constructor(
        context: Context,
        onFocusChange: (FocusChange) -> Unit,
        onCueEnd: () -> Unit,
    ) : this(onFocusChange, onCueEnd, AndroidAudioPlatform(context))

    private enum class TrackKind { Menu, Gameplay }

    private class Sound(
        val player: AudioPlayer,
        val label: String,
        val gameplayIndex: Int? = null,
    ) {
        var prepared = false
        var started = false
        var released = false
    }

    private var musicKind: TrackKind? = null
    private var musicShouldPlay = false
    private var playlist: AmbientPlaylist? = null
    private var playlistStarted = false
    private var current: Sound? = null
    private var next: Sound? = null
    private var cueSound: Sound? = null
    private var menuRetryUsed = false
    private var closed = false

    private val menuTrack = platform.rawResourceId("waltz_ambient_00")
    private val gameplayTracks = IntArray(AmbientPlaylist.GAMEPLAY_TRACK_COUNT) { index ->
        val number = (index + 1).toString().padStart(2, '0')
        platform.rawResourceId("waltz_ambient_$number")
    }
    private val cueTracks = TurnCue.entries.associateWith { cue ->
        val (name, label) = when (cue) {
            TurnCue.Resolved -> "waltz_gong" to "gong"
            TurnCue.Built -> "cue_build" to "build"
            TurnCue.Battle -> "cue_battle" to "battle"
            TurnCue.Victory -> "cue_victory" to "victory"
            TurnCue.Defeat -> "cue_defeat" to "defeat"
        }
        platform.rawResourceId(name) to label
    }
    private val hasSoundtrack = menuTrack != 0 && gameplayTracks.all { it != 0 } &&
        cueTracks.values.all { (raw, _) -> raw != 0 }

    override fun requestFocus(): Boolean = hasSoundtrack && platform.requestFocus(onFocusChange)

    override fun abandonFocus() {
        if (hasSoundtrack) platform.abandonFocus()
    }

    override fun setMusic(track: MusicTrack?, playing: Boolean) {
        if (!hasSoundtrack) return
        val kind = track?.let(::kindOf)
        if (kind == musicKind && playing == musicShouldPlay) {
            if (playing && kind == TrackKind.Menu && current == null && !menuRetryUsed && !closed) {
                loadMenu()
            }
            return
        }
        val sameKind = kind == musicKind
        val wasPlaying = musicShouldPlay
        if (kind != musicKind) {
            releaseMusic()
            musicKind = kind
            playlist = if (kind == TrackKind.Gameplay) AmbientPlaylist(gameplayTracks.size) else null
            playlistStarted = false
            menuRetryUsed = false
        }
        if (playing != musicShouldPlay) menuRetryUsed = false
        musicShouldPlay = playing
        if (kind == null) return
        if (!playing) {
            if (wasPlaying && kind == TrackKind.Gameplay) settleCompletedWhileStopping()
            disarmNext()
            current?.let(::pauseSlot)
            next?.let(::pauseSlot)
            return
        }
        if (current == null) {
            if (sameKind && kind == TrackKind.Gameplay && !wasPlaying && playing) {
                playlist?.resetFailedIfExhausted()
            }
            loadCurrent(kind, nextTrack = playlistStarted)
        }
        current?.let { slot ->
            if (slot.prepared && !slot.released) {
                if (kind == TrackKind.Gameplay) preloadNext()
                startSlot(slot)
            }
        }
    }

    private fun kindOf(track: MusicTrack): TrackKind =
        if (track == MusicTrack.Menu) TrackKind.Menu else TrackKind.Gameplay

    private fun loadCurrent(kind: TrackKind, nextTrack: Boolean) {
        if (closed) return
        if (kind == TrackKind.Menu) {
            loadMenu()
            return
        }
        val list = playlist ?: return
        var index = if (nextTrack) list.advance() else list.start()
        if (!nextTrack) playlistStarted = true
        var attempts = 0
        while (index != null && attempts < gameplayTracks.size) {
            attempts++
            val slot = openMusic(
                raw = gameplayTracks[index],
                label = "gameplay_${index + 1}",
                loop = false,
                gameplayIndex = index,
            )
            if (slot != null && !slot.released) {
                current = slot
                return
            }
            list.markFailed(index)
            index = list.advance()
        }
    }

    private fun loadMenu(retrying: Boolean = false) {
        if (closed || musicKind != TrackKind.Menu || !musicShouldPlay) return
        if (retrying) {
            if (menuRetryUsed) return
            menuRetryUsed = true
            debugLog("menu retry")
        }
        val slot = openMusic(menuTrack, "menu", loop = true, gameplayIndex = null)
        if (slot != null && !slot.released) {
            current = slot
            return
        }
        if (!retrying) loadMenu(retrying = true)
    }

    private fun openMusic(raw: Int, label: String, loop: Boolean, gameplayIndex: Int?): Sound? = open(
        raw = raw,
        label = label,
        loop = loop,
        volume = MUSIC_VOLUME,
        gameplayIndex = gameplayIndex,
        onPrepared = ::onMusicPrepared,
        onCompletion = ::onMusicCompletion,
        onError = ::onMusicError,
    )

    private fun preloadNext(attempts: Int = 0) {
        if (closed || musicKind != TrackKind.Gameplay || !musicShouldPlay) return
        val cur = current ?: return
        if (cur.released || !cur.prepared) return
        next?.let { pending ->
            if (!pending.released && pending.prepared) attachNext(cur, pending)
            return
        }
        if (attempts >= gameplayTracks.size) return
        val list = playlist ?: return
        val index = list.reserveNext() ?: return
        val slot = openMusic(
            raw = gameplayTracks[index],
            label = "gameplay_${index + 1}",
            loop = false,
            gameplayIndex = index,
        )
        if (slot == null || slot.released) {
            list.markFailed(index)
            preloadNext(attempts + 1)
            return
        }
        next = slot
    }

    private fun attachNext(cur: Sound, slot: Sound) {
        if (closed || musicKind != TrackKind.Gameplay || !musicShouldPlay || cur.released || slot.released) {
            releaseNext()
            return
        }
        try {
            cur.player.setNextMediaPlayer(slot.player)
        } catch (e: IllegalStateException) {
            platform.logWarn("Cannot queue the next track", e)
            releaseNext()
            slot.gameplayIndex?.let { playlist?.markFailed(it) }
            if (musicShouldPlay && !closed) preloadNext()
        }
    }

    private fun onMusicPrepared(slot: Sound) {
        if (slot.released) return
        when (slot) {
            current -> {
                if (musicShouldPlay && !closed) {
                    if (startSlot(slot) && musicKind == TrackKind.Gameplay) preloadNext()
                }
            }
            next -> {
                if (closed || musicKind != TrackKind.Gameplay) {
                    releaseNext()
                } else if (musicShouldPlay) {
                    current?.let { cur -> if (!cur.released && cur.prepared) attachNext(cur, slot) }
                }
            }
            else -> releaseSlot(slot)
        }
    }

    private fun onMusicCompletion(slot: Sound) {
        if (slot.released) return
        when (slot) {
            current -> {
                val pending = next
                if (pending != null && !pending.released) {
                    promoteCurrent(slot, pending, play = musicShouldPlay && !closed)
                } else {
                    releaseNext()
                    releaseSlot(slot)
                    current = null
                    if (musicShouldPlay && !closed) musicKind?.let { loadCurrent(it, nextTrack = true) }
                }
            }
            next -> {
                // A completion from a successor means the previous player's completion callback
                // was missed: it had already transitioned to this one, which has now ended too.
                val old = current
                next = null
                if (old != null && old !== slot) {
                    runCatching { if (!old.released && old.prepared) old.player.setNextMediaPlayer(null) }
                    releaseSlot(old)
                }
                releaseSlot(slot)
                current = null
                if (musicKind == TrackKind.Gameplay) playlist?.advance()
                val kind = musicKind
                if (musicShouldPlay && !closed && kind != null) {
                    loadCurrent(kind, nextTrack = true)
                }
            }
            else -> releaseSlot(slot)
        }
    }

    private fun onMusicError(slot: Sound) {
        if (slot.released) return
        when (slot) {
            current -> {
                slot.gameplayIndex?.let { playlist?.markFailed(it) }
                val pending = next
                if (pending != null && !pending.released) {
                    promoteCurrent(slot, pending, play = musicShouldPlay && !closed)
                } else {
                    releaseNext()
                    releaseSlot(slot)
                    current = null
                    if (musicShouldPlay && !closed) {
                        when (musicKind) {
                            TrackKind.Menu -> loadMenu(retrying = true)
                            TrackKind.Gameplay -> loadCurrent(TrackKind.Gameplay, nextTrack = true)
                            null -> Unit
                        }
                    }
                }
            }
            next -> {
                val index = slot.gameplayIndex
                releaseNext()
                index?.let { playlist?.markFailed(it) }
                if (musicShouldPlay && !closed && musicKind == TrackKind.Gameplay) preloadNext()
            }
            else -> releaseSlot(slot)
        }
    }

    private fun promoteCurrent(old: Sound, replacement: Sound, play: Boolean) {
        runCatching { if (!old.released && old.prepared) old.player.setNextMediaPlayer(null) }
        if (next === replacement) next = null
        releaseSlot(old)
        current = replacement
        if (musicKind == TrackKind.Gameplay) playlist?.advance()
        if (play) {
            if (startSlot(replacement) && musicKind == TrackKind.Gameplay) preloadNext()
        } else {
            val playing = runCatching { replacement.player.isPlaying() }.getOrDefault(false)
            if (playing && !replacement.started) {
                replacement.started = true
                debugLog("track start ${replacement.label}")
            }
            pauseSlot(replacement)
        }
    }

    private fun settleCompletedWhileStopping() {
        val cur = current ?: return
        val pending = next ?: return
        if (cur.released || !cur.prepared || pending.released || !pending.prepared) return
        val nextPlaying = runCatching { pending.player.isPlaying() }.getOrDefault(false)
        val curPlaying = runCatching { cur.player.isPlaying() }.getOrDefault(false)
        val ended = !curPlaying && cur.started && atEnd(cur)
        if (nextPlaying || ended) promoteCurrent(cur, pending, play = false)
    }

    private fun atEnd(slot: Sound): Boolean = runCatching {
        val duration = slot.player.duration
        duration > 0 && slot.player.currentPosition >= duration - END_TOLERANCE_MS
    }.getOrDefault(false)

    private fun startSlot(slot: Sound): Boolean {
        if (slot.released || !slot.prepared) return false
        val alreadyPlaying = runCatching { slot.player.isPlaying() }.getOrDefault(false)
        if (alreadyPlaying) {
            if (!slot.started) {
                slot.started = true
                debugLog("track start ${slot.label}")
            }
            return true
        }
        return try {
            slot.player.start()
            val first = !slot.started
            slot.started = true
            if (first) debugLog("track start ${slot.label}")
            true
        } catch (e: IllegalStateException) {
            platform.logWarn("Cannot start ${slot.label}", e)
            onMusicError(slot)
            false
        }
    }

    private fun pauseSlot(slot: Sound) {
        if (slot.released || !slot.prepared) return
        try {
            if (slot.player.isPlaying()) {
                if (!slot.started) {
                    slot.started = true
                    debugLog("track start ${slot.label}")
                }
                slot.player.pause()
            }
        } catch (e: IllegalStateException) {
            platform.logWarn("Cannot pause ${slot.label}", e)
        }
    }

    private fun disarmNext() {
        val cur = current ?: return
        if (!cur.released && cur.prepared) {
            runCatching { cur.player.setNextMediaPlayer(null) }
        }
    }

    private fun releaseNext() {
        val pending = next ?: return
        next = null
        runCatching { current?.let { if (!it.released && it.prepared) it.player.setNextMediaPlayer(null) } }
        releaseSlot(pending)
    }

    private fun releaseMusic() {
        runCatching { current?.let { if (!it.released && it.prepared) it.player.setNextMediaPlayer(null) } }
        val pending = next
        next = null
        releaseSlot(pending)
        val slot = current
        current = null
        releaseSlot(slot)
        playlist = null
        playlistStarted = false
    }

    private fun releaseSlot(slot: Sound?) {
        if (slot == null || slot.released) return
        slot.released = true
        runCatching { slot.player.setOnPreparedListener(null) }
        runCatching { slot.player.setOnCompletionListener(null) }
        runCatching { slot.player.setOnErrorListener(null) }
        runCatching { slot.player.release() }
    }

    override fun playCue(cue: TurnCue): Boolean {
        if (!hasSoundtrack) return false
        stopCue()
        val (raw, label) = cueTracks.getValue(cue)
        val volume = when (cue) {
            TurnCue.Resolved, TurnCue.Built, TurnCue.Battle -> GONG_VOLUME
            TurnCue.Victory -> OLD_MASTER_CUE_VOLUME
            TurnCue.Defeat -> OLD_MASTER_CUE_VOLUME
        }
        debugMusic("cue begin $label")
        val slot = open(
            raw = raw,
            label = label,
            loop = false,
            volume = volume,
            gameplayIndex = null,
            onPrepared = ::onCuePrepared,
            onCompletion = ::onCueEnded,
            onError = ::onCueEnded,
        ) ?: run {
            debugMusic("cue end $label")
            return false
        }
        cueSound = slot
        return true
    }

    private fun onCuePrepared(slot: Sound) {
        if (slot !== cueSound || slot.released) {
            releaseSlot(slot)
            return
        }
        try {
            if (!slot.player.isPlaying()) slot.player.start()
            slot.started = true
            debugLog("cue start ${slot.label}")
        } catch (e: IllegalStateException) {
            platform.logWarn("Cannot start ${slot.label}", e)
            releaseCue(slot, notify = true)
        }
    }

    private fun onCueEnded(slot: Sound) = releaseCue(slot, notify = true)

    private fun releaseCue(slot: Sound, notify: Boolean) {
        if (slot !== cueSound) {
            releaseSlot(slot)
            return
        }
        cueSound = null
        releaseSlot(slot)
        debugMusic("cue end ${slot.label}")
        if (notify && !closed) onCueEnd()
    }

    override fun stopCue() {
        val slot = cueSound ?: return
        cueSound = null
        releaseSlot(slot)
        debugMusic("cue end ${slot.label}")
    }

    fun close() {
        closed = true
        stopCue()
        releaseMusic()
        musicKind = null
        musicShouldPlay = false
        abandonFocus()
    }

    private fun open(
        raw: Int,
        label: String,
        loop: Boolean,
        volume: Float,
        gameplayIndex: Int?,
        onPrepared: (Sound) -> Unit,
        onCompletion: (Sound) -> Unit,
        onError: (Sound) -> Unit,
    ): Sound? {
        var slot: Sound? = null
        return try {
            val created = Sound(platform.newPlayer(raw), label, gameplayIndex)
            slot = created
            val player = created.player
            player.setLooping(loop)
            player.setVolume(volume)
            player.setOnPreparedListener {
                if (created.released) return@setOnPreparedListener
                created.prepared = true
                onPrepared(created)
            }
            player.setOnCompletionListener {
                if (created.released) return@setOnCompletionListener
                onCompletion(created)
            }
            player.setOnErrorListener { what, extra ->
                if (created.released) return@setOnErrorListener true
                platform.logWarn("Playback failed: $label ($what/$extra)")
                onError(created)
                true
            }
            player.prepareAsync()
            created
        } catch (e: Exception) {
            slot?.let(::releaseSlot)
            platform.logWarn("Cannot open bundled audio $label", e)
            null
        }
    }

    private fun debugLog(message: String) {
        if (platform.debug) platform.logDebug(message)
    }

    private fun debugMusic(event: String) {
        if (!platform.debug) return
        val slot = current
        val playing = if (slot == null || slot.released) false else
            runCatching { slot.player.isPlaying() }.getOrDefault(false)
        val position = if (slot == null || slot.released) -1 else
            runCatching { slot.player.currentPosition }.getOrDefault(-1)
        platform.logDebug("$event musicPlaying=$playing musicPosition=$position")
    }

    private companion object {
        // The map masters are 11 LU quieter than the menu on both platforms.
        const val MUSIC_VOLUME = 0.40f
        const val GONG_VOLUME = 0.40f
        // The older victory and defeat masters are louder; keep them distinct but quieter.
        const val OLD_MASTER_CUE_MULTIPLIER = 0.70f
        const val OLD_MASTER_CUE_VOLUME = GONG_VOLUME * OLD_MASTER_CUE_MULTIPLIER
        const val END_TOLERANCE_MS = 100

    }
}

private class AndroidAudioPlatform(private val context: Context) : AudioPlatform {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private var focusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var abandon: (() -> Unit)? = null

    override val debug: Boolean get() = BuildConfig.DEBUG

    @SuppressLint("DiscouragedApi")
    override fun rawResourceId(name: String): Int = context.resources.getIdentifier(name, "raw", context.packageName)

    override fun newPlayer(raw: Int): AudioPlayer {
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(attributes)
            requireNotNull(context.resources.openRawResourceFd(raw)).use {
                player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            return MediaPlayerAudioPlayer(player)
        } catch (e: Exception) {
            runCatching { player.release() }
            throw e
        }
    }

    override fun logDebug(message: String) {
        Log.d(TAG, message)
    }

    override fun logWarn(message: String, error: Throwable?) {
        if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
    }

    @Suppress("DEPRECATION")
    override fun requestFocus(onFocusChange: (FocusChange) -> Unit): Boolean {
        val listener = object : AudioManager.OnAudioFocusChangeListener {
            override fun onAudioFocusChange(change: Int) {
                if (focusListener !== this) return
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> onFocusChange(FocusChange.Gain)
                    AudioManager.AUDIOFOCUS_LOSS -> onFocusChange(FocusChange.Loss)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocusChange(FocusChange.TemporaryLoss)
                }
            }
        }
        val release: () -> Unit
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(listener, handler)
                .build()
            release = { manager.abandonAudioFocusRequest(request) }
            manager.requestAudioFocus(request)
        } else {
            release = { manager.abandonAudioFocus(listener) }
            manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusListener = listener
        abandon = release
        return true
    }

    override fun abandonFocus() {
        focusListener = null
        abandon?.invoke()
        abandon = null
    }
}

private class MediaPlayerAudioPlayer(private val player: MediaPlayer) : AudioPlayer {
    override fun setLooping(loop: Boolean) {
        player.isLooping = loop
    }

    override fun setVolume(volume: Float) {
        player.setVolume(volume, volume)
    }

    override fun setOnPreparedListener(listener: (() -> Unit)?) {
        if (listener == null) {
            player.setOnPreparedListener(null)
        } else {
            player.setOnPreparedListener { prepared ->
                if (prepared === player) listener()
            }
        }
    }

    override fun setOnCompletionListener(listener: (() -> Unit)?) {
        if (listener == null) {
            player.setOnCompletionListener(null)
        } else {
            player.setOnCompletionListener { completed ->
                if (completed === player) listener()
            }
        }
    }

    override fun setOnErrorListener(listener: ((Int, Int) -> Boolean)?) {
        if (listener == null) {
            player.setOnErrorListener(null)
        } else {
            player.setOnErrorListener { failed, what, extra ->
                if (failed !== player) true else listener(what, extra)
            }
        }
    }

    override fun prepareAsync() {
        player.prepareAsync()
    }

    override fun start() {
        player.start()
    }

    override fun pause() {
        player.pause()
    }

    override fun isPlaying(): Boolean = player.isPlaying

    override fun setNextMediaPlayer(next: AudioPlayer?) {
        player.setNextMediaPlayer((next as? MediaPlayerAudioPlayer)?.player)
    }

    override val duration: Int get() = player.duration
    override val currentPosition: Int get() = player.currentPosition

    override fun release() {
        player.release()
    }
}
