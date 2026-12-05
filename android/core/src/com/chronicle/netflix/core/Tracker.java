package com.chronicle.netflix.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/** Joins spoken phrases and media-session positions into one viewing. Not thread safe: the
 *  caller uses one thread. All times are seconds on the same forward-only clock. */
public final class Tracker {
    /** Android's PlaybackState numbers; GONE means Netflix has no media session. */
    public static final int GONE = -1, NONE = 0, STOPPED = 1, PAUSED = 2, PLAYING = 3;
    /** The title is spoken within this many seconds of a control hint. */
    static final double TITLE_WINDOW = 1.5;
    /** Seconds before the media session can be trusted after a change. */
    static final double SETTLE = 6;
    /** A position sample older than this says nothing about now. */
    private static final double STALE = 4;
    private static final double SEEK_GRACE = 15;
    /** After a second "Loading video", how long other content may announce itself. */
    private static final double RELOAD_WINDOW = 30;
    /** Within that time, a move this big without a seek means other content. */
    private static final double RELOAD_JUMP = 60;
    private static final int HEARD = 60;
    /** A resumed viewing starts this close to where it was stopped. */
    private static final double RESUME_NEAR = 90;
    /** A time left that puts the length this far out belongs to something else. */
    private static final double OTHER_LENGTH = 120;

    private static final class Sample {
        final double t, position; final int state;
        Sample(double t, int state, double position) {
            this.t = t; this.state = state; this.position = position;
        }
    }

    private Viewing current;
    private final Deque<Sample> samples = new ArrayDeque<>();
    private final Deque<Phrase> heard = new ArrayDeque<>();
    private double hintAt = -100, skippedAt = -100, candidateAt = -100;
    private String candidate;
    private Phrase.Kind lastKind;
    private boolean scrubbing, onProfiles;
    private double pendingAt;
    private int pendingLeft, pendingState;
    private boolean pending;

    public Viewing current() { return current; }

    /** The media session as it is now. Position is the live position in seconds. */
    public void sample(double t, int state, double position) {
        samples.addLast(new Sample(t, state, position));
        while (samples.peekFirst().t < t - 60) samples.removeFirst();
        settle(t);
        Viewing v = current;
        if (v == null || v.ended) return;
        if (state == GONE || state == NONE || state == STOPPED || position <= 0) {
            // Netflix resets to 0 or removes the session when left: keep what was seen
            if (v.position >= 0) v.left = v.hasLeft = true;
            v.playing = false;
            if (state != PLAYING && state != PAUSED && v.position >= 0
                    && t - skippedAt > SEEK_GRACE)
                v.stopped = true;
            return;
        }
        if (v.stopped) { v.playing = false; return; }
        if (v.left) {
            // carry on only if this is plainly where the viewing was
            if (v.length() > 0
                    && Math.abs(position - v.position) > 30 + Math.min(t - v.positionAt, 30))
                return;
            v.left = false;
        }
        // before there is a name, a vanished position was only the player settling
        if (v.title == null) v.hasLeft = false;
        int length = v.length();
        boolean unannounced = length > 0 && t - skippedAt > SEEK_GRACE;
        boolean fellBack = v.position > 0.8 * length && position < 0.05 * length;
        boolean movedOnReload = reloading(v, t)
                && Math.abs(position - v.position) > RELOAD_JUMP + t - v.positionAt;
        if (!v.restarted && unannounced && (fellBack || movedOnReload)) {
            v.restarted = true; // no seek was announced: likely something else now
        }
        if (v.restarted) { v.playing = false; return; }
        v.position = position;
        v.positionAt = t;
        if (v.firstPositionAt < 0) v.firstPositionAt = t;
        v.playing = state == PLAYING;
        v.paused = state == PAUSED;
    }

    /** Pairs a held time-remaining with the position once the position has caught up.
     *  Netflix speaks before the media session moves after a start or a seek. */
    private void settle(double now) {
        if (!pending || now < pendingAt + SETTLE) return;
        pending = false;
        if (current == null || current.ended || current.left && !current.stopped
                || current.restarted) return;
        double when = pendingAt + SETTLE;
        Sample best = null;
        for (Iterator<Sample> i = samples.descendingIterator(); i.hasNext();) {
            Sample s = i.next();
            if (s.t <= when + 1) { best = s; break; }
        }
        if (best == null || when - best.t > STALE || best.state != pendingState
                || best.position <= 0) return;
        double position = best.position
                + (best.state == PLAYING ? when - best.t : 0);
        double played = pendingState == PLAYING ? SETTLE : 0;
        int length = (int) Math.round(position - played + pendingLeft);
        int known = current.length();
        if (current.stopped) {
            if (known > 0 && Math.abs(length - known) <= Viewing.AGREE
                    && Math.abs(position - current.position) <= RESUME_NEAR) {
                current.stopped = false; // plainly the same one, resumed
                current.left = false;
            } else {
                replace(now);
            }
        } else if (known > 0 && Math.abs(length - known) > OTHER_LENGTH) {
            replace(now); // the name belonged to what played before
        }
        current.estimate(length);
    }

    /** Something else is on screen and nothing has named it. */
    private void replace(double t) {
        Phrase.Kind last = lastKind;
        begin(t);
        lastKind = last;
    }

