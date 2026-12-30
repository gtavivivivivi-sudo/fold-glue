package com.darker.foldglue;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;

/** Плитка «Раскрыть»: открывает приложение и сразу запускает телефон A. */
public class Tile extends TileService {
    @Override public void onClick() {
        Intent open = new Intent(this, Main.class).putExtra("unfold", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (Build.VERSION.SDK_INT >= 34)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(open);
    }
}
