package local.tinyvoice;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Small parser checks that run with a plain JDK. */
public class ModelsTest {
    public static void main(String[] args) throws Exception {
        String sha = repeat('a', 40);
        equal(sha, Models.revision("{\"id\":\"repo\",\"sha\":\"" + sha + "\"}"));
        fails(() -> Models.revision("{\"sha\":\"bad\"}"));

        String checksum = repeat('b', 64);
        String listing = "[{\"size\":23,\"path\":\"models/en-ru.tzf.gz\","
                + "\"lfs\":{\"size\":23,\"oid\":\"" + checksum + "\"},\"type\":\"file\"},"
                + "{\"type\":\"file\",\"path\":\"README.md\"}]";
        Map<String, Models.Remote> files = Models.list(listing);
        equal(1, files.size());
        Models.Remote model = files.get("en-ru.tzf");
        equal(checksum, model.sha256);
        equal(23L, model.size);
        equal(23L, Models.remoteSize("en-ru.tzf " + checksum + " 23\n", "en-ru.tzf"));
        equal(0L, Models.remoteSize("en-ru.tzf " + checksum + "\n", "en-ru.tzf"));
        cachedSpeechIncludesVersion();
        languageRowsKeepSharedModelsIndependent();
        cacheWithSizeStillDetectsUpdate();
        removingSpeechKeepsHelpers();
        fails(() -> Models.list("[{\"type\":\"file\",\"path\":\"models/x.tzf.gz\"}]"));
    }

    private static void cachedSpeechIncludesVersion() throws IOException {
        File dir = Files.createTempDirectory(new File("build").toPath(), "models-version-test-").toFile();
        try {
            String manifest = "[{\"languages\":[\"en\"],\"model\":\"https://example/en.tzf.gz\",\"version\":7}]";
            Files.write(new File(dir, Models.MANIFEST).toPath(), manifest.getBytes(StandardCharsets.UTF_8));
            equal(7, Models.cached(dir, 99).get(0).version);
        } finally {
            Files.deleteIfExists(new File(dir, Models.MANIFEST).toPath());
            Files.deleteIfExists(dir.toPath());
        }
    }

    private static void languageRowsKeepSharedModelsIndependent() throws IOException {
        File dir = Files.createTempDirectory(new File("build").toPath(), "language-rows-test-").toFile();
        try {
            String manifest = "[{\"languages\":[\"en\",\"ru\",\"uk\"],"
                    + "\"model\":\"https://example/en-ru-uk.tzf.gz\",\"version\":7},"
                    + "{\"languages\":[\"es\"],\"model\":\"https://example/es.tzf.gz\",\"version\":7}]";
            Files.write(new File(dir, Models.MANIFEST).toPath(), manifest.getBytes(StandardCharsets.UTF_8));
            byte[] present = { 1 };
            Files.write(new File(dir, Models.VAD).toPath(), present);
            Files.write(new File(dir, Models.LID).toPath(), present);
            Files.write(new File(dir, "en-ru-uk.tzf").toPath(), present);

            List<Models.Language> languages = Models.languages(Models.cached(dir, 99));
            equal(4, languages.size());
            equal("English", languages.get(0).name());
            equal("en-ru-uk.tzf", languages.get(1).file);
            equal(Arrays.asList("en", "ru", "uk"),
                    Models.languagesForFiles(dir, Arrays.asList("en-ru-uk.tzf"), 99));
            List<Models.Speech> usable = Models.usable(dir, Arrays.asList("ru"), 99);
            equal(1, usable.size());
            equal(Arrays.asList("ru"), usable.get(0).codes);
        } finally {
            for (String name : new String[] { Models.MANIFEST, Models.VAD, Models.LID, "en-ru-uk.tzf" }) {
                Files.deleteIfExists(new File(dir, name).toPath());
            }
            Files.deleteIfExists(dir.toPath());
        }
    }

    private static void cacheWithSizeStillDetectsUpdate() throws IOException {
        File dir = Files.createTempDirectory(new File("build").toPath(), "models-test-").toFile();
        try {
            byte[] present = { 1 };
            Files.write(new File(dir, Models.VAD).toPath(), present);
            Files.write(new File(dir, Models.LID).toPath(), present);
            Files.write(new File(dir, "en-ru.tzf").toPath(), present);
            Files.write(new File(dir, "installed.txt").toPath(),
                    ("en-ru.tzf " + repeat('a', 64) + "\n").getBytes(StandardCharsets.UTF_8));
            Files.write(new File(dir, "remote.txt").toPath(),
                    ("en-ru.tzf " + repeat('b', 64) + " 23\n").getBytes(StandardCharsets.UTF_8));
            equal(23L, Models.remoteSize(dir, "en-ru.tzf"));
            equal("update available", Models.state(dir, "en-ru.tzf"));
        } finally {
            for (String name : new String[] { Models.VAD, Models.LID, "en-ru.tzf", "installed.txt", "remote.txt" }) {
                Files.deleteIfExists(new File(dir, name).toPath());
            }
            Files.deleteIfExists(dir.toPath());
        }
    }

    private static void removingSpeechKeepsHelpers() throws IOException {
        File dir = Files.createTempDirectory(new File("build").toPath(), "models-remove-test-").toFile();
        try {
            byte[] present = { 1 };
            Files.write(new File(dir, Models.VAD).toPath(), present);
            Files.write(new File(dir, Models.LID).toPath(), present);
            Files.write(new File(dir, "en-ru.tzf").toPath(), present);
            Files.write(new File(dir, "installed.txt").toPath(),
                    (Models.VAD + " " + repeat('a', 64) + "\n"
                            + Models.LID + " " + repeat('b', 64) + "\n"
                            + "en-ru.tzf " + repeat('c', 64) + "\n").getBytes(StandardCharsets.UTF_8));

            Models.removeSpeech(dir, "en-ru.tzf");

            equal(false, new File(dir, "en-ru.tzf").exists());
            equal(true, new File(dir, Models.VAD).exists());
            equal(true, new File(dir, Models.LID).exists());
            equal("not downloaded", Models.state(dir, "en-ru.tzf"));
            String installed = new String(Files.readAllBytes(new File(dir, "installed.txt").toPath()),
                    StandardCharsets.UTF_8);
            equal(false, installed.contains("en-ru.tzf"));
            equal(true, installed.contains(Models.VAD));
            equal(true, installed.contains(Models.LID));
        } finally {
            for (String name : new String[] { Models.VAD, Models.LID, "en-ru.tzf", "installed.txt" }) {
                Files.deleteIfExists(new File(dir, name).toPath());
            }
            Files.deleteIfExists(dir.toPath());
        }
    }

    private static String repeat(char c, int length) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length; i++) text.append(c);
        return text.toString();
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void fails(Checked action) throws Exception {
        try {
            action.run();
            throw new AssertionError("expected IOException");
        } catch (IOException expected) {
            // expected
        }
    }

    private interface Checked {
        void run() throws Exception;
    }
}