package com.chronicle.netflix.tv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.chronicle.netflix.core.ChronicleClient;
import com.chronicle.netflix.core.Finder;
import com.chronicle.netflix.core.Pairing;
import com.chronicle.netflix.core.Reply;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Signing this TV in to Chronicle. Normally Chronicle is found by itself and the user scans
 *  a code with their phone, typing nothing. A user name and password still work, typed on
 *  the app's own keyboard. Everything but the network work runs on the screen's thread. */
final class SignIn {
    private final SetupActivity screens;
    private final Hub hub;
    /** Counts screens that wait for the network; an answer for an earlier one is dropped. */
    private int turn;
    private Thread worker;
    private ChronicleClient client;
    private String typed, address, user = "", password = "";
    private boolean webPage;

    SignIn(SetupActivity screens, Hub hub) {
        this.screens = screens;
        this.hub = hub;
    }

    void start() {
        typed = hub.store.address();
        address = null;
        user = "";
        password = "";
        find(typed);
    }

    /** Gives up whatever is being waited for. */
    void stop() {
        turn++;
        if (worker != null) worker.interrupt();
        worker = null;
        ChronicleClient open = client;
        client = null;
        if (open != null) new Thread(open::close).start();
    }

    private void find(String wanted) {
        List<String> addresses;
        try {
            addresses = wanted == null ? Finder.usual() : ChronicleClient.candidates(wanted);
        } catch (IllegalArgumentException e) {
            enterAddress("That is not an address.");
            return;
        }
        int mine = begin();
        waiting("Looking for Chronicle...",
                new SetupActivity.Choice("Enter its address", () -> enterAddress("")), leave());
        run(() -> {
            Finder.Found found = Finder.find(addresses, ChronicleClient::new);
            later(mine, () -> {
                if (found == null) {
                    enterAddress(wanted == null
                            ? "Chronicle was not found on your network."
                            : "Chronicle did not answer at that address.");
                    return;
                }
                address = found.address;
                webPage = found.webPage;
                if (webPage) showCode();
                else passwordForm("This address has no page for approving a code.");
            });
        });
    }

