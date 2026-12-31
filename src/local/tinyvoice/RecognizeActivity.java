package local.tinyvoice;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

/** For apps whose mic button asks Android to listen for them: a panel that returns the text to the app. */
public class RecognizeActivity extends Activity implements RecognitionListener {
    private TextView text;
    private SpeechRecognizer recognizer;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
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
        text.setText("Hold the mic button on the remote and speak");
        recognizer = SpeechRecognizer.createSpeechRecognizer(this,
                new ComponentName(this, TinyRecognitionService.class));
        recognizer.setRecognitionListener(this);
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH));
    }

    @Override public void onResults(Bundle b) {
        setResult(RESULT_OK, new Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS,
                b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)));
        finish();
    }

    @Override public void onError(int code) {
        text.setText("I didn't hear anything");
        new Handler().postDelayed(this::finish, 2500);
    }

    @Override public void onEndOfSpeech() { text.setText("Working it out…"); }
    @Override public void onBeginningOfSpeech() { }

    @Override protected void onStop() { super.onStop(); finish(); }
    @Override protected void onDestroy() { recognizer.destroy(); super.onDestroy(); }

    @Override public void onReadyForSpeech(Bundle b) { }
    @Override public void onRmsChanged(float v) { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onPartialResults(Bundle b) { }
    @Override public void onEvent(int type, Bundle b) { }
}
