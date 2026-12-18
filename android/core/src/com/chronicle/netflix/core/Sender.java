package com.chronicle.netflix.core;

import java.io.IOException;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Delivers the outbox, one report per step, and decides how long to wait after trouble. */
public final class Sender {
    /** Nothing to do until a report is added or the account changes. */
    public static final long IDLE = -1;
    /** A report sent this soon on its first try is live: Chronicle uses its own clock. */
    static final long LIVE = 30_000;
    public static final long FIRST_RETRY = 30_000;
    static final long LAST_RETRY = 900_000;

    public interface Transport {
        Reply scrobble(Map<String, Object> body, String apiKey) throws IOException;
        Reply me(String apiKey) throws IOException;
        Reply unidentified(Map<String, Object> body, String apiKey) throws IOException;
        /** This device has stopped, paused or finished: Chronicle drops it from Now Playing. */
        Reply stopped(Map<String, Object> body, String apiKey) throws IOException;
    }

    /** Word that playback stopped is moot once it is this old. */
    private static final long STOP_LIFE = 120_000;

    /** Word of unidentified playback is worthless once it is this old. */
    private static final long NOTICE_LIFE = 3_600_000;

    private final Outbox outbox;
    private final Account account;
    private final Clock clock;
    private final Log log;
    private final Set<Long> used = new HashSet<>();
    private volatile Transport transport;
    private volatile long retryAt, delay;
    /** Chronicle's clock minus mono(), once a reply has shown it. */
    private volatile Long offset;
    /** Unidentified playback still to be told, and when it was noticed. Not kept on disk. */
    private Map<String, Object> notice;
    private long noticeAt;
    /** The device's "stopped" word, still to be told once the reports are delivered. */
    private Map<String, Object> stop;
    private long stopAt;

    public Sender(Outbox outbox, Account account, Clock clock, Log log) {
        this.outbox = outbox;
        this.account = account;
        this.clock = clock;
        this.log = log;
        for (Outbox.Item item : outbox.items()) {
            if (item.timestamp == null) continue;
            try {
                used.add(Instant.parse(item.timestamp).getEpochSecond());
            } catch (java.time.format.DateTimeParseException ignored) { }
        }
    }

    /** Use this connection from now on, and try straight away. */
    public synchronized void connect(Transport transport) {
        this.transport = transport;
        retryAt = delay = 0;
        offset = null;
    }

    /** Tell Chronicle, once the reports are delivered, that something plays unidentified. */
    public synchronized void unidentified(Map<String, Object> body) {
        notice = body;
        noticeAt = clock.mono();
    }

    /** Tell Chronicle, once the reports are delivered, that playback stopped; null cancels
     *  it, because something is playing again and a stop told after that would hide it. */
    public synchronized void stopped(Map<String, Object> body) {
        stop = body;
        stopAt = clock.mono();
    }

    private synchronized Map<String, Object> stop() {
        if (stop != null && clock.mono() - stopAt > STOP_LIFE) stop = null;
        return stop;
    }

    private long tellStop(Transport via, String key, Map<String, Object> body) throws IOException {
        Reply reply = via.stopped(body, key);
        if (replaced(via, key) && !reply.ok()) return 0;
        learn(reply);
        synchronized (this) {
            if (reply.ok()) {
                if (stop == body) stop = null;
                retryAt = delay = 0;
                log.line("told Chronicle that playback stopped");
                return 0;
            }
            int status = reply.status;
            // an older Chronicle has no such address: nothing to retry
            if (status >= 400 && status < 500 && status != 401 && status != 408 && status != 429) {
                if (stop == body) stop = null;
                log.line("Chronicle did not take the stop (" + status + "): dropped");
                return 0;
            }
        }
        return trouble(reply, null);
    }

    private synchronized Map<String, Object> notice() {
        if (notice != null && clock.mono() - noticeAt > NOTICE_LIFE) notice = null;
        return notice;
    }

    private synchronized void told(Map<String, Object> body) {
        if (notice == body) notice = null;
    }

