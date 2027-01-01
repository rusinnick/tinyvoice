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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * The model files: fetched from Hugging Face only when the user asks, then kept. Speech models are one file each, with
 * the languages it knows (from models.json); the two helpers are always needed. Plain Java, so that it also runs on a PC.
 */
final class Models {
    private static final String REPO = "TelegramMessenger/TinyASR";
    private static final String API = "https://huggingface.co/api/models/" + REPO;
    static final String DEFAULT = "en-ru-uk.tzf";                 // the speech model until the user chooses another
    static final String MANIFEST = "models.json";                 // the list of speech models, as last fetched
    static final String VAD = "silero_vad.onnx", LID = "tinylid.bin";
    private static final String INSTALLED = "installed.txt";      // "name sha256" of each file downloaded
    private static final String REMOTE = "remote.txt";            // "name sha256" of each file on Hugging Face, as last listed
    private static final List<String> HELPER_CODES = Arrays.asList("tinylid", "tinypar", "silero-vad");

    /** Puts freshly downloaded files to use: must try them first, and call rename only if they work. */
    interface Installer {
        void install(String speech, File asr, File vad, File lid, Runnable rename) throws IOException;
    }

    /** A speech model file and the language codes it is offered for, in the manifest's order. */
    static final class Speech {
        final String file;
        final List<String> codes;
        final int version;

        Speech(String file, List<String> codes, int version) {
            this.file = file;
            this.codes = codes;
            this.version = version;
        }

        /** "English, Russian, Ukrainian": one name per base language. */
        String names() {
            List<String> names = new ArrayList<>();
            for (String code : codes) {
                String name = language(code);
                if (!names.contains(name)) names.add(name);
            }
            return String.join(", ", names);
        }
    }

    /** One selectable language, which may share its downloaded file with other languages. */
    static final class Language {
        final String code;
        final String file;
        final int version;

        Language(String code, String file, int version) {
            this.code = code;
            this.file = file;
            this.version = version;
        }

        String name() {
            String name = language(code);
            int separator = Math.max(code.indexOf('-'), code.indexOf('_'));
            return separator < 0 ? name : name + " (" + code.substring(separator + 1) + ")";
        }
    }

    /** One line of models.json. */
    private static final class Entry {
        List<String> codes;
        String file;
        int version;

        boolean helper() {
            for (String code : codes) if (HELPER_CODES.contains(code)) return true;
            return false;
        }
    }

    static final class Remote {
        String name, sha256;
        long size;                                      // of the .gz
    }

    private static boolean running;
    private static volatile int percent;
    private static volatile String result;

    /** Whether the helpers and the speech model file are all there. */
    static boolean ready(File dir, String speech) {
        for (String name : new String[] { VAD, LID }) if (new File(dir, name).length() == 0) return false;
        return new File(dir, speech).length() > 0;
    }

    static synchronized boolean running() { return running; }
    static int percent() { return percent; }
    /** How the last download or update ended, or null. */
    static String result() { return result; }

    /** Downloads or updates in the background, unless that is already happening. */
    static synchronized void start(File dir, String speech, int library, Installer installer) {
        if (running) return;
        running = true;
        percent = 0;
        result = null;
        new Thread(() -> {
            try {
                result = update(dir, speech, library, installer);
            } catch (Throwable e) {
                result = "Failed: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                synchronized (Models.class) { running = false; }
            }
        }).start();
    }

