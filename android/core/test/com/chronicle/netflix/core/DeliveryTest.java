package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;
import static com.chronicle.netflix.core.Tests.yes;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The outbox, the sender and the whole path from phrase to delivery. */
class DeliveryTest {
    /** Chronicle's clock runs 33 s ahead of the device's, as the test TV's was behind. */
    private static final long AHEAD = 33_000;

    private final Fakes.FakeClock clock = new Fakes.FakeClock();
    private final Fakes.FakeAccount account = new Fakes.FakeAccount();
    private final List<Map<String, Object>> received = new ArrayList<>();
    private final List<Map<String, Object>> notices = new ArrayList<>();
    private final List<Map<String, Object>> stops = new ArrayList<>();
    private int status = 200;
    private boolean success = true, offline;
    private long retryAfter;
    private int checks;

    private final Sender.Transport server = new Sender.Transport() {
        public Reply scrobble(Map<String, Object> body, String key) throws IOException {
            Reply r = answer();
            if (r.ok()) received.add(body);
            return r;
        }
        public Reply unidentified(Map<String, Object> body, String key) throws IOException {
            Reply r = answer();
            if (r.ok()) notices.add(body);
            return r;
        }
        public Reply stopped(Map<String, Object> body, String key) throws IOException {
            Reply r = answer();
            if (r.ok()) stops.add(body);
            return r;
        }
        public Reply me(String key) throws IOException {
            checks++;
            return answer();
        }
    };

    private Reply answer() throws IOException {
        if (offline) throw new IOException("offline");
        Reply r = new Reply();
        r.status = status;
        r.success = success && status < 300;
        r.retryAfter = retryAfter;
        r.serverTime = clock.wall + AHEAD;
        return r;
    }

    private Outbox.Item item(String viewing, boolean last) {
        Outbox.Item item = new Outbox.Item();
        item.viewing = viewing;
        item.last = last;
        item.body = new LinkedHashMap<>();
        item.body.put("title", viewing);
        item.body.put("mediaType", "movie");
        item.body.put("progressPercent", 10.0);
        item.wall = clock.wall;
        item.mono = clock.mono;
        item.boot = clock.boot;
        return item;
    }

    private Sender sender(Outbox box) {
        Sender s = new Sender(box, account, clock, new Log(null));
        s.connect(server);
        return s;
    }

    private static Outbox memory() { return new Outbox(null, Outbox.CAP, new Log(null)); }

    void testALiveReportHasNoTimestamp() {
        Outbox box = memory();
        box.add(item("a", false));
        Sender s = sender(box);
        eq(0L, s.step());
        eq(Sender.IDLE, s.step());
        yes(!received.get(0).containsKey("timestamp"), "no timestamp");
        eq(0, checks);
        eq(clock.wall, account.sent);
    }

    void testAReplayCarriesChroniclesTimeMinusItsAge() {
        Outbox box = memory();
        long made = clock.wall;
        box.add(item("a", false));
        Sender s = sender(box);
        offline = true;
        eq(30_000L, s.step());
        clock.pass(30_000);
        offline = false;
        eq(0L, s.step());
        eq(Instant.ofEpochMilli(made + AHEAD).toString(), received.get(0).get("timestamp"));
    }

    void testBackOffDoublesToFifteenMinutes() {
        Outbox box = memory();
        box.add(item("a", false));
        Sender s = sender(box);
        offline = true;
        for (long wait : new long[] { 30, 60, 120, 240, 480, 900, 900 }) {
            eq(wait * 1000, s.step());
            eq(wait * 1000 - 1000, afterOneSecond(s));
            clock.pass(wait * 1000 - 1000);
        }
        eq(1, box.size());
    }

    private long afterOneSecond(Sender s) {
        clock.pass(1000);
        return s.step();
    }

    void testTheTimestampStaysTheSameOnEveryTry() {
        Outbox box = memory();
        box.add(item("a", false));
        Sender s = sender(box);
        status = 500;
        s.step();
        clock.pass(30_000);
        s.step(); // the first replay: stamped, and refused again
        String first = box.first().timestamp;
        yes(first != null, "stamped");
        clock.pass(1_000_000);
        status = 200;
        s.step();
        eq(first, received.get(0).get("timestamp"));
    }

    void testTwoReportsNeverShareASecond() {
        Outbox box = memory();
        box.add(item("a", true));
        box.add(item("b", true));
        clock.pass(60_000);
        Sender s = sender(box);
        s.step();
        s.step();
        long a = Instant.parse((String) received.get(0).get("timestamp")).getEpochSecond();
        long b = Instant.parse((String) received.get(1).get("timestamp")).getEpochSecond();
        yes(a != b, "different seconds");
    }

    void testAfterARestartTheAgeComesFromTheDeviceClock() {
        Outbox box = memory();
        long made = clock.wall;
        box.add(item("a", false));
        clock.boot = 2;
        clock.wall += 3_600_000;
        clock.mono = 5_000;
        sender(box).step();
        eq(Instant.ofEpochMilli(made + AHEAD).toString(), received.get(0).get("timestamp"));
    }

