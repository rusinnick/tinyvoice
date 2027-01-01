package local.tinyvoice;

import android.app.AlertDialog;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The remote's mic button, pressed outside a voice field: listens while it is held, then searches the app you pick. */
public class ListenActivity extends Panel {
    private static final String LAST = "last_target";
    static final String SEARCH = "search";
    static final long GIVE_UP_MS = 120000, MESSAGE_MS = 3500;
    static ListenActivity current;

    private enum State { IDLE, LISTENING, WORKING }

    private final Handler handler = new Handler();
    private State state = State.IDLE;
    private long workingSince;
    private AlertDialog chooser;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        current = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        start();
    }

    private void start() {
        if (state != State.IDLE) return;    // still working on the last phrase; Back cancels it
        handler.removeCallbacksAndMessages(null);
        closeChooser();
        String query = getIntent().getStringExtra(SEARCH);
        if (query != null) { choose(query); return; }
        state = State.LISTENING;
        text.setText("Listening…");
        listen();
        if (!KeyService.held) released();   // let go before this screen opened
    }

    /** The mic button was let go. */
    void released() {
        if (state != State.LISTENING) return;
        recognizer.stopListening();
        working();
    }

    private void working() {
        if (state == State.WORKING) return;
        state = State.WORKING;
        workingSince = SystemClock.elapsedRealtime();
        tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long ms = SystemClock.elapsedRealtime() - workingSince;
            if (ms >= GIVE_UP_MS) { message("I didn't catch that. Please try again"); return; }
            text.setText("Working it out… " + ms / 1000 + " s");
            handler.postDelayed(this, 500);
        }
    };

    private void stop() {
        handler.removeCallbacksAndMessages(null);
        state = State.IDLE;
        release();
    }

    private void message(String s) {
        stop();
        text.setText(s);
        handler.postDelayed(this::finish, MESSAGE_MS);
    }

    @Override public void onResults(Bundle b) {
        ArrayList<String> list = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        // The service drops the final period; a search wants no other closing punctuation either.
        String said = list == null || list.isEmpty() ? "" : list.get(0).replaceAll("[.,!?\\u2026\\s]+$", "");
        if (said.isEmpty()) { message("I didn't catch that. Please try again"); return; }
        choose(said);
    }

    /** An app that can be asked to search, and how to ask it. */
    private static final class Target {
        final String name, app;
        final Intent intent;
        Target(String name, String app, Intent intent) { this.name = name; this.app = app; this.intent = intent; }
    }

    /**
     * Every installed app that says it can search, the one picked last time first. Apps that open YouTube links get
     * the query as such a link; the rest get Android's standard search.
     */
    private List<Target> targets(String said) {
        PackageManager pm = getPackageManager();
        Map<String, Target> found = new HashMap<>();

        Intent search = new Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, said);
        for (ResolveInfo r : pm.queryIntentActivities(search, 0)) {
            ActivityInfo a = r.activityInfo;
            if (!a.exported || a.permission != null || a.packageName.equals(getPackageName())) continue;
            // Some apps have several: the one named after searching is the best bet.
            if (found.containsKey(a.packageName) && !a.name.contains("Search")) continue;
            found.put(a.packageName, new Target(a.applicationInfo.loadLabel(pm).toString(), a.packageName,
                    new Intent(search).setClassName(a.packageName, a.name)));
        }

        // Browsers open any link, so they do not count as YouTube apps.
        Set<String> browsers = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(view(Uri.parse("https://example.com/")), 0)) {
            browsers.add(r.activityInfo.packageName);
        }
        Uri youtube = Uri.parse("https://www.youtube.com/results").buildUpon()
                .appendQueryParameter("search_query", said).build();
        for (ResolveInfo r : pm.queryIntentActivities(view(youtube), 0)) {
            ActivityInfo a = r.activityInfo;
            if (!a.exported || a.permission != null || browsers.contains(a.packageName)) continue;
            found.put(a.packageName, new Target(a.applicationInfo.loadLabel(pm).toString(), a.packageName,
                    view(youtube).setPackage(a.packageName)));
        }

        List<Target> list = new ArrayList<>(found.values());
        String last = getPreferences(MODE_PRIVATE).getString(LAST, "");
        Collections.sort(list, (x, y) -> x.app.equals(last) ? -1 : y.app.equals(last) ? 1
                : x.name.compareToIgnoreCase(y.name));
        return list;
    }

    private static Intent view(Uri uri) {
        return new Intent(Intent.ACTION_VIEW, uri);     // no category: match what startActivity will
    }

    /** Asks which app to search in, unless there is only one. */
    private void choose(String said) {
        stop();
        List<Target> found = targets(said);
        if (found.isEmpty()) { message("No app that can search is installed"); return; }
        if (found.size() == 1) { search(said, found.get(0)); return; }
        String[] names = new String[found.size()];
        for (int i = 0; i < names.length; i++) names[i] = found.get(i).name;
        box.setVisibility(View.GONE);
        chooser = new AlertDialog.Builder(this)
                .setTitle("Search \u201c" + said + "\u201d in")
                .setItems(names, (dialog, i) -> search(said, found.get(i)))
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private void search(String said, Target target) {
        getPreferences(MODE_PRIVATE).edit().putString(LAST, target.app).apply();
        box.setVisibility(View.VISIBLE);
        text.setText("Searching: " + said);
        try {
            startActivity(target.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            handler.postDelayed(this::finish, 1200);
        } catch (ActivityNotFoundException e) {
            message("Cannot open " + target.name);
        }
    }

    private void closeChooser() {
        if (chooser != null) { chooser.dismiss(); chooser = null; }
        box.setVisibility(View.VISIBLE);
    }

    @Override public void onError(int code) {
        Log.w(TinyRecognitionService.TAG, "speech error " + code);
        if (code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || code == SpeechRecognizer.ERROR_NO_MATCH
                || code == SpeechRecognizer.ERROR_CLIENT) {
            message("I didn't hear anything. Hold the button while you speak");
        } else if (code == SpeechRecognizer.ERROR_NETWORK) {
            message("Open Tiny Voice to download the speech models");
        } else {
            message("Speech recognition failed (error " + code + ")");
        }
    }

    @Override protected void onStop() { super.onStop(); if (!isFinishing()) finish(); }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        closeChooser();
        if (current == this) current = null;
        super.onDestroy();
    }
}
