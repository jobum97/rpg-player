package dev.pocket.rpg;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.*;
import android.widget.*;

abstract class Ui extends Activity {
    static final int BG = 0xff0c121e, PANEL = 0xff192436, INK = 0xfff2f6fc,
        DIM = 0xffadbcd0, MINT = 0xff76ead0, LILAC = 0xffc4b4ff;
    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    TextView label(String text, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    TextView action(String text, int color, int ink, View.OnClickListener listener) {
        TextView t = label(text, 16, ink, true);
        t.setGravity(Gravity.CENTER);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, shape(0xff558c95, 15));
        states.addState(new int[0], shape(color, 15));
        t.setBackground(states);
        t.setMinHeight(dp(52));
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setFocusable(true);
        t.setOnClickListener(listener);
        return t;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
