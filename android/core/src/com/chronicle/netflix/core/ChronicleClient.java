package com.chronicle.netflix.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The only code that talks to Chronicle, and it talks only to the address it is given.
 *  Redirects are not followed, so a key or password never goes anywhere else. */
public final class ChronicleClient implements Sender.Transport {
    /** Chronicle's own default ports: its web page, and its API on its own. */
    private static final int WEB_PORT = 8888, API_PORT = 7979;
    /** How long to wait to reach Chronicle, and then for it to answer. A busy Chronicle
     *  accepts a connection at once but can take many seconds to reply. */
    private static final int TIMEOUT = 15_000, PATIENCE = 30_000, LARGEST = 1_000_000;

    private final String base;
    private final Set<HttpURLConnection> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public ChronicleClient(String base) { this.base = base; }

    public String base() { return base; }

    /** Turns what a user typed into a base address. */
    public static String address(String typed) {
        String t = typed == null ? "" : typed.trim();
        boolean bare = !t.contains("://");
        if (t.isEmpty() || t.matches(".*\\s.*"))
            throw new IllegalArgumentException("not an address");
        if (bare) t = "http://" + t;
        URL url;
        try {
            url = new URL(t);
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("not an address");
        }
        String scheme = url.getProtocol().toLowerCase(java.util.Locale.ROOT);
        if (!(scheme.equals("http") || scheme.equals("https")) || url.getHost().isEmpty()
                || url.getUserInfo() != null || url.getPort() > 65535)
            throw new IllegalArgumentException("not an address");
        int port = url.getPort();
        String path = url.getPath().replaceAll("/+$", "")
                .replaceAll("(?i)/api(/v1)?$", "");
        return scheme + "://" + url.getHost() + (port == -1 ? "" : ":" + port) + path;
    }

    /** The addresses worth trying for what a user typed, the likeliest first. Chronicle may
     *  be behind an ordinary web address, on its web port, or on its API port. */
    public static List<String> candidates(String typed) {
        String first = address(typed);
        int scheme = first.indexOf("://") + 3, slash = first.indexOf('/', scheme);
        String start = first.substring(0, scheme);
        String authority = first.substring(scheme, slash < 0 ? first.length() : slash);
        String path = slash < 0 ? "" : first.substring(slash);
        List<String> out = new ArrayList<>();
        out.add(first);
        if (!authority.matches(".*:\\d+")) {
            out.add(start + authority + ":" + WEB_PORT + path);
            out.add(start + authority + ":" + API_PORT + path);
            if (!typed.contains("://")) out.add("https://" + authority + path);
        } else if (authority.endsWith(":" + API_PORT)) {
            String host = authority.substring(0, authority.lastIndexOf(':'));
            out.add(start + host + ":" + WEB_PORT + path);
        }
        return out;
    }

    /** What came back from a plain request that carries no key. */
    static final class Page {
        int status;
        String type = "";
        byte[] body = new byte[0];
    }

    Page page(String path, int connectTimeout) throws IOException {
        if (closed) throw new IOException("closed");
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        open.add(c);
        try {
            c.setConnectTimeout(connectTimeout);
            c.setReadTimeout(PATIENCE);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            Page page = new Page();
            page.status = c.getResponseCode();
            if (c.getContentType() != null) page.type = c.getContentType();
            InputStream in = page.status < 400 ? c.getInputStream() : c.getErrorStream();
            if (in != null) page.body = bytes(in);
            return page;
        } catch (RuntimeException e) {
            throw new IOException("request failed: " + e.getClass().getSimpleName());
        } finally {
            open.remove(c);
        }
    }

    @Override public Reply scrobble(Map<String, Object> body, String apiKey) throws IOException {
        return call("POST", "/api/v1/scrobble", body, "X-API-Key", apiKey);
    }

    @Override public Reply unidentified(Map<String, Object> body, String apiKey)
            throws IOException {
        return call("POST", "/api/v1/scrobble/unidentified", body, "X-API-Key", apiKey);
    }

    @Override public Reply stopped(Map<String, Object> body, String apiKey) throws IOException {
        return call("POST", "/api/v1/scrobble/stopped", body, "X-API-Key", apiKey);
    }

    @Override public Reply me(String apiKey) throws IOException {
        return call("GET", "/api/v1/users/me", null, "X-API-Key", apiKey);
    }

    Reply call(String method, String path, Map<String, Object> body, String header,
            String value) throws IOException {
        if (closed) throw new IOException("closed");
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        open.add(c);
        try {
            c.setConnectTimeout(TIMEOUT);
            c.setReadTimeout(PATIENCE);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept", "application/json");
            if (header != null) c.setRequestProperty(header, value);
            if (method.equals("POST")) {
                byte[] bytes = (body == null ? "{}" : Json.write(body))
                        .getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            Reply reply = new Reply();
            reply.status = c.getResponseCode();
            reply.serverTime = c.getHeaderFieldDate("Date", 0);
            reply.retryAfter = number(c.getHeaderField("Retry-After"));
            read(reply, reply.status < 400 ? c.getInputStream() : c.getErrorStream());
            return reply;
        } catch (RuntimeException e) {
            // a malformed header value or address surfaces as an unchecked exception
            throw new IOException("request failed: " + e.getClass().getSimpleName());
        } finally {
            open.remove(c);
        }
    }

    @SuppressWarnings("unchecked")
    private static void read(Reply reply, InputStream in) throws IOException {
        if (in == null) return;
        Map<String, Object> envelope = Json.object(
                new String(bytes(in), StandardCharsets.UTF_8));
        reply.success = Boolean.TRUE.equals(envelope.get("success"));
        if (envelope.get("data") instanceof Map)
            reply.data = (Map<String, Object>) envelope.get("data");
        if (envelope.get("error") instanceof Map) {
            Object code = ((Map<String, Object>) envelope.get("error")).get("code");
            if (code instanceof String) reply.errorCode = (String) code;
        }
    }

    private static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream stream = in) {
            byte[] buffer = new byte[4096];
            for (int n; (n = stream.read(buffer)) > 0;) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > LARGEST) throw new IOException("reply too large");
            }
        }
        return bytes.toByteArray();
    }

    private static long number(String header) {
        try {
            return header == null ? 0 : Math.max(0, Long.parseLong(header.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Cancels requests in progress and refuses new ones. */
    public void close() {
        closed = true;
        for (HttpURLConnection c : open) c.disconnect();
    }
}
