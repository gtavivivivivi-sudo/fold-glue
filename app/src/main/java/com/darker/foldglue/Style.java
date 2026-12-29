package com.darker.foldglue;

import android.content.*;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.widget.*;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.switchmaterial.SwitchMaterial;

/** Настоящие темы и виджеты: системные и из Material Components. */
class Style {
    static final String[] NAMES = {"Material You (Monet)", "Material 3", "Material 2",
            "Material 1", "Holo (Android 3.0–4.4)", "Gingerbread (Android 2.3)"};
    final int kind;
    final boolean dark;
    final Context c;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("style", 0); }

    Style(Context base) {
        kind = Math.min(prefs(base).getInt("kind", 0), NAMES.length - 1);
        dark = prefs(base).getBoolean("dark", true);
        int theme = switch (kind) {
            case 0, 1 -> dark ? com.google.android.material.R.style.Theme_Material3_Dark_NoActionBar
                    : com.google.android.material.R.style.Theme_Material3_Light_NoActionBar;
            case 2 -> dark ? com.google.android.material.R.style.Theme_MaterialComponents_NoActionBar
                    : com.google.android.material.R.style.Theme_MaterialComponents_Light_NoActionBar;
            case 3 -> dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar;
            case 4 -> dark ? android.R.style.Theme_Holo_NoActionBar : android.R.style.Theme_Holo_Light_NoActionBar;
            default -> dark ? android.R.style.Theme_Black_NoTitleBar : android.R.style.Theme_Light_NoTitleBar;
        };
        Context themed = new ContextThemeWrapper(base, theme);
        c = kind == 0 ? DynamicColors.wrapContextIfAvailable(themed) : themed;
    }

    int background() {
        TypedValue v = new TypedValue();
        c.getTheme().resolveAttribute(android.R.attr.colorBackground, v, true);
        return v.resourceId != 0 ? c.getColor(v.resourceId) : v.data;
    }

    Button button() { return kind < 3 ? new MaterialButton(c) : new Button(c); }

    RadioButton radio() { return kind < 3 ? new MaterialRadioButton(c) : new RadioButton(c); }

    CompoundButton toggle() {
        if (kind < 2) return new MaterialSwitch(c);
        if (kind == 2) return new SwitchMaterial(c);
        return kind == 5 ? new CheckBox(c) : new Switch(c);
    }
}
