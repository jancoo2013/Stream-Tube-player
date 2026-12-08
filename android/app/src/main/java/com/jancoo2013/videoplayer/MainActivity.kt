package com.jancoo2013.videoplayer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import java.util.concurrent.Executors
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import com.jancoo2013.extractorlab.MediaHttp

internal enum class PlaybackState { EMPTY, LOADING, PLAYING, PAUSED, ENDED, ERROR }

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MainActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private var input by mutableStateOf("")
    private var activeSource by mutableStateOf<PlaybackSource?>(null)
    private var state by mutableStateOf(PlaybackState.EMPTY)
    private var playbackError by mutableStateOf<String?>(null)
    private var inputError by mutableStateOf<Int?>(null)
    private var accessNotice by mutableStateOf(false)
    private var nativeStatus by mutableStateOf(R.string.rust_checking)
    private val nativeWorker = Executors.newSingleThreadExecutor()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refreshState()
        }
        override fun onPlayerError(error: PlaybackException) {
            // Error code only: exception messages may contain private URLs.
            playbackError = error.errorCodeName
            state = PlaybackState.ERROR
        }
    }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val source = PlaybackSource.local(uri.toString())
            if (source == null) {
                inputError = R.string.invalid_file
            } else {
                accessNotice = try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    false
                } catch (_: SecurityException) {
                    true
                } catch (_: IllegalArgumentException) {
                    true
                }
                load(source, autoplay = true)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            addListener(listener)
        }

        val retained = lastCustomNonConfigurationInstance as? PrivateInput
        input = retained?.text ?: savedInstanceState?.getString(KEY_INPUT).orEmpty()
        accessNotice = savedInstanceState?.getBoolean(KEY_ACCESS_NOTICE) ?: false
        (retained?.source ?: PlaybackSource.restore(
            savedInstanceState?.getString(KEY_SOURCE_KIND),
            savedInstanceState?.getString(KEY_SOURCE)
        ))?.let {
            // Rotation/process recreation restores position but never starts audio by itself.
            load(it, savedInstanceState?.getLong(KEY_POSITION) ?: 0L, autoplay = false)
        }

        nativeWorker.execute {
            val status = if (NativeCore.probe()) R.string.rust_ready else R.string.rust_unavailable
            runOnUiThread { if (!isDestroyed) nativeStatus = status }
        }

        setContent {
            VideoplayerScreen(
                player = player,
                input = input,
                activeSource = activeSource,
                state = state,
                playbackError = playbackError,
                inputError = inputError,
                accessNotice = accessNotice,
                nativeStatus = nativeStatus,
                onSearch = { player.pause(); finish() },
                onLab = { player.pause(); startActivity(Intent(this, StreamLabActivity::class.java)) },
                onInput = { input = it; inputError = null },
                onOpenUrl = ::openUrl,
                onOpenFile = { picker.launch(arrayOf("video/*")) },
                onRetry = {
                    activeSource?.let { load(it, player.currentPosition, autoplay = true) }
                }
            )
        }
    }

    private fun openUrl() {
        val source = PlaybackSource.network(input)
        if (source == null) {
            inputError = R.string.invalid_url
            return
        }
        accessNotice = false
        load(source, autoplay = true)
    }

    private fun load(source: PlaybackSource, position: Long = 0L, autoplay: Boolean) {
        val previous = activeSource
        inputError = null
        playbackError = null
        activeSource = source
        state = PlaybackState.LOADING
        player.playWhenReady = false
        val http = MediaHttp.factory(false)
        val delegate = if (source.kind == SourceKind.LOCAL) DefaultDataSource.Factory(this, http) else http
        val scoped = ResolvingDataSource.Factory(delegate) { spec ->
            val uri = spec.uri.toString()
            if (!source.permitsRead(uri)) throw java.io.IOException("Media resource rejected")
            spec
        }
        player.setMediaSource(DefaultMediaSourceFactory(scoped).createMediaSource(MediaItem.fromUri(source.value)),
            position.coerceAtLeast(0L))
        player.prepare()
        player.playWhenReady = autoplay
        if (previous?.kind == SourceKind.LOCAL && previous != source) {
            // The prototype owns only the active document grant.
            try {
                contentResolver.releasePersistableUriPermission(
                    Uri.parse(previous.value), Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Some providers give temporary access only.
            } catch (_: IllegalArgumentException) {
                // The provider or permission may have disappeared.
            }
        }
        refreshState()
    }

    private fun refreshState() {
        state = when {
            activeSource == null -> PlaybackState.EMPTY
            player.playerError != null -> PlaybackState.ERROR
            player.playbackState == Player.STATE_BUFFERING -> PlaybackState.LOADING
            player.playbackState == Player.STATE_ENDED -> PlaybackState.ENDED
            player.isPlaying -> PlaybackState.PLAYING
            player.playbackState == Player.STATE_READY -> PlaybackState.PAUSED
            else -> PlaybackState.LOADING
        }
        playbackError = player.playerError?.errorCodeName
    }

    private data class PrivateInput(val text: String, val source: PlaybackSource?)

    @Deprecated("Retain private input in memory across rotation")
    override fun onRetainCustomNonConfigurationInstance(): Any = PrivateInput(input, activeSource)

    override fun onSaveInstanceState(outState: Bundle) {
        if (safeToSave(input)) outState.putString(KEY_INPUT, input)
        outState.putString(KEY_SOURCE_KIND, activeSource?.kind?.name)
        activeSource?.value?.takeIf(::safeToSave)?.let { outState.putString(KEY_SOURCE, it) }
        outState.putLong(KEY_POSITION, player.currentPosition.coerceAtLeast(0L))
        outState.putBoolean(KEY_ACCESS_NOTICE, accessNotice)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        player.pause()
        super.onStop()
    }

    override fun onDestroy() {
        nativeWorker.shutdownNow()
        player.removeListener(listener)
        player.release()
        super.onDestroy()
    }

    // Network addresses can carry credentials in paths as well as in queries.
    private fun safeToSave(value: String) = PlaybackSource.local(value) != null

    private companion object {
        const val KEY_INPUT = "input"
        const val KEY_SOURCE_KIND = "source_kind"
        const val KEY_SOURCE = "source"
        const val KEY_POSITION = "position"
        const val KEY_ACCESS_NOTICE = "access_notice"
    }
}
