package com.wwgtr.moo

import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color as AColor
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlin.math.abs

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var audio: AudioManager
    private var feedback: TextView? = null
    private lateinit var qualityBtn: Button
    private var resolved: PlayResolved? = null
    private var currentIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private var saveTick: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        resolved = PlaybackHolder.resolved
        currentIndex = PlaybackHolder.streamIndex
        val r = resolved
        if (r == null || r.streams.isEmpty()) { finish(); return }

        val root = FrameLayout(this)
        playerView = PlayerView(this).apply {
            setShowSubtitleButton(true)
            setShowNextButton(false); setShowPreviousButton(false)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            controllerShowTimeoutMs = 3500
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        qualityBtn = Button(this).apply {
            text = "الجودة"; setBackgroundColor(0xAA000000.toInt()); setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { showQualityMenu(it) }
        }
        root.addView(qualityBtn, FrameLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.TOP or Gravity.END; topMargin = 24; rightMargin = 24
        })

        feedback = TextView(this).apply {
            setBackgroundColor(0xAA000000.toInt()); setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f; setPadding(28, 16, 28, 16); visibility = View.GONE
        }
        root.addView(feedback, FrameLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER })
        setContentView(root)

        setupGestures()
        applySubtitleStyle()

        val exo = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build()
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val cause = e.cause
                val http = if (cause is HttpDataSource.InvalidResponseCodeException) " (HTTP ${cause.responseCode})" else ""
                val s = r.streams.getOrNull(currentIndex)
                OperationLog.add(LogLevel.ERROR, "player error: ${e.errorCodeName}$http",
                    "${e.message}\n${s?.resolutionLabel} ${if (s?.isDash == true) "DASH" else "direct"}\n${s?.url?.take(130)}")
            }
            override fun onPlaybackStateChanged(st: Int) {
                OperationLog.add(LogLevel.INFO, "player: " + when (st) {
                    Player.STATE_BUFFERING -> "buffering"; Player.STATE_READY -> "ready"
                    Player.STATE_ENDED -> "ended"; else -> "idle" }, "")
            }
        })
        playerView.player = exo
        player = exo

        val resume = Store.getPos(this, PlaybackHolder.subjectId, PlaybackHolder.se, PlaybackHolder.ep)
        playStream(currentIndex, resume)
        startSaveLoop()
    }

    private fun playStream(index: Int, positionMs: Long) {
        val r = resolved ?: return
        val stream = r.streams.getOrNull(index) ?: return
        currentIndex = index
        qualityBtn.text = stream.resolutionLabel
        val factory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setUserAgent(stream.headers["User-Agent"])
            .setAllowCrossProtocolRedirects(true)
        val subs = r.subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(guessSubMime(s.url)).setLanguage(s.language).setLabel(s.label).build()
        }
        val item = MediaItem.Builder().setUri(stream.url).setSubtitleConfigurations(subs).build()
        val source = DefaultMediaSourceFactory(factory).createMediaSource(item)
        val p = player ?: return
        p.setMediaSource(source); p.prepare()
        if (positionMs > 0) p.seekTo(positionMs)
        p.playWhenReady = true
        OperationLog.add(LogLevel.INFO, "player start",
            "${r.title} · ${stream.resolutionLabel} · ${r.subtitles.size} subs" + if (positionMs > 0) " · resume ${positionMs/1000}s" else "")
    }

    private fun applySubtitleStyle() {
        val st = Store.subStyle(this)
        val sv = playerView.subtitleView ?: return
        sv.setApplyEmbeddedStyles(false)
        sv.setApplyEmbeddedFontSizes(false)
        sv.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, st.sizeSp.toFloat())
        val fg = withAlpha(st.textColor.toInt(), st.textOpacity)
        val bg = (st.bgOpacity * 255 / 100 shl 24)  // black box with opacity
        val edge = when (st.edge) {
            2 -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            1 -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            else -> CaptionStyleCompat.EDGE_TYPE_NONE
        }
        val tf = when (st.font) {
            1 -> Typeface.SERIF; 2 -> Typeface.MONOSPACE
            3 -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); else -> Typeface.DEFAULT
        }
        sv.setStyle(CaptionStyleCompat(fg, bg, 0x00000000, edge, AColor.BLACK, tf))
    }

    private fun withAlpha(argb: Int, opacityPct: Int): Int {
        val a = (opacityPct.coerceIn(0, 100) * 255 / 100)
        return (a shl 24) or (argb and 0x00FFFFFF)
    }

    private fun startSaveLoop() {
        saveTick = object : Runnable {
            override fun run() {
                savePosition()
                handler.postDelayed(this, 5000)
            }
        }
        handler.postDelayed(saveTick!!, 5000)
    }

    private fun savePosition() {
        val p = player ?: return
        val pos = p.currentPosition; val dur = p.duration
        if (pos <= 0 || PlaybackHolder.subjectId.isEmpty()) return
        Store.savePos(this, WatchEntry(
            subjectId = PlaybackHolder.subjectId, title = PlaybackHolder.title,
            cover = PlaybackHolder.cover, subjectType = PlaybackHolder.subjectType,
            se = PlaybackHolder.se, ep = PlaybackHolder.ep,
            posMs = pos, durMs = if (dur > 0) dur else 0L, updatedAt = System.currentTimeMillis()
        ))
    }

    private fun showQualityMenu(anchor: View) {
        val r = resolved ?: return
        val menu = PopupMenu(this, anchor)
        r.streams.forEachIndexed { i, s -> menu.menu.add(0, i, i, s.resolutionLabel + if (i == currentIndex) "  ✓" else "") }
        menu.setOnMenuItemClickListener { mi ->
            if (mi.itemId != currentIndex) playStream(mi.itemId, player?.currentPosition ?: 0L); true
        }
        menu.show()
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
                if (e1 == null || abs(dy) <= abs(dx) * 1.5f) return false
                if (e1.x < w / 2) adjustBrightness(dy) else adjustVolume(dy); return true
            }
        })
        playerView.setOnTouchListener { _, ev -> detector.onTouchEvent(ev); false }
    }

    private fun adjustVolume(dy: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val next = (audio.getStreamVolume(AudioManager.STREAM_MUSIC) + if (dy > 0) 1 else -1).coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0); flash("الصوت ${next * 100 / max}%")
    }
    private fun adjustBrightness(dy: Float) {
        val lp = window.attributes
        var b = if (lp.screenBrightness < 0) 0.5f else lp.screenBrightness
        b = (b + if (dy > 0) 0.05f else -0.05f).coerceIn(0.02f, 1f)
        lp.screenBrightness = b; window.attributes = lp; flash("السطوع ${(b * 100).toInt()}%")
    }

    private var flashRunnable: Runnable? = null
    private fun flash(text: String) {
        feedback?.apply {
            this.text = text; visibility = View.VISIBLE
            flashRunnable?.let { removeCallbacks(it) }
            flashRunnable = Runnable { visibility = View.GONE }; postDelayed(flashRunnable, 700)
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
    override fun onStop() { super.onStop(); savePosition(); if (!isInPictureInPictureMode) player?.pause() }
    override fun onDestroy() {
        super.onDestroy(); savePosition()
        saveTick?.let { handler.removeCallbacks(it) }
        player?.release(); player = null
    }
}

object PlaybackHolder {
    @Volatile var resolved: PlayResolved? = null
    @Volatile var streamIndex: Int = 0
    @Volatile var subjectId: String = ""
    @Volatile var title: String = ""
    @Volatile var cover: String? = null
    @Volatile var subjectType: Int = 1
    @Volatile var se: Int = 0
    @Volatile var ep: Int = 0
}
