package ee.iptv.player

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import coil.dispose
import coil.load
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BADGES = intArrayOf(0xFF2F6FE0.toInt(), 0xFFB8542A.toInt(), 0xFF21896A.toInt(), 0xFFA8243C.toInt(), 0xFF6D4A92.toInt(), 0xFF2E7D32.toInt())

fun clockText(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t * 1000))

/** category name as shown on screen: without the leading number and the foreign double */
fun pretty(group: String): String {
    var t = group.replace(Regex("^\\s*\\d+\\s*[.)]\\s*"), "")
    val parts = t.split('/', '|').map { it.trim() }.filter { it.isNotEmpty() }
    val cyrillic = parts.filter { p -> p.any { it in 'А'..'я' } }
    if (parts.size == 2 && cyrillic.size == 1) t = cyrillic[0]
    return t.ifEmpty { group }
}

class ChannelRow(context: Context, private val s: Settings) : LinearLayout(context) {
    private fun text(size: Int, color: Int) = TextView(context).apply {
        textSize = size.toFloat(); setTextColor(color); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val initials = TextView(context).apply { gravity = Gravity.CENTER; setTextColor(-1); textSize = 14f; typeface = Typeface.DEFAULT_BOLD }
    private val logo = ImageView(context)
    private val name = text(s.font - 1, -1).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val until = text(s.font - 7, 0xFF8494B0.toInt())
    private val sub = text(s.font - 5, 0xFFA9B7D0.toInt())
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(s.colors.accent)
        progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
    }
    private val star = text(16, s.colors.accent)
    /** shown on channels that can be played back: the arrow and how many days are kept */
    private val archive = text(s.font - 7, s.colors.accent).apply {
        setPadding(context.dp(5), 0, context.dp(5), 0)
        background = context.box(0x22FFFFFF)
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(10), context.dp(7), context.dp(12), context.dp(7))
        val badge = FrameLayout(context)
        badge.addView(initials, FrameLayout.LayoutParams(-1, -1))
        badge.addView(logo, FrameLayout.LayoutParams(-1, -1))
        addView(badge, LayoutParams(context.dp(52), context.dp(40)).apply { marginEnd = context.dp(12) })
        val texts = LinearLayout(context).apply { orientation = VERTICAL }
        val head = LinearLayout(context)
        head.addView(name, LayoutParams(0, -2, 1f))
        head.addView(archive, LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
        head.addView(star, LayoutParams(-2, -2).apply { marginStart = context.dp(6) })
        head.addView(until, LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
        texts.addView(head)
        texts.addView(sub)
        texts.addView(bar, LayoutParams(-1, context.dp(3)).apply { topMargin = context.dp(3) })
        addView(texts, LayoutParams(0, -2, 1f))
    }

    fun bind(i: Int, c: Channel, favorite: Boolean, playing: Boolean = false) {
        background = context.box(if (playing) s.colors.accent and 0x00FFFFFF or 0x40000000 else 0x14FFFFFF)
        name.text = c.name
        val show = Epg.now(context, c)
        sub.text = "${i + 1}  ·  ${show?.title ?: pretty(c.group)}"
        until.text = show?.let { "до " + clockText(it.stop) } ?: ""
        bar.visibility = if (show == null) View.INVISIBLE else View.VISIBLE
        if (show != null) bar.progress = ((System.currentTimeMillis() / 1000 - show.start) * 100 / (show.stop - show.start).coerceAtLeast(1)).toInt()
        star.text = if (favorite) "★" else ""
        archive.visibility = if (c.days > 0) View.VISIBLE else View.GONE
        archive.text = "↺ ${c.days} дн"
        initials.text = c.name.filter { it.isLetterOrDigit() }.take(2).uppercase()
        initials.background = context.box(BADGES[(c.name.hashCode() and 0x7fffffff) % BADGES.size])
        logo.dispose()
        logo.setImageDrawable(null)
        if (c.logo.isNotEmpty()) logo.load(c.logo) {
            crossfade(true)
            listener(onSuccess = { _, _ -> initials.background = null; initials.text = "" })
        }
    }
}
