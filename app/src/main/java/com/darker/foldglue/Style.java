package com.darker.foldglue;

import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.view.View;
import android.widget.*;

/** Стили рисуются кодом, без библиотек. */
class Style {
    static final String[] NAMES = {"Material You (Monet)", "Material 3", "Material 2", "Material 1",
            "Holo, Android 4.4", "Holo, Android 3.0", "Gingerbread, Android 2.3"};
    final int kind;
    final boolean dark;
    final int bg, text, accent, button, onButton;
    private final Context c;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("style", 0); }

    Style(Context c) {
        this.c = c;
        kind = prefs(c).getInt("kind", 0);
        dark = prefs(c).getBoolean("dark", true);
        int b = dark ? 0xFF121212 : 0xFFFAFAFA, t = dark ? 0xFFEEEEEE : 0xFF1B1B1B, ac, btn, on;
        switch (kind) {
            case 0 -> {
                b = c.getColor(dark ? android.R.color.system_neutral1_900 : android.R.color.system_neutral1_10);
                ac = c.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
                btn = ac;
                on = c.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
            }
            case 1 -> { ac = dark ? 0xFFD0BCFF : 0xFF6750A4; btn = ac; on = dark ? 0xFF381E72 : 0xFFFFFFFF; }
            case 2 -> { ac = dark ? 0xFFBB86FC : 0xFF6200EE; btn = ac; on = dark ? 0xFF000000 : 0xFFFFFFFF; }
            case 3 -> { ac = 0xFFFF4081; btn = 0xFF3F51B5; on = 0xFFFFFFFF; }
            case 4 -> { ac = 0xFF33B5E5; btn = dark ? 0xFF444444 : 0xFFCCCCCC; on = t; }
            case 5 -> { b = dark ? 0xFF05080D : 0xFFEAF2F6; ac = 0xFF00DDFF; btn = dark ? 0xFF14242E : 0xFFC8DCE6; on = t; }
            default -> { b = dark ? 0xFF000000 : 0xFFF2F2F2; ac = 0xFFFF9900; btn = 0xFFD6D6D6; on = 0xFF000000; }
        }
        bg = b; text = t; accent = ac; button = btn; onButton = on;
    }

    void apply(View v) {
        if (v instanceof CompoundButton cb) {
            cb.setTextColor(text);
            cb.setButtonTintList(ColorStateList.valueOf(accent));
            if (cb instanceof Switch s) {
                s.setThumbTintList(ColorStateList.valueOf(accent));
                s.setTrackTintList(ColorStateList.valueOf(accent));
            }
        } else if (v instanceof EditText e) {
            e.setTextColor(text);
            e.setHintTextColor(text & 0x99FFFFFF);
            e.setBackgroundTintList(ColorStateList.valueOf(accent));
        } else if (v instanceof Button btn) {
            float d = c.getResources().getDisplayMetrics().density;
            float[] radius = {28, 20, 4, 2, 2, 0, 6};
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(button);
            if (kind == 6) {
                shape.setColors(new int[]{0xFFFFFFFF, button, 0xFFA8A8A8});
                shape.setStroke((int) d, 0xFF777777);
            }
            if (kind == 5) shape.setStroke((int) (2 * d), accent);
            shape.setCornerRadius(radius[kind] * d);
            btn.setBackground(new RippleDrawable(ColorStateList.valueOf(accent & 0x88FFFFFF), shape, null));
            btn.setTextColor(onButton);
            btn.setAllCaps(kind == 2 || kind == 3);
            btn.setStateListAnimator(null);
            btn.setElevation(kind == 3 ? 6 * d : kind == 2 ? 2 * d : 0);
            if (kind == 6) btn.setTypeface(Typeface.DEFAULT_BOLD);
        } else if (v instanceof TextView tv) {
            tv.setTextColor(text);
        }
    }
}
