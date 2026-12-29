package com.termux.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.R;
import com.termux.shared.termux.shell.ClaudedroidProot;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Claudedroid: "What video do you want?": an idea, the clips and photos for it and how it should
 * be. It goes to a new chat, where Claude makes it with the video skill. Below, the videos already there.
 */
public final class ClaudedroidVideoActivity extends ClaudedroidScreen {

    private static final int MATERIAL_REQUEST = 1, EDIT_REQUEST = 2;
    private static final int MAX_VIDEOS = 60, COLUMNS = 3;

    /** As video.py names them; the first of each: Claude chooses. */
    private static final String[] SIZES = {"9:16", "16:9", "1:1", "4:5"};
    private static final String[] LENGTHS = {"", "15", "30", "60", "90"};
    private static final String[] FPS = {"30", "24", "60"};
    private static final String[] STYLES = {"", "neon", "minimal", "cinema", "pixel", "vivid", "ocean", "retro", "party", "paper"};
    private static final String[] MUSIC = {"", "electronic", "happy", "calm", "epic", "lofi", "none"};

    private EditText mIdea;
    private LinearLayout mMaterial, mVideos, mVoice;
    private TextView mNoVideos;
    private final ArrayList<String> mFiles = new ArrayList<>();
    /** What is chosen in each row: size, length, style, music, narration, FPS. */
    private int[] mChosen = new int[6];

