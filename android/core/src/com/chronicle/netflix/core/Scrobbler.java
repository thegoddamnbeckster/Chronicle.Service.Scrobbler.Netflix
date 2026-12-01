package com.chronicle.netflix.core;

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
    private Viewing logged;
    private String run;

    /** @param added run after a report has been put in the outbox */
    public Scrobbler(Outbox outbox, Account account, Clock clock, Log log, Runnable added) {
        this.outbox = outbox;
        this.account = account;
        this.clock = clock;
        this.log = log;
        this.added = added;
    }

    public Phrase.Kind phrase(CharSequence spoken, long mono) {
        Phrase.Kind kind = tracker.say(mono / 1000.0, spoken);
        report(mono);
        return kind;
    }

    public void sample(int state, double position, long mono) {
        tracker.sample(mono / 1000.0, state, position);
        report(mono);
    }

    /** True while there is a viewing that has not ended. */
    public boolean watching() {
        return tracker.current() != null && !tracker.current().ended;
    }

    private void report(long mono) {
        Viewing v = tracker.current();
        if (v != logged && logged != null) {
            if (logged.title != null && logged.length() <= 0)
                log.line("viewing over without a length: nothing could be sent for it");
        }
        logged = v;
        if (account.apiKey() == null) return; // not set up: stay idle
        Reporter.Report report = reporter.poll(mono / 1000.0, v, account.deviceName());
        if (report == null) return;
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
        added.run();
    }
}
