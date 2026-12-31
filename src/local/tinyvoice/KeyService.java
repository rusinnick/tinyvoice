package local.tinyvoice;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.media.AudioManager;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Catches the remote's mic button, which sends F5, in every app. All other keys pass through. */
public class KeyService extends AccessibilityService {
    static final int MIC_KEY = KeyEvent.KEYCODE_F5;
    static volatile boolean held;
    private boolean leftToApp;

    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != MIC_KEY) return false;
        if (TestActivity.inFront) return false;     // the test screen handles it itself
        // An app's own mic button is already listening: the press only wakes the remote's mic for it.
        // Opening our panel would take the screen away from that app and cut its recording off.
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            leftToApp = ListenActivity.current == null && !((AudioManager) getSystemService(AUDIO_SERVICE))
                    .getActiveRecordingConfigurations().isEmpty();
        }
        if (leftToApp) return true;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && !held) {
            held = true;
            startActivity(new Intent(this, ListenActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            held = false;
            ListenActivity a = ListenActivity.current;
            if (a != null) a.released();
        }
        return true;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
}
