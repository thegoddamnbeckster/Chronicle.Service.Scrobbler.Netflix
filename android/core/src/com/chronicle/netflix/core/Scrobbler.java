package com.chronicle.netflix.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Ties it together: phrases and positions in, reports into the outbox. Call from one
 *  thread. */
public final class Scrobbler {
    private final Tracker tracker = new Tracker();
    private final Reporter reporter = new Reporter();
    private final Outbox outbox;
    private final Account account;
    private final Clock clock;
    private final Log log;
    private final Runnable added;
    private final Consumer<Map<String, Object>> unnamedPlayback;
    private final Consumer<Map<String, Object>> stopped;
    private final Unnamed unnamed = new Unnamed();
    private Viewing logged;
    private String run;

    /** @param added run after a report has been put in the outbox
     *  @param unnamedPlayback given what to tell Chronicle when something plays unidentified */
    public Scrobbler(Outbox outbox, Account account, Clock clock, Log log, Runnable added,
            Consumer<Map<String, Object>> unnamedPlayback) {
        this(outbox, account, clock, log, added, unnamedPlayback, body -> { });
    }

    /** @param stopped given the device's word that playback stopped (a viewing ended, was left
     *  or is paused), or null when something is playing again and any such word is void */
    public Scrobbler(Outbox outbox, Account account, Clock clock, Log log, Runnable added,
            Consumer<Map<String, Object>> unnamedPlayback, Consumer<Map<String, Object>> stopped) {
        this.stopped = stopped;
        this.outbox = outbox;
        this.account = account;
        this.clock = clock;
        this.log = log;
        this.added = added;
        this.unnamedPlayback = unnamedPlayback;
    }

    public Phrase.Kind phrase(CharSequence spoken, long mono) {
        Phrase.Kind kind = tracker.say(mono / 1000.0, spoken);
        unnamed.heard(kind, mono);
        report(mono);
        return kind;
    }

    public void sample(int state, double position, long mono) {
        tracker.sample(mono / 1000.0, state, position);
        report(mono);
        if (account.apiKey() != null && unnamed.sample(state, position, mono, tracker.current()))
            tell(mono);
    }

    private void tell(long mono) {
        log.line("playing for " + unnamed.playedSeconds() / 60
                + " minutes and nothing identified: telling Chronicle; heard: " + unnamed.trail(mono));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceName", account.deviceName() + Reporter.SOURCE);
        body.put("playingSeconds", unnamed.playedSeconds());
        body.put("heard", unnamed.signals(mono));
        unnamedPlayback.accept(body);
    }

    /** True while there is a viewing that has not ended. */
    public boolean watching() {
        return tracker.current() != null && !tracker.current().ended;
    }

    private void report(long mono) {
        Viewing v = tracker.current();
        if (v != logged && logged != null) {
            if (logged.title == null)
                log.line("viewing over without a title: nothing could be sent for it; heard: "
                        + unnamed.trail(mono));
            else if (logged.length() <= 0)
                log.line("viewing over without a length: nothing could be sent for it");
        }
        logged = v;
        if (account.apiKey() == null) return; // not set up: stay idle
        Reporter.Report report = reporter.poll(mono / 1000.0, v, account.deviceName());
        if (report == null) {
            // playing again with nothing yet to say: a stop still waiting to be told would hide it
            if (v != null && v.playing) stopped.accept(null);
            return;
        }
        Outbox.Item item = new Outbox.Item();
        if (run == null) run = Long.toString(clock.wall(), 36);
        item.viewing = run + "/" + report.viewing.started;
        item.last = report.last;
        item.body = report.body;
        // as set when it was watched: a report sent later keeps this value
        item.body.put("watchedPercent", account.watchedPercent());
        item.wall = clock.wall();
        item.mono = mono;
        item.boot = clock.boot();
        outbox.add(item);
        // The word that it stopped goes after the report, so it can never hide what a later one shows.
        if (report.last || v.paused) {
            Map<String, Object> word = new LinkedHashMap<>();
            word.put("deviceName", account.deviceName() + Reporter.SOURCE);
            stopped.accept(word);
        } else {
            stopped.accept(null);
        }
        added.run();
    }
}
