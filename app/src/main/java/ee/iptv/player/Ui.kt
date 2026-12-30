package ee.iptv.player

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.TextView

data class Skin(val name: String, val bg: Int, val panel: Int, val accent: Int)

val SKINS = listOf(
    Skin("Прозрачный", 0xFF0E1218.toInt(), 0x161C26, 0xFFFFD45E.toInt()),
    Skin("Синий", 0xFF123A72.toInt(), 0x103870, 0xFF8FD0FF.toInt()),
    Skin("Зелёный", 0xFF12543A.toInt(), 0x125236, 0xFF9CF5BD.toInt()),
    Skin("Тёмно-зелёный", 0xFF08261B.toInt(), 0x08261B, 0xFF6FE3A5.toInt()),
    Skin("Тёмно-синий", 0xFF0B1632.toInt(), 0x0B1632, 0xFF9BBCFF.toInt()),
    Skin("Бордовый", 0xFF64162E.toInt(), 0x64162E, 0xFFFFC0CC.toInt()),
    Skin("Тёмно-бордовый", 0xFF300918.toInt(), 0x300918, 0xFFFF9DB0.toInt())
)

class Settings(context: Context) {
    val p = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    var skin: Int get() = p.getInt("skin", 4); set(v) = p.edit().putInt("skin", v).apply()
    var font: Int get() = p.getInt("font", 18); set(v) = p.edit().putInt("font", v).apply()
    var see: Int get() = p.getInt("see", 20); set(v) = p.edit().putInt("see", v).apply()
    var clock: Boolean get() = p.getBoolean("clock", true); set(v) = p.edit().putBoolean("clock", v).apply()
    var sort: Int get() = p.getInt("sort", 0); set(v) = p.edit().putInt("sort", v).apply()
    var afr: Boolean get() = p.getBoolean("afr", false); set(v) = p.edit().putBoolean("afr", v).apply()
    var software: Boolean get() = p.getBoolean("software", false); set(v) = p.edit().putBoolean("software", v).apply()
    var aspect: Int get() = p.getInt("aspect", 0); set(v) = p.edit().putInt("aspect", v).apply()
    var buffer: Int get() = p.getInt("buffer", 0); set(v) = p.edit().putInt("buffer", v).apply()
    var restart: Boolean get() = p.getBoolean("restart", true); set(v) = p.edit().putBoolean("restart", v).apply()
    /** empty means the built-in player, otherwise a package name */
    var external: String get() = p.getString("external", "")!!; set(v) = p.edit().putString("external", v).apply()
    var group: String get() = p.getString("group", "")!!; set(v) = p.edit().putString("group", v).apply()
    var last: String get() = p.getString("last", "")!!; set(v) = p.edit().putString("last", v).apply()
    var favorites: Set<String>
        get() = p.getStringSet("fav", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("fav", v).apply()

    fun toggleFavorite(url: String) { favorites = if (url in favorites) favorites - url else favorites + url }
    val colors get() = SKINS[skin.coerceIn(SKINS.indices)]
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.box(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(10).toFloat() }

/** background that lights up under the remote's focus or a finger */
fun Context.focusable(normal: Int, accent: Int) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), box(accent))
    addState(intArrayOf(android.R.attr.state_pressed), box(accent))
    addState(intArrayOf(), box(normal))
}

fun textColors(accented: Int = -1) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
    intArrayOf(0xFF08101C.toInt(), 0xFF08101C.toInt(), accented))

fun Context.button(label: String, s: Settings, active: Boolean = false, click: () -> Unit) = TextView(this).apply {
    text = label
    textSize = s.font.toFloat()
    gravity = Gravity.CENTER_VERTICAL
    isFocusable = true
    isClickable = true
    setPadding(dp(14), dp(10), dp(14), dp(10))
    background = focusable(if (active) s.colors.accent else 0x22FFFFFF, s.colors.accent)
    setTextColor(textColors(if (active) 0xFF08101C.toInt() else -1))
    setOnClickListener { click() }
}
