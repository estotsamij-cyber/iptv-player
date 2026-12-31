package ee.iptv.player

import android.view.KeyEvent
import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import coil.dispose
import coil.load
import org.json.JSONObject
import kotlin.concurrent.thread

/** the media library: categories, posters, the card of a film or series and what was left unfinished */
class MediaActivity : Activity() {
    private sealed class Screen { var position = 0 }
    private class Cats : Screen()
    private class Grid(val title: String, val request: JSONObject) : Screen() {
        val items = ArrayList<JSONObject>()
        var next: JSONObject? = null
        var loaded = false
        var done = false
        var busy = false
    }
    private class Card(val item: JSONObject, val details: JSONObject) : Screen()
    private class Saved : Screen()

    private lateinit var s: Settings
    private lateinit var heading: TextView
    private lateinit var search: EditText
    private lateinit var content: FrameLayout
    private val stack = ArrayList<Screen>()
    private var home: JSONObject? = null
    private var asked = 0
    private var gridAdapter: BaseAdapter? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        s = Settings(this)
        stack.add(Cats())
        pending = intent.getStringExtra("query")
        build()
    }

    /** words spoken before the library itself was loaded wait here */
    private var pending: String? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pending = intent.getStringExtra("query")
    }

    private fun spoken(text: String) { pending = text; render() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (voiceKey(e) { spoken(it) }) return true
        return super.dispatchKeyEvent(e)
    }


    private fun build() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = background(s); setPadding(dp(12), dp(12), dp(12), 0) }
        heading = TextView(this).apply { textSize = (s.font + 3).toFloat(); setTextColor(-1); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(6), 0, dp(12), 0) }
        val typed = if (::search.isInitialized) search.text.toString() else ""
        search = EditText(this).apply {
            setText(typed)
            hint = "Поиск фильма или сериала"
            textSize = (s.font - 1).toFloat()
            setTextColor(-1)
            setHintTextColor(0xFF8494B0.toInt())
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = box(0x1CFFFFFF)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnEditorActionListener { _, _, _ -> find(text.toString().trim()); true }
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (wide) {
            top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(search, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(top)
        } else {
            root.addView(heading)
            root.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        // the link may have just been added, and positions change after watching
        render()
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        build()
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        asked++
        if (stack.size > 1) { stack.removeAt(stack.size - 1); render() } else super.onBackPressed()
    }

    private fun push(screen: Screen) { stack.add(screen); render() }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** asks the portal off the main thread; an answer that comes after the screen was left is dropped */
    private fun ask(request: JSONObject, failed: () -> Unit = { toast("Портал не ответил") }, done: (JSONObject) -> Unit) {
        val number = ++asked
        val link = s.portal
        thread {
            val result = runCatching { Portal.call(link, request) }
            runOnUiThread {
                if (number != asked || isDestroyed) return@runOnUiThread
                result.fold(done) { failed() }
            }
        }
    }

    private fun message(text: String, button: String = "", click: () -> Unit = {}) {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(30), dp(20), 0) }
        column.addView(TextView(this).apply { this.text = text; textSize = s.font.toFloat(); setTextColor(0xFFC8D4EA.toInt()); gravity = Gravity.CENTER })
        if (button.isNotEmpty()) {
            val b = button(button, s) { click() }
            column.addView(b, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
            b.post { b.requestFocus() }
        }
        content.removeAllViews()
        content.addView(column)
    }

    private fun render() {
        val words = pending
        if (words != null && home != null) {
            pending = null
            search.setText(words)
            find(words)
            if (stack.last() is Grid) return
        }
        val screen = stack.last()
        search.visibility = if (screen is Cats || screen is Grid) View.VISIBLE else View.GONE
        if (Portal.parse(s.portal) == null) {
            heading.text = "Медиатека"
            message("Нет ссылки медиатеки. Добавь её в настройках: вкладка «Плейлист», строка «Ссылка медиатеки»", "Открыть настройки") {
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            return
        }
        when (screen) {
            is Cats -> drawCats(screen)
            is Grid -> drawGrid(screen)
            is Card -> drawCard(screen)
            is Saved -> drawSaved(screen)
        }
    }

    private fun list(): ListView = ListView(this).apply {
        divider = ColorDrawable(0)
        dividerHeight = dp(5)
        isVerticalScrollBarEnabled = false
        selector = box(s.colors.accent and 0x00FFFFFF or 0x33000000).apply { setStroke(dp(2), s.colors.accent) }
        setDrawSelectorOnTop(true)
    }

    private fun rows(labels: List<String>) = object : BaseAdapter() {
        override fun getCount() = labels.size
        override fun getItem(i: Int) = labels[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old as? TextView ?: TextView(this@MediaActivity)
            row.text = labels[i]
            row.textSize = s.font.toFloat()
            row.setTextColor(-1)
            row.setPadding(dp(16), dp(13), dp(16), dp(13))
            row.background = box(0x14FFFFFF)
            return row
        }
    }

    private fun drawCats(screen: Cats) {
        heading.text = "Медиатека"
        val root = home
        if (root == null) {
            message("Загружаю…")
            val link = s.portal
            ask(JSONObject(), { message("Портал не отвечает", "Ещё раз") { render() } }) {
                if (it.optJSONArray("items").objects().isEmpty())
                    message(Portal.explain(link, it), "Исправить ссылку") { startActivity(Intent(this, SettingsActivity::class.java)) }
                else { home = it; render() }
            }
            return
        }
        val categories = root.optJSONArray("items").objects()
        val view = list()
        view.adapter = rows(listOf("▶ Продолжить просмотр") + categories.map { it.optString("title") })
        view.setOnItemClickListener { _, _, i, _ ->
            screen.position = i
            if (i == 0) push(Saved())
            else categories[i - 1].let { c -> c.optJSONObject("request")?.let { push(Grid(c.optString("title"), it)) } }
        }
        content.removeAllViews()
        content.addView(view)
        view.setSelection(screen.position)
        view.requestFocus()
    }

    private fun find(text: String) {
        if (text.isEmpty()) return
        val request = home?.optJSONObject("controls")?.optJSONObject("search")?.optJSONObject("request")
        if (request == null) { toast("В этой медиатеке нет поиска"); return }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        val filled = JSONObject(request.toString())
        // the portal says itself what the field for the words is called
        val field = filled.keys().asSequence()
            .lastOrNull { Regex("query|^q$|text|search").containsMatchIn(it) && filled.opt(it) is String } ?: "query"
        filled.put(field, text)
        // a new search replaces the previous one instead of piling up on it
        while (stack.size > 1) stack.removeAt(stack.size - 1)
        push(Grid("Поиск: $text", filled))
    }

    private fun columns() = maxOf(2, resources.displayMetrics.widthPixels / dp(150))

    /** a poster with two lines under it; progress below zero hides the bar */
    private fun cell(old: View?, width: Int, image: String, name: String, under: String, mark: String, progress: Int): View {
        val box = old as? LinearLayout ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(6))
            val poster = FrameLayout(context)
            poster.addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF0B1830.toInt()) }, FrameLayout.LayoutParams(-1, -1))
            poster.addView(TextView(context).apply {
                textSize = 12f; setTextColor(0xFF04101F.toInt()); background = box(0xFFE08A2E.toInt()); setPadding(dp(5), dp(1), dp(5), dp(1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(5), dp(5), 0) })
            addView(poster, LinearLayout.LayoutParams(-1, width * 29 / 20))
            addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }, LinearLayout.LayoutParams(-1, dp(4)))
            for (size in listOf(s.font - 4, s.font - 6)) addView(TextView(context).apply {
                textSize = size.toFloat(); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(if (size == s.font - 4) -1 else 0xFFA9B7D0.toInt())
            })
        }
        box.background = box(0x14FFFFFF)
        val poster = box.getChildAt(0) as FrameLayout
        (poster.getChildAt(0) as ImageView).apply {
            dispose()
            setImageDrawable(null)
            if (image.startsWith("http")) load(image)
        }
        (poster.getChildAt(1) as TextView).apply { text = mark; visibility = if (mark.isEmpty()) View.GONE else View.VISIBLE }
        (box.getChildAt(1) as ProgressBar).apply { visibility = if (progress < 0) View.INVISIBLE else View.VISIBLE; this.progress = progress }
        (box.getChildAt(2) as TextView).text = name
        (box.getChildAt(3) as TextView).text = under
        return box
    }

    private fun posters(): GridView = GridView(this).apply {
        numColumns = columns()
        horizontalSpacing = dp(8)
        verticalSpacing = dp(8)
        isVerticalScrollBarEnabled = false
        selector = box(s.colors.accent and 0x00FFFFFF or 0x33000000).apply { setStroke(dp(3), s.colors.accent) }
        setDrawSelectorOnTop(true)
    }

    private fun cellWidth() = (resources.displayMetrics.widthPixels - dp(24) - (columns() - 1) * dp(8)) / columns()

    private fun drawGrid(screen: Grid) {
        heading.text = screen.title
        if (!screen.loaded) {
            message("Загружаю…")
            screen.busy = false
            more(screen)
            return
        }
        if (screen.items.isEmpty()) { message("Ничего не нашлось"); return }
        screen.busy = false
        val view = posters()
        val width = cellWidth()
        val adapter = object : BaseAdapter() {
            override fun getCount() = screen.items.size
            override fun getItem(i: Int) = screen.items[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val c = screen.items[i]
                val under = listOfNotNull(c.optString("year").takeIf { it.isNotEmpty() && it != "0" },
                    "сериал".takeIf { c.optString("type") == "multistream" }).joinToString(" · ")
                return cell(old, width, c.optString("img"), c.optString("title"), under, if (c.optBoolean("4k") || c.optInt("4k") > 0) "4K" else "", -1)
            }
        }
        gridAdapter = adapter
        view.adapter = adapter
        view.setOnItemClickListener { _, _, i, _ -> screen.position = i; open(screen.items[i]) }
        view.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, state: Int) {}
            override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) {
                if (visible > 0 && first + visible >= total - columns() * 2) more(screen)
            }
        })
        content.removeAllViews()
        content.addView(view)
        view.setSelection(screen.position)
        view.requestFocus()
    }

    /** the next page of a category or a search */
    private fun more(screen: Grid) {
        if (screen.done || screen.busy) return
        screen.busy = true
        val request = JSONObject(screen.request.toString())
        val following = screen.next
        following?.keys()?.forEach { request.put(it, following.get(it)) }
        val paged = request.optString("cmd") == "flicks"
        if (paged) {
            if (following == null) request.put("offset", screen.items.size)
            if (request.optInt("limit") <= 0) request.put("limit", 40)
        }
        ask(request, {
            screen.busy = false
            if (screen.loaded) toast("Не загрузилось") else message("Не загрузилось", "Ещё раз") { render() }
        }) { answer ->
            screen.busy = false
            val all = answer.optJSONArray("items").objects()
            val link = all.firstOrNull { it.optString("type") == "next" || it.optString("title") == "next" }
            fun id(c: JSONObject) = c.optString("fid").ifEmpty { c.optString("title") }
            val seen = screen.items.map(::id).toHashSet()
            val fresh = all.filter { it !== link && it.optString("title").isNotEmpty() && id(it) !in seen }
            val before = screen.items.size
            screen.next = link?.optJSONObject("request")
            val count = answer.optInt("count")
            if (fresh.isEmpty() || !paged || (count > 0 && before + fresh.size >= count) || (link == null && before > 0)) screen.done = true
            screen.items.addAll(fresh)
            val first = !screen.loaded
            screen.loaded = true
            if (first) render() else gridAdapter?.notifyDataSetChanged()
        }
    }

    private fun open(item: JSONObject) {
        val request = item.optJSONObject("request")
        if (item.optString("type") == "category" && request != null) { push(Grid(item.optString("title"), request)); return }
        toast("Загружаю…")
        val from = stack.last() as? Grid
        from?.busy = false
        ask(flickRequest(item)) { push(Card(item, it)) }
    }

    private fun drawCard(screen: Card) {
        val d = screen.details
        val item = screen.item
        fun text(name: String) = d.optString(name).ifEmpty { item.optString(name) }
        val fid = d.optLong("fid").takeIf { it > 0 } ?: item.optLong("fid")
        val saved = History.find(s, fid)
        val series = episodes(d)
        heading.text = text("title")

        val head = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        val poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF0B1830.toInt()) }
        text("img").let { if (it.startsWith("http")) poster.load(it) }
        head.addView(poster, LinearLayout.LayoutParams(dp(110), dp(160)).apply { marginEnd = dp(12) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val facts = listOfNotNull(text("year").takeIf { it.isNotEmpty() && it != "0" },
            d.optInt("duration").takeIf { it > 0 }?.let { "$it мин" },
            "HDR".takeIf { d.optBoolean("hdr") || d.optInt("hdr") > 0 }).joinToString(" · ")
        info.addView(TextView(this).apply { this.text = facts; textSize = (s.font - 4).toFloat(); setTextColor(s.colors.accent) })
        info.addView(TextView(this).apply {
            this.text = text("description"); textSize = (s.font - 4).toFloat(); setTextColor(0xFFC8D4EA.toInt())
            maxLines = 8; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0)
        })
        head.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun add(label: String, action: () -> Unit) { labels.add(label); actions.add(action) }
        val resume = if (saved != null && !History.finished(saved)) saved.optLong("pos") else 0L
        if (series.isEmpty()) {
            if (resume > 0) {
                add("▶ Продолжить с ${timeText(resume)}") { watch(screen, 0, resume) }
                add("Смотреть сначала") { watch(screen, 0, 0) }
            } else add("▶ Смотреть") { watch(screen, 0, 0) }
        } else if (saved != null) {
            var at = series.indexOfFirst { it.optLong("fid") == saved.optLong("ep") }
            if (at < 0) at = saved.optInt("ei").coerceIn(series.indices)
            var from = saved.optLong("pos")
            if (History.finished(saved)) { if (at + 1 < series.size) at++; from = 0 }
            val index = at
            val position = from
            add("▶ Продолжить: ${series[index].optString("title").ifEmpty { "серия ${index + 1}" }}" +
                if (position > 0) " с ${timeText(position)}" else "") { watch(screen, index, position) }
        }
        add("Качество: ${qualityName(s.quality)}") {
            s.quality = QUALITIES[(QUALITIES.indexOf(s.quality) + 1) % QUALITIES.size]
            render()
        }
        if (saved != null) add("Убрать из «Продолжить просмотр»") { History.remove(s, fid); screen.position = 0; render() }
        series.forEachIndexed { i, e -> add(e.optString("title").ifEmpty { "Серия ${i + 1}" }) { watch(screen, i, 0) } }

        val view = list()
        view.addHeaderView(head, null, false)
        view.adapter = rows(labels)
        view.setOnItemClickListener { _, _, i, _ ->
            val at = i - view.headerViewsCount
            if (at >= 0) { screen.position = at; actions[at]() }
        }
        content.removeAllViews()
        content.addView(view)
        if (screen.position > 0) view.setSelection(screen.position + 1)
        view.requestFocus()
    }

    private fun watch(screen: Card, episode: Int, position: Long) {
        VodNow.item = screen.item
        VodNow.details = screen.details
        VodNow.episode = episode
        VodNow.position = position
        if (s.external.isEmpty()) { startActivity(Intent(this, VodActivity::class.java)); return }
        // another player gets one link and keeps no history here
        fun play(details: JSONObject) {
            val url = streams(details, s.quality).firstOrNull()?.second ?: return toast("У этого видео нет ссылки на поток")
            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").setPackage(s.external)) }
                .onFailure { toast("Плеер не открылся, выбери другой в настройках") }
        }
        val series = episodes(screen.details)
        if (series.isEmpty()) play(screen.details) else ask(flickRequest(series[episode])) { play(it) }
    }

    private fun drawSaved(screen: Saved) {
        heading.text = "Продолжить просмотр"
        val saved = History.list(s)
        if (saved.isEmpty()) { message("Пока пусто. Начни смотреть фильм или сериал — он появится здесь"); return }
        val view = posters()
        val width = cellWidth()
        view.adapter = object : BaseAdapter() {
            override fun getCount() = saved.size
            override fun getItem(i: Int) = saved[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val e = saved[i]
                val under = (if (e.optString("kind") == "series") e.optString("et").ifEmpty { "Серия ${e.optInt("ei") + 1}" } + " · " else "") +
                    timeText(e.optLong("pos"))
                return cell(old, width, e.optString("img"), e.optString("title"), under, "",
                    (e.optLong("pos") * 100 / e.optLong("dur").coerceAtLeast(1)).toInt())
            }
        }
        view.setOnItemClickListener { _, _, i, _ -> screen.position = i; open(saved[i]) }
        content.removeAllViews()
        content.addView(view)
        view.setSelection(screen.position)
        view.requestFocus()
    }
}
