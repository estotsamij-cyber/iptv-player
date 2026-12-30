package ee.iptv.player

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

data class Show(val start: Long, val stop: Long, val title: String, val desc: String)

data class Hit(val channel: Channel, val show: Show)

/** XMLTV guide kept in SQLite, so that even a huge file does not sit in memory */
object Epg {
    var status = ""
        private set
    @Volatile var loading = false
        private set
    var onChange: (() -> Unit)? = null
    private var db: SQLiteDatabase? = null
    private val ids = HashMap<String, String>()
    private val main = Handler(Looper.getMainLooper())

    fun file(c: Context, id: Int = Sources.active(c)?.id ?: 0) = File(c.filesDir, if (id == 0) "epg.db" else "epg_$id.db")

    /** another playlist was chosen: its guide is a different file */
    fun reset() {
        db?.close()
        db = null
        ids.clear()
        status = ""
    }

    private fun open(c: Context): SQLiteDatabase? {
        db?.let { return it }
        if (!file(c).exists()) return null
        return runCatching { SQLiteDatabase.openDatabase(file(c).path, null, SQLiteDatabase.OPEN_READONLY) }.getOrNull()?.also { d ->
            db = d
            ids.clear()
            d.rawQuery("SELECT name, id FROM names", null).use { while (it.moveToNext()) ids[it.getString(0)] = it.getString(1) }
        }
    }

    private fun key(channel: Channel): String = ids["id:" + channel.tvgId.lowercase()] ?: ids[channel.name.lowercase()] ?: ""

