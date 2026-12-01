package com.chronicle.netflix.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One phrase Netflix on Android TV spoke (English), and what it means. Netflix is not
 *  consistent about spacing and punctuation, so the matching tolerates both. Phrase text can
 *  hold anything on screen, profile names included: it is never logged. */
public final class Phrase {
    public enum Kind {
        DETAILS, LOADING, PLAYING, PAUSED, END, REMAINING, SKIPPED, SCRUB, HINT, PROMPT,
        PROFILES, BROWSE, EPISODE, EPISODE_UNKNOWN, KIND, YEAR, RUNTIME, OTHER
    }

    /** S3: E1 "Name", with straight or curly quotes. */
    private static final Pattern EPISODE = Pattern.compile(
            "^S(\\d{1,4})\\s*:\\s*E(\\d{1,5})\\b\\s*[\"“]?(.*?)[\"”]?$");
    /** Looks like an episode marker in a form this app does not know. */
    private static final Pattern OTHER_EPISODE = Pattern.compile(
            "^(S\\d+\\s*:|E\\d+\\b|Ep\\.?\\s*\\d+\\b|Episode\\s+\\d+\\b).*");
    private static final Pattern TIME = Pattern.compile("(\\d{1,5})\\s*(hour|minute|second)s?");
    private static final Pattern SPACES = Pattern.compile("[\\s\\u00a0\\u202f]+");
    private static final String DETAILS_PREFIX = "on the details screen for ";

    public final Kind kind;
    /** The phrase with its spacing normalised; for an episode, the episode title. */
    public final String text;
    /** Seconds spoken (time left or skip length), or -1. */
    public final int seconds;
    public final int season, episode, year;

    private Phrase(Kind kind, String text, int seconds, int season, int episode, int year) {
        this.kind = kind;
        this.text = text;
        this.seconds = seconds;
        this.season = season;
        this.episode = episode;
        this.year = year;
    }

    private static Phrase of(Kind kind, String text) {
        return new Phrase(kind, text, -1, 0, 0, 0);
    }

    public static Phrase classify(CharSequence spoken) {
        String t = SPACES.matcher(spoken == null ? "" : spoken).replaceAll(" ").trim();
        String low = t.toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty()) return of(Kind.PROMPT, t);
        if (low.startsWith(DETAILS_PREFIX))
            return of(Kind.DETAILS, t.substring(Math.min(t.length(), DETAILS_PREFIX.length())));
        if (low.equals("loading video")) return of(Kind.LOADING, t);
        if (low.equals("playing")) return of(Kind.PLAYING, t);
        if (low.equals("paused")) return of(Kind.PAUSED, t);
        if (low.startsWith("end of playback")) return of(Kind.END, t);
        if (low.endsWith("remaining")) {
            int seconds = seconds(low);
            return seconds < 0 ? of(Kind.OTHER, t)
                    : new Phrase(Kind.REMAINING, t, seconds, 0, 0, 0);
        }
        if (low.startsWith("skipped "))
            return new Phrase(Kind.SKIPPED, t, seconds(low), 0, 0, 0);
        if (low.startsWith("press ok to resume")) return of(Kind.SCRUB, t);
        if (low.startsWith("press ok to pause") || low.startsWith("move down for playback"))
            return of(Kind.HINT, t);
        if (low.startsWith("press ")) return of(Kind.PROMPT, t);
        if (low.equals("on the profile selection screen") || low.equals("choose a profile"))
            return of(Kind.PROFILES, t);
        if (low.startsWith("on the browse screen")) return of(Kind.BROWSE, t);
        Matcher m = EPISODE.matcher(t);
        if (m.matches())
            return new Phrase(Kind.EPISODE, m.group(3).trim(), -1,
                    Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), 0);
        if (OTHER_EPISODE.matcher(t).matches()) return of(Kind.EPISODE_UNKNOWN, t);
        if (t.equals("Movie") || t.equals("Show")) return of(Kind.KIND, t);
        if (t.matches("(19|20)\\d\\d"))
            return new Phrase(Kind.YEAR, t, -1, 0, 0, Integer.parseInt(t));
        if (t.matches("\\d+h( \\d+m)?|\\d+m")) return of(Kind.RUNTIME, t);
        return of(Kind.OTHER, t);
    }

    /** "1 hour, 23 minutes, 14 seconds" is 4994. -1 if the text holds no time. */
    private static int seconds(String text) {
        Matcher m = TIME.matcher(text);
        long total = -1;
        while (m.find()) {
            String unit = m.group(2);
            int size = unit.equals("hour") ? 3600 : unit.equals("minute") ? 60 : 1;
            total = Math.max(total, 0) + Long.parseLong(m.group(1)) * size;
        }
        return total > 1_000_000 ? -1 : (int) total;
    }
}
