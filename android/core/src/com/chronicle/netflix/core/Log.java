package com.chronicle.netflix.core;

import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** The app's own small rolling log: one file and one older copy. Callers never pass a
 *  password, a key or anything Netflix said. */
public class Log {
    private static final long LIMIT = 200_000;
    private final File file;

    /** A null file logs nowhere. */
    public Log(File file) { this.file = file; }

    public synchronized void line(String message) {
        if (file == null) return;
        try {
            if (file.length() > LIMIT) {
                File old = new File(file.getPath() + ".1");
                if (old.exists() && !old.delete()) return;
                if (!file.renameTo(old)) return;
            }
            try (Writer out = new OutputStreamWriter(
                    new java.io.FileOutputStream(file, true), StandardCharsets.UTF_8)) {
                out.write(Instant.now().truncatedTo(ChronoUnit.SECONDS) + " " + message + "\n");
            }
        } catch (IOException ignored) {
            // a log that cannot be written must not stop reporting
        }
    }
}
