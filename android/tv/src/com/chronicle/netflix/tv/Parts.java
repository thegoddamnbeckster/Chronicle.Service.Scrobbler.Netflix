package com.chronicle.netflix.tv;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.List;

/** What setup switched on: checking it, and switching it off again. Switching off needs no
 *  permission and no debugging, because the app only disables its own parts. */
final class Parts {
    private Parts() { }

    static void enable(Context context, boolean on) {
        for (Class<?> part : new Class<?>[] { Speech.class, PlaybackListener.class }) {
            context.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(context, part),
                    on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        }
    }

    static void switchOff(Context context) {
        ScreenReader reader = ScreenReader.running;
        if (reader != null) reader.disableSelf();
        enable(context, false);
        Hub hub = Hub.get(context);
        hub.store.setUp(false);
        hub.stop();
        hub.log.line("switched off");
    }

    /** The parts the TV's settings no longer show as on. */
    static List<String> missing(Context context) {
        ContentResolver settings = context.getContentResolver();
        String own = context.getPackageName();
        List<String> missing = new ArrayList<>();
        if (!own.equals(Settings.Secure.getString(settings, "tts_default_synth")))
            missing.add("speech engine");
        if (!holds(Settings.Secure.getString(settings, "enabled_accessibility_services"), own)
                || Settings.Secure.getInt(settings, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1)
            missing.add("screen reader");
        if (!holds(Settings.Secure.getString(settings, "enabled_notification_listeners"), own))
            missing.add("notification access");
        return missing;
    }

    private static boolean holds(String list, String own) {
        if (list == null) return false;
        for (String entry : list.split(":")) if (entry.startsWith(own + "/")) return true;
        return false;
    }
}
