package com.chronicle.netflix.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Notices that Netflix has been playing for minutes while nothing could be reported about
 *  it, so Chronicle can be told. Once per fault: not again until something is identified.
 *  It keeps only what kinds of phrase were heard and when, never their text. */
final class Unnamed {
    /** This much playback without a name. Netflix's previews are shorter. */
    static final long LIMIT = 300_000;
    private static final long KEPT = 600_000;
    private static final int HEARD = 40;
    /** A longer silence between two samples is not counted as playback. */
    private static final long GAP = 10_000;
    /** Falling back this far in seconds means something else started. */
    private static final double BACK = 30;

    private static final class Signal {
        final long at; final Phrase.Kind kind;
        Signal(long at, Phrase.Kind kind) { this.at = at; this.kind = kind; }
    }

    private final Deque<Signal> heard = new ArrayDeque<>();
    private long played, lastAt = -1;
    private double lastPosition;
    private boolean told;

    void heard(Phrase.Kind kind, long mono) {
        heard.addLast(new Signal(mono, kind));
        trim(mono);
        // the player is not on screen: what moves now is a preview
        if (kind == Phrase.Kind.BROWSE || kind == Phrase.Kind.DETAILS
                || kind == Phrase.Kind.PROFILES) played = 0;
    }

    /** One look at the media session. True when it is time to tell Chronicle. */
    boolean sample(int state, double position, long mono, Viewing v) {
        if (identified(v)) {
            played = 0;
            told = false;
            lastAt = -1;
            return false;
        }
        // after the announced end come the credits, which need no name
        if (v != null && v.ended || state == Tracker.GONE || state == Tracker.NONE
                || state == Tracker.STOPPED || position <= 0) {
            played = 0;
            lastAt = -1;
            return false;
        }
        if (state != Tracker.PLAYING) { // paused, buffering, seeking: wait
            lastAt = -1;
            return false;
        }
        if (lastAt >= 0) {
            double moved = position - lastPosition;
            long passed = mono - lastAt;
            if (moved < -BACK) played = 0;
            else if (moved > 0 && passed <= GAP) played += Math.min(passed, (long) (moved * 1000));
        }
        lastAt = mono;
        lastPosition = position;
        if (told || played < LIMIT) return false;
        told = true;
        return true;
    }

    /** True if reports can be made about this viewing. */
    private static boolean identified(Viewing v) {
        return v != null && !v.ended && !v.left && !v.restarted && !v.unsupported
                && v.title != null && v.percent() >= 0;
    }

    long playedSeconds() { return played / 1000; }

    /** The recent phrases, oldest first, as {kind, secondsAgo}. */
    List<Map<String, Object>> signals(long mono) {
        trim(mono);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Signal s : heard) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("kind", s.kind.name());
            one.put("secondsAgo", Math.max(0, (mono - s.at) / 1000));
            out.add(one);
        }
        return out;
    }

    /** The same, as one line for the log. */
    String trail(long mono) {
        StringBuilder line = new StringBuilder();
        for (Map<String, Object> s : signals(mono))
            line.append(line.length() == 0 ? "" : ", ")
                    .append(s.get("kind")).append(' ').append(s.get("secondsAgo")).append("s ago");
        return line.length() == 0 ? "nothing" : line.toString();
    }

    private void trim(long mono) {
        while (!heard.isEmpty()
                && (heard.size() > HEARD || mono - heard.peekFirst().at > KEPT))
            heard.removeFirst();
    }
}
