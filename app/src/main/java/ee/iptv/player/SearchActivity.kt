package ee.iptv.player

import android.view.KeyEvent
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** finds programmes by title: on air now or kept in an archive */
open class SearchActivity : Activity() {
    private lateinit var s: Settings
    private lateinit var input: EditText
    private lateinit var note: TextView
    private lateinit var results: ListView
    private var hits = listOf<Hit>()
    private var asked = 0
    /** spoken words: the list takes the focus as soon as something is found */
    private var toResults = false
    private val overlay get() = this is VoiceResultsActivity
    private val run = Runnable { search() }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = hits.size
        override fun getItem(i: Int) = hits[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old as? LinearLayout ?: LinearLayout(this@SearchActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                for (size in listOf(s.font - 1, s.font - 5, s.font - 5)) addView(TextView(context).apply {
                    textSize = size.toFloat(); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
            }
            val hit = hits[i]
            val live = hit.show.stop > System.currentTimeMillis() / 1000
            row.background = box(0x14FFFFFF)
            (row.getChildAt(0) as TextView).apply { text = hit.show.title; setTextColor(-1) }
            (row.getChildAt(1) as TextView).apply { text = hit.channel.name; setTextColor(0xFFA9B7D0.toInt()) }
            (row.getChildAt(2) as TextView).apply {
                text = if (live) "● сейчас идёт, до ${clockText(hit.show.stop)}"
                    else "↺ архив · ${day(hit.show.start)} ${clockText(hit.show.start)} – ${clockText(hit.show.stop)}"
                setTextColor(s.colors.accent)
            }
            return row
        }
    }

    private fun day(t: Long): String {
        val f = SimpleDateFormat("d MMMM", Locale("ru"))
        val wanted = f.format(Date(t * 1000))
        val now = System.currentTimeMillis()
        return when (wanted) {
            f.format(Date(now)) -> "сегодня"
            f.format(Date(now - 86400_000L)) -> "вчера"
            else -> wanted
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        s = Settings(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), 0) }
        root.background = if (overlay) android.graphics.drawable.ColorDrawable((0xD9 shl 24) or s.colors.panel) else background(s)
        input = EditText(this).apply {
            hint = "Фильм или передача"
            textSize = s.font.toFloat()
            setTextColor(-1)
            setHintTextColor(0xFF8494B0.toInt())
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = box(0x1CFFFFFF)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        note = TextView(this).apply { textSize = (s.font - 3).toFloat(); setTextColor(0xFFC8D4EA.toInt()); setPadding(dp(6), dp(10), dp(6), dp(8)) }
        results = ListView(this).apply {
            divider = android.graphics.drawable.ColorDrawable(0)
            dividerHeight = dp(5)
            isVerticalScrollBarEnabled = false
            selector = box(s.colors.accent and 0x00FFFFFF or 0x33000000).apply { setStroke(dp(2), s.colors.accent) }
            setDrawSelectorOnTop(true)
        }
        results.adapter = adapter
        results.setOnItemClickListener { _, _, i, _ -> open(hits[i]) }
        root.addView(input, LinearLayout.LayoutParams(-1, -2))
        root.addView(note)
        root.addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(t: Editable?) {
                input.removeCallbacks(run)
                input.postDelayed(run, 500)
            }
        })
        input.setOnEditorActionListener { _, _, _ ->
            input.removeCallbacks(run)
            search()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            results.requestFocus()
            true
        }
        input.requestFocus()
        intent.getStringExtra("query")?.let { speak(it) }
    }

    private fun speak(text: String) {
        toResults = true
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        input.setText(text)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (voiceKey(e) { speak(it) }) return true
        return super.dispatchKeyEvent(e)
    }


    override fun onResume() {
        super.onResume()
        Epg.onChange = { if (!Epg.loading) search() else note.text = Epg.status }
        Epg.update(this, false)
        search()
    }

    override fun onPause() {
        super.onPause()
        Epg.onChange = null
        input.removeCallbacks(run)
    }

    private fun search() {
        val text = input.text.toString().trim()
        val number = ++asked
        fun show(found: List<Hit>, message: String) {
            hits = found
            adapter.notifyDataSetChanged()
            note.text = message
            if (toResults && found.isNotEmpty()) { toResults = false; results.post { results.requestFocus(); results.setSelection(0) } }
        }
        if (text.length < 2) { show(emptyList(), "Ищет по тому, что идёт сейчас, и по архиву"); return }
        val find = Epg.searcher(this)
        if (find == null) { show(emptyList(), if (Epg.loading) "Программа ещё загружается…" else "Программы передач пока нет"); return }
        note.text = "Ищу…"
        thread {
            // the guide can be replaced under a running search
            val result = runCatching { find(text) }
            runOnUiThread {
                if (number != asked || isDestroyed) return@runOnUiThread
                val found = result.getOrDefault(emptyList())
                show(found, when {
                    result.isFailure -> "Программа обновилась, повтори поиск"
                    found.isEmpty() -> "Ничего не нашлось"
                    else -> "Нашлось: ${found.size}"
                })
            }
        }
    }

    private fun open(hit: Hit) {
        val c = hit.channel
        val now = System.currentTimeMillis() / 1000
        val from = if (hit.show.stop > now) 0L else hit.show.start
        s.last = c.url
        if (s.external.isEmpty()) {
            val list = channelsIn(s, Playlist.channels(this), c.group)
            s.group = c.group
            Playback.list = list
            val index = list.indexOfFirst { it.url == c.url }.coerceAtLeast(0)
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", index).putExtra("from", from)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            if (overlay) finish()
            return
        }
        val url = if (from == 0L) c.url else M3u.archiveUrl(c, from, now, (hit.show.stop - from).coerceAtLeast(60))
        runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*").setPackage(s.external)) }
            .onFailure { Toast.makeText(this, "Плеер не открылся, выбери другой в настройках", Toast.LENGTH_LONG).show() }
    }
}
