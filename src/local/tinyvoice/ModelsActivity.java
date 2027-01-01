package local.tinyvoice;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.List;

/**
 * Which speech model the recognizer uses: one file per set of languages, all the ones TinyASR offers. A model is
 * downloaded the first time it is chosen.
 */
public class ModelsActivity extends Activity {
    private static final int WHITE = Color.WHITE, GREY = 0xFF9AA0A6, ACCENT = 0xFF8AB4F8, CARD = 0xFF303134;

    private LinearLayout list;
    private TextView status;
    private Button check;
    private final Handler handler = new Handler();

    /** Follows a download or update until it ends, then shows the list again. */
    private final Runnable progress = new Runnable() {
        @Override public void run() {
            boolean running = Models.running();
            check.setEnabled(!running);
            if (running) {
                boolean checking = Models.percent() >= 100;
                status.setText(checking ? "Almost done…" : "Downloading… " + Models.percent() + "%");
                handler.postDelayed(this, 500);
            } else {
                status.setText(Models.result() == null ? "" : Models.result());
                refresh();
            }
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(0xFF202124);
        page.setPadding(dp(48), dp(24), dp(48), dp(24));

        page.addView(label("Speech model", 32, WHITE));
        page.addView(label("Choose the languages to recognize. A model is downloaded the first time you choose it.",
                18, GREY));

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        check = button("Check for updates", v -> {
            if (Models.running()) return;
            Models.start(getFilesDir(), Engine.selected(this), Engine.version(), Engine.installer(this));
            progress.run();
        });
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-2, -2);
        c.topMargin = dp(16);
        page.addView(check, c);
        status = label("", 16, GREY);
        status.setPadding(0, dp(8), 0, 0);
        page.addView(status);
        setContentView(page);
    }

    @Override protected void onResume() {
        super.onResume();
        progress.run();
    }

    @Override protected void onPause() {
        handler.removeCallbacks(progress);
        super.onPause();
    }

    /** One button per speech model: the languages, and whether it is in use or downloaded. */
    private void refresh() {
        list.removeAllViews();
        File dir = getFilesDir();
        String chosen = Engine.selected(this);
        List<Models.Speech> speeches = Models.cached(dir, Engine.version());
        if (speeches.isEmpty()) {
            list.addView(label("The list of models is not here yet. Press Check for updates, with the internet.",
                    18, GREY));
        }
        for (Models.Speech s : speeches) {
            boolean ready = Models.ready(dir, s.file);
            String state = s.file.equals(chosen) && ready ? "In use"
                    : ready ? "Downloaded" : "Not downloaded yet";
            Button b = button(s.names() + "\n" + state + "  ·  " + s.file, v -> choose(s.file));
            b.setEnabled(!Models.running());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(900), -2);
            p.bottomMargin = dp(8);
            list.addView(b, p);
        }
    }

    /** Uses a downloaded model at once, or downloads it first. */
    private void choose(String speech) {
        if (Models.running()) return;
        if (Models.ready(getFilesDir(), speech)) {
            if (!speech.equals(Engine.selected(this))) Engine.select(this, speech);
            status.setText("Using this model from now on");
            refresh();
            return;
        }
        Models.start(getFilesDir(), speech, Engine.version(), Engine.installer(this));
        progress.run();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String words, int size, int color) {
        TextView view = new TextView(this);
        view.setText(words);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(16));
        return shape;
    }

    /** A button whose focus is easy to see from across the room: it turns blue. */
    private Button button(String words, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(words);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setTextColor(new ColorStateList(new int[][] { { android.R.attr.state_focused }, {} },
                new int[] { 0xFF202124, WHITE }));
        StateListDrawable back = new StateListDrawable();
        back.addState(new int[] { android.R.attr.state_focused }, rounded(ACCENT));
        back.addState(new int[] {}, rounded(CARD));
        b.setBackground(back);
        b.setPadding(dp(24), dp(12), dp(24), dp(12));
        b.setOnClickListener(click);
        return b;
    }
}
