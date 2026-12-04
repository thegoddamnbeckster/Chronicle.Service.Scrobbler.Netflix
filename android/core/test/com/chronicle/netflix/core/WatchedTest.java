package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;

/** The "watched at" setting and that every report carries it. */
class WatchedTest {
    private final Fakes.FakeClock clock = new Fakes.FakeClock();
    private final Fakes.FakeAccount account = new Fakes.FakeAccount();
    private final Outbox outbox = new Outbox(null, Outbox.CAP, new Log(null));
    private final Scrobbler scrobbler =
            new Scrobbler(outbox, account, clock, new Log(null), () -> { },
                    notice -> { });
    private double position = 0;

    /** Plays a film for this many half seconds. */
    private void play(int halves) {
        for (int i = 0; i < halves; i++) {
            clock.pass(500);
            position += 0.5;
            scrobbler.sample(Tracker.PLAYING, position, clock.mono);
        }
    }

    private void start() {
        for (String phrase : new String[] { "Loading video", "Playing", "10 minutes,  remaining",
                "Press ok to pause", "Some Film" }) {
            scrobbler.phrase(phrase, clock.mono);
            play(1);
        }
        play(20);
    }

    void testTheDefaultIsNinety() {
        eq(90, Watched.DEFAULT);
    }

    void testTheSettingStaysInItsRange() {
        eq(50, Watched.clamp(0));
        eq(75, Watched.clamp(75));
        eq(100, Watched.clamp(105));
    }

    void testEveryReportCarriesTheSettingOfItsTime() {
        start();
        account.watched = 70;
        play(80);
        eq(90, outbox.items().get(0).body.get("watchedPercent"));
        eq(70, outbox.items().get(outbox.size() - 1).body.get("watchedPercent"));
    }
}
