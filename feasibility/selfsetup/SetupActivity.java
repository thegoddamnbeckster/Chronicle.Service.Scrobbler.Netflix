package com.chronicle.netflixsetup;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** The screens, in order: why debugging is needed (Continue or Cancel), turning it on,
 *  progress, result. Nothing is changed unless the user continues and then selects Set up.
 *  Cancel offers to remove the app.
 *  Switch off is offered only when the app is already set up, on its own screen. */
public class SetupActivity extends Activity {
    static final String TAG = "NfSetup";
    private static final int PORT = 5555;

    static final String WHY = "Why Network debugging is needed\n\n"
            + "Android does not let an app give itself the access needed to see what Netflix "
            + "is playing. With your OK, this app uses Network debugging on this TV to:\n\n"
            + "• become the speech engine, to receive the titles Netflix speaks\n"
            + "• turn on a silent screen reader, so that Netflix speaks\n"
            + "• get notification access, to read the playback position "
            + "(your notifications are not read)\n"
            + "• close Netflix if it is running, so it notices the change\n\n"
            + "While connected, the app could do anything a computer connected for debugging "
            + "can do. It only does the steps above, then disconnects.\n\n"
            + "If you cancel, nothing is set up or changed, and the TV asks whether to remove "
            + "this app.";

    private static final String ENABLE = "Turn on Network debugging\n\n"
            + "In Settings > Device Preferences > Developer options, switch on Network "
            + "debugging. Come back here and select Set up.\n\n"
            + "No Developer options? In Device Preferences > About, select Build until they "
            + "appear.";

    /** Shown before connecting, because the TV's question covers whatever is on screen. */
    private static final String PROMPT = "Next, the TV asks about debugging\n\n"
            + "After you select Continue, the TV asks whether to allow debugging and mentions "
            + "a computer. That is this app, on this TV.\n\n"
            + "Allow it, and leave \"Always allow\" unticked.";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (preferences().getBoolean("setUp", false)) {
            screen("Netflix reporting is set up.",
                    new Choice("Close", this::finish),
                    new Choice("Switch off", this::switchOff));
        } else {
            screen(WHY,
                    new Choice("Continue", this::enable),
                    new Choice("Cancel", this::cancel));
        }
    }

    private void enable() {
        screen(ENABLE,
                new Choice("Open Developer options", this::developerOptions),
                new Choice("Set up", this::beforePrompt),
                new Choice("Cancel", this::cancel));
    }

    private void beforePrompt() {
        screen(PROMPT,
                new Choice("Continue", this::setUp),
                new Choice("Cancel", this::cancel));
    }

    private void developerOptions() {
        try {
            Intent open = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            // some TVs list two system screens; naming one avoids an "open with" chooser
            List<ResolveInfo> found = getPackageManager()
                    .queryIntentActivities(open, PackageManager.MATCH_SYSTEM_ONLY);
            if (!found.isEmpty()) {
                ActivityInfo screen = found.get(found.size() - 1).activityInfo;
                open.setClassName(screen.packageName, screen.name);
            }
            startActivity(open);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.i(TAG, "no developer options screen to open");
        }
    }

    private void setUp() {
        Controls.parts(this, true); // they are disabled after a switch off
        screen("Connecting...");
        new Thread(() -> {
            try (Adb adb = new Adb()) {
                adb.connect("127.0.0.1", PORT, 120, () -> progress(
                        "Waiting for you to allow debugging..."));
                progress("Setting up...");
                for (String command : Setup.apply(adb::shell, getPackageName(), (engine, services) -> {
                    if (!getPackageName().equals(engine))
                        preferences().edit().putString("engine", engine).apply();
                })) Log.i(TAG, "ran: " + command);
                preferences().edit().putBoolean("setUp", true).apply();
                Log.i(TAG, "setup done");
                runOnUiThread(() -> screen("Done. You can turn Network debugging off.",
                        new Choice("Open Developer options", this::developerOptions),
                        new Choice("Close", this::finish)));
            } catch (Exception e) {
                Log.i(TAG, "failed: " + e);
                runOnUiThread(() -> screen("Setup did not finish. Check that Network debugging "
                        + "is on, then try again.",
                        new Choice("Try again", this::enable),
                        new Choice("Cancel", this::cancel)));
            }
        }).start();
    }

    /** Nothing stays set up (a failed run may have changed some settings, so the parts are
     *  switched off), and the TV asks whether to remove the app. */
    private void cancel() {
        Controls.switchOff(this);
        try {
            startActivity(new Intent(Intent.ACTION_DELETE,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.i(TAG, "could not ask to remove the app: " + e);
        }
        finish();
    }

    private void switchOff() {
        Controls.switchOff(this);
        screen("Switched off.", new Choice("Close", this::finish));
    }

    private void progress(String message) {
        Log.i(TAG, message.replace('\n', ' '));
        runOnUiThread(() -> screen(message));
    }

    private SharedPreferences preferences() {
        return getSharedPreferences("setup", MODE_PRIVATE);
    }

    private static final class Choice {
        final String label;
        final Runnable action;
        Choice(String label, Runnable action) { this.label = label; this.action = action; }
    }

    /** One message and its buttons; the first button has the focus. */
    private void screen(String message, Choice... choices) {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding((int) (64 * dp), (int) (24 * dp), (int) (64 * dp), (int) (24 * dp));
        TextView text = new TextView(this);
        text.setTextSize(18);
        text.setText(message);
        text.setPadding(0, 0, 0, (int) (16 * dp));
        layout.addView(text);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        Button first = null;
        for (Choice choice : choices) {
            Button button = new Button(this);
            button.setText(choice.label);
            button.setOnClickListener(v -> choice.action.run());
            row.addView(button);
            if (first == null) first = button;
        }
        layout.addView(row);
        setContentView(layout);
        if (first != null) first.requestFocus();
    }
}
