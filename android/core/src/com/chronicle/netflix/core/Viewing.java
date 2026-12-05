package com.chronicle.netflix.core;

import java.util.ArrayList;
import java.util.List;

/** One movie or episode being watched. Times are seconds on a clock that only goes forward. */
public final class Viewing {
    /** Two length estimates must agree this closely. */
    static final double AGREE = 15;
    private static final int KEPT = 40;

    public final double started;
    public String title;
    double titleAt = -100;
    public int year;
    public boolean isEpisode;
    public int season, episode;
    public String episodeTitle = "";
    final List<Integer> estimates = new ArrayList<>();
    /** Netflix said playback ended. */
    public boolean ended;
    /** Netflix's media session stopped or went away. */
    public boolean left;
    /** Netflix's session really stopped. What plays next may be anything, so only the title
     *  spoken again, or a time left that fits, makes it this viewing once more. */
    boolean stopped;
    /** The session has gone away at least once since the title was last confirmed. */
    boolean hasLeft;
    /** When "Loading video" was heard again (a seek, or something else starting), or -1. */
    double reloadedAt = -1;
    /** The position fell back to the start without a seek: probably something else now. */
    public boolean restarted;
    /** An episode marker in an unknown form: nothing is sent, rather than guessing. */
    public boolean unsupported;
    /** Last position seen while playing or paused, in seconds; -1 before the first. */
    public double position = -1;
    double positionAt, firstPositionAt = -1;
    public boolean playing;
    /** The last position sample said paused; buffering and the like are neither. */
    boolean paused;

    Viewing(double started) { this.started = started; }

    void estimate(int length) {
        if (length <= 0) return;
        estimates.add(length);
        if (estimates.size() > KEPT) estimates.remove(0);
    }

    /** Median of the largest group of agreeing estimates, or -1. One settled estimate is
     *  enough: a movie played straight through is only told its time left once. */
    public int length() {
        List<Integer> best = new ArrayList<>();
        for (int centre : estimates) {
            List<Integer> group = new ArrayList<>();
            for (int e : estimates) if (Math.abs(e - centre) <= AGREE) group.add(e);
            if (group.size() > best.size()) best = group;
        }
        if (best.isEmpty()) return -1;
        java.util.Collections.sort(best);
        return best.get(best.size() / 2);
    }

    /** 0 to 100, or -1 while the title's length or the position is unknown or impossible. */
    public double percent() {
        int length = length();
        if (length <= 0 || position < 0 || position > length + 60) return -1;
        return Math.min(100, 100 * position / length);
    }
}
