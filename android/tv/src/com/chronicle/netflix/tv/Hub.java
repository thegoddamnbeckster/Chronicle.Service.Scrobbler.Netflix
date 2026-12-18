package com.chronicle.netflix.tv;

import android.content.ComponentName;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import com.chronicle.netflix.core.ChronicleClient;
import com.chronicle.netflix.core.Outbox;
import com.chronicle.netflix.core.Phrase;
import com.chronicle.netflix.core.Scrobbler;
import com.chronicle.netflix.core.Sender;
import com.chronicle.netflix.core.Tracker;
import java.io.File;

/** The one meeting place of the app's parts. Phrases and positions are handled on one
 *  thread, deliveries to Chronicle on another. */
final class Hub {
    private static final String TAG = "ChronicleNetflix";
    private static Hub instance;

    final Store store;
    final com.chronicle.netflix.core.Log log;
    final Outbox outbox;
    private final Context context;
    private final Scrobbler scrobbler;
    private final Sender sender;
    private final Handler tracking, sending;
    private volatile ChronicleClient client; // replaced on the sending thread only
    private volatile boolean polling;
    private boolean refused;

    static synchronized Hub get(Context context) {
        if (instance == null) instance = new Hub(context.getApplicationContext());
        return instance;
    }

    private Hub(Context context) {
        this.context = context;
        store = new Store(context);
        log = new com.chronicle.netflix.core.Log(new File(context.getFilesDir(), "chronicle.log"));
        outbox = new Outbox(new File(context.getFilesDir(), "outbox.json"), Outbox.CAP, log);
        sender = new Sender(outbox, store, store, log);
        tracking = thread("tracking");
        sending = thread("sending");
        scrobbler = new Scrobbler(outbox, store, store, log, this::send, notice -> {
            sender.unidentified(notice);
            send();
        }, word -> {
            sender.stopped(word);
            if (word != null) send();
        });
        sending.post(this::connect);
    }

    private static Handler thread(String name) {
        HandlerThread thread = new HandlerThread(name);
        thread.start();
        return new Handler(thread.getLooper());
    }

    /** One phrase from Netflix. Only what kind it was is ever logged. */
    void phrase(CharSequence text) {
        String copy = text.toString();
        long at = SystemClock.elapsedRealtime();
        tracking.post(() -> guard(() -> {
            Phrase.Kind kind = scrobbler.phrase(copy, at);
            android.util.Log.d(TAG, "heard " + kind);
        }));
    }

    /** Watches Netflix's playback position until stopWatching. */
    void startWatching() {
        polling = true;
        tracking.removeCallbacks(poll);
        tracking.post(poll);
    }

    void stopWatching() {
        polling = false;
        tracking.removeCallbacks(poll);
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!polling) return;
            boolean[] there = new boolean[1];
            guard(() -> there[0] = readPosition());
            tracking.postDelayed(this, there[0] || scrobbler.watching() ? 1000 : 3000);
        }
    };

    /** Passes the position on. True if Netflix has a media session. */
    private boolean readPosition() {
        MediaController netflix = null;
        try {
            for (MediaController c : context.getSystemService(MediaSessionManager.class)
                    .getActiveSessions(new ComponentName(context, PlaybackListener.class))) {
                if (!Setup.NETFLIX.equals(c.getPackageName())) continue;
                PlaybackState s = c.getPlaybackState();
                if (netflix == null || s != null && s.getState() == PlaybackState.STATE_PLAYING)
                    netflix = c;
            }
            refused = false;
        } catch (SecurityException e) {
            if (!refused) log.line("no notification access: the position cannot be read");
            refused = true;
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        PlaybackState s = netflix == null ? null : netflix.getPlaybackState();
        if (s == null) {
            scrobbler.sample(Tracker.GONE, 0, now);
            return netflix != null;
        }
        double position = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING && position > 0
                && s.getLastPositionUpdateTime() > 0)
            position += (now - s.getLastPositionUpdateTime()) * (double) s.getPlaybackSpeed();
        scrobbler.sample(s.getState(), position / 1000, now);
        return true;
    }

    /** This process is the TV's speech engine, so a fault in reporting must not end it. */
    private void guard(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            StackTraceElement[] at = e.getStackTrace();
            log.line("fault: " + e.getClass().getSimpleName()
                    + (at.length > 0 ? " at " + at[0] : ""));
        }
    }

    /** Saves a new pairing and delivers with it. Runs on the sending thread, so no delivery
     *  can mix the new key with the old address. */
    void register(String address, String key, java.util.function.Consumer<Exception> done) {
        sending.post(() -> {
            try {
                // reports still waiting stay: a server that moved gets them
                store.register(address, key);
                log.line("signed in to Chronicle");
                connect();
                done.accept(null);
            } catch (Exception e) {
                log.line("the key could not be saved: " + e.getClass().getSimpleName());
                done.accept(e);
            }
        });
    }

    /** Starts, or restarts, delivery with the saved pairing. */
    void resume() { sending.post(this::connect); }

    /** Cancels any request in progress and delivers nothing more until resume. */
    void stop() {
        stopWatching();
        sender.connect(null);
        ChronicleClient now = client;
        if (now != null) now.close();
    }

    private void connect() {
        if (client != null) client.close();
        client = null;
        String address = store.address();
        if (address != null && store.setUp()) client = new ChronicleClient(address);
        sender.connect(client);
        send();
    }

    private void send() {
        sending.removeCallbacks(step);
        sending.post(step);
    }

    private final Runnable step = new Runnable() {
        @Override public void run() {
            long[] next = { Sender.FIRST_RETRY };
            guard(() -> next[0] = sender.step());
            long wait = next[0];
            if (wait == Sender.IDLE) return;
            sending.removeCallbacks(this);
            sending.postDelayed(this, wait);
        }
    };
}
