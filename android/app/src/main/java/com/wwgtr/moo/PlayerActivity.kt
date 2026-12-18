package com.wwgtr.moo

import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/** Internal video player: custom headers (cookie/referer), subtitle tracks, quality via track selector. */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val resolved = PlaybackHolder.resolved
        val streamIndex = PlaybackHolder.streamIndex
        if (resolved == null || resolved.streams.isEmpty()) { finish(); return }
        val stream = resolved.streams.getOrElse(streamIndex) { resolved.streams.first() }

        val view = PlayerView(this).apply {
            keepScreenOn = true
            setShowSubtitleButton(true)
        }
        setContentView(view)

        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers)
            .setUserAgent(stream.headers["User-Agent"])
            .setAllowCrossProtocolRedirects(true)

        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()

        val subConfigs = resolved.subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(guessSubMime(s.url))
                .setLanguage(s.language)
                .setLabel(s.label)
                .build()
        }

        val item = MediaItem.Builder()
            .setUri(stream.url)
            .setSubtitleConfigurations(subConfigs)
            .build()

        exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                OperationLog.add(LogLevel.ERROR, "player error: ${error.errorCodeName}",
                    "${error.message}\nstream: ${stream.resolutionLabel} ${if (stream.isDash) "DASH" else "direct"}\nurl: ${stream.url.take(120)}")
            }
            override fun onPlaybackStateChanged(state: Int) {
                val s = when (state) {
                    androidx.media3.common.Player.STATE_BUFFERING -> "buffering"
                    androidx.media3.common.Player.STATE_READY -> "ready (playing)"
                    androidx.media3.common.Player.STATE_ENDED -> "ended"
                    else -> "idle"
                }
                OperationLog.add(LogLevel.INFO, "player: $s", "")
            }
        })

        view.player = exo
        exo.setMediaItem(item)
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        OperationLog.add(LogLevel.INFO, "player start", "${resolved.title} · ${stream.resolutionLabel} · ${resolved.subtitles.size} subs")
    }

    private fun guessSubMime(url: String): String {
        val u = url.lowercase()
        return when {
            u.contains(".vtt") -> MimeTypes.TEXT_VTT
            u.contains(".ass") || u.contains(".ssa") -> MimeTypes.TEXT_SSA
            u.contains(".ttml") || u.contains(".xml") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP   // .srt default
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}

/** Avoids serializing large data through intents (same-process launch). */
object PlaybackHolder {
    @Volatile var resolved: PlayResolved? = null
    @Volatile var streamIndex: Int = 0
}
