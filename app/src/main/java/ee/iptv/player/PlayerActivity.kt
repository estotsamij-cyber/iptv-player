package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.view.Window
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.util.Rational
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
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
    private lateinit var root: LinearLayout
    private lateinit var clockView: TextClock
    private lateinit var fullButton: TextView
    private var list: ListView? = null
    /** the channel or category list laid over the running picture */
    private var drawer: LinearLayout? = null
    private lateinit var stage: FrameLayout
    private var drawerGroup = ""
    private var pickingGroup = false
    private var drawerList: ListView? = null
    private var startAt = 0L
    private var forced = false
    /** starts as the one from the settings, the panel button changes it until the player is closed */
    private var aspect = 0
    private lateinit var formatButton: TextView
    private var glass = 0
    private val portrait get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    private var triedHls = false
    private var retries = 0
    private var typed = ""
    private lateinit var seek: SeekBar
    private lateinit var next: TextView
    private lateinit var times: TextView
    private lateinit var liveButton: TextView
    private lateinit var channelsButton: TextView
    private lateinit var swipes: GestureDetector
    private lateinit var skipped: TextView
    private var skipSide = 0
    private var skipTotal = 0L
    private var skippedAt = 0L
    private val hideSkipped = Runnable { skipped.visibility = View.GONE }
    /** 0 while watching live, otherwise the moment in the archive playback began from */
    private var from = 0L
    private var since = 0L
    private var played = 0L
    private var shown: Show? = null
    private var target = 0L
    private var seeking = false
    private val applySeek = Runnable { seeking = false; seekTo(target) }
    private val tick = object : Runnable {
        override fun run() {
            stats()
            if (panel.visibility == View.VISIBLE) progress()
            view.postDelayed(this, 1000)
        }
    }
    private var fps = 0f
    private var lost = 0f
    private var statAt = 0L
    private var drawnBefore = 0
    private var droppedBefore = 0
    private var lastFrame = 0L
    private val gaps = ArrayList<Long>()

    /** true only after OK: until then the bar is just a caption and the remote keeps zapping */
    private var inPanel = false

    /** Android hands focus to a bar that appears on its own, so it has to be shut out */
    private fun leavePanel() {
        inPanel = false
        panel.descendantFocusability = if (portrait) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (!portrait) panel.clearFocus()
    }

    private fun enterPanel() {
        inPanel = true
        panel.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        showPanel()
        channelsButton.requestFocus()
    }

    private val hide = Runnable {
        if (!portrait) leavePanel()
        if (!portrait) panel.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(220).withEndAction { panel.visibility = View.GONE }.start()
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
        aspect = (state?.getInt("aspect") ?: s.aspect).coerceIn(ASPECTS.indices)
        if (state == null) startAt = intent.getLongExtra("from", 0)
        index = (state?.getInt("index") ?: intent.getIntExtra("index", 0)).coerceIn(Playback.list.indices)

        view = PlayerView(this).apply {
            useController = false
        }
        glass = (((100 - s.see) * 255 / 100) shl 24) or s.colors.panel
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
        channelsButton = add("Каналы") { showChannels(watchedGroup()) }
        fullButton = add("⛶ Весь экран") { forced = true; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        liveButton = add("● В эфир") { live() }
        add("Программа") { guide() }
        star = add("★") { s.toggleFavorite(Playback.list[index].url); describe() }
        formatButton = add("") {
            aspect = (aspect + 1) % ASPECTS.size
            format()
        }
        add("Звук") { tracks(C.TRACK_TYPE_AUDIO, "Звуковая дорожка") }
        add("Субтитры") { tracks(C.TRACK_TYPE_TEXT, "Субтитры") }
        next = TextView(this).apply { textSize = (s.font - 3).toFloat(); setTextColor(-1) }
        times = TextView(this).apply { textSize = (s.font - 5).toFloat(); setTextColor(0xFFC8D4EA.toInt()) }
        seek = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(s.colors.accent)
            thumbTintList = ColorStateList.valueOf(s.colors.accent)
            keyProgressIncrement = s.step
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    val show = shown ?: return
                    if (!fromUser) return
                    target = show.start + value
                    if (target < moment()) {
                        target = minOf(target, System.currentTimeMillis() / 1000 - 30)
                        bar.progress = (target - show.start).toInt()
                    }
                    seeking = true
                    times.text = "Перемотка на ${clock(target)}"
                    view.removeCallbacks(applySeek)
                    view.postDelayed(applySeek, 700)
                    keep()
                }
                override fun onStartTrackingTouch(bar: SeekBar) { panel.removeCallbacks(hide) }
                override fun onStopTrackingTouch(bar: SeekBar) { keep() }
            })
        }
        panel.addView(title)
        panel.addView(next)
        panel.addView(seek, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panel.addView(times)
        panel.addView(tech)
        panel.addView(HorizontalScrollView(this).apply { addView(buttons); setPadding(0, dp(8), 0, 0) })

        number = TextView(this).apply { textSize = 42f; setTextColor(-1); background = box(glass); setPadding(dp(20), dp(8), dp(20), dp(8)); visibility = View.GONE }
        skipped = TextView(this).apply {
            textSize = (s.font + 6).toFloat(); setTextColor(-1); background = box(0x99000000.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10)); visibility = View.GONE
        }
        clockView = TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = (s.font + 6).toFloat(); setTextColor(-1); setShadowLayer(6f, 0f, 0f, -0x1000000)
        }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        swipes = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            // further quick taps on the same side keep adding steps
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (skipping() && side(e) == skipSide) skip(skipSide)
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (side(e) != 0) skip(side(e))
                return true
            }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (drawer != null) { closeDrawer(); return true }
                if (portrait || skipping()) return true
                if (panel.visibility == View.VISIBLE) hide.run() else showPanel()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1 ?: return false).x
                if (abs(dx) < dp(80) || abs(dx) < abs(e2.y - e1.y) * 1.5f) return false
                go(if (dx < 0) index + 1 else index - 1)
                return true
            }
        })
        view.setOnTouchListener { _, e -> swipes.onTouchEvent(e) }
        panel.isClickable = true
        setContentView(root)
        arrange()
        format()
    }

    private fun format() {
        formatButton.text = "⤢ " + ASPECTS[aspect]
        view.resizeMode = when (aspect) {
            0 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
        val box = view.parent as? View ?: return
        if (box.width == 0 || box.height == 0) return
        val ratio = when (aspect) { 3 -> 16f / 9; 4 -> 4f / 3; else -> 0f }
        var w = -1
        var h = -1
        if (ratio > 0f) {
            w = minOf(box.width, (box.height * ratio).toInt())
            h = (w / ratio).toInt()
        }
        val p = view.layoutParams
        if (p.width != w || p.height != h) { p.width = w; p.height = h; view.layoutParams = p }
    }

    /** the category the running channel was picked from */
    private fun watchedGroup(): String {
        val url = Playback.list[index].url
        val saved = s.group.ifEmpty { ALL_CHANNELS }
        return if (channelsIn(s, Playlist.channels(this), saved).any { it.url == url }) saved else Playback.list[index].group
    }

    private fun openDrawer(header: String, adapter: BaseAdapter, at: Int, click: (Int) -> Unit) {
        panel.removeCallbacks(hide)
        panel.animate().cancel()
        leavePanel()
        panel.visibility = View.GONE
        drawer?.let { stage.removeView(it) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box((0xE6 shl 24) or s.colors.panel)
            setPadding(dp(10), dp(10), dp(10), dp(6))
            isClickable = true
        }
        box.addView(TextView(this).apply { text = header; textSize = (s.font + 1).toFloat(); setTextColor(-1); setPadding(dp(8), 0, 0, dp(8)) })
        val items = ListView(this).apply {
            divider = ColorDrawable(0)
            dividerHeight = dp(5)
            isVerticalScrollBarEnabled = false
            selector = box(s.colors.accent and 0x00FFFFFF or 0x33000000).apply { setStroke(dp(2), s.colors.accent) }
            setDrawSelectorOnTop(true)
        }
        items.adapter = adapter
        items.setOnItemClickListener { _, _, i, _ -> click(i) }
        box.addView(items, LinearLayout.LayoutParams(-1, 0, 1f))
        stage.addView(box, FrameLayout.LayoutParams(resources.displayMetrics.widthPixels * 42 / 100, -1, Gravity.START)
            .apply { setMargins(dp(10), dp(10), 0, dp(10)) })
        drawer = box
        drawerList = items
        items.setSelection(at.coerceAtLeast(0))
        items.post { items.requestFocus(); items.setSelection(at.coerceAtLeast(0)) }
    }

    private fun showChannels(group: String) {
        pickingGroup = false
        drawerGroup = group
        val found = channelsIn(s, Playlist.channels(this), group)
        val url = Playback.list[index].url
        val fav = s.favorites
        val adapter = object : BaseAdapter() {
            override fun getCount() = found.size
            override fun getItem(i: Int) = found[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val row = old as? ChannelRow ?: ChannelRow(this@PlayerActivity, s)
                row.bind(i, found[i], found[i].url in fav, found[i].url == url)
                return row
            }
        }
        openDrawer(pretty(group), adapter, found.indexOfFirst { it.url == url }) { i ->
            closeDrawer()
            s.group = group
            Playback.list = found
            go(i)
        }
    }

    private fun showGroups() {
        val names = categories(Playlist.channels(this))
        pickingGroup = true
        val adapter = object : BaseAdapter() {
            override fun getCount() = names.size
            override fun getItem(i: Int) = names[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val row = old as? TextView ?: TextView(this@PlayerActivity)
                row.text = pretty(names[i])
                row.textSize = s.font.toFloat()
                row.setTextColor(-1)
                row.setPadding(dp(14), dp(12), dp(14), dp(12))
                row.background = box(if (names[i] == drawerGroup) s.colors.accent and 0x00FFFFFF or 0x40000000 else 0x14FFFFFF)
                return row
            }
        }
        openDrawer("Категории", adapter, names.indexOf(drawerGroup)) { i -> showChannels(names[i]) }
    }

    private fun closeDrawer() {
        drawer?.let { stage.removeView(it) }
        drawer = null
        drawerList = null
    }

    /** left goes from channels to categories, right and back go the other way */
    private fun drawerKey(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT && code != KeyEvent.KEYCODE_BACK)
            return super.dispatchKeyEvent(e)
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return true
        if (pickingGroup) {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT) {
                val names = categories(Playlist.channels(this))
                val at = drawerList?.selectedItemPosition ?: -1
                showChannels(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) names.getOrNull(at) ?: drawerGroup else drawerGroup)
            }
        } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) showGroups()
        else closeDrawer()
        return true
    }

    /** left third of the picture is back, right third is forward */
    private fun side(e: MotionEvent) = when {
        e.rawX < root.width / 3f -> -1
        e.rawX > root.width * 2 / 3f -> 1
        else -> 0
    }

    private fun skipping() = SystemClock.elapsedRealtime() - skippedAt < 800

    private fun skip(direction: Int) {
        val c = Playback.list[index]
        val now = System.currentTimeMillis() / 1000
        if (c.days <= 0) { Toast.makeText(this, "У этого канала нет архива", Toast.LENGTH_SHORT).show(); return }
        if (direction > 0 && from == 0L && !seeking) { Toast.makeText(this, "Это прямой эфир, вперёд некуда", Toast.LENGTH_SHORT).show(); return }
        if (!skipping() || direction != skipSide) skipTotal = 0
        skipSide = direction
        skippedAt = SystemClock.elapsedRealtime()
        skipTotal += s.step
        var to = (if (seeking) target else moment()) + direction * s.step
        // the archive has nothing from the last half a minute yet
        if (direction < 0) to = minOf(to, now - 30)
        target = to
        seeking = true
        view.removeCallbacks(applySeek)
        view.postDelayed(applySeek, 700)
        shown?.let { seek.progress = (to - it.start).toInt() }
        times.text = "Перемотка на ${clock(minOf(to, now))}"
        skipped.text = if (direction < 0) "⏪  $skipTotal сек" else "$skipTotal сек  ⏩"
        (skipped.layoutParams as FrameLayout.LayoutParams).gravity =
            Gravity.CENTER_VERTICAL or (if (direction < 0) Gravity.START else Gravity.END)
        skipped.requestLayout()
        skipped.visibility = View.VISIBLE
        skipped.removeCallbacks(hideSkipped)
        skipped.postDelayed(hideSkipped, 900)
    }

    /** upright: video on top, the channel list under it; sideways: video fills the screen */
    private fun arrange() {
        panel.removeCallbacks(hide)
        panel.animate().cancel()
        for (v in listOf(view, panel, number, clockView, skipped)) (v.parent as? ViewGroup)?.removeView(v)
        root.removeAllViews()
        list = null
        drawer = null
        drawerList = null
        val screen = FrameLayout(this)
        stage = screen
        screen.addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        // the black sides left by 4:3 and 16:9 answer to taps too
        screen.setOnTouchListener { _, e -> swipes.onTouchEvent(e) }
        screen.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.post { format() } }
        screen.addView(number, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(16), dp(16), 0, 0) })
        // the small floating window shows the picture and nothing else
        if (small) {
            panel.visibility = View.GONE
            number.visibility = View.GONE
            root.addView(screen, LinearLayout.LayoutParams(-1, -1))
            return
        }
        screen.addView(skipped, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).apply { setMargins(dp(24), 0, dp(24), 0) })
        leavePanel()
        panel.alpha = 1f
        panel.translationY = 0f
        panel.visibility = View.VISIBLE
        fullButton.visibility = if (portrait) View.VISIBLE else View.GONE
        channelsButton.visibility = if (portrait) View.GONE else View.VISIBLE
        if (portrait) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
            root.background = background(s)
            panel.background = box(0x14FFFFFF)
            root.addView(screen, LinearLayout.LayoutParams(-1, resources.displayMetrics.widthPixels * 9 / 16))
            root.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            val channels = ListView(this).apply {
                divider = ColorDrawable(0)
                dividerHeight = dp(5)
                isVerticalScrollBarEnabled = false
                selector = ColorDrawable(0)
            }
            channels.adapter = object : BaseAdapter() {
                override fun getCount() = Playback.list.size
                override fun getItem(i: Int) = Playback.list[i]
                override fun getItemId(i: Int) = i.toLong()
                override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                    val row = old as? ChannelRow ?: ChannelRow(this@PlayerActivity, s)
                    row.bind(i, Playback.list[i], Playback.list[i].url in s.favorites, i == index)
                    return row
                }
            }
            channels.setOnItemClickListener { _, _, i, _ -> go(i) }
            channels.setSelection((index - 1).coerceAtLeast(0))
            list = channels
            root.addView(channels, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            root.background = ColorDrawable(0xFF000000.toInt())
            panel.background = box(glass)
            screen.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
            if (s.clock) screen.addView(clockView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(16), dp(20), 0) })
            root.addView(screen, LinearLayout.LayoutParams(-1, -1))
            keep()
        }
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        if (!::root.isInitialized) return
        arrange()
        describe()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // back from the full screen button returns to the upright view first
        if (forced) { forced = false; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER }
        else super.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        if (Playback.list.isEmpty()) return
        if (s.away == 1) { Background.control = ::remote; Background.start(this) }
        else { Background.stop(this); Background.control = null }
        player?.let {
            // back from listening with the picture switched off
            video(true)
            view.removeCallbacks(tick)
            view.post(tick)
            describe()
            notice()
            return
        }
        // a sink that knows nothing about the TV takes plain PCM only, so the box's volume works on every channel
        val factory = object : DefaultRenderersFactory(this) {
            @Suppress("DEPRECATION")
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean, enableOffload: Boolean): AudioSink? =
                if (s.direct) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams, enableOffload)
                else DefaultAudioSink.Builder().build()
        }
        val renderers = factory.setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        if (s.software) renderers.setMediaCodecSelector(MediaCodecSelector { mime, secure, tunneling ->
            MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedByDescending { it.softwareOnly }
        })
        val max = when (s.buffer) { 1 -> 90_000; 2 -> 15_000; else -> 50_000 }
        val min = when (s.buffer) { 1 -> 50_000; 2 -> 5_000; else -> 20_000 }
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(min, max, 1_500, 3_000).build()
        val bandwidth = DefaultBandwidthMeter.Builder(this).build()
        meter = bandwidth
        player = ExoPlayer.Builder(this, renderers).setLoadControl(load).setBandwidthMeter(bandwidth)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().also { p ->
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
                override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { notice() }
                override fun onIsPlayingChanged(playing: Boolean) {
                    val t = SystemClock.elapsedRealtime()
                    if (playing) since = t else if (since > 0) { played += t - since; since = 0 }
                }
            })
        }
        go(index)
        if (startAt > 0) { seekTo(startAt); startAt = 0 }
        view.post(tick)
    }

    override fun onStop() {
        super.onStop()
        if (!::view.isInitialized) return
        view.removeCallbacks(jump)
        view.removeCallbacks(tick)
        // sound only: the player stays, just the picture is not decoded
        if (s.away == 1 && !isFinishing && !isChangingConfigurations && player?.playWhenReady == true) video(false)
        else release()
    }

    override fun onDestroy() {
        if (::view.isInitialized) release()
        super.onDestroy()
    }

    private fun release() {
        view.removeCallbacks(restart)
        view.removeCallbacks(applySeek)
        val p = player ?: return
        player = null
        p.release()
        Background.control = null
        Background.stop(this)
    }

    private fun video(on: Boolean) {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
    }

    /** buttons in the notification and on the lock screen */
    private fun remote(action: String) {
        when (action) {
            "play" -> player?.play()
            "pause" -> player?.pause()
            "next" -> go(index + 1)
            "prev" -> go(index - 1)
            "stop" -> { release(); finish() }
        }
    }

    private fun notice() {
        if (s.away == 1) Background.show(Playback.list[index].name, player?.playWhenReady != false)
    }

    private val small get() = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 26 || s.away != 0 || player == null) return
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
    }

    override fun onPictureInPictureModeChanged(inside: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(inside, config)
        if (!::root.isInitialized) return
        arrange()
        describe()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("index", index)
        out.putInt("aspect", aspect)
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
        view.removeCallbacks(applySeek)
        seeking = false
        from = 0
        play(false)
        leavePanel()
        showPanel()
        notice()
        list?.let {
            (it.adapter as BaseAdapter).notifyDataSetChanged()
            if (index < it.firstVisiblePosition || index >= it.lastVisiblePosition) it.setSelection((index - 1).coerceAtLeast(0))
        }
    }

    private fun play(asHls: Boolean) {
        val p = player ?: return
        fps = 0f
        lost = 0f
        statAt = 0
        lastFrame = 0L
        synchronized(gaps) { gaps.clear() }
        since = 0
        played = 0
        val c = Playback.list[index]
        val now = System.currentTimeMillis() / 1000
        val url = if (from == 0L) c.url else M3u.archiveUrl(c, from, now,
            ((Epg.now(this, c, from)?.stop ?: (from + 3600)) - from).coerceAtLeast(60))
        val item = MediaItem.Builder().setUri(url)
        if (asHls) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        p.setMediaItem(item.build())
        p.prepare()
        p.play()
        describe()
    }

    /** many streams do not declare a frame rate, so it is measured from the frames */
    private fun measure(timeUs: Long) {
        synchronized(gaps) {
            val gap = timeUs - lastFrame
            lastFrame = timeUs
            if (gap in 5_000L..100_000L && gaps.size < 300) gaps.add(gap)
        }
    }

    /** every five seconds: the frame rate and how many frames the device fails to show */
    private fun stats() {
        val p = player ?: return
        val c = p.videoDecoderCounters
        if (!p.isPlaying || c == null) { statAt = 0; return }
        c.ensureUpdated()
        val t = SystemClock.elapsedRealtime()
        if (statAt != 0L && t - statAt < 5000) return
        val seconds = (t - statAt) / 1000f
        val drawn = (c.renderedOutputBufferCount - drawnBefore) / seconds
        val dropped = (c.droppedBufferCount - droppedBefore) / seconds
        val median = synchronized(gaps) {
            val m = if (gaps.size < 30) 0f else 1_000_000f / gaps.sorted()[gaps.size / 2]
            gaps.clear()
            m
        }
        val counted = statAt != 0L && drawn >= 0 && dropped >= 0
        statAt = t
        drawnBefore = c.renderedOutputBufferCount
        droppedBefore = c.droppedBufferCount
        if (!counted) return
        lost = if (dropped >= 0.5f) dropped else 0f
        // with frames missing the gaps between the shown ones say nothing about the stream
        fps = if (lost > 0f) drawn + dropped else median
        if (s.afr && lost == 0f && fps > 0f) matchRate(fps)
        describe()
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
        progress()
        star.text = if (c.url in s.favorites) "★ убрать" else "★ в избранное"
        val v = player?.videoFormat
        val parts = ArrayList<String>()
        if (v != null && v.width > 0) parts.add("${v.width}×${v.height}")
        if (lost > 0f) parts.add("поток ≈${fps.roundToInt()} fps, выпадает ${lost.roundToInt()} в сек")
        else if (fps > 0f) parts.add("${fps.roundToInt()} fps")
        v?.sampleMimeType?.let { parts.add(it.substringAfter('/')) }
        val playing = player?.audioFormat?.sampleMimeType
        if (playing != null) parts.add(playing.substringAfter('/'))
        else if (player?.playbackState == Player.STATE_READY) {
            val audio = player!!.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            parts.add(if (audio.isEmpty()) "в потоке нет звука"
                else "звук ${audio[0].getTrackFormat(0).sampleMimeType?.substringAfter('/')} не поддерживается")
        }
        meter?.let { parts.add("сеть %.1f Мбит/с".format(it.bitrateEstimate / 1_000_000f)) }
        if (s.afr) parts.add("экран ${windowManager.defaultDisplay.mode.refreshRate.roundToInt()} Гц")
        tech.text = parts.joinToString("  ·  ")
    }

    /** the moment of broadcast that is on screen right now */
    private fun moment(): Long {
        val now = System.currentTimeMillis() / 1000
        if (from == 0L) return now
        val running = if (since > 0) SystemClock.elapsedRealtime() - since else 0
        return minOf(now, from + (played + running) / 1000)
    }

    private fun clock(t: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t * 1000))

    private fun progress() {
        val c = Playback.list[index]
        val at = moment()
        val show = Epg.now(this, c, at)
        shown = show
        val star = if (c.url in s.favorites) "  ★" else ""
        title.text = "${index + 1}.  ${c.name}$star" + (show?.let { "  ·  ${it.title}" } ?: "")
        val after = show?.let { Epg.now(this, c, it.stop) }
        next.text = after?.let { "Далее ${clock(it.start)}  ${it.title}" } ?: ""
        next.visibility = if (after == null) View.GONE else View.VISIBLE
        seek.visibility = if (show == null) View.GONE else View.VISIBLE
        times.visibility = if (show == null && from == 0L) View.GONE else View.VISIBLE
        liveButton.visibility = if (from == 0L) View.GONE else View.VISIBLE
        if (seeking) return
        val mode = if (from == 0L) "эфир" else "архив, сейчас на ${clock(at)}"
        if (show != null) {
            seek.max = (show.stop - show.start).toInt()
            seek.keyProgressIncrement = s.step
            seek.progress = (at - show.start).toInt()
            times.text = "${clock(show.start)} – ${clock(show.stop)}  ·  $mode" + if (c.days > 0) "  ·  архив ${c.days} дн." else ""
        } else times.text = mode
    }

    private fun live() {
        from = 0
        play(false)
    }

    private fun seekTo(t: Long) {
        val c = Playback.list[index]
        val now = System.currentTimeMillis() / 1000
        when {
            t > now - 25 -> live()
            c.days <= 0 -> { Toast.makeText(this, "У этого канала нет архива", Toast.LENGTH_SHORT).show(); progress() }
            t < now - c.days * 86400L -> { Toast.makeText(this, "Так далеко архив не хранится", Toast.LENGTH_SHORT).show(); progress() }
            else -> { from = t; triedHls = false; play(false) }
        }
    }

    private fun guide() {
        val c = Playback.list[index]
        val now = System.currentTimeMillis() / 1000
        val shows = Epg.list(this, c, now - maxOf(c.days, 0) * 86400L - 3600)
        if (shows.isEmpty()) {
            Toast.makeText(this, if (Epg.loading) "Программа ещё загружается" else "Для этого канала программы нет", Toast.LENGTH_LONG).show()
            return
        }
        val dialog = Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box((0xF2 shl 24) or s.colors.panel)
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        box.addView(TextView(this).apply { text = c.name; textSize = (s.font + 3).toFloat(); setTextColor(-1); setPadding(dp(4), 0, 0, dp(10)) })
        val list = ListView(this).apply {
            divider = ColorDrawable(0)
            dividerHeight = dp(4)
            isVerticalScrollBarEnabled = false
            selector = box(0x22FFFFFF).apply { setStroke(dp(2), s.colors.accent) }
            setDrawSelectorOnTop(true)
        }
        val day = SimpleDateFormat("EEEE, d MMMM", Locale("ru"))
        list.adapter = object : BaseAdapter() {
            override fun getCount() = shows.size
            override fun getItem(i: Int) = shows[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val show = shows[i]
                val current = now >= show.start && now < show.stop
                val past = show.stop <= now
                val column = LinearLayout(this@PlayerActivity).apply { orientation = LinearLayout.VERTICAL }
                fun line(t: String, size: Int, color: Int) = TextView(this@PlayerActivity).apply {
                    text = t; textSize = size.toFloat(); setTextColor(color)
                }
                val date = day.format(Date(show.start * 1000))
                if (i == 0 || day.format(Date(shows[i - 1].start * 1000)) != date)
                    column.addView(line(date.replaceFirstChar { it.uppercase() }, s.font - 3, s.colors.accent).apply { setPadding(dp(4), dp(10), 0, dp(6)) })
                val row = LinearLayout(this@PlayerActivity).apply {
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    background = box(if (current) 0x38FFFFFF else 0x12FFFFFF)
                }
                row.addView(line(clock(show.start), s.font - 2, s.colors.accent), LinearLayout.LayoutParams(dp((s.font - 2) * 4), -2))
                val texts = LinearLayout(this@PlayerActivity).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(line(show.title, s.font - 1, if (past) 0xFFA9B7D0.toInt() else -1))
                if (current && show.desc.isNotEmpty()) texts.addView(line(show.desc, s.font - 5, 0xFFC8D4EA.toInt()).apply { maxLines = 3 })
                row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                if (current) row.addView(line("▶", s.font - 2, s.colors.accent))
                else if (past && c.days > 0) row.addView(line("⟲", s.font + 1, s.colors.accent))
                column.addView(row)
                return column
            }
        }
        list.setOnItemClickListener { _, _, i, _ ->
            val show = shows[i]
            when {
                show.start > now -> Toast.makeText(this, show.desc.ifEmpty { "Ещё не началась" }, Toast.LENGTH_LONG).show()
                show.stop > now -> { dialog.dismiss(); live() }
                else -> { dialog.dismiss(); seekTo(show.start) }
            }
        }
        box.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.show()
        val screen = resources.displayMetrics
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            val wide = screen.widthPixels > screen.heightPixels
            setLayout(if (wide) screen.widthPixels * 55 / 100 else -1, -1)
            setGravity(Gravity.END)
            setDimAmount(0.25f)
        }
        list.setSelection(shows.indexOfFirst { it.stop > now }.coerceAtLeast(0))
        list.requestFocus()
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
        if (small) return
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
        panel.postDelayed(hide, 8000)
    }

    private var swallowBack = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK && swallowBack) {
            if (e.action == KeyEvent.ACTION_UP) swallowBack = false
            return true
        }
        if (drawer != null) {
            if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_DOWN) swallowBack = true
            return drawerKey(e)
        }
        val down = e.action == KeyEvent.ACTION_DOWN
        val visible = portrait || panel.visibility == View.VISIBLE
        val open = portrait || (visible && inPanel)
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
            KeyEvent.KEYCODE_CHANNEL_UP -> { if (down) go(index + 1); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (down) go(index - 1); return true }
            // with the panel open, up and down move between the seek bar and the buttons
            KeyEvent.KEYCODE_DPAD_UP -> if (!open) { if (down) go(index + 1); return true } else keep()
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!open) { if (down) go(index - 1); return true } else keep()
            KeyEvent.KEYCODE_BACK -> if (visible && !portrait) { if (!down) hide.run(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT ->
                if (!open) {
                    if (down) {
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT) showChannels(watchedGroup())
                        else enterPanel()
                    }
                    return true
                } else keep()
        }
        return super.dispatchKeyEvent(e)
    }
}
