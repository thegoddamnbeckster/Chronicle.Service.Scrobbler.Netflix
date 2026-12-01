package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;
import static com.chronicle.netflix.core.Tests.yes;

class ReporterTest {
    /** A 1002 s film played from the start; nothing paused. */
    private static Script film(double from) {
        int left = (int) Math.round(1002 - from);
        return new Script(Script.playing(from, 1e9)).say(0, "Loading video").say(1, "Playing")
                .say(1.1, (left / 60) + " minutes, " + (left % 60) + " seconds remaining")
                .say(2, "Press ok to pause").say(2.1, "Some Film");
    }

    void testFirstReportThenEveryThirtySeconds() {
        Script s = film(0).until(100);
        eq(4, s.reports.size());
        eq("Some Film", s.reports.get(0).body.get("title"));
        eq("movie", s.reports.get(0).body.get("mediaType"));
        eq("Test TV \u00b7 Netflix", s.reports.get(0).body.get("deviceName"));
        yes(!s.reports.get(0).body.containsKey("timestamp"), "no timestamp when live");
        yes(!s.reports.get(0).body.containsKey("year"), "no guessed year");
        yes(s.reportTimes.get(0) >= 7, "waits for the length");
        for (int i = 1; i < 4; i++)
            eq(30.0, s.reportTimes.get(i) - s.reportTimes.get(i - 1));
    }

    void testPausingSendsWhereItWasPausedOnce() {
        Script s = film(0).until(45);
        eq(2, s.reports.size());
        s.session = t -> new double[] { Tracker.PAUSED, 60 };
        s.say(60, "Paused").say(60.1, "15 minutes, 42 seconds remaining").until(300);
        eq(3, s.reports.size());
        Reporter.Report paused = s.reports.get(2);
        yes(!paused.last, "the viewing is not over");
        yes(paused.percent > 5.9 && paused.percent < 6.1, "where " + paused.percent);
        yes(s.reportTimes.get(2) <= 60, "at once");
    }

    void testAPauseSoonAfterAReportWaitsOutTheGap() {
        Script s = film(0).until(20);
        s.session = t -> new double[] { Tracker.PAUSED, 19 };
        s.say(20, "Paused").until(200);
        eq(2, s.reports.size());
        eq(15.0, s.reportTimes.get(1) - s.reportTimes.get(0));
    }

    void testBufferingSendsNothing() {
        Script s = film(0).until(45);
        s.session = t -> new double[] { 6, 60 }; // Android's buffering state
        s.until(200);
        eq(2, s.reports.size());
    }

    void testAJumpSendsEarlyButNeverWithinFifteenSeconds() {
        Script s = film(0).until(9);
        double first = s.reportTimes.get(0);
        s.say(9, "Skipped forward, 5 minutes");
        s.session = t -> new double[] { Tracker.PLAYING, 300 + t };
        s.until(40);
        eq(15.0, s.reportTimes.get(1) - first);
    }

    void testResumingPartWaySkipsTheOpeningReport() {
        Script s = film(400).until(30);
        eq(0, s.reports.size());
        s.until(50);
        eq(1, s.reports.size());
        yes(s.reports.get(0).percent > 40, "resume position");
    }

    void testTheEndSendsOneFinalReport() {
        Script s = film(0).until(20);
        s.session = t -> new double[] { Tracker.PLAYING, 950 };
        s.say(20, "Skipped forward, 15 minutes").until(21)
                .say(21, "End of playback. On a screen.");
        s.session = t -> new double[] { Tracker.STOPPED, 0 };
        s.until(100);
        eq(2, s.reports.size());
        Reporter.Report last = s.reports.get(1);
        yes(last.last, "final");
        yes(last.percent > 94 && last.percent < 96, "end position " + last.percent);
    }

    void testLeavingSendsWhereItWasLeftOnce() {
        Script s = film(0).until(20);
        s.session = t -> new double[] { Tracker.STOPPED, 0 };
        s.until(100);
        eq(2, s.reports.size());
        Reporter.Report left = s.reports.get(1);
        yes(left.last, "kept until delivered");
        // the last position seen, at 20 s, of 1002 s
        yes(left.percent > 1.8 && left.percent < 2.0, "where it was left " + left.percent);
        yes(s.reportTimes.get(1) < 21.5, "at once");
    }

    void testEpisodeIsNeverSentAsAMovie() {
        Script s = new Script(Script.playing(0, 1e9)).say(0, "Loading video")
                .say(1, "Playing").say(1.1, "47 minutes, 28 seconds remaining").until(12)
                .say(12, "Press ok to pause").say(12.1, "Some Show");
        eq(0, s.reports.size());
        s.say(13, "S3: E1 \"Name\"").until(20);
        eq(1, s.reports.size());
        java.util.Map<String, Object> body = s.reports.get(0).body;
        eq("episode", body.get("mediaType"));
        eq("Some Show", body.get("title"));
        eq(3, body.get("season"));
        eq(1, body.get("episode"));
        eq("Name", body.get("episodeTitle"));
        yes(!body.containsKey("year"), "no year for an episode");
    }

    void testAnUnknownEpisodeFormSendsNothing() {
        Script s = new Script(Script.playing(0, 1e9)).say(0, "Loading video")
                .say(1, "Playing").say(1.1, "47 minutes remaining")
                .say(2, "Press ok to pause").say(2.1, "Some Show").say(2.2, "E1 \"Pilot\"")
                .until(200);
        eq(0, s.reports.size());
    }

    void testNoTitleOrNoLengthSendsNothing() {
        eq(0, new Script(Script.playing(0, 1e9)).say(0, "Loading video").say(1, "Playing")
                .say(1.1, "10 minutes remaining").until(100).reports.size());
        eq(0, new Script(Script.playing(0, 1e9)).say(0, "Loading video").say(1, "Playing")
                .say(2, "Press ok to pause").say(2.1, "Some Film").until(100).reports.size());
    }

    void testTitleHeardAtAPauseIsSentOnce() {
        Script s = new Script(Script.playing(0, 100)).say(0, "Loading video")
                .say(1, "Playing").say(1.1, "10 minutes remaining").until(100)
                .say(100, "Paused").say(100.1, "Press ok to pause").say(100.2, "Some Film")
                .until(300);
        eq(1, s.reports.size());
    }
}
