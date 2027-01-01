package local.tinyvoice;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Catches the remote's mic button in every app. All other keys pass through. The button sends F5 unless another key
 * was set on the test screen.
 */
public class KeyService extends AccessibilityService {
    static volatile boolean held;
    private boolean leftToApp;

    static int micKey(Context context) {
        return context.getSharedPreferences("keys", MODE_PRIVATE).getInt("mic", KeyEvent.KEYCODE_F5);
    }

    static void setMicKey(Context context, int code) {
        context.getSharedPreferences("keys", MODE_PRIVATE).edit().putInt("mic", code).apply();
    }

    /** Keys that the remote needs for getting around cannot become the mic button. */
    static boolean canBeMicKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_UNKNOWN: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_POWER:
                return false;
            default:
                return true;
        }
    }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != micKey(this)) return false;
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
