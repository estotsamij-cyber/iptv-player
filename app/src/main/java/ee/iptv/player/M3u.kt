package ee.iptv.player

data class Channel(val name: String, val group: String, val url: String, val logo: String = "")

object M3u {
    private val groupAttr = Regex("group-title=\"([^\"]*)\"")

    private val logoAttr = Regex("tvg-logo=\"([^\"]*)\"")

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name = ""
        var group = ""
        var logo = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF")
            when {
                line.startsWith("#EXTINF") -> {
                    group = groupAttr.find(line)?.groupValues?.get(1) ?: ""
                    logo = logoAttr.find(line)?.groupValues?.get(1) ?: ""
                    // the name follows the first comma outside quotes
                    var quoted = false
                    var cut = -1
                    for (i in line.indices) {
                        if (line[i] == '"') quoted = !quoted
                        else if (line[i] == ',' && !quoted) { cut = i; break }
                    }
                    name = if (cut >= 0) line.substring(cut + 1).trim() else ""
                }
                line.startsWith("#EXTGRP:") -> group = line.substringAfter(':').trim()
                line.isEmpty() || line.startsWith("#") -> {}
                else -> {
                    out.add(Channel(name.ifEmpty { "Канал ${out.size + 1}" }, group.ifEmpty { "Без категории" }, line, logo))
                    name = ""
                    group = ""
                    logo = ""
                }
            }
        }
        return out
    }
}
