package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;

class PhraseTest {
    void testTimes() {
        eq(4994, Phrase.classify("1 hour, 23 minutes, 14 seconds remaining").seconds);
        eq(600, Phrase.classify("10 minutes,  remaining").seconds);
        eq(130, Phrase.classify("Skipped back , 2 minutes, 10 seconds").seconds);
        eq(50, Phrase.classify("Skipped back , , 50 seconds").seconds);
        eq(Phrase.Kind.OTHER, Phrase.classify("Nothing remaining").kind);
    }

    void testEpisodeWithEitherQuote() {
        Phrase straight = Phrase.classify("S3: E1 \"No Más\"");
        eq(Phrase.Kind.EPISODE, straight.kind);
        eq(3, straight.season);
        eq(1, straight.episode);
        eq("No Más", straight.text);
        eq("Caballo", Phrase.classify("S3: E2 “Caballo”").text);
    }

    void testUnknownEpisodeForms() {
        eq(Phrase.Kind.EPISODE_UNKNOWN, Phrase.classify("E1 \"Pilot\"").kind);
        eq(Phrase.Kind.EPISODE_UNKNOWN, Phrase.classify("Episode 4").kind);
        eq(Phrase.Kind.OTHER, Phrase.classify("E.T. the Extra-Terrestrial").kind);
        eq(Phrase.Kind.OTHER, Phrase.classify("S1m0ne").kind);
    }

    void testOtherPhrases() {
        eq(Phrase.Kind.LOADING, Phrase.classify("Loading video").kind);
        eq(Phrase.Kind.HINT, Phrase.classify("Press OK to pause").kind);
        eq(Phrase.Kind.SCRUB, Phrase.classify("Press OK to resume playing").kind);
        eq(Phrase.Kind.END, Phrase.classify("End of playback. On a screen.").kind);
        eq(Phrase.Kind.PROFILES, Phrase.classify("Choose a profile").kind);
        eq(2012, Phrase.classify("2012").year);
        eq(Phrase.Kind.RUNTIME, Phrase.classify("1h 39m").kind);
        eq("Some Film", Phrase.classify(" Some  Film ").text);
    }

    void testEmptyAndHostileInput() {
        eq(Phrase.Kind.PROMPT, Phrase.classify("").kind);
        eq(Phrase.Kind.PROMPT, Phrase.classify(null).kind);
        eq(-1, Phrase.classify("99999 hours remaining").seconds);
        Phrase.classify("S99999999999: E1 \"x\"");
    }
}
