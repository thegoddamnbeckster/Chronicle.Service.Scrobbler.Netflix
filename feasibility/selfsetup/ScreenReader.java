package com.chronicle.netflixsetup;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/** Its presence makes Netflix turn voice guidance on. It cannot read the screen, ignores
 *  every event, and never speaks. Because Android keeps it running, it also polls
 *  Netflix's playback position. */
public class ScreenReader extends AccessibilityService {
    private static final String TAG = "NfSetupSession";
    static volatile ScreenReader running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String last = "";

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            report();
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onServiceConnected() {
        Log.i(TAG, "screen reader connected");
        running = this;
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    private void report() {
        String line;
        try {
            StringBuilder netflix = new StringBuilder();
            for (MediaController c : getSystemService(MediaSessionManager.class)
                    .getActiveSessions(new ComponentName(this, PlaybackListener.class))) {
                if (!Setup.NETFLIX.equals(c.getPackageName())) continue;
                PlaybackState s = c.getPlaybackState();
                netflix.append(s == null ? " no state"
                        : " state=" + s.getState() + " position=" + s.getPosition());
            }
            line = "readable, netflix:" + (netflix.length() == 0 ? " none" : netflix);
        } catch (SecurityException e) {
            line = "refused";
        }
        if (!line.equals(last)) Log.i(TAG, line);
        last = line;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        running = null;
        handler.removeCallbacks(poll);
        Log.i(TAG, "screen reader stopped");
        super.onDestroy();
    }
}
