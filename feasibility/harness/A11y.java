package com.chronicle.netflixprobe;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/** Logs whatever text Netflix exposes to a screen reader. Never speaks. */
public class A11y extends AccessibilityService {
    private static final String TAG = "NfProbeA11y";
    private static final String NETFLIX = "com.netflix.ninja";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastEvent = "";
    private String lastTree = "";

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            dumpTree();
            handler.postDelayed(this, 2000);
        }
    };

    @Override protected void onServiceConnected() {
        Log.i(TAG, "connected");
        handler.post(poll);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (!NETFLIX.contentEquals(String.valueOf(e.getPackageName()))) return;
        String line = AccessibilityEvent.eventTypeToString(e.getEventType())
                + " class=" + e.getClassName() + " text=" + e.getText()
                + " desc=" + e.getContentDescription();
        if (!line.equals(lastEvent)) log("event " + line);
        lastEvent = line;
    }

    private void dumpTree() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !NETFLIX.contentEquals(String.valueOf(root.getPackageName()))) return;
        StringBuilder text = new StringBuilder();
        int count = walk(root, text, 0);
        String tree = "nodes=" + count + " " + text;
        if (!tree.equals(lastTree)) log("tree " + tree);
        lastTree = tree;
    }

    private int walk(AccessibilityNodeInfo node, StringBuilder text, int depth) {
        if (node == null || depth > 40) return 0;
        if (node.getText() != null) text.append(" [t:").append(node.getText()).append(']');
        if (node.getContentDescription() != null)
            text.append(" [d:").append(node.getContentDescription()).append(']');
        int count = 1;
        for (int i = 0; i < node.getChildCount(); i++)
            count += walk(node.getChild(i), text, depth + 1);
        return count;
    }

    private static void log(String s) {
        Log.i(TAG, s.length() > 3500 ? s.substring(0, 3500) : s);
    }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        handler.removeCallbacks(poll);
        super.onDestroy();
    }
}