    /**
     * Fetches the list of speech models, then the helpers and `speech` where they differ from the newest ones on Hugging
     * Face. The library version decides which models are newer than it can use. Returns what happened.
     */
    static String update(File dir, String speech, int library, Installer installer) throws IOException {
        String revision = revision();
        String base = "https://huggingface.co/" + REPO + "/resolve/" + revision + "/";

        String manifest = text(base + MANIFEST);
        List<Speech> offered = speeches(entries(manifest), library);
        Files.write(new File(dir, MANIFEST).toPath(), manifest.getBytes(StandardCharsets.UTF_8));
        boolean found = false;
        for (Speech s : offered) found |= s.file.equals(speech);
        if (!found) throw new IOException(speech + " needs a newer version of Tiny Voice");

        Map<String, Remote> remote = list(text(API + "/tree/" + revision + "/models"));
        writeRemote(new File(dir, REMOTE), remote);
        File record = new File(dir, INSTALLED);
        Map<String, String> installed = installed(record);
        List<String> wanted = new ArrayList<>(Arrays.asList(VAD, LID, speech));
        List<Remote> changed = new ArrayList<>();
        long total = 0;
        for (String name : wanted) {
            Remote r = remote.get(name);
            if (r == null) throw new IOException("Hugging Face no longer has " + name);
            if (new File(dir, name).length() > 0 && r.sha256.equals(installed.get(name))) continue;
            changed.add(r);
            total += r.size;
        }
        if (changed.isEmpty()) return "The models are up to date";

        try {
            long before = 0;
            for (Remote r : changed) {
                fetch(base + "models/" + r.name + ".gz", r, new File(dir, r.name + ".new"), before, total);
                before += r.size;
            }
            boolean[] renamed = { false };
            installer.install(speech, pick(dir, speech), pick(dir, VAD), pick(dir, LID), () -> {
                renamed[0] = true;
                for (Remote r : changed) {
                    if (!new File(dir, r.name + ".new").renameTo(new File(dir, r.name))) renamed[0] = false;
                }
            });
            if (!renamed[0]) throw new IOException("cannot save the models");
            for (Remote r : changed) installed.put(r.name, r.sha256);
            StringBuilder now = new StringBuilder();
            for (Map.Entry<String, String> e : installed.entrySet()) now.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            Files.write(record.toPath(), now.toString().getBytes(StandardCharsets.UTF_8));
            return "Models installed, version " + revision.substring(0, 7);
        } finally {
            for (Remote r : changed) new File(dir, r.name + ".new").delete();
        }
    }

    /** The speech models in the manifest last fetched, or none if it has not been fetched yet. */
    static List<Speech> cached(File dir, int library) {
        File file = new File(dir, MANIFEST);
        try {
            if (file.exists()) {
                String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                return speeches(entries(json), library);
            }
        } catch (IOException e) {
            // an unreadable list is the same as none: it is fetched again on request
        }
        return new ArrayList<>();
    }

    /** The English name of a code's base language: "zh-Hans" is Chinese. */
    static String language(String code) {
        String base = code.split("[-_]", 2)[0];
        String name = new Locale(base).getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() ? base : name;
    }

    private static String revision() throws IOException {
        return revision(text(API));
    }

    static String revision(String json) throws IOException {
        Object value = Json.parse(json);
        if (!(value instanceof Map)) throw new IOException("unexpected answer from Hugging Face");
        Object sha = ((Map<?, ?>) value).get("sha");
        if (!(sha instanceof String) || !((String) sha).matches("[0-9a-f]{40}")) {
            throw new IOException("unexpected answer from Hugging Face");
        }
        return (String) sha;
    }

