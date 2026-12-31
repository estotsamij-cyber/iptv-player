package ee.iptv.player

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/** the magnifier button on the remote: a small banner over the screen listens and hands the words back */
fun Activity.voiceKey(e: KeyEvent, heard: (String) -> Unit): Boolean {
    if (e.keyCode != KeyEvent.KEYCODE_SEARCH) return false
    if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) listen(heard)
    return true
}

private fun Activity.listen(heard: (String) -> Unit) {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
        Toast.makeText(this, "Разреши микрофон и нажми лупу ещё раз", Toast.LENGTH_LONG).show()
        return
    }
    if (!SpeechRecognizer.isRecognitionAvailable(this)) {
        Toast.makeText(this, "На этом устройстве нет распознавания речи", Toast.LENGTH_LONG).show()
        return
    }
    val s = Settings(this)
    val label = TextView(this).apply {
        textSize = (s.font + 4).toFloat(); setTextColor(-1); gravity = Gravity.CENTER
        background = box((0xF2 shl 24) or s.colors.panel)
        setPadding(dp(28), dp(16), dp(28), dp(16))
    }
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setContentView(label)
    var recognizer: SpeechRecognizer? = null
    val close = Runnable { if (dialog.isShowing && !isDestroyed) dialog.dismiss() }
    fun start() {
        label.removeCallbacks(close)
        label.text = "🎤  Слушаю…"
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle) {
                    val text = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    if (text.isEmpty()) { onError(SpeechRecognizer.ERROR_NO_MATCH); return }
                    if (!dialog.isShowing || isDestroyed) return
                    dialog.dismiss()
                    heard(text)
                }
                override fun onPartialResults(b: Bundle) {
                    b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf { it.isNotEmpty() }?.let { label.text = "🎤  " + it }
                }
                override fun onError(error: Int) {
                    label.text = "Не расслышала. Нажми лупу ещё раз"
                    label.postDelayed(close, 4000)
                }
                override fun onReadyForSpeech(b: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(type: Int, b: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        }
    }
    dialog.setOnKeyListener { _, code, e ->
        if (code != KeyEvent.KEYCODE_SEARCH) false
        else { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) start(); true }
    }
    dialog.setOnDismissListener { label.removeCallbacks(close); recognizer?.destroy(); recognizer = null }
    dialog.show()
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setGravity(Gravity.TOP)
        attributes = attributes.apply { y = dp(24) }
    }
    start()
}

/** results of a spoken search in the programme guide, laid over whatever is on screen */
fun Activity.voiceSearch(text: String) {
    startActivity(Intent(this, VoiceResultsActivity::class.java).putExtra("query", text)
        .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION))
}
