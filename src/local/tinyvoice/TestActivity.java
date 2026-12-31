package local.tinyvoice;

import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.speech.SpeechRecognizer;
import android.view.KeyEvent;
import android.widget.Button;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.Locale;

/** The home screen icon: hold the remote's mic button and see what gets recognized, without any other app. */
public class TestActivity extends Panel {
    static volatile boolean inFront;    // KeyService leaves the mic button to us then
    private static final int KEPT = 5;

    private final LinkedList<String> history = new LinkedList<>();
    private boolean busy;
    private final Handler handler = new Handler();

    private Button update;

    /** Follows a download or update until it ends. */
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            boolean running = Models.running(), ready = Models.ready(getFilesDir());
            update.setEnabled(!running);
            update.setText(ready ? "Update models" : "Download models (39 MB)");
            if (running) {
                show(Models.percent() < 100 ? "Downloading speech models… " + Models.percent() + "%" : "Checking the models…");
                handler.postDelayed(this, 500);
            } else {
                String ended = Models.result(), next = ready ? HOLD : "The speech models are not downloaded";
                show(ended == null ? next : ended + "\n" + next);
            }
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        update = new Button(this);
        update.setTextSize(22);
        update.setOnClickListener(v -> {
            release();
            busy = false;
            Models.start(getFilesDir(), Engine::install);
            progress.run();
        });
        box.addView(update, -2, -2);
        update.requestFocus();
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { android.Manifest.permission.RECORD_AUDIO }, 0);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        inFront = true;
        progress.run();
    }

    @Override protected void onPause() {
        inFront = false;
        handler.removeCallbacks(progress);
        release();
        busy = false;
        show(HOLD);
        super.onPause();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code != KeyService.MIC_KEY) return super.onKeyDown(code, e);
        if (e.getRepeatCount() == 0 && !busy && !Models.running() && Models.ready(getFilesDir())) {
            busy = true;
            release();
            show("Listening…");
            listen();
        }
        return true;
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (code != KeyService.MIC_KEY) return super.onKeyUp(code, e);
        if (busy && recognizer != null) recognizer.stopListening();
        return true;
    }

    @Override public void onEndOfSpeech() { show("Working it out…"); }

    @Override public void onResults(Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        done(String.format(Locale.US, "%s   [%s, %.1f s recorded, %.1f s to recognize]",
                list == null || list.isEmpty() ? "" : list.get(0), b.getString(TinyRecognitionService.LANGUAGE),
                b.getLong(TinyRecognitionService.RECORDED_MS) / 1000.0,
                b.getLong(TinyRecognitionService.DECODE_MS) / 1000.0));
    }

    @Override public void onError(int code) {
        done(code == SpeechRecognizer.ERROR_NO_MATCH ? "(no text recognized)" : "(error " + code + ")");
    }

    private void done(String line) {
        busy = false;
        history.addFirst(line);
        if (history.size() > KEPT) history.removeLast();
        show(HOLD);
    }

    /** The current state, and under it the latest results, newest first. */
    private void show(String state) {
        StringBuilder s = new StringBuilder(state);
        if (!history.isEmpty()) s.append('\n');
        for (String line : history) s.append('\n').append(line);
        text.setText(s);
    }
}
