package com.chronicle.netflix.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** One answer from Chronicle. */
public final class Reply {
    public int status;
    /** The reply was Chronicle's own envelope and said it succeeded. */
    public boolean success;
    public Map<String, Object> data = new LinkedHashMap<>();
    public String errorCode = "";
    /** Chronicle's clock in milliseconds since 1970, or 0 when it gave none. */
    public long serverTime;
    /** Seconds the server asked us to wait, or 0. */
    public long retryAfter;

    public boolean ok() { return status >= 200 && status < 300 && success; }

    public String text(String name) {
        Object value = data.get(name);
        return value instanceof String ? (String) value : "";
    }
}
