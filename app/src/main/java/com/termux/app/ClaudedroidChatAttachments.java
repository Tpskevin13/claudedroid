package com.termux.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.R;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Claudedroid: the pictures and files that go with the next message: the + of the message box, the
 * camera, and the row where they wait.
 */
final class ClaudedroidChatAttachments extends ClaudedroidChatPart {

    private static final int CAMERA_REQUEST_CODE = 1704;
    private static final int GALLERY_REQUEST_CODE = 1705;
    private static final int FILE_REQUEST_CODE = 1706;
    private static final String STATE_IMAGES = "pending_images";
    private static final String STATE_FILES = "pending_files";
    private static final String STATE_COPIES = "pending_copies";

    private final View mScroll;
    private final LinearLayout mList;

    /** Pictures for the next message (files in ~/.claudedroid/attachments). */
    private final ArrayList<String> mImages = new ArrayList<>();
    /** Other files for the next message (PDFs, texts, code). */
    private final ArrayList<String> mFiles = new ArrayList<>();
    /** Of both, the ones copied for that message: nothing else has them. */
    private final Set<String> mCopies = new HashSet<>();
    /** Where the camera app saves the photo. */
    private final File mCameraFile;

    ClaudedroidChatAttachments(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mScroll = activity.findViewById(R.id.claudedroid_chat_attachments_scroll);
        mList = activity.findViewById(R.id.claudedroid_chat_attachments);
        mCameraFile = new File(activity.getCacheDir(), "camera/photo.jpg");
        activity.findViewById(R.id.claudedroid_chat_attach).setOnClickListener(v -> choose());
    }

    boolean isEmpty() {
        return mImages.isEmpty() && mFiles.isEmpty();
    }

    List<String> getImages() { return new ArrayList<>(mImages); }
    List<String> getFiles() { return new ArrayList<>(mFiles); }

    /** They were sent with a message: it keeps their copies. */
    void sent() {
        mImages.clear();
        mFiles.clear();
        mCopies.clear();
        show();
    }

    /** Only these were sent. */
    void sent(List<String> paths) {
        mImages.removeAll(paths);
        mFiles.removeAll(paths);
        mCopies.removeAll(paths);
        show();
    }

    /** These are not going to be sent: their copies are deleted. */
    void discard(List<String> paths) {
        for (String path : paths) remove(mImages.contains(path) ? mImages : mFiles, path);
    }

    /** When everything chosen or shared until now is attached. */
    void whenReady(Runnable action) {
        sImporter.execute(() -> mActivity.runOnUiThread(() -> {
            if (!mActivity.isDestroyed()) action.run();
        }));
    }

    /** The ones of a message that goes back to the box. */
    void addAll(List<String> images, List<String> files) {
        for (String path : images) if (!mImages.contains(path)) mImages.add(path);
        for (String path : files) if (!mFiles.contains(path)) mFiles.add(path);
        show();
    }

    void saveState(Bundle state) {
        state.putStringArrayList(STATE_IMAGES, mImages);
        state.putStringArrayList(STATE_FILES, mFiles);
        state.putStringArrayList(STATE_COPIES, new ArrayList<>(mCopies));
    }

    void restoreState(Bundle state) {
        ArrayList<String> images = state.getStringArrayList(STATE_IMAGES), files = state.getStringArrayList(STATE_FILES);
        if (images != null) mImages.addAll(images);
        if (files != null) mFiles.addAll(files);
        ArrayList<String> copies = state.getStringArrayList(STATE_COPIES);
        if (copies != null) mCopies.addAll(copies); // deleted when they are taken out
    }

    void saveDraft(android.content.SharedPreferences.Editor draft) {
        draft.putString("images", new JSONArray(mImages).toString()).putString("files", new JSONArray(mFiles).toString());
    }

    void restoreDraft(android.content.SharedPreferences draft) {
        addExisting(mImages, draft.getString("images", "[]"));
        addExisting(mFiles, draft.getString("files", "[]"));
    }

    private static void addExisting(List<String> list, String paths) {
        try {
            JSONArray saved = new JSONArray(paths);
            for (int i = 0; i < saved.length(); i++)
                if (new File(saved.getString(i)).isFile()) list.add(saved.getString(i));
        } catch (org.json.JSONException ignored) {}
    }

