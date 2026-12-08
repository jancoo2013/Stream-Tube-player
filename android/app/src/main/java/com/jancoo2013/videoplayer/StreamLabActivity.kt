package com.jancoo2013.videoplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import com.jancoo2013.extractorlab.MediaHttp
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

@androidx.annotation.OptIn(UnstableApi::class)
class StreamLabActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private var status by mutableStateOf(PlaybackState.EMPTY)
    private var errorCode by mutableStateOf<String?>(null)
    private var resolution by mutableStateOf("")
    private var audioSelected by mutableStateOf(false)
    private var videoSelected by mutableStateOf(false)
    private var firstFrame by mutableStateOf(false)
    private var started by mutableStateOf(false)

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            status = when {
                p.playerError != null -> PlaybackState.ERROR
                !started -> PlaybackState.EMPTY
                p.playbackState == Player.STATE_BUFFERING -> PlaybackState.LOADING
                p.playbackState == Player.STATE_ENDED -> PlaybackState.ENDED
                p.isPlaying -> PlaybackState.PLAYING
                p.playbackState == Player.STATE_READY -> PlaybackState.PAUSED
                else -> PlaybackState.LOADING
            }
            errorCode = p.playerError?.errorCodeName
            audioSelected = p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
            videoSelected = p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
            resolution = if (p.videoSize.width > 0 && p.videoSize.height > 0) {
                "${p.videoSize.width} × ${p.videoSize.height}"
            } else ""
        }
        override fun onRenderedFirstFrame() { firstFrame = true }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            addListener(listener)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    var video by remember { mutableStateOf("") }
                    var audio by remember { mutableStateOf("") }
                    var invalid by remember { mutableStateOf(false) }
                    Column(
                        Modifier.fillMaxSize().safeDrawingPadding()
                            .verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = { finish() }) { Text(stringResource(R.string.search_back)) }
                        Text(stringResource(R.string.lab_title), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.lab_help), style = MaterialTheme.typography.bodySmall)
                        AndroidView(
                            factory = { context -> PlayerView(context).apply {
                                useController = true
                                this.player = this@StreamLabActivity.player
                            } },
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            onRelease = { it.player = null },
                            update = { if (it.player !== player) it.player = player }
                        )
                        val label = when (status) {
                            PlaybackState.EMPTY -> stringResource(R.string.state_empty)
                            PlaybackState.LOADING -> stringResource(R.string.state_loading)
                            PlaybackState.PLAYING -> stringResource(R.string.state_playing)
                            PlaybackState.PAUSED -> stringResource(R.string.state_paused)
                            PlaybackState.ENDED -> stringResource(R.string.state_ended)
                            PlaybackState.ERROR -> stringResource(R.string.state_error, errorCode ?: "UNKNOWN")
                        }
                        Text(label)
                        val yes = stringResource(R.string.metadata_yes)
                        val no = stringResource(R.string.metadata_no)
                        Text(stringResource(R.string.lab_video_selected, if (videoSelected) yes else no))
                        Text(stringResource(R.string.lab_audio_selected, if (audioSelected) yes else no))
                        Text(stringResource(R.string.lab_first_frame, if (firstFrame) yes else no))
                        Text(stringResource(R.string.lab_resolution, resolution.ifEmpty { "—" }))
                        Button(
                            onClick = {
                                invalid = false
                                playPair("asset:///stream-lab/video.mp4", "asset:///stream-lab/audio.m4a")
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.lab_fixture)) }
                        OutlinedTextField(
                            video, { if (it.length <= 8192) { video = it; invalid = false } },
                            label = { Text(stringResource(R.string.lab_video_url)) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        OutlinedTextField(
                            audio, { if (it.length <= 8192) { audio = it; invalid = false } },
                            label = { Text(stringResource(R.string.lab_audio_url)) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        Button(onClick = {
                            val pair = SplitStreamInput.fromHttps(video, audio)
                            invalid = pair == null
                            if (pair != null) playPair(pair.video, pair.audio)
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.lab_play_pair)) }
                        if (invalid) Text(stringResource(R.string.lab_invalid), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    private fun playPair(video: String, audio: String) {
        player.stop()
        player.clearMediaItems()
        started = true
        firstFrame = false
        audioSelected = false
        videoSelected = false
        resolution = ""
        errorCode = null
        status = PlaybackState.LOADING
        val http = MediaHttp.factory(false)
        val source = if (video.startsWith("asset:") && audio.startsWith("asset:"))
            DefaultDataSource.Factory(this, http) else http
        val factory = ProgressiveMediaSource.Factory(source)
        val v = factory.createMediaSource(MediaItem.fromUri(video))
        val a = factory.createMediaSource(MediaItem.fromUri(audio))
        player.setMediaSource(MergingMediaSource(true, true, v, a))
        player.prepare()
        player.play()
    }

    override fun onStop() {
        player.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player.removeListener(listener)
        player.release()
        super.onDestroy()
    }
}
