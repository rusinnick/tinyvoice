package local.tinyvoice;

import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Records until told to stop (or the remote stops sending sound), then recognizes the whole phrase. */
public class TinyRecognitionService extends RecognitionService {
    static final String TAG = "TinyVoice";
    static final int RATE = 16000, FRAME = RATE / 20;               // 50 ms
    static final int MAX = RATE * 20, TAIL = RATE * 3 / 10;         // 20 s; 0.3 s after "stop"
    static final int RELEASED = RATE * 8 / 10, NO_SOUND = RATE * 8; // for apps that never say "stop"
    static final int HINT = RATE * 7 / 10;                          // silence before we ask for the button

    private static final String START = "start by ";                  // begins a recognition in the log
    private static final int LOGGED = 5;                            // recognitions kept there

    // Extra results, for the test screen.
    static final String LANGUAGE = "language", LANGUAGE_RATING = "language_rating", RECORDED_MS = "recorded_ms", DECODE_MS = "decode_ms";
    static final String TEST_RECORDING = "test_recording";
    private static volatile short[] lastTestRecording;

    static short[] testRecording() {
        short[] recording = lastTestRecording;
        return recording == null ? new short[0] : recording.clone();
    }

    static boolean hasTestRecording() {
        return lastTestRecording != null;
    }

    static void clearTestRecording() {
        lastTestRecording = null;
    }

    private static final class Session {
        volatile boolean stop, cancelled;
    }

    private Session current;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Toast hint;                                             // main thread only

    @Override public void onCreate() {
        super.onCreate();
        File external = getExternalFilesDir(null);
        if (external != null) {
            File oldRecording = new File(external, "last.wav");
            if (oldRecording.exists() && !oldRecording.delete()) Log.w(TAG, "cannot delete old recording");
        }
        if (!Engine.ready(this)) return;
        new Thread(() -> {
            try { Engine.prepare(this); } catch (Throwable e) { Log.e(TAG, "cannot load the models", e); }
        }).start();
    }

    @Override protected void onStartListening(Intent intent, Callback callback) {
        cancel();
        Session session = current = new Session();
        boolean ours = callback.getCallingUid() == Process.myUid();    // our panel shows the hint itself
        boolean keepForTestScreen = ours && intent.getBooleanExtra(TEST_RECORDING, false);
        if (keepForTestScreen) clearTestRecording();
        note(START + getPackageManager().getNameForUid(callback.getCallingUid()));
        if (!Engine.ready(this)) { noModels(callback, ours); return; }
        new Thread(() -> listen(session, callback, ours, keepForTestScreen)).start();
    }

    @Override protected void onStopListening(Callback callback) {
        note("app says stop");
        if (current != null) current.stop = true;
    }

    @Override protected void onCancel(Callback callback) {
        note("app cancels");
        cancel();
    }

    @Override public void onDestroy() {
        cancel();
        super.onDestroy();
    }

    /** Nothing to recognize with until the user downloads the speech model. */
    private void noModels(Callback callback, boolean ours) {
        note("models missing");
        if (!ours) Toast.makeText(this, "Open Tiny Voice to download the speech models", Toast.LENGTH_LONG).show();
        try { callback.error(SpeechRecognizer.ERROR_NETWORK); } catch (RemoteException ignored) { }
    }

    private void cancel() {
        if (current != null) current.cancelled = current.stop = true;
        current = null;
    }

