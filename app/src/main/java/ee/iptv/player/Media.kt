package ee.iptv.player

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** the video portal behind the media library; the link and its key live only in the app's settings */
object Portal {
    private val LINK = Regex("\\[([^\\]]+)]\\s*(https?://\\S+)")
    // some services give the key as [key:xxx]
    private val KEY_PREFIX = Regex("^key\\s*:\\s*", RegexOption.IGNORE_CASE)

    /** key and address out of "portal::[key]https://host/api/v1/" */
    fun parse(link: String): Pair<String, String>? = LINK.find(link)?.let { it.groupValues[1].trim().replaceFirst(KEY_PREFIX, "") to it.groupValues[2] }

    /** what to show when the portal gives no categories: enough to compare, with the key cut out */
    fun explain(link: String, answer: JSONObject): String {
        val (key, address) = parse(link) ?: return ""
        val text = answer.toString().replace("\\/", "/").replace(key, "***")
        return "Портал ответил без категорий.\n\nАдрес: $address\nКлюч: ${key.length} симв., кончается на «${key.takeLast(3)}»\n\nОтвет:\n${text.take(600)}"
    }

    fun call(link: String, request: JSONObject): JSONObject {
        val (key, address) = parse(link) ?: error("no portal link")
        val body = JSONObject(request.toString()).put("key", key).put("mac", "000000000000").put("app", "iptv-msx")
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }
}

fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** the episodes of a series, empty for a film */
fun episodes(details: JSONObject) = if (details.optString("type") == "multistream") details.optJSONArray("items").objects() else emptyList()

/** asks the portal for one video: the request it handed out, or the id */
fun flickRequest(item: JSONObject): JSONObject = item.optJSONObject("request") ?: JSONObject().put("cmd", "flick").put("fid", item.optLong("fid"))

val QUALITIES = listOf("best", "2160", "1080", "720", "480", "auto")
fun qualityName(q: String) = when (q) { "best" -> "Лучшее"; "auto" -> "Авто"; else -> "${q}p" }

/** links to try one after another, the wanted quality first */
fun streams(details: JSONObject, wanted: String): List<Pair<String, String>> {
    val variants = details.optJSONObject("variants") ?: JSONObject()
    val sizes = variants.keys().asSequence().filter { k -> k.all { it.isDigit() } }.sortedByDescending { it.toInt() }.toList()
    val out = ArrayList<Pair<String, String>>()
    fun add(name: String, url: String) { if (url.startsWith("http") && out.none { it.second == url }) out.add(name to url) }
    var first = 0
    if (wanted == "auto") add("auto", variants.optString("auto"))
    else if (wanted != "best") {
        first = sizes.indexOfFirst { it.toInt() <= wanted.toInt() }
        if (first < 0) first = maxOf(0, sizes.size - 1)
    }
    for (size in sizes.drop(first)) add(size, variants.optString(size))
    add("auto", variants.optString("auto"))
    for (size in sizes.take(first).reversed()) add(size, variants.optString(size))
    add("auto", details.optString("url"))
    return out
}

/** «Продолжить просмотр», newest first; positions and lengths are in seconds */
object History {
    fun list(s: Settings): List<JSONObject> = runCatching { JSONArray(s.p.getString("vodhist", "[]")).objects() }.getOrDefault(emptyList())

    private fun store(s: Settings, list: List<JSONObject>) = s.p.edit().putString("vodhist", JSONArray(list).toString()).apply()

    fun find(s: Settings, fid: Long) = list(s).firstOrNull { it.optLong("fid") == fid }

    fun remove(s: Settings, fid: Long) = store(s, list(s).filter { it.optLong("fid") != fid })

    fun finished(e: JSONObject) = e.optLong("pos") >= e.optLong("dur") * 95 / 100

    /** a finished film or last episode leaves the list, a film only just opened does not get in */
    fun save(s: Settings, entry: JSONObject, last: Boolean) {
        val fid = entry.optLong("fid")
        val old = find(s, fid)
        val film = entry.optString("kind") == "movie"
        if (finished(entry) && (film || last)) { remove(s, fid); return }
        if (film && entry.optLong("pos") < 15 && old == null) return
        store(s, (listOf(entry) + list(s).filter { it.optLong("fid") != fid }).take(50))
    }
}

/** what the library hands to its player */
object VodNow {
    var item = JSONObject()
    var details = JSONObject()
    var episode = 0
    var position = 0L
}

fun timeText(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val x = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%d:%02d".format(m, x)
}
