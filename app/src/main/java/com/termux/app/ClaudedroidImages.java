package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/**
 * Claudedroid: pictures sent to Claude. A picture from the camera, the gallery or another app is
 * copied to ~/.claudedroid/attachments as a JPEG of at most {@link #MAX_SIDE} pixels (bigger
 * pictures are scaled down by Claude anyway, and they would only make the message heavier),
 * turned the right way up. The chat sends it as base64 and shows it from that file.
 */
final class ClaudedroidImages {

    private static final String LOG_TAG = "ClaudedroidImages";
    /** Longest side Claude uses without scaling down. */
    private static final int MAX_SIDE = 1568;

    private ClaudedroidImages() {}

    /**
     * Attachments: in the phone's Claudedroid/attachments folder when storage is allowed (with a
     * .nomedia file, so the photos do not fill the gallery), otherwise in the private folder.
     */
    static File getDirectory() {
        File shared = ClaudedroidStorage.folder("attachments");
        if (shared == null) return getPrivateDirectory();
        File noMedia = new File(shared, ".nomedia");
        try {
            //noinspection ResultOfMethodCallIgnored
            if (!noMedia.exists()) noMedia.createNewFile();
        } catch (Exception ignored) {}
        return shared;
    }

    /** Where attachments were kept before v2.4 (and still are without the storage permission). */
    static File getPrivateDirectory() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/attachments");
    }

    static File getAttachmentsDirectory() {
        return getDirectory();
    }

    /** Biggest file copied for Claude (it reads text, code and PDFs; more is rarely useful). */
    private static final long MAX_FILE_BYTES = 30L * 1024 * 1024;

    /**
     * Copies any file (a PDF, a text, code...) keeping its name, in a folder of its own; returns
     * its path, or null if it could not be read or is too big. Not on the main thread.
     */
    @Nullable
    static String importFile(Context context, Uri uri) {
        String name = null;
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
            new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (Exception ignored) {}
        if (name == null || name.trim().isEmpty()) name = "file";
        name = name.replaceAll("[/\\\\:*?\"<>|]", "_");
        if (name.matches("\\.+")) name = "file"; // "." and ".." are folders, not names
        File file = new File(new File(getDirectory(), UUID.randomUUID().toString().substring(0, 8)), name);
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            if (in == null) return null;
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > MAX_FILE_BYTES) throw new java.io.IOException("too big");
                out.write(buffer, 0, read);
            }
            return file.getAbsolutePath();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not copy the file: " + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return null;
        }
    }

    /**
     * Moves a file received from the web link into the attachments folder with its name, in a
     * folder of its own; returns its path, or null. Not on the main thread.
     */
    @Nullable
    static String storeFile(File source, String name) {
        name = name.replaceAll("[/\\\\:*?\"<>|\\x00-\\x1f]", "_").trim();
        if (name.isEmpty() || name.matches("\\.+")) name = "file";
        if (name.length() > 120) name = name.substring(name.length() - 120);
        File file = new File(new File(getDirectory(), UUID.randomUUID().toString().substring(0, 8)), name);
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        if (source.renameTo(file)) return file.getAbsolutePath();
        try (InputStream in = new java.io.FileInputStream(source); OutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return file.getAbsolutePath();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not store the file: " + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return null;
        }
    }

    /** Whether a path is a file inside the attachments folder (paths from the web link are checked). */
    static boolean isAttachment(String path) {
        try {
            File file = new File(path).getCanonicalFile();
            String folder = getDirectory().getCanonicalPath() + File.separator;
            String old = getPrivateDirectory().getCanonicalPath() + File.separator;
            return file.isFile() && (file.getPath().startsWith(folder) || file.getPath().startsWith(old));
        } catch (Exception e) {
            return false;
        }
    }

    /** Copies the picture; returns the new file's path, or null if it is not a picture. Not on the main thread. */
    @Nullable
    static String importImage(Context context, Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            // Decode at about the final size: a 12 MP photo never needs to be fully in memory.
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= MAX_SIDE)
                options.inSampleSize *= 2;
            Bitmap bitmap;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                bitmap = BitmapFactory.decodeStream(in, null, options);
            }
            if (bitmap == null) return null;

            float scale = Math.min(1f, MAX_SIDE / (float) Math.max(bitmap.getWidth(), bitmap.getHeight()));
            Matrix matrix = new Matrix();
            matrix.postScale(scale, scale);
            matrix.postRotate(rotationOf(context, uri));
            Bitmap result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);

            File file = new File(getDirectory(), UUID.randomUUID() + ".jpg");
            //noinspection ResultOfMethodCallIgnored
            file.getParentFile().mkdirs();
            try (OutputStream out = new FileOutputStream(file)) {
                result.compress(Bitmap.CompressFormat.JPEG, 85, out);
            }
            return file.getAbsolutePath();
        } catch (Exception | OutOfMemoryError e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not read the picture", new Exception(e));
            return null;
        }
    }

    /** Camera photos are often saved sideways with a "rotate" tag. */
    private static int rotationOf(Context context, Uri uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return 0;
            switch (new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                case ExifInterface.ORIENTATION_ROTATE_90: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    /** The picture as base64, for the message to Claude, or null if the file is gone. */
    @Nullable
    static String toBase64(String path) {
        try (InputStream in = new FileInputStream(path)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) != -1) bytes.write(buffer, 0, read);
            return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return null;
        }
    }

    /** A small copy to show in the chat, or null if the file is gone. */
    @Nullable
    static Bitmap thumbnail(String path, int maxSide) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= maxSide) options.inSampleSize *= 2;
        return BitmapFactory.decodeFile(path, options);
    }
}
