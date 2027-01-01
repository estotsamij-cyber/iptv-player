package ee.iptv.player

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import kotlin.concurrent.thread

/** plays a film or the episodes of a series from the library */
class VodActivity : Activity() {
    private lateinit var s: Settings
    private var player: ExoPlayer? = null
    private lateinit var root: FrameLayout
    private lateinit var view: PlayerView
    private lateinit var panel: LinearLayout
    private lateinit var title: TextView
    private lateinit var times: TextView
    private lateinit var tech: TextView
    private lateinit var info: TextView
    private val stats = StreamStats()
    private lateinit var seek: SeekBar
    private lateinit var pauseButton: TextView
    private lateinit var qualityButton: TextView
    private lateinit var previousButton: TextView
    private lateinit var nextButton: TextView
    private lateinit var formatButton: TextView
    private lateinit var skipped: TextView
    private lateinit var taps: GestureDetector

    private var series = listOf<JSONObject>()
    private var index = 0
    /** the portal's answer for what is on screen: the film itself or one episode */
    private var current: JSONObject? = null
    private var links = listOf<Pair<String, String>>()
    private var link = 0
    private var triedHls = false
    /** where to go on from, milliseconds */
    private var resume = 0L
    private var aspect = 0
    private var asked = 0
    private var inPanel = false
    private var target = 0L
    private var seeking = false
    private var skipSide = 0
    private var skipTotal = 0L
    private var skippedAt = 0L
    private var countdown = 0
    private var savedAt = 0L

    private val hide = Runnable { hidePanel() }
    private val hideSkipped = Runnable { skipped.visibility = View.GONE }
    private val applySeek = Runnable { seeking = false; player?.seekTo(target * 1000) }
    private val tick = object : Runnable {
        override fun run() {
            stats.sample()
            progress()
            if (player?.isPlaying == true && SystemClock.elapsedRealtime() - savedAt > 20_000) save()
            view.postDelayed(this, 1000)
        }
    }
    private val count = object : Runnable {
        override fun run() {
            if (countdown <= 0) return
            countdown--
            if (countdown == 0) { load(index + 1); return }
            tech.text = next()
            view.postDelayed(this, 1000)
        }
    }

    private fun next() = "Дальше: ${name(index + 1)} через $countdown с. OK — сразу, Назад — выйти"

