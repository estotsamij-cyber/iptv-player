package ee.iptv.player

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.app.Activity
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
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

/** picture formats, in the order the button steps through them */
val ASPECTS = listOf("Вписать", "Растянуть", "Обрезать", "16:9", "4:3")

class Settings(context: Context) {
    val p = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    var skin: Int get() = p.getInt("skin", 4); set(v) = p.edit().putInt("skin", v).apply()
    var font: Int get() = p.getInt("font", 18); set(v) = p.edit().putInt("font", v).apply()
    var see: Int get() = p.getInt("see", 20); set(v) = p.edit().putInt("see", v).apply()
    var clock: Boolean get() = p.getBoolean("clock", true); set(v) = p.edit().putBoolean("clock", v).apply()
    /** seconds skipped by a double tap or one press on the seek bar */
    var step: Int get() = p.getInt("step", 10); set(v) = p.edit().putInt("step", v).apply()
    /** leaving the player: 0 small window, 1 sound only, 2 stop */
    var away: Int get() = p.getInt("away", 0); set(v) = p.edit().putInt("away", v).apply()
    var sort: Int get() = p.getInt("sort", 0); set(v) = p.edit().putInt("sort", v).apply()
    var afr: Boolean get() = p.getBoolean("afr", false); set(v) = p.edit().putBoolean("afr", v).apply()
    /** Dolby goes to the TV untouched, where its volume often cannot be set from the box */
    var direct: Boolean get() = p.getBoolean("direct", false); set(v) = p.edit().putBoolean("direct", v).apply()
    /** "portal::[key]https://…", the media library; empty when there is none */
    var portal: String get() = p.getString("portal", "")!!; set(v) = p.edit().putString("portal", v).apply()
    var quality: String get() = p.getString("mq", "best")!!; set(v) = p.edit().putString("mq", v).apply()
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

fun Context.box(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }

/** background that lights up under the remote's focus or a finger */
fun Context.focusable(normal: Int, accent: Int) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), box(accent))
    addState(intArrayOf(android.R.attr.state_pressed), box(accent))
    addState(intArrayOf(), box(normal))
}

fun textColors(accented: Int = -1) = ColorStateList(
    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
    intArrayOf(0xFF08101C.toInt(), 0xFF08101C.toInt(), accented))

fun Context.background(s: Settings) = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(lighten(s.colors.bg, 0.12f), s.colors.bg, lighten(s.colors.bg, -0.45f)))

fun lighten(c: Int, by: Float): Int {
    fun ch(v: Int) = (if (by >= 0) v + (255 - v) * by else v * (1 + by)).toInt()
    return Color.rgb(ch(Color.red(c)), ch(Color.green(c)), ch(Color.blue(c)))
}

/** grows a little while focused or pressed, so the remote cursor is easy to follow */
fun View.lively(scale: Float = 1.04f) {
    val animator = StateListAnimator()
    fun to(v: Float) = AnimatorSet().apply {
        playTogether(ObjectAnimator.ofFloat(this@lively, "scaleX", v), ObjectAnimator.ofFloat(this@lively, "scaleY", v))
        duration = 140
    }
    animator.addState(intArrayOf(android.R.attr.state_pressed), to(0.97f))
    animator.addState(intArrayOf(android.R.attr.state_focused), to(scale))
    animator.addState(intArrayOf(), to(1f))
    stateListAnimator = animator
}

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
    lively()
}

/** the picture goes under the front camera too, with no black strip beside it */
fun Activity.underCamera() {
    if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
}

/** panels and lists keep away from the camera hole; call after the view has its layout params */
fun View.clearOfCamera() {
    if (Build.VERSION.SDK_INT < 28) return
    val start = layoutParams as ViewGroup.MarginLayoutParams
    val left = start.leftMargin
    val right = start.rightMargin
    setOnApplyWindowInsetsListener { v, insets ->
        val p = v.layoutParams as ViewGroup.MarginLayoutParams
        p.leftMargin = left + (insets.displayCutout?.safeInsetLeft ?: 0)
        p.rightMargin = right + (insets.displayCutout?.safeInsetRight ?: 0)
        v.layoutParams = p
        insets
    }
    post { requestApplyInsets() }
}

/** hides the system bars and lays the window out over the whole screen, camera side included */
@Suppress("DEPRECATION")
fun Activity.fullScreen() {
    // without this the content stays beside the camera and the bare window background shows there
    window.setBackgroundDrawable(ColorDrawable(0xFF000000.toInt()))
    if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
}
