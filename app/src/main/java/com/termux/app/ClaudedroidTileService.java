package com.termux.app;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;

/** Claudedroid: quick settings tile (Android 7+): a tap opens a new chat. */
@TargetApi(Build.VERSION_CODES.N)
public final class ClaudedroidTileService extends TileService {

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Override
    public void onClick() {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(ClaudedroidWidget.open(this, ClaudedroidInstallActivity.ACTION_NEW_CHAT, 3));
        } else {
            startActivityAndCollapse(new Intent(this, ClaudedroidInstallActivity.class)
                .setAction(ClaudedroidInstallActivity.ACTION_NEW_CHAT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}
