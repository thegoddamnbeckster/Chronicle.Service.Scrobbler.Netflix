package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;
import static com.chronicle.netflix.core.Tests.yes;

import java.util.Arrays;

class TrackerTest {
    /** Playing from 100 s, paused at 9 s with the position the capture showed. */
    private static Script capture() {
        return new Script(t -> t < 9 ? new double[] { Tracker.PLAYING, 100 + t - 1.1 }
                : new double[] { Tracker.PAUSED, 101 });
    }

    private static Script paused() {
        return capture().start().say(9, "Paused").say(9.1, "10 minutes, 1 second remaining")
                .until(20);
    }

    void testMovie() {
        Script s = paused();
        eq(1, s.viewings.size());
        Viewing v = s.viewings.get(0);
        eq("Some Film", v.title);
        eq(false, v.isEpisode);
        eq(702, v.length());
    }

    void testStraightThroughPlayNeedsOneEstimate() {
        eq(700, capture().start().until(8.9).viewings.get(0).length());
    }

    void testUnsettledEstimateIsDropped() {
        Script s = capture().say(0, "Loading video").say(1, "Playing")
                .say(1.1, "10 minutes remaining").say(2, "Paused").until(15);
        eq(-1, s.viewings.get(0).length());
    }

    void testSeekPreviewIsIgnored() {
        Script s = paused().say(20, "Skipped forward 5 minutes")
                .say(20.1, "4 minutes remaining").say(20.2, "Press OK to resume playing")
                .until(40);
        eq(Arrays.asList(700, 702), s.viewings.get(0).estimates);
    }

    void testEpisodeFlagged() {
        Script s = capture().say(0, "Loading video").say(1, "Playing")
                .say(2, "Press ok to pause").say(2.1, "Some Show")
                .say(2.2, "S3: E1 \"Name\"");
        Viewing v = s.viewings.get(0);
        eq("Some Show", v.title);
        yes(v.isEpisode && v.season == 3 && v.episode == 1, "episode");
        eq("Name", v.episodeTitle);
    }

    void testNextEpisodeIsANewViewing() {
        Script s = capture().say(0, "Loading video").say(1, "Playing")
                .say(2, "Press ok to pause").say(2.1, "Some Show").say(2.2, "S3: E1 \"One\"")
                .say(9, "Paused").say(9.1, "1 minute remaining").say(30, "S3: E2 \"Two\"");
        eq(2, s.viewings.size());
        Viewing b = s.viewings.get(1);
        eq(1, s.viewings.get(0).episode);
        eq(2, b.episode);
        eq("Some Show", b.title);
        eq(-1, b.length());
    }

    void testAnotherShowStartingWithoutLoadingTakesItsOwnName() {
        Script s = capture().say(0, "Loading video").say(1, "Playing")
                .say(2, "Press ok to pause").say(2.1, "Some Show").say(2.2, "S3: E1 \"One\"")
                .say(30, "Press ok to pause").say(30.1, "New Show").say(30.2, "S1: E1 \"A\"");
        eq("New Show", s.tracker.current().title);
        eq("Some Show", s.viewings.get(0).title);
    }

    void testSuggestionAfterEndIsNotTheTitle() {
        Script s = paused().say(600, "End of playback. On the \"suggested for you\" screen.")
                .say(600.1, "Press ok to pause").say(600.2, "Other Film");
        eq("Some Film", s.tracker.current().title);
    }

    void testAStrayPhraseAfterAHintDoesNotRenameTheViewing() {
        Script s = capture().start().say(5, "Press ok to pause").say(5.1, "Skip Intro");
        eq("Some Film", s.tracker.current().title);
        eq(1, s.viewings.size());
    }

    void testProfileNamesAreIgnored() {
        Script s = capture().say(0, "On the profile selection screen").say(1, "A Name");
        eq(0, s.viewings.size());
    }

    void testYearFromBrowseRow() {
        Script s = capture().say(-9, "On the browse screen. x")
                .say(-8.9, "In the Spotlight row").say(-8.8, "Some Film")
                .say(-8.7, "A description.").say(-8.6, "Movie").say(-8.5, "Fantasy")
                .say(-8.4, "2012").say(-8.3, "1h 39m").start();
        eq(2012, s.viewings.get(0).year);
    }

    void testYearOfAnotherTitleIsNotUsed() {
        Script s = capture().say(-9, "On the browse screen. x").say(-8.8, "Different Film")
                .say(-8.6, "Movie").say(-8.4, "2012").start();
        eq(0, s.viewings.get(0).year);
    }

    void testLeavingKeepsTheLastPosition() {
        Script s = capture().start().until(8);
        double seen = s.tracker.current().position;
        s.session = t -> new double[] { Tracker.STOPPED, 0 };
        s.until(20);
        eq(seen, s.tracker.current().position);
        yes(s.tracker.current().left, "left");
        s.session = t -> new double[] { Tracker.GONE, 0 };
        s.until(25);
        eq(seen, s.tracker.current().position);
    }

    void testLeavingAndStartingAnotherMakesANewViewing() {
        Script s = capture().start().until(8);
        s.session = t -> new double[] { Tracker.GONE, 0 };
        s.until(12);
        // the new film's position arrives before Netflix says it is loading
        s.session = t -> new double[] { Tracker.PLAYING, 100 + t - 12 };
        s.until(13).say(13, "Loading video").say(14, "Playing")
                .say(15, "Press ok to pause").say(15.1, "Second Film");
        eq(2, s.viewings.size());
        eq("Second Film", s.tracker.current().title);
    }

