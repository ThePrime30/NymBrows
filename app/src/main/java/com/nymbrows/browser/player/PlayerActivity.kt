@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nymbrows.browser.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nymbrows.browser.NymApp
import com.nymbrows.browser.ui.NymTheme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class Aspect(val label: String) { FIT("Fit"), FILL("Fill"), STRETCH("Stretch") }

private data class TrackOption(val label: String, val group: Tracks.Group?, val index: Int, val selected: Boolean)

/**
 * NymBrows built-in player (media3 ExoPlayer + Compose UI).
 * Gestures: tap = controls, double-tap left/right = -/+10 s, horizontal drag = seek,
 * vertical drag left = brightness / right = volume, pinch = zoom (snaps to Fit / Fill).
 */
class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_UA = "ua"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_SOURCE_LABELS = "src_labels"
        const val EXTRA_SOURCE_URLS = "src_urls"
        const val EXTRA_POSITION = "pos"
        const val EXTRA_START_PIP = "start_pip"
        const val EXTRA_QUEUE_URLS = "queue_urls"
        const val EXTRA_QUEUE_TITLES = "queue_titles"
        const val EXTRA_QUEUE_INDEX = "queue_index"
        /** Separate audio-only stream to play with the video (Instagram / Facebook DASH). */
        const val EXTRA_AUDIO_URL = "audio_url"
        /** The ⋮ menu may offer Download (false for YouTube / DRM / local files). */
        const val EXTRA_CAN_DOWNLOAD = "can_download"
        /** The player the background-playback service wraps in a MediaSession. */
        @Volatile var sharedPlayer: ExoPlayer? = null
    }

    private var queueTitles: List<String> = emptyList()
    var queueSize by mutableIntStateOf(1)
        private set
    private var serviceStarted = false
    private val positions by lazy { getSharedPreferences("player_positions", 0) }

    private var player: ExoPlayer? = null
    private var inPip by mutableStateOf(false)
    private var videoTitle by mutableStateOf("")
    private var sources by mutableStateOf<List<Pair<String, String>>>(emptyList())
    private var currentUrl by mutableStateOf("")
    private var vSize by mutableStateOf(VideoSize.UNKNOWN)
    /** Audio-only stream paired with [currentUrl] (merged at playback, muxed on download). */
    var currentAudio by mutableStateOf<String?>(null)
        private set
    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var canDownload = false
    private var orientationDecided = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        immersive()
        val p = buildPlayer(intent)
        player = p
        sharedPlayer = p
        load(intent)
        val app = NymApp.get(this)
        setContent {
            NymTheme(app.settings, forceDark = true) {
                PlayerScreen(this, p)
            }
        }
    }

    private fun buildPlayer(i: Intent): ExoPlayer {
        val headers = HashMap<String, String>()
        i.getStringExtra(EXTRA_REFERER)?.let { headers["Referer"] = it }
        i.getStringExtra(EXTRA_COOKIE)?.let { headers["Cookie"] = it }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(i.getStringExtra(EXTRA_UA) ?: "Mozilla/5.0 (Linux; Android) NymBrows")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
            .setDefaultRequestProperties(headers)
        val ds = DefaultDataSource.Factory(this, http)
        val msf = DefaultMediaSourceFactory(ds)
        mediaSourceFactory = msf
        // Fast start (playback begins after 1 s of media) without stalls (2.5 s after a rebuffer, up to 50 s ahead).
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_000, 2_500)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(10_000, true)
            .build()
        // Hardware (MediaCodec) decoders first; fall back to another decoder instead of failing.
        val renderers = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        return ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(msf)
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().apply {
                // A fixed refresh rate chosen in Settings › Display wins over the video's own frame rate.
                if (NymApp.get(this@PlayerActivity).settings.refreshRate != "auto")
                    videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                // handleAudioFocus = true: pauses for calls / other media, ducks for notifications.
                setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val i = currentMediaItemIndex
                        queueTitles.getOrNull(i)?.let { videoTitle = it }
                        mediaItem?.localConfiguration?.uri?.toString()?.let { currentUrl = it }
                        orientationDecided = false
                    }
                    override fun onVideoSizeChanged(v: VideoSize) {
                        this@PlayerActivity.vSize = v
                        if (!orientationDecided && v.width > 0 && v.height > 0) {
                            orientationDecided = true
                            requestedOrientation = if (v.width * v.pixelWidthHeightRatio >= v.height)
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        }
                        updatePipParams()
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePipParams()
                        if (isPlaying) startPlaybackService() else savePosition()
                        if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                })
            }
    }

    private fun load(i: Intent) {
        val qUrls = i.getStringArrayExtra(EXTRA_QUEUE_URLS)
        if (qUrls != null && qUrls.isNotEmpty()) {
            val titles = i.getStringArrayExtra(EXTRA_QUEUE_TITLES)?.toList() ?: qUrls.map { Uri.parse(it).lastPathSegment ?: "Video" }
            queueTitles = titles
            val start = i.getIntExtra(EXTRA_QUEUE_INDEX, 0).coerceIn(0, qUrls.lastIndex)
            sources = emptyList()
            orientationDecided = false
            val p = player ?: return
            currentAudio = null; canDownload = false
            p.setMediaItems(qUrls.mapIndexed { k, u -> item(u, titles.getOrNull(k)) }, start, savedPosition(qUrls[start]))
            queueSize = qUrls.size
            videoTitle = titles.getOrNull(start) ?: "Video"; currentUrl = qUrls[start]
            p.prepare(); p.playWhenReady = true
            pipOnResume = i.getBooleanExtra(EXTRA_START_PIP, false)
            return
        }
        val url = i.getStringExtra(EXTRA_URL) ?: i.dataString ?: run { if (player?.mediaItemCount == 0) finish(); return }
        queueTitles = emptyList(); queueSize = 1
        currentAudio = i.getStringExtra(EXTRA_AUDIO_URL)?.takeIf { it.startsWith("http") }
        canDownload = i.getBooleanExtra(EXTRA_CAN_DOWNLOAD, false) && url.startsWith("http")
        videoTitle = i.getStringExtra(EXTRA_TITLE) ?: Uri.parse(url).lastPathSegment ?: "Video"
        val labels = i.getStringArrayExtra(EXTRA_SOURCE_LABELS)
        val urls = i.getStringArrayExtra(EXTRA_SOURCE_URLS)
        sources = if (labels != null && urls != null && labels.size == urls.size) labels.zip(urls) else emptyList()
        orientationDecided = false
        val pos = i.getLongExtra(EXTRA_POSITION, -1L).takeIf { it > 0 } ?: savedPosition(url)
        play(url, pos)
        pipOnResume = i.getBooleanExtra(EXTRA_START_PIP, false)
    }

    private var pipOnResume = false

    private fun item(url: String, title: String?): MediaItem {
        val b = MediaItem.Builder().setUri(url).setMediaId(url)
            .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setTitle(title ?: videoTitle).setArtist("NymBrows").build())
        if (Regex("\\.m3u8(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)) b.setMimeType(MimeTypes.APPLICATION_M3U8)
        return b.build()
    }

    private fun posKey(url: String) = url.substringBefore('?').takeLast(180)

    /** Last position for this media (resume), only for longer media that wasn't finished. */
    private fun savedPosition(url: String): Long = positions.getLong(posKey(url), 0L)

    fun savePosition() {
        val p = player ?: return
        val url = currentUrl.ifBlank { return }
        val d = p.duration; val pos = p.currentPosition
        if (d > 60_000 && pos > 5_000 && pos < d - 15_000) positions.edit().putLong(posKey(url), pos).apply()
        else positions.edit().remove(posKey(url)).apply()
    }

    private fun startPlaybackService() {
        if (serviceStarted) return
        serviceStarted = runCatching { startService(Intent(this, PlaybackService::class.java)); true }.getOrDefault(false)
    }

    fun next() { player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() } }
    fun previous() { player?.let { if (it.currentPosition > 4000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem() } }

    fun play(url: String, positionMs: Long) {
        val p = player ?: return
        currentUrl = url
        val audio = currentAudio
        val msf = mediaSourceFactory
        if (audio != null && msf != null) {
            // Split streams: video-only + audio-only, played in sync as one source.
            val v = msf.createMediaSource(item(url, videoTitle))
            val a = msf.createMediaSource(MediaItem.Builder().setUri(audio).setMediaId(audio).build())
            p.setMediaSource(MergingMediaSource(true, true, v, a), positionMs)
        } else p.setMediaItem(item(url, videoTitle), positionMs)
        p.prepare()
        p.playWhenReady = true
    }

    /** True when the ⋮ menu can download what is playing. */
    val downloadable: Boolean get() = canDownload && !com.nymbrows.browser.core.MediaPairing.isExcluded(currentUrl)

    /** ⋮ › Download: saves the playing video (with its audio muxed in) through NymBrows' download manager. */
    fun downloadCurrent() {
        if (!downloadable) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 41)
            android.widget.Toast.makeText(this, "Allow storage access, then tap Download again", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val url = currentUrl
        val hls = Regex("\\.m3u8(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)
        val base = videoTitle.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), " ").replace(Regex("\\s+"), " ").trim().take(60).ifBlank { "video" }
        val ext = if (hls || currentAudio != null) "mp4" else url.substringBefore('?').substringAfterLast('.', "mp4").lowercase().takeIf { it.length in 2..4 } ?: "mp4"
        val task = com.nymbrows.browser.download.DlTask(
            System.nanoTime(), url, videoTitle, "$base.$ext", hls, "", currentAudio, false, "Saved",
            intent.getStringExtra(EXTRA_UA), intent.getStringExtra(EXTRA_REFERER), intent.getStringExtra(EXTRA_COOKIE), intent.getStringExtra(EXTRA_REFERER),
            mime = if (ext == "webm") "video/webm" else "video/mp4",
        )
        com.nymbrows.browser.download.DownloadEngine.enqueue(this, task)
        android.widget.Toast.makeText(this, "Downloading ${task.fileName}", android.widget.Toast.LENGTH_SHORT).show()
    }

    fun switchSource(url: String) {
        val p = player ?: return
        if (url == currentUrl) return
        play(url, p.currentPosition)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra(EXTRA_URL) == null && intent.dataString == null && intent.getStringArrayExtra(EXTRA_QUEUE_URLS) == null) return
        savePosition()
        setIntent(intent)
        load(intent)
    }

    fun immersive() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onResume() {
        super.onResume(); immersive()
        com.nymbrows.browser.core.DisplayRate.apply(this, NymApp.get(this).settings.refreshRate)
        if (pipOnResume) { pipOnResume = false; window.decorView.postDelayed({ enterPip() }, 350) }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) immersive() }

    @androidx.annotation.RequiresApi(26)
    private fun pipParams(): PictureInPictureParams {
        val v = vSize
        var r = if (v.width > 0 && v.height > 0) Rational((v.width * v.pixelWidthHeightRatio).roundToInt().coerceAtLeast(1), v.height) else Rational(16, 9)
        val f = r.toFloat()
        if (f > 2.39f) r = Rational(239, 100) else if (f < 1 / 2.39f) r = Rational(100, 239)
        val b = PictureInPictureParams.Builder().setAspectRatio(r)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAutoEnterEnabled(player?.isPlaying == true && player?.videoFormat != null)
        return b.build()
    }

    private fun updatePipParams() { if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()) } }

    fun enterPip() {
        if (Build.VERSION.SDK_INT < 26 || !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && player?.isPlaying == true && player?.videoFormat != null) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        // PiP window closed with its X: the activity is already stopped -> stop playback.
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            player?.pause(); finish()
        }
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        // With background play on, audio keeps going (MediaSession notification); otherwise pause.
        val pip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (!pip && !NymApp.get(this).settings.backgroundPlay) player?.pause()
    }

    override fun onDestroy() {
        savePosition()
        if (sharedPlayer === player) sharedPlayer = null
        runCatching { stopService(Intent(this, PlaybackService::class.java)) }
        player?.release(); player = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ UI

    @Composable
    private fun PlayerScreen(act: PlayerActivity, p: ExoPlayer) {
        val audio = remember { act.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
        val maxVol = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

        var showControls by remember { mutableStateOf(true) }
        var interaction by remember { mutableIntStateOf(0) } // bump to restart auto-hide
        var locked by remember { mutableStateOf(false) }
        var showUnlock by remember { mutableStateOf(false) }
        var isPlaying by remember { mutableStateOf(p.isPlaying) }
        var buffering by remember { mutableStateOf(true) }
        var ended by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var position by remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var buffered by remember { mutableLongStateOf(0L) }
        var tracks by remember { mutableStateOf(p.currentTracks) }
        var cues by remember { mutableStateOf("") }
        var speed by remember { mutableFloatStateOf(1f) }
        var aspect by remember { mutableStateOf(Aspect.FIT) }
        var zoom by remember { mutableFloatStateOf(1f) }
        var orientLocked by remember { mutableStateOf(false) }

        // gesture overlays
        var indicator by remember { mutableStateOf<Pair<ImageVector, Float>?>(null) } // icon + 0..1 level
        var seekPreview by remember { mutableStateOf<Long?>(null) }
        var seekBase by remember { mutableStateOf<Long?>(null) }
        var toast by remember { mutableStateOf<String?>(null) }
        var brightness by remember {
            mutableFloatStateOf(act.window.attributes.screenBrightness.takeIf { it >= 0f } ?: runCatching {
                android.provider.Settings.System.getInt(act.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
            }.getOrDefault(0.5f))
        }
        var volume by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol) }

        DisposableEffect(p) {
            val l = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
                override fun onPlaybackStateChanged(state: Int) {
                    buffering = state == Player.STATE_BUFFERING
                    ended = state == Player.STATE_ENDED
                    if (state == Player.STATE_READY) { error = null; duration = p.duration.coerceAtLeast(0) }
                    if (ended) showControls = true
                }
                override fun onTracksChanged(t: Tracks) { tracks = t }
                override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues.mapNotNull { it.text?.toString() }.joinToString("\n") }
                override fun onPlayerError(e: PlaybackException) { error = e.errorCodeName.removePrefix("ERROR_CODE_").replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }; showControls = true }
            }
            p.addListener(l)
            onDispose { p.removeListener(l) }
        }
        LaunchedEffect(p) {
            while (true) {
                position = p.currentPosition
                buffered = p.bufferedPosition
                if (p.duration > 0) duration = p.duration
                delay(if (showControls) 250 else 1000)
            }
        }
        LaunchedEffect(showControls, isPlaying, interaction) {
            if (showControls && isPlaying) { delay(3500); showControls = false }
        }
        LaunchedEffect(indicator) { if (indicator != null) { delay(900); indicator = null } }
        LaunchedEffect(toast) { if (toast != null) { delay(1100); toast = null } }
        LaunchedEffect(showUnlock) { if (showUnlock) { delay(2500); showUnlock = false } }
        BackHandler(locked) { showUnlock = true }

        fun applyBrightness(v: Float) {
            brightness = v.coerceIn(0.01f, 1f)
            act.window.attributes = act.window.attributes.apply { screenBrightness = brightness }
            indicator = Icons.Rounded.BrightnessMedium to brightness
        }
        fun applyVolume(v: Float) {
            volume = v.coerceIn(0f, 1f)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volume * maxVol).roundToInt(), 0)
            indicator = Icons.AutoMirrored.Rounded.VolumeUp to volume
        }

        val density = LocalDensity.current
        val edge = with(density) { 40.dp.toPx() }

        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInputTaps(locked, inPip,
                    onTap = { if (locked) showUnlock = true else { showControls = !showControls; interaction++ } },
                    onDoubleTap = { x, w ->
                        if (!locked) {
                            if (x < w / 2) { p.seekBack(); toast = "−10 s" } else { p.seekForward(); toast = "+10 s" }
                        }
                    })
                .pointerInputDrags(locked || inPip) { gesture ->
                    when (gesture) {
                        is Gesture.Vertical -> if (gesture.startY > edge) {
                            if (gesture.left) applyBrightness(brightness + gesture.delta) else applyVolume(volume + gesture.delta)
                        }
                        is Gesture.SeekMove -> {
                            val d = p.duration.takeIf { it > 0 } ?: 0L
                            val base = seekBase ?: p.currentPosition.also { seekBase = it }
                            seekPreview = (base + gesture.fraction * 90_000).toLong().coerceIn(0L, if (d > 0) d else Long.MAX_VALUE)
                        }
                        is Gesture.SeekEnd -> { seekPreview?.let { p.seekTo(it) }; seekPreview = null; seekBase = null }
                        is Gesture.Pinch -> zoom = (zoom * gesture.factor).coerceIn(0.6f, 4f)
                        is Gesture.PinchEnd -> {
                            when {
                                aspect == Aspect.FIT && zoom > 1.15f -> { aspect = Aspect.FILL; zoom = 1f; toast = "Fill" }
                                aspect != Aspect.FIT && zoom < 0.9f -> { aspect = Aspect.FIT; zoom = 1f; toast = "Fit" }
                                zoom in 0.9f..1.1f -> zoom = 1f
                                zoom < 0.9f -> zoom = 1f
                                else -> toast = "Zoom %.1fx".format(zoom)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // ---- video surface
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                val v = act.vSize
                val va = if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 16f / 9f
                val cw = maxWidth; val ch = maxHeight
                val ca = cw.value / ch.value
                val (w, h) = when (aspect) {
                    Aspect.FIT -> if (va > ca) cw to cw / va else ch * va to ch
                    Aspect.FILL -> if (va > ca) ch * va to ch else cw to cw / va
                    Aspect.STRETCH -> cw to ch
                }
                // SurfaceView-based PlayerView (no built-in controller: the controls are ours). A SurfaceView
                // composes on the hardware overlay, uses less power than a TextureView and survives rotation:
                // the activity handles configuration changes itself, so the player and surface are kept.
                // Zoom resizes the view (SurfaceViews ignore view scale transforms).
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            setShutterBackgroundColor(android.graphics.Color.BLACK)
                            setKeepContentOnPlayerReset(true)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                            runCatching { setEnableComposeSurfaceSyncWorkaround(true) }
                            player = p
                        }
                    },
                    onRelease = { it.player = null },
                    modifier = Modifier.requiredSize(w * zoom, h * zoom),
                )
                if (v.width == 0 && p.videoFormat == null && !buffering && error == null) {
                    Icon(Icons.Rounded.MusicNote, null, Modifier.size(96.dp), tint = Color.White.copy(alpha = 0.5f))
                }
            }

            // ---- subtitles
            if (cues.isNotBlank()) {
                Text(
                    cues, color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (showControls) 110.dp else 36.dp, start = 24.dp, end = 24.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            if (buffering && error == null) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(52.dp))

            // ---- gesture feedback
            indicator?.let { (icon, level) ->
                Column(
                    Modifier.align(Alignment.Center).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { level }, modifier = Modifier.width(120.dp), color = Color.White, trackColor = Color.White.copy(alpha = 0.25f))
                    Spacer(Modifier.height(4.dp))
                    Text("${(level * 100).roundToInt()}%", color = Color.White, fontSize = 13.sp)
                }
            }
            seekPreview?.let { t ->
                Text("${fmt(t)} / ${fmt(duration)}", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 18.dp, vertical = 10.dp))
            }
            toast?.let { t ->
                Text(t, color = Color.White, fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 64.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 8.dp))
            }

            // ---- locked
            if (locked) {
                AnimatedVisibility(showUnlock, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterStart).padding(start = 32.dp)) {
                    FilledTonalIconButton(onClick = { locked = false; showUnlock = false; showControls = true }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Rounded.LockOpen, "Unlock")
                    }
                }
            }

            // ---- controls
            AnimatedVisibility(showControls && !locked && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(120.dp).align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))))
                    Box(Modifier.fillMaxWidth().height(150.dp).align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))))

                    // top bar
                    Row(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CtlIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { act.finish() }
                        Text(act.videoTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        // Landscape has room for the track pickers in the bar; portrait keeps them in the ⋮ menu's reach.
                        val wide = LocalConfiguration.current.screenWidthDp >= 600 ||
                            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                        QualityMenu(act, p, tracks) { interaction++; toast = it }
                        if (wide) {
                            TrackMenu(p, tracks, C.TRACK_TYPE_AUDIO, Icons.Rounded.Audiotrack, "Audio track") { interaction++; toast = it }
                            TrackMenu(p, tracks, C.TRACK_TYPE_TEXT, Icons.Rounded.ClosedCaption, "Subtitles") { interaction++; toast = it }
                        }
                        if (com.nymbrows.browser.ui.pipAvailable) CtlIcon(Icons.Rounded.PictureInPictureAlt, "Picture-in-picture") { act.enterPip() }
                        MoreMenu(act, p, tracks, speed, wide,
                            onSpeed = { s -> speed = s; p.setPlaybackSpeed(s); interaction++; toast = "Speed ${fmtSpeed(s)}" },
                            onMessage = { interaction++; toast = it })
                    }

                    // center
                    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        if (act.queueSize > 1) CtlIcon(Icons.Rounded.SkipPrevious, "Previous", size = 34.dp) { act.previous(); interaction++ }
                        CtlIcon(Icons.Rounded.Replay10, "Back 10 seconds", size = 40.dp) { p.seekBack(); interaction++ }
                        Box(
                            Modifier.size(72.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))
                                .clickable {
                                    interaction++
                                    when {
                                        error != null -> { error = null; p.prepare(); p.play() }
                                        ended -> { p.seekTo(0); p.play() }
                                        p.isPlaying -> p.pause()
                                        else -> p.play()
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when { error != null || ended -> Icons.Rounded.Replay; isPlaying -> Icons.Rounded.Pause; else -> Icons.Rounded.PlayArrow },
                                if (isPlaying) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(44.dp),
                            )
                        }
                        CtlIcon(Icons.Rounded.Forward10, "Forward 10 seconds", size = 40.dp) { p.seekForward(); interaction++ }
                        if (act.queueSize > 1) CtlIcon(Icons.Rounded.SkipNext, "Next", size = 34.dp) { act.next(); interaction++ }
                    }
                    error?.let {
                        Row(Modifier.align(Alignment.Center).padding(top = 150.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, null, tint = Color(0xFFFF8A80)); Spacer(Modifier.width(8.dp))
                            Text("Can't play: $it", color = Color.White, fontSize = 13.sp)
                        }
                    }

                    // bottom
                    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        var dragging by remember { mutableStateOf<Float?>(null) }
                        var lastScrub by remember { mutableLongStateOf(0L) }
                        val frac = if (duration > 0) position.toFloat() / duration else 0f
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(fmt(dragging?.let { (it * duration).toLong() } ?: position), color = Color.White, fontSize = 12.sp)
                            Slider(
                                value = (dragging ?: frac).coerceIn(0f, 1f),
                                onValueChange = {
                                    dragging = it; interaction++
                                    // Live scrubbing: jump to the nearest keyframe while dragging (fast, smooth preview)…
                                    val now = android.os.SystemClock.uptimeMillis()
                                    if (now - lastScrub > 120 && duration > 0) { lastScrub = now; p.setSeekParameters(SeekParameters.CLOSEST_SYNC); p.seekTo((it * duration).toLong()) }
                                },
                                onValueChangeFinished = {
                                    // …and land exactly where the finger stopped.
                                    p.setSeekParameters(SeekParameters.DEFAULT)
                                    dragging?.let { p.seekTo((it * duration).toLong()) }; dragging = null
                                },
                                enabled = duration > 0,
                                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = MaterialTheme.colorScheme.primary, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                            )
                            Text(if (duration > 0) fmt(duration) else "--:--", color = Color.White, fontSize = 12.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CtlIcon(Icons.Rounded.Lock, "Lock screen") { locked = true; showControls = false; toast = "Screen locked" }
                            CtlIcon(Icons.Rounded.AspectRatio, "Aspect ratio") {
                                aspect = Aspect.entries[(aspect.ordinal + 1) % Aspect.entries.size]; zoom = 1f; toast = aspect.label; interaction++
                            }
                            CtlIcon(Icons.Rounded.ScreenRotation, "Rotate") {
                                val land = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                act.requestedOrientation = if (land) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                orientLocked = false; interaction++
                            }
                            CtlIcon(if (orientLocked) Icons.Rounded.ScreenLockRotation else Icons.Rounded.ScreenRotationAlt, if (orientLocked) "Unlock rotation" else "Lock rotation",
                                tint = if (orientLocked) MaterialTheme.colorScheme.primary else Color.White) {
                                orientLocked = !orientLocked
                                act.requestedOrientation = if (orientLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                                toast = if (orientLocked) "Rotation locked" else "Auto-rotate"; interaction++
                            }
                            Spacer(Modifier.weight(1f))
                            Text(aspect.label + if (zoom != 1f) " · %.1fx".format(zoom) else "", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CtlIcon(icon: ImageVector, desc: String, size: androidx.compose.ui.unit.Dp = 24.dp, tint: Color = Color.White, onClick: () -> Unit) {
        Box(Modifier.size(size + 22.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, desc, tint = tint, modifier = Modifier.size(size))
        }
    }

    /** ⋮ menu: Download, playback speed, background play, and (in portrait) audio track / subtitles. */
    @Composable
    private fun MoreMenu(act: PlayerActivity, p: ExoPlayer, tracks: Tracks, speed: Float, wide: Boolean, onSpeed: (Float) -> Unit, onMessage: (String) -> Unit) {
        var open by remember { mutableStateOf(false) }
        var page by remember { mutableIntStateOf(0) } // 0 main, 1 speed, 2 audio, 3 subtitles
        val st = NymApp.get(act).settings
        Box {
            CtlIcon(Icons.Rounded.MoreVert, "More options") { page = 0; open = true }
            DropdownMenu(open, { open = false }) {
                when (page) {
                    0 -> {
                        if (act.downloadable) DropdownMenuItem(text = { Text(if (act.currentAudio != null) "Download (video + audio)" else "Download") },
                            leadingIcon = { Icon(Icons.Rounded.Download, null) }, onClick = { open = false; act.downloadCurrent() })
                        DropdownMenuItem(text = { Text("Playback speed · ${if (speed == 1f) "Normal" else fmtSpeed(speed)}") },
                            leadingIcon = { Icon(Icons.Rounded.Speed, null) }, onClick = { page = 1 })
                        if (!wide) {
                            if (tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.sumOf { g -> (0 until g.length).count { g.isTrackSupported(it) } } > 1)
                                DropdownMenuItem(text = { Text("Audio track") }, leadingIcon = { Icon(Icons.Rounded.Audiotrack, null) }, onClick = { page = 2 })
                            if (tracks.groups.any { it.type == C.TRACK_TYPE_TEXT })
                                DropdownMenuItem(text = { Text("Subtitles") }, leadingIcon = { Icon(Icons.Rounded.ClosedCaption, null) }, onClick = { page = 3 })
                        }
                        DropdownMenuItem(text = { Text(if (st.backgroundPlay) "Background play: on" else "Background play: off") },
                            leadingIcon = { Icon(Icons.Rounded.Headphones, null) }, onClick = {
                                st.backgroundPlay = !st.backgroundPlay; open = false
                                onMessage(if (st.backgroundPlay) "Keeps playing in background" else "Pauses in background")
                            })
                    }
                    1 -> listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { sp ->
                        DropdownMenuItem(text = { Text(if (sp == 1f) "Normal" else fmtSpeed(sp)) }, onClick = { onSpeed(sp); open = false },
                            trailingIcon = { if (sp == speed) Icon(Icons.Rounded.Check, null) })
                    }
                    else -> {
                        val type = if (page == 2) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
                        if (type == C.TRACK_TYPE_TEXT) DropdownMenuItem(text = { Text("Off") }, onClick = {
                            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                            open = false; onMessage("Subtitles off")
                        })
                        tracks.groups.filter { it.type == type }.forEach { g ->
                            (0 until g.length).filter { g.isTrackSupported(it) }.forEach { i ->
                                val f = g.getTrackFormat(i)
                                val label = f.label ?: f.language?.let { runCatching { java.util.Locale.forLanguageTag(it).displayName }.getOrNull() }?.takeIf { it.isNotBlank() } ?: "Track ${i + 1}"
                                DropdownMenuItem(text = { Text(label) }, trailingIcon = { if (g.isTrackSelected(i)) Icon(Icons.Rounded.Check, null) }, onClick = {
                                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false)
                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                                    open = false; onMessage(label)
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    /** Quality: HLS/DASH video tracks when the stream has several, otherwise the page's alternative sources. */
    @Composable
    private fun QualityMenu(act: PlayerActivity, p: ExoPlayer, tracks: Tracks, onPicked: (String) -> Unit) {
        val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val trackOpts = videoGroups.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                val f = g.getTrackFormat(i)
                val label = buildString {
                    if (f.height > 0) append("${f.height}p") else append("Track ${i + 1}")
                    if (f.bitrate > 0) append(" · %.1f Mbps".format(f.bitrate / 1_000_000f))
                }
                TrackOption(label, g, i, g.isTrackSelected(i))
            }
        }.sortedByDescending { it.group?.getTrackFormat(it.index)?.height ?: 0 }
        val useTracks = trackOpts.size > 1
        val srcs = act.sources
        if (!useTracks && srcs.size < 2) return
        var open by remember { mutableStateOf(false) }
        val overridden = p.trackSelectionParameters.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO }
        Box {
            CtlIcon(Icons.Rounded.HighQuality, "Quality") { open = true }
            DropdownMenu(open, { open = false }) {
                if (useTracks) {
                    DropdownMenuItem(text = { Text("Auto") }, trailingIcon = { if (!overridden) Icon(Icons.Rounded.Check, null) }, onClick = {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
                        open = false; onPicked("Quality: Auto")
                    })
                    trackOpts.forEach { o ->
                        DropdownMenuItem(text = { Text(o.label) }, trailingIcon = { if (overridden && o.selected) Icon(Icons.Rounded.Check, null) }, onClick = {
                            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                .setOverrideForType(TrackSelectionOverride(o.group!!.mediaTrackGroup, o.index)).build()
                            open = false; onPicked("Quality: ${o.label.substringBefore(" ·")}")
                        })
                    }
                } else {
                    srcs.forEach { (label, url) ->
                        DropdownMenuItem(text = { Text(label) }, trailingIcon = { if (url == act.currentUrl) Icon(Icons.Rounded.Check, null) }, onClick = {
                            act.switchSource(url); open = false; onPicked("Quality: $label")
                        })
                    }
                }
            }
        }
    }

    /** Audio-track or subtitle picker; hidden when there's nothing to choose. */
    @Composable
    private fun TrackMenu(p: ExoPlayer, tracks: Tracks, type: Int, icon: ImageVector, title: String, onPicked: (String) -> Unit) {
        val opts = tracks.groups.filter { it.type == type }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                val f = g.getTrackFormat(i)
                val lang = f.language?.let { runCatching { java.util.Locale.forLanguageTag(it).displayName }.getOrNull() }?.takeIf { it.isNotBlank() }
                TrackOption(f.label ?: lang ?: "Track ${i + 1}", g, i, g.isTrackSelected(i))
            }
        }
        val isText = type == C.TRACK_TYPE_TEXT
        if (opts.isEmpty() || (!isText && opts.size < 2)) return
        val textOff = isText && (p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || opts.none { it.selected })
        var open by remember { mutableStateOf(false) }
        Box {
            CtlIcon(if (isText && textOff) Icons.Rounded.ClosedCaptionDisabled else icon, title) { open = true }
            DropdownMenu(open, { open = false }) {
                Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                if (isText) DropdownMenuItem(text = { Text("Off") }, trailingIcon = { if (textOff) Icon(Icons.Rounded.Check, null) }, onClick = {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                    open = false; onPicked("Subtitles off")
                })
                opts.forEach { o ->
                    DropdownMenuItem(text = { Text(o.label) }, trailingIcon = { if (o.selected && !textOff) Icon(Icons.Rounded.Check, null) }, onClick = {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(type, false)
                            .setOverrideForType(TrackSelectionOverride(o.group!!.mediaTrackGroup, o.index)).build()
                        open = false; onPicked(o.label)
                    })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- gestures

private sealed class Gesture {
    class Vertical(val left: Boolean, val delta: Float, val startY: Float) : Gesture()
    class SeekMove(val fraction: Float, val startPos: Long?) : Gesture()
    object SeekEnd : Gesture()
    class Pinch(val factor: Float) : Gesture()
    object PinchEnd : Gesture()
}

private fun Modifier.pointerInputTaps(locked: Boolean, pip: Boolean, onTap: () -> Unit, onDoubleTap: (Float, Int) -> Unit): Modifier =
    this.pointerInput(locked, pip) {
        detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = if (locked || pip) null else ({ o -> onDoubleTap(o.x, size.width) }),
        )
    }

/** One-finger drags (seek / brightness / volume) and two-finger pinch. Consumes only once a direction is decided. */
private fun Modifier.pointerInputDrags(disabled: Boolean, on: (Gesture) -> Unit): Modifier =
    this.pointerInput(disabled) {
        if (disabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            val left = down.position.x < size.width / 2f
            val startY = down.position.y
            var mode = 0 // 0 undecided, 1 seek, 2 vertical, 3 pinch
            var total = Offset.Zero
            var lastDist = 0f
            var startPos: Long? = null
            while (true) {
                val ev = awaitPointerEvent()
                val pressed = ev.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    val d = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                    if (mode != 3) { if (mode == 1) on(Gesture.SeekEnd); mode = 3; lastDist = d }
                    else if (lastDist > 0f && d > 0f) { on(Gesture.Pinch(d / lastDist)); lastDist = d }
                    ev.changes.forEach { it.consume() }
                    continue
                }
                if (mode == 3) { ev.changes.forEach { it.consume() }; continue }
                val ch = pressed[0]
                val delta = ch.positionChange()
                total += delta
                if (mode == 0) {
                    if (abs(total.x) > slop * 1.5f && abs(total.x) > abs(total.y)) mode = 1
                    else if (abs(total.y) > slop && abs(total.y) > abs(total.x)) mode = 2
                }
                when (mode) {
                    1 -> { on(Gesture.SeekMove(total.x / size.width, startPos)); ch.consume() }
                    2 -> { on(Gesture.Vertical(left, -delta.y / (size.height * 0.7f), startY)); ch.consume() }
                }
            }
            when (mode) { 1 -> on(Gesture.SeekEnd); 3 -> on(Gesture.PinchEnd) }
        }
    }

private fun fmt(ms: Long): String {
    if (ms < 0) return "0:00"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun fmtSpeed(s: Float): String = (if (s % 1f == 0f) "%.0f" else if ((s * 10) % 1f == 0f) "%.1f" else "%.2f").format(s) + "x"
