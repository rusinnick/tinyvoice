package local.tinyvoice;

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
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * The home screen icon: hold the remote's mic button and see what gets recognized, without any other app.
 * Also plays the recording back, to hear what the recognizer was given, and lists the speech models.
 */
public class TestActivity extends Panel {
    static volatile boolean inFront;    // KeyService leaves the mic button to us then
    private static final int KEPT = 3;                                // earlier results on screen
    private static final int WHITE = Color.WHITE, GREY = 0xFF9AA0A6, ACCENT = 0xFF8AB4F8, CARD = 0xFF303134;

    private final LinkedList<String> history = new LinkedList<>();
    private final LinkedList<String> pending = new LinkedList<>();   // speech models waiting to be downloaded
    private String current;             // the speech model being downloaded now
    private String listNote = "";       // whether the list could be checked
    private boolean busy;
    private final Handler handler = new Handler();

    private Button play, key;
    private boolean learning;           // the next key press becomes the mic button
    private TextView headline, help, said, details, earlier, models;
    private LinearLayout list;
    private ProgressBar meter;
    private AudioTrack player;

    /** Follows a download until it ends, then starts the next one in the queue. */
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            boolean running = Models.running();
            play.setEnabled(!running);
            models.setText(modelStatus() + (listNote.isEmpty() ? "" : "  ·  " + listNote));
            if (running) {
                boolean checking = Models.percent() >= 100;
                show(checking ? "Almost done…" : "Downloading… " + Models.percent() + "%",
                        checking ? "Checking the new speech model" : "Fetching " + current);
                meter.setProgress(Models.percent());
                meter.setVisibility(View.VISIBLE);
                handler.postDelayed(this, 500);
            } else {
                current = null;
                if (!pending.isEmpty()) {
                    startNext();
                    return;
                }
                idle();
                if (Models.result() != null) help.setText(Models.result());
                refreshList();
            }
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setBackgroundColor(0xFF202124);
        page.setPadding(dp(48), dp(24), dp(48), dp(24));