    private void listen(Session session, Callback callback, boolean ours, boolean keepForTestScreen) {
        try {
            short[] pcm = new short[MAX];
            int length = record(session, callback, pcm, ours);
            if (length < 0) { note("cannot use the mic"); callback.error(SpeechRecognizer.ERROR_AUDIO); return; }
            if (keepForTestScreen && !session.cancelled) {
                lastTestRecording = java.util.Arrays.copyOf(pcm, length);
            }
            note("recorded " + length * 1000L / RATE + " ms" + (session.cancelled ? ", cancelled" : ""));
            if (session.cancelled) return;
            // Only now: some apps (Lampa) give up 4 s after this unless they get partial results.
            callback.beginningOfSpeech();
            callback.endOfSpeech();
            long start = SystemClock.elapsedRealtime();
            Engine.prepare(this);
            Engine.Result result = Engine.recognize(this, pcm, length);
            long took = SystemClock.elapsedRealtime() - start;
            note("language " + result.language + ", " + took + " ms: [" + result.text + "]");
            if (session.cancelled) return;
            if (trim(result.text).isEmpty()) { callback.error(SpeechRecognizer.ERROR_NO_MATCH); return; }
            Bundle bundle = new Bundle();
            bundle.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,
                    new ArrayList<>(Collections.singletonList(trim(result.text))));
            bundle.putString(LANGUAGE, result.language);
            if (!Float.isNaN(result.languageRating)) bundle.putFloat(LANGUAGE_RATING, result.languageRating);
            bundle.putLong(RECORDED_MS, length * 1000L / RATE);
            bundle.putLong(DECODE_MS, took);
            callback.results(bundle);
        } catch (RemoteException e) {
            Log.w(TAG, "the app that asked has gone", e);
        } catch (Throwable e) {
            Log.e(TAG, "recognition failed", e);
            try { callback.error(SpeechRecognizer.ERROR_CLIENT); } catch (RemoteException ignored) { }
        }
    }

    /** Fills pcm and returns the number of samples, or -1 if the mic cannot be used. */
    private int record(Session session, Callback callback, short[] pcm, boolean ours) throws RemoteException {
        // The remote sends sound only once its mic button is pressed; until then this reads silence.
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord mic = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2));
        try {
            if (mic.getState() != AudioRecord.STATE_INITIALIZED) return -1;
            mic.startRecording();
            callback.readyForSpeech(new Bundle());
            int length = 0, stopAt = MAX, lastSound = 0;
            boolean hinted = ours;
            while (length < stopAt && !session.cancelled) {
                int n = mic.read(pcm, length, Math.min(FRAME, MAX - length));
                if (n <= 0) return -1;
                // While its mic button is not pressed, the remote gives exact silence.
                for (int i = length; i < length + n; i++) {
                    if (Math.abs(pcm[i]) > 1) lastSound = i + 1;
                }
                callback.rmsChanged(level(pcm, length, n));
                length += n;
                if (lastSound > 0) hideHint();
                else if (!hinted && length >= HINT) { showHint(); hinted = true; }
                if (session.stop) stopAt = Math.min(stopAt, length + TAIL);
                else if (lastSound > 0 ? length - lastSound > RELEASED : length > NO_SOUND) break;
            }
            return length;
        } finally {
            hideHint();
            mic.release();
        }
    }

    /** For apps' mic animations, about 0 (quiet) to 10 (loud), scaled to the remote's quiet mic. */
    private static float level(short[] pcm, int from, int n) {
        double sum = 0;
        for (int i = from; i < from + n; i++) sum += pcm[i] * pcm[i];
        double db = 10 * Math.log10(sum / n + 1e-9);
        return (float) Math.max(-2, Math.min(10, (db - 35) / 3));
    }

    /** Without the final period, which would spoil a title search. */
    static String trim(String text) {
        return text.replaceAll("[.\u2026\\s]+$", "");
    }

    private void showHint() {
        main.post(() -> {
            hint = Toast.makeText(this, "Hold the mic button on the remote and speak", Toast.LENGTH_LONG);
            hint.show();
        });
    }

    private void hideHint() {
        main.post(() -> {
            if (hint != null) hint.cancel();
            hint = null;
        });
    }

    /** The last few recognitions in log.txt: this projector has no system log. */
    private synchronized void note(String line) {
        Log.i(TAG, line);
        File file = new File(getExternalFilesDir(null), "log.txt");
        try {
            if (line.startsWith(START) && file.exists()) keepLast(file, LOGGED - 1);
        } catch (IOException e) {
            Log.w(TAG, "cannot shorten the log", e);
        }
        try (FileWriter out = new FileWriter(file, true)) {
            out.write(new SimpleDateFormat("HH:mm:ss.SSS ", Locale.US).format(new Date()) + line + "\n");
        } catch (IOException e) {
            Log.w(TAG, "cannot write the log", e);
        }
    }

    /** Drops all but the last {@code count} recognitions from the log. */
    private static void keepLast(File file, int count) throws IOException {
        List<String> lines = Files.readAllLines(file.toPath());
        int from = lines.size();
        while (from > 0 && count > 0) {
            if (lines.get(--from).contains(" " + START)) count--;
        }
        if (from > 0) Files.write(file.toPath(), lines.subList(from, lines.size()));
    }

}
