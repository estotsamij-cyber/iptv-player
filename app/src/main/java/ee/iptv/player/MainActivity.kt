package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.text.TextUtils
import android.view.Window
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private lateinit var s: Settings
    private var all = listOf<Channel>()
    private var shown = listOf<Channel>()
    private var group = ALL
    private var query = ""
    private var askedOnce = false
    private lateinit var channels: ListView
    private lateinit var groupBox: LinearLayout
    private lateinit var groupButton: TextView
    private lateinit var navBox: LinearLayout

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

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun icon(res: Int, label: String, click: () -> Unit) = ImageButton(this).apply {
            setImageResource(res)
            contentDescription = label
            background = focusable(0x14FFFFFF, s.colors.accent)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            setOnClickListener { click() }
            lively()
        }
        groupButton = button("", s) { pickGroup() }.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = (s.font + 1).toFloat() }
        if (wide) top.addView(TextView(this).apply { text = query.ifEmpty { "IPTV" }; textSize = (s.font + 2).toFloat(); setTextColor(-1) }, LinearLayout.LayoutParams(0, -2, 1f))
        else top.addView(groupButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        top.addView(icon(R.drawable.ic_search, "Поиск") { search() }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(8) })
        if (wide) top.addView(icon(R.drawable.ic_guide, "Телегид") { guide() }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(8) })
        top.addView(icon(R.drawable.ic_settings, "Настройки") { openSettings() }, LinearLayout.LayoutParams(dp(46), dp(46)))
        // a phone held upright already has a clock right above
        if (s.clock && wide) top.addView(TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = (s.font + 4).toFloat(); setTextColor(-1); setPadding(dp(12), 0, dp(4), 0)
        })
        root.addView(top)

        groupBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        channels = ListView(this).apply {
            divider = ColorDrawable(0)
            dividerHeight = dp(5)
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

        val body = LinearLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        if (wide) {
            body.addView(ScrollView(this).apply { addView(groupBox) }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(10) })
            body.addView(channels, LinearLayout.LayoutParams(0, -1, 2.6f))
        } else body.addView(channels, LinearLayout.LayoutParams(-1, -1))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        navBox = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(6)) }
        if (!wide) root.addView(navBox)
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
        if (wide) for (name in names()) {
            val b = button(pretty(name), s, name == group) { select(name) }
            groupBox.addView(b, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        if (focusedGroup >= 0) groupBox.getChildAt(focusedGroup)?.requestFocus()
        groupButton.text = (if (query.isNotEmpty()) "Поиск: $query" else pretty(group)) + "  ▾"
        buildNav()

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
                val row = old as? ChannelRow ?: ChannelRow(this@MainActivity, s)
                row.bind(i, shown[i], shown[i].url in fav)
                return row
            }
        }
    }

    private fun select(name: String) { group = name; s.group = name; query = ""; refresh() }

    private fun buildNav() {
        navBox.removeAllViews()
        fun item(res: Int, label: String, active: Boolean, click: () -> Unit) {
            val color = if (active) s.colors.accent else 0xFF8494B0.toInt()
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(4))
                background = focusable(0, 0x33FFFFFF)
                isClickable = true
                isFocusable = true
                setOnClickListener { click() }
            }
            column.addView(ImageView(this).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(color) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            column.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(color); gravity = Gravity.CENTER })
            navBox.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        }
        item(R.drawable.ic_tv, "Каналы", group != FAV) { if (group == FAV) select(ALL) else channels.smoothScrollToPosition(0) }
        item(R.drawable.ic_star, "Избранное", group == FAV) { select(FAV) }
        item(R.drawable.ic_guide, "Телегид", false) { guide() }
    }

    /** the list of categories slides up from the bottom */
    private fun pickGroup() {
        val names = names()
        val fav = s.favorites
        val counts = all.groupingBy { it.group }.eachCount()
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(0xFF000000.toInt() or lighten(s.colors.bg, 0.06f))
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        sheet.addView(TextView(this).apply { text = "Категории"; textSize = (s.font + 2).toFloat(); setTextColor(-1); setPadding(dp(6), 0, 0, dp(10)) })
        val list = ListView(this).apply { divider = ColorDrawable(0); dividerHeight = dp(4); isVerticalScrollBarEnabled = false }
        list.adapter = object : BaseAdapter() {
            override fun getCount() = names.size
            override fun getItem(i: Int) = names[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val name = names[i]
                val count = when (name) { ALL -> all.size; FAV -> all.count { it.url in fav }; else -> counts[name] ?: 0 }
                return LinearLayout(this@MainActivity).apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = box(if (name == group) s.colors.accent and 0x00FFFFFF or 0x40000000 else 0x10FFFFFF)
                    addView(TextView(context).apply { text = pretty(name); textSize = s.font.toFloat(); setTextColor(-1) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(context).apply { text = "$count"; textSize = (s.font - 4).toFloat(); setTextColor(0xFF8494B0.toInt()) })
                }
            }
        }
        list.setOnItemClickListener { _, _, i, _ -> dialog.dismiss(); select(names[i]) }
        sheet.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(sheet)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(-1, resources.displayMetrics.heightPixels * 70 / 100)
            setGravity(Gravity.BOTTOM)
        }
        list.setSelection(names.indexOf(group).coerceAtLeast(0))
    }

    private fun guide() {
        if (shown.isEmpty()) return
        Playback.list = shown
        startActivity(Intent(this, GuideActivity::class.java))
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

    private companion object { const val ALL = "Все каналы"; const val FAV = "★ Избранное" }
}
