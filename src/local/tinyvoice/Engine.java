package local.tinyvoice;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/** TinyASR through jni/engine.c. The models ship packed inside the APK and are unpacked on first use. */
final class Engine {
    private static final String[] MODELS = { "en-ru-uk.tzf", "silero_vad.onnx", "tinylid.bin" };
    private static boolean loaded;

    private static native byte[] load(String dir);
    private static native byte[] run(float[] pcm);

    static synchronized void prepare(Context context) throws IOException {
        if (loaded) return;
        System.loadLibrary("tinyvoice");
        File dir = context.getFilesDir();
        long apk = new File(context.getPackageCodePath()).lastModified();
        for (String name : MODELS) {
            File file = new File(dir, name);
            if (file.exists() && file.lastModified() >= apk) continue;
            File part = new File(dir, name + ".part");
            try (InputStream in = new GZIPInputStream(context.getAssets().open(name + ".pack"));
                 OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (!part.renameTo(file)) throw new IOException("cannot save " + name);
        }
        byte[] error = load(dir.getPath());
        if (error != null) throw new IOException(new String(error, StandardCharsets.UTF_8));
        loaded = true;
    }

    /** Returns {language, text}; both are empty if there was no speech. */
    static synchronized String[] recognize(short[] pcm, int length) throws IOException {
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