    fun now(c: Context, channel: Channel, at: Long = System.currentTimeMillis() / 1000): Show? {
        val d = open(c) ?: return null
        val id = key(channel)
        if (id.isEmpty()) return null
        d.rawQuery("SELECT start, stop, title, descr FROM p WHERE ch=? AND start<=? ORDER BY start DESC LIMIT 1", arrayOf(id, "$at")).use {
            if (it.moveToFirst() && it.getLong(1) > at) return Show(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3))
        }
        return null
    }

    fun list(c: Context, channel: Channel, from: Long): List<Show> {
        val d = open(c) ?: return emptyList()
        val out = ArrayList<Show>()
        d.rawQuery("SELECT start, stop, title, descr FROM p WHERE ch=? AND stop>? ORDER BY start", arrayOf(key(channel), "$from")).use {
            while (it.moveToNext()) out.add(Show(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3)))
        }
        return out
    }

    /**
     * Looks for programmes by title: what is on right now, and past ones that the channel's archive
     * still keeps. Call from the main thread; the returned function does the slow part.
     */
    fun searcher(c: Context): ((String) -> List<Hit>)? {
        val d = open(c) ?: return null
        val byId = HashMap<String, ArrayList<Channel>>()
        for (channel in Playlist.channels(c).distinctBy { it.url }) {
            val id = key(channel)
            if (id.isNotEmpty()) byId.getOrPut(id) { ArrayList() }.add(channel)
        }
        fun plain(t: String) = t.lowercase().replace('ё', 'е')
        return { text ->
            val wanted = plain(text)
            val now = System.currentTimeMillis() / 1000
            val found = ArrayList<Hit>()
            // the database compares only Latin letters regardless of case, so titles are matched here
            d.rawQuery("SELECT ch, start, stop, title, descr FROM p WHERE start<=?", arrayOf("$now")).use {
                while (it.moveToNext()) {
                    val title = it.getString(3)
                    if (!plain(title).contains(wanted)) continue
                    val show = Show(it.getLong(1), it.getLong(2), title, it.getString(4))
                    for (channel in byId[it.getString(0)] ?: continue) {
                        val kept = channel.days > 0 && show.start >= now - channel.days * 86400L
                        if (show.stop > now || kept) found.add(Hit(channel, show))
                    }
                }
            }
            found.sortedWith(compareByDescending<Hit> { it.show.stop > now }.thenByDescending { it.show.start }).take(200)
        }
    }

    fun update(context: Context, force: Boolean) {
        val c = context.applicationContext
        val s = Settings(c)
        val source = Sources.active(c) ?: return
        // reading the list is what notes the guide link inside it
        val channels = Playlist.channels(c)
        val url = source.epg.ifEmpty { s.p.getString("epgFromList", "")!! }
        val target = file(c, source.id)
        if (url.isEmpty()) { if (force) say("Ссылки на программу нет ни в плейлисте, ни в настройках"); return }
        val fresh = target.exists() && System.currentTimeMillis() - target.lastModified() < 12 * 3600_000L
        if (loading || (fresh && !force)) return
        loading = true
        say("Программа загружается…")
        thread {
            val tmp = File(c.filesDir, "epg.tmp")
            val result = runCatching {
                tmp.delete()
                download(url) { parse(it, tmp, channels) }
            }
            main.post {
                loading = false
                result.onSuccess { count ->
                    if (count > 0) {
                        db?.close()
                        db = null
                        tmp.renameTo(target)
                        say("Программа загружена: передач $count")
                    } else say("В программе нет каналов из плейлиста")
                }.onFailure { say("Программа не загрузилась: ${it.javaClass.simpleName}") }
                tmp.delete()
                // the playlist was switched while this one was loading
                if (Sources.active(c)?.id.let { it != null && it != source.id }) update(c, false)
            }
        }
    }

    private fun say(text: String) { status = text; onChange?.invoke() }

    private fun <T> download(url: String, use: (InputStream) -> T): T {
        var address = url
        repeat(5) {
            val c = URL(address).openConnection() as HttpURLConnection
            c.connectTimeout = 20000
            c.readTimeout = 60000
            val moved = c.responseCode in 300..399
            if (moved) { address = URL(URL(address), c.getHeaderField("Location")).toString(); c.disconnect() }
            else try {
                val raw = PushbackInputStream(c.inputStream.buffered(), 2)
                val magic = ByteArray(2)
                val n = raw.read(magic)
                if (n > 0) raw.unread(magic, 0, n)
                val gzip = magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()
                return use(if (gzip) GZIPInputStream(raw, 65536) else raw)
            } finally { c.disconnect() }
        }
        error("too many redirects")
    }

    private fun parse(input: InputStream, target: File, channels: List<Channel>): Int {
        val wantedIds = channels.map { it.tvgId.lowercase() }.filter { it.isNotEmpty() }.toSet()
        val wantedNames = channels.map { it.name.lowercase() }.toSet()
        val keep = HashSet<String>()
        val now = System.currentTimeMillis() / 1000
        val past = now - (channels.maxOfOrNull { it.days } ?: 0).coerceIn(1, 7) * 86400L
        val future = now + 2 * 86400L
        val zoned = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val plain = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        fun time(v: String?) = v?.let { runCatching { (if (' ' in it) zoned else plain).parse(it)!!.time / 1000 }.getOrNull() } ?: 0L

        val d = SQLiteDatabase.openOrCreateDatabase(target, null)
        var count = 0
        try {
            d.execSQL("CREATE TABLE p(ch TEXT, start INTEGER, stop INTEGER, title TEXT, descr TEXT)")
            d.execSQL("CREATE TABLE names(name TEXT PRIMARY KEY, id TEXT)")
            val add = d.compileStatement("INSERT INTO p VALUES(?,?,?,?,?)")
            val alias = d.compileStatement("INSERT OR IGNORE INTO names VALUES(?,?)")
            fun remember(name: String, id: String) { alias.bindString(1, name); alias.bindString(2, id); alias.executeInsert(); keep.add(id) }
            d.beginTransaction()
            val x = Xml.newPullParser()
            x.setInput(input, null)
            var channelId = ""
            var programme = ""
            var start = 0L
            var stop = 0L
            var title = ""
            var desc = ""
            var event = x.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) when (x.name) {
                    "channel" -> {
                        channelId = x.getAttributeValue(null, "id") ?: ""
                        if (channelId.lowercase() in wantedIds) remember("id:" + channelId.lowercase(), channelId)
                    }
                    "display-name" -> {
                        val name = x.nextText().trim().lowercase()
                        if (name in wantedNames && channelId.isNotEmpty()) remember(name, channelId)
                    }
                    "programme" -> {
                        programme = x.getAttributeValue(null, "channel") ?: ""
                        if (programme in keep) {
                            start = time(x.getAttributeValue(null, "start"))
                            stop = time(x.getAttributeValue(null, "stop"))
                            title = ""
                            desc = ""
                        }
                    }
                    "title" -> if (programme in keep && title.isEmpty()) title = x.nextText().trim()
                    "desc" -> if (programme in keep && desc.isEmpty()) desc = x.nextText().trim().take(400)
                } else if (event == XmlPullParser.END_TAG && x.name == "programme") {
                    if (programme in keep && stop > past && start < future) {
                        add.bindString(1, programme); add.bindLong(2, start); add.bindLong(3, stop)
                        add.bindString(4, title); add.bindString(5, desc)
                        add.executeInsert()
                        count++
                    }
                    programme = ""
                }
                event = x.next()
            }
            d.execSQL("CREATE INDEX at ON p(ch, start)")
            d.setTransactionSuccessful()
        } finally {
            if (d.inTransaction()) d.endTransaction()
            d.close()
        }
        return count
    }
}
