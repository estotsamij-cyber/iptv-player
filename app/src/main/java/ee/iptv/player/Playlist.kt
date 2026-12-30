package ee.iptv.player

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

object Playlist {
    private var loaded = listOf<Channel>()
    private var stamp = -1L

    private fun file(c: Context) = File(c.filesDir, "playlist.m3u")

    fun channels(c: Context): List<Channel> {
        val f = file(c)
        if (!f.exists()) return emptyList()
        if (stamp != f.lastModified()) {
            val text = f.readText()
            loaded = M3u.parse(text)
            stamp = f.lastModified()
            Settings(c).p.edit().putString("epgFromList", M3u.epgUrl(text)).apply()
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
    fun save(c: Context, text: String): Int {
        val list = M3u.parse(text)
        if (list.isNotEmpty()) {
            file(c).writeText(text)
            loaded = list
            stamp = file(c).lastModified()
            Settings(c).p.edit().putString("epgFromList", M3u.epgUrl(text)).apply()
        }
        return list.size
    }
}

object Playback { var list = listOf<Channel>() }