        page.addView(label("Tiny Voice", 18, ACCENT));
        headline = label("", 32, WHITE);
        page.addView(headline);
        help = label("", 18, GREY);
        page.addView(help);

        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setProgressTintList(ColorStateList.valueOf(ACCENT));
        LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(dp(360), dp(12));
        m.topMargin = dp(12);
        page.addView(meter, m);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD));
        card.setPadding(dp(24), dp(16), dp(24), dp(16));
        said = label("", 28, WHITE);
        said.setMaxLines(3);
        card.addView(said);
        details = label("", 16, GREY);
        card.addView(details);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(dp(640), -2);
        c.topMargin = dp(16);
        page.addView(card, c);
        card.setVisibility(View.GONE);

        earlier = label("", 16, GREY);
        earlier.setPadding(0, dp(8), 0, 0);
        page.addView(earlier);

        LinearLayout first = buttonRow(page);
        play = button(first, "Play it back", v -> play());

        LinearLayout second = buttonRow(page);
        key = button(second, "", v -> {
            if (busy) return;
            learning = true;
            show("Press your mic button", "Press Back to keep the current one");
        });
        showKey();

        page.addView(label("Speech models: tick the ones to recognize", 16, GREY));
        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        LinearLayout.LayoutParams s = new LinearLayout.LayoutParams(dp(900), dp(300));
        s.topMargin = dp(8);
        page.addView(scroll, s);

        models = label("", 16, GREY);
        models.setPadding(0, dp(12), 0, 0);
        page.addView(models);
        setContentView(page);

        (Engine.ready(this) ? play : key).requestFocus();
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
            listNote = error == null ? "" : "could not check for updates (" + error + ")";
            refreshList();
        }));
    }

    @Override protected void onPause() {
        inFront = false;
        handler.removeCallbacks(progress);
        release();
        stopPlaying();
        busy = false;
        learning = false;
        super.onPause();
    }

    /** While learning, takes the next key before the focused button can act on it. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (!learning || e.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e);
        if (code == KeyEvent.KEYCODE_BACK) {
            learning = false;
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
        if (e.getRepeatCount() == 0 && !busy && !Models.running() && Engine.ready(this)) {
            busy = true;
            release();
            stopPlaying();
            show("Listening…", "Let go of the button when you're done");
            meter.setProgress(0);
            meter.setVisibility(View.VISIBLE);
            listen();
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
        show("One moment…", "Working out what you said");
        meter.setVisibility(View.INVISIBLE);
    }

    @Override public void onResults(android.os.Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String language = b.getString(TinyRecognitionService.LANGUAGE);
        done(list == null || list.isEmpty() ? "" : list.get(0), String.format(Locale.US,
                "%s  ·  %.1f s recorded  ·  %.1f s to recognize",
                Models.language(language),
                b.getLong(TinyRecognitionService.RECORDED_MS) / 1000.0,
                b.getLong(TinyRecognitionService.DECODE_MS) / 1000.0));
    }

    @Override public void onError(int code) {
        if (code != SpeechRecognizer.ERROR_NO_MATCH) {
            done("Something went wrong", code == SpeechRecognizer.ERROR_AUDIO
                    ? "The microphone could not be used" : "Error " + code);
            return;
        }
        short[] pcm = lastRecording();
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
        if (said.length() > 0) history.addFirst(said.getText().toString());
        if (history.size() > KEPT) history.removeLast();
        said.setText(words);
        details.setText(about);
        ((View) said.getParent()).setVisibility(View.VISIBLE);
        earlier.setText(history.isEmpty() ? "" : "Earlier:  " + String.join("  ·  ", history));
        idle();
    }

    /** The speech models on the screen: a tick to use one, and Get or Update where there is something to fetch. */
    private void refreshList() {
        list.removeAllViews();
        File dir = getFilesDir();
        List<String> enabled = Engine.enabled(this);
        List<Models.Speech> offered = Models.cached(dir, Engine.version());
        if (offered.isEmpty()) {
            list.addView(label("The list comes from the internet: check when connected.", 18, GREY));
        }
        for (Models.Speech s : offered) {
            String file = s.file;
            String state = pending.contains(file) ? "queued"
                    : file.equals(current) ? "downloading"
                    : Models.state(dir, file);

            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            CheckBox box = new CheckBox(this);
            box.setChecked(enabled.contains(file));
            box.setOnClickListener(v -> toggle(file, box.isChecked()));
            row.addView(box);

            TextView text = label(s.names() + "\n" + state + "  ·  " + file, 18, WHITE);
            text.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

            if ("not downloaded".equals(state)) button(row, "Get", v -> queue(file));
            else if ("update available".equals(state)) button(row, "Update", v -> queue(file));
            list.addView(row);
        }
    }

    /** Ticking a model enables it; one that is not downloaded yet is downloaded first. */
    private void toggle(String file, boolean on) {
        if (!on) {
            Engine.setEnabled(this, file, false);
        } else if (Models.ready(getFilesDir(), file)) {
            Engine.setEnabled(this, file, true);
        } else {
            queue(file);
            return;
        }
        refreshList();
        idle();
    }

    /** Downloads a speech model, after any already waiting. It is enabled once it is downloaded. */
    private void queue(String file) {
        if (!pending.contains(file) && !file.equals(current)) pending.add(file);
        if (!Models.running()) startNext();
        refreshList();
    }

    private void startNext() {
        if (Models.running() || pending.isEmpty()) return;
        current = pending.removeFirst();
        release();
        stopPlaying();
        busy = false;
        Models.start(getFilesDir(), current, Engine.version(), Engine.installer(this));
        progress.run();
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
        if (Models.running()) return "Speech models: downloading";
        List<Models.Speech> usable = Engine.usable(this);
        if (usable.isEmpty()) return "Speech models: none in use";
        long size = 0;
        for (String name : new String[] { Models.VAD, Models.LID }) size += new File(getFilesDir(), name).length();
        for (Models.Speech s : usable) size += new File(getFilesDir(), s.file).length();
        return String.format(Locale.US, "Speech models: %d in use  ·  %s  ·  %d MB", usable.size(), languages(),
                Math.round(size / 1e6));
    }

    /** What to do next. */
    private void idle() {
        if (Engine.ready(this)) {
            show("Hold the mic button and speak", "Try a film title, in " + languages());
        } else {
            show("One step before you start", "Tick a speech model below. This needs the internet once.");
        }
        meter.setVisibility(View.INVISIBLE);
    }

    /** The samples of last.wav, which the service has just written; empty if there are none. */
    private short[] lastRecording() {
        try {
            byte[] wav = Files.readAllBytes(new File(getExternalFilesDir(null), "last.wav").toPath());
            short[] pcm = new short[Math.max(0, wav.length - 44) / 2];
            if (pcm.length > 0) ByteBuffer.wrap(wav, 44, pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer().get(pcm);
            return pcm;
        } catch (IOException e) {
            return new short[0];
        }
    }

    /** Plays the last recording with the same gain that the recognizer gets. */
    private void play() {
        if (busy) return;
        stopPlaying();
        short[] pcm = lastRecording();
        if (Engine.beforeRelease(pcm, pcm.length) == Engine.afterClick(pcm, pcm.length)) { help.setText("Nothing recorded yet"); return; }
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

    private void show(String state, String hint) {
        headline.setText(state);
        help.setText(hint);
    }
}
