package com.chronicle.netflix.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.chronicle.netflix.core.Watched;
import java.util.List;

/** Everything the user ever sees. First time: why debugging is needed (Continue or Cancel),
 *  turning it on, a warning before the TV's own question, setup, signing in to Chronicle,
 *  done (see SignIn). Cancel before setup changes nothing and offers to remove the app. Afterwards the
 *  app opens on a status screen. */
public class SetupActivity extends Activity {
    private static final String TAG = "ChronicleNetflix";
    private static final String LOOPBACK = "127.0.0.1";
    private static final int PORT = 5555;

    private static final String NOT_YET = "Netflix reporting is not set up yet.\n\n";
    private static final String WHY = "Why Network debugging is needed\n\n"
            + "Android does not let an app give itself the access needed to see what Netflix "
            + "is playing. With your OK, this app uses Network debugging on this TV to:\n\n"
            + "• become the speech engine, to receive the titles Netflix speaks\n"
            + "• turn on a silent screen reader, so that Netflix speaks\n"
            + "• get notification access, to read the playback position "
            + "(your notifications are not read)\n"
            + "• close Netflix if it is running, so it notices the change\n\n"
            + "While connected, the app could do anything a computer connected for debugging "
            + "can do. It only does the steps above, then disconnects.\n\n";
    private static final String WHY_FIRST = "If you cancel, nothing is set up or changed, and "
            + "the TV asks whether to remove this app.";
    private static final String WHY_AGAIN = "If you cancel, nothing is changed.";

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

    private static final String AFTER_UPDATE = "After updating this app, restart Netflix: "
            + "select Restart Netflix, then Force stop there. Restarting the TV also works. "
            + "Until then Netflix is not reported, and nothing it speaks is heard.";

    private static final String OFF_NOW = "You can turn Network debugging off now.";

