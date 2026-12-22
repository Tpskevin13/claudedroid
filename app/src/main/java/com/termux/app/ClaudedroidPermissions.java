package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import com.termux.shared.android.PermissionUtils;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: asks for permissions when the app opens, so Claude Code can use storage
 * (~/storage) and the microphone (voice mode) without any manual setup.
 */
final class ClaudedroidPermissions {

    /** Own request code, separate from the termux-setup-storage flow. */
    static final int REQUEST_CODE = 1700;

    private static final String[] RUNTIME_PERMISSIONS = {
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
        Manifest.permission.RECORD_AUDIO,
    };
    private static final String PREFS = "claudedroid";
    private static final String KEY_BATTERY_ASKED = "battery_optimization_asked";
    private static final String KEY_PERMISSIONS_ASKED = "permissions_asked";

    private ClaudedroidPermissions() {}

    /**
     * Asks for the missing permissions the first time the chat opens. Not again later (the chat
     * is recreated when the theme or language changes): the microphone asks by itself when used.
     */
    static void requestOnStart(Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_PERMISSIONS_ASKED, false)) {
            onRuntimePermissionsResult(activity); // ~/storage if allowed meanwhile
            return;
        }
        prefs.edit().putBoolean(KEY_PERMISSIONS_ASKED, true).apply();
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            for (String permission : RUNTIME_PERMISSIONS)
                if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                    missing.add(permission);
        }
        if (missing.isEmpty()) onRuntimePermissionsResult(activity);
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) activity.requestPermissions(missing.toArray(new String[0]), REQUEST_CODE);
    }

    /** After the dialogs: creates ~/storage if allowed and asks (only once) to disable battery optimization. */
    static void onRuntimePermissionsResult(Activity activity) {
        boolean storageGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        if (storageGranted && !new File(TermuxConstants.TERMUX_STORAGE_HOME_DIR_PATH).exists())
            TermuxInstaller.setupStorageSymlinks(activity);

        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_BATTERY_ASKED, false)) {
            prefs.edit().putBoolean(KEY_BATTERY_ASKED, true).apply();
            if (!PermissionUtils.checkIfBatteryOptimizationsDisabled(activity))
                PermissionUtils.requestDisableBatteryOptimizations(activity);
        }
    }
}
