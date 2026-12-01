package com.chronicle.netflix.tv;

import android.service.notification.NotificationListenerService;
import android.util.Log;

/** Exists only so the app may ask Android for media sessions. It asks to be disconnected
 *  as soon as Android connects it, and has no code that receives or reads notifications. */
public class PlaybackListener extends NotificationListenerService {
    private static final String TAG = "ChronicleNetflix";

    @Override public void onListenerConnected() {
        Log.i(TAG, "listener connected, asking to be disconnected");
        requestUnbind();
    }
}
