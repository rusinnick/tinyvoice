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

    private static native byte[] load(String dir);
    private static native byte[] run(float[] pcm);
    private static native void unload();
    private static native byte[] check(String asr, String vad, String lid);

    static synchronized void prepare(Context context) throws IOException {
        if (loaded) return;
        File dir = context.getFilesDir();
        if (!Models.ready(dir)) throw new IOException("the models are not downloaded yet");
        byte[] error = load(dir.getPath());
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
        loaded = true;
    }

    /** Tries downloaded model files and, if they work, has them replace the ones in use. */
    static synchronized void install(File asr, File vad, File lid, Runnable rename) throws IOException {
        unload();               // first: the projector has little memory for two sets
        loaded = false;
        byte[] error = check(asr.getPath(), vad.getPath(), lid.getPath());
        if (error != null) {
            throw new IOException("the new models do not work: " + new String(error, StandardCharsets.UTF_8));
        }
        rename.run();
    }

    /** Returns {language, text}; both are empty if there was no speech. */
    static synchronized String[] recognize(short[] pcm, int length) throws IOException {
        if (!loaded) throw new IOException("the models are being replaced");
        byte[] result = run(normalize(pcm, length));
        if (result == null) throw new IOException("recognition failed");
        return new String(result, StandardCharsets.UTF_8).split("\n", 2);
    }

    /** The remote's mic is very quiet, so bring the loud parts up to half of full scale (at most 30 times). */
    private static float[] normalize(short[] pcm, int length) {
        float[] x = new float[length], m = new float[length];
        for (int i = 0; i < length; i++) {
            x[i] = pcm[i] / 32768f;
            m[i] = Math.abs(x[i]);
        }
        Arrays.sort(m);
        float loud = length == 0 ? 0 : m[(int) (length * 0.995)];
        float gain = loud > 0 ? Math.max(1, Math.min(30, 0.5f / loud)) : 1;
        for (int i = 0; i < length; i++) x[i] = Math.max(-1, Math.min(1, x[i] * gain));
        return x;
    }
}
