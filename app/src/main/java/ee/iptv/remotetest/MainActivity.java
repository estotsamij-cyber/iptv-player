package ee.iptv.remotetest;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private TextView log;
    private SpeechRecognizer recognizer;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 32, 48, 32);
        add(root, "1) Сказать: внутри приложения", this::listenInside);
        add(root, "2) Сказать: системное окно", this::listenSystem);
        log = new TextView(this);
        log.setTextSize(20);
        root.addView(log);
        setContentView(root);
        say("Жми МИКРОФОН, потом ЛУПУ. Потом кнопки 1 и 2.");
        say("Распознавание речи на устройстве: " + (SpeechRecognizer.isRecognitionAvailable(this) ? "есть" : "нет"));
    }

    private void add(LinearLayout root, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    // newest line first, so it is always on screen
    private void say(String line) { log.setText(line + "\n" + log.getText()); }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0)
            say("Кнопка: " + KeyEvent.keyCodeToString(e.getKeyCode()) + " (" + e.getKeyCode() + ", scan " + e.getScanCode() + ")");
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean onSearchRequested() { say("Система просит открыть ПОИСК"); return true; }

    @Override protected void onPause() { super.onPause(); say("Приложение перекрыли (ассистент или другое окно)"); }

    private Intent speech() {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
    }

    private void listenInside() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            say("Разреши микрофон и нажми кнопку 1 ещё раз");
            return;
        }
        try {
            if (recognizer != null) recognizer.destroy();
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle b) { say("1: слушаю, говори"); }
                public void onResults(Bundle b) { show("1", b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)); }
                public void onError(int code) { say("1: ошибка " + code); }
                public void onBeginningOfSpeech() {}
                public void onRmsChanged(float v) {}
                public void onBufferReceived(byte[] b) {}
                public void onEndOfSpeech() {}
                public void onPartialResults(Bundle b) {}
                public void onEvent(int t, Bundle b) {}
            });
            recognizer.startListening(speech());
        } catch (Exception e) { say("1: не вышло: " + e); }
    }

    private void listenSystem() {
        try { startActivityForResult(speech(), 2); }
        catch (Exception e) { say("2: системного окна нет"); }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        if (req != 2) return;
        show("2", data == null ? null : data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS));
    }

    private void show(String n, ArrayList<String> words) {
        say(n + ": " + (words == null || words.isEmpty() ? "ничего не распознано" : "услышала «" + words.get(0) + "»"));
    }

    @Override protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        super.onDestroy();
    }
}