    static void open(Context context) {
        context.startActivity(new Intent(context, ClaudedroidVideoActivity.class));
    }

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            if (saved.getStringArrayList("files") != null) mFiles.addAll(saved.getStringArrayList("files"));
            if (saved.getIntArray("chosen") != null) mChosen = saved.getIntArray("chosen");
        }
        LinearLayout root = createScreen(getString(R.string.claudedroid_video_title));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, dp(32));
        content.setFocusableInTouchMode(true); // or the box takes the focus when the screen comes back, and scrolls to itself
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        mIdea = new EditText(this);
        mIdea.setId(R.id.claudedroid_video_idea); // Android keeps its text
        mIdea.setHint(R.string.claudedroid_video_hint);
        mIdea.setTextSize(16);
        mIdea.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        mIdea.setHintTextColor(ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        mIdea.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        mIdea.setMinLines(3);
        mIdea.setMaxLines(8);
        mIdea.setGravity(Gravity.TOP);
        mIdea.setBackgroundResource(R.drawable.claudedroid_chip);
        mIdea.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams ideaParams = ClaudedroidViews.matchWidth();
        ideaParams.setMargins(dp(16), dp(8), dp(16), dp(4));
        content.addView(mIdea, ideaParams);

        LinearLayout ideas = newButtons();
        String[] names = getResources().getStringArray(R.array.claudedroid_video_ideas), texts = getResources().getStringArray(R.array.claudedroid_video_idea_texts);
        for (int i = 0; i < names.length; i++) {
            String text = texts[i];
            addChoice(ideas, names[i], false, () -> {
                mIdea.setText(text);
                mIdea.setSelection(text.length());
            });
        }
        content.addView(sideways(ideas));

        content.addView(newHeader(getString(R.string.claudedroid_video_material)));
        mMaterial = new LinearLayout(this);
        mMaterial.setGravity(Gravity.CENTER_VERTICAL);
        mMaterial.setPadding(dp(16), dp(4), dp(16), dp(4));
        content.addView(sideways(mMaterial));

        addChoices(content, 0, R.string.claudedroid_video_size, getResources().getStringArray(R.array.claudedroid_video_sizes));
        addChoices(content, 1, R.string.claudedroid_video_length, getResources().getStringArray(R.array.claudedroid_video_lengths));
        addChoices(content, 5, R.string.claudedroid_video_fps, getResources().getStringArray(R.array.claudedroid_video_fps_choices));
        addChoices(content, 2, R.string.claudedroid_video_style, getResources().getStringArray(R.array.claudedroid_video_styles));
        addChoices(content, 3, R.string.claudedroid_video_music, getResources().getStringArray(R.array.claudedroid_video_musics));
        addChoices(content, 4, R.string.claudedroid_video_voice, getResources().getStringArray(R.array.claudedroid_video_voices));
        mVoice = new LinearLayout(this);
        mVoice.setOrientation(LinearLayout.VERTICAL);
        content.addView(mVoice);
        showVoice();

        LinearLayout make = newButtons();
        make.setGravity(Gravity.CENTER);
        make.setPadding(dp(16), dp(20), dp(16), dp(4));
        addMain(make, getString(R.string.claudedroid_video_make), this::make);
        content.addView(make);
        TextView note = newNote(getString(R.string.claudedroid_video_note));
        note.setTextSize(12);
        note.setGravity(Gravity.CENTER);
        content.addView(note);

        content.addView(newHeader(getString(R.string.claudedroid_video_yours)));
        content.addView(newRow(R.drawable.claudedroid_ic_edit, getString(R.string.claudedroid_video_edit), getString(R.string.claudedroid_video_edit_text),
            () -> choose(EDIT_REQUEST, false, "video/*", "audio/*")));
        mNoVideos = newNote(getString(R.string.claudedroid_video_none));
        content.addView(mNoVideos);
        mVideos = new LinearLayout(this);
        mVideos.setOrientation(LinearLayout.VERTICAL);
        mVideos.setPadding(dp(14), dp(6), dp(14), 0);
        content.addView(mVideos);
        showMaterial();
    }

    private View sideways(View row) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(row);
        return scroll;
    }

    private void addChoices(LinearLayout content, int which, int title, String[] names) {
        content.addView(newHeader(getString(title)));
        LinearLayout row = newButtons();
        content.addView(sideways(row));
        fillChoices(row, which, names);
    }

    private void fillChoices(LinearLayout row, int which, String[] names) {
        row.removeAllViews();
        for (int i = 0; i < names.length; i++) {
            int index = i;
            addChoice(row, names[i], i == mChosen[which], () -> {
                mChosen[which] = index;
                fillChoices(row, which, names);
                if (which == 4) showVoice();
            });
        }
    }

    /** Which voice narrates, once there is a narration. */
    private void showVoice() {
        mVoice.removeAllViews();
        if (mChosen[4] > 0) mVoice.addView(newRow(R.drawable.claudedroid_ic_speak, getString(R.string.claudedroid_voice_title), getString(R.string.claudedroid_voice_text),
            () -> ClaudedroidVoices.pick(this, () -> Toast.makeText(this, R.string.claudedroid_voice_chosen, Toast.LENGTH_SHORT).show())));
    }

    // ---------------------------------------------------------------- the material

    private void showMaterial() {
        mMaterial.removeAllViews();
        addChip(mMaterial, R.drawable.claudedroid_ic_plus, getString(R.string.claudedroid_video_add), () -> choose(MATERIAL_REQUEST, true, "image/*", "video/*", "audio/*"));
        for (String path : mFiles) {
            View card = ClaudedroidMediaCard.create(this, new File(path), dp(96));
            LinearLayout.LayoutParams params = card.getLayoutParams() == null ? ClaudedroidViews.wrap() : (LinearLayout.LayoutParams) card.getLayoutParams();
            params.setMarginEnd(dp(8));
            card.setContentDescription(getString(R.string.claudedroid_attach_remove) + ": " + new File(path).getName());
            card.setOnClickListener(v -> new ClaudedroidSheet(this, new File(path).getName())
                .option(getString(R.string.claudedroid_media_play), null, false, () -> ClaudedroidMediaActivity.open(this, new File(path))).icon(R.drawable.claudedroid_ic_play)
                .option(getString(R.string.claudedroid_attach_remove), null, false, () -> {
                    mFiles.remove(path);
                    showMaterial();
                }).icon(R.drawable.claudedroid_ic_close).show());
            mMaterial.addView(card, params);
        }
    }

    private void choose(int request, boolean several, String... types) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, types)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, several), request);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, @Nullable Intent data) {
        super.onActivityResult(request, result, data);
        if (result != Activity.RESULT_OK || data == null) return;
        List<Uri> chosen = new ArrayList<>();
        ClipData clip = data.getClipData();
        for (int i = 0; clip != null && i < clip.getItemCount(); i++) chosen.add(clip.getItemAt(i).getUri());
        if (clip == null && data.getData() != null) chosen.add(data.getData());
        bring(chosen, file -> {
            if (request == EDIT_REQUEST) {
                ClaudedroidMediaActivity.open(this, file);
            } else if (!mFiles.contains(file.getPath())) {
                mFiles.add(file.getPath());
                showMaterial();
            }
        });
    }

    /** The files themselves when the app can read them; a copy of the others. */
    private void bring(List<Uri> chosen, Consumer<File> onFile) {
        new Thread(() -> {
            for (Uri uri : chosen) {
                File original = ClaudedroidImages.original(this, uri);
                String path = original != null ? original.getPath() : ClaudedroidImages.importFile(this, uri);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (path == null) Toast.makeText(this, R.string.claudedroid_attach_file_failed, Toast.LENGTH_LONG).show();
                    else onFile.accept(new File(path));
                });
            }
        }, "claudedroid-material").start();
    }

    // ---------------------------------------------------------------- to Claude

    private void make() {
        String idea = mIdea.getText().toString().trim();
        if (idea.isEmpty() && mFiles.isEmpty()) {
            mIdea.requestFocus();
            Toast.makeText(this, R.string.claudedroid_video_no_idea, Toast.LENGTH_LONG).show();
            return;
        }
        if (ClaudedroidChatActivity.waitsForCopy(this)) return;
        ClaudedroidVideo.prepare(this, true, () -> {
            ClaudedroidVideo.installSkill(this, true);
            ClaudedroidChatActivity.start(this, request(idea), new ArrayList<>(mFiles));
        });
    }

    /** What Claude reads: the idea as it was written, and what was chosen with video.py's names. */
    String request(String idea) {
        StringBuilder text = new StringBuilder(getString(R.string.claudedroid_video_request));
        if (!idea.isEmpty()) text.append("\n\n").append(idea);
        List<String> details = new ArrayList<>();
        details.add("size " + SIZES[mChosen[0]]);
        details.add(FPS[mChosen[5]] + " fps");
        if (mChosen[1] > 0) details.add(LENGTHS[mChosen[1]] + " s");
        if (mChosen[2] > 0) details.add("style " + STYLES[mChosen[2]]);
        if (mChosen[3] > 0) details.add("music " + MUSIC[mChosen[3]]);
        if (mChosen[4] > 0) details.add("narrate");
        text.append("\n\n[").append(ClaudedroidVideo.SKILL).append(": ").append(android.text.TextUtils.join(", ", details)).append(". Save it in ")
            .append(ClaudedroidProot.toVirtualPath(ClaudedroidMedia.videosFolder().getAbsolutePath())).append(']');
        return text.toString();
    }

    // ---------------------------------------------------------------- the ones already made

    @Override
    protected void onResume() {
        super.onResume();
        File project = ClaudedroidProjects.current(this).getDirectory();
        new Thread(() -> {
            List<File> videos = ClaudedroidMedia.recent(Arrays.asList(ClaudedroidMedia.videosFolder(), project), ClaudedroidMedia.Kind.VIDEO, MAX_VIDEOS);
            runOnUiThread(() -> {
                if (!isDestroyed()) showVideos(videos);
            });
        }, "claudedroid-videos").start();
    }

    private void showVideos(List<File> videos) {
        if (videos.equals(mVideos.getTag())) return;
        mVideos.setTag(videos);
        mVideos.removeAllViews();
        mNoVideos.setVisibility(videos.isEmpty() ? View.VISIBLE : View.GONE);
        LinearLayout row = null;
        for (int i = 0; i < videos.size() || i % COLUMNS != 0; i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(this);
                mVideos.addView(row, ClaudedroidViews.matchWidth());
            }
            FrameLayout cell = new FrameLayout(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(190), 1);
            params.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(cell, params);
            if (i >= videos.size()) continue; // an empty place, for the others to keep their width
            File file = videos.get(i);
            View card = ClaudedroidMediaCard.create(this, file, dp(180));
            card.setOnClickListener(v -> ClaudedroidMediaActivity.open(this, file, videos));
            cell.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putStringArrayList("files", mFiles);
        state.putIntArray("chosen", mChosen);
    }
}
