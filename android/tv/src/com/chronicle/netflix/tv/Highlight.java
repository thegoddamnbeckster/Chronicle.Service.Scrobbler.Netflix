package com.chronicle.netflix.tv;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Button;

/** Makes the button the remote is on unmistakable from across a room: white with black text,
 *  where the others are grey. The TV's own theme barely tells them apart. */
final class Highlight {
    private Highlight() { }

    /** sides: the space left and right of the label, in dp. */
    static void on(Button button, int sides) {
        float unit = button.getResources().getDisplayMetrics().density;
        int[] focused = { android.R.attr.state_focused }, otherwise = { };
        StateListDrawable back = new StateListDrawable();
        back.addState(focused, box(Color.WHITE, unit));
        back.addState(otherwise, box(0xFF5A5A5E, unit));
        button.setBackground(back);
        button.setTextColor(new ColorStateList(new int[][] { focused, otherwise },
                new int[] { Color.BLACK, Color.WHITE }));
        int edge = Math.round((sides + 3) * unit), top = Math.round(3 * unit);
        button.setPadding(edge, top, edge, top);
    }

    private static InsetDrawable box(int colour, float unit) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(4 * unit);
        return new InsetDrawable(shape, Math.round(3 * unit));
    }
}