    /** Seen on the TV: one show stopped a little way in, another started the next morning
     *  with nothing said but "Playing" and, later, its time left. */
    void testAnotherShowAfterAStopDoesNotTakeTheOldName() {
        Script s = capture().start().until(8);
        Viewing old = s.tracker.current();
        double seen = old.position;
        s.session = t -> new double[] { Tracker.STOPPED, 0 };
        s.until(20);
        int sent = s.reports.size();
        s.session = t -> new double[] { Tracker.PLAYING, t - 20 };
        s.until(24).say(24, "Playing").until(60);
        eq(seen, old.position);
        eq(old, s.tracker.current());
        s.say(60, "Paused").say(60.1, "21 minutes remaining");
        s.session = t -> new double[] { Tracker.PAUSED, 40 };
        s.until(75);
        yes(s.tracker.current() != old, "a new viewing");
        eq(null, s.tracker.current().title);
        for (int i = sent; i < s.reports.size(); i++)
            yes(s.reports.get(i).viewing == old && s.reports.get(i).percent < 20, "only the old stop");
    }

    void testTheSameFilmResumedAfterAStopCarriesOnOnceItsTimeFits() {
        Script s = capture().start().until(8);
        Viewing old = s.tracker.current();
        double seen = old.position;
        int length = old.length();
        s.session = t -> new double[] { Tracker.STOPPED, 0 };
        s.until(20);
        s.session = t -> new double[] { Tracker.PLAYING, seen + t - 20 };
        s.until(21).say(21, "Playing")
                .say(21.1, (int) ((length - seen - 1) / 60) + " minutes, "
                        + (int) ((length - seen - 1) % 60) + " seconds remaining").until(40);
        eq(old, s.tracker.current());
        yes(!old.left && old.position > seen + 10, "followed again");
    }

    void testAVeryDifferentTimeLeftDropsTheName() {
        Script s = new Script(Script.playing(100, 1e9)).start().until(20);
        Viewing old = s.tracker.current();
        s.say(20, "Playing").say(20.1, "1 hour, 30 minutes remaining").until(30);
        yes(s.tracker.current() != old, "a new viewing");
        eq(null, s.tracker.current().title);
    }

    void testFallingBackToTheStartWithoutASeekStopsTheViewing() {
        Script s = new Script(Script.playing(600, 1e9)).say(0, "Loading video")
                .say(1, "Playing").say(1.1, "1 minute, 42 seconds remaining").until(20);
        eq(702, s.tracker.current().length());
        double seen = s.tracker.current().position;
        s.session = t -> new double[] { Tracker.PLAYING, t - 20 };
        s.until(40);
        yes(s.tracker.current().restarted, "restarted");
        eq(seen, s.tracker.current().position);
    }

    void testAnAnnouncedSeekBackToTheStartIsFollowed() {
        Script s = new Script(Script.playing(600, 1e9)).say(0, "Loading video")
                .say(1, "Playing").say(1.1, "1 minute, 42 seconds remaining").until(20)
                .say(20, "Skipped back, 10 minutes");
        s.session = t -> new double[] { Tracker.PLAYING, t - 19 };
        s.until(30);
        yes(!s.tracker.current().restarted, "not restarted");
        yes(s.tracker.current().position < 20, "position followed");
    }

    void testAFilmNamedAfterAYear() {
        Script s = capture().say(0, "Loading video").say(1, "Playing")
                .say(2, "Press ok to pause").say(2.1, "1917");
        eq("1917", s.tracker.current().title);
    }

    void testAPositionLeftOverFromBeforeDoesNotStrandTheStart() {
        Script s = new Script(t -> t < 1.5 ? new double[] { Tracker.PLAYING, 4000 }
                : t < 2.5 ? new double[] { Tracker.PLAYING, 0 }
                : new double[] { Tracker.PLAYING, t - 2 })
                .say(0, "Loading video").until(2).say(2, "Playing").until(6);
        yes(!s.tracker.current().left && !s.tracker.current().hasLeft, "carried on");
        yes(s.tracker.current().position < 10, "position followed");
    }

    void testAnotherFilmLoadingOverAPausedOneIsItsOwnViewing() {
        Script s = paused();
        s.session = t -> new double[] { Tracker.PLAYING, t - 19 };
        s.say(20, "Loading video").say(21, "Playing").say(21.1, "20 minutes remaining")
                .say(22, "Press ok to pause").say(22.1, "Second Film").until(40);
        eq(2, s.viewings.size());
        eq("Some Film", s.viewings.get(0).title);
        eq(101.0, s.viewings.get(0).position);
        eq("Second Film", s.tracker.current().title);
        yes(Math.abs(s.tracker.current().length() - 1202) <= 3, "its own length");
    }

    void testAReloadDuringASeekKeepsTheViewing() {
        Script s = paused().say(20, "Loading video");
        s.session = t -> new double[] { Tracker.PLAYING, 400 + t - 20 };
        s.until(21).say(21, "Skipped forward 5 minutes").until(40)
                .say(40, "Press ok to pause").say(40.1, "Skip Intro").until(45);
        eq(1, s.viewings.size());
        eq("Some Film", s.tracker.current().title);
        yes(!s.tracker.current().restarted, "not restarted");
        yes(s.tracker.current().position > 400, "position followed");
    }

    void testAReloadNamingTheSameFilmCarriesOn() {
        Script s = paused().say(20, "Loading video").say(21, "Press ok to pause")
                .say(21.1, "Some Film").until(25);
        eq(1, s.viewings.size());
        yes(s.tracker.current().reloadedAt < 0, "settled");
    }

    void testTheDetailsScreenStopsTrailerPositions() {
        Script s = paused().say(20, "On the details screen for Another Film");
        s.session = t -> new double[] { Tracker.PLAYING, t - 19 };
        s.until(30);
        yes(s.tracker.current().left, "left");
        eq(101.0, s.tracker.current().position);
    }
}
