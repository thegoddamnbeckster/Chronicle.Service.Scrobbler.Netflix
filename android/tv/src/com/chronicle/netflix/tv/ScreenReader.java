package com.chronicle.netflix.tv;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/** Its presence makes Netflix turn voice guidance on. It cannot read the screen, ignores
 *  every event, and never speaks. Because Android keeps it running, it also keeps the app
 *  watching Netflix's playback position. */
public class ScreenReader extends AccessibilityService {
    private static final String TAG = "ChronicleNetflix";
    static volatile ScreenReader running;

    @Override protected void onServiceConnected() {
        Log.i(TAG, "screen reader connected");
        running = this;
        Hub.get(this).startWatching();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        running = null;
        Hub.get(this).stopWatching();
        Log.i(TAG, "screen reader stopped");
        super.onDestroy();
    }
}
