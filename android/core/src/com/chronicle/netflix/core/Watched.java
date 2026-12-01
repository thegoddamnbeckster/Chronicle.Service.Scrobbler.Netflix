package com.chronicle.netflix.core;

/** The progress at which this device counts a play as watched. It goes with every report
 *  and Chronicle judges the report by it. The range and steps are the Kodi scrobbler's. */
public final class Watched {
    private Watched() { }

    public static final int DEFAULT = 90, MIN = 50, MAX = 100, STEP = 5;

    public static int clamp(int percent) {
        return Math.max(MIN, Math.min(MAX, percent));
    }
}
