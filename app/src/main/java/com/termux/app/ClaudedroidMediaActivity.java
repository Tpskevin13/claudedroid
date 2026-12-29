package com.termux.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaScannerConnection;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Claudedroid: the player: a video, a sound or a picture, on a black screen, with the ones next to
 * it a swipe away. From here Claude can be asked to change it, or shown the frame on screen.
 */
public final class ClaudedroidMediaActivity extends Activity implements TextureView.SurfaceTextureListener {

    private static final String EXTRA_FILE = "file";
    /** The ones to go through (absolute paths); without it, the ones of its folder. */
    private static final String EXTRA_FILES = "files";
    private static final String STATE_POSITION = "position";
    private static final float[] SPEEDS = {0.5f, 0.75f, 1, 1.25f, 1.5f, 2};
    private static final int STEP = 10_000, HIDE_AFTER = 3_000;

    static void open(Context context, File file) {
        open(context, file, null);
    }

    static void open(Context context, File file, @Nullable List<File> among) {
        Intent intent = new Intent(context, ClaudedroidMediaActivity.class).putExtra(EXTRA_FILE, file.getAbsolutePath());
        if (among != null) {
            ArrayList<String> paths = new ArrayList<>();
            for (File other : among) paths.add(other.getAbsolutePath());
            intent.putStringArrayListExtra(EXTRA_FILES, paths);
        }
        context.startActivity(intent);
    }

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private File mFile;
    private ClaudedroidMedia.Kind mKind;
    private List<File> mFiles = new ArrayList<>();

    @Nullable private MediaPlayer mPlayer;
    private boolean mPrepared;
    /** What the user wants: it can be on while the file still loads, or while a call has the sound. */
    private boolean mPlaying;
    private boolean mLoop, mMuted;
    private float mSpeed = 1;
    /** Where to go when it is ready. */
    private int mStartAt;
    private int mVideoWidth, mVideoHeight;
    @Nullable private Surface mSurface;
    private MediaSession mSession;
    private AudioManager mAudio;

