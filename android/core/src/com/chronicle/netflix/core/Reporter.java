package com.chronicle.netflix.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** When to send, following the Kodi scrobbler: once the movie or episode is identified,
 *  every 30 s while playing, at once on a jump, once where it is paused, and once at the
 *  end or when it is left. Chronicle marks it watched, using the setting that goes with
 *  each report (see Watched). */
public final class Reporter {
    static final double INTERVAL = 30, MIN_GAP = 15, JUMP = 5;
    /** The episode marker follows the title, so wait before deciding it is a movie. */
    static final double TITLE_WAIT = 3;
    /** Identified this soon after the first position, and this far in: a resume. */
    static final double RESUME_WINDOW = 20, RESUME_AT = 5;
    /** Added to the device's name, so Chronicle shows where the playback came from. */
    private static final String SOURCE = " \u00b7 Netflix";

    public static final class Report {
        public final Viewing viewing;
        public final boolean last;
        public final double percent;
        public final Map<String, Object> body;
        Report(Viewing viewing, boolean last, double percent, Map<String, Object> body) {
            this.viewing = viewing;
            this.last = last;
            this.percent = percent;
            this.body = body;
        }
    }

    private Viewing viewing;
    private boolean started, finished;
    private double sentAt, sentPercent;
    /** The position, in seconds, at the last report or skipped opening report. */
    private double sentPosition;

    /** What to send now about the viewing, or null. */
    public Report poll(double now, Viewing v, String deviceName) {
        if (v == null) return null;
        if (v != viewing) {
            viewing = v;
            started = finished = false;
        }
        double percent = v.percent();
        if (finished || v.unsupported || v.title == null || percent < 0) return null;
        if (v.ended) {
            finished = true;
            return report(v, true, percent, deviceName);
        }
        if (v.restarted || now - v.titleAt < TITLE_WAIT) return null;
        if (v.left) {
            // backed out: say where it was left, which also holds still until it resumes
            if (!started || percent == sentPercent) return null;
            sent(now, v, percent);
            return report(v, true, percent, deviceName);
        }
        if (!started) {
            started = true;
            sent(now, v, percent);
            if (now - v.firstPositionAt <= RESUME_WINDOW && percent >= RESUME_AT) return null;
            return report(v, false, percent, deviceName);
        }
        if (now - sentAt < MIN_GAP) return null;
        if (v.paused) {
            // say where, unless already said; a new length estimate alone is not news
            if (Math.abs(v.position - sentPosition) < 1) return null;
        } else {
            if (!v.playing) return null;
            if (now - sentAt < INTERVAL && Math.abs(percent - sentPercent) < JUMP) return null;
        }
        sent(now, v, percent);
        return report(v, false, percent, deviceName);
    }

    private void sent(double now, Viewing v, double percent) {
        sentAt = now;
        sentPercent = percent;
        sentPosition = v.position;
    }

    private static Report report(Viewing v, boolean last, double percent, String deviceName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", v.title);
        body.put("mediaType", v.isEpisode ? "episode" : "movie");
        body.put("progressPercent", Math.floor(percent * 100) / 100);
        body.put("deviceName", deviceName + SOURCE);
        if (v.isEpisode) {
            body.put("season", v.season);
            body.put("episode", v.episode);
            if (!v.episodeTitle.isEmpty()) body.put("episodeTitle", v.episodeTitle);
        } else if (v.year > 0) {
            body.put("year", v.year);
        }
        return new Report(v, last, percent, body);
    }
}