    void testARefusedKeyStopsAndKeepsEverything() {
        Outbox box = memory();
        box.add(item("a", false));
        status = 401;
        Sender s = sender(box);
        eq(Sender.IDLE, s.step());
        yes(account.rejected, "marked not registered");
        status = 200;
        eq(Sender.IDLE, s.step());
        eq(1, box.size());
        account.rejected = false;
        account.key = "key-secret-2";
        s.connect(server);
        s.step();
        eq(0, box.size());
    }

    void testTooManyRequestsWaitsAsAsked() {
        Outbox box = memory();
        box.add(item("a", false));
        status = 429;
        retryAfter = 120;
        eq(120_000L, sender(box).step());
        eq(1, box.size());
    }

    void testABadReportIsDroppedButTroubleIsRetried() {
        for (int code : new int[] { 400, 404 }) {
            Outbox box = memory();
            box.add(item("a", false));
            status = code;
            eq(0L, sender(box).step());
            eq(0, box.size());
        }
        for (int code : new int[] { 302, 408, 500, 503 }) {
            Outbox box = memory();
            box.add(item("a", false));
            status = code;
            eq(30_000L, sender(box).step());
            eq(1, box.size());
        }
    }

    void testAPageThatIsNotChronicleKeepsTheReport() {
        Outbox box = memory();
        box.add(item("a", false));
        success = false;
        eq(30_000L, sender(box).step());
        eq(1, box.size());
    }

    void testNothingSetUpStaysIdle() {
        account.key = null;
        account.address = null;
        Outbox box = memory();
        Scrobbler scrobbler = new Scrobbler(box, account, clock, new Log(null), () -> { },
                notice -> { });
        play(scrobbler);
        eq(0, box.size());
        eq(Sender.IDLE, new Sender(box, account, clock, new Log(null)).step());
    }

    void testFromPhrasesToChronicleWithoutSecretsInTheLog() throws IOException {
        File logFile = Fakes.tempFile("app.log");
        Log log = new Log(logFile);
        Outbox box = new Outbox(Fakes.tempFile("outbox.json"), Outbox.CAP, log);
        Sender s = new Sender(box, account, clock, log);
        s.connect(server);
        play(new Scrobbler(box, account, clock, log, () -> s.step(), s::unidentified));
        yes(received.size() >= 2, "delivered " + received.size());
        eq("Some Film", received.get(0).get("title"));
        status = 401;
        box.add(item("a", false));
        s.step();
        String written = new String(Files.readAllBytes(logFile.toPath()), "UTF-8");
        yes(written.contains("sent movie"), "log written");
        yes(!written.contains("key-secret"), "no key in the log");
        yes(!written.contains("Some Film"), "no title in the log");
    }

    private void play(Scrobbler scrobbler) {
        long start = clock.mono;
        scrobbler.phrase("Loading video", clock.mono);
        clock.pass(1000);
        scrobbler.phrase("Playing", clock.mono);
        scrobbler.phrase("10 minutes remaining", clock.mono + 100);
        scrobbler.phrase("Press ok to pause", clock.mono + 900);
        scrobbler.phrase("Some Film", clock.mono + 1000);
        for (int i = 0; i < 80; i++) {
            clock.pass(1000);
            scrobbler.sample(Tracker.PLAYING, (clock.mono - start) / 1000.0, clock.mono);
        }
    }

    void testUnidentifiedPlaybackIsToldOnceWithoutText() throws IOException {
        File logFile = Fakes.tempFile("app.log");
        Log log = new Log(logFile);
        Outbox box = memory();
        Sender s = sender(box);
        Scrobbler scrobbler = new Scrobbler(box, account, clock, log, () -> { }, s::unidentified);
        long start = clock.mono;
        scrobbler.phrase("Loading video", clock.mono);
        scrobbler.phrase("Playing", clock.mono);
        scrobbler.phrase("Somebody's name", clock.mono);
        for (int i = 0; i < 700; i++) {
            clock.pass(1000);
            scrobbler.sample(Tracker.PLAYING, (clock.mono - start) / 1000.0, clock.mono);
            s.step();
        }
        eq(1, notices.size());
        eq("Test TV \u00b7 Netflix", notices.get(0).get("deviceName"));
        String sent = Json.write(notices.get(0));
        yes(sent.contains("LOADING") && sent.contains("OTHER"), "kinds sent");
        yes(!sent.contains("Somebody"), "no text sent");
        String written = new String(Files.readAllBytes(logFile.toPath()), "UTF-8");
        yes(written.contains("nothing identified") && !written.contains("Somebody"), "log");
        eq(0, box.size());
    }

    void testAStopIsToldAfterTheReportsAreDeliveredAndOnlyOnce() {
        Outbox box = memory();
        Sender s = sender(box);
        box.add(item("a", true));
        s.stopped(word());
        eq(0L, s.step());                 // the report goes first
        eq(0, stops.size());
        eq(0L, s.step());                 // then the word that playback stopped
        eq(1, stops.size());
        eq(Sender.IDLE, s.step());
    }

