package com.darker.foldglue;

import android.view.*;
import android.widget.*;

/** Клавиатура телефона B в режиме ноутбука: рисуется локально, на A уходит только текст. */
class Keyboard extends LinearLayout {
    interface Out { void text(String s); void key(int code); }
    private final Out out;
    private final Style style;
    private boolean russian = true, shift;

    Keyboard(Style style, Out out) {
        super(style.c);
        this.style = style;
        this.out = out;
        setOrientation(VERTICAL);
        build();
    }

    private void build() {
        removeAllViews();
        String[] rows = russian ? new String[]{"1234567890", "йцукенгшщзхъ", "фывапролджэ", "ячсмитьбюё"}
                : new String[]{"1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (String row : rows) {
            LinearLayout line = line();
            for (char c : row.toCharArray()) {
                String s = String.valueOf(shift ? Character.toUpperCase(c) : c);
                add(line, s, 1, () -> {
                    out.text(s);
                    if (shift) { shift = false; build(); }
                });
            }
        }
        LinearLayout last = line();
        add(last, "Shift", 2, () -> { shift = !shift; build(); });
        add(last, russian ? "EN" : "RU", 1, () -> { russian = !russian; build(); });
        add(last, ",", 1, () -> out.text(","));
        add(last, L.t("Пробел"), 4, () -> out.key(KeyEvent.KEYCODE_SPACE));
        add(last, ".", 1, () -> out.text("."));
        add(last, L.t("Стереть"), 2, () -> out.key(KeyEvent.KEYCODE_DEL));
        add(last, L.t("Ввод"), 2, () -> out.key(KeyEvent.KEYCODE_ENTER));
    }

    private LinearLayout line() {
        LinearLayout line = new LinearLayout(style.c);
        addView(line, new LayoutParams(-1, 0, 1));
        return line;
    }

    private void add(LinearLayout line, String label, int weight, Runnable action) {
        Button b = new Button(style.c);
        b.setText(label);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); action.run(); });
        line.addView(b, new LayoutParams(0, -1, weight));
    }
}
