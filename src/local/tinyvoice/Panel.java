package local.tinyvoice;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared text UI and speech recognizer for the app-triggered screen and remote-mic panel. */
abstract class Panel extends Activity implements RecognitionListener {
    static final String HOLD = "Hold the mic button on the remote and speak";

    protected TextView text;
    protected LinearLayout box;           // the text container
    protected SpeechRecognizer recognizer;
    private FrameLayout frame;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        text = new TextView(this);
        text.setTextSize(30);
        text.setTextColor(Color.WHITE);
        text.setGravity(Gravity.CENTER);
        GradientDrawable back = new GradientDrawable();
        back.setColor(0xEE202124);
        back.setCornerRadius(40);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(70, 40, 70, 40);
        box.setBackground(back);
        box.addView(text);
        frame = new FrameLayout(this);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = 90;
        frame.addView(box, p);
        setContentView(frame);
    }

    /** Turns this panel into an opaque, full-screen recognition UI. */
    protected void showFullScreen() {
        frame.setBackgroundColor(0xFF202124);
        box.setBackgroundColor(Color.TRANSPARENT);
        box.setGravity(Gravity.CENTER);
        box.setPadding(48, 48, 48, 48);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) box.getLayoutParams();
        p.width = FrameLayout.LayoutParams.MATCH_PARENT;
        p.height = FrameLayout.LayoutParams.MATCH_PARENT;
        p.gravity = Gravity.CENTER;
        p.bottomMargin = 0;
        box.setLayoutParams(p);
    }

    /** Starts recording with our own service, whichever one the system uses. */
    protected void listen() {
        listen(false);
    }

    protected void listen(boolean keepForTestScreen) {
        recognizer = SpeechRecognizer.createSpeechRecognizer(this,
                new ComponentName(this, TinyRecognitionService.class));
        recognizer.setRecognitionListener(this);
        Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        if (keepForTestScreen) request.putExtra(TinyRecognitionService.TEST_RECORDING, true);
        recognizer.startListening(request);
    }

    protected void release() {
        if (recognizer != null) { recognizer.destroy(); recognizer = null; }
    }

    @Override protected void onDestroy() { release(); super.onDestroy(); }

    @Override public void onReadyForSpeech(Bundle b) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onEndOfSpeech() { }
    @Override public void onRmsChanged(float v) { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onPartialResults(Bundle b) { }
    @Override public void onEvent(int type, Bundle b) { }
}