    /** One phrase Netflix spoke. */
    public Phrase.Kind say(double t, CharSequence spoken) {
        Phrase p = Phrase.classify(spoken);
        settle(t);
        switch (p.kind) {
            case PLAYING: case PAUSED: case SKIPPED: case SCRUB: case END: case LOADING:
            case BROWSE:
                pending = false; // something changed before the position settled
                break;
            default:
                break;
        }
        switch (p.kind) {
            case BROWSE: current = null; onProfiles = false; break;
            case PROFILES: current = null; onProfiles = true; heard.clear(); break;
            case DETAILS:
                onProfiles = false;
                // the player is not on screen: a preview's position must not count
                if (current != null && current.position >= 0)
                    current.left = current.hasLeft = true;
                break;
            case LOADING:
                onProfiles = false;
                if (current == null || current.ended || current.hasLeft || current.restarted)
                    begin(t);
                else if (current.title != null) current.reloadedAt = t;
                break;
            case SCRUB: scrubbing = true; break;
            case SKIPPED: skippedAt = t; break;
            default: break;
        }
        Viewing v = current;
        if (v == null || v.ended) {
            if (!onProfiles && (p.kind == Phrase.Kind.OTHER || p.kind == Phrase.Kind.KIND
                    || p.kind == Phrase.Kind.YEAR)) {
                heard.addLast(p);
                while (heard.size() > HEARD) heard.removeFirst();
            }
            return p.kind;
        }
        switch (p.kind) {
            case PLAYING: scrubbing = false; v.left = v.stopped; break;
            case PAUSED: v.left = v.stopped; v.playing = false; break;
            case SKIPPED: // it was a seek
                v.restarted = false;
                v.reloadedAt = -1;
                break;
            case HINT: hintAt = t; break;
            case EPISODE: episode(t, p); break;
            case EPISODE_UNKNOWN:
                if (!v.isEpisode && t - candidateAt <= TITLE_WINDOW) v.unsupported = true;
                break;
            case END: v.ended = true; v.playing = false; break;
            case OTHER: case YEAR:
                if (t - hintAt <= TITLE_WINDOW) title(t, p.text);
                break;
            case REMAINING:
                if ((lastKind == Phrase.Kind.PLAYING || lastKind == Phrase.Kind.PAUSED)
                        && !scrubbing && (!v.restarted || reloading(v, t))) {
                    pending = true;
                    pendingAt = t;
                    pendingLeft = p.seconds;
                    pendingState = lastKind == Phrase.Kind.PLAYING ? PLAYING : PAUSED;
                }
                break;
            default: break;
        }
        lastKind = p.kind;
        return p.kind;
    }

    private Viewing begin(double t) {
        current = new Viewing(t);
        pending = false;
        candidate = null;
        lastKind = Phrase.Kind.LOADING;
        return current;
    }

    /** A new viewing noticed from its announcements. A time left spoken just before
     *  belongs to it. */
    private Viewing switchTo(double t) {
        boolean keep = pending && t - pendingAt <= 2 * TITLE_WINDOW;
        Viewing next = begin(t);
        pending = keep;
        return next;
    }

    private static boolean reloading(Viewing v, double t) {
        return v.reloadedAt >= 0 && t - v.reloadedAt <= RELOAD_WINDOW;
    }

    /** Netflix named this viewing again: it is still the one on screen. */
    private static void carryOn(Viewing v) {
        v.left = v.hasLeft = v.restarted = v.stopped = false;
        v.reloadedAt = -1;
    }

    private void title(double t, String text) {
        Viewing v = current;
        candidate = text;
        candidateAt = t;
        hintAt = -100;
        if (v.title == null && v.stopped) v = switchTo(t); // its lengths were another's
        if (v.title != null) {
            if (v.title.equals(text)) {
                carryOn(v);
                return;
            }
            // A different name mid-viewing is only believed once the old one may be over.
            if (!v.hasLeft && !v.restarted && !reloading(v, t)) return;
            v = switchTo(t);
        }
        v.title = text;
        v.titleAt = t;
        v.year = yearFor(text);
    }

    private void episode(double t, Phrase p) {
        Viewing v = current;
        boolean named = candidate != null && t - candidateAt <= TITLE_WINDOW;
        if (v.isEpisode && (v.season != p.season || v.episode != p.episode)) {
            // the next episode started without a new "Loading video"
            String show = named ? candidate : v.title;
            v = switchTo(t);
            v.title = show;
            v.titleAt = t;
        } else if (v.isEpisode) {
            carryOn(v);
        }
        v.isEpisode = true;
        v.season = p.season;
        v.episode = p.episode;
        v.episodeTitle = p.text;
        v.year = 0;
    }

    /** The year on the browse row that named this title, if one was spoken. */
    private int yearFor(String title) {
        List<Phrase> list = new ArrayList<>(heard);
        for (int i = list.size() - 1; i >= 0; i--) {
            Phrase.Kind kind = list.get(i).kind;
            if (kind != Phrase.Kind.OTHER && kind != Phrase.Kind.YEAR
                    || !list.get(i).text.equals(title))
                continue;
            for (int j = i + 1; j < Math.min(list.size(), i + 9); j++) {
                if (list.get(j).kind == Phrase.Kind.KIND && list.get(j).text.equals("Movie")) {
                    for (int k = j + 1; k < Math.min(list.size(), j + 3); k++)
                        if (list.get(k).kind == Phrase.Kind.YEAR) return list.get(k).year;
                    return 0;
                }
            }
        }
        return 0;
    }
}
