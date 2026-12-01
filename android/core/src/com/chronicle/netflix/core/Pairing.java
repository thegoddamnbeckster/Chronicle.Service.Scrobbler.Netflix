package com.chronicle.netflix.core;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Chronicle's device pairing, in two ways. Either the user scans a code and approves this
 *  device on their phone, or the app approves its own code after signing in. In the second
 *  way the password and the sign-in are used here and nowhere else, and the sign-in is
 *  ended. */
public final class Pairing {
    static final int POLLS = 12;
    static final long POLL_EVERY = 5_000;

    /** The message is fit to show to the user. */
    public static final class Failed extends Exception {
        Failed(String message) { super(message); }
    }

    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    /** One pairing that Chronicle has started and nobody has approved yet. */
    public static final class Offer {
        final String code;
        /** The short form of the code, for people. */
        public final String shownCode;
        /** The page where it is approved: what the QR code holds. */
        public final String link;
        /** How long it can still be approved, in milliseconds. */
        public final long lasts;
        private Offer(String code, String shownCode, String link, long lasts) {
            this.code = code;
            this.shownCode = shownCode;
            this.link = link;
            this.lasts = lasts;
        }
    }

    private static final long LASTS = 15 * 60_000;

    private Pairing() { }

    public static Offer offer(ChronicleClient client, String deviceName) throws Failed {
        try {
            String name = deviceName.length() > 100 ? deviceName.substring(0, 100) : deviceName;
            Reply started = client.call("POST", "/api/v1/auth/device",
                    map("deviceName", name), null, null);
            check(started, "Chronicle did not start pairing");
            String code = started.text("code");
            if (code.isEmpty()) throw new Failed(notChronicle(client));
            path(code);
            Object seconds = started.data.get("expiresInSeconds");
            long lasts = seconds instanceof Number && ((Number) seconds).longValue() > 0
                    ? Math.min(LASTS, ((Number) seconds).longValue() * 1000) : LASTS;
            return new Offer(code, started.text("displayCode"),
                    started.text("verificationUrl"), lasts);
        } catch (IOException e) {
            throw new Failed(unreachable(client));
        }
    }

    /** The QR code for an offer, as a PNG picture drawn by Chronicle. */
    public static byte[] picture(ChronicleClient client, Offer offer) throws Failed {
        try {
            ChronicleClient.Page page = client.page(
                    "/api/v1/auth/device/" + offer.code + "/qr", 15_000);
            byte[] b = page.body;
            if (page.status != 200 || b.length < 8 || b[1] != 'P' || b[2] != 'N' || b[3] != 'G')
                throw new Failed("Chronicle did not send the code to scan (error "
                        + page.status + ").");
            return b;
        } catch (IOException e) {
            throw new Failed(unreachable(client));
        }
    }

    /** Waits for the user to approve the offer and returns the device key, which Chronicle
     *  gives out once. A network fault is waited out until the offer expires.
     *  now: milliseconds that never go backwards. */
    public static String await(ChronicleClient client, Offer offer, Sleeper sleeper,
            LongSupplier now) throws Failed, InterruptedException {
        long end = now.getAsLong() + offer.lasts;
        long wait = POLL_EVERY;
        while (now.getAsLong() < end) {
            sleeper.sleep(Math.min(wait, end - now.getAsLong()));
            wait = POLL_EVERY;
            Reply poll;
            try {
                poll = client.call("GET", "/api/v1/auth/device/" + offer.code + "/poll",
                        null, null, null);
            } catch (IOException e) {
                continue;
            }
            if (poll.status == 429) {
                wait = Math.max(POLL_EVERY, poll.retryAfter * 1000);
                continue;
            }
            if (poll.status >= 500) continue;
            check(poll, "Chronicle did not finish pairing");
            String status = poll.text("status");
            if (status.equalsIgnoreCase("approved")) {
                String key = poll.text("apiKey");
                if (key.isEmpty()) throw new Failed(NO_KEY);
                return key;
            }
            if (status.equalsIgnoreCase("denied"))
                throw new Failed("This TV was refused on the approval page.");
            if (!status.equalsIgnoreCase("pending")) break;
        }
        throw new Failed("That code has expired.");
    }

    /** Returns the device key. Chronicle gives it out once, so store it at once. */
    public static String register(ChronicleClient client, String deviceName, String user,
            String password, Sleeper sleeper) throws Failed, InterruptedException {
        String code = offer(client, deviceName).code;
        try {
            Reply login = client.call("POST", "/api/v1/auth/login",
                    map("username", user, "password", password), null, null);
            if (login.status == 401) throw new Failed("Wrong user name or password.");
            check(login, "Chronicle did not accept the sign-in");
            String token = login.text("token");
            if (token.isEmpty()) throw new Failed(notChronicle(client));
            try {
                Reply approved = client.call("POST", "/api/v1/auth/device/" + code
                        + "/approve", null, "Authorization", "Bearer " + token);
                check(approved, "Chronicle did not approve this TV");
            } finally {
                signOut(client, token);
            }

            for (int i = 0; i < POLLS; i++) {
                if (i > 0) sleeper.sleep(POLL_EVERY);
                Reply poll = client.call("GET", "/api/v1/auth/device/" + code + "/poll",
                        null, null, null);
                check(poll, "Chronicle did not finish pairing");
                String status = poll.text("status");
                if (status.equalsIgnoreCase("approved")) {
                    String key = poll.text("apiKey");
                    if (key.isEmpty()) break;
                    return key;
                }
                if (!status.equalsIgnoreCase("pending")) break;
            }
            throw new Failed(NO_KEY);
        } catch (IOException e) {
            throw new Failed(unreachable(client));
        }
    }

    private static final String NO_KEY = "Chronicle did not hand over a key. Try again.";

    private static String unreachable(ChronicleClient client) {
        return "Could not reach Chronicle at " + client.base()
                + ". Check the address, and that this TV is on the same network.";
    }

    private static void check(Reply reply, String what) throws Failed {
        if (reply.ok()) return;
        if (reply.status == 429) {
            long minutes = Math.max(1, (reply.retryAfter + 59) / 60);
            throw new Failed("Too many attempts. Try again in " + minutes
                    + (minutes == 1 ? " minute." : " minutes."));
        }
        if (reply.status >= 300 && reply.status < 400)
            throw new Failed("That address sends you somewhere else. Enter the address it "
                    + "ends up at.");
        throw new Failed(what + " (error " + reply.status
                + (reply.errorCode.isEmpty() ? "" : " " + reply.errorCode) + ").");
    }

    private static String notChronicle(ChronicleClient client) {
        return "Something answered at " + client.base() + ", but not Chronicle.";
    }

    /** A code goes into an address, so only plain characters are accepted. */
    private static void path(String code) throws Failed {
        if (!code.matches("[A-Za-z0-9_-]{1,128}"))
            throw new Failed("Chronicle sent an unexpected pairing code.");
    }

    private static void signOut(ChronicleClient client, String token) {
        try {
            client.call("POST", "/api/v1/auth/logout", null, "Authorization", "Bearer " + token);
        } catch (IOException ignored) {
            // the sign-in then ends when Chronicle expires it
        }
    }

    private static Map<String, Object> map(String... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
        return out;
    }
}
