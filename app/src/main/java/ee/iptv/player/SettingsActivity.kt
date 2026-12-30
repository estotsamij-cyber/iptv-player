package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.*
import kotlin.concurrent.thread

class SettingsActivity : Activity() {
    private lateinit var s: Settings
    private var tab = 0
    private var status = ""
    private lateinit var rows: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        s = Settings(this)
        tab = state?.getInt("tab") ?: 0
        build()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putInt("tab", tab)
        super.onSaveInstanceState(out)
    }

    private fun build(focusRow: Int = -1) {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = background(s); setPadding(dp(12), dp(12), dp(12), 0) }
        val tabs = LinearLayout(this)
        listOf("Плейлист", "Изображение", "Интерфейс").forEachIndexed { i, name ->
            val b = button(name, s, i == tab) { tab = i; build() }
            b.textSize = (s.font - 4).toFloat()
            b.gravity = Gravity.CENTER
            b.maxLines = 1
            b.setPadding(dp(4), dp(12), dp(4), dp(12))
            tabs.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        }
        root.addView(tabs)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(12)) }
        root.addView(ScrollView(this).apply { addView(rows) })

        when (tab) {
            0 -> {
                row("Ссылка на плейлист", "") { askUrl() }
                row("Файл с устройства", "") { pickFile() }
                row("Обновить по ссылке", "") {
                    val url = s.p.getString("url", "")!!
                    if (url.isEmpty()) askUrl() else load(url)
                }
                val count = Playlist.channels(this).size
                note(status.ifEmpty { if (count == 0) "Плейлиста пока нет" else "Каналов: $count" })
                row("Своя ссылка на программу", if (s.epg.isEmpty()) "из плейлиста" else "задана") { askEpg() }
                row("Обновить программу передач", "") { Epg.update(this, true) }
                note(Epg.status)
            }
            1 -> {
                row("Чем играть", playerName()) { choosePlayer() }
                row("Автофреймрейт", onOff(s.afr)) { s.afr = !s.afr }
                row("Декодер", if (s.software) "Программный" else "Аппаратный") { s.software = !s.software }
                row("Звук Dolby (AC3)", if (s.direct) "Напрямую на телевизор" else "Раскодировать в плеере") { s.direct = !s.direct }
                row("Формат картинки по умолчанию", ASPECTS[s.aspect]) { s.aspect = (s.aspect + 1) % ASPECTS.size }
                row("Буфер", BUFFERS[s.buffer]) { s.buffer = (s.buffer + 1) % BUFFERS.size }
                row("Перезапускать упавший канал", onOff(s.restart)) { s.restart = !s.restart }
                note("Всё, кроме первой строки, действует во встроенном плеере.")
            }
            else -> {
                row("Скин", s.colors.name) { s.skin = (s.skin + 1) % SKINS.size }
                row("Размер шрифта", "${s.font}") { s.font = if (s.font >= 30) 12 else s.font + 2 }
                row("Прозрачность панелей в плеере", "${s.see}%") { s.see = (s.see + 10) % 80 }
                row("Часы", onOff(s.clock)) { s.clock = !s.clock }
                row("Шаг перемотки", "${s.step} сек") { s.step = if (s.step >= 50) 10 else s.step + 10 }
                row("При сворачивании", AWAY[s.away]) { s.away = (s.away + 1) % AWAY.size }
                row("Сортировка каналов", SORTS[s.sort]) { s.sort = (s.sort + 1) % SORTS.size }
                note("Долгое нажатие на канал (или удержать OK) — в избранное.\nВ плеере: двойной тап слева или справа — перемотка, смахнуть влево/вправо или ▲▼ — каналы, OK — панель, цифры — номер канала.")
            }
        }
        setContentView(root)
        if (focusRow < 0) { rows.alpha = 0f; rows.animate().alpha(1f).setDuration(220).start() }
        if (focusRow >= 0) rows.getChildAt(focusRow)?.requestFocus() else tabs.getChildAt(tab).requestFocus()
    }

    private fun row(name: String, value: String, click: () -> Unit) {
        val at = rows.childCount
        val card = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = focusable(0x1CFFFFFF, s.colors.accent)
            setOnClickListener { click(); if (!isFinishing) build(at) }
            lively(1.02f)
        }
        fun text(t: String, color: Int) = TextView(this).apply {
            text = t; textSize = (s.font - 1).toFloat(); setTextColor(textColors(color)); isDuplicateParentStateEnabled = true
        }
        card.addView(text(name, -1), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        card.addView(text(value.ifEmpty { "›" }, s.colors.accent))
        rows.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun note(text: String) = rows.addView(TextView(this).apply {
        this.text = text; textSize = (s.font - 3).toFloat(); setTextColor(0xFFC8D4EA.toInt()); setPadding(dp(14), dp(8), dp(14), 0)
    })

    private fun onOff(v: Boolean) = if (v) "Вкл" else "Выкл"

    private fun players() = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_VIEW).setType("video/*"), 0
    ).map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
        .filter { it.first != packageName }.distinctBy { it.first }

    private fun playerName(): String {
        if (s.external.isEmpty()) return "Встроенный"
        return players().firstOrNull { it.first == s.external }?.second ?: "Встроенный"
    }

    private fun choosePlayer() {
        val found = players()
        val names = (listOf("Встроенный") + found.map { it.second }).toTypedArray()
        AlertDialog.Builder(this).setTitle("Чем играть (найдено на устройстве)")
            .setItems(names) { _, i -> s.external = if (i == 0) "" else found[i - 1].first; build(0) }
            .show()
    }

    private fun askUrl() {
        val input = EditText(this).apply {
            hint = "http://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(s.p.getString("url", ""))
        }
        AlertDialog.Builder(this).setTitle("Ссылка на плейлист").setView(input)
            .setPositiveButton("Добавить") { _, _ -> load(input.text.toString().trim()) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun load(url: String) {
        status = "Загружаю…"
        build()
        thread {
            val result = runCatching { Playlist.save(applicationContext, Playlist.download(url)) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                status = result.fold(
                    { if (it > 0) { s.p.edit().putString("url", url).apply(); Epg.update(this, true); "Загружено каналов: $it" } else "В плейлисте нет каналов" },
                    { "Не загрузилось: ${it.javaClass.simpleName}" })
                build()
            }
        }
    }

    private fun askEpg() {
        val input = EditText(this).apply {
            hint = "пусто — взять из плейлиста"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(s.epg)
        }
        AlertDialog.Builder(this).setTitle("Ссылка на программу (XMLTV)").setView(input)
            .setPositiveButton("Сохранить") { _, _ -> s.epg = input.text.toString().trim(); Epg.update(this, true); build() }
            .setNegativeButton("Отмена", null).show()
    }

    override fun onResume() {
        super.onResume()
        Epg.onChange = { if (tab == 0 && !isFinishing) build() }
    }

    override fun onPause() {
        super.onPause()
        Epg.onChange = null
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        runCatching { startActivityForResult(i, 1) }
            .onFailure { Toast.makeText(this, "На устройстве нет выбора файлов", Toast.LENGTH_LONG).show() }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (request != 1 || result != RESULT_OK) return
        status = runCatching {
            val n = contentResolver.openInputStream(uri)!!.use { Playlist.save(this, Playlist.decode(it.readBytes())) }
            if (n > 0) { s.p.edit().remove("url").apply(); Epg.update(this, true); "Загружено каналов: $n" } else "В файле нет каналов"
        }.getOrDefault("Файл не читается")
        build()
    }

    private companion object {
        val BUFFERS = listOf("Средний", "Большой", "Маленький")
        val AWAY = listOf("окошко с видео", "только звук", "стоп")
        val SORTS = listOf("как в плейлисте", "по алфавиту", "по просмотрам")
    }
}
