package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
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

    /**
     * An attachment of a saved chat: where it was then, or with the same name in the folder used
     * now (a chat from another phone, or the storage permission changed).
     */
    static String find(String path) {
        int name = path.lastIndexOf("/attachments/") + "/attachments/".length();
        if (name < "/attachments/".length() || new File(path).exists()) return path;
        for (File folder : new File[]{getDirectory(), getPrivateDirectory()}) {
            File file = new File(folder, path.substring(name));
            if (file.isFile()) return file.getAbsolutePath();
        }
        return path;
    }

    /** Biggest file copied for Claude (it reads text, code and PDFs; more is rarely useful). */
    private static final long MAX_FILE_BYTES = 30L * 1024 * 1024;

    /**
     * Copies any file (a PDF, a text, code...) keeping its name, in a folder of its own; returns
     * its path, or null if it could not be read or is too big. Not on the main thread.
     */
    @Nullable
    static String importFile(Context context, Uri uri) {
        File file = newFile(nameOf(context, uri));
        ClaudedroidMedia.Kind kind = ClaudedroidMedia.kindOf(file.getName());
        // A video can weigh a lot: what fits, leaving some room for making another with it.
        long max = kind == null || kind == ClaudedroidMedia.Kind.IMAGE ? MAX_FILE_BYTES : Math.max(MAX_FILE_BYTES, file.getParentFile().getUsableSpace() / 2);
        if (copy(context, uri, file, max)) return file.getAbsolutePath();
        discard(file);
        return null;
    }

    /**
     * The video or sound itself, when it is in the phone's storage and the app can read it: a big
     * one is not copied. Null for anything else. Not on the main thread.
     */
    @Nullable
    static File original(Context context, Uri uri) {
        try {
            String authority = uri.getAuthority(), path = null;
            if ("com.android.externalstorage.documents".equals(authority)) {
                String id = android.provider.DocumentsContract.getDocumentId(uri);
                if (id.startsWith("primary:")) path = new File(Environment.getExternalStorageDirectory(), id.substring(8)).getPath();
            } else if ("com.android.providers.media.documents".equals(authority) || android.provider.MediaStore.AUTHORITY.equals(authority)) {
                if (!android.provider.MediaStore.AUTHORITY.equals(authority)) {
                    String[] id = android.provider.DocumentsContract.getDocumentId(uri).split(":");
                    uri = android.content.ContentUris.withAppendedId("audio".equals(id[0]) ? android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        : android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id[1]));
                }
                //noinspection deprecation: with this target it is still the real path
                try (android.database.Cursor cursor = context.getContentResolver().query(uri, new String[]{android.provider.MediaStore.MediaColumns.DATA}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) path = cursor.getString(0);
                }
            }
            if (path == null) return null;
            File file = new File(path).getCanonicalFile();
            ClaudedroidMedia.Kind kind = ClaudedroidMedia.kindOf(file.getName());
            // Another app chooses what it says: nothing out of the phone's storage.
            boolean shared = file.getPath().startsWith(Environment.getExternalStorageDirectory().getCanonicalPath() + File.separator);
            return shared && kind != null && kind != ClaudedroidMedia.Kind.IMAGE && file.isFile() && file.canRead() ? file : null;
        } catch (Exception e) {
            return null; // it is copied
        }
    }

    /** The name another app gives to what it shares, for {@link #safeName}. */
    static String nameOf(Context context, Uri uri) {
        String name = null;
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
            new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (Exception ignored) {}
        if (name == null && uri.getPath() != null) name = new File(uri.getPath()).getName(); // file:
        return safeName(name);
    }

    /** Copies what another app shares. False when it cannot be read, or it is too big: nothing is left. */
    static boolean copy(Context context, Uri uri, File file, long max) {
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            if (in == null) throw new java.io.IOException("empty");
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > max) throw new java.io.IOException("too big");
                out.write(buffer, 0, read);
            }
            return true;
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not copy the file: " + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return false;
        }
    }

    /** Where an attachment with this name goes: a folder of its own, which is created. */
    private static File newFile(@Nullable String name) {
        File file = new File(new File(getDirectory(), UUID.randomUUID().toString().substring(0, 8)), safeName(name));
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        return file;
    }

    /** A name any storage takes: without the characters it refuses, nor longer than it allows (the extension stays). */
    static String safeName(@Nullable String name) {
        name = name == null ? "" : name.replaceAll("[/\\\\:*?\"<>|\\x00-\\x1f]", "_").trim();
        if (name.isEmpty() || name.matches("\\.+")) return "file"; // "." and ".." are folders, not names
        // Storage counts bytes (255 at most): an accent takes 2 of them, an emoji 4.
        while (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 200) name = name.substring(Math.max(1, name.length() / 10));
        return Character.isLowSurrogate(name.charAt(0)) ? name.substring(1) : name;
    }

    /** Deletes a copy no message has. */
    static void discard(File file) {
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().delete(); // its own folder, empty now
    }

    /**
     * Whether another app shares what only this one can read (its sign-in, a key...) instead of
     * something of its own: the attachments folder can be in the phone's storage, that others read.
     */
    static boolean isPrivate(Context context, Uri uri) {
        try {
            if ("content".equals(uri.getScheme()))
                return uri.getAuthority() == null || uri.getAuthority().replaceAll("^.*@", "").startsWith(context.getPackageName());
            if (!"file".equals(uri.getScheme()) || uri.getPath() == null) return true;
            // Only the phone's storage, rather than anything outside this app's folder: Android has that one
            // under several paths (/data/user/0/..., /data/data/...), and what this process has open in /proc.
            String path = new File(uri.getPath()).getCanonicalPath();
            return !path.startsWith("/storage/") && !path.startsWith(Environment.getExternalStorageDirectory().getCanonicalPath() + File.separator);
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Moves a file received from the web link into the attachments folder with its name, in a
     * folder of its own; returns its path, or null. Not on the main thread.
     */
    @Nullable
    static String storeFile(File source, String name) {
        File file = newFile(name);
        if (source.renameTo(file)) return file.getAbsolutePath();
        try (InputStream in = new java.io.FileInputStream(source); OutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            return file.getAbsolutePath();
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not store the file: " + e.getMessage());
            discard(file);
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
                onWhite(result).compress(Bitmap.CompressFormat.JPEG, 85, out);
            }
            return file.getAbsolutePath();
        } catch (Exception | OutOfMemoryError e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not read the picture", new Exception(e));
            return null;
        }
    }

    /** A JPEG has nothing transparent: it would come out black, and black letters over it could not be read. */
    static Bitmap onWhite(Bitmap bitmap) {
        if (!bitmap.hasAlpha()) return bitmap;
        Bitmap white = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        white.eraseColor(android.graphics.Color.WHITE);
        new android.graphics.Canvas(white).drawBitmap(bitmap, 0, 0, null);
        return white;
    }

    /** Camera photos are often saved sideways with a "rotate" tag. */
    static int rotationOf(Context context, Uri uri) {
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
