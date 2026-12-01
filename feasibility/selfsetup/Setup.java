package com.chronicle.netflixsetup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Every shell command setup runs is in this file. Nothing else is sent over debugging. */
final class Setup {
    interface Shell { String run(String command) throws IOException; }
    interface Memory { void remember(String speechEngine, String accessibility); }

    static final String NETFLIX = "com.netflix.ninja";
    private static final String SAFE = "[A-Za-z0-9._$/:]*";

    static List<String> apply(Shell shell, String pkg, Memory memory) throws IOException {
        List<String> ran = new ArrayList<>();
        Shell s = command -> { ran.add(command); return shell.run(command); };
        String listener = pkg + "/" + pkg + ".PlaybackListener";
        String service = pkg + "/" + pkg + ".ScreenReader";

        // 1. Read the two values that are about to change: speech is later passed to the old
        //    engine, and services already on must be kept.
        String engine = value(s.run("settings get secure tts_default_synth"));
        String services = value(s.run("settings get secure enabled_accessibility_services"));
        memory.remember(engine, services);

        // 2. Notification access: needed to read Netflix's playback position.
        s.run("cmd notification allow_listener " + listener);

        // 3. Become the speech engine, which is how the title reaches the app.
        s.run("settings put secure tts_default_synth " + pkg);

        // 4. Add the silent screen reader without removing any service already on.
        List<String> list = new ArrayList<>();
        for (String entry : services.split(":")) if (!entry.isEmpty()) list.add(entry);
        if (!list.contains(service)) list.add(service);
        s.run("settings put secure enabled_accessibility_services '"
                + String.join(":", list) + "'");

        // 5. Switch accessibility on only if it is off.
        if (!"1".equals(s.run("settings get secure accessibility_enabled")))
            s.run("settings put secure accessibility_enabled 1");

        // 6. Netflix reads these settings when it starts, so close it if it is running.
        if (!s.run("pidof " + NETFLIX + " || true").isEmpty())
            s.run("am force-stop " + NETFLIX);

        // 7. Check the result.
        if (!pkg.equals(s.run("settings get secure tts_default_synth"))
                || !s.run("settings get secure enabled_accessibility_services").contains(service)
                || !s.run("settings get secure enabled_notification_listeners").contains(pkg + "/"))
            throw new IOException("a setting did not stick");
        return ran;
    }

    /** Empty for an unset value. Anything unexpected stops setup before a change is made. */
    private static String value(String printed) throws IOException {
        String v = "null".equals(printed) ? "" : printed;
        if (!v.matches(SAFE)) throw new IOException("unexpected setting value");
        return v;
    }
}