    private long tell(Transport via, String key, Map<String, Object> body) throws IOException {
        Reply reply = via.unidentified(body, key);
        if (replaced(via, key) && !reply.ok()) return 0;
        learn(reply);
        if (reply.ok()) {
            told(body);
            retryAt = delay = 0;
            log.line("told Chronicle about the unidentified playback");
            return 0;
        }
        int status = reply.status;
        // an older Chronicle has no such address: nothing to retry
        if (status >= 400 && status < 500 && status != 401 && status != 408 && status != 429) {
            told(body);
            log.line("Chronicle did not take the notice (" + status + "): dropped");
            return 0;
        }
        return trouble(reply, null);
    }

    /** Makes at most one delivery. Returns the milliseconds until the next step is worth
     *  taking: 0 for at once, IDLE for not until something changes. */
    public long step() {
        Transport via = transport;
        String key = account.apiKey();
        if (via == null || key == null || account.rejected()) return IDLE;
        long now = clock.mono();
        if (now < retryAt) return retryAt - now;
        Outbox.Item item = outbox.first();
        Map<String, Object> ended = item == null ? stop() : null;
        Map<String, Object> word = item == null && ended == null ? notice() : null;
        if (item == null && ended == null && word == null) return IDLE;
        try {
            if (ended != null) return tellStop(via, key, ended);
            if (item == null) return tell(via, key, word);
            boolean live = !item.attempted && item.boot == clock.boot()
                    && now - item.mono <= LIVE;
            if (!live && item.timestamp == null) {
                if (offset == null) {
                    Reply check = via.me(key);
                    if (replaced(via, key)) return 0;
                    learn(check);
                    if (!check.ok()) return trouble(check, null);
                }
                item.timestamp = stamp(item);
                outbox.changed();
            }
            Map<String, Object> body = new LinkedHashMap<>(item.body);
            if (item.timestamp != null) body.put("timestamp", item.timestamp);
            item.attempted = true;
            outbox.changed();
            Reply reply = via.scrobble(body, key);
            if (replaced(via, key) && !reply.ok()) return 0;
            learn(reply);
            if (!reply.ok()) return trouble(reply, item);
            outbox.remove(item);
            retryAt = delay = 0;
            account.sent(clock.wall());
            log.line("sent " + item.body.get("mediaType") + " "
                    + item.body.get("progressPercent") + "%" + (item.last ? " (final)" : "")
                    + (item.timestamp != null ? " (replayed)" : ""));
            return 0;
        } catch (IOException e) {
            if (replaced(via, key)) return 0;
            return backOff("could not reach Chronicle: " + e.getClass().getSimpleName());
        }
    }

    /** The user signed in again while this request was away: its failure means nothing. */
    private boolean replaced(Transport via, String key) {
        return via != transport || !key.equals(account.apiKey());
    }

    private long trouble(Reply reply, Outbox.Item item) {
        int status = reply.status;
        if (status == 401) {
            account.rejected(true);
            log.line("Chronicle refused the key: not registered; reports are kept");
            return IDLE;
        }
        if (status == 429) {
            long wait = Math.min(Math.max(reply.retryAfter, 1), 86_400) * 1000;
            if (reply.retryAfter <= 0) wait = 60_000;
            retryAt = clock.mono() + wait;
            log.line("Chronicle asked to wait " + wait / 1000 + " s");
            return wait;
        }
        if (item != null && status >= 400 && status < 500 && status != 408) {
            outbox.remove(item);
            log.line("Chronicle rejected a report (" + status + " " + reply.errorCode
                    + "): dropped");
            return 0;
        }
        return backOff("Chronicle answered " + status);
    }

    private long backOff(String why) {
        delay = delay == 0 ? FIRST_RETRY : Math.min(delay * 2, LAST_RETRY);
        retryAt = clock.mono() + delay;
        log.line(why + "; trying again in " + delay / 1000 + " s");
        return delay;
    }

    private void learn(Reply reply) {
        if (reply.serverTime > 0) offset = reply.serverTime - clock.mono();
    }

    /** When the report happened, by Chronicle's clock. Never the same second twice:
     *  Chronicle can treat two movies at one moment as bad data. */
    private String stamp(Outbox.Item item) {
        long now = offset != null ? offset + clock.mono() : clock.wall();
        long age = item.boot == clock.boot() ? clock.mono() - item.mono
                : clock.wall() - item.wall;
        long at = now - Math.max(age, 0);
        while (!used.add(Math.floorDiv(at, 1000))) at -= 1000;
        return Instant.ofEpochMilli(at).toString();
    }
}
