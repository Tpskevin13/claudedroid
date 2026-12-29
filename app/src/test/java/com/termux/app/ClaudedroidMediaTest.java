package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Looper;
import android.text.SpannableString;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** v4.0: the player, the quick edits, the videos' screen, and what Claude can do with them. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidMediaTest {

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();
    private File mSkill;

    @Before
    public void setUp() {
        mSkill = new File(ClaudedroidSkills.folder(null, false), ClaudedroidVideo.SKILL);
        delete(mSkill);
    }

    private static void delete(File file) {
        File[] files = file.listFiles();
        if (files != null) for (File inside : files) delete(inside);
        file.delete();
    }

    private File file(String name, String text) throws Exception {
        File file = new File(mFolder.getRoot(), name);
        file.getParentFile().mkdirs();
        ClaudedroidTheme.writeFile(file, text);
        return file;
    }

    private File picture(String name) throws Exception {
        File file = new File(mFolder.getRoot(), name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        return file;
    }

    @Test
    public void whatIsMedia() throws Exception {
        assertEquals(ClaudedroidMedia.Kind.VIDEO, ClaudedroidMedia.kindOf("a.b.MP4"));
        assertEquals(ClaudedroidMedia.Kind.AUDIO, ClaudedroidMedia.kindOf("song.mp3"));
        assertEquals(ClaudedroidMedia.Kind.IMAGE, ClaudedroidMedia.kindOf("photo.jpeg"));
        assertNull(ClaudedroidMedia.kindOf("mp4"));
        assertFalse("TypeScript", ClaudedroidMedia.isMedia(file("main.ts", "const G = 1;")));
        assertFalse("empty: it is still being made", ClaudedroidMedia.isMedia(file("new.mp4", "")));
        assertTrue(ClaudedroidMedia.isMedia(file("clip.mp4", "x")));
        assertEquals("0:07", ClaudedroidMedia.time(7_900));
        assertEquals("1:02:03", ClaudedroidMedia.time(3_723_000));
        assertEquals("clip (2).mp4", ClaudedroidMedia.unused(mFolder.getRoot(), "clip.mp4").getName());
    }

    @Test
    public void theLastOnes() throws Exception {
        File old = file("old.mp4", "x"), last = file("in/side/last.mp4", "x");
        old.setLastModified(1_000_000_000_000L);
        file("node_modules/a.mp4", "x");
        file(".hidden/b.mp4", "x");
        file("song.mp3", "x");
        List<File> folders = Arrays.asList(mFolder.getRoot(), new File(mFolder.getRoot(), "in")); // one inside the other
        assertEquals(Arrays.asList(last, old), ClaudedroidMedia.recent(folders, ClaudedroidMedia.Kind.VIDEO, 10));
        assertEquals(Collections.singletonList(last), ClaudedroidMedia.recent(folders, ClaudedroidMedia.Kind.VIDEO, 1));
    }

    /** The videos a message of Claude names are shown under it. */
    @Test
    public void namedInAMessage() throws Exception {
        File video = file("trip.mp4", "x");
        file("notes.txt", "x");
        SpannableString text = new SpannableString("Done: trip.mp4 (see trip.mp4 and notes.txt, not gone.mp4)");
        ClaudedroidFileLinks.mark(text, mFolder.getRoot(), found -> {});
        assertEquals(Collections.singletonList(video), ClaudedroidMediaCard.in(text, mFolder.getRoot()));
    }

    @Test
    public void quickEdits() {
        File trip = new File("/sdcard/trip.one.mov");
        assertEquals("trip.one-trim.mp4", ClaudedroidQuickEdit.nameFor(ClaudedroidQuickEdit.Edit.TRIM, trip));
        assertEquals("trip.one-gif.gif", ClaudedroidQuickEdit.nameFor(ClaudedroidQuickEdit.Edit.GIF, trip));
        assertEquals("trip.one-sound.m4a", ClaudedroidQuickEdit.nameFor(ClaudedroidQuickEdit.Edit.SOUND, trip));
        assertEquals("song-trim.m4a", ClaudedroidQuickEdit.nameFor(ClaudedroidQuickEdit.Edit.TRIM, new File("/sdcard/song.mp3")));

        String trim = String.join(" ", ClaudedroidQuickEdit.arguments(ClaudedroidQuickEdit.Edit.TRIM, "in.mp4", "out.mp4", 1500, 4000, 1));
        assertTrue(trim, trim.contains("-ss 1.500 -t 2.500 -i in.mp4") && trim.contains("libx264") && trim.endsWith("out.mp4"));
        String song = String.join(" ", ClaudedroidQuickEdit.arguments(ClaudedroidQuickEdit.Edit.SPEED, "in.mp3", "out.m4a", 0, 4000, 1.5f));
        assertTrue(song, song.contains("atempo=1.50") && song.contains("-vn") && !song.contains("setpts"));
        String mute = String.join(" ", ClaudedroidQuickEdit.arguments(ClaudedroidQuickEdit.Edit.MUTE, "in.mp4", "out.mp4", 0, 4000, 1));
        assertTrue(mute, mute.contains("-an -c:v copy"));

        assertTrue(ClaudedroidQuickEdit.arguments(ClaudedroidQuickEdit.Edit.FPS, "in.mp4", "out.mp4", 0, 4000, 24).contains("fps=24"));

        assertEquals(1000, ClaudedroidQuickEdit.gifStart(1000, 25_000));
        assertEquals("it ended", 19_000, ClaudedroidQuickEdit.gifStart(25_000, 25_000));
        assertEquals(0, ClaudedroidQuickEdit.gifStart(4000, 4000));

        assertEquals(2500, ClaudedroidQuickEdit.progressOf("out_time_us=2500000"));
        assertEquals(0, ClaudedroidQuickEdit.progressOf("out_time_us=N/A"));
        assertEquals(-1, ClaudedroidQuickEdit.progressOf("frame=12"));
    }

    @Test
    public void theSkill() throws Exception {
        ClaudedroidVideo.installSkill(mContext, false);
        assertTrue(new File(mSkill, "video.py").length() > 10_000);
        assertEquals(ClaudedroidVideo.SKILL, ClaudedroidSkills.field(ClaudedroidTheme.readFile(new File(mSkill, "SKILL.md")), "name"));

        assertTrue(new File(mSkill, "fonts/Poppins-ExtraBold.ttf").length() > 10_000);

        delete(mSkill); // the user does not want it
        ClaudedroidVideo.installSkill(mContext, false);
        assertFalse(mSkill.exists());
        ClaudedroidVideo.installSkill(mContext, true); // but asks for a video
        assertTrue(mSkill.exists());

        delete(mSkill);
        mSkill.mkdirs();
        ClaudedroidTheme.writeFile(new File(mSkill, "SKILL.md"), "mine");
        ClaudedroidVideo.installSkill(mContext, true);
        assertEquals("mine", ClaudedroidTheme.readFile(new File(mSkill, "SKILL.md")).trim());
        delete(mSkill);
    }

    @Test
    public void theVoices() {
        android.speech.tts.Voice spain = voice("es-es-x-eea-local", "es-ES", false), here = voice("es-us-x-sfb-local", "es-US", false);
        android.speech.tts.Voice online = voice("es-us-x-sfb-network", "es-US", true), missing = voice("es-us-x-esd-local", "es-US", false, "notInstalled");
        java.util.List<android.speech.tts.Voice> voices = ClaudedroidVoices.sort(java.util.Arrays.asList(spain, online, missing, voice("en-us-x-iob-local", "en-US", false),
            voice("es-US-language", "es-US", false), here), java.util.Locale.forLanguageTag("es-AR"));
        assertEquals(java.util.Arrays.asList(here, online, spain), voices);

        assertEquals("by default, without Internet", here, ClaudedroidVoices.choose(mContext, voices, ""));
        ClaudedroidVoices.setChosen(mContext, online.getName());
        assertEquals(online, ClaudedroidVoices.choose(mContext, voices, ""));
        assertEquals(spain, ClaudedroidVoices.choose(mContext, voices, spain.getName()));
        assertNull(ClaudedroidVoices.choose(mContext, voices, "none"));
        ClaudedroidVoices.setChosen(mContext, "");
    }

    private static android.speech.tts.Voice voice(String name, String locale, boolean online, String... features) {
        return new android.speech.tts.Voice(name, java.util.Locale.forLanguageTag(locale), 400, 200, online, new java.util.HashSet<>(java.util.Arrays.asList(features)));
    }

    private JSONObject call(String name, String arguments) throws Exception {
        return ClaudedroidMediaTools.call(mContext, name, new JSONObject(arguments));
    }

    @Test
    public void toolsForClaude() throws Exception {
        assertEquals(4, ClaudedroidMediaTools.tools().length());
        assertTrue(call("media_info", "{}").optBoolean("isError"));
        assertTrue(call("look_at_video", "{\"path\":\"/sdcard/none.mp4\"}").optBoolean("isError"));
        assertTrue("hidden", call("media_info", "{\"path\":\"~/.claude/a.mp4\"}").toString().contains("Hidden"));
        for (String wrong : new String[]{"{\"path\":\"/sdcard/a.wav\"}", "{\"path\":\"/sdcard/notes.txt\",\"text\":\"Hi\"}", "{\"path\":\"~/.bashrc.wav\",\"text\":\"Hi\"}"})
            assertTrue(wrong, call("narrate", wrong).optBoolean("isError"));
        File photo = picture("photo.png");
        String info = ClaudedroidMediaTools.describe(photo, ClaudedroidMedia.read(photo));
        assertTrue(info, info.startsWith("image, 40x20"));
    }

    @Test
    public void thePlayer() throws Exception {
        picture("a.png");
        File second = picture("b.png");
        file("c.txt", "x");
        ActivityController<ClaudedroidMediaActivity> screen = Robolectric.buildActivity(ClaudedroidMediaActivity.class,
            new Intent().putExtra("file", second.getAbsolutePath())).setup();
        for (int i = 0; i < 50; i++) { // the folder is read on another thread
            Thread.sleep(10);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        android.view.View previous = find(screen.get().getWindow().getDecorView(), screen.get().getString(com.termux.R.string.claudedroid_media_previous));
        android.view.View next = find(screen.get().getWindow().getDecorView(), screen.get().getString(com.termux.R.string.claudedroid_media_next));
        assertTrue(previous.isEnabled());
        assertFalse(next.isEnabled());
        previous.performClick();
        assertEquals("a.png", screen.get().getShown().getName());
        assertTrue(next.isEnabled());
        screen.pause().stop().destroy();
    }

    /** One that is gone, or that is not a video at all: it says so, and nothing breaks. */
    @Test
    public void thePlayerWithNothingToPlay() throws Exception {
        for (File file : new File[]{new File(mFolder.getRoot(), "gone.mp4"), file("broken.png", "x")}) {
            ActivityController<ClaudedroidMediaActivity> screen = Robolectric.buildActivity(ClaudedroidMediaActivity.class,
                new Intent().putExtra("file", file.getAbsolutePath())).setup();
            Thread.sleep(100);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            screen.pause().stop().destroy();
        }
    }

    private static android.view.View find(android.view.View view, String description) {
        if (description.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) return view;
        if (view instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) view).getChildCount(); i++) {
                android.view.View found = find(((android.view.ViewGroup) view).getChildAt(i), description);
                if (found != null) return found;
            }
        return null;
    }

    /** What is chosen goes with video.py's own names, in any language. */
    @Test
    public void theRequest() {
        ActivityController<ClaudedroidVideoActivity> screen = Robolectric.buildActivity(ClaudedroidVideoActivity.class).setup();
        String request = screen.get().request("My trip");
        assertTrue(request, request.contains("My trip") && request.contains("[claudedroid-video: size 9:16, 30 fps. Save it in "));
        screen.pause().stop().destroy();
        for (String[] pair : new String[][]{{"claudedroid_video_sizes", "SIZES"}, {"claudedroid_video_lengths", "LENGTHS"}, {"claudedroid_video_fps_choices", "FPS"}, {"claudedroid_video_styles", "STYLES"}, {"claudedroid_video_musics", "MUSIC"}}) {
            String[] values = org.robolectric.util.ReflectionHelpers.getStaticField(ClaudedroidVideoActivity.class, pair[1]);
            for (String language : ClaudedroidLocale.ALL) {
                ClaudedroidLocale.set(mContext, language);
                Context localized = ClaudedroidLocale.wrap(mContext);
                assertEquals(language + " " + pair[0], values.length,
                    localized.getResources().getStringArray(localized.getResources().getIdentifier(pair[0], "array", mContext.getPackageName())).length);
                assertEquals(localized.getResources().getStringArray(com.termux.R.array.claudedroid_video_ideas).length,
                    localized.getResources().getStringArray(com.termux.R.array.claudedroid_video_idea_texts).length);
            }
        }
    }
}
