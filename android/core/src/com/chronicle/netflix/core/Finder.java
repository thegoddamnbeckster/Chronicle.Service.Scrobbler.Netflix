package com.chronicle.netflix.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Looks for Chronicle so that the user need not type its address. Only the addresses it is
 *  given are asked, and nothing but "are you there" is sent to them. */
public final class Finder {
    /** Names a home network commonly gives Chronicle. */
    private static final String[] NAMES = { "chronicle.internal", "chronicle.local",
            "chronicle.lan", "chronicle" };
    /** How long to wait to reach each address; one that is reached is given longer. */
    private static final int WAIT = 3_000;

    public static final class Found {
        public final String address;
        /** Its web page loads, so a scanned code leads somewhere. */
        public final boolean webPage;
        Found(String address, boolean webPage) {
            this.address = address;
            this.webPage = webPage;
        }
    }

    private Finder() { }

    /** The addresses to try when the user has typed none. */
    public static List<String> usual() {
        List<String> out = new ArrayList<>();
        for (String name : NAMES) out.addAll(ChronicleClient.candidates(name));
        return out;
    }

    /** The first address that is Chronicle with its web page; failing that, the first that is
     *  Chronicle at all; otherwise null. Interrupting the thread stops the search. */
    public static Found find(List<String> addresses, Function<String, ChronicleClient> open) {
        Found withoutPage = null;
        for (String address : addresses) {
            if (Thread.currentThread().isInterrupted()) return null;
            ChronicleClient client = open.apply(address);
            if (!healthy(client)) continue;
            if (webPage(client)) return new Found(address, true);
            if (withoutPage == null) withoutPage = new Found(address, false);
        }
        return withoutPage;
    }

    private static boolean healthy(ChronicleClient client) {
        try {
            ChronicleClient.Page page = client.page("/api/health", WAIT);
            if (page.status != 200) return false;
            Map<String, Object> said = Json.object(
                    new String(page.body, StandardCharsets.UTF_8));
            return said.containsKey("status") && said.containsKey("timestamp");
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    /** The page a pairing link opens; any code will do to see that it loads. */
    private static boolean webPage(ChronicleClient client) {
        try {
            ChronicleClient.Page page = client.page("/a/check", WAIT);
            return page.status == 200 && page.type.startsWith("text/html");
        } catch (IOException e) {
            return false;
        }
    }
}
