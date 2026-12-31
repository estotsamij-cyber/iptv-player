package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** TV guide: channels down the side, time across, filled from the XMLTV guide */
class GuideActivity : Activity() {
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (voiceKey(e) { voiceSearch(it) }) return true
        return super.dispatchKeyEvent(e)
    }

    private lateinit var grid: Grid
    private lateinit var s: Settings
    private lateinit var info: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Playback.list.isEmpty()) { finish(); return }
        s = Settings(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = background(s) }
        info = TextView(this).apply {
            textSize = (s.font - 4).toFloat(); setTextColor(0xFFC8D4EA.toInt()); maxLines = 3
            ellipsize = TextUtils.TruncateAt.END; setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        grid = Grid(this)
        root.addView(info)
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        grid.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        if (!::grid.isInitialized) return
        Epg.onChange = { if (!Epg.loading) grid.reload() else info.text = Epg.status }
        Epg.update(this, false)
        grid.reload()
    }

    override fun onPause() {
        super.onPause()
        Epg.onChange = null
    }

    private fun play(index: Int, from: Long) {
        val c = Playback.list[index]
        s.last = c.url
        if (s.external.isEmpty()) {
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", index).putExtra("from", from))
            return
        }
        val now = System.currentTimeMillis() / 1000
        val url = if (from == 0L) c.url else M3u.archiveUrl(c, from, now,
            ((Epg.now(this, c, from)?.stop ?: (from + 3600)) - from).coerceAtLeast(60))
        runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").setPackage(s.external)) }
            .onFailure { Toast.makeText(this, "Плеер не открылся, выбери другой в настройках", Toast.LENGTH_LONG).show() }
    }

    private fun choose(index: Int, show: Show?) {
        val c = Playback.list[index]
        val now = System.currentTimeMillis() / 1000
        when {
            show == null || (show.start <= now && show.stop > now) -> play(index, 0)
            show.stop <= now && c.days > 0 && show.start >= now - c.days * 86400L -> play(index, show.start)
            else -> AlertDialog.Builder(this).setTitle(show.title)
                .setMessage("${clockText(show.start)} – ${clockText(show.stop)}\n\n" +
                    show.desc.ifEmpty { if (show.start > now) "Ещё не началась" else "В архиве этой передачи нет" })
                .setPositiveButton("Смотреть эфир") { _, _ -> play(index, 0) }
                .setNegativeButton("Закрыть", null).show()
        }
    }

    private inner class Grid(context: Context) : View(context) {
        private val wide get() = width > height
        private val column get() = dp(if (wide) 150 else 92).toFloat()
        private val header = dp(34).toFloat()
        private val rowHeight = dp(58).toFloat()
        private val minute get() = dp(if (wide) 5 else 4).toFloat()
        private val now get() = System.currentTimeMillis() / 1000
        private val days = (Playback.list.maxOfOrNull { it.days } ?: 0).coerceIn(0, 7)
        private val begin = ((now - maxOf(days * 86400L, 3600L)) / 1800) * 1800
        private val end = now + 2 * 86400L
        private val shows = HashMap<Int, List<Show>>()
        private var scrollLeft = -1f
        private var scrollTop = 0f
        private var row = 0
        private var cursor = now
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val scroller = OverScroller(context)

        init { isFocusable = true; isFocusableInTouchMode = true }

        private fun x(t: Long) = column + (t - begin) / 60f * minute - scrollLeft
        private fun of(i: Int) = shows.getOrPut(i) { Epg.list(context, Playback.list[i], begin).filter { it.start < end } }
        private fun selected() = of(row).firstOrNull { cursor >= it.start && cursor < it.stop }
        private fun maxLeft() = ((end - begin) / 60f * minute - (width - column)).coerceAtLeast(0f)
        private fun maxTop() = (Playback.list.size * rowHeight - (height - header)).coerceAtLeast(0f)

        fun reload() { shows.clear(); describe(); invalidate() }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (w == 0) return
            // opens with half an hour of the past on screen, on the channel watched last
            scrollLeft = ((now - 1800 - begin) / 60f * minute).coerceIn(0f, maxLeft())
            row = Playback.list.indexOfFirst { it.url == s.last }.coerceAtLeast(0)
            scrollTop = (row * rowHeight - rowHeight).coerceIn(0f, maxTop())
            describe()
        }

        private fun describe() {
            val c = Playback.list[row]
            val show = selected()
            val day = SimpleDateFormat("EE, d MMMM", Locale("ru"))
            info.text = if (show == null) "${c.name}\n" + (if (Epg.loading) "Программа загружается…" else "Нет программы")
                else "${show.title}\n${c.name}  ·  ${day.format(Date(show.start * 1000))}  ·  ${clockText(show.start)} – ${clockText(show.stop)}\n${show.desc}"
        }

        private fun label(canvas: Canvas, text: String, left: Float, baseline: Float, room: Float, size: Int, color: Int, bold: Boolean = false) {
            if (room <= dp(8)) return
            ink.textSize = size * resources.displayMetrics.scaledDensity
            ink.color = color
            ink.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val cut = TextUtils.ellipsize(text, ink, room, TextUtils.TruncateAt.END)
            canvas.drawText(cut, 0, cut.length, left, baseline, ink)
        }

        private fun cell(canvas: Canvas, r: RectF, color: Int) {
            fill.color = color
            canvas.drawRoundRect(r, dp(8).toFloat(), dp(8).toFloat(), fill)
        }

        override fun onDraw(canvas: Canvas) {
            if (scrollLeft < 0) return
            val t = now
            val gap = dp(2).toFloat()
            val first = (scrollTop / rowHeight).toInt()
            val last = minOf(Playback.list.size - 1, ((scrollTop + height - header) / rowHeight).toInt())
            canvas.save()
            canvas.clipRect(0f, header, width.toFloat(), height.toFloat())
            for (i in first..last) {
                val top = header + i * rowHeight - scrollTop
                canvas.save()
                canvas.clipRect(column, header, width.toFloat(), height.toFloat())
                val list = of(i)
                if (list.isEmpty()) {
                    cell(canvas, RectF(column + gap, top + gap, width - gap, top + rowHeight - gap), 0x0CFFFFFF)
                    label(canvas, "Нет программы", column + dp(10), top + dp(34), width - column - dp(20), 13, 0xFF6C7A96.toInt())
                }
                for (show in list) {
                    val a = x(show.start)
                    val b = x(show.stop)
                    if (b < column || a > width) continue
                    val current = t >= show.start && t < show.stop
                    val focus = i == row && cursor >= show.start && cursor < show.stop
                    cell(canvas, RectF(a + gap, top + gap, b - gap, top + rowHeight - gap),
                        if (focus) s.colors.accent else if (current) 0x3AFFFFFF else 0x17FFFFFF)
                    val left = maxOf(a, column) + dp(8)
                    val main = if (focus) 0xFF08101C.toInt() else if (show.stop <= t) 0xFF8494B0.toInt() else -1
                    label(canvas, show.title, left, top + dp(26), b - left - dp(6), 14, main, current)
                    label(canvas, clockText(show.start), left, top + dp(45), b - left - dp(6), 11,
                        if (focus) 0xFF08101C.toInt() else 0xFF8494B0.toInt())
                }
                canvas.restore()
                val c = Playback.list[i]
                cell(canvas, RectF(gap, top + gap, column - gap, top + rowHeight - gap), if (i == row) 0x2EFFFFFF else 0x14FFFFFF)
                label(canvas, c.name, dp(8).toFloat(), top + dp(34), column - dp(14), 13, -1, true)
            }
            canvas.restore()
            val day = SimpleDateFormat("d.MM", Locale.getDefault())
            canvas.save()
            canvas.clipRect(column, 0f, width.toFloat(), height.toFloat())
            var mark = begin + ((scrollLeft / minute * 60).toLong() / 1800) * 1800
            while (x(mark) < width) {
                label(canvas, clockText(mark), x(mark) + dp(4), dp(22).toFloat(), dp(80).toFloat(), 13, 0xFFC8D4EA.toInt())
                mark += 1800
            }
            fill.color = s.colors.accent
            canvas.drawRect(x(t) - gap / 2, header - dp(6), x(t) + gap / 2, height.toFloat(), fill)
            canvas.restore()
            val shownAt = begin + (scrollLeft / minute * 60).toLong()
            label(canvas, day.format(Date(shownAt * 1000)), dp(8).toFloat(), dp(22).toFloat(), column - dp(10), 13, s.colors.accent, true)
        }

        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                scrollLeft = (scrollLeft + dx).coerceIn(0f, maxLeft())
                scrollTop = (scrollTop + dy).coerceIn(0f, maxTop())
                invalidate()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                scroller.fling(scrollLeft.toInt(), scrollTop.toInt(), -vx.toInt(), -vy.toInt(), 0, maxLeft().toInt(), 0, maxTop().toInt())
                postInvalidateOnAnimation()
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (e.y < header) return true
                val i = ((e.y - header + scrollTop) / rowHeight).toInt()
                if (i !in Playback.list.indices) return true
                row = i
                if (e.x < column) { cursor = now; invalidate(); describe(); play(i, 0); return true }
                cursor = begin + ((e.x - column + scrollLeft) / minute * 60).toLong()
                describe()
                invalidate()
                choose(i, selected())
                return true
            }
        })

        override fun onTouchEvent(e: MotionEvent) = gestures.onTouchEvent(e)

        override fun computeScroll() {
            if (scroller.computeScrollOffset()) {
                scrollLeft = scroller.currX.toFloat()
                scrollTop = scroller.currY.toFloat()
                postInvalidateOnAnimation()
            }
        }

        override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> row = (row - 1).coerceAtLeast(0)
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> row = (row + 1).coerceAtMost(Playback.list.size - 1)
                KeyEvent.KEYCODE_DPAD_LEFT -> cursor = ((selected()?.start ?: (cursor - 1800)) - 1).coerceAtLeast(begin)
                KeyEvent.KEYCODE_DPAD_RIGHT -> cursor = (selected()?.stop ?: (cursor + 1800)).coerceAtMost(end - 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { choose(row, selected()); return true }
                else -> return super.onKeyDown(code, e)
            }
            val top = row * rowHeight
            scrollTop = scrollTop.coerceIn((top + rowHeight - (height - header)).coerceAtLeast(0f), top.coerceAtLeast(0f)).coerceIn(0f, maxTop())
            val at = (cursor - begin) / 60f * minute
            if (at < scrollLeft || at > scrollLeft + (width - column) * 0.8f) scrollLeft = (at - dp(40)).coerceIn(0f, maxLeft())
            describe()
            invalidate()
            return true
        }
    }
}
