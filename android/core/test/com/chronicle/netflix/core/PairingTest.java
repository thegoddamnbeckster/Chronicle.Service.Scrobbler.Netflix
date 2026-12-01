package com.chronicle.netflix.core;

import static com.chronicle.netflix.core.Tests.eq;
import static com.chronicle.netflix.core.Tests.yes;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pairing and the HTTP client against a stand-in Chronicle on this computer only. */
class PairingTest {
    private static final Pairing.Sleeper NO_WAIT = millis -> { };

    /** Answers by "METHOD path"; records each call with its headers and body. */
    private static final class Server implements AutoCloseable {
        final HttpServer http;
        final List<String> calls = new ArrayList<>(), bodies = new ArrayList<>(),
                auth = new ArrayList<>();
        final Map<String, String> answers = new HashMap<>();
        final Map<String, Integer> codes = new HashMap<>();
        final Map<String, String> types = new HashMap<>();
        final Map<String, Integer> delays = new HashMap<>();

        Server() throws IOException {
            http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            http.createContext("/", x -> {
                String call = x.getRequestMethod() + " " + x.getRequestURI().getPath();
                synchronized (calls) {
                    calls.add(call);
                    java.io.ByteArrayOutputStream in = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[1024];
                    for (int n; (n = x.getRequestBody().read(buffer)) > 0;) in.write(buffer, 0, n);
                    bodies.add(in.toString("UTF-8"));
                    String bearer = x.getRequestHeaders().getFirst("Authorization");
                    String key = x.getRequestHeaders().getFirst("X-API-Key");
                    auth.add(bearer != null ? bearer : key != null ? key : "");
                }
                try {
                    Thread.sleep(delays.getOrDefault(call, 0));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] out = answers.getOrDefault(call, "{\"success\":false}").getBytes("UTF-8");
                int code = codes.getOrDefault(call, answers.containsKey(call) ? 200 : 404);
                if (code == 429) x.getResponseHeaders().add("Retry-After", "600");
                if (code == 302) x.getResponseHeaders().add("Location", "http://localhost:1/");
                if (types.containsKey(call))
                    x.getResponseHeaders().add("Content-Type", types.get(call));
                x.sendResponseHeaders(code, out.length);
                try (OutputStream body = x.getResponseBody()) { body.write(out); }
            });
            http.start();
        }

        void ok(String call, String data) {
            answers.put(call, "{\"success\":true,\"data\":" + data + "}");
        }

        static Server chronicle() throws IOException {
            Server s = new Server();
            s.ok("POST /api/v1/auth/device", "{\"code\":\"ABC123\",\"displayCode\":\"ABC-123\"}");
            s.ok("POST /api/v1/auth/login", "{\"token\":\"session-1\",\"user\":{\"id\":1}}");
            s.ok("POST /api/v1/auth/device/ABC123/approve", "{}");
            s.ok("POST /api/v1/auth/logout", "{\"loggedOut\":true}");
            s.ok("GET /api/v1/auth/device/ABC123/poll",
                    "{\"status\":\"approved\",\"apiKey\":\"key-1\"}");
            return s;
        }

        String base() { return "http://localhost:" + http.getAddress().getPort(); }

        ChronicleClient client() { return new ChronicleClient(base()); }

        public void close() { http.stop(0); }
    }

    private static String failure(ChronicleClient client) throws InterruptedException {
        try {
            Pairing.register(client, "Test TV", "someone", "pass-word-1", NO_WAIT);
        } catch (Pairing.Failed e) {
            return e.getMessage();
        }
        throw new AssertionError("pairing should have failed");
    }

    void testPairsAndEndsTheSignIn() throws Exception {
        try (Server s = Server.chronicle()) {
            eq("key-1", Pairing.register(s.client(), "Test \"TV\"", "someone", "pass-word-1",
                    NO_WAIT));
            eq(java.util.Arrays.asList("POST /api/v1/auth/device", "POST /api/v1/auth/login",
                    "POST /api/v1/auth/device/ABC123/approve", "POST /api/v1/auth/logout",
                    "GET /api/v1/auth/device/ABC123/poll"), s.calls);
            eq("Bearer session-1", s.auth.get(2));
            eq("Bearer session-1", s.auth.get(3));
            eq("Test \"TV\"", Json.object(s.bodies.get(0)).get("deviceName"));
            eq("pass-word-1", Json.object(s.bodies.get(1)).get("password"));
            for (int i = 0; i < s.bodies.size(); i++)
                yes(i == 1 || !s.bodies.get(i).contains("pass-word-1"), "password sent once");
        }
    }

