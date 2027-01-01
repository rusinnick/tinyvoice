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
 * TinyASR through jni/engine.c. Enabled languages are detected, then the model file for the selected language is loaded.
 * Models holds the downloading.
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
    private static native byte[] detect(float[] pcm, String names, float[] rating);
    private static native byte[] run(float[] pcm, String code);
    /** The version of TinyASR, which decides which speech models can be used. */
    static native int version();

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The languages the user enabled, in the order they were enabled. */
    static synchronized List<String> enabled(Context context) {
        List<String> selected = new ArrayList<>();
        List<String> oldFiles = new ArrayList<>();
        for (String value : prefs(context).getString(ENABLED, Models.DEFAULT).split(",")) {
            if (value.isEmpty()) continue;
            if (value.endsWith(".tzf")) oldFiles.add(value);
            else if (!selected.contains(value)) selected.add(value);
        }
        if (!oldFiles.isEmpty()) {
            List<String> migrated = Models.languagesForFiles(context.getFilesDir(), oldFiles, version());
            for (String code : migrated) if (!selected.contains(code)) selected.add(code);
            if (!migrated.isEmpty()) prefs(context).edit().putString(ENABLED, String.join(",", selected)).commit();
        }
        return selected;
    }

    /** The enabled languages whose model files are downloaded: what recognition can use. */
    static List<Models.Speech> usable(Context context) {
        return Models.usable(context.getFilesDir(), enabled(context), version());
    }

    static boolean ready(Context context) {
        return !usable(context).isEmpty();
    }

    static synchronized void setLanguage(Context context, String language, boolean on) {
        List<String> languages = enabled(context);
        if (on && !languages.contains(language)) languages.add(language);
        if (!on) languages.remove(language);
        prefs(context).edit().putString(ENABLED, String.join(",", languages)).commit();
    }

    static synchronized void disable(Context context, String language) {
        unload();
        setLanguage(context, language, false);
    }

    /** Loads the first usable model, so that the first recognition is not slow. */
    static synchronized void prepare(Context context) throws IOException {
        List<Models.Speech> usable = usable(context);
        if (usable.isEmpty()) throw new IOException("the models are not downloaded yet");
        byte[] error = load(context.getFilesDir().getPath(), usable.get(0).file);
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
    }

    /**
     * Tries a downloaded model file and, if it works, replaces it and enables the requested languages.
     * Called from Models after the files are downloaded.
     */
    static synchronized void install(Context context, String speech, File asr, File vad, File lid, Runnable rename,
            List<String> enableLanguages) throws IOException {
        unload();               // first: the projector has little memory for two sets
        byte[] error = check(asr.getPath(), vad.getPath(), lid.getPath());
        if (error != null) {
            throw new IOException("the new models do not work: " + new String(error, StandardCharsets.UTF_8));
        }
        rename.run();
        for (String language : enableLanguages) setLanguage(context, language, true);
    }

    static Models.Installer installer(Context context, List<String> enableLanguages) {
        List<String> selected = new ArrayList<>(enableLanguages);
        return (speech, asr, vad, lid, rename) -> install(context, speech, asr, vad, lid, rename, selected);
    }

    static final class Result {
        final String language, text;
        final float languageRating;

        Result(String language, String text, float languageRating) {
            this.language = language;
            this.text = text;
            this.languageRating = languageRating;
        }
    }

    /** The language is picked among usable models; rating is available when tinylid compares multiple candidates. */
    static synchronized Result recognize(Context context, short[] pcm, int length) throws IOException {
        List<Models.Speech> usable = usable(context);
        if (usable.isEmpty()) throw new IOException("no speech model is ready");
        float[] speech = normalize(pcm, length);
        if (speech.length == 0) return new Result("", "", Float.NaN);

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
        float[] rating = { Float.NaN };
        if (names.isEmpty()) {
            picked = usable.get(0).codes.get(0);               // tinylid knows none of them: the first language
        } else if (!names.contains(",")) {
            picked = names;                                    // only one language: nothing to choose
        } else {
            byte[] heard = detect(speech, names, rating);
            if (heard == null) throw new IOException("language detection failed");
            picked = new String(heard, StandardCharsets.UTF_8);
            if (picked.isEmpty()) return new Result("", "", Float.NaN);
        }

        String[] where = Models.locate(usable, picked);
        if (where == null) throw new IOException("no speech model has " + picked);
        byte[] error = load(context.getFilesDir().getPath(), where[0]);
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
        byte[] text = run(speech, where[1]);
        if (text == null) throw new IOException("recognition failed");
        return new Result(where[1], new String(text, StandardCharsets.UTF_8), rating[0]);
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