    /**
     * Fetches the list of speech models in the background, and saves it with the checksums on Hugging Face. Downloads
     * nothing. done gets null when the list is up to date, or the reason it could not be fetched.
     */
    static void checkList(File dir, int library, Consumer<String> done) {
        new Thread(() -> {
            try {
                String revision = revision();
                String manifest = text("https://huggingface.co/" + REPO + "/resolve/" + revision + "/" + MANIFEST);
                speeches(entries(manifest), library);
                Files.write(new File(dir, MANIFEST).toPath(), manifest.getBytes(StandardCharsets.UTF_8));
                writeRemote(new File(dir, REMOTE), list(text(API + "/tree/" + revision + "/models")));
                done.accept(null);
            } catch (Throwable e) {
                done.accept(e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }).start();
    }

    /** One row per language in the offered speech models. */
    static List<Language> languages(List<Speech> speeches) {
        List<Language> found = new ArrayList<>();
        for (Speech speech : speeches) {
            for (String code : speech.codes) found.add(new Language(code, speech.file, speech.version));
        }
        return found;
    }

    /** Expands previously enabled model files into their languages when migrating saved preferences. */
    static List<String> languagesForFiles(File dir, List<String> files, int library) {
        List<String> found = new ArrayList<>();
        for (Speech speech : cached(dir, library)) {
            if (files.contains(speech.file)) {
                for (String code : speech.codes) if (!found.contains(code)) found.add(code);
            }
        }
        return found;
    }

    /** The enabled languages whose speech models are downloaded and usable. */
    static List<Speech> usable(File dir, List<String> enabled, int library) {
        List<Speech> found = new ArrayList<>();
        for (Speech s : cached(dir, library)) {
            if (!ready(dir, s.file)) continue;
            List<String> codes = new ArrayList<>();
            for (String code : s.codes) {
                for (String selected : enabled) {
                    if (codeKey(code).equals(codeKey(selected))) {
                        codes.add(code);
                        break;
                    }
                }
            }
            if (!codes.isEmpty()) found.add(new Speech(s.file, codes, s.version));
        }
        return found;
    }

    /** "not downloaded", "update available" or "up to date", for one speech model file. */
    static String state(File dir, String file) {
        if (!ready(dir, file)) return "not downloaded";
        try {
            String have = installed(new File(dir, INSTALLED)).get(file);
            String newest = installed(new File(dir, REMOTE)).get(file);
            if (newest != null && !newest.equals(have)) return "update available";
        } catch (IOException e) {
            // without the record, the file is shown as up to date
        }
        return "up to date";
    }

    /** Removes a disabled speech model and its installed checksum, leaving the shared helper models intact. */
    static void removeSpeech(File dir, String speech) throws IOException {
        if (VAD.equals(speech) || LID.equals(speech)) throw new IOException("cannot remove a helper model");
        Files.deleteIfExists(new File(dir, speech).toPath());
        File record = new File(dir, INSTALLED);
        Map<String, String> installed = installed(record);
        if (installed.remove(speech) != null) {
            StringBuilder now = new StringBuilder();
            for (Map.Entry<String, String> e : installed.entrySet()) {
                now.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            }
            Files.write(record.toPath(), now.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The compressed download size from Hugging Face's last listing, or zero if it is not known. */
    static long remoteSize(File dir, String name) {
        try {
            String cached = new String(Files.readAllBytes(new File(dir, REMOTE).toPath()), StandardCharsets.UTF_8);
            return remoteSize(cached, name);
        } catch (IOException e) {
            return 0;
        }
    }

    static long remoteSize(String cached, String name) {
        for (String line : cached.split("\\n")) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length < 3 || !parts[0].equals(name)) continue;
            try {
                long size = Long.parseLong(parts[2]);
                return size > 0 ? size : 0;
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    /**
     * The model and code for a language that tinylid picked: the code of the first model that has it, else the first code
     * of the same base language. Null if no model has it.
     */
    static String[] locate(List<Speech> usable, String picked) {
        for (Speech s : usable) {
            for (String code : s.codes) if (code.equalsIgnoreCase(picked)) return new String[] { s.file, code };
        }
        for (Speech s : usable) {
            for (String code : s.codes) {
                if (base(code).equalsIgnoreCase(base(picked))) return new String[] { s.file, code };
            }
        }
        return null;
    }

    /** The part of a code before the first "-" or "_". */
    static String base(String code) {
        return code.split("[-_]", 2)[0];
    }

    private static void writeRemote(File file, Map<String, Remote> remote) throws IOException {
        StringBuilder text = new StringBuilder();
        for (Remote r : remote.values()) {
            text.append(r.name).append(' ').append(r.sha256).append(' ').append(r.size).append('\n');
        }
        Files.write(file.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The file to use: the freshly downloaded one if there is one. */
    private static File pick(File dir, String name) {
        File fresh = new File(dir, name + ".new");
        return fresh.exists() ? fresh : new File(dir, name);
    }

    private static List<Entry> entries(String json) throws IOException {
        List<Entry> found = new ArrayList<>();
        try {
            for (Object item : (List<?>) Json.parse(json)) {
                Map<?, ?> m = (Map<?, ?>) item;
                Entry e = new Entry();
                e.codes = new ArrayList<>();
                for (Object code : (List<?>) m.get("languages")) e.codes.add((String) code);
                String url = (String) m.get("model");
                e.file = url.substring(url.lastIndexOf('/') + 1).replaceFirst("\\.gz$", "");
                e.version = ((Number) m.get("version")).intValue();
                found.add(e);
            }
        } catch (RuntimeException e) {
            throw new IOException("unexpected models.json");
        }
        return found;
    }

    /**
     * The newest entry that the library can use for each language code. Codes ignore case, and "_" is "-". Of entries with
     * the same version, the first one in the list wins.
     */
    private static Map<String, Entry> resolve(List<Entry> entries, int library) {
        Map<String, Entry> best = new LinkedHashMap<>();
        for (Entry e : entries) {
            if (e.version > library) continue;
            for (String code : e.codes) {
                String key = codeKey(code);
                Entry old = best.get(key);
                if (old == null || e.version > old.version) best.put(key, e);
            }
        }
        return best;
    }

    private static String codeKey(String code) {
        return code.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** The speech model files the library can use, each with the codes that resolve to it. */
    private static List<Speech> speeches(List<Entry> entries, int library) {
        Map<String, Entry> best = resolve(entries, library);
        Map<String, List<String>> codes = new LinkedHashMap<>();
        Map<String, Integer> versions = new LinkedHashMap<>();
        for (Entry e : entries) {
            if (e.helper()) continue;
            for (String code : e.codes) {
                if (best.get(code.toLowerCase(Locale.ROOT).replace('_', '-')) != e) continue;
                List<String> list = codes.get(e.file);
                if (list == null) codes.put(e.file, list = new ArrayList<>());
                list.add(code);
                Integer version = versions.get(e.file);
                if (version == null || e.version > version) versions.put(e.file, e.version);
            }
        }
        List<Speech> found = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : codes.entrySet()) {
            found.add(new Speech(e.getKey(), e.getValue(), versions.get(e.getKey())));
        }
        return found;
    }

    /** The files in the installed record: name to checksum. */
    private static Map<String, String> installed(File record) throws IOException {
        Map<String, String> found = new LinkedHashMap<>();
        if (!record.exists()) return found;
        for (String line : new String(Files.readAllBytes(record.toPath()), StandardCharsets.UTF_8).split("\n")) {
            String[] parts = line.trim().split(" ");
            if (parts.length >= 2) found.put(parts[0], parts[1]);
        }
        return found;
    }

    /** Every model file in Hugging Face's listing, with the checksum and size it gives for each. */
    static Map<String, Remote> list(String json) throws IOException {
        Map<String, Remote> found = new LinkedHashMap<>();
        Object value = Json.parse(json);
        if (!(value instanceof List)) throw new IOException("unexpected listing from Hugging Face");
        for (Object item : (List<?>) value) {
            if (!(item instanceof Map)) throw new IOException("unexpected listing from Hugging Face");
            Map<?, ?> entry = (Map<?, ?>) item;
            Object path = entry.get("path");
            if (!("file".equals(entry.get("type")) && path instanceof String)) continue;
            String remotePath = (String) path;
            if (!remotePath.startsWith("models/") || !remotePath.endsWith(".gz")) continue;
            String name = remotePath.substring("models/".length(), remotePath.length() - ".gz".length());
            if (!name.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) {
                throw new IOException("unexpected model path from Hugging Face");
            }
            Object lfsValue = entry.get("lfs");
            if (!(lfsValue instanceof Map)) throw new IOException("unexpected listing from Hugging Face");
            Map<?, ?> lfs = (Map<?, ?>) lfsValue;
            Object oid = lfs.get("oid"), size = lfs.get("size");
            if (!(oid instanceof String) || !((String) oid).matches("[0-9a-f]{64}") || !(size instanceof Number)
                    || ((Number) size).longValue() <= 0) {
                throw new IOException("unexpected listing from Hugging Face");
            }
            Remote r = new Remote();
            r.name = name;
            r.sha256 = (String) oid;
            r.size = ((Number) size).longValue();
            found.put(r.name, r);
        }
        if (found.isEmpty()) throw new IOException("unexpected listing from Hugging Face");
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