    private void showCode() {
        int mine = begin();
        waiting("Getting a code from Chronicle...", passwordChoice(), addressChoice(), leave());
        ChronicleClient chronicle = client = new ChronicleClient(address);
        String at = address, deviceName = hub.store.deviceName();
        run(() -> {
            try {
                Pairing.Offer offer = Pairing.offer(chronicle, deviceName);
                byte[] png = Pairing.picture(chronicle, offer);
                Bitmap picture = BitmapFactory.decodeByteArray(png, 0, png.length);
                later(mine, () -> {
                    if (picture == null) codeProblem("The code could not be shown.");
                    else codeScreen(mine, offer, picture);
                });
                String key = Pairing.await(chronicle, offer, Thread::sleep,
                        SystemClock::elapsedRealtime);
                keep(at, key, deviceName, problem -> later(mine, () -> codeProblem(problem)));
            } catch (Pairing.Failed e) {
                hub.log.line("sign-in by code failed");
                later(mine, () -> codeProblem(e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private void codeScreen(int mine, Pairing.Offer offer, Bitmap picture) {
        LinearLayout page = screens.page();
        LinearLayout row = new LinearLayout(screens);
        row.setGravity(Gravity.CENTER);
        ImageView code = new ImageView(screens);
        BitmapDrawable sharp = new BitmapDrawable(screens.getResources(), picture);
        sharp.setFilterBitmap(false);
        code.setImageDrawable(sharp);
        code.setScaleType(ImageView.ScaleType.FIT_CENTER);
        code.setBackgroundColor(Color.WHITE);
        int edge = screens.dp(8);
        code.setPadding(edge, edge, edge, edge);
        code.setContentDescription("QR code for approving this TV. The address and code are "
                + "also written beside it.");
        row.addView(code, new LinearLayout.LayoutParams(screens.dp(260), screens.dp(260)));
        TextView words = screens.text("Scan to sign in to Chronicle\n\nPoint your phone's "
                + "camera at the code, sign in if asked, and approve this TV. What is watched "
                + "here is recorded for the user who approves it.\n\nOr open " + offer.link
                + "\nCode: " + offer.shownCode);
        TextView timer = screens.text("");
        LinearLayout column = new LinearLayout(screens);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(screens.dp(24), 0, 0, 0);
        column.addView(words);
        column.addView(timer);
        row.addView(column, new LinearLayout.LayoutParams(screens.dp(460), -2));
        page.addView(row);
        LinearLayout choices = screens.buttons(passwordChoice(), addressChoice(), leave());
        choices.setPadding(0, screens.dp(16), 0, 0);
        page.addView(choices);
        screens.show(page);
        screens.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        screens.back = backAction();
        choices.getChildAt(0).requestFocus();
        countDown(mine, timer, SystemClock.elapsedRealtime() + offer.lasts);
    }

    /** Shows how long the code can still be approved, until the screen is left. */
    private void countDown(int mine, TextView timer, long end) {
        if (mine != turn) return;
        long left = Math.max(0, (end - SystemClock.elapsedRealtime() + 999) / 1000);
        timer.setText(String.format(Locale.ROOT, "Waiting for approval. Expires in %d:%02d",
                left / 60, left % 60));
        if (left > 0) timer.postDelayed(() -> countDown(mine, timer, end), 1000);
    }

    private void codeProblem(String problem) {
        stop();
        screens.screen("Sign in to Chronicle\n\n" + problem,
                new SetupActivity.Choice("New code", this::showCode),
                passwordChoice(), addressChoice(), leave());
        screens.back = backAction();
    }

    private void enterAddress(String problem) {
        stop();
        keys((problem.isEmpty() ? "" : problem + "\n")
                        + "Chronicle address, as you would open it",
                typed == null ? "" : typed, false,
                value -> {
                    typed = value.trim();
                    if (typed.isEmpty()) enterAddress("Enter an address.");
                    else find(typed);
                },
                () -> {
                    if (address == null) leave().action.run();
                    else if (webPage) showCode();
                    else passwordForm("");
                });
    }

    private void passwordForm(String problem) {
        stop();
        LinearLayout page = screens.page();
        page.addView(screens.text("Sign in to Chronicle at " + address + "\n"
                + (problem.isEmpty() ? "" : problem + "\n") + "Your password is not saved."));
        Button name = line(page, "User name: " + (user.isEmpty() ? "select to type" : user),
                this::enterUser);
        Button secret = line(page, "Password: "
                + (password.isEmpty() ? "select to type" : "entered"), this::enterPassword);
        SetupActivity.Choice connect = new SetupActivity.Choice("Connect", this::pair);
        LinearLayout choices = webPage
                ? screens.buttons(connect, new SetupActivity.Choice("Show code", this::showCode),
                        addressChoice(), leave())
                : screens.buttons(connect, addressChoice(), leave());
        page.addView(choices);
        screens.show(page);
        screens.back = webPage && hub.store.apiKey() == null ? this::showCode : backAction();
        if (user.isEmpty()) name.requestFocus();
        else if (password.isEmpty()) secret.requestFocus();
        else choices.getChildAt(0).requestFocus();
    }

    private void enterUser() {
        keys("User name", user, false, value -> {
            user = value.trim();
            if (password.isEmpty()) enterPassword();
            else passwordForm("");
        }, () -> passwordForm(""));
    }

    private void enterPassword() {
        keys("Password", password, true, value -> {
            password = value;
            passwordForm("");
        }, () -> passwordForm(""));
    }

    private void pair() {
        if (user.isEmpty() || password.isEmpty()) {
            passwordForm("Enter your user name and password.");
            return;
        }
        int mine = begin();
        screens.screen("Signing in...");
        ChronicleClient chronicle = client = new ChronicleClient(address);
        String at = address, who = user, secret = password,
                deviceName = hub.store.deviceName();
        password = "";
        run(() -> {
            try {
                String key = Pairing.register(chronicle, deviceName, who, secret,
                        Thread::sleep);
                keep(at, key, deviceName, problem -> later(mine, () -> passwordForm(problem)));
            } catch (Pairing.Failed e) {
                hub.log.line("sign-in failed");
                later(mine, () -> passwordForm(e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    /** Chronicle gives a key out once, so it is stored before anything else, even if the
     *  user has moved on. */
    private void keep(String at, String key, String deviceName, Consumer<String> problem) {
        hub.register(at, key, failure -> {
            if (failure != null) problem.accept("This TV could not save the key. Try again.");
            else new Thread(() -> verify(at, key, deviceName)).start();
        });
    }

    private void verify(String at, String key, String deviceName) {
        boolean accepted;
        try {
            Reply reply = new ChronicleClient(at).me(key);
            accepted = reply.ok();
        } catch (java.io.IOException e) {
            accepted = false;
        }
        boolean ok = accepted;
        screens.ui(() -> {
            stop();
            screens.done(ok ? "Connected to Chronicle!\n\nNetflix reporting is on. This TV is \""
                    + deviceName
                    + "\" in Chronicle."
                    : "This TV is signed in, but Chronicle did not answer the check. Open "
                            + "this app later to see whether reports arrive.");
        });
    }

    private SetupActivity.Choice passwordChoice() {
        return new SetupActivity.Choice("Type password instead", () -> passwordForm(""));
    }

    private SetupActivity.Choice addressChoice() {
        return new SetupActivity.Choice("Change address", () -> enterAddress(""));
    }

    /** Leaving without signing in: back to the status screen if the TV has a key. */
    private SetupActivity.Choice leave() {
        if (hub.store.apiKey() != null) return new SetupActivity.Choice("Cancel", () -> {
            stop();
            screens.status();
        });
        return new SetupActivity.Choice("Later", () -> {
            stop();
            screens.done("TV setup is done. Open this app again to sign in to Chronicle.");
        });
    }

    /** What Back does: with no key yet, Back simply leaves the app. */
    private Runnable backAction() {
        return hub.store.apiKey() != null ? leave().action : null;
    }

    private void keys(String title, String start, boolean secret, Consumer<String> accept,
            Runnable cancel) {
        Keyboard keyboard = new Keyboard(screens, title, start, secret, accept, cancel);
        screens.show(keyboard);
        screens.back = cancel;
        keyboard.focus();
    }

    private Button line(LinearLayout page, String label, Runnable action) {
        Button button = new Button(screens);
        button.setAllCaps(false);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        Highlight.on(button, 16);
        page.addView(button, new LinearLayout.LayoutParams(screens.dp(480), -2));
        return button;
    }

    private void waiting(String message, SetupActivity.Choice... choices) {
        screens.screen(message, choices);
        screens.back = backAction();
    }

    private int begin() {
        stop();
        return turn;
    }

    private void run(Runnable work) {
        worker = new Thread(work);
        worker.start();
    }

    private void later(int mine, Runnable action) {
        screens.ui(() -> {
            if (mine == turn) action.run();
        });
    }
}
