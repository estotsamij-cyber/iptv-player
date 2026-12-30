package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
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
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun build() {
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(s.colors.bg); setPadding(dp(8), dp(8), dp(8), 0) }

        val top = LinearLayout(this)
        top.addView(button("Поиск" + (if (query.isEmpty()) "" else ": $query"), s) { search() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        top.addView(button("Настройки", s) { openSettings() })
        if (s.clock) top.addView(TextClock(this).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = (s.font + 4).toFloat(); setTextColor(-1); setPadding(dp(12), dp(6), dp(4), 0)
        })
        root.addView(top)

        groupBox = LinearLayout(this).apply { orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        channels = ListView(this).apply {
            divider = ColorDrawable(0)
            dividerHeight = dp(6)
            selector = ColorDrawable(0)
            itemsCanFocus = false
        }
        channels.selector = box(s.colors.accent and 0x00FFFFFF or 0x66000000)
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
        channels.adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val row = old as? TextView ?: TextView(this@MainActivity).apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
                row.textSize = s.font.toFloat()
                row.setTextColor(-1)
                row.background = box(0x1EFFFFFF)
                row.text = "${i + 1}.  ${shown[i].name}" + if (shown[i].url in fav) "  ★" else ""
                return row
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
            return
        }
        s.p.edit().putInt("views:" + c.url, s.p.getInt("views:" + c.url, 0) + 1).apply()
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(c.url), "video/*").setPackage(s.external)
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, "Плеер не открылся, выбери другой в настройках", Toast.LENGTH_LONG).show() }
    }

    private companion object { const val ALL = "Все каналы"; const val FAV = "★ Избранное" }
}
