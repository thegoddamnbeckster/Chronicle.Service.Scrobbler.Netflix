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
    }

    private final Outbox outbox;
    private final Account account;
    private final Clock clock;
    private final Log log;
    private final Set<Long> used = new HashSet<>();
    private volatile Transport transport;
    private volatile long retryAt, delay;
    /** Chronicle's clock minus mono(), once a reply has shown it. */
    private volatile Long offset;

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

    /** Makes at most one delivery. Returns the milliseconds until the next step is worth
     *  taking: 0 for at once, IDLE for not until something changes. */
    public long step() {
        Transport via = transport;
        String key = account.apiKey();
        if (via == null || key == null || account.rejected()) return IDLE;
        long now = clock.mono();
        if (now < retryAt) return retryAt - now;
        Outbox.Item item = outbox.first();
        if (item == null) return IDLE;
        try {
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
