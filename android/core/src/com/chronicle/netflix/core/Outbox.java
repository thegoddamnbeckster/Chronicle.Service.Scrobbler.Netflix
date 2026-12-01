package com.chronicle.netflix.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reports not yet delivered, oldest first, saved to a file so they survive a restart.
 *  When full, older progress is dropped first and completions never are. */
public final class Outbox {
    public static final int CAP = 500;

    public static final class Item {
        public long id;
        /** Which viewing this belongs to. */
        public String viewing;
        /** The final report of a viewing. */
        public boolean last;
        public Map<String, Object> body;
        public long wall, mono;
        public int boot;
        public boolean attempted;
        /** Set once, when the report has to be replayed; null for a live one. */
        public String timestamp;
    }

    private final File file;
    private final int cap;
    private final List<Item> items = new ArrayList<>();
    private final Log log;
    private long nextId = 1;

    public Outbox(File file, int cap, Log log) {
        this.file = file;
        this.cap = cap;
        this.log = log;
        load();
    }

    public synchronized void add(Item item) {
        item.id = nextId++;
        items.add(item);
        while (items.size() > cap && dropOne()) { }
        save();
    }

    /** The oldest report, or null. */
    public synchronized Item first() { return items.isEmpty() ? null : items.get(0); }

    public synchronized int size() { return items.size(); }

    public synchronized List<Item> items() { return new ArrayList<>(items); }

    public synchronized void remove(Item item) {
        if (items.remove(item)) save();
    }

    public synchronized void clear() {
        items.clear();
        save();
    }

    /** Call after changing an item that is in the box. */
    public synchronized void changed() { save(); }

    /** Oldest progress that a later report of the same viewing makes redundant; failing
     *  that, the oldest progress. False when only completions are left. */
    private boolean dropOne() {
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (item.last) continue;
            for (int j = i + 1; j < items.size(); j++) {
                if (items.get(j).viewing.equals(item.viewing)) {
                    items.remove(i);
                    return true;
                }
            }
        }
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).last) {
                items.remove(i);
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private void load() {
        if (file == null || !file.exists()) return;
        try {
            Object saved = Json.parse(new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8));
            for (Object entry : (List<Object>) saved) {
                Map<String, Object> m = (Map<String, Object>) entry;
                Item item = new Item();
                item.id = nextId++;
                item.viewing = (String) m.get("viewing");
                item.last = (Boolean) m.get("last");
                item.body = (Map<String, Object>) m.get("body");
                item.wall = ((Number) m.get("wall")).longValue();
                item.mono = ((Number) m.get("mono")).longValue();
                item.boot = ((Number) m.get("boot")).intValue();
                item.attempted = (Boolean) m.get("attempted");
                item.timestamp = (String) m.get("timestamp");
                if (item.viewing == null || item.body == null) continue;
                items.add(item);
            }
        } catch (IOException | RuntimeException e) {
            log.line("saved reports could not be read: " + e.getClass().getSimpleName());
        }
    }

    private void save() {
        if (file == null) return;
        List<Object> out = new ArrayList<>();
        for (Item item : items) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("viewing", item.viewing);
            m.put("last", item.last);
            m.put("body", item.body);
            m.put("wall", item.wall);
            m.put("mono", item.mono);
            m.put("boot", item.boot);
            m.put("attempted", item.attempted);
            m.put("timestamp", item.timestamp);
            out.add(m);
        }
        try {
            File next = new File(file.getPath() + ".tmp");
            Files.write(next.toPath(), Json.write(out).getBytes(StandardCharsets.UTF_8));
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.line("reports could not be saved: " + e.getClass().getSimpleName());
        }
    }
}