    void testWrongPasswordSaysSo() throws Exception {
        try (Server s = Server.chronicle()) {
            s.codes.put("POST /api/v1/auth/login", 401);
            eq("Wrong user name or password.", failure(s.client()));
            eq(2, s.calls.size());
        }
    }

    void testTheSignInEndsEvenWhenApprovalFails() throws Exception {
        try (Server s = Server.chronicle()) {
            s.codes.put("POST /api/v1/auth/device/ABC123/approve", 400);
            failure(s.client());
            yes(s.calls.contains("POST /api/v1/auth/logout"), "signed out");
        }
    }

    void testTooManyAttemptsRedirectsAndStrangers() throws Exception {
        try (Server s = Server.chronicle()) {
            s.codes.put("POST /api/v1/auth/device", 429);
            eq("Too many attempts. Try again in 10 minutes.", failure(s.client()));
            s.codes.put("POST /api/v1/auth/device", 302);
            yes(failure(s.client()).startsWith("That address sends you"), "redirect");
            s.codes.remove("POST /api/v1/auth/device");
            s.answers.put("POST /api/v1/auth/device", "<html>router</html>");
            failure(s.client());
        }
    }

    void testNobodyThere() throws Exception {
        Server s = new Server();
        ChronicleClient client = s.client();
        s.close();
        yes(failure(client).startsWith("Could not reach Chronicle"), "unreachable");
    }

    void testTheKeyAndTheServersClock() throws Exception {
        try (Server s = Server.chronicle()) {
            s.ok("GET /api/v1/users/me", "{\"id\":1}");
            Reply me = s.client().me("key-1");
            yes(me.ok() && me.serverTime > 0, "ok with a time");
            eq("key-1", s.auth.get(0));
            s.codes.put("GET /api/v1/users/me", 429);
            eq(600L, s.client().me("key-1").retryAfter);
        }
    }

    void testAClosedClientRefuses() throws Exception {
        try (Server s = Server.chronicle()) {
            ChronicleClient client = s.client();
            client.close();
            try {
                client.me("key-1");
                throw new AssertionError("closed");
            } catch (IOException expected) { }
            eq(0, s.calls.size());
        }
    }

    void testAddresses() {
        eq("http://chronicle.local", ChronicleClient.address(" chronicle.local "));
        eq("http://chronicle.local:8888", ChronicleClient.address("chronicle.local:8888/"));
        eq("http://chronicle.local", ChronicleClient.address("HTTP://chronicle.local"));
        eq("https://example.org/chronicle",
                ChronicleClient.address("https://example.org/chronicle/api/v1/"));
        eq("http://my_server", ChronicleClient.address("my_server"));
        for (String bad : new String[] { "", "  ", "ftp://x", "two words", "http://",
                "http://user:pw@host", "host:99999", "host:abc" }) {
            try {
                String result = ChronicleClient.address(bad);
                throw new AssertionError("accepted " + bad + " as " + result);
            } catch (IllegalArgumentException expected) { }
        }
    }

    void testWhichAddressesAreTried() {
        eq(Arrays.asList("http://chronicle.example", "http://chronicle.example:8888",
                "http://chronicle.example:7979", "https://chronicle.example"),
                ChronicleClient.candidates("chronicle.example"));
        eq(Arrays.asList("http://192.0.2.10:7979", "http://192.0.2.10:8888"),
                ChronicleClient.candidates("192.0.2.10:7979"));
        eq(Arrays.asList("http://host:81"), ChronicleClient.candidates("host:81"));
        eq(Arrays.asList("https://example.org/c", "https://example.org:8888/c",
                "https://example.org:7979/c"),
                ChronicleClient.candidates("https://example.org/c"));
        yes(Finder.usual().get(0).startsWith("http://chronicle"), "usual names");
    }

    private static final String HEALTH = "{\"status\":\"healthy\",\"timestamp\":\"now\"}";

    void testFindsTheAddressThatHasTheWebPage() throws Exception {
        try (Server api = new Server(); Server web = new Server(); Server other = new Server()) {
            api.answers.put("GET /api/health", HEALTH);
            web.answers.put("GET /api/health", HEALTH);
            web.answers.put("GET /a/check", "<html></html>");
            web.types.put("GET /a/check", "text/html; charset=utf-8");
            other.answers.put("GET /api/health", "<html>router</html>");
            Finder.Found found = Finder.find(Arrays.asList("http://localhost:1", other.base(),
                    api.base(), web.base()), ChronicleClient::new);
            eq(web.base(), found.address);
            yes(found.webPage, "has a page");
            found = Finder.find(Arrays.asList(other.base(), api.base()), ChronicleClient::new);
            eq(api.base(), found.address);
            yes(!found.webPage, "no page");
            yes(Finder.find(Arrays.asList(other.base()), ChronicleClient::new) == null, "none");
            for (String auth : web.auth) eq("", auth);
        }
    }