    private Hub hub;
    /** Setting up a TV that was set up before: Cancel then only goes back. */
    private boolean again;
    private volatile Adb adb;
    private SignIn signIn;
    /** What Back does on the screen showing, or null to leave the app. */
    Runnable back;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        hub = Hub.get(this);
        signIn = new SignIn(this, hub);
        home();
    }

    @Override protected void onResume() {
        super.onResume();
        hub.resume();
    }

    @Override protected void onDestroy() {
        abandon();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (back != null) back.run(); else super.onBackPressed();
    }

    private void home() {
        again = hub.store.setUp();
        if (!again) why();
        else if (hub.store.apiKey() == null) signIn.start();
        else status();
    }

    private void why() {
        screen(again ? WHY + WHY_AGAIN : NOT_YET + WHY + WHY_FIRST,
                new Choice("Continue", this::enable),
                new Choice("Cancel", this::cancel));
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
        systemScreen(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
    }

    /** Netflix's page in the TV's settings, which has Force stop. An app cannot do that. */
    private void netflixSettings() {
        systemScreen(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + Setup.NETFLIX)));
    }

    private void systemScreen(Intent open) {
        try {
            // some TVs list two system screens; naming one avoids an "open with" chooser
            List<ResolveInfo> found = getPackageManager()
                    .queryIntentActivities(open, PackageManager.MATCH_SYSTEM_ONLY);
            if (!found.isEmpty()) {
                ActivityInfo screen = found.get(found.size() - 1).activityInfo;
                open.setClassName(screen.packageName, screen.name);
            }
            startActivity(open);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.i(TAG, "no settings screen to open");
        }
    }

    private void setUp() {
        Parts.enable(this, true); // they are disabled after a switch off
        screen("Connecting...");
        // while this runs, Back leaves the app, which closes the connection
        new Thread(() -> {
            try (Adb connection = new Adb()) {
                adb = connection;
                connection.connect(LOOPBACK, PORT, 120, () -> progress(
                        "Waiting for you to allow debugging..."));
                progress("Setting up...");
                Setup.apply(connection::shell, getPackageName(), (engine, services) -> {
                    if (!getPackageName().equals(engine)) hub.store.previousEngine(engine);
                });
                hub.store.setUp(true);
                hub.log.line("TV setup done");
                hub.resume();
                ui(() -> {
                    if (hub.store.apiKey() == null) signIn.start();
                    else done("TV setup is done.");
                });
            } catch (Exception e) {
                // these messages are the app's own or the network's: no secrets
                hub.log.line("TV setup failed: " + e.getClass().getSimpleName() + " "
                        + e.getMessage());
                ui(() -> screen("Setup did not finish. Check that Network debugging is on, "
                        + "then try again.",
                        new Choice("Try again", this::enable),
                        new Choice("Cancel", this::cancel)));
            } finally {
                adb = null;
            }
        }).start();
    }

    /** First time: nothing stays set up (a failed run may have changed some settings, so the
     *  parts are switched off) and the TV asks whether to remove the app. Later: go back. */
    private void cancel() {
        if (again) {
            status();
            return;
        }
        Parts.switchOff(this);
        try {
            startActivity(new Intent(Intent.ACTION_DELETE,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.i(TAG, "could not ask to remove the app: " + e);
        }
        finish();
    }

    void done(String message) {
        screen(message + "\n\n" + OFF_NOW,
                new Choice("Close", this::finish),
                new Choice("Open Developer options", this::developerOptions));
    }

    void status() {
        again = true;
        List<String> missing = Parts.missing(this);
        StringBuilder message = new StringBuilder();
        boolean refused = hub.store.rejected();
        if (!missing.isEmpty())
            message.append("Netflix reporting is not working. Switched off in the TV's "
                    + "settings: ").append(String.join(", ", missing)).append('.');
        else if (refused)
            message.append("Not registered. Chronicle refused this TV: sign in again.");
        else message.append("Netflix reporting is on.");
        boolean working = missing.isEmpty() && !refused;
        long sent = hub.store.lastSent();
        message.append("\n\nChronicle: ").append(hub.store.address())
                .append("\nThis TV: ").append(hub.store.deviceName())
                .append("\nLast report sent: ").append(sent == 0 ? "none yet"
                        : DateUtils.getRelativeTimeSpanString(sent))
                .append("\nWaiting to be sent: ").append(hub.outbox.size());
        if (working) message.append("\n\n").append(AFTER_UPDATE);
        Choice close = new Choice("Close", this::finish);
        Choice signIn = new Choice("Sign in again", this.signIn::start);
        Choice off = new Choice("Switch off", this::switchOff);
        if (!missing.isEmpty())
            screen(message.toString(), new Choice("Set up again", this::why), close, signIn, off);
        else if (refused) screen(message.toString(), signIn, close, off);
        else screen(message.toString(), close,
                new Choice("Restart Netflix", this::netflixSettings),
                new Choice("Watched at " + hub.store.watchedPercent() + "%", () -> watched(0)),
                signIn, off);
    }

    /** Changes when a play counts as watched. focus: the button that keeps the focus. */
    private void watched(int focus) {
        int percent = hub.store.watchedPercent();
        LinearLayout row = screen("Counts as watched at " + percent + "%\n\nSomething "
                + "played on Netflix on this TV is marked watched in Chronicle when it "
                + "reaches this much of it. Stopped before that, Chronicle keeps your place.",
                new Choice("Lower", () -> changeWatched(-Watched.STEP, 0)),
                new Choice("Higher", () -> changeWatched(Watched.STEP, 1)),
                new Choice("Done", this::status));
        back = this::status;
        row.getChildAt(focus).requestFocus();
    }

    private void changeWatched(int by, int focus) {
        hub.store.watchedPercent(hub.store.watchedPercent() + by);
        watched(focus);
    }

    private void switchOff() {
        Parts.switchOff(this);
        screen("Switched off. Netflix reporting has stopped.",
                new Choice("Close", this::finish));
    }

    private void abandon() {
        signIn.stop();
        Adb open = adb;
        new Thread(() -> {
            try {
                if (open != null) open.close();
            } catch (java.io.IOException ignored) { }
        }).start();
    }

    private void progress(String message) {
        ui(() -> screen(message));
    }

    /** Runs on the screen's thread, unless the screen has gone. */
    void ui(Runnable action) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) action.run();
        });
    }

    static final class Choice {
        final String label;
        final Runnable action;
        Choice(String label, Runnable action) { this.label = label; this.action = action; }
    }

    /** One message and its buttons; the first button has the focus. Returns the buttons. */
    LinearLayout screen(String message, Choice... choices) {
        back = null;
        LinearLayout layout = page();
        layout.addView(text(message));
        LinearLayout row = buttons(choices);
        layout.addView(row);
        show(layout);
        if (row.getChildCount() > 0) row.getChildAt(0).requestFocus();
        return row;
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    LinearLayout page() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(dp(64), dp(16), dp(64), dp(16));
        return layout;
    }

    /** Puts a screen up. Only the code to scan keeps the TV awake, and asks for that
     *  after this. */
    void show(View content) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        setContentView(scroll);
    }

    TextView text(String message) {
        TextView text = new TextView(this);
        text.setTextSize(16); // the longest screen must fit 960x540dp without scrolling
        text.setText(message);
        text.setPadding(0, 0, 0, dp(12));
        return text;
    }

    LinearLayout buttons(Choice... choices) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        for (Choice choice : choices) {
            Button button = new Button(this);
            button.setText(choice.label);
            button.setOnClickListener(v -> choice.action.run());
            Highlight.on(button, 16);
            row.addView(button);
        }
        return row;
    }
}
