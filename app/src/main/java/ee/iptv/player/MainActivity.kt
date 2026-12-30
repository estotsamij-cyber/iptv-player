package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import coil.dispose
import coil.load

class MainActivity : Activity() {
    private lateinit var s: Settings
    private var all = listOf<Channel>()
    private var shown = listOf<Channel>()
    private var group = ALL
    private var query = ""
    private var askedOnce = false
    private lateinit var channels: ListView
    private lateinit var groupBox: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        s = Settings(this)
        askedOnce = state != null
    }

    override fun onResume() {
        super.onResume()
        all = Playlist.channels(this)
        build()
        if (all.isEmpty() && !askedOnce) { askedOnce = true; openSettings() }
        Epg.onChange = { if (!Epg.loading) (channels.adapter as? BaseAdapter)?.notifyDataSetChanged() }
        if (all.isNotEmpty()) Epg.update(this, false)
    }

    override fun onPause() {
        super.onPause()
        Epg.onChange = null
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun build() {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = background(s); setPadding(dp(12), dp(12), dp(12), 0); clipChildren = false }

        val top = LinearLayout(this)
        top.addView(button("🔍  " + query.ifEmpty { "Поиск канала" }, s) { search() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        top.addView(button("⚙", s) { openSettings() })
        if (s.clock) top.addView(TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = (s.font + 4).toFloat(); setTextColor(-1); setPadding(dp(12), dp(6), dp(4), 0)
        })
        root.addView(top)

        groupBox = LinearLayout(this).apply { orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        channels = ListView(this).apply {
            divider = ColorDrawable(0)
            dividerHeight = dp(8)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(16))
            selector = ColorDrawable(0)
            itemsCanFocus = false
        }
        channels.selector = box(s.colors.accent and 0x00FFFFFF or 0x33000000).apply { setStroke(dp(2), s.colors.accent) }
        channels.setDrawSelectorOnTop(true)
        channels.setOnItemClickListener { _, _, i, _ -> open(i) }
        channels.setOnItemLongClickListener { _, _, i, _ ->
            s.toggleFavorite(shown[i].url)
            val at = channels.firstVisiblePosition
            refresh()
            channels.setSelection(at)
            true
        }

        val body = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        if (wide) {
            body.addView(ScrollView(this).apply { addView(groupBox) }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(10) })
            body.addView(channels, LinearLayout.LayoutParams(0, -1, 2.6f))
        } else {
            body.addView(HorizontalScrollView(this).apply { addView(groupBox) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            body.addView(channels, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        val names = names()
        group = s.group.takeIf { it in names } ?: ALL
        refresh()
        val last = shown.indexOfFirst { it.url == s.last }
        if (last >= 0) channels.setSelection(last)
        channels.requestFocus()
    }

    private fun names() = listOf(FAV, ALL) + all.map { it.group }.distinct()

    private fun refresh() {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val focusedGroup = groupBox.focusedChild?.let { groupBox.indexOfChild(it) } ?: -1
        groupBox.removeAllViews()
        for (name in names()) {
            val b = button(name, s, name == group) { group = name; s.group = name; query = ""; refresh() }
            groupBox.addView(b, LinearLayout.LayoutParams(if (wide) -1 else -2, -2).apply {
                if (wide) bottomMargin = dp(4) else marginEnd = dp(6)
            })
        }
        if (focusedGroup >= 0) groupBox.getChildAt(focusedGroup)?.requestFocus()

        val fav = s.favorites
        var list = when {
            query.isNotEmpty() -> all.filter { it.name.contains(query, ignoreCase = true) }
            group == FAV -> all.filter { it.url in fav }
            group == ALL -> all
            else -> all.filter { it.group == group }
        }
        if (s.sort == 1) list = list.sortedBy { it.name.lowercase() }
        if (s.sort == 2) list = list.sortedByDescending { s.p.getInt("views:" + it.url, 0) }
        shown = list
        channels.alpha = 0f
        channels.translationY = dp(16).toFloat()
        channels.animate().alpha(1f).translationY(0f).setDuration(220).start()
        channels.adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val row = old as? Row ?: Row(this@MainActivity)
                row.bind(i, shown[i], shown[i].url in fav)
                return row
            }
        }
    }

    private inner class Row(context: Context) : LinearLayout(context) {
        private val initials = TextView(context).apply { gravity = Gravity.CENTER; setTextColor(-1); textSize = 16f; typeface = Typeface.DEFAULT_BOLD }
        private val logo = ImageView(context).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        private val name = TextView(context).apply { setTextColor(-1); maxLines = 2 }
        private val sub = TextView(context).apply { setTextColor(0xFFA9B7D0.toInt()); maxLines = 1 }
        private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = ColorStateList.valueOf(s.colors.accent)
        }
        private val star = TextView(context).apply { setTextColor(s.colors.accent); textSize = 20f }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(14), dp(10))
            background = box(0x1CFFFFFF)
            val badge = FrameLayout(context)
            badge.addView(initials, FrameLayout.LayoutParams(-1, -1))
            badge.addView(logo, FrameLayout.LayoutParams(-1, -1))
            addView(badge, LayoutParams(dp(64), dp(46)).apply { marginEnd = dp(12) })
            val texts = LinearLayout(context).apply { orientation = VERTICAL }
            texts.addView(name)
            texts.addView(sub)
            texts.addView(bar, LayoutParams(-1, dp(6)).apply { topMargin = dp(2) })
            addView(texts, LayoutParams(0, -2, 1f))
            addView(star)
        }

        fun bind(i: Int, c: Channel, favorite: Boolean) {
            name.text = c.name
            name.textSize = s.font.toFloat()
            val show = Epg.now(context, c)
            sub.text = "${i + 1}  ·  ${show?.title ?: c.group}"
            bar.visibility = if (show == null) View.GONE else View.VISIBLE
            if (show != null) bar.progress = ((System.currentTimeMillis() / 1000 - show.start) * 100 / (show.stop - show.start).coerceAtLeast(1)).toInt()
            sub.textSize = (s.font - 5).toFloat()
            star.text = if (favorite) "★" else ""
            initials.text = c.name.filter { it.isLetterOrDigit() }.take(2).uppercase()
            initials.background = box(BADGES[(c.name.hashCode() and 0x7fffffff) % BADGES.size])
            initials.visibility = View.VISIBLE
            logo.dispose()
            logo.setImageDrawable(null)
            if (c.logo.isNotEmpty()) logo.load(c.logo) {
                crossfade(true)
                listener(onSuccess = { _, _ -> initials.background = box(0x26FFFFFF); initials.text = "" })
            }
        }
    }

    private fun search() {
        val input = EditText(this).apply { setText(query); setSingleLine() }
        AlertDialog.Builder(this).setTitle("Поиск канала").setView(input)
            .setPositiveButton("Найти") { _, _ -> query = input.text.toString().trim(); build() }
            .setNegativeButton("Сбросить") { _, _ -> query = ""; build() }
            .show()
    }

    private fun open(i: Int) {
        val c = shown[i]
        s.last = c.url
        if (s.external.isEmpty()) {
            Playback.list = shown
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", i))
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            return
        }
        s.p.edit().putInt("views:" + c.url, s.p.getInt("views:" + c.url, 0) + 1).apply()
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(c.url), "video/*").setPackage(s.external)
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Плеер не открылся, выбери другой в настройках", Toast.LENGTH_LONG).show() }
    }

    private companion object { const val ALL = "Все каналы"; const val FAV = "★ Избранное"
        val BADGES = intArrayOf(0xFF2F6FE0.toInt(), 0xFFB8542A.toInt(), 0xFF21896A.toInt(), 0xFFA8243C.toInt(), 0xFF6D4A92.toInt(), 0xFF2E7D32.toInt())
    }
}