    void testASlowChronicleIsStillFound() throws Exception {
        try (Server slow = new Server()) {
            slow.answers.put("GET /api/health", HEALTH);
            slow.delays.put("GET /api/health", 4_000);
            Finder.Found found = Finder.find(Arrays.asList(slow.base()), ChronicleClient::new);
            yes(found != null, "found although slow");
        }
    }

    private static Server offering() throws IOException {
        Server s = new Server();
        s.ok("POST /api/v1/auth/device", "{\"code\":\"ABC123\",\"displayCode\":\"ABC-123\","
                + "\"verificationUrl\":\"http://chronicle.example/a/ABC123\","
                + "\"expiresInSeconds\":20}");
        return s;
    }

    /** A clock that moves only when the pairing sleeps. */
    private static final class Time {
        long now;
        final List<Long> slept = new ArrayList<>();
        Pairing.Sleeper sleeper() { return millis -> { slept.add(millis); now += millis; }; }
    }

    private static String waited(Server s, Time time) throws Exception {
        ChronicleClient client = s.client();
        Pairing.Offer offer = Pairing.offer(client, "Test TV");
        return Pairing.await(client, offer, time.sleeper(), () -> time.now);
    }

    private static String refusal(Server s, Time time) throws Exception {
        try {
            waited(s, time);
        } catch (Pairing.Failed e) {
            return e.getMessage();
        }
        throw new AssertionError("pairing should have failed");
    }

    void testAScannedCodeIsApprovedElsewhere() throws Exception {
        try (Server s = offering()) {
            Pairing.Offer offer = Pairing.offer(s.client(), "Test TV");
            eq("ABC-123", offer.shownCode);
            eq("http://chronicle.example/a/ABC123", offer.link);
            eq(20_000L, offer.lasts);
            s.ok("GET /api/v1/auth/device/ABC123/poll",
                    "{\"status\":\"approved\",\"apiKey\":\"key-2\"}");
            eq("key-2", waited(s, new Time()));
            for (String auth : s.auth) eq("", auth);
            yes(!s.calls.contains("POST /api/v1/auth/login"), "no sign-in");
        }
    }

    void testAnUnapprovedCodeExpires() throws Exception {
        try (Server s = offering()) {
            s.ok("GET /api/v1/auth/device/ABC123/poll", "{\"status\":\"pending\"}");
            Time time = new Time();
            eq("That code has expired.", refusal(s, time));
            eq(4, time.slept.size());
        }
    }

    void testRefusedAndBusyAndBrokenPolls() throws Exception {
        try (Server s = offering()) {
            s.ok("GET /api/v1/auth/device/ABC123/poll", "{\"status\":\"denied\"}");
            yes(refusal(s, new Time()).startsWith("This TV was refused"), "denied");
            s.codes.put("GET /api/v1/auth/device/ABC123/poll", 429);
            Time time = new Time();
            eq("That code has expired.", refusal(s, time));
            eq(Arrays.asList(5_000L, 15_000L), time.slept);
            s.codes.put("GET /api/v1/auth/device/ABC123/poll", 503);
            eq("That code has expired.", refusal(s, new Time()));
        }
    }

    void testThePictureMustBeAPicture() throws Exception {
        try (Server s = offering()) {
            ChronicleClient client = s.client();
            Pairing.Offer offer = Pairing.offer(client, "Test TV");
            s.answers.put("GET /api/v1/auth/device/ABC123/qr", "\u0089PNG\r\n....");
            try {
                // the stand-in sends text, so the first byte is two bytes long
                Pairing.picture(client, offer);
                throw new AssertionError("not a picture");
            } catch (Pairing.Failed expected) { }
            s.answers.put("GET /api/v1/auth/device/ABC123/qr", ".PNG....");
            eq(8, Pairing.picture(client, offer).length);
        }
    }

    void testJsonRoundTripAndNonsense() {
        eq("{\"a\":[1,2.5,true,null,\"\\u0001\"]}",
                Json.write(Json.parse(" { \"a\" : [1, 2.5, true, null, \"\\u0001\"] } ")));
        for (String bad : new String[] { "", "{", "[1,]", "\"", "{\"a\"}", "1 2", "\"\\u12\"",
                new String(new char[5000]).replace('\0', '[') }) {
            try {
                Json.parse(bad);
                throw new AssertionError("parsed " + bad);
            } catch (IllegalArgumentException expected) { }
        }
    }
}
