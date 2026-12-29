package com.termux.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.shared.logger.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Claudedroid: what the app knows of videos, sounds and pictures: which files are, how long they
 * last, a picture of them, and where the last ones are. Everything with Android's own decoders,
 * so it works before anything is installed.
 */
final class ClaudedroidMedia {

    enum Kind { VIDEO, AUDIO, IMAGE }

    static final class Info {
        Kind kind;
        /** Milliseconds, 0 when it is not known. */
        long duration;
        /** As it is seen, already turned. */
        int width, height;
        /** Frames per second of a video, 0 when it is not known (before Android 9). */
        int fps;
        boolean sound;
        /** What the file says of itself (a song), or null. */
        @Nullable String title, artist;
    }

    private static final String LOG_TAG = "ClaudedroidMedia";
    private static final List<String> VIDEO = Arrays.asList("mp4", "m4v", "webm", "mkv", "3gp", "mov", "ts", "avi");
    private static final List<String> AUDIO = Arrays.asList("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "mid");
    private static final List<String> IMAGE = Arrays.asList("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif");

    private ClaudedroidMedia() {}

    @Nullable
    static Kind kindOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return null;
        String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return VIDEO.contains(extension) ? Kind.VIDEO : AUDIO.contains(extension) ? Kind.AUDIO : IMAGE.contains(extension) ? Kind.IMAGE : null;
    }

    /** Whether the player opens it. By its name: ".ts" is also TypeScript, that is a text. */
    static boolean isMedia(File file) {
        Kind kind = kindOf(file.getName());
        return kind != null && file.isFile() && file.length() > 0 && !(file.getName().toLowerCase(Locale.ROOT).endsWith(".ts") && !isTransportStream(file));
    }