    void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        if (resultCode != Activity.RESULT_OK) return;
        if (requestCode == CAMERA_REQUEST_CODE) importImage(FileProvider.getUriForFile(mActivity, mActivity.fileAuthority(), mCameraFile));
        else if (requestCode == GALLERY_REQUEST_CODE) addShared(chosen(data)); // videos too
        else if (requestCode == FILE_REQUEST_CODE) for (Uri uri : chosen(data)) importFile(uri);
    }

    /** What the user chose in another app: one or several. */
    private static List<Uri> chosen(@Nullable Intent data) {
        List<Uri> chosen = new ArrayList<>();
        if (data == null) return chosen;
        ClipData clip = data.getClipData();
        for (int i = 0; clip != null && i < clip.getItemCount(); i++) chosen.add(clip.getItemAt(i).getUri());
        if (clip == null && data.getData() != null) chosen.add(data.getData());
        return chosen;
    }

    /** Pictures and files shared from another app. */
    void addShared(List<Uri> files) {
        for (Uri uri : files) {
            String type = null;
            try {
                type = mActivity.getContentResolver().getType(uri);
            } catch (RuntimeException ignored) {} // importing it says why
            if (type != null && type.startsWith("image/")) importImage(uri, true);
            else importFile(uri);
        }
    }

    /** The + of the message box: make a video, attach a picture or a file, or a quick command. */
    private void choose() {
        new ClaudedroidSheet(mActivity, null)
            .option(getString(R.string.claudedroid_video_title), getString(R.string.claudedroid_video_menu_text), false, () -> ClaudedroidVideoActivity.open(mActivity))
            .icon(R.drawable.claudedroid_ic_video)
            .option(getString(R.string.claudedroid_attach_camera), null, false, this::openCamera)
            .icon(R.drawable.claudedroid_ic_camera)
            .option(getString(R.string.claudedroid_attach_gallery), null, false, this::openGallery)
            .icon(R.drawable.claudedroid_ic_image)
            .option(getString(R.string.claudedroid_attach_file), getString(R.string.claudedroid_attach_file_text), false, this::openFile)
            .icon(R.drawable.claudedroid_ic_file)
            .option(getString(R.string.claudedroid_commands_title), getString(R.string.claudedroid_commands_hint), false, () -> mActivity.mCommands.choose(false))
            .icon(R.drawable.claudedroid_ic_command)
            .option(getString(R.string.claudedroid_snippets_title), getString(R.string.claudedroid_snippets_hint), false, mActivity.mCommands::chooseSaved)
            .icon(R.drawable.claudedroid_ic_bookmark)
            .option(getString(R.string.claudedroid_hands_free), getString(R.string.claudedroid_hands_free_text), false, mActivity.mHandsFree::start)
            .icon(R.drawable.claudedroid_ic_mic)
            .show();
    }

    private void openFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            mActivity.startActivityForResult(intent, FILE_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(mActivity, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    /** One at a time: they are attached in the order they were chosen, and a big picture takes memory. */
    private static final java.util.concurrent.ExecutorService sImporter = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** Copies the file in the background and adds it to the next message. */
    private void importFile(Uri uri) {
        sImporter.execute(() -> {
            File original = ClaudedroidImages.original(mActivity, uri);
            if (original != null) { // not a copy: taking it out of the message deletes nothing
                mActivity.runOnUiThread(() -> addAll(java.util.Collections.emptyList(), java.util.Collections.singletonList(original.getPath())));
                return;
            }
            String path = ClaudedroidImages.importFile(mActivity, uri);
            mActivity.runOnUiThread(() -> {
                if (path == null) {
                    if (!mActivity.isDestroyed()) Toast.makeText(mActivity, R.string.claudedroid_attach_file_failed, Toast.LENGTH_LONG).show();
                } else add(mFiles, path);
            });
        });
    }

    /** A picture made for the next message (a frame of a video): nothing else has it. */
    void addPicture(String copy) {
        add(mImages, copy);
    }

    private void add(List<String> list, String copy) {
        if (mActivity.isDestroyed()) {
            ClaudedroidImages.discard(new File(copy));
            return;
        }
        list.add(copy);
        mCopies.add(copy);
        show();
    }

    /** Its copy goes too, unless it came with a message sent before. */
    private void remove(List<String> list, String path) {
        list.remove(path);
        if (mCopies.remove(path)) ClaudedroidImages.discard(new File(path));
        show();
    }

    private void openCamera() {
        //noinspection ResultOfMethodCallIgnored
        mCameraFile.getParentFile().mkdirs();
        //noinspection ResultOfMethodCallIgnored
        mCameraFile.delete(); // the last photo: a camera app that saves nothing would send it again
        Uri uri = FileProvider.getUriForFile(mActivity, mActivity.fileAuthority(), mCameraFile);
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // Older Androids only give the permission through the clip data.
        intent.setClipData(ClipData.newRawUri("", uri));
        try {
            mActivity.startActivityForResult(intent, CAMERA_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(mActivity, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            mActivity.startActivityForResult(intent, GALLERY_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(mActivity, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    /** Copies the picture in the background and adds it to the next message. */
    private void importImage(Uri uri) {
        importImage(uri, false);
    }

    /** @param orFile a picture Android cannot open (an SVG...) is attached as a file. */
    private void importImage(Uri uri, boolean orFile) {
        sImporter.execute(() -> {
            String path = ClaudedroidImages.importImage(mActivity, uri);
            String file = path == null && orFile ? ClaudedroidImages.importFile(mActivity, uri) : null;
            mActivity.runOnUiThread(() -> {
                if (path != null) add(mImages, path);
                else if (file != null) add(mFiles, file);
                else if (!mActivity.isDestroyed())
                    Toast.makeText(mActivity, orFile ? R.string.claudedroid_attach_file_failed : R.string.claudedroid_attach_failed, Toast.LENGTH_LONG).show();
            });
        });
    }

    /** The pictures waiting to be sent; tapping one removes it. */
    void show() {
        mActivity.updateSend();
        mList.removeAllViews();
        mScroll.setVisibility(mImages.isEmpty() && mFiles.isEmpty() ? View.GONE : View.VISIBLE);
        for (String path : mFiles) {
            // A file: a chip with its name and a ✕.
            TextView chip = newText(13, R.attr.cdText);
            chip.setText(new File(path).getName());
            chip.setCompoundDrawablePadding(dp(8));
            chip.setCompoundDrawablesRelative(small(ClaudedroidFiles.iconOf(new File(path)), 0), null, small(R.drawable.claudedroid_ic_close, R.attr.cdTextSecondary), null);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            chip.setMaxWidth(dp(220));
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackgroundResource(R.drawable.claudedroid_chip);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setMinHeight(dp(40));
            chip.setContentDescription(getString(R.string.claudedroid_attach_remove) + ": " + chip.getText());
            chip.setOnClickListener(v -> remove(mFiles, path));
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipParams.topMargin = dp(8);
            chipParams.setMarginEnd(dp(8));
            mList.addView(chip, chipParams);
        }
        for (String path : mImages) {
            // The picture with rounded corners and a ✕ in its corner to remove it.
            FrameLayout frame = new FrameLayout(mActivity);
            ImageView image = new ImageView(mActivity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(ClaudedroidImages.thumbnail(path, dp(128)));
            image.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
                }
            });
            image.setClipToOutline(true);
            FrameLayout.LayoutParams imageParams = new FrameLayout.LayoutParams(dp(64), dp(64));
            imageParams.topMargin = dp(8);
            imageParams.setMarginEnd(dp(8));
            frame.addView(image, imageParams);

            ImageView remove = new ImageView(mActivity);
            remove.setImageDrawable(ClaudedroidTheme.icon(mActivity, R.drawable.claudedroid_ic_close, Color.WHITE));
            remove.setPadding(dp(5), dp(5), dp(5), dp(5));
            remove.setBackgroundResource(R.drawable.claudedroid_remove_badge);
            image.setContentDescription(getString(R.string.claudedroid_attach_remove) + ": " + new File(path).getName());
            remove.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // the picture does the same
            FrameLayout.LayoutParams removeParams = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.END);
            frame.addView(remove, removeParams);

            View.OnClickListener onRemove = v -> remove(mImages, path);
            remove.setOnClickListener(onRemove);
            image.setOnClickListener(onRemove);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(4));
            mList.addView(frame, params);
        }
    }
}
