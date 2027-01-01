package local.tinyvoice;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

/** For apps whose mic button asks Android to listen for them: a full-screen UI that returns text to the app. */
public class RecognizeActivity extends Panel {
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        showFullScreen();
        text.setText(HOLD);
        listen();
    }

    @Override public void onResults(Bundle b) {
        setResult(RESULT_OK, new Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS,
                b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)));
        finish();
    }

    @Override public void onError(int code) {
        text.setText(code == SpeechRecognizer.ERROR_NETWORK
                ? "Open Tiny Voice to download the speech models" : "I didn't hear anything");
        new Handler().postDelayed(this::finish, 2500);
    }

    @Override public void onEndOfSpeech() { text.setText("Working it out…"); }
    @Override protected void onStop() { super.onStop(); finish(); }
}