    /** MPEG's ".ts" starts with the byte 0x47, as "G": and again 188 bytes later. */
    private static boolean isTransportStream(File file) {
        byte[] start = new byte[189];
        try (InputStream in = new FileInputStream(file)) {
            return in.read(start) == start.length && start[0] == 0x47 && start[188] == 0x47;
        } catch (IOException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- what it is (not on the main thread)

    /** Null when Android cannot read it (one that is not finished, or a format it does not know). */
    @Nullable
    static Info read(File file) {
        Info info = new Info();
        info.kind = kindOf(file.getName());
        if (info.kind == null) return null;
        if (info.kind == Kind.IMAGE) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), bounds);
            if (bounds.outWidth <= 0) return null;
            info.width = bounds.outWidth;
            info.height = bounds.outHeight;
            return info;
        }
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(file)) {
            reader.setDataSource(in.getFD());
            info.duration = number(reader, MediaMetadataRetriever.METADATA_KEY_DURATION);
            info.width = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            info.height = (int) number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0) {
                int width = info.width;
                info.width = info.height;
                info.height = width;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.duration > 0)
                info.fps = Math.round(number(reader, MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT) * 1000f / info.duration);
            info.sound = info.kind == Kind.AUDIO || reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null;
            info.title = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            info.artist = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            return info;
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Could not read " + file.getName() + ": " + e.getMessage());
            return null;
        } finally {
            release(reader);
        }
    }

    private static long number(MediaMetadataRetriever reader, int key) {
        try {
            return Long.parseLong(reader.extractMetadata(key));
        } catch (NumberFormatException e) { // null too
            return 0;
        }
    }

    private static void release(MediaMetadataRetriever reader) {
        try {
            reader.release();
        } catch (Exception ignored) {} // it throws since Android 10
    }

    /** "0:07", "12:30", "1:02:03". */
    static String time(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        return seconds >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** The frame at a moment, at most this big; null when there is none. */
    @Nullable
    static Bitmap frame(File file, long ms, int maxSide) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(file)) {
            reader.setDataSource(in.getFD());
            return frame(reader, ms, maxSide);
        } catch (Exception | OutOfMemoryError e) {
            Logger.logDebug(LOG_TAG, "No frame of " + file.getName() + ": " + e.getMessage());
            return null;
        } finally {
            release(reader);
        }
    }

    @Nullable
    private static Bitmap frame(MediaMetadataRetriever reader, long ms, int maxSide) {
        Bitmap frame = reader.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
        if (frame == null) frame = reader.getFrameAtTime(ms * 1000); // the nearest that can be drawn alone
        return frame == null ? null : fit(frame, maxSide);
    }

    private static Bitmap fit(Bitmap bitmap, int maxSide) {
        float scale = maxSide / (float) Math.max(bitmap.getWidth(), bitmap.getHeight());
        return scale >= 1 ? bitmap : Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(bitmap.getWidth() * scale)),
            Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
    }

    /** A picture the right way up, at most this big; null when it is not one. */
    @Nullable
    static Bitmap picture(Context context, File file, int maxSide) {
        try {
            Bitmap bitmap = ClaudedroidImages.thumbnail(file.getPath(), maxSide);
            if (bitmap == null) return null;
            int rotation = ClaudedroidImages.rotationOf(context, Uri.fromFile(file));
            if (rotation == 0) return bitmap;
            Matrix turn = new Matrix();
            turn.postRotate(rotation);
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), turn, true);
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    /** A song's cover, or null. */
    @Nullable
    static Bitmap cover(File file, int maxSide) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(file)) {
            reader.setDataSource(in.getFD());
            byte[] picture = reader.getEmbeddedPicture();
            Bitmap cover = picture == null ? null : BitmapFactory.decodeByteArray(picture, 0, picture.length);
            return cover == null ? null : fit(cover, maxSide);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            release(reader);
        }
    }

    /** Frames of a video in one picture, each with its time: how Claude sees a video. Null when it cannot be read. */
    @Nullable
    static Bitmap sheet(File file, long from, long to, int count) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(file)) {
            reader.setDataSource(in.getFD());
            int across = count <= 4 ? 2 : count <= 9 ? 3 : 4, down = (count + across - 1) / across;
            Bitmap sheet = null;
            Canvas canvas = null;
            Paint letters = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
            int width = 0, height = 0;
            for (int i = 0; i < count; i++) {
                long at = from + (to - from) * (2L * i + 1) / (2L * count);
                Bitmap frame = frame(reader, at, 1400 / Math.max(across, down));
                if (frame == null) continue;
                if (sheet == null) {
                    width = frame.getWidth();
                    height = frame.getHeight();
                    sheet = Bitmap.createBitmap(width * across, height * down, Bitmap.Config.RGB_565);
                    canvas = new Canvas(sheet);
                    letters.setColor(0xFFFFFFFF);
                    letters.setTextSize(Math.max(16, Math.min(width, height) / 9f));
                    edge.set(letters);
                    edge.setColor(0xFF000000);
                    edge.setStyle(Paint.Style.STROKE);
                    edge.setStrokeWidth(4);
                }
                int x = i % across * width, y = i / across * height;
                canvas.drawBitmap(frame, x, y, null);
                String time = String.format(Locale.ROOT, "%.1f s", at / 1000f);
                canvas.drawText(time, x + 6, y + letters.getTextSize() + 2, edge);
                canvas.drawText(time, x + 6, y + letters.getTextSize() + 2, letters);
            }
            return sheet;
        } catch (Exception | OutOfMemoryError e) {
            Logger.logDebug(LOG_TAG, "No sheet of " + file.getName() + ": " + e.getMessage());
            return null;
        } finally {
            release(reader);
        }
    }

    // ---------------------------------------------------------------- small pictures, for lists and the chat

    /** What is shown of a file: its picture (null: it has none) and what is known of it (null: it cannot be read). */
    static final class Preview {
        @Nullable final Bitmap picture;
        @Nullable final Info info;

        Preview(@Nullable Bitmap picture, @Nullable Info info) {
            this.picture = picture;
            this.info = info;
        }
    }

    private static final int CACHE_BYTES = 12 * 1024 * 1024;
    private static final LruCache<String, Preview> sCache = new LruCache<String, Preview>(CACHE_BYTES) {
        @Override
        protected int sizeOf(String key, Preview preview) {
            return 200 + (preview.picture == null ? 0 : preview.picture.getByteCount());
        }
    };
    /** One at a time: a decoder takes memory, and some phones only have a few. */
    private static final ExecutorService sLoader = Executors.newSingleThreadExecutor();

    /** Gives the preview on the main thread; at once when it is known. */
    static void preview(Context context, File file, int maxSide, Consumer<Preview> onReady) {
        String key = file.getPath() + '|' + file.length() + '|' + file.lastModified() + '|' + maxSide;
        Preview known = sCache.get(key);
        if (known != null) {
            onReady.accept(known);
            return;
        }
        Context app = context.getApplicationContext();
        sLoader.execute(() -> {
            Preview made = sCache.get(key);
            if (made == null) {
                Info info = read(file);
                Bitmap picture = info == null ? null : info.kind == Kind.IMAGE ? picture(app, file, maxSide) : info.kind == Kind.AUDIO ? cover(file, maxSide)
                    : frame(file, Math.min(1000, info.duration / 3), maxSide); // the first one is often black
                made = new Preview(picture, info);
                if (info != null) sCache.put(key, made); // one that cannot be read may still be being written
            }
            Preview ready = made;
            new Handler(Looper.getMainLooper()).post(() -> onReady.accept(ready));
        });
    }

    // ---------------------------------------------------------------- where they are

    /** Where the videos made here go: the phone's Claudedroid/videos folder, or the home one without the storage permission. */
    static File videosFolder() {
        File shared = ClaudedroidStorage.folder("videos");
        if (shared != null) return shared;
        File home = new File(com.termux.shared.termux.TermuxConstants.TERMUX_HOME_DIR_PATH, "videos");
        //noinspection ResultOfMethodCallIgnored
        home.mkdirs();
        return home;
    }

    private static final int MAX_DEPTH = 4, MAX_LOOKED = 6000;

    /** The media in these folders and the ones inside, the newest first. Hidden folders and node_modules are left out. */
    static List<File> recent(List<File> folders, @Nullable Kind kind, int max) {
        List<File> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] looked = {0};
        for (File folder : folders) look(folder, kind, MAX_DEPTH, found, seen, looked);
        java.util.Map<File, Long> dates = new java.util.HashMap<>(); // asked once: one can change while they are sorted
        for (File file : found) dates.put(file, file.lastModified());
        java.util.Collections.sort(found, (a, b) -> Long.compare(dates.get(b), dates.get(a)));
        return found.size() > max ? new ArrayList<>(found.subList(0, max)) : found;
    }

    private static void look(File folder, @Nullable Kind kind, int depth, List<File> found, Set<String> seen, int[] looked) {
        try {
            if (!seen.add(folder.getCanonicalPath())) return; // a folder inside another of the list, or a link in a circle
        } catch (IOException e) {
            return;
        }
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (++looked[0] > MAX_LOOKED) return;
            String name = file.getName();
            if (name.startsWith(".") || name.equals("node_modules")) continue;
            if (file.isDirectory()) {
                if (depth > 0) look(file, kind, depth - 1, found, seen, looked);
            } else if (isMedia(file) && (kind == null || kindOf(name) == kind)) {
                found.add(file);
            }
        }
    }

    /** Copies it to the phone's gallery (Movies, Music or Pictures). Null when it could not. Not on the main thread. */
    @Nullable
    static File saveToGallery(Context context, File file) {
        Kind kind = kindOf(file.getName());
        if (kind == null || !ClaudedroidStorage.isAvailable()) return null;
        File folder = new File(Environment.getExternalStoragePublicDirectory(kind == Kind.VIDEO ? Environment.DIRECTORY_MOVIES
            : kind == Kind.AUDIO ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_PICTURES), "Claudedroid");
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        File copy = unused(folder, file.getName());
        try (InputStream in = new FileInputStream(file); OutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[256 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        } catch (IOException e) {
            Logger.logDebug(LOG_TAG, "Could not save to the gallery: " + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            copy.delete();
            return null;
        }
        MediaScannerConnection.scanFile(context.getApplicationContext(), new String[]{copy.getPath()}, null, null);
        return copy;
    }

    /** "video.mp4", or "video (2).mp4" when there is one. */
    static File unused(File folder, String name) {
        int dot = name.lastIndexOf('.');
        String start = dot <= 0 ? name : name.substring(0, dot), end = dot <= 0 ? "" : name.substring(dot);
        File file = new File(folder, name);
        for (int i = 2; file.exists(); i++) file = new File(folder, start + " (" + i + ")" + end);
        return file;
    }

    /** Before Android 6 everything plays at its own speed. */
    static boolean canChangeSpeed() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M;
    }
}