    private fun name(i: Int) = series.getOrNull(i)?.optString("title").orEmpty().ifEmpty { "серия ${i + 1}" }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // the process was restarted and there is nothing to play any more
        if (VodNow.details.length() == 0) { finish(); return }
        s = Settings(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        series = episodes(VodNow.details)
        index = state?.getInt("index") ?: VodNow.episode
        resume = state?.getLong("resume") ?: (VodNow.position * 1000)
        aspect = s.aspect.coerceIn(ASPECTS.indices)

        view = PlayerView(this).apply { useController = false }
        title = TextView(this).apply { textSize = (s.font + 3).toFloat(); setTextColor(-1) }
        times = TextView(this).apply { textSize = (s.font - 4).toFloat(); setTextColor(0xFFC8D4EA.toInt()) }
        tech = TextView(this).apply { textSize = (s.font - 4).toFloat(); setTextColor(s.colors.accent) }
        info = TextView(this).apply { textSize = (s.font - 6).toFloat(); setTextColor(0xFFC8D4EA.toInt()) }
        seek = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(s.colors.accent)
            thumbTintList = ColorStateList.valueOf(s.colors.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) seekSoon(value.toLong())
                }
                override fun onStartTrackingTouch(bar: SeekBar) { panel.removeCallbacks(hide) }
                override fun onStopTrackingTouch(bar: SeekBar) { keep() }
            })
        }
        val buttons = LinearLayout(this)
        fun add(label: String, click: () -> Unit): TextView {
            val b = button(label, s) { click(); keep() }
            b.textSize = (s.font - 2).toFloat()
            buttons.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            return b
        }
        pauseButton = add("Пауза") { toggle() }
        previousButton = add("‹ Серия") { load(index - 1) }
        nextButton = add("Серия ›") { load(index + 1) }
        qualityButton = add("") {
            s.quality = QUALITIES[(QUALITIES.indexOf(s.quality) + 1) % QUALITIES.size]
            qualityButton.text = qualityName(s.quality)
            val d = current ?: return@add
            resume = position()
            links = streams(d, s.quality)
            link = 0
            triedHls = false
            run(false)
        }
        formatButton = add("") { aspect = (aspect + 1) % ASPECTS.size; format() }
        add("Звук") { player?.let { chooseTracks(it, C.TRACK_TYPE_AUDIO, "Звуковая дорожка") } }
        add("Субтитры") { player?.let { chooseTracks(it, C.TRACK_TYPE_TEXT, "Субтитры") } }
        qualityButton.text = qualityName(s.quality)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box((((100 - s.see) * 255 / 100) shl 24) or s.colors.panel)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
        }
        panel.addView(title)
        panel.addView(seek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panel.addView(times)
        panel.addView(info)
        panel.addView(tech)
        panel.addView(HorizontalScrollView(this).apply { addView(buttons); setPadding(0, dp(8), 0, 0) })
        skipped = TextView(this).apply {
            textSize = (s.font + 6).toFloat(); setTextColor(-1); background = box(0x99000000.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10)); visibility = View.GONE
        }

        taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (skipping() && side(e) == skipSide) skip(skipSide, 1)
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (side(e) != 0) skip(side(e), 1)
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (skipping()) return true
                if (panel.visibility == View.VISIBLE) hidePanel() else showPanel()
                return true
            }
        })

        root = FrameLayout(this).apply { background = ColorDrawable(0xFF000000.toInt()) }
        root.addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.setOnTouchListener { _, e -> taps.onTouchEvent(e) }
        view.setOnTouchListener { _, e -> taps.onTouchEvent(e) }
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { format() } }
        root.addView(skipped, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(dp(24), 0, dp(24), 0) })
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
        underCamera()
        setContentView(root)
        skipped.clearOfCamera()
        panel.clearOfCamera()
        fullscreen()
        format()
    }

    private fun fullscreen() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        fullscreen()
    }

    private fun format() {
        formatButton.text = "⤢ " + ASPECTS[aspect]
        view.resizeMode = when (aspect) {
            0 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
        if (root.width == 0 || root.height == 0) return
        val ratio = when (aspect) { 3 -> 16f / 9; 4 -> 4f / 3; else -> 0f }
        var w = -1
        var h = -1
        if (ratio > 0f) {
            w = minOf(root.width, (root.height * ratio).toInt())
            h = (w / ratio).toInt()
        }
        val p = view.layoutParams
        if (p.width != w || p.height != h) { p.width = w; p.height = h; view.layoutParams = p }
    }

    override fun onStart() {
        super.onStart()
        if (!::view.isInitialized || player != null) return
        // a film can be read far ahead: as much as the memory of the box allows
        val bytes = (Runtime.getRuntime().maxMemory() * 45 / 100).coerceIn(48L shl 20, 300L shl 20).toInt()
        val load = DefaultLoadControl.Builder()
            // after a stall it collects 10 seconds first, so that it does not stop again at once
            .setBufferDurationsMs(180_000, 300_000, 2_500, 10_000)
            .setTargetBufferBytes(bytes)
            .build()
        stats.limit = bytes
        val source = DefaultDataSource.Factory(this, DefaultHttpDataSource.Factory().setTransferListener(stats))
        player = ExoPlayer.Builder(this, renderers(this, s))
            .setLoadControl(load)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().also { p ->
                view.player = p
                p.addAnalyticsListener(stats)
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) { failed(error) }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended() }
                    override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
                        pauseButton.text = if (ready) "Пауза" else "▶ Пуск"
                        if (!ready) save()
                    }
                })
            }
        load(index)
        view.post(tick)
    }

    override fun onStop() {
        super.onStop()
        if (!::view.isInitialized) return
        save()
        if (player != null && current != null) resume = position()
        view.removeCallbacks(tick)
        view.removeCallbacks(count)
        view.removeCallbacks(applySeek)
        countdown = 0
        seeking = false
        asked++
        player?.release()
        player = null
        current = null
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("index", index)
        out.putLong("resume", resume)
        super.onSaveInstanceState(out)
    }

    /** opens the film, or episode number i of the series */
    private fun load(i: Int) {
        if (series.isNotEmpty() && i !in series.indices) return
        // another episode starts from its beginning, even if the previous one had not loaded yet
        if (i != index) { save(); resume = 0 }
        view.removeCallbacks(count)
        view.removeCallbacks(applySeek)
        countdown = 0
        seeking = false
        index = i
        current = null
        stats.reset()
        player?.stop()
        val film = VodNow.details.optString("title").ifEmpty { VodNow.item.optString("title") }
        title.text = if (series.isEmpty()) film else "$film · ${name(i)}"
        previousButton.visibility = if (series.isNotEmpty() && i > 0) View.VISIBLE else View.GONE
        nextButton.visibility = if (i + 1 < series.size) View.VISIBLE else View.GONE
        tech.text = "Загружаю…"
        showPanel(false)
        val number = ++asked
        fun start(details: JSONObject) {
            current = details
            links = streams(details, s.quality)
            link = 0
            triedHls = false
            if (links.isEmpty()) tech.text = "У этого видео нет ссылки на поток" else run(false)
        }
        if (series.isEmpty()) { start(VodNow.details); return }
        val address = s.portal
        val request = flickRequest(series[i])
        thread {
            val result = runCatching { Portal.call(address, request) }
            runOnUiThread {
                if (number != asked || isDestroyed) return@runOnUiThread
                result.fold({ start(it) }) { tech.text = "Серия не открылась" }
            }
        }
    }

    private fun run(asHls: Boolean) {
        val p = player ?: return
        val item = MediaItem.Builder().setUri(links[link].second)
        if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        stats.newStream()
        p.setMediaItem(item.build(), resume)
        p.prepare()
        p.play()
        tech.text = ""
    }

    private fun failed(error: PlaybackException) {
        if (current == null) return
        resume = maxOf(position(), resume)
        if (!triedHls) { triedHls = true; run(true); return }
        if (link + 1 < links.size) {
            val was = links[link].first
            link++
            triedHls = false
            run(false)
            Toast.makeText(this, "${qualityName(was)} не открылось, пробую ${qualityName(links[link].first)}", Toast.LENGTH_SHORT).show()
            return
        }
        showPanel(false)
        panel.removeCallbacks(hide)
        tech.text = "Видео не идёт: ${error.errorCodeName}"
    }

    private fun position(): Long = player?.currentPosition?.takeIf { it > 0 } ?: resume

    private fun duration(): Long = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000) ?: 0

    private fun save(at: Long? = null) {
        val p = player ?: return
        val d = current ?: return
        val length = duration()
        val pos = at ?: (p.currentPosition / 1000)
        if (length <= 0 || pos <= 0) return
        savedAt = SystemClock.elapsedRealtime()
        val card = VodNow.details
        val item = VodNow.item
        fun text(name: String) = card.optString(name).ifEmpty { item.optString(name) }
        val entry = JSONObject().put("fid", card.optLong("fid").takeIf { it > 0 } ?: item.optLong("fid"))
            .put("kind", if (series.isEmpty()) "movie" else "series")
            .put("pos", minOf(pos, length)).put("dur", length)
            .put("title", text("title")).put("year", text("year")).put("img", text("img"))
        if (series.isNotEmpty()) entry.put("ep", series[index].optLong("fid").takeIf { it > 0 } ?: d.optLong("fid"))
            .put("ei", index).put("et", series[index].optString("title"))
        History.save(s, entry, index + 1 >= series.size)
    }

    private fun ended() {
        if (current == null) return
        save(duration())
        if (index + 1 >= series.size) { finish(); return }
        countdown = 6
        showPanel(false)
        panel.removeCallbacks(hide)
        count.run()
    }

    private fun toggle() {
        val p = player ?: return
        if (p.playWhenReady) p.pause() else p.play()
    }

    private fun progress() {
        val p = player ?: return
        if (current == null || panel.visibility != View.VISIBLE || seeking) return
        val length = duration()
        val at = p.currentPosition / 1000
        if (length > 0 && seek.max != length.toInt()) {
            seek.max = length.toInt()
            // setting the range resets the step the remote moves by
            seek.keyProgressIncrement = s.step
        }
        seek.progress = at.toInt()
        seek.secondaryProgress = (p.bufferedPosition / 1000).toInt()
        info.text = stats.describe(p)
        val playing = links.getOrNull(link)?.first.orEmpty()
        times.text = "${timeText(at)} / ${if (length > 0) timeText(length) else "—"} · " +
            (if (playing.isEmpty()) "" else qualityName(playing)) +
            (p.videoFormat?.let { " · ${it.width}×${it.height}" } ?: "")
        if (countdown == 0 && p.playerError == null) tech.text = if (p.playbackState == Player.STATE_BUFFERING) "Буферизация…" else ""
    }

    private fun seekSoon(to: Long) {
        target = to
        seeking = true
        times.text = "Перемотка на ${timeText(to)} / ${timeText(duration())}"
        view.removeCallbacks(applySeek)
        view.postDelayed(applySeek, 600)
        keep()
    }

    private fun side(e: MotionEvent) = when {
        e.rawX < root.width / 3f -> -1
        e.rawX > root.width * 2 / 3f -> 1
        else -> 0
    }

    private fun skipping() = SystemClock.elapsedRealtime() - skippedAt < 800

    /** one or more steps back or forward; presses that follow quickly add up */
    private fun skip(direction: Int, times: Int) {
        val length = duration()
        if (current == null || length <= 0) return
        if (!skipping() || direction != skipSide) skipTotal = 0
        skipSide = direction
        skippedAt = SystemClock.elapsedRealtime()
        val step = s.step * times
        val from = if (seeking) target else (player?.currentPosition ?: 0) / 1000
        val to = (from + direction * step).coerceIn(0, maxOf(0, length - 3))
        // count only what was really skipped: nothing is added at the start or the end
        skipTotal += kotlin.math.abs(to - from)
        target = to
        seeking = true
        view.removeCallbacks(applySeek)
        view.postDelayed(applySeek, 700)
        seek.progress = to.toInt()
        skipped.text = (if (direction < 0) "⏪  $skipTotal сек" else "$skipTotal сек  ⏩") + "\n${timeText(to)} / ${timeText(length)}"
        skipped.gravity = Gravity.CENTER
        (skipped.layoutParams as FrameLayout.LayoutParams).gravity =
            Gravity.CENTER_VERTICAL or (if (direction < 0) Gravity.START else Gravity.END)
        skipped.requestLayout()
        skipped.visibility = View.VISIBLE
        skipped.removeCallbacks(hideSkipped)
        skipped.postDelayed(hideSkipped, 900)
    }

    /** shown without the remote's focus, so that left and right keep seeking */
    private fun showPanel(refresh: Boolean = true) {
        if (!inPanel) panel.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        panel.visibility = View.VISIBLE
        if (refresh) progress()
        keep()
    }

    private fun enterPanel() {
        inPanel = true
        panel.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        showPanel()
        pauseButton.requestFocus()
    }

    private fun hidePanel() {
        if (countdown > 0) return
        inPanel = false
        panel.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        panel.clearFocus()
        panel.visibility = View.GONE
    }

    private fun keep() {
        panel.removeCallbacks(hide)
        panel.postDelayed(hide, 8000)
    }

    private var swallowBack = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (voiceKey(e) {
                startActivity(Intent(this, MediaActivity::class.java).putExtra("query", it)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }) return true
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        if (code == KeyEvent.KEYCODE_BACK && swallowBack) {
            if (e.action == KeyEvent.ACTION_UP) swallowBack = false
            return true
        }
        val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        if (countdown > 0 && ok) { if (down && e.repeatCount == 0) load(index + 1); return true }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (down && e.repeatCount == 0) { toggle(); showPanel() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) skip(-1, 1); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) skip(1, 1); return true }
        }
        if (countdown > 0) return super.dispatchKeyEvent(e)
        if (code == KeyEvent.KEYCODE_BACK && down && panel.visibility == View.VISIBLE) {
            swallowBack = true
            hidePanel()
            return true
        }
        if (!inPanel) when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // a held button speeds up
                if (down) skip(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1, if (e.repeatCount < 12) 1 else if (e.repeatCount < 35) 3 else 6)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // entered on release, so that the same press does not also click the button
                if (!down) enterPanel()
                return true
            }
        } else if (down) keep()
        return super.dispatchKeyEvent(e)
    }
}
