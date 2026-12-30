package ee.iptv.player

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** one of the saved playlists; url is empty for one opened from a file */
data class Source(val id: Int, val name: String, val url: String, val epg: String)

/** the saved playlists, of which one at a time is in use */
object Sources {
    fun all(c: Context): List<Source> {
        val p = Settings(c).p
        val saved = p.getString("lists", null)
        if (saved != null) {
            val a = JSONArray(saved)
            return (0 until a.length()).map { a.getJSONObject(it) }
                .map { Source(it.getInt("id"), it.getString("name"), it.getString("url"), it.getString("epg")) }
        }
        // the single playlist of earlier versions becomes the first of the list
        if (!File(c.filesDir, "playlist.m3u").exists()) return emptyList()
        val first = listOf(Source(0, "Плейлист 1", p.getString("url", "")!!, p.getString("epg", "")!!))
        store(c, first)
        return first
    }

    fun store(c: Context, list: List<Source>) {
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("id", s.id).put("name", s.name).put("url", s.url).put("epg", s.epg))
        Settings(c).p.edit().putString("lists", a.toString()).apply()
    }

    fun active(c: Context): Source? {
        val list = all(c)
        val id = Settings(c).p.getInt("active", 0)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun change(c: Context, source: Source) = store(c, all(c).map { if (it.id == source.id) source else it })

    fun nextId(c: Context) = (all(c).maxOfOrNull { it.id } ?: -1) + 1

    fun use(c: Context, id: Int) {
        // categories differ from list to list
        Settings(c).p.edit().putInt("active", id).remove("group").remove("epgFromList").apply()
        Epg.reset()
    }

    fun remove(c: Context, id: Int) {
        val wasActive = active(c)?.id == id
        Playlist.file(c, id).delete()
        Epg.file(c, id).delete()
        val left = all(c).filter { it.id != id }
        store(c, left)
        if (wasActive) use(c, left.firstOrNull()?.id ?: 0)
    }
}

object Playlist {
    private var loaded = listOf<Channel>()
    private var stamp = ""

    fun file(c: Context, id: Int) = File(c.filesDir, if (id == 0) "playlist.m3u" else "playlist_$id.m3u")

    fun channels(c: Context): List<Channel> {
        val source = Sources.active(c) ?: return emptyList()
        val f = file(c, source.id)
        if (!f.exists()) return emptyList()
        val now = "${f.path}:${f.lastModified()}"
        // switching removes the guide link, so it is read again even for a cached list
        val s = Settings(c)
        if (stamp != now || !s.p.contains("epgFromList")) {
            val text = f.readText()
            loaded = M3u.parse(text)
            stamp = now
            s.p.edit().putString("epgFromList", M3u.epgUrl(text)).apply()
        }
        return loaded
    }

    fun decode(b: ByteArray): String =
        if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte())
            GZIPInputStream(b.inputStream()).bufferedReader().readText()
        else String(b, Charsets.UTF_8)

    fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        try { return decode(c.inputStream.use { it.readBytes() }) } finally { c.disconnect() }
    }

    /** returns the number of channels; nothing is saved when there are none */
    fun save(c: Context, id: Int, text: String): Int {
        val list = M3u.parse(text)
        if (list.isNotEmpty()) {
            file(c, id).writeText(text)
            stamp = ""
        }
        return list.size
    }
}

object Playback { var list = listOf<Channel>() }

const val ALL_CHANNELS = "Все каналы"
const val FAVORITES = "★ Избранное"

fun categories(all: List<Channel>) = listOf(FAVORITES, ALL_CHANNELS) + all.map { it.group }.distinct()

/** channels of one category, in the order chosen in the settings */
fun channelsIn(s: Settings, all: List<Channel>, group: String): List<Channel> {
    val list = when (group) {
        ALL_CHANNELS -> all
        FAVORITES -> s.favorites.let { fav -> all.filter { it.url in fav } }
        else -> all.filter { it.group == group }
    }
    return when (s.sort) {
        1 -> list.sortedBy { it.name.lowercase() }
        2 -> list.sortedByDescending { s.p.getInt("views:" + it.url, 0) }
        else -> list
    }
}
