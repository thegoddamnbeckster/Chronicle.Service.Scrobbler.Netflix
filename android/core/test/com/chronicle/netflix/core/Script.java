package com.chronicle.netflix.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;

/** Plays phrases and half-second position samples into a tracker and a reporter. The film
 *  names are invented and no capture holds a profile name. */
final class Script {
    final Tracker tracker = new Tracker();
    final Reporter reporter = new Reporter();
    final List<Viewing> viewings = new ArrayList<>();
    final List<Reporter.Report> reports = new ArrayList<>();
    final List<Double> reportTimes = new ArrayList<>();
    /** The media session at a time: {state, position seconds}. */
    DoubleFunction<double[]> session;
    private double now = Double.NaN;

    Script(DoubleFunction<double[]> session) { this.session = session; }

    /** Playing from this position since time 1.1 until the pause time, then paused. */
    static DoubleFunction<double[]> playing(double position, double pausedAt) {
        return t -> t < pausedAt
                ? new double[] { Tracker.PLAYING, position + t - 1.1 }
                : new double[] { Tracker.PAUSED, position + pausedAt - 1.1 };
    }

    Script say(double t, String phrase) {
        until(t);
        tracker.say(t, phrase);
        after(t);
        return this;
    }

    Script until(double t) {
        if (Double.isNaN(now)) now = t;
        while (now + 0.5 <= t) {
            now += 0.5;
            double[] s = session.apply(now);
            tracker.sample(now, (int) s[0], s[1]);
            after(now);
        }
        return this;
    }

    private void after(double t) {
        Viewing v = tracker.current();
        if (v != null && (viewings.isEmpty() || viewings.get(viewings.size() - 1) != v))
            viewings.add(v);
        Reporter.Report r = reporter.poll(t, v, "Test TV");
        if (r != null) {
            reports.add(r);
            reportTimes.add(t);
        }
    }

    /** The start of a 702 s film, as captured: loading, time left, then the title. */
    Script start() {
        return say(0, "Loading video").say(1, "Playing").say(1.1, "10 minutes,  remaining")
                .say(2, "Press ok to pause").say(2.1, "Some Film");
    }
}
