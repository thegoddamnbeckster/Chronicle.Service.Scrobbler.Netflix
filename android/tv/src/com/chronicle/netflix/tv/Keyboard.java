package com.chronicle.netflix.tv;

import android.content.Context;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** A keyboard the app draws itself and the remote works, so that typing never depends on a
 *  phone or on which keyboard the TV is set to use. A real keyboard works too. */
final class Keyboard extends LinearLayout {
    private static final String[] LETTERS =
            { "1234567890", "qwertyuiop", "asdfghjkl:", "zxcvbnm.-_" };
    private static final String[] SYMBOLS =
            { "1234567890", "!\"#$%&'()*", "+,/;<=>?@[", "\\]^`{|}~.-" };
    private static final int LONGEST = 300;

    private final StringBuilder value;
    private final boolean secret;
    private final TextView shown;
    private final List<Button> characters = new ArrayList<>();
    private boolean upper, symbols, revealed;

    Keyboard(Context context, String title, String start, boolean secret,
            Consumer<String> accept, Runnable cancel) {
        super(context);
        this.value = new StringBuilder(start);
        this.secret = secret;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setPadding(dp(48), dp(12), dp(48), dp(12));

        TextView heading = new TextView(context);
        heading.setTextSize(16);
        heading.setGravity(Gravity.CENTER);
        heading.setText(title);
        addView(heading);
        shown = new TextView(context);
        shown.setTextSize(22);
        shown.setGravity(Gravity.CENTER);
        shown.setPadding(0, dp(8), 0, dp(8));
        shown.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(shown);

        for (String line : LETTERS) {
            LinearLayout row = row();
            for (int i = 0; i < line.length(); i++) {
                Button key = key(row, "", dp(56));
                key.setOnClickListener(v -> type(key.getText()));
                characters.add(key);
            }
        }
        LinearLayout row = row();
        key(row, "Shift", -2).setOnClickListener(v -> {
            upper = !upper;
            label();
        });
        Button other = key(row, "#+=", -2);
        other.setOnClickListener(v -> {
            symbols = !symbols;
            other.setText(symbols ? "abc" : "#+=");
            label();
        });
        key(row, "Space", dp(96)).setOnClickListener(v -> type(" "));
        key(row, "Delete", -2).setOnClickListener(v -> delete());
        if (secret) {
            Button reveal = key(row, "Show", -2);
            reveal.setOnClickListener(v -> {
                revealed = !revealed;
                reveal.setText(revealed ? "Hide" : "Show");
                refresh();
            });
        }
        key(row, "Cancel", -2).setOnClickListener(v -> cancel.run());
        key(row, "Done", -2).setOnClickListener(v -> accept.accept(value.toString()));
        label();
        refresh();
    }

    /** Puts the remote on the first letter; call once the keyboard is on screen. */
    void focus() {
        characters.get(LETTERS[0].length()).requestFocus();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int typed = event.getUnicodeChar();
        boolean delete = event.getKeyCode() == KeyEvent.KEYCODE_DEL;
        if (!delete && (typed <= 0 || Character.isISOControl(typed)))
            return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (delete) delete();
            else type(new String(Character.toChars(typed)));
        }
        return true;
    }

    private void type(CharSequence text) {
        if (value.length() < LONGEST) value.append(text);
        refresh();
    }

    private void delete() {
        if (value.length() > 0) value.setLength(value.length() - 1);
        refresh();
    }

    private void label() {
        int i = 0;
        for (String line : symbols ? SYMBOLS : LETTERS)
            for (char c : line.toCharArray())
                characters.get(i++).setText(String.valueOf(
                        upper && !symbols ? Character.toUpperCase(c) : c));
    }

    private void refresh() {
        String text = value.toString();
        if (secret && !revealed) text = text.replaceAll("(?s).", "•");
        shown.setText(text + "_");
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER);
        addView(row);
        return row;
    }

    private Button key(LinearLayout row, String label, int width) {
        Button key = new Button(getContext());
        key.setAllCaps(false); // a small letter must look like one
        key.setText(label);
        key.setTextSize(16);
        key.setMinWidth(0);
        key.setMinimumWidth(0);
        Highlight.on(key, 8);
        row.addView(key, new LayoutParams(width, dp(46)));
        return key;
    }

    private int dp(int units) {
        return Math.round(units * getResources().getDisplayMetrics().density);
    }
}
