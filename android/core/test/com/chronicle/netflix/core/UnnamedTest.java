package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;
import static com.chronicle.netflix.core.Tests.yes;

/** When playback without a name is worth telling Chronicle about. */
class UnnamedTest {
    private final Unnamed unnamed = new Unnamed();
    private long mono = 1_000_000;
    private double position = 100;

    /** Plays for this long, a sample a second, and counts how often it asks to be told. */
    private int play(int seconds, Viewing v) {
        int told = 0;
        for (int i = 0; i < seconds; i++) {
            mono += 1000;
            position += 1;
            if (unnamed.sample(Tracker.PLAYING, position, mono, v)) told++;
        }
        return told;
    }

    private static Viewing named() {
        Viewing v = new Viewing(0);
        v.title = "Some Film";
        v.position = 100;
        v.estimate(700);
        return v;
    }

    void testFiveMinutesWithoutANameIsToldOnce() {
        eq(0, play(300, null));
        eq(1, play(2, null));
        eq(0, play(2000, null));
    }

    void testAViewingWithoutATitleCounts() {
        eq(1, play(310, new Viewing(0)));
    }

    void testAnIdentifiedViewingIsNeverTold() {
        eq(0, play(1000, named()));
    }

    void testItIsToldAgainOnlyAfterSomethingWasIdentified() {
        eq(1, play(400, null));
        play(5, named());
        eq(1, play(400, null));
    }

    void testAPauseNeitherCountsNorStartsAgain() {
        play(200, null);
        for (int i = 0; i < 1000; i++) {
            mono += 1000;
            yes(!unnamed.sample(Tracker.PAUSED, position, mono, null), "paused");
        }
        eq(1, play(105, null));
    }

    void testBufferingDoesNotStartAgain() {
        play(200, null);
        unnamed.sample(6, position, mono += 1000, null);
        eq(1, play(105, null));
    }

    void testCreditsAfterTheAnnouncedEndAreNotReported() {
        Viewing v = named();
        v.ended = true;
        eq(0, play(1000, v));
    }

    void testShortPreviewsNeverAddUp() {
        for (int i = 0; i < 20; i++) {
            position = 1;
            eq(0, play(150, null));
        }
    }

    void testBrowsingStartsAgain() {
        play(250, null);
        unnamed.heard(Phrase.Kind.BROWSE, mono);
        eq(0, play(250, null));
    }

    void testLeavingThePlayerStartsAgain() {
        play(250, null);
        unnamed.sample(Tracker.GONE, 0, mono, null);
        eq(0, play(250, null));
    }

    void testAPositionThatStandsStillIsNotPlayback() {
        for (int i = 0; i < 1000; i++) {
            mono += 1000;
            yes(!unnamed.sample(Tracker.PLAYING, 50, mono, null), "stuck");
        }
    }

    void testOnlyRecentSignalsAreKept() {
        unnamed.heard(Phrase.Kind.LOADING, mono);
        unnamed.heard(Phrase.Kind.PLAYING, mono + 500_000);
        eq("PLAYING 200s ago", unnamed.trail(mono + 700_000));
        eq("nothing", unnamed.trail(mono + 2_000_000));
    }
}
