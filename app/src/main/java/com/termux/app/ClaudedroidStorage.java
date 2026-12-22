package com.termux.app;

import android.os.Environment;

import androidx.annotation.Nullable;

import java.io.File;

/**
 * Claudedroid: the "Claudedroid" folder in the phone's shared storage (/storage/emulated/0),
 * where any file manager finds it. New projects, exported chats and attachments go there.
 * Without the storage permission the app keeps using its private folders, as before.
 *
 * Note: shared storage cannot hold symlinks, so npm projects that need node_modules/.bin work
 * better in a private project (~/projects, created from the terminal or with "Add a folder").
 */
final class ClaudedroidStorage {

    static final String FOLDER_NAME = "Claudedroid";

    private ClaudedroidStorage() {}

    /** /storage/emulated/0/Claudedroid (it may not exist yet). */
    static File root() {
        return new File(Environment.getExternalStorageDirectory(), FOLDER_NAME);
    }

    /**
     * A folder inside Claudedroid (null for the root), created if needed, or null when shared
     * storage cannot be written (no permission, or not mounted).
     */
    @Nullable
    static File folder(@Nullable String name) {
        try {
            File shared = Environment.getExternalStorageDirectory();
            if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState()) || !shared.canWrite()) return null;
            File folder = name == null ? root() : new File(root(), name);
            if (!folder.isDirectory() && !folder.mkdirs()) return null;
            return folder.canWrite() ? folder : null;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean isAvailable() {
        return folder(null) != null;
    }
}