    private FrameLayout mStage;
    private TextureView mVideo;
    private ClaudedroidZoomView mPicture;
    private LinearLayout mSound;
    private ImageView mCover;
    private TextView mSongTitle, mSongArtist, mProblem, mTitle, mNow, mTotal, mSpeedButton;
    private View mTop, mBottom;
    private LinearLayout mSeekRow;
    private SeekBar mSeek;
    private ImageView mQuick, mPlay, mPrevious, mNext, mBack, mForward, mTurn;
    private boolean mControls = true, mSeeking;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase));
    }

    @Override
    protected void onCreate(@Nullable Bundle saved) {
        super.onCreate(saved);
        ClaudedroidTheme.apply(this); // for the panels; the player itself is always black
        String path = saved != null ? saved.getString(EXTRA_FILE) : getIntent().getStringExtra(EXTRA_FILE);
        if (path == null) {
            finish();
            return;
        }
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            window.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        mAudio = (AudioManager) getSystemService(AUDIO_SERVICE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        createSession();
        setContentView(createScreen());
        if (saved != null) {
            mStartAt = saved.getInt(STATE_POSITION);
            mLoop = saved.getBoolean("loop");
        }
        show(new File(path), saved == null);
        findOthers();
    }

    // ---------------------------------------------------------------- the screen

    @SuppressLint("ClickableViewAccessibility") // the play button does what a tap does
    private View createScreen() {
        FrameLayout root = new FrameLayout(this);
        mStage = new FrameLayout(this);
        root.addView(mStage, fill());

        mVideo = new TextureView(this);
        mVideo.setSurfaceTextureListener(this);
        mStage.addView(mVideo, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
        mStage.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL || b - t != oldB - oldT) mStage.post(this::fitVideo);
        });
        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                showControls(!mControls);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                float part = e.getX() / Math.max(1, mStage.getWidth());
                if (part < 0.35f) step(-STEP);
                else if (part > 0.65f) step(STEP);
                else setPlaying(!mPlaying);
                return true;
            }

            @Override
            public boolean onFling(@Nullable MotionEvent from, MotionEvent to, float x, float y) {
                if (Math.abs(x) < 2 * Math.abs(y)) return false;
                go(x < 0 ? 1 : -1);
                return true;
            }
        });
        mStage.setOnTouchListener((v, event) -> mKind != ClaudedroidMedia.Kind.IMAGE && gestures.onTouchEvent(event));

        mPicture = new ClaudedroidZoomView(this, new ClaudedroidZoomView.Listener() {
            @Override
            public void onTap() {
                showControls(!mControls);
            }

            @Override
            public void onSwipe(int direction) {
                go(direction);
            }
        });
        mStage.addView(mPicture, fill());

        mSound = new LinearLayout(this);
        mSound.setOrientation(LinearLayout.VERTICAL);
        mSound.setGravity(Gravity.CENTER);
        mSound.setPadding(dp(32), dp(64), dp(32), dp(140));
        mCover = new ImageView(this);
        mCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mSound.addView(mCover, new LinearLayout.LayoutParams(dp(220), dp(220)));
        mSongTitle = text(18);
        mSongTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mSongTitle.setGravity(Gravity.CENTER);
        mSongTitle.setPadding(0, dp(20), 0, dp(4));
        mSound.addView(mSongTitle, ClaudedroidViews.matchWidth());
        mSongArtist = text(14);
        mSongArtist.setAlpha(0.7f);
        mSongArtist.setGravity(Gravity.CENTER);
        mSound.addView(mSongArtist, ClaudedroidViews.matchWidth());
        mStage.addView(mSound, fill());

        mProblem = text(15);
        mProblem.setGravity(Gravity.CENTER);
        mProblem.setPadding(dp(32), 0, dp(32), 0);
        mStage.addView(mProblem, fill());

        mTop = createTop();
        root.addView(mTop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        mBottom = createBottom();
        root.addView(mBottom, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int left = insets.getStableInsetLeft(), right = insets.getStableInsetRight();
            mTop.setPadding(left + dp(4), insets.getStableInsetTop() + dp(4), right + dp(4), dp(24));
            mBottom.setPadding(left + dp(8), dp(28), right + dp(8), insets.getStableInsetBottom() + dp(8));
            return insets;
        });
        return root;
    }

    private View createTop() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(4), dp(4), dp(24));
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xB0000000, 0}));
        bar.addView(button(R.drawable.claudedroid_ic_back, R.string.claudedroid_settings_back, v -> finish()));
        mTitle = text(15);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        bar.addView(mTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mQuick = button(R.drawable.claudedroid_ic_tune, R.string.claudedroid_edit_title, v -> quickEdit());
        bar.addView(mQuick);
        ImageView ask = button(R.drawable.claudedroid_ic_edit, R.string.claudedroid_media_ask, v -> askClaude());
        ask.setImageTintList(ColorStateList.valueOf(accent()));
        bar.addView(ask);
        bar.addView(button(R.drawable.claudedroid_ic_share, R.string.claudedroid_message_share, v -> ClaudedroidFiles.open(this, mFile, Intent.ACTION_SEND)));
        bar.addView(button(R.drawable.claudedroid_ic_more, R.string.claudedroid_chat_more, v -> showMore()));
        return bar;
    }

    private View createBottom() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(28), dp(8), dp(8));
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xC0000000, 0}));

        mSeekRow = new LinearLayout(this);
        mSeekRow.setGravity(Gravity.CENTER_VERTICAL);
        mNow = text(12);
        mNow.setPadding(dp(8), 0, 0, 0);
        mTotal = text(12);
        mTotal.setPadding(0, 0, dp(8), 0);
        mSeek = new SeekBar(this);
        mSeek.setProgressTintList(ColorStateList.valueOf(accent()));
        mSeek.setThumbTintList(ColorStateList.valueOf(accent()));
        mSeek.setProgressBackgroundTintList(ColorStateList.valueOf(0x80FFFFFF));
        mSeek.setContentDescription(getString(R.string.claudedroid_media_position));
        mSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                if (!user) return;
                mNow.setText(ClaudedroidMedia.time(progress));
                seekTo(progress);
                keepControls();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                mSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                mSeeking = false;
                keepControls();
            }
        });
        mSeekRow.addView(mNow, ClaudedroidViews.wrap());
        mSeekRow.addView(mSeek, new LinearLayout.LayoutParams(0, dp(40), 1));
        mSeekRow.addView(mTotal, ClaudedroidViews.wrap());
        panel.addView(mSeekRow, ClaudedroidViews.matchWidth());

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        mSpeedButton = text(14);
        mSpeedButton.setTypeface(Typeface.DEFAULT_BOLD);
        mSpeedButton.setGravity(Gravity.CENTER);
        mSpeedButton.setOnClickListener(v -> chooseSpeed());
        mPrevious = button(R.drawable.claudedroid_ic_previous, R.string.claudedroid_media_previous, v -> go(-1));
        mBack = button(R.drawable.claudedroid_ic_back10, R.string.claudedroid_media_back, v -> step(-STEP));
        mPlay = button(R.drawable.claudedroid_ic_play, R.string.claudedroid_media_play, v -> setPlaying(!mPlaying));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(accent());
        mPlay.setBackground(circle);
        mPlay.setImageTintList(ColorStateList.valueOf(ClaudedroidTheme.onAccent(this)));
        mForward = button(R.drawable.claudedroid_ic_forward10, R.string.claudedroid_media_forward, v -> step(STEP));
        mNext = button(R.drawable.claudedroid_ic_next, R.string.claudedroid_media_next, v -> go(1));
        mTurn = button(R.drawable.claudedroid_ic_fullscreen, R.string.claudedroid_media_turn, v -> turn());
        for (View view : new View[]{mSpeedButton, mPrevious, mBack, mPlay, mForward, mNext, mTurn}) {
            LinearLayout.LayoutParams params = view == mPlay ? new LinearLayout.LayoutParams(dp(56), dp(56)) : new LinearLayout.LayoutParams(0, dp(48), 1);
            if (view != mPlay) params.width = 0;
            row.addView(view, params);
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(16)), dp(60));
        rowParams.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(row, rowParams);
        return panel;
    }

    private ImageView button(int icon, int description, View.OnClickListener onClick) {
        ImageView button = new ImageView(this);
        button.setImageDrawable(getDrawable(icon).mutate());
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(getString(description));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setOnClickListener(v -> {
            keepControls();
            onClick.onClick(v);
        });
        return button;
    }

    private TextView text(int sp) {
        TextView text = new TextView(this);
        text.setTextSize(sp);
        text.setTextColor(Color.WHITE);
        return text;
    }

    private int accent() {
        return ClaudedroidTheme.accent(this);
    }

    private int dp(int value) {
        return ClaudedroidViews.dp(this, value);
    }

    private static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    // ---------------------------------------------------------------- what is shown

    /** The ones next to it, by name as the file list has them. */
    private void findOthers() {
        ArrayList<String> given = getIntent().getStringArrayListExtra(EXTRA_FILES);
        File folder = mFile.getParentFile();
        new Thread(() -> {
            List<File> files = new ArrayList<>();
            if (given != null) {
                for (String path : given) if (new File(path).isFile()) files.add(new File(path));
            } else {
                File[] all = folder == null ? null : folder.listFiles();
                if (all != null) for (File file : all) if (!file.getName().startsWith(".") && ClaudedroidMedia.isMedia(file)) files.add(file);
                Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            }
            runOnUiThread(() -> {
                mFiles = files;
                updateOthers();
            });
        }, "claudedroid-media").start();
    }

    private void updateOthers() {
        int index = mFiles.indexOf(mFile);
        enable(mPrevious, index > 0);
        enable(mNext, index >= 0 && index < mFiles.size() - 1);
    }

    private static void enable(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1 : 0.3f);
    }

    private void go(int direction) {
        int index = mFiles.indexOf(mFile), next = index + direction;
        if (index < 0 || next < 0 || next >= mFiles.size()) return;
        mStartAt = 0;
        show(mFiles.get(next), true);
    }

    private void show(File file, boolean play) {
        release();
        mFile = file;
        ClaudedroidMedia.Kind kind = ClaudedroidMedia.kindOf(file.getName());
        mKind = kind == null ? ClaudedroidMedia.Kind.VIDEO : kind;
        boolean picture = mKind == ClaudedroidMedia.Kind.IMAGE, video = mKind == ClaudedroidMedia.Kind.VIDEO;
        mTitle.setText(file.getName());
        mProblem.setVisibility(View.GONE);
        mVideo.setVisibility(video ? View.VISIBLE : View.GONE);
        mPicture.setVisibility(picture ? View.VISIBLE : View.GONE);
        mSound.setVisibility(mKind == ClaudedroidMedia.Kind.AUDIO ? View.VISIBLE : View.GONE);
        mPicture.setImageDrawable(null);
        mSeekRow.setVisibility(picture ? View.GONE : View.VISIBLE);
        for (View view : new View[]{mSpeedButton, mBack, mPlay, mForward}) view.setVisibility(picture ? View.INVISIBLE : View.VISIBLE);
        if (!ClaudedroidMedia.canChangeSpeed()) mSpeedButton.setVisibility(View.INVISIBLE);
        mQuick.setVisibility(picture ? View.GONE : View.VISIBLE);
        mSpeedButton.setText(speedName(mSpeed));
        mSpeedButton.setContentDescription(getString(R.string.claudedroid_media_speed) + ": " + speedName(mSpeed));
        mSeek.setProgress(0);
        mNow.setText(ClaudedroidMedia.time(0));
        mTotal.setText("");
        updateOthers();
        showControls(true);
        if (!file.isFile()) {
            fail(R.string.claudedroid_files_missing);
        } else if (picture) {
            mPlaying = false;
            loadPicture(file);
        } else {
            mPlaying = play;
            if (!video) loadSong(file);
            prepare(file);
        }
        updatePlay();
    }

    private void loadPicture(File file) {
        new Thread(() -> {
            Drawable drawable = null;
            boolean moves = file.getName().toLowerCase(Locale.ROOT).matches(".*\\.(gif|webp)");
            if (moves && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file));
                } catch (IOException | RuntimeException ignored) {} // below, as a still picture
            }
            if (drawable == null) {
                Bitmap bitmap = ClaudedroidMedia.picture(this, file, 2048);
                if (bitmap != null) drawable = new BitmapDrawable(getResources(), bitmap);
            }
            Drawable ready = drawable;
            runOnUiThread(() -> {
                if (isDestroyed() || !file.equals(mFile)) return;
                if (ready == null) {
                    fail(R.string.claudedroid_media_cannot);
                    return;
                }
                mPicture.setImageDrawable(ready);
                mPicture.setContentDescription(file.getName());
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ready instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) ready).start();
            });
        }, "claudedroid-media").start();
    }

    private void loadSong(File file) {
        mSongTitle.setText(file.getName());
        mSongArtist.setText("");
        mCover.setImageDrawable(ClaudedroidTheme.icon(this, R.drawable.claudedroid_ic_music, accent()));
        mCover.setPadding(dp(50), dp(50), dp(50), dp(50));
        ClaudedroidMedia.preview(this, file, 800, preview -> {
            if (isDestroyed() || !file.equals(mFile) || preview.info == null) return;
            if (!TextUtils.isEmpty(preview.info.title)) mSongTitle.setText(preview.info.title);
            if (!TextUtils.isEmpty(preview.info.artist)) mSongArtist.setText(preview.info.artist);
            if (preview.picture == null) return;
            mCover.setPadding(0, 0, 0, 0);
            mCover.setImageBitmap(preview.picture);
        });
    }

    /** Says why there is nothing on screen; another app may still open it. */
    private void fail(int why) {
        release();
        mPlaying = false;
        mVideo.setVisibility(View.GONE);
        mSound.setVisibility(View.GONE);
        mProblem.setText(why);
        mProblem.setVisibility(View.VISIBLE);
        updatePlay();
        showControls(true);
    }

    // ---------------------------------------------------------------- playing

    private void prepare(File file) {
        MediaPlayer player = new MediaPlayer();
        mPlayer = player;
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(mKind == ClaudedroidMedia.Kind.VIDEO ? AudioAttributes.CONTENT_TYPE_MOVIE : AudioAttributes.CONTENT_TYPE_MUSIC).build());
        player.setOnVideoSizeChangedListener((p, width, height) -> {
            mVideoWidth = width;
            mVideoHeight = height;
            fitVideo();
        });
        player.setOnPreparedListener(p -> {
            if (p != mPlayer) return;
            mPrepared = true;
            mSeek.setMax(Math.max(1, p.getDuration()));
            mTotal.setText(ClaudedroidMedia.time(p.getDuration()));
            p.setLooping(mLoop);
            setVolume();
            if (mStartAt > 0) seekTo(mStartAt);
            else if (!mPlaying) seekTo(1); // its first frame, instead of black
            mStartAt = 0;
            if (mPlaying) start();
            updatePlay();
            mHandler.post(mTick);
        });
        player.setOnCompletionListener(p -> {
            if (p != mPlayer) return;
            int index = mFiles.indexOf(mFile);
            // A folder of songs plays one after the other.
            if (mKind == ClaudedroidMedia.Kind.AUDIO && index >= 0 && index < mFiles.size() - 1
                && ClaudedroidMedia.kindOf(mFiles.get(index + 1).getName()) == ClaudedroidMedia.Kind.AUDIO) {
                go(1);
                return;
            }
            mPlaying = false;
            updatePlay();
            showControls(true);
        });
        player.setOnErrorListener((p, what, extra) -> {
            if (p == mPlayer) fail(R.string.claudedroid_media_cannot);
            return true;
        });
        if (mSurface != null) player.setSurface(mSurface);
        try (FileInputStream in = new FileInputStream(file)) {
            player.setDataSource(in.getFD());
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            fail(R.string.claudedroid_media_cannot);
        }
    }

    private void release() {
        mHandler.removeCallbacks(mTick);
        mPrepared = false;
        mVideoWidth = mVideoHeight = 0;
        if (mPlayer != null) mPlayer.release();
        mPlayer = null;
    }

    private void setPlaying(boolean playing) {
        if (mPlayer == null) return;
        mPlaying = playing;
        if (mPrepared) {
            if (playing) start();
            else mPlayer.pause();
        }
        updatePlay();
        keepControls();
    }

    private void start() {
        //noinspection deprecation: the other way is only for Android 8 and later
        if (mAudio.requestAudioFocus(mFocus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            mPlaying = false; // in a call
            return;
        }
        mPlayer.start();
        setSpeed();
    }

    /** Another app plays something, or a call comes in. */
    private final AudioManager.OnAudioFocusChangeListener mFocus = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) setPlaying(false);
    };

    /** The headphones were unplugged: it does not go on out loud. */
    private final BroadcastReceiver mNoisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            setPlaying(false);
        }
    };

    /** Only while it plays: giving a speed to one that is stopped starts it. */
    private void setSpeed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || mPlayer == null || !mPrepared || !mPlayer.isPlaying()) return;
        try {
            mPlayer.setPlaybackParams(mPlayer.getPlaybackParams().setSpeed(mSpeed));
        } catch (RuntimeException e) { // a format that only plays as it is
            mSpeed = 1;
            mSpeedButton.setText(speedName(mSpeed));
        }
    }

    private void setVolume() {
        if (mPlayer != null) mPlayer.setVolume(mMuted ? 0 : 1, mMuted ? 0 : 1);
    }

    private int position() {
        return mPlayer != null && mPrepared ? mPlayer.getCurrentPosition() : mStartAt;
    }

    private void seekTo(int position) {
        if (mPlayer == null || !mPrepared) return;
        position = Math.max(0, Math.min(position, mPlayer.getDuration()));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) mPlayer.seekTo(position, MediaPlayer.SEEK_CLOSEST);
        else mPlayer.seekTo(position);
        updateSession(position);
    }

    private void step(int ms) {
        if (!mPrepared) return;
        int to = Math.max(0, Math.min(position() + ms, mPlayer.getDuration()));
        seekTo(to);
        mSeek.setProgress(to);
        mNow.setText(ClaudedroidMedia.time(to));
    }

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (mPlayer == null || !mPrepared) return;
            if (!mSeeking) {
                int position = mPlayer.getCurrentPosition();
                mSeek.setProgress(position);
                mNow.setText(ClaudedroidMedia.time(position));
            }
            mHandler.postDelayed(this, 250);
        }
    };

    private void updatePlay() {
        mPlay.setImageResource(mPlaying ? R.drawable.claudedroid_ic_pause : R.drawable.claudedroid_ic_play);
        mPlay.setContentDescription(getString(mPlaying ? R.string.claudedroid_media_pause : R.string.claudedroid_media_play));
        mStage.setKeepScreenOn(mPlaying && mKind == ClaudedroidMedia.Kind.VIDEO);
        updateSession(position());
    }

    /** For the buttons of headphones, and of the small window. */
    private void createSession() {
        mSession = new MediaSession(this, "Claudedroid");
        //noinspection deprecation: needed before Android 8
        mSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { setPlaying(true); }
            @Override public void onPause() { setPlaying(false); }
            @Override public void onSkipToNext() { go(1); }
            @Override public void onSkipToPrevious() { go(-1); }
            @Override public void onSeekTo(long position) { seekTo((int) position); }
        });
    }

    private void updateSession(int position) {
        mSession.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(mPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position, mSpeed).build());
        mSession.setActive(mPlayer != null);
    }

    /** As big as it can be without cutting it. */
    private void fitVideo() {
        int width = mStage.getWidth(), height = mStage.getHeight();
        if (mVideoWidth <= 0 || mVideoHeight <= 0 || width == 0) return;
        float scale = Math.min(width / (float) mVideoWidth, height / (float) mVideoHeight);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) mVideo.getLayoutParams();
        params.width = Math.round(mVideoWidth * scale);
        params.height = Math.round(mVideoHeight * scale);
        mVideo.setLayoutParams(params);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        mSurface = new Surface(texture);
        if (mPlayer == null) return;
        mPlayer.setSurface(mSurface);
        if (mPrepared && !mPlaying) seekTo(position()); // back from another app: the frame is drawn again
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        if (mPlayer != null) mPlayer.setSurface(null);
        if (mSurface != null) mSurface.release();
        mSurface = null;
        return true;
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {}

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    // ---------------------------------------------------------------- the controls

    private final Runnable mHide = () -> showControls(false);

    private void showControls(boolean show) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) show = false;
        mControls = show;
        mTop.setVisibility(show ? View.VISIBLE : View.GONE);
        mBottom.setVisibility(show ? View.VISIBLE : View.GONE);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!show) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        keepControls();
    }

    /** They stay a little longer: something was touched. */
    private void keepControls() {
        mHandler.removeCallbacks(mHide);
        AccessibilityManager accessibility = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        boolean reads = accessibility != null && accessibility.isTouchExplorationEnabled(); // with TalkBack they are looked for one by one
        if (mControls && mPlaying && !mSeeking && !reads && mKind == ClaudedroidMedia.Kind.VIDEO) mHandler.postDelayed(mHide, HIDE_AFTER);
    }

    static String speedName(float speed) {
        return (speed == (int) speed ? String.valueOf((int) speed) : String.valueOf(speed)) + "×";
    }

    private void chooseSpeed() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_media_speed));
        for (float speed : SPEEDS)
            sheet.option(speedName(speed), null, speed == mSpeed, () -> {
                mSpeed = speed;
                mSpeedButton.setText(speedName(speed));
                mSpeedButton.setContentDescription(getString(R.string.claudedroid_media_speed) + ": " + speedName(speed));
                setSpeed();
                updateSession(position());
            });
        sheet.show();
    }

    private void turn() {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(wide ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void showMore() {
        boolean video = mKind == ClaudedroidMedia.Kind.VIDEO, picture = mKind == ClaudedroidMedia.Kind.IMAGE;
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, mFile.getName());
        if (video && mPrepared)
            sheet.option(getString(R.string.claudedroid_media_frame), getString(R.string.claudedroid_media_frame_text), false, this::useFrame)
                .icon(R.drawable.claudedroid_ic_image);
        if (!picture && mPrepared) {
            sheet.option(getString(R.string.claudedroid_media_loop), null, mLoop, () -> {
                mLoop = !mLoop;
                if (mPlayer != null) mPlayer.setLooping(mLoop);
            }).icon(R.drawable.claudedroid_ic_repeat);
            sheet.option(getString(R.string.claudedroid_media_mute), null, mMuted, () -> {
                mMuted = !mMuted;
                setVolume();
            }).icon(R.drawable.claudedroid_ic_speak);
        }
        if (video && mPrepared && canFloat())
            sheet.option(getString(R.string.claudedroid_media_float), getString(R.string.claudedroid_media_float_text), false, this::enterFloat)
                .icon(R.drawable.claudedroid_ic_screen);
        sheet.option(getString(R.string.claudedroid_media_save), null, false, this::save).icon(R.drawable.claudedroid_ic_down)
            .option(getString(R.string.claudedroid_media_other_app), null, false, () -> ClaudedroidFiles.open(this, mFile, Intent.ACTION_VIEW))
            .icon(R.drawable.claudedroid_ic_file)
            .option(getString(R.string.claudedroid_media_details), null, false, this::showDetails).icon(R.drawable.claudedroid_ic_info)
            .option(getString(R.string.claudedroid_media_delete), null, false, this::confirmDelete).icon(R.drawable.claudedroid_ic_delete)
            .show();
    }

    // ---------------------------------------------------------------- Claude, and the file

    /** The usual changes, without Claude; what comes out is shown next. */
    private void quickEdit() {
        if (!mPrepared) return;
        int position = position();
        setPlaying(false);
        ClaudedroidQuickEdit.show(this, mFile, position, mPlayer.getDuration(), this::seekTo, made -> {
            if (!mFiles.contains(made)) mFiles.add(Math.max(0, mFiles.indexOf(mFile) + 1), made);
            mStartAt = 0;
            show(made, true);
            Toast.makeText(this, getString(R.string.claudedroid_media_saved, made.getName()), Toast.LENGTH_LONG).show();
        });
    }

    /** Opens the chat with this file, and what to do with it if one of the usual things was chosen. */
    private void askClaude() {
        if (mKind == ClaudedroidMedia.Kind.IMAGE) {
            File file = mFile;
            new Thread(() -> {
                String copy = ClaudedroidImages.importImage(this, Uri.fromFile(file));
                runOnUiThread(() -> ClaudedroidChatActivity.ask(this, "", copy, copy == null ? file : null));
            }, "claudedroid-media").start();
            return;
        }
        setPlaying(false);
        if (mKind == ClaudedroidMedia.Kind.AUDIO) {
            ClaudedroidChatActivity.ask(this, "", null, mFile);
            return;
        }
        String now = ClaudedroidMedia.time(position());
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_media_ask));
        sheet.option(getString(R.string.claudedroid_media_ask_other), null, false, () -> ClaudedroidChatActivity.ask(this, "", null, mFile))
            .icon(R.drawable.claudedroid_ic_edit);
        String[] ideas = {getString(R.string.claudedroid_media_ask_from, now), getString(R.string.claudedroid_media_ask_to, now), getString(R.string.claudedroid_media_ask_music),
            getString(R.string.claudedroid_media_ask_title), getString(R.string.claudedroid_media_ask_vertical), getString(R.string.claudedroid_media_ask_small)};
        for (String idea : ideas) sheet.option(idea, null, false, () -> ClaudedroidChatActivity.ask(this, idea, null, mFile));
        sheet.show();
    }

    /** The frame on screen goes to the chat as a picture. */
    private void useFrame() {
        setPlaying(false);
        File file = mFile;
        int position = position();
        Bitmap shown = mVideo.getBitmap();
        new Thread(() -> {
            Bitmap frame = ClaudedroidMedia.frame(file, position, 1568);
            if (frame == null) frame = shown;
            File copy = new File(ClaudedroidImages.getDirectory(), UUID.randomUUID() + ".jpg");
            //noinspection ResultOfMethodCallIgnored
            copy.getParentFile().mkdirs();
            boolean done = false;
            if (frame != null) {
                try (OutputStream out = new FileOutputStream(copy)) {
                    done = frame.compress(Bitmap.CompressFormat.JPEG, 90, out);
                } catch (IOException ignored) {} // said below
            }
            boolean saved = done;
            runOnUiThread(() -> {
                if (saved) ClaudedroidChatActivity.ask(this, "", copy.getPath(), null);
                else Toast.makeText(this, R.string.claudedroid_media_frame_failed, Toast.LENGTH_LONG).show();
            });
        }, "claudedroid-media").start();
    }

    private void save() {
        File file = mFile;
        new Thread(() -> {
            File copy = ClaudedroidMedia.saveToGallery(this, file);
            runOnUiThread(() -> Toast.makeText(this, copy == null ? getString(R.string.claudedroid_media_save_failed)
                : getString(R.string.claudedroid_media_saved, copy.getParentFile().getParentFile().getName() + "/" + copy.getParentFile().getName()), Toast.LENGTH_LONG).show());
        }, "claudedroid-media").start();
    }

    private void showDetails() {
        File file = mFile;
        ClaudedroidMedia.preview(this, file, 200, preview -> {
            if (isDestroyed()) return;
            StringBuilder text = new StringBuilder();
            ClaudedroidMedia.Info info = preview.info;
            if (info != null && info.width > 0) text.append(info.width).append(" × ").append(info.height).append(info.fps > 0 ? ", " + info.fps + " FPS" : "").append('\n');
            if (info != null && info.duration > 0) text.append(ClaudedroidMedia.time(info.duration)).append('\n');
            text.append(Formatter.formatShortFileSize(this, file.length())).append('\n')
                .append(java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(file.lastModified()))).append("\n\n")
                .append(ClaudedroidToolText.shortenPath(file.getAbsolutePath()));
            new AlertDialog.Builder(this).setTitle(file.getName()).setMessage(text).setPositiveButton(R.string.claudedroid_close, null)
                .setNeutralButton(R.string.claudedroid_media_copy_path, (d, w) -> ClaudedroidViews.copy(this, "Claudedroid", file.getAbsolutePath())).show();
        });
    }

    private void confirmDelete() {
        File file = mFile;
        new AlertDialog.Builder(this).setTitle(getString(R.string.claudedroid_media_delete_title, file.getName())).setMessage(R.string.claudedroid_media_delete_text)
            .setPositiveButton(R.string.claudedroid_media_delete, (d, w) -> {
                release();
                if (!file.delete()) {
                    Toast.makeText(this, R.string.claudedroid_media_delete_failed, Toast.LENGTH_LONG).show();
                    show(file, false);
                    return;
                }
                MediaScannerConnection.scanFile(getApplicationContext(), new String[]{file.getPath()}, null, null); // out of the gallery too
                int index = mFiles.indexOf(file);
                mFiles.remove(file);
                if (index < 0 || mFiles.isEmpty()) finish();
                else show(mFiles.get(Math.min(index, mFiles.size() - 1)), false);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
    }

    // ---------------------------------------------------------------- the small window

    private boolean canFloat() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterFloat() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        // Android refuses anything longer than this.
        float shape = Math.max(0.42f, Math.min(2.38f, mVideoWidth / (float) Math.max(1, mVideoHeight)));
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(Math.round(shape * 1000), 1000)).build());
        } catch (RuntimeException e) { // turned off for the app in Android's settings
            Toast.makeText(this, R.string.claudedroid_media_float_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean floating, Configuration configuration) {
        super.onPictureInPictureModeChanged(floating, configuration);
        showControls(!floating);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClaudedroidSecurity.onResume(this); // the app lock covers this screen too
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(mNoisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override
    protected void onStop() {
        super.onStop();
        unregisterReceiver(mNoisy);
        setPlaying(false);
        //noinspection deprecation
        mAudio.abandonAudioFocus(mFocus);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (mFile == null) return;
        state.putString(EXTRA_FILE, mFile.getAbsolutePath());
        state.putInt(STATE_POSITION, position());
        state.putBoolean("loop", mLoop);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mHandler.removeCallbacksAndMessages(null);
        release();
        if (mSession != null) mSession.release();
    }

    /** For the tests. */
    @Nullable
    File getShown() {
        return mFile;
    }
}
