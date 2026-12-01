package com.chronicle.netflix.core;

import java.io.File;
import java.io.IOException;

/** Stand-ins for the device. */
final class Fakes {
    static final class FakeClock implements Clock {
        long wall = 1_800_000_000_000L, mono = 1_000_000;
        int boot = 1;
        public long wall() { return wall; }
        public long mono() { return mono; }
        public int boot() { return boot; }
        void pass(long millis) { wall += millis; mono += millis; }
    }

    static final class FakeAccount implements Account {
        String address = "http://localhost:7979", key = "key-secret-1";
        boolean rejected;
        long sent;
        public String address() { return address; }
        public String apiKey() { return key; }
        int watched = Watched.DEFAULT;
        public String deviceName() { return "Test TV"; }
        public int watchedPercent() { return watched; }
        public boolean rejected() { return rejected; }
        public void rejected(boolean value) { rejected = value; }
        public void sent(long wall) { sent = wall; }
    }

    static File tempFile(String name) throws IOException {
        File dir = java.nio.file.Files.createTempDirectory("nf-test").toFile();
        dir.deleteOnExit();
        File file = new File(dir, name);
        file.deleteOnExit();
        return file;
    }
}
