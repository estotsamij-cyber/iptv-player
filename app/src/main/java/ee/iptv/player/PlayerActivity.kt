package ee.iptv.player

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var bar: LinearLayout
    private lateinit var info: TextView
    private var index = 0
    private var triedHls = false
    private val hide = Runnable { bar.visibility = View.GONE }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Playback.list.isEmpty()) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        index = state?.getInt("index") ?: intent.getIntExtra("index", 0)
        view = PlayerView(this).apply { useController = false }
        info = TextView(this).apply { textSize = 20f; setTextColor(-1) }
        bar = LinearLayout(this).apply { setBackgroundColor(0xCC0B1632.toInt()); setPadding(24, 12, 24, 12) }
        bar.addView(Button(this).apply { text = "◀"; isFocusable = false; setOnClickListener { step(-1) } })
        bar.addView(Button(this).apply { text = "▶"; isFocusable = false; setOnClickListener { step(1) } })
        bar.addView(info)
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.setOnClickListener { showInfo() }
        view.setOnClickListener { showInfo() }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        if (Playback.list.isEmpty()) return
        player = ExoPlayer.Builder(this).build().also { p ->
            view.player = p
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    // links without an .m3u8 ending are often HLS too
                    if (!triedHls) { triedHls = true; play(true) }
                    else { info.text = "Канал не идёт: ${error.errorCodeName}"; bar.visibility = View.VISIBLE }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) showInfo()
                }
            })
        }
        triedHls = false
        play(false)
    }

    override fun onStop() {
        super.onStop()
        player?.release()
        player = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("index", index)
        super.onSaveInstanceState(out)
    }

    private fun play(asHls: Boolean) {
        val p = player ?: return
        val item = MediaItem.Builder().setUri(Playback.list[index].url)
        if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(item.build())
        p.prepare()
        p.play()
        showInfo()
    }

    private fun step(d: Int) {
        val n = Playback.list.size
        index = (index + d + n) % n
        triedHls = false
        play(false)
    }

    private fun showInfo() {
        val f = player?.videoFormat
        val tech = if (f != null && f.width > 0)
            "  ·  ${f.width}×${f.height}" + (if (f.frameRate > 0) " ${f.frameRate.toInt()} fps" else "") +
                "  ·  ${f.sampleMimeType?.substringAfter('/') ?: ""}"
        else ""
        info.text = "  ${index + 1}. ${Playback.list[index].name}$tech"
        bar.visibility = View.VISIBLE
        bar.removeCallbacks(hide)
        bar.postDelayed(hide, 4000)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val action: (() -> Unit)? = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> ({ step(1) })
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> ({ step(-1) })
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> ({ showInfo() })
            else -> null
        }
        if (action == null) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN) action()
        return true
    }
}
