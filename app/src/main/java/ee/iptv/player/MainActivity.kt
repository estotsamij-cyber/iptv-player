package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var all = listOf<Channel>()
    private var shown = listOf<Channel>()
    private lateinit var groups: ListView
    private lateinit var channels: ListView
    private lateinit var status: TextView
    private val cache get() = File(filesDir, "playlist.m3u")
    private val prefs get() = getSharedPreferences("app", MODE_PRIVATE)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF0B1632.toInt()) }
        val top = LinearLayout(this)
        top.addView(Button(this).apply { text = "Ссылка на плейлист"; setOnClickListener { askUrl() } })
        top.addView(Button(this).apply { text = "Файл"; setOnClickListener { pickFile() } })
        top.addView(Button(this).apply { text = "Обновить"; setOnClickListener { reload() } })
        status = TextView(this).apply { setPadding(24, 0, 0, 0) }
        top.addView(status)
        root.addView(top)
        val lists = LinearLayout(this)
        groups = ListView(this)
        channels = ListView(this)
        lists.addView(groups, LinearLayout.LayoutParams(0, -1, 1f))
        lists.addView(channels, LinearLayout.LayoutParams(0, -1, 2f))
        root.addView(lists, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        groups.setOnItemClickListener { _, _, i, _ -> showGroup(groups.adapter.getItem(i) as String); channels.requestFocus() }
        channels.setOnItemClickListener { _, _, i, _ ->
            Playback.list = shown
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("index", i))
        }
        channels.setOnItemLongClickListener { _, _, i, _ -> openExternal(shown[i]); true }

        if (cache.exists()) show(M3u.parse(cache.readText())) else askUrl()
    }

    private fun askUrl() {
        val input = EditText(this).apply {
            hint = "http://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("url", ""))
        }
        AlertDialog.Builder(this).setTitle("Ссылка на плейлист").setView(input)
            .setPositiveButton("Добавить") { _, _ -> load(input.text.toString().trim()) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun reload() {
        val url = prefs.getString("url", "") ?: ""
        if (url.isEmpty()) askUrl() else load(url)
    }

    private fun load(url: String) {
        status.text = "Загружаю…"
        thread {
            val result = runCatching {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                try {
                    val bytes = c.inputStream.use { it.readBytes() }
                    decode(bytes)
                } finally { c.disconnect() }
            }
            runOnUiThread {
                result.onSuccess { if (accept(it)) prefs.edit().putString("url", url).apply() }
                    .onFailure { status.text = "Не загрузилось: ${it.javaClass.simpleName}" }
            }
        }
    }

    private fun decode(b: ByteArray): String =
        if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte())
            GZIPInputStream(b.inputStream()).bufferedReader().readText()
        else String(b, Charsets.UTF_8)

    private fun accept(text: String): Boolean {
        val list = M3u.parse(text)
        if (list.isEmpty()) { status.text = "В плейлисте нет каналов"; return false }
        cache.writeText(text)
        show(list)
        return true
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        runCatching { startActivityForResult(i, 1) }
            .onFailure { status.text = "На устройстве нет выбора файлов" }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (request != 1 || result != RESULT_OK) return
        runCatching { contentResolver.openInputStream(uri)!!.use { decode(it.readBytes()) } }
            .onSuccess { if (accept(it)) prefs.edit().remove("url").apply() }
            .onFailure { status.text = "Файл не читается" }
    }

    private fun show(list: List<Channel>) {
        all = list
        val names = listOf(ALL) + list.map { it.group }.distinct()
        groups.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, names)
        val last = prefs.getString("group", ALL)!!
        showGroup(if (last in names) last else ALL)
        status.text = "Каналов: ${list.size}"
        channels.requestFocus()
    }

    private fun showGroup(group: String) {
        shown = if (group == ALL) all else all.filter { it.group == group }
        channels.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
            shown.mapIndexed { i, c -> "${i + 1}. ${c.name}" })
        prefs.edit().putString("group", group).apply()
    }

    private fun openExternal(c: Channel) {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(c.url), "video/*")
        runCatching { startActivity(Intent.createChooser(i, c.name)) }
            .onFailure { status.text = "Нет внешнего плеера" }
    }

    private companion object { const val ALL = "Все каналы" }
}

object Playback { var list = listOf<Channel>() }
