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
 * Claudedroid: pide los permisos al abrir la app, así Claude Code ya puede usar el almacenamiento
 * (~/storage) y el micrófono (modo voz) sin configurar nada a mano.
 */
final class ClaudedroidPermissions {

    /** Código propio para no mezclarse con el flujo de termux-setup-storage. */
    static final int REQUEST_CODE = 1700;

    private static final String[] RUNTIME_PERMISSIONS = {
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
        Manifest.permission.RECORD_AUDIO,
    };
    private static final String PREFS = "claudedroid";
    private static final String KEY_BATTERY_ASKED = "battery_optimization_asked";

    private ClaudedroidPermissions() {}

    /** Pide los permisos que falten. Android deja de mostrar el diálogo si el usuario marcó "no volver a preguntar". */
    static void requestOnStart(Activity activity) {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            for (String permission : RUNTIME_PERMISSIONS)
                if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                    missing.add(permission);
        }
        if (missing.isEmpty()) onRuntimePermissionsResult(activity);
        else activity.requestPermissions(missing.toArray(new String[0]), REQUEST_CODE);
    }

    /** Después de los diálogos: crea ~/storage si hay permiso y pide (una sola vez) quitar la optimización de batería. */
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
