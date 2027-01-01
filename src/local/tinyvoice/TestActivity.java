package local.tinyvoice;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The home screen icon: hold the remote's mic button and see what gets recognized, without any other app.
 * Also plays the recording back, to hear what the recognizer was given, and lists available languages.
 */
public class TestActivity extends Panel {
    static volatile boolean inFront;    // KeyService leaves the mic button to us then
    private static final int WHITE = Color.WHITE, GREY = 0xFF9AA0A6, ACCENT = 0xFF8AB4F8, CARD = 0xFF303134;
    private static final int ACTIVE = 0xFF245B36, ACTIVE_FOCUSED = 0xFF34764A;

    private final LinkedList<String> pending = new LinkedList<>();   // speech models waiting to be downloaded
    private final Map<String, LinkedHashSet<String>> enableAfterDownload = new HashMap<>();
    private final Map<String, TextView> modelStatusViews = new HashMap<>();
    private final Map<String, ProgressBar> modelProgressBars = new HashMap<>();
    private final Map<String, String> modelFiles = new HashMap<>();
    private String current;             // the speech model being downloaded now
    private List<String> currentLanguages = new ArrayList<>();
    private boolean busy;
    private boolean observingDownload;
    private final Handler handler = new Handler();

    private Button play, key;
    private boolean learning;           // the next key press becomes the mic button
    private boolean restoreKeyFocus;
    private TextView headline, help, setupStatus, languageHelp, said, details, models;
    private LinearLayout list;
    private ProgressBar meter;
    private AudioTrack player;
    private String latestText;

    /** Follows a download until it ends, then starts the next one in the queue. */
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            boolean running = Models.running();
            updatePlaybackButton();
            updateModelSummary();
            updateRowProgress();
            if (running) {
                observingDownload = true;
                if (!busy) showLanguage("Downloading speech model… Recording is available when the download finishes.");
                handler.postDelayed(this, 500);
            } else {
                current = null;
                if (!pending.isEmpty()) {
                    startNext();
                    return;
                }
                idle();
                if (observingDownload) {
                    observingDownload = false;
                    if (Models.result() != null) showLanguage(Models.result());
                }
                refreshList();
            }
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setBackgroundColor(0xFF202124);
        page.setPadding(dp(40), dp(16), dp(40), dp(16));

        TextView brand = label("TINY VOICE", 16, ACCENT);
        brand.setGravity(Gravity.CENTER);
        page.addView(brand, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(rounded(CARD));
        card.setPadding(dp(24), dp(16), dp(24), dp(16));
        headline = label("", 26, WHITE);
        headline.setGravity(Gravity.CENTER);
        headline.setSingleLine(true);
        headline.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(headline, new LinearLayout.LayoutParams(-1, -2));
        help = label("", 18, GREY);
        help.setGravity(Gravity.CENTER);
        card.addView(help);

        LinearLayout controls = buttonRow(card);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(8), 0, 0);
        key = button(controls, "", v -> {
            if (busy) return;
            learning = true;
            clearSetupStatus();
            key.setText("Press mic button now · Back to cancel");
        });
        showKey();

