package local.voicebutton;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** A panel over the current app: listens while the mic button is held, then searches SmartTube. */
public class ListenActivity extends Activity implements RecognitionListener {
    static final String LISTEN = "local.voicebutton.LISTEN";
    static final String TAG = "VoiceButton";
    static final String TARGET = "org.smarttube.stable";
    static final long GIVE_UP_MS = 120000, MESSAGE_MS = 3500;
    static ListenActivity current;

    private enum State { IDLE, LISTENING, WORKING }

    private final Handler handler = new Handler();
    private State state = State.IDLE;
    private TextView text;
    private SpeechRecognizer recognizer;
    private long workingSince;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        current = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        text = new TextView(this);
        text.setTextSize(30);
        text.setTextColor(Color.WHITE);
        text.setGravity(Gravity.CENTER);
        text.setPadding(70, 40, 70, 40);
        GradientDrawable back = new GradientDrawable();
        back.setColor(0xEE202124);
        back.setCornerRadius(40);
        text.setBackground(back);
        FrameLayout frame = new FrameLayout(this);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = 90;
        frame.addView(text, p);
        setContentView(frame);
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) { handle(intent); }

    private void handle(Intent intent) {
        if (!LISTEN.equals(intent.getAction())) {
            message("Hold the mic button on the remote and speak");
            return;
        }
        if (state != State.IDLE) return;    // still working on the last phrase; Back cancels it
        handler.removeCallbacksAndMessages(null);
        state = State.LISTENING;
        text.setText("Listening…");
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH));
        if (!KeyService.held) released();   // let go before this screen opened
    }

    /** The mic button was let go. */
    void released() {
        if (state != State.LISTENING) return;
        recognizer.stopListening();
        working();
    }

    private void working() {
        if (state == State.WORKING) return;
        state = State.WORKING;
        workingSince = SystemClock.elapsedRealtime();
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long ms = SystemClock.elapsedRealtime() - workingSince;
            if (ms >= GIVE_UP_MS) { message("I didn't catch that. Please try again"); return; }
            text.setText("Working it out… " + ms / 1000 + " s");
            handler.postDelayed(this, 500);
        }
    };

    private void stop() {
        handler.removeCallbacksAndMessages(null);
        state = State.IDLE;
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
    }

    private void message(String s) {
        stop();
        text.setText(s);
        handler.postDelayed(new Runnable() { @Override public void run() { finish(); } }, MESSAGE_MS);
    }

    @Override public void onResults(Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        // Recognizers write sentences: drop the full stop, and notes such as [BLANK_AUDIO] or (music).
        String said = list == null || list.isEmpty() ? "" : list.get(0)
                .replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)", " ").trim().replaceAll("[.,!?…\\s]+$", "");
        Log.i(TAG, "heard after " + (SystemClock.elapsedRealtime() - workingSince) + " ms");
        if (said.isEmpty()) { message("I didn't catch that. Please try again"); return; }
        search(said);
    }

    private void search(String said) {
        stop();
        text.setText("Searching: " + said);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results")
                    .buildUpon().appendQueryParameter("search_query", said).build())
                    .setPackage(TARGET).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            handler.postDelayed(new Runnable() { @Override public void run() { finish(); } }, 1200);
        } catch (ActivityNotFoundException e) {
            message("SmartTube is not installed");
        }
    }

    @Override public void onError(int code) {
        Log.w(TAG, "speech error " + code);
        if (code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || code == SpeechRecognizer.ERROR_NO_MATCH
                || code == SpeechRecognizer.ERROR_CLIENT) {
            message("I didn't hear anything. Hold the button while you speak");
        } else {
            message("Speech recognition failed (error " + code + ")");
        }
    }

    @Override protected void onStop() { super.onStop(); if (!isFinishing()) finish(); }
    @Override protected void onDestroy() { stop(); if (current == this) current = null; super.onDestroy(); }

    @Override public void onEndOfSpeech() { }
    @Override public void onReadyForSpeech(Bundle b) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float v) { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onPartialResults(Bundle b) { }
    @Override public void onEvent(int type, Bundle b) { }
}
