package pl.tirnavi;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Modern dark theme helpers (Material-You-inspired, no external libraries). */
final class Ui {
    static final int BG = Color.rgb(8, 13, 26);           // #080D1A navy
    static final int BG_TOP = Color.rgb(22, 27, 46);      // #161B2E
    static final int SURFACE = Color.rgb(16, 24, 43);     // #10182B
    static final int SURFACE_2 = Color.rgb(24, 35, 61);   // #18233D
    static final int STROKE = Color.rgb(43, 58, 92);      // #2B3A5C
    static final int TEXT = Color.rgb(242, 244, 248);     // #F2F4F8
    static final int MUTED = Color.rgb(154, 163, 181);    // #9AA3B5
    static final int ACCENT = Color.rgb(27, 106, 201);   // #1B6AC9 iGO blue
    static final int NAVY = Color.rgb(10, 22, 48);        // #0A1630
    static final int TOMTOM_RED = Color.rgb(226, 0, 26);  // #E2001A
    static final int AMBER = Color.rgb(255, 176, 32);     // #FFB020
    static final int CORAL = Color.rgb(255, 90, 95);      // #FF5A5F
    static final int ORANGE = Color.rgb(255, 138, 91);    // #FF8A5B
    static final int GREEN = Color.rgb(45, 212, 160);     // #2DD4A0
    static final int RED = Color.rgb(255, 107, 107);      // #FF6B6B

    private Ui() {}

    static int dp(Context c, int value) {
        return (int) (value * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable rounded(Context c, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable roundedStroke(Context c, int color, int radiusDp, int strokeColor) {
        GradientDrawable d = rounded(c, color, radiusDp);
        d.setStroke(dp(c, 1), strokeColor);
        return d;
    }

    static GradientDrawable gradient(Context c, int from, int to, int radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    static GradientDrawable ovalGradient(int from, int to) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        d.setShape(GradientDrawable.OVAL);
        return d;
    }

    private static RippleDrawable ripple(Context c, GradientDrawable content, int radiusDp) {
        GradientDrawable mask = rounded(c, Color.WHITE, radiusDp);
        return new RippleDrawable(
                ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), content, mask);
    }

    /** Card container with rounded corners, subtle border and padding. */
    static LinearLayout card(Context c) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedStroke(c, SURFACE, 24, STROKE));
        card.setPadding(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 20));
        card.setElevation(dp(c, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 16);
        card.setLayoutParams(lp);
        return card;
    }

    static TextView text(Context c, String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView sectionTitle(Context c, String s) {
        TextView t = text(c, s, 17, TEXT, true);
        t.setPadding(0, 0, 0, dp(c, 4));
        return t;
    }

    static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, MUTED, false);
        t.setPadding(0, dp(c, 16), 0, dp(c, 8));
        return t;
    }

    /** Full-width pill button. kind: 0 = gradient primary, 1 = surface, 2 = ghost red. */
    static Button button(Context c, String s, int kind) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(kind == 0 ? 16 : 15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, kind == 0 ? 56 : 50));
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        if (kind == 0) {
            b.setTextColor(Color.WHITE);
            b.setBackground(gradient(c, CORAL, ORANGE, 999));
            b.setElevation(dp(c, 4));
        } else if (kind == 1) {
            b.setTextColor(TEXT);
            b.setBackground(roundedStroke(c, SURFACE_2, 999, STROKE));
        } else {
            b.setTextColor(RED);
            b.setBackground(roundedStroke(c, Color.TRANSPARENT, 999, STROKE));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 10);
        b.setLayoutParams(lp);
        return b;
    }

    static ColorStateList switchThumb() {
        return new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{Color.WHITE, MUTED});
    }

    static ColorStateList switchTrack() {
        return new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{ACCENT, STROKE});
    }
}
