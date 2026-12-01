package com.chronicle.netflixprobe;

import android.content.ComponentName;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.util.Log;
import java.util.List;

/** Can an app with notification access read another app's media session itself? Logs only
 *  package name, state and position. Never reads notifications or media metadata. */
public class Listen extends NotificationListenerService {
    private static final String TAG = "NfProbeSession";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSessionManager manager;
    private String last = "";

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            report();
            handler.postDelayed(this, 1000);
        }
    };

    @Override public void onListenerConnected() {
        Log.i(TAG, "listener connected");
        manager = getSystemService(MediaSessionManager.class);
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    @Override public void onListenerDisconnected() {
        handler.removeCallbacks(poll);
        Log.i(TAG, "listener disconnected");
    }

    private void report() {
        List<MediaController> sessions;
        try {
            sessions = manager.getActiveSessions(new ComponentName(this, Listen.class));
        } catch (SecurityException e) {
            Log.i(TAG, "refused: " + e.getMessage());
            return;
        }
        StringBuilder line = new StringBuilder("sessions=" + sessions.size());
        for (MediaController c : sessions) {
            PlaybackState s = c.getPlaybackState();
            line.append(" | ").append(c.getPackageName());
            if (s == null) { line.append(" no state"); continue; }
            long now = s.getPosition();
            if (s.getState() == PlaybackState.STATE_PLAYING) {
                now += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime())
                        * s.getPlaybackSpeed());
            }
            line.append(" state=").append(s.getState()).append(" position=").append(s.getPosition())
                    .append(" live=").append(now);
        }
        if (!line.toString().equals(last)) Log.i(TAG, line.toString());
        last = line.toString();
    }
}
