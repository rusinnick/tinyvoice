package local.tinyvoice;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** TinyASR through jni/engine.c. Models holds the downloading. */
final class Engine {
    private static boolean loaded;

    static { System.loadLibrary("tinyvoice"); }

    private static final int TRIM = 1600;       // 0.1 s at 16 kHz
    private static final String PREFS = "models", CHOSEN = "speech";

    private static native byte[] load(String dir, String speech, String listenFor);
    private static native byte[] run(float[] pcm);
    private static native void denoise(float[] pcm);
    private static native void unload();
    private static native byte[] check(String asr, String vad, String lid);
    /** The version of TinyASR, which decides which speech models can be used. */
    static native int version();

    /** The speech model in use: its file name, such as en-ru-uk.tzf. */
    static String selected(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CHOSEN, Models.DEFAULT);
    }

    static boolean ready(Context context) {
        return Models.ready(context.getFilesDir(), selected(context));
    }

    static synchronized void prepare(Context context) throws IOException {
        if (loaded) return;
        File dir = context.getFilesDir();
        String speech = selected(context);
        if (!Models.ready(dir, speech)) throw new IOException("the models are not downloaded yet");
        byte[] error = load(dir.getPath(), speech, listenFor(context, speech));
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
        loaded = true;
    }

    /**
     * Tries downloaded model files and, if they work, has them replace the ones in use, and makes `speech` the speech
     * model. Called from Models, after the files are downloaded.
     */
    static synchronized void install(Context context, String speech, File asr, File vad, File lid, Runnable rename)
            throws IOException {
        unload();               // first: the projector has little memory for two sets
        loaded = false;
        byte[] error = check(asr.getPath(), vad.getPath(), lid.getPath());
        if (error != null) {
            throw new IOException("the new models do not work: " + new String(error, StandardCharsets.UTF_8));
        }
        rename.run();
        choose(context, speech);
    }

    /** Makes a speech model that is already downloaded the one in use. */
    static synchronized void select(Context context, String speech) {
        unload();
        loaded = false;
        choose(context, speech);
    }

    /** The codes to pick the language from: the user's, else the model's default (see Models.defaultListen). */
    static String listenFor(Context context, String speech) {
        String saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("listen." + speech, null);
        return saved != null ? saved : Models.defaultListen(speech);
    }

    private static void choose(Context context, String speech) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(CHOSEN, speech).commit();
    }

    static Models.Installer installer(Context context) {
        return (speech, asr, vad, lid, rename) -> install(context, speech, asr, vad, lid, rename);
    }

    /** Returns {language, text}; both are empty if there was no speech. */
    static synchronized String[] recognize(short[] pcm, int length) throws IOException {
        if (!loaded) throw new IOException("the models are being replaced");
        float[] speech = normalize(pcm, length);
        if (speech.length == 0) return new String[] { "", "" };
        byte[] result = run(speech);
        if (result == null) throw new IOException("recognition failed");
        return new String(result, StandardCharsets.UTF_8).split("\n", 2);
    }

    /**
     * Where to start listening. The remote's mic begins with a loud click, which would keep the gain low, so the
     * first 0.1 s of sound is dropped.
     */
    static int afterClick(short[] pcm, int length) {
        int i = 0;
        while (i < length && Math.abs(pcm[i]) <= 1) i++;
        return Math.min(length, i + TRIM);
    }

    /** Where to stop listening: 0.1 s before the sound ends, which is where the button is let go. */
    static int beforeRelease(short[] pcm, int length) {
        int i = length;
        while (i > 0 && Math.abs(pcm[i - 1]) <= 1) i--;
        return Math.max(afterClick(pcm, length), i - TRIM);
    }

    /**
     * What the recognizer is given: the recording without the first and last 0.1 s of sound, with less hiss. The
     * remote's mic is very quiet, so the loud parts are brought up to half of full scale (at most 30 times).
     */
    static float[] normalize(short[] pcm, int length) {
        int from = afterClick(pcm, length);
        length = beforeRelease(pcm, length) - from;
        float[] x = new float[length], m = new float[length];
        for (int i = 0; i < length; i++) x[i] = pcm[from + i] / 32768f;
        denoise(x);
        for (int i = 0; i < length; i++) m[i] = Math.abs(x[i]);
        Arrays.sort(m);
        float loud = length == 0 ? 0 : m[(int) (length * 0.995)];
        float gain = loud > 0 ? Math.max(1, Math.min(30, 0.5f / loud)) : 1;
        for (int i = 0; i < length; i++) x[i] = Math.max(-1, Math.min(1, x[i] * gain));
        return x;
    }
}
