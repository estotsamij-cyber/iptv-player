package ee.iptv.player

data class Channel(
    val name: String, val group: String, val url: String, val logo: String = "",
    val tvgId: String = "", val days: Int = 0, val catchup: String = "", val source: String = ""
)

object M3u {
    private fun attr(line: String, key: String) = Regex("(?:^|\\s)$key=\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: ""

    /** the programme guide address from the playlist header */
    fun epgUrl(text: String): String {
        val head = text.lineSequence().firstOrNull { it.contains("#EXTM3U") } ?: return ""
        return attr(head, "url-tvg").ifEmpty { attr(head, "x-tvg-url") }.substringBefore(',').trim()
    }

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var head = ""
        var info = ""
        var group = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF")
            when {
                line.startsWith("#EXTM3U") -> head = line
                line.startsWith("#EXTINF") -> { info = line; group = attr(line, "group-title") }
                line.startsWith("#EXTGRP:") -> group = line.substringAfter(':').trim()
                line.isEmpty() || line.startsWith("#") -> {}
                else -> {
                    // the name follows the first comma outside quotes
                    var quoted = false
                    var cut = -1
                    for (i in info.indices) {
                        if (info[i] == '"') quoted = !quoted
                        else if (info[i] == ',' && !quoted) { cut = i; break }
                    }
                    val name = if (cut >= 0) info.substring(cut + 1).trim() else ""
                    fun any(vararg keys: String) = keys.map { attr(info, it) }.firstOrNull { it.isNotEmpty() }
                        ?: keys.map { attr(head, it) }.firstOrNull { it.isNotEmpty() } ?: ""
                    out.add(Channel(
                        name.ifEmpty { "Канал ${out.size + 1}" }, group.ifEmpty { "Без категории" }, line,
                        attr(info, "tvg-logo"), attr(info, "tvg-id"),
                        any("tvg-rec", "catchup-days", "timeshift").toIntOrNull() ?: 0,
                        any("catchup", "catchup-type"), any("catchup-source")))
                    info = ""
                    group = ""
                }
            }
        }
        return out
    }

    fun archiveUrl(c: Channel, start: Long, now: Long, duration: Long): String {
        if (c.source.isNotEmpty()) {
            var t = c.source
            val values = mapOf("start" to start, "utc" to start, "timestamp" to now, "lutc" to now,
                "offset" to now - start, "duration" to duration, "end" to start + duration, "utcend" to start + duration)
            for ((k, v) in values) t = t.replace("\${$k}", "$v").replace("{$k}", "$v")
            return if (c.catchup == "append") c.url + t else t
        }
        if (c.catchup.startsWith("flussonic") || c.catchup == "fs")
            return c.url.replace(Regex("/(index|video|mpegts)(\\.m3u8)?(?=\\?|$)"), "/index-$start-$duration.m3u8")
        return c.url + (if ('?' in c.url) "&" else "?") + "utc=$start&lutc=$now"
    }
}
