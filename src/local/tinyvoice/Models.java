package local.tinyvoice;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * The model files: fetched from Hugging Face only when the user asks, newest version first tried out, then kept.
 * Plain Java, so that it also runs on a PC.
 */
final class Models {
    private static final String REPO = "TelegramMessenger/TinyASR";
    private static final String API = "https://huggingface.co/api/models/" + REPO;
    static final String[] NAMES = { "en-ru-uk.tzf", "silero_vad.onnx", "tinylid.bin" };
    private static final String INSTALLED = "installed.txt";   // "name sha256" of each downloaded .gz

    /** Puts freshly downloaded files to use: must try them first, and call rename only if they work. */
    interface Installer {
        void install(File asr, File vad, File lid, Runnable rename) throws IOException;
    }

    private static final class Remote {
        String name, sha256;
        long size;                                      // of the .gz
    }

    private static boolean running;
    private static volatile int percent;
    private static volatile String result;

    static boolean ready(File dir) {
        for (String name : NAMES) if (new File(dir, name).length() == 0) return false;
        return true;
    }

    static synchronized boolean running() { return running; }
    static int percent() { return percent; }
    /** How the last download or update ended, or null. */
    static String result() { return result; }

    /** Downloads or updates in the background, unless that is already happening. */
    static synchronized void start(File dir, Installer installer) {
        if (running) return;
        running = true;
        percent = 0;
        result = null;
        new Thread(() -> {
            try {
                result = update(dir, installer);
            } catch (Throwable e) {
                result = "Failed: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                synchronized (Models.class) { running = false; }
            }
        }).start();
    }

    /** Fetches the files that differ from the newest ones on Hugging Face. Returns what happened. */
    static String update(File dir, Installer installer) throws IOException {
        Matcher sha = Pattern.compile("\"sha\":\"([0-9a-f]{40})\"").matcher(text(API));
        if (!sha.find()) throw new IOException("unexpected answer from Hugging Face");
        String revision = sha.group(1);
        List<Remote> all = list(text(API + "/tree/" + revision + "/models"));

        File record = new File(dir, INSTALLED);
        String installed = record.exists() ? new String(Files.readAllBytes(record.toPath()), StandardCharsets.UTF_8) : "";
        List<Remote> changed = new ArrayList<>();
        long total = 0;
        for (Remote r : all) {
            if (new File(dir, r.name).length() > 0 && installed.contains(r.name + " " + r.sha256 + "\n")) continue;
            changed.add(r);
            total += r.size;
        }
        if (changed.isEmpty()) return "The models are up to date";

        String base = "https://huggingface.co/" + REPO + "/resolve/" + revision + "/models/";
        try {
            long before = 0;
            for (Remote r : changed) {
                fetch(base + r.name + ".gz", r, new File(dir, r.name + ".new"), before, total);
                before += r.size;
            }
            File[] use = new File[NAMES.length];
            for (int i = 0; i < NAMES.length; i++) {
                File fresh = new File(dir, NAMES[i] + ".new");
                use[i] = fresh.exists() ? fresh : new File(dir, NAMES[i]);
            }
            boolean[] renamed = { false };
            installer.install(use[0], use[1], use[2], () -> {
                renamed[0] = true;
                for (Remote r : changed) {
                    if (!new File(dir, r.name + ".new").renameTo(new File(dir, r.name))) renamed[0] = false;
                }
            });
            if (!renamed[0]) throw new IOException("cannot save the models");
            StringBuilder now = new StringBuilder();
            for (Remote r : all) now.append(r.name).append(' ').append(r.sha256).append('\n');
            Files.write(record.toPath(), now.toString().getBytes(StandardCharsets.UTF_8));
            return "Models installed, version " + revision.substring(0, 7);
        } finally {
            for (String name : NAMES) new File(dir, name + ".new").delete();
        }
    }

    /** Our files among Hugging Face's listing, with the checksum and size it gives for each. */
    private static List<Remote> list(String json) throws IOException {
        List<Remote> found = new ArrayList<>();
        for (String name : NAMES) {
            for (String entry : json.split("\\{\"type\":")) {
                if (!entry.contains("\"path\":\"models/" + name + ".gz\"")) continue;
                Matcher m = Pattern.compile("\"lfs\":\\{\"oid\":\"([0-9a-f]{64})\",\"size\":(\\d+)").matcher(entry);
                if (!m.find()) continue;
                Remote r = new Remote();
                r.name = name;
                r.sha256 = m.group(1);
                r.size = Long.parseLong(m.group(2));
                found.add(r);
            }
        }
        if (found.size() != NAMES.length) throw new IOException("Hugging Face no longer lists all the models");
        return found;
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(30000);
        http.setReadTimeout(30000);
        if (http.getResponseCode() != 200) throw new IOException("Hugging Face answered " + http.getResponseCode());
        return http;
    }

    private static String text(String url) throws IOException {
        HttpURLConnection http = open(url);
        try (InputStream in = http.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            http.disconnect();
        }
    }

    /** Downloads and unpacks one file, and checks that what arrived is what was listed. */
    private static void fetch(String url, Remote r, File file, long before, long total) throws IOException {
        HttpURLConnection http = open(url);
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            long[] read = { 0 };
            try (InputStream net = new DigestInputStream(http.getInputStream(), sha) {
                     @Override public int read(byte[] b, int off, int len) throws IOException {
                         int n = super.read(b, off, len);
                         if (n > 0) percent = (int) (100 * (before + (read[0] += n)) / total);
                         return n;
                     }
                 };
                 InputStream in = new GZIPInputStream(net);
                 OutputStream out = new FileOutputStream(file)) {
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                while (net.read(buf, 0, buf.length) > 0) { }    // the checksum covers the whole download
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : sha.digest()) hex.append(String.format("%02x", b & 255));
            if (!hex.toString().equals(r.sha256)) throw new IOException(r.name + " arrived damaged");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        } finally {
            http.disconnect();
        }
    }
}
