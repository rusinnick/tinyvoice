package local.tinyvoice;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * TinyASR through jni/engine.c. Several speech models can be enabled: the language is picked among all their languages,
 * and the model that has it is loaded. Models holds the downloading.
 */
final class Engine {
    static { System.loadLibrary("tinyvoice"); }

    private static final int TRIM = 1600;       // 0.1 s at 16 kHz
    private static final String PREFS = "models", ENABLED = "enabled";

    private static native byte[] load(String dir, String speech);
    private static native void unload();
    private static native byte[] check(String asr, String vad, String lid);
    private static native void denoise(float[] pcm);
    private static native byte[] names(String codes);
    private static native byte[] detect(float[] pcm, String names);
    private static native byte[] run(float[] pcm, String code);
    /** The version of TinyASR, which decides which speech models can be used. */
    static native int version();

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The speech model files the user enabled, in the order they were enabled. */
    static List<String> enabled(Context context) {
        List<String> files = new ArrayList<>();
        for (String file : prefs(context).getString(ENABLED, Models.DEFAULT).split(",")) {
            if (!file.isEmpty()) files.add(file);
        }
        return files;
    }

    /** The enabled speech models that are downloaded: what recognition can use. */
    static List<Models.Speech> usable(Context context) {
        return Models.usable(context.getFilesDir(), enabled(context), version());
    }

    static boolean ready(Context context) {
        return !usable(context).isEmpty();
    }

    static synchronized void setEnabled(Context context, String file, boolean on) {
        List<String> files = enabled(context);
        if (on && !files.contains(file)) files.add(file);
        if (!on) files.remove(file);
        prefs(context).edit().putString(ENABLED, String.join(",", files)).commit();
    }

    /** Loads the first usable model, so that the first recognition is not slow. */
    static synchronized void prepare(Context context) throws IOException {
        List<Models.Speech> usable = usable(context);
        if (usable.isEmpty()) throw new IOException("the models are not downloaded yet");
        byte[] error = load(context.getFilesDir().getPath(), usable.get(0).file);
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
    }

    /**
     * Tries a downloaded model file and, if it works, has it replace the ones in use and enables it. Called from Models,
     * after the files are downloaded.
     */
    static synchronized void install(Context context, String speech, File asr, File vad, File lid, Runnable rename)
            throws IOException {
        unload();               // first: the projector has little memory for two sets
        byte[] error = check(asr.getPath(), vad.getPath(), lid.getPath());
        if (error != null) {
            throw new IOException("the new models do not work: " + new String(error, StandardCharsets.UTF_8));
        }
        rename.run();
        setEnabled(context, speech, true);
    }

    static Models.Installer installer(Context context) {
        return (speech, asr, vad, lid, rename) -> install(context, speech, asr, vad, lid, rename);
    }

    /**
     * Returns {language, text}; both are empty if there was no speech. The language is picked among the languages of all
     * the usable models, and the model that has it is loaded if it is not already.
     */
    static synchronized String[] recognize(Context context, short[] pcm, int length) throws IOException {
        List<Models.Speech> usable = usable(context);
        if (usable.isEmpty()) throw new IOException("no speech model is ready");
        float[] speech = normalize(pcm, length);
        if (speech.length == 0) return new String[] { "", "" };

        StringBuilder codes = new StringBuilder();
        for (Models.Speech s : usable) {
            for (String code : s.codes) {
                if (codes.length() > 0) codes.append(',');
                codes.append(code);
            }
        }
        byte[] listed = names(codes.toString());
        if (listed == null) throw new IOException("cannot list the languages");
        String names = new String(listed, StandardCharsets.UTF_8);
        String picked;
        if (names.isEmpty()) {
            picked = usable.get(0).codes.get(0);               // tinylid knows none of them: the first language
        } else if (!names.contains(",")) {
            picked = names;                                    // only one language: nothing to choose
        } else {
            byte[] heard = detect(speech, names);
            if (heard == null) throw new IOException("language detection failed");
            picked = new String(heard, StandardCharsets.UTF_8);
            if (picked.isEmpty()) return new String[] { "", "" };
        }

        String[] where = Models.locate(usable, picked);
        if (where == null) throw new IOException("no speech model has " + picked);
        byte[] error = load(context.getFilesDir().getPath(), where[0]);
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
        byte[] text = run(speech, where[1]);
        if (text == null) throw new IOException("recognition failed");
        return new String[] { where[1], new String(text, StandardCharsets.UTF_8) };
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
