package com.wwgtr.moo

import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs

/** A proper player: custom headers, subtitles, quality, gestures (brightness/volume/seek),
 *  fast-forward buttons, zoom toggle, auto-rotate and picture-in-picture. */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var audio: AudioManager
    private var feedback: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val resolved = PlaybackHolder.resolved
        val stream = resolved?.streams?.getOrNull(PlaybackHolder.streamIndex)
            ?: resolved?.streams?.firstOrNull()
        if (resolved == null || stream == null) { finish(); return }

        val root = FrameLayout(this)
        playerView = PlayerView(this).apply {
            setShowSubtitleButton(true)
            setShowNextButton(false); setShowPreviousButton(false)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            controllerShowTimeoutMs = 3000
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        feedback = TextView(this).apply {
            setBackgroundColor(0xAA000000.toInt()); setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f; setPadding(28, 16, 28, 16); visibility = View.GONE
        }
        root.addView(feedback, FrameLayout.LayoutParams(-2, -2).apply { gravity = android.view.Gravity.CENTER })
        setContentView(root)

        setupGestures()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setUserAgent(stream.headers["User-Agent"])
            .setAllowCrossProtocolRedirects(true)

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()

        val subs = resolved.subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(guessSubMime(s.url)).setLanguage(s.language).setLabel(s.label).build()
        }
        val item = MediaItem.Builder().setUri(stream.url).setSubtitleConfigurations(subs).build()

        exo.addListener(object : Player.Listener {
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                OperationLog.add(LogLevel.ERROR, "player error: ${e.errorCodeName}",
                    "${e.message}\n${stream.resolutionLabel} ${if (stream.isDash) "DASH" else "direct"}\n${stream.url.take(120)}")
            }
            override fun onPlaybackStateChanged(s: Int) {
                OperationLog.add(LogLevel.INFO, "player: " + when (s) {
                    Player.STATE_BUFFERING -> "buffering"; Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"; else -> "idle" }, "")
            }
        })

        playerView.player = exo
        exo.setMediaItem(item); exo.prepare(); exo.playWhenReady = true
        player = exo
        OperationLog.add(LogLevel.INFO, "player start", "${resolved.title} · ${stream.resolutionLabel} · ${resolved.subtitles.size} subs")
    }

    private fun setupGestures() {
        val w = resources.displayMetrics.widthPixels
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val p = player ?: return false
                if (e.x < w / 2) { p.seekTo((p.currentPosition - 10_000).coerceAtLeast(0)); flash("‑10s") }
                else { p.seekTo(p.currentPosition + 10_000); flash("+10s") }
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (e1 == null) return false
                if (abs(dy) <= abs(dx) * 1.5f) return false   // only mostly-vertical swipes
                if (e1.x < w / 2) adjustBrightness(dy) else adjustVolume(dy)
                return true
            }
        })
        // return false so the PlayerView still gets touches (controller buttons keep working)
        playerView.setOnTouchListener { _, ev -> detector.onTouchEvent(ev); false }
    }

    private fun adjustVolume(dy: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val step = if (dy > 0) 1 else -1
        val next = (cur + step).coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        flash("الصوت ${(next * 100 / max)}%")
    }

    private fun adjustBrightness(dy: Float) {
        val lp = window.attributes
        var b = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness
        b = (b + (if (dy > 0) 0.05f else -0.05f)).coerceIn(0.02f, 1f)
        lp.screenBrightness = b; window.attributes = lp
        flash("السطوع ${(b * 100).toInt()}%")
    }

    private var flashRunnable: Runnable? = null
    private fun flash(text: String) {
        feedback?.apply {
            this.text = text; visibility = View.VISIBLE
            flashRunnable?.let { removeCallbacks(it) }
            flashRunnable = Runnable { visibility = View.GONE }
            postDelayed(flashRunnable, 700)
        }
    }

    private fun guessSubMime(url: String): String {
        val u = url.lowercase()
        return when {
            u.contains(".vtt") -> MimeTypes.TEXT_VTT
            u.contains(".ass") || u.contains(".ssa") -> MimeTypes.TEXT_SSA
            u.contains(".ttml") || u.contains(".xml") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.isPlaying == true) runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
    }

    override fun onStop() { super.onStop(); if (!isInPictureInPictureMode) player?.pause() }
    override fun onDestroy() { super.onDestroy(); player?.release(); player = null }
}

object PlaybackHolder {
    @Volatile var resolved: PlayResolved? = null
    @Volatile var streamIndex: Int = 0
}