        setupStatus = label("", 14, GREY);
        setupStatus.setGravity(Gravity.CENTER);
        setupStatus.setVisibility(View.GONE);
        card.addView(setupStatus);

        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setProgressTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(-1, dp(12));
        m.topMargin = dp(12);
        card.addView(meter, m);

        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        result.setGravity(Gravity.CENTER_HORIZONTAL);
        result.setVisibility(View.GONE);
        result.setPadding(0, dp(8), 0, 0);
        result.addView(label("Latest result", 14, GREY));
        said = label("", 28, WHITE);
        said.setGravity(Gravity.CENTER);
        said.setMaxLines(3);
        said.setFocusable(true);
        said.setPadding(dp(8), dp(4), dp(8), dp(4));
        said.setTextColor(new ColorStateList(new int[][] { { android.R.attr.state_focused }, {} },
                new int[] { 0xFF202124, WHITE }));
        StateListDrawable resultBack = new StateListDrawable();
        resultBack.addState(new int[] { android.R.attr.state_focused }, rounded(ACCENT));
        GradientDrawable resultNormal = new GradientDrawable();
        resultNormal.setColor(Color.TRANSPARENT);
        resultNormal.setCornerRadius(dp(8));
        resultBack.addState(new int[] {}, resultNormal);
        said.setBackground(resultBack);
        said.setOnClickListener(v -> searchLatest());
        result.addView(said);
        details = label("", 16, GREY);
        details.setGravity(Gravity.CENTER);
        result.addView(details);
        LinearLayout playback = new LinearLayout(this);
        playback.setGravity(Gravity.CENTER);
        playback.setPadding(0, dp(8), 0, 0);
        result.addView(playback, new LinearLayout.LayoutParams(-1, -2));
        play = button(playback, "Play recording", v -> play());
        play.setVisibility(View.GONE);
        card.addView(result);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-1, -2);
        c.topMargin = dp(8);
        page.addView(card, c);

        LinearLayout languageHeader = new LinearLayout(this);
        languageHeader.setOrientation(LinearLayout.VERTICAL);
        languageHeader.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(8);
        page.addView(languageHeader, titleParams);
        TextView languageTitle = label("Languages", 18, WHITE);
        languageTitle.setGravity(Gravity.CENTER);
        languageHeader.addView(languageTitle, new LinearLayout.LayoutParams(-1, -2));
        models = label("", 14, GREY);
        models.setGravity(Gravity.CENTER);
        models.setMaxLines(2);
        models.setEllipsize(TextUtils.TruncateAt.END);
        languageHeader.addView(models, new LinearLayout.LayoutParams(-1, -2));

        languageHelp = label("Select a language to enable it; its model downloads if needed. Green means active.", 14, GREY);
        languageHelp.setGravity(Gravity.CENTER);
        page.addView(languageHelp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackground(rounded(0xFF26272A));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(4), dp(8), dp(4));
        scroll.addView(list);
        LinearLayout.LayoutParams s = new LinearLayout.LayoutParams(-1, 0, 1);
        s.topMargin = dp(6);
        page.addView(scroll, s);
        setContentView(page);
        updateModelSummary();

        key.requestFocus();
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { android.Manifest.permission.RECORD_AUDIO }, 0);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String words, int size, int color) {
        TextView view = new TextView(this);
        view.setText(words);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(16));
        return shape;
    }

    /** A button whose focus is easy to see from across the room: it turns blue. */
    private Button button(LinearLayout row, String words, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(words);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(new ColorStateList(new int[][] { { android.R.attr.state_focused }, {} },
                new int[] { 0xFF202124, WHITE }));
        StateListDrawable back = new StateListDrawable();
        back.addState(new int[] { android.R.attr.state_focused }, rounded(ACCENT));
        back.addState(new int[] {}, rounded(CARD));
        b.setBackground(back);
        b.setPadding(dp(20), dp(12), dp(20), dp(12));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(8), 0, dp(8), 0);
        row.addView(b, p);
        return b;
    }

    private LinearLayout buttonRow(LinearLayout page) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(16), 0, 0);
        page.addView(row);
        return row;
    }

    @Override protected void onResume() {
        super.onResume();
        inFront = true;
        progress.run();
        Models.checkList(getFilesDir(), Engine.version(), error -> handler.post(() -> {
            if (error != null) showLanguage("Could not check for model updates (" + error + ").");
            refreshList();
        }));
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != 0) return;
        if (grantResults != null && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (!Models.running()) idle();
        } else {
            showConfiguration("Microphone permission needed. Allow access in system settings to test speech.");
        }
    }

    @Override protected void onPause() {
        inFront = false;
        handler.removeCallbacks(progress);
        release();
        stopPlaying();
        busy = false;
        learning = false;
        showKey();
        updatePlaybackButton();
        super.onPause();
    }

    /** While learning, takes the next key before the focused button can act on it. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (!learning || e.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e);
        if (code == KeyEvent.KEYCODE_BACK) {
            learning = false;
            showKey();
            idle();
            return true;
        }
        if (!KeyService.canBeMicKey(code)) return super.dispatchKeyEvent(e);
        learning = false;
        KeyService.setMicKey(this, code);
        showKey();
        idle();
        return true;
    }

    private void showKey() {
        String name = KeyEvent.keyCodeToString(KeyService.micKey(this)).replace("KEYCODE_", "");
        key.setText("Mic button: " + name);
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code != KeyService.micKey(this)) return super.onKeyDown(code, e);
        if (e.getRepeatCount() == 0 && !busy) {
            if (Models.running()) {
                showLanguage("Downloading speech model… Recording is available when the download finishes.");
                return true;
            }
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                showConfiguration("Microphone permission needed. Allow access in system settings to test speech.");
                return true;
            }
            if (!Engine.ready(this)) {
                idle();
                return true;
            }
            busy = true;
            latestText = null;
            TinyRecognitionService.clearTestRecording();
            updatePlaybackButton();
            release();
            stopPlaying();
            showTest("Listening…", "Let go of the button when you're done");
            meter.setProgress(0);
            meter.setVisibility(View.VISIBLE);
            listen(true);
        }
        return true;
    }

    @Override public boolean onKeyUp(int code, KeyEvent e) {
        if (code != KeyService.micKey(this)) return super.onKeyUp(code, e);
        if (busy && recognizer != null) recognizer.stopListening();
        return true;
    }

    /** The level while recording, so that you can see whether the mic hears anything. */
    @Override public void onRmsChanged(float level) {
        meter.setProgress(Math.round(level * 10));
    }

    @Override public void onEndOfSpeech() {
        showTest("One moment…", "Working out what you said");
        meter.setVisibility(View.GONE);
    }

    @Override public void onResults(android.os.Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String language = b.getString(TinyRecognitionService.LANGUAGE);
        String words = list == null || list.isEmpty() ? "" : list.get(0);
        latestText = words.replaceAll("[.,!?\\u2026\\s]+$", "");
        StringBuilder about = new StringBuilder();
        if (language != null && !language.trim().isEmpty() && !"empty".equalsIgnoreCase(language.trim())) {
            about.append(Models.language(language));
            if (b.containsKey(TinyRecognitionService.LANGUAGE_RATING)) {
                float rating = b.getFloat(TinyRecognitionService.LANGUAGE_RATING);
                if (!Float.isNaN(rating) && !Float.isInfinite(rating)) {
                    about.append(String.format(Locale.US, " · %.0f%%", rating * 100));
                }
            }
        }
        if (about.length() > 0) about.append("  ·  ");
        about.append(String.format(Locale.US, "%.1f s recorded  ·  %.1f s decoded",
                b.getLong(TinyRecognitionService.RECORDED_MS) / 1000.0,
                b.getLong(TinyRecognitionService.DECODE_MS) / 1000.0));
        done(words, about.toString());
    }

    @Override public void onError(int code) {
        latestText = null;
        if (code != SpeechRecognizer.ERROR_NO_MATCH) {
            done("Something went wrong", code == SpeechRecognizer.ERROR_AUDIO
                    ? "The microphone could not be used" : "Error " + code);
            return;
        }
        short[] pcm = TinyRecognitionService.testRecording();
        int sound = 0, peak = 0;
        for (int i = Engine.afterClick(pcm, pcm.length); i < Engine.beforeRelease(pcm, pcm.length); i++) {
            short s = pcm[i];
            int a = Math.abs(s);
            if (a > 1) sound++;            // the remote gives exact silence until its button is pressed
            peak = Math.max(peak, a);
        }
        String why = sound == 0 ? "The mic stayed silent. Keep the mic button held while you speak."
                : peak < 32768 / 20 ? "It was very quiet. Bring the remote closer."
                : "I heard sound but no words. Press Play it back to check it.";
        done("I didn't catch that", why);
    }

    private void done(String words, String about) {
        busy = false;
        updatePlaybackButton();
        said.setText(words);
        details.setText(about);
        ((View) said.getParent()).setVisibility(View.VISIBLE);
        idle();
    }

    /** The languages on the screen; tapping a row toggles it, and Update fetches its shared model file. */
    private void refreshList() {
        String focusedLanguage = focusedLanguage();
        list.removeAllViews();
        modelStatusViews.clear();
        modelProgressBars.clear();
        modelFiles.clear();
        File dir = getFilesDir();
        List<String> enabled = Engine.enabled(this);
        List<Models.Language> offered = Models.languages(Models.cached(dir, Engine.version()));
        addModelHeader();
        if (offered.isEmpty()) {
            list.addView(label("The list comes from the internet: check when connected.", 18, GREY));
        }
        for (Models.Language language : offered) {
            String code = language.code;
            String file = language.file;
            modelFiles.put(code, file);
            String state = Models.state(dir, file);
            boolean queued = pending.contains(file);
            boolean downloading = file.equals(current) && Models.running();
            boolean working = queued || downloading;
            boolean use = enabled.contains(code) && Models.ready(dir, file);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(4), dp(8), dp(4));
            row.setTag(code);
            row.setBackground(modelRowBackground(use));
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                if (!working && !busy) toggle(code, file, !use);
            });

            modelCell(row, language.name(), 2.6f, WHITE);
            modelCell(row, file, 2.0f, GREY);
            String status = working ? (queued ? "Queued" : "Downloading " + Models.percent() + "%")
                    : "update available".equals(state) ? "Update available"
                    : "not downloaded".equals(state) ? "Not downloaded" : "Up to date";
            if (downloading && Models.percent() >= 100) status = "Checking model…";
            modelStatusCell(row, code, "TinyASR v" + language.version + " · " + modelSize(Models.remoteSize(dir, file)), status);

            if (working) {
                ProgressBar progress = modelProgressBar(row, downloading);
                progress.setProgress(Models.percent());
                modelProgressBars.put(code, progress);
            } else if ("update available".equals(state)) {
                Button update = modelActionButton(row, "Update", v -> queue(file, enabledForFile(file, enabled, offered)));
                update.setEnabled(!working && !busy);
            } else {
                Space spacer = new Space(this);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(116), dp(1));
                p.setMargins(dp(8), 0, dp(8), 0);
                row.addView(spacer, p);
            }

            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.setMargins(0, dp(3), 0, dp(3));
            list.addView(row, p);
            if (code.equals(focusedLanguage)) row.requestFocus();
        }
        updateModelSummary();
    }

    private String focusedLanguage() {
        View focus = getCurrentFocus();
        while (focus != null && focus.getParent() != list) {
            if (!(focus.getParent() instanceof View)) return null;
            focus = (View) focus.getParent();
        }
        return focus == null ? null : (String) focus.getTag();
    }

    private void addModelHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), 0, dp(8), dp(4));
        modelCell(row, "Language", 2.6f, GREY);
        modelCell(row, "Model", 2.0f, GREY);
        modelCell(row, "Status", 1.5f, GREY);
        list.addView(row);
    }

    private StateListDrawable modelRowBackground(boolean active) {
        StateListDrawable back = new StateListDrawable();
        back.addState(new int[] { android.R.attr.state_focused }, rounded(active ? ACTIVE_FOCUSED : 0xFF45464A));
        back.addState(new int[] {}, rounded(active ? ACTIVE : CARD));
        return back;
    }

    private void modelCell(LinearLayout row, String text, float weight, int color) {
        TextView cell = label(text, 16, color);
        cell.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        cell.setSingleLine(true);
        cell.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, weight);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(cell, p);
    }

    private void modelStatusCell(LinearLayout row, String language, String details, String status) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        TextView metadata = label(details, 14, GREY);
        metadata.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        metadata.setSingleLine(true);
        metadata.setEllipsize(TextUtils.TruncateAt.END);
        TextView state = label(status, 15, WHITE);
        state.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        state.setSingleLine(true);
        state.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(metadata);
        cell.addView(state);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1.5f);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(cell, p);
        modelStatusViews.put(language, state);
    }

    private ProgressBar modelProgressBar(LinearLayout row, boolean downloading) {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        bar.setIndeterminate(!downloading);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(116), dp(12));
        p.setMargins(dp(8), dp(4), dp(8), dp(4));
        row.addView(bar, p);
        return bar;
    }

    private void updateRowProgress() {
        int percent = Models.percent();
        for (Map.Entry<String, TextView> entry : modelStatusViews.entrySet()) {
            String language = entry.getKey();
            TextView status = entry.getValue();
            ProgressBar bar = modelProgressBars.get(language);
            String file = modelFiles.get(language);
            if (file == null) continue;
            if (file.equals(current) && Models.running()) {
                status.setText(percent >= 100 ? "Checking model…" : "Downloading " + percent + "%");
                if (bar != null) {
                    bar.setIndeterminate(false);
                    bar.setProgress(Math.min(percent, 100));
                }
            } else if (pending.contains(file)) {
                status.setText("Queued");
                if (bar != null) bar.setIndeterminate(true);
            }
        }
    }

    private Button modelActionButton(LinearLayout row, String text, View.OnClickListener click) {
        Button action = button(row, text, click);
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) action.getLayoutParams();
        p.width = dp(116);
        action.setLayoutParams(p);
        return action;
    }

    private String modelSize(long bytes) {
        if (bytes <= 0) return "—";
        if (bytes < 1_000_000) return String.format(Locale.US, "%.0f KB", bytes / 1_000.0);
        return String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0);
    }

    /** Enables a language, downloading its model first if needed, or removes an unused file when disabling. */
    private void toggle(String language, String file, boolean on) {
        if (busy) return;
        String problem = null;
        if (!on) {
            Engine.disable(this, language);
            if (!hasEnabledLanguage(file)) {
                try {
                    Models.removeSpeech(getFilesDir(), file);
                } catch (IOException e) {
                    problem = e.getMessage();
                }
            }
        } else if (Models.ready(getFilesDir(), file)) {
            Engine.setLanguage(this, language, true);
        } else {
            queue(file, java.util.Collections.singletonList(language));
            return;
        }
        refreshList();
        idle();
        updateModelSummary();
        if (problem != null) showLanguage("Disabled, but could not remove the model: " + problem);
    }

    /** Downloads or updates a speech model after any already waiting. */
    private void queue(String file, List<String> enableLanguages) {
        if (busy) return;
        if (!pending.contains(file) && !file.equals(current)) {
            pending.add(file);
        }
        LinkedHashSet<String> selected = enableAfterDownload.get(file);
        if (selected == null) enableAfterDownload.put(file, selected = new LinkedHashSet<>());
        selected.addAll(enableLanguages);
        if (!Models.running()) startNext();
        refreshList();
    }

    private void startNext() {
        if (Models.running() || pending.isEmpty()) return;
        current = pending.removeFirst();
        LinkedHashSet<String> selected = enableAfterDownload.remove(current);
        currentLanguages = selected == null ? new ArrayList<>() : new ArrayList<>(selected);
        release();
        stopPlaying();
        busy = false;
        Models.start(getFilesDir(), current, Engine.version(), Engine.installer(this, currentLanguages));
        refreshList();
        progress.run();
    }

    private List<String> enabledForFile(String file, List<String> enabled, List<Models.Language> offered) {
        List<String> selected = new ArrayList<>();
        for (Models.Language language : offered) {
            if (language.file.equals(file) && enabled.contains(language.code)) selected.add(language.code);
        }
        return selected;
    }

    private boolean hasEnabledLanguage(String file) {
        List<String> enabled = Engine.enabled(this);
        for (Models.Language language : Models.languages(Models.cached(getFilesDir(), Engine.version()))) {
            if (language.file.equals(file) && enabled.contains(language.code)) return true;
        }
        return false;
    }


    /** The languages of the models in use, such as "English, Russian, Spanish". */
    private String languages() {
        List<String> names = new ArrayList<>();
        for (Models.Speech s : Engine.usable(this)) {
            for (String name : s.names().split(", ")) if (!names.contains(name)) names.add(name);
        }
        return String.join(", ", names);
    }

    /** What is on the device now. Whether Hugging Face has newer files is only checked when the screen opens. */
    private String modelStatus() {
        List<Models.Speech> usable = Engine.usable(this);
        if (usable.isEmpty()) return "Speech models: none in use";
        long size = 0;
        for (String name : new String[] { Models.VAD, Models.LID }) size += new File(getFilesDir(), name).length();
        for (Models.Speech s : usable) size += new File(getFilesDir(), s.file).length();
        int languageCount = 0;
        for (Models.Speech speech : usable) languageCount += speech.codes.size();
        return String.format(Locale.US, "Speech languages: %d in use  ·  %s  ·  %d MB", languageCount, languages(),
                Math.round(size / 1e6));
    }

    private void updateModelSummary() {
        if (models != null) models.setText(modelStatus());
    }

    private void searchLatest() {
        if (latestText == null || latestText.trim().isEmpty()) return;
        startActivity(new Intent(this, ListenActivity.class).putExtra(ListenActivity.SEARCH, latestText));
    }

    private void updatePlaybackButton() {
        boolean hasRecording = TinyRecognitionService.hasTestRecording();
        boolean hadFocus = play.hasFocus();
        if (busy && (key.hasFocus() || (!hasRecording && hadFocus))) restoreKeyFocus = true;
        play.setVisibility(hasRecording ? View.VISIBLE : View.GONE);
        play.setEnabled(hasRecording && !Models.running() && !busy);
        key.setEnabled(!busy);
        if (!busy && restoreKeyFocus) {
            restoreKeyFocus = false;
            key.requestFocus();
        } else if (!hasRecording && hadFocus && key.isEnabled()) {
            key.requestFocus();
        }
    }

    /** What to do next. */
    private void idle() {
        if (Engine.ready(this)) {
            showTest("Hold mic to speak", "");
        } else {
            showTest("Hold mic to speak", "Enable a language below to download its speech model and start testing.");
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showConfiguration("Microphone permission needed. Allow access in system settings to test speech.");
        } else {
            clearSetupStatus();
        }
        meter.setVisibility(View.GONE);
    }

    /** Plays this screen's latest in-memory recording with the same gain the recognizer gets. */
    private void play() {
        if (busy || Models.running()) return;
        stopPlaying();
        short[] pcm = TinyRecognitionService.testRecording();
        if (Engine.beforeRelease(pcm, pcm.length) == Engine.afterClick(pcm, pcm.length)) {
            showConfiguration("Nothing recorded to play.");
            return;
        }
        float[] loud = Engine.normalize(pcm, pcm.length);
        player = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(TinyRecognitionService.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(loud.length * 4)
                .build();
        player.write(loud, 0, loud.length, AudioTrack.WRITE_BLOCKING);
        player.play();
    }

    private void stopPlaying() {
        if (player != null) player.release();
        player = null;
    }

    private void showTest(String state, String hint) {
        headline.setText(state);
        help.setText(hint);
    }

    private void showConfiguration(String message) {
        setupStatus.setText(message);
        setupStatus.setVisibility(View.VISIBLE);
    }

    private void clearSetupStatus() {
        setupStatus.setText("");
        setupStatus.setVisibility(View.GONE);
    }

    private void showLanguage(String message) {
        languageHelp.setText(message);
    }
}
