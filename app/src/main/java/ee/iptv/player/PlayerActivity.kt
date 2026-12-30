package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerActivity : Activity() {
    private lateinit var s: Settings
    private var player: ExoPlayer? = null
    private var meter: DefaultBandwidthMeter? = null
    private lateinit var view: PlayerView
    private lateinit var panel: LinearLayout
    private lateinit var title: TextView
    private lateinit var tech: TextView
    private lateinit var number: TextView
    private lateinit var star: TextView
    private var index = 0
    private var triedHls = false
    private var retries = 0
    private var typed = ""
    @Volatile private var fps = 0f
    private var lastFrame = 0L
    private val gaps = ArrayList<Long>()

    private val hide = Runnable {
        panel.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(220).withEndAction { panel.visibility = View.GONE }.start()
    }
    private val jump = Runnable {
        val n = typed.toIntOrNull()
        typed = ""
        number.visibility = View.GONE
        if (n != null && n in 1..Playback.list.size) go(n - 1)
    }
    private val restart = Runnable { play(triedHls) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Playback.list.isEmpty()) { finish(); return }
        s = Settings(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        index = (state?.getInt("index") ?: intent.getIntExtra("index", 0)).coerceIn(Playback.list.indices)

        view = PlayerView(this).apply {
            useController = false
            resizeMode = when (s.aspect) {
                1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        val glass = (((100 - s.see) * 255 / 100) shl 24) or s.colors.panel
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = box(glass); setPadding(dp(16), dp(12), dp(16), dp(12)) }
        title = TextView(this).apply { textSize = (s.font + 4).toFloat(); setTextColor(-1) }
        tech = TextView(this).apply { textSize = (s.font - 4).toFloat(); setTextColor(0xFFC8D4EA.toInt()) }
        val buttons = LinearLayout(this)
        fun add(label: String, click: () -> Unit): TextView {
            val b = button(label, s) { click(); keep() }
            b.textSize = (s.font - 2).toFloat()
            buttons.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            return b
        }
        add("◀") { go(index - 1) }
        add("▶") { go(index + 1) }
        add("Каналы") { finish() }
        star = add("★") { s.toggleFavorite(Playback.list[index].url); describe() }
        add("Звук") { tracks(C.TRACK_TYPE_AUDIO, "Звуковая дорожка") }
        add("Субтитры") { tracks(C.TRACK_TYPE_TEXT, "Субтитры") }
        panel.addView(title)
        panel.addView(tech)
        panel.addView(HorizontalScrollView(this).apply { addView(buttons); setPadding(0, dp(8), 0, 0) })

        number = TextView(this).apply { textSize = 42f; setTextColor(-1); background = box(glass); setPadding(dp(20), dp(8), dp(20), dp(8)); visibility = View.GONE }
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
        root.addView(number, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(16), dp(16), 0, 0) })
        if (s.clock) root.addView(TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = (s.font + 6).toFloat(); setTextColor(-1); setShadowLayer(6f, 0f, 0f, -0x1000000)
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(16), dp(20), 0) })
        view.setOnClickListener { if (panel.visibility == View.VISIBLE) hide.run() else showPanel() }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        if (Playback.list.isEmpty()) return
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        if (s.software) renderers.setMediaCodecSelector(MediaCodecSelector { mime, secure, tunneling ->
            MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedByDescending { it.softwareOnly }
        })
        val max = when (s.buffer) { 1 -> 90_000; 2 -> 15_000; else -> 50_000 }
        val min = when (s.buffer) { 1 -> 50_000; 2 -> 5_000; else -> 20_000 }
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(min, max, 1_500, 3_000).build()
        val bandwidth = DefaultBandwidthMeter.Builder(this).build()
        meter = bandwidth
        player = ExoPlayer.Builder(this, renderers).setLoadControl(load).setBandwidthMeter(bandwidth).build().also { p ->
            view.player = p
            p.setVideoFrameMetadataListener(VideoFrameMetadataListener { timeUs, _, _, _ -> measure(timeUs) })
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    // links without an .m3u8 ending are often HLS too
                    if (!triedHls) { triedHls = true; play(true) }
                    else if (s.restart && retries < 5) { retries++; tech.text = "Перезапуск $retries…"; showPanel(false); view.postDelayed(restart, 2000) }
                    else { tech.text = "Канал не идёт: ${error.errorCodeName}"; showPanel(false); panel.removeCallbacks(hide) }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) { retries = 0; describe() }
                }
            })
        }
        go(index)
    }

    override fun onStop() {
        super.onStop()
        if (!::view.isInitialized) return
        view.removeCallbacks(restart)
        view.removeCallbacks(jump)
        player?.release()
        player = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("index", index)
        super.onSaveInstanceState(out)
    }

    private fun go(i: Int) {
        val n = Playback.list.size
        index = (i % n + n) % n
        val url = Playback.list[index].url
        s.last = url
        s.p.edit().putInt("views:$url", s.p.getInt("views:$url", 0) + 1).apply()
        triedHls = false
        retries = 0
        view.removeCallbacks(restart)
        play(false)
        showPanel()
    }

    private fun play(asHls: Boolean) {
        val p = player ?: return
        fps = 0f
        lastFrame = 0L
        synchronized(gaps) { gaps.clear() }
        val item = MediaItem.Builder().setUri(Playback.list[index].url)
        if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(item.build())
        p.prepare()
        p.play()
        describe()
    }

    /** many streams do not declare a frame rate, so it is measured from the frames */
    private fun measure(timeUs: Long) {
        synchronized(gaps) {
            if (fps > 0f) return
            val gap = timeUs - lastFrame
            lastFrame = timeUs
            if (gap in 5_000L..100_000L) gaps.add(gap)
            if (gaps.size < 60) return
            val measured = 1_000_000f / gaps.sorted()[30]
            fps = measured
        }
        runOnUiThread { if (s.afr) matchRate(fps); describe() }
    }

    private fun matchRate(rate: Float) {
        val screen = windowManager.defaultDisplay
        val now = screen.mode
        val best = screen.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .filter { val k = (it.refreshRate / rate).roundToInt(); k >= 1 && abs(it.refreshRate - rate * k) < 0.5f }
            .minByOrNull { abs(it.refreshRate - rate * (it.refreshRate / rate).roundToInt()) } ?: return
        if (best.modeId != now.modeId) window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun describe() {
        val c = Playback.list[index]
        title.text = "${index + 1}.  ${c.name}" + if (c.url in s.favorites) "  ★" else ""
        star.text = if (c.url in s.favorites) "★ убрать" else "★ в избранное"
        val v = player?.videoFormat
        val parts = ArrayList<String>()
        if (v != null && v.width > 0) parts.add("${v.width}×${v.height}")
        if (fps > 0f) parts.add("${fps.roundToInt()} fps")
        v?.sampleMimeType?.let { parts.add(it.substringAfter('/')) }
        player?.audioFormat?.sampleMimeType?.let { parts.add(it.substringAfter('/')) }
        meter?.let { parts.add("сеть %.1f Мбит/с".format(it.bitrateEstimate / 1_000_000f)) }
        if (s.afr) parts.add("экран ${windowManager.defaultDisplay.mode.refreshRate.roundToInt()} Гц")
        tech.text = parts.joinToString("  ·  ")
    }

    private fun tracks(type: Int, header: String) {
        val p = player ?: return
        val found = ArrayList<Pair<TrackGroup, Int>>()
        val names = ArrayList<String>()
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                found.add(g.mediaTrackGroup to i)
                names.add(listOfNotNull(f.label, f.language, f.sampleMimeType?.substringAfter('/')).joinToString(" · ").ifEmpty { "Дорожка ${names.size + 1}" })
            }
        }
        if (type == C.TRACK_TYPE_TEXT) names.add(0, "Выключить")
        if (names.isEmpty()) { Toast.makeText(this, "Других дорожек нет", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(header).setItems(names.toTypedArray()) { _, choice ->
            val i = if (type == C.TRACK_TYPE_TEXT) choice - 1 else choice
            val params = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, i < 0)
            if (i >= 0) params.addOverride(TrackSelectionOverride(found[i].first, found[i].second))
            p.trackSelectionParameters = params.build()
        }.show()
    }

    private fun showPanel(refresh: Boolean = true) {
        if (refresh) describe()
        panel.animate().cancel()
        if (panel.visibility != View.VISIBLE) {
            panel.alpha = 0f
            panel.translationY = dp(40).toFloat()
            panel.visibility = View.VISIBLE
        }
        panel.animate().alpha(1f).translationY(0f).setDuration(220).withEndAction(null).start()
        keep()
    }

    private fun keep() {
        panel.removeCallbacks(hide)
        panel.postDelayed(hide, 6000)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val open = panel.visibility == View.VISIBLE
        val code = e.keyCode
        if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            if (down && typed.length < 5) {
                typed += (code - KeyEvent.KEYCODE_0).toString()
                number.text = typed
                number.visibility = View.VISIBLE
                view.removeCallbacks(jump)
                view.postDelayed(jump, 1500)
            }
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) go(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) go(index - 1); return true }
            KeyEvent.KEYCODE_BACK -> if (open) { if (!down) hide.run(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (!open) {
                    if (down) {
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT) finish()
                        else { showPanel(); (star.parent as LinearLayout).getChildAt(2).requestFocus() }
                    }
                    return true
                } else keep()
        }
        return super.dispatchKeyEvent(e)
    }
}