    void testAStopThatPlaybackOvertookIsNeverTold() {
        Sender s = sender(memory());
        s.stopped(word());
        s.stopped(null);                  // something is playing again
        eq(Sender.IDLE, s.step());
        eq(0, stops.size());
    }

    void testAStopIsRetriedThroughTroubleDroppedWhenOldAndByAnOlderChronicle() {
        Sender s = sender(memory());
        s.stopped(word());
        status = 500;
        eq(30_000L, s.step());
        clock.pass(30_000);
        status = 200;
        eq(0L, s.step());
        eq(1, stops.size());

        s.stopped(word());
        clock.pass(121_000);              // too old to matter
        eq(Sender.IDLE, s.step());
        s.stopped(word());
        status = 404;
        eq(0L, s.step());
        eq(Sender.IDLE, s.step());
        eq(1, stops.size());
    }

    void testEndingAViewingTellsChronicleItStoppedAndPlayingCancelsIt() {
        Outbox box = memory();
        Sender s = sender(box);
        Scrobbler scrobbler = new Scrobbler(box, account, clock, new Log(null), () -> { },
                s::unidentified, s::stopped);
        play(scrobbler);                  // playing: any stop is void
        for (int i = 0; i < 10 && s.step() != Sender.IDLE; i++) { }
        eq(0, stops.size());
        scrobbler.phrase("Loading video", clock.mono);   // the next title: the viewing is left
        scrobbler.sample(Tracker.STOPPED, 0, clock.mono);
        for (int i = 0; i < 10 && s.step() != Sender.IDLE; i++) { clock.pass(1000); }
        eq(1, stops.size());
    }

    void testPlayingAgainCancelsAStopThatWasNotYetTold() {
        Outbox box = memory();
        Sender s = sender(box);
        Scrobbler scrobbler = new Scrobbler(box, account, clock, new Log(null), () -> { },
                s::unidentified, s::stopped);
        play(scrobbler);
        for (int i = 0; i < 10 && s.step() != Sender.IDLE; i++) { }
        clock.pass(20_000);
        scrobbler.sample(Tracker.PAUSED, 85, clock.mono);       // paused: a stop is due
        clock.pass(1000);
        scrobbler.sample(Tracker.PLAYING, 86, clock.mono);      // playing again before it was told
        for (int i = 0; i < 10 && s.step() != Sender.IDLE; i++) { clock.pass(1000); }
        eq(0, stops.size());
    }

    private static Map<String, Object> word() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceName", "TV");
        return body;
    }

    void testANoticeIsRetriedThroughTroubleAndDroppedByAnOlderChronicle() {
        Sender s = sender(memory());
        s.unidentified(word());
        status = 500;
        eq(30_000L, s.step());
        clock.pass(30_000);
        status = 200;
        eq(0L, s.step());
        eq(1, notices.size());
        eq(Sender.IDLE, s.step());
        s.unidentified(word());
        status = 404;
        eq(0L, s.step());
        eq(Sender.IDLE, s.step());
    }

    void testAStaleNoticeIsForgotten() {
        Sender s = sender(memory());
        s.unidentified(word());
        clock.pass(3_600_001);
        eq(Sender.IDLE, s.step());
        eq(0, notices.size());
    }

    void testTheOutboxSurvivesARestart() throws IOException {
        File file = Fakes.tempFile("outbox.json");
        Outbox box = new Outbox(file, Outbox.CAP, new Log(null));
        Outbox.Item first = item("Café \"quoted\"", true);
        box.add(first);
        first.attempted = true;
        first.timestamp = "2026-11-29T00:00:00Z";
        box.changed();
        box.add(item("b", false));
        Outbox again = new Outbox(file, Outbox.CAP, new Log(null));
        eq(2, again.size());
        Outbox.Item loaded = again.first();
        eq("Café \"quoted\"", loaded.body.get("title"));
        eq(true, loaded.last);
        eq(true, loaded.attempted);
        eq("2026-11-29T00:00:00Z", loaded.timestamp);
        eq(first.wall, loaded.wall);
    }

    void testADamagedOutboxStartsEmpty() throws IOException {
        for (String junk : new String[] { "", "{", "{}", "[1,2]", "[{\"viewing\":1}]" }) {
            File file = Fakes.tempFile("outbox.json");
            Files.write(file.toPath(), junk.getBytes("UTF-8"));
            Outbox box = new Outbox(file, Outbox.CAP, new Log(null));
            eq(0, box.size());
            box.add(item("a", false));
            eq(1, new Outbox(file, Outbox.CAP, new Log(null)).size());
        }
    }

    void testAFullOutboxDropsOldProgressNeverCompletions() {
        Outbox box = new Outbox(null, 4, new Log(null));
        box.add(item("a", false));
        box.add(item("a", true));
        box.add(item("b", false));
        box.add(item("c", false));
        box.add(item("c", false));
        eq(4, box.size());
        box.add(item("d", true));
        box.add(item("e", true));
        box.add(item("f", true));
        box.add(item("g", true));
        List<Outbox.Item> left = box.items();
        eq(5, left.size());
        for (Outbox.Item i : left) yes(i.last, "only completions left");
    }
}
