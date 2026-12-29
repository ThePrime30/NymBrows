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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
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

/** Fit = whole picture (letterbox), Fill = stretched to the screen, Zoom = cropped to fill the screen. */
private enum class Aspect(val label: String) { FIT("Fit"), FILL("Fill"), ZOOM("Zoom") }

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
        /** The video's download offer from the browser (JSON of [com.nymbrows.browser.download.DlOffer]). */
        const val EXTRA_OFFER = "offer"
        /** The player the background-playback service wraps in a MediaSession. */
        @Volatile var sharedPlayer: ExoPlayer? = null
        /** The one live player (a new one replaces a floating one, so two never play at once). */
        @Volatile private var live: java.lang.ref.WeakReference<PlayerActivity>? = null
    }

    private var offer: com.nymbrows.browser.download.DlOffer? = null
    var audioOnly by mutableStateOf(false)
        private set
    /** Sleep timer: wall-clock end (ms) or 0; [sleepAtEnd] pauses at the end of the video. */
    var sleepAt by mutableLongStateOf(0L)
    var sleepAtEnd by mutableStateOf(false)
        private set
    private var pendingPermission: (() -> Unit)? = null

    private var queueTitles: List<String> = emptyList()
    var queueSize by mutableIntStateOf(1)
        private set
    private var serviceStarted = false
    private val positions by lazy { getSharedPreferences("player_positions", 0) }

    private var player: ExoPlayer? = null
    private var inPip by mutableStateOf(false)
    private var videoTitle by mutableStateOf("")
    var sources by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var currentUrl by mutableStateOf("")
    var vSize by mutableStateOf(VideoSize.UNKNOWN)
    /** Audio-only stream paired with [currentUrl] (merged at playback, muxed on download). */
    var currentAudio by mutableStateOf<String?>(null)
        private set
    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var canDownload = false
    private var orientationDecided = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        live?.get()?.takeIf { it !== this && !it.isFinishing }?.let { old ->
            // A floating player from before: stop it (and its media session) so this one takes over.
            old.player?.pause(); old.finish()
            if (sharedPlayer === old.player) { sharedPlayer = null; runCatching { stopService(Intent(this, PlaybackService::class.java)) } }
        }
        live = java.lang.ref.WeakReference(this)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { close() }
        })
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
                            // Android 8.0 / some OEM builds can throw here; never let that end playback.
                            runCatching { requestedOrientation = if (v.width * v.pixelWidthHeightRatio >= v.height)
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT }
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
            currentAudio = null; canDownload = false; offer = null
            p.setMediaItems(qUrls.mapIndexed { k, u -> item(u, titles.getOrNull(k)) }, start, savedPosition(qUrls[start]))
            queueSize = qUrls.size
            videoTitle = titles.getOrNull(start) ?: "Video"; currentUrl = qUrls[start]
            p.prepare(); p.playWhenReady = true
            pipOnResume = i.getBooleanExtra(EXTRA_START_PIP, false)
            return
        }
        val url = i.getStringExtra(EXTRA_URL) ?: i.dataString ?: run { if (player?.mediaItemCount == 0) finish(); return }
        offer = com.nymbrows.browser.download.DlOffer.fromJson(i.getStringExtra(EXTRA_OFFER))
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

    /** The offer the ⋮ › Download sheet shows: the browser's (all renditions) or the file playing now. */
    fun currentOffer(): com.nymbrows.browser.download.DlOffer? {
        if (!downloadable) return null
        offer?.let { return it }
        val hls = Regex("\\.m3u8(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(currentUrl)
        val v = vSize
        return com.nymbrows.browser.download.DlOffer(videoTitle, null, (player?.duration ?: 0).coerceAtLeast(0) / 1000.0,
            listOf(com.nymbrows.browser.core.DlOption(currentUrl, v.height, v.width, 0, "", currentAudio, hls = hls, combined = true)),
            intent.getStringExtra(EXTRA_REFERER), intent.getStringExtra(EXTRA_UA), intent.getStringExtra(EXTRA_REFERER), intent.getStringExtra(EXTRA_COOKIE),
            intent.getStringExtra(EXTRA_REFERER)?.let { android.net.Uri.parse(it).host?.removePrefix("www.") } ?: "")
    }

    /** Storage permission for Android 9 and older; [retry] runs once it is granted. */
    fun ensureStorage(retry: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        pendingPermission = retry
        androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 41)
        return false
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION") super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val r = pendingPermission; pendingPermission = null
        if (requestCode == 41 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) r?.invoke()
    }

    fun switchAudioOnly(on: Boolean) {
        audioOnly = on
        player?.let { p -> p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build() }
    }

    fun setSleep(minutes: Int, endOfVideo: Boolean) {
        sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        sleepAtEnd = endOfVideo
        player?.pauseAtEndOfMediaItems = endOfVideo
    }

    /** Back / ← : leaves the player. A player that floated (PiP gives it its own task) returns to the browser task. */
    fun close() {
        savePosition()
        if (isTaskRoot) {
            runCatching { startActivity(Intent(this, com.nymbrows.browser.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            finishAndRemoveTask()
        } else finish()
    }

    /** Legacy direct download (kept for callers without the sheet). */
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
            player?.pause()
            if (isTaskRoot) finishAndRemoveTask() else finish()
        }
    }

    override fun onStop() {
        super.onStop()
        savePosition()
        // With background play on, audio keeps going (MediaSession notification); otherwise pause.
        val pip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode
        if (!pip && !audioOnly && !NymApp.get(this).settings.backgroundPlay) player?.pause()
    }

    override fun onDestroy() {
        savePosition()
        val mine = sharedPlayer === player
        if (mine) { sharedPlayer = null; runCatching { stopService(Intent(this, PlaybackService::class.java)) } }
        if (live?.get() === this) live = null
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
        var showOptions by remember { mutableStateOf(false) }
        var dlOffer by remember { mutableStateOf<com.nymbrows.browser.download.DlOffer?>(null) }
        var repeat by remember { mutableIntStateOf(p.repeatMode) }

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
        // Sleep timer: pause when the time is up (end-of-video uses the player's pause-at-end).
        LaunchedEffect(act.sleepAt) {
            while (act.sleepAt > 0) {
                val left = act.sleepAt - System.currentTimeMillis()
                if (left <= 0) { p.pause(); act.setSleep(0, false); toast = "Sleep timer: paused"; break }
                delay(left.coerceAtMost(1000))
            }
        }
        LaunchedEffect(ended, isPlaying) { if (act.sleepAtEnd && (ended || (!isPlaying && p.playbackState == Player.STATE_READY && p.currentPosition >= p.duration - 600))) act.setSleep(0, false) }
        BackHandler(showOptions || dlOffer != null) { if (dlOffer != null) dlOffer = null else showOptions = false }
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
                                aspect == Aspect.FIT && zoom > 1.15f -> { aspect = Aspect.ZOOM; zoom = 1f; toast = "Zoom" }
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
                    Aspect.FILL -> cw to ch
                    Aspect.ZOOM -> if (va > ca) ch * va to ch else cw to cw / va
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
                        CtlIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { act.close() }
                        Text(act.videoTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        CtlIcon(Icons.Rounded.MoreVert, "Options") { showOptions = true; interaction++ }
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
                        // One clean control row: touch lock · rotate · rotation lock · aspect · audio only · PiP
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            CtlIcon(Icons.Rounded.Lock, "Lock touch") { locked = true; showControls = false; toast = "Touch locked" }
                            CtlIcon(Icons.Rounded.ScreenRotation, "Rotate") {
                                val land = act.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                                runCatching { act.requestedOrientation = if (land) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
                                orientLocked = false; interaction++
                            }
                            CtlIcon(if (orientLocked) Icons.Rounded.ScreenLockRotation else Icons.Rounded.ScreenRotationAlt, if (orientLocked) "Unlock rotation" else "Lock rotation",
                                tint = if (orientLocked) MaterialTheme.colorScheme.primary else Color.White) {
                                orientLocked = !orientLocked
                                runCatching { act.requestedOrientation = if (orientLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
                                toast = if (orientLocked) "Rotation locked" else "Auto-rotate"; interaction++
                            }
                            Box(Modifier.clip(RoundedCornerShape(50)).clickable {
                                aspect = Aspect.entries[(aspect.ordinal + 1) % Aspect.entries.size]; zoom = 1f; toast = aspect.label; interaction++
                            }.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.AspectRatio, "Aspect", tint = Color.White, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(aspect.label + if (zoom != 1f) " %.1fx".format(zoom) else "", color = Color.White, fontSize = 12.sp)
                                }
                            }
                            CtlIcon(Icons.Rounded.Headphones, if (act.audioOnly) "Show video" else "Audio only",
                                tint = if (act.audioOnly) MaterialTheme.colorScheme.primary else Color.White) {
                                act.switchAudioOnly(!act.audioOnly); interaction++
                                toast = if (act.audioOnly) "Audio only · keeps playing in the background" else "Video on"
                            }
                            if (com.nymbrows.browser.ui.pipAvailable) CtlIcon(Icons.Rounded.PictureInPictureAlt, "Picture-in-picture") { act.enterPip() }
                        }
                    }
                }
            }

            // ---- options sheet (⋮)
            AnimatedVisibility(showOptions && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { showOptions = false }) {
                    OptionsSheet(act, p, tracks, speed, repeat, Modifier.align(Alignment.BottomCenter),
                        onSpeed = { sp -> speed = sp; p.setPlaybackSpeed(sp); toast = "Speed ${fmtSpeed(sp)}" },
                        onRepeat = { m -> repeat = m; p.repeatMode = m },
                        onMessage = { toast = it },
                        onDownload = { showOptions = false; dlOffer = act.currentOffer() },
                        onClose = { showOptions = false })
                }
            }
            // ---- download sheet (same as the browser's)
            AnimatedVisibility(dlOffer != null && !inPip, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { dlOffer = null }) {
                    var last by remember { mutableStateOf(dlOffer) }
                    dlOffer?.let { last = it }
                    last?.let { o ->
                        Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = 640.dp)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                            .padding(8.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
                            .padding(top = 12.dp, bottom = 10.dp)) {
                            com.nymbrows.browser.ui.DownloadSheetContent(o, onClose = { dlOffer = null },
                                ensurePermission = { r -> act.ensureStorage(r) },
                                onQueued = { m -> android.widget.Toast.makeText(act, m, android.widget.Toast.LENGTH_SHORT).show() })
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

    /**
     * ⋮ options sheet (v1.5.3, NymBrows design): subtitles, quality, speed, repeat, sleep timer,
     * background play and Download, each as one labelled row of chips / a switch.
     */
    @Composable
    private fun OptionsSheet(
        act: PlayerActivity, p: ExoPlayer, tracks: Tracks, speed: Float, repeat: Int, modifier: Modifier,
        onSpeed: (Float) -> Unit, onRepeat: (Int) -> Unit, onMessage: (String) -> Unit, onDownload: () -> Unit, onClose: () -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        val st = NymApp.get(act).settings
        var sleepChoice by remember { mutableIntStateOf(if (act.sleepAtEnd) -1 else 0) }
        Column(
            modifier.widthIn(max = 640.dp).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(8.dp).clip(RoundedCornerShape(28.dp)).background(Color(0xF2141418))
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.8f).dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(cs.primary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Tune, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("Playback options", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                CtlIcon(Icons.Rounded.Close, "Close", size = 20.dp) { onClose() }
            }
            Spacer(Modifier.height(6.dp))

            // Subtitles
            val textOpts = trackOptions(tracks, C.TRACK_TYPE_TEXT)
            val textOff = p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) || textOpts.none { it.selected }
            OptRow(Icons.Rounded.ClosedCaption, "Subtitles", if (textOpts.isEmpty()) "None in this video" else if (textOff) "Off" else textOpts.firstOrNull { it.selected }?.label ?: "On") {
                if (textOpts.isNotEmpty()) {
                    Chip("Off", textOff) {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build(); onMessage("Subtitles off")
                    }
                    textOpts.forEach { o -> Chip(o.label, o.selected && !textOff) {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(o.group!!.mediaTrackGroup, o.index)).build(); onMessage(o.label)
                    } }
                }
            }
            // Audio track (only when there is a choice)
            val audioOpts = trackOptions(tracks, C.TRACK_TYPE_AUDIO)
            if (audioOpts.size > 1) OptRow(Icons.Rounded.Audiotrack, "Audio track", audioOpts.firstOrNull { it.selected }?.label ?: "") {
                audioOpts.forEach { o -> Chip(o.label, o.selected) {
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .setOverrideForType(TrackSelectionOverride(o.group!!.mediaTrackGroup, o.index)).build(); onMessage(o.label)
                } }
            }
            // Quality: the stream's own heights, else the page's alternative files
            val vGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            val heights = vGroups.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> Triple(g, i, g.getTrackFormat(i)) } }
                .filter { it.third.height > 0 }.groupBy { minOf(it.third.height, if (it.third.width > 0) it.third.width else it.third.height) }
                .mapValues { (_, l) -> l.maxBy { it.third.bitrate } }.toSortedMap(compareByDescending { it })
            val overridden = p.trackSelectionParameters.overrides.keys.any { it.type == C.TRACK_TYPE_VIDEO }
            val curH = act.vSize.let { v -> if (v.height > 0) minOf(v.height, if (v.width > 0) v.width else v.height) else 0 }
            OptRow(Icons.Rounded.HighQuality, "Quality", if (heights.size > 1 && !overridden) "Auto · ${curH}p" else if (curH > 0) "${curH}p" else "") {
                if (heights.size > 1) {
                    Chip("Auto", !overridden) { p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build(); onMessage("Quality: Auto") }
                    heights.forEach { (h, t) -> Chip("${h}p", overridden && t.first.isTrackSelected(t.second)) {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(t.first.mediaTrackGroup, t.second)).build()
                        onMessage("Quality: ${h}p")
                    } }
                } else if (act.sources.size > 1) {
                    act.sources.forEach { (label, url) -> Chip(label, url == act.currentUrl) { act.switchSource(url); onMessage("Quality: $label") } }
                } else if (curH > 0) Chip("${curH}p", true) {}
            }
            // Speed
            OptRow(Icons.Rounded.Speed, "Playback speed", if (speed == 1f) "Normal" else fmtSpeed(speed)) {
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { sp -> Chip(if (sp == 1f) "1x" else fmtSpeed(sp), sp == speed) { onSpeed(sp) } }
            }
            // Repeat
            OptRow(Icons.Rounded.Repeat, "Repeat", when (repeat) { Player.REPEAT_MODE_ONE -> "This video"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" }) {
                Chip("Off", repeat == Player.REPEAT_MODE_OFF) { onRepeat(Player.REPEAT_MODE_OFF) }
                Chip("One", repeat == Player.REPEAT_MODE_ONE) { onRepeat(Player.REPEAT_MODE_ONE); onMessage("Repeat this video") }
                if (act.queueSize > 1) Chip("All", repeat == Player.REPEAT_MODE_ALL) { onRepeat(Player.REPEAT_MODE_ALL) }
            }
            // Sleep timer
            val left = if (act.sleepAt > 0) ((act.sleepAt - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(1) else 0
            OptRow(Icons.Rounded.Bedtime, "Sleep timer", when { act.sleepAtEnd -> "End of video"; act.sleepAt > 0 -> "$left min left"; else -> "Off" }) {
                Chip("Off", act.sleepAt == 0L && !act.sleepAtEnd) { sleepChoice = 0; act.setSleep(0, false); onMessage("Sleep timer off") }
                listOf(15, 30, 45, 60).forEach { m -> Chip("$m min", act.sleepAt > 0 && sleepChoice == m) { sleepChoice = m; act.setSleep(m, false); onMessage("Pauses in $m min") } }
                Chip("End of video", act.sleepAtEnd) { sleepChoice = -1; act.setSleep(0, true); onMessage("Pauses at the end of this video") }
            }
            // Background play
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Headphones, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Background play", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("Keep the sound going with the screen off or in another app", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                }
                Switch(st.backgroundPlay, { st.backgroundPlay = it; onMessage(if (it) "Keeps playing in background" else "Pauses in background") })
            }
            if (act.downloadable) {
                Spacer(Modifier.height(6.dp))
                Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp)); Text("Download", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    private fun trackOptions(tracks: Tracks, type: Int): List<TrackOption> = tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            val f = g.getTrackFormat(i)
            val lang = f.language?.let { runCatching { java.util.Locale.forLanguageTag(it).displayName }.getOrNull() }?.takeIf { it.isNotBlank() }
            TrackOption(f.label ?: lang ?: "Track ${i + 1}", g, i, g.isTrackSelected(i))
        }
    }

    @Composable
    private fun OptRow(icon: ImageVector, title: String, value: String, chips: @Composable RowScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(value, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), content = chips)
        }
    }

    @Composable
    private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        Text(label, color = if (selected) cs.onPrimary else Color.White, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (selected) cs.primary else Color.White.copy(alpha = 0.09f))
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp))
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
