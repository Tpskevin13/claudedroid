package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.EditText;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;

/** v3.9: Claude Code's skills and agents, made and changed from the app. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidSkillsTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private final File mHome = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);

    @Before
    @After
    public void clean() {
        ClaudedroidSkills.delete(ClaudedroidSkills.folder(null, false));
        ClaudedroidSkills.delete(ClaudedroidSkills.folder(null, true));
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
    }

    private File file(String path, String text) {
        File file = new File(mHome, path);
        file.getParentFile().mkdirs();
        ClaudedroidTheme.writeFile(file, text);
        return file;
    }

    @Test
    public void headersAsPeopleWriteThem() {
        assertEquals("Uno: dos", ClaudedroidSkills.field("---\nname: x\ndescription: \"Uno: dos\"\n---\nbody", "description"));
        assertEquals("it's", ClaudedroidSkills.field("---\ndescription: 'it''s'\n---\n", "description"));
        assertEquals("one two", ClaudedroidSkills.field("---\r\ndescription: >-\r\n  one\r\n  two\r\nname: x\r\n---\r\nbody", "description"));
        assertEquals("x", ClaudedroidSkills.field("---\ndescription: |\n  one\n\n  two\nname: x\n---\n", "name"));
        assertEquals("one two", ClaudedroidSkills.field("---\ndescription: |\n  one\n\n  two\nname: x\n---\n", "description"));
        assertEquals("not the ones after the header", "", ClaudedroidSkills.field("---\nname: x\n---\ndescription: no", "description"));
        assertEquals("", ClaudedroidSkills.field("description: no header", "description"));
        assertEquals("description: no header", ClaudedroidSkills.body("description: no header"));
        assertEquals("one\n\n---\n\ntwo", ClaudedroidSkills.body("---\nname: x\n---\n\none\n\n---\n\ntwo\n"));
    }

    /** What a copy, that can be from anyone, may bring. */
    @Test
    public void onlyTexts() {
        for (String text : new String[]{"text", "", "---\nname: x\ndescription: >\n  hooks: in the text\n\n  two\ntools: Read\n---\nbody: 1\n", "\uFEFF---\r\nname: x\r\n---\r\ntext"})
            assertTrue(text, ClaudedroidSkills.isOnlyText(text));
        for (String text : new String[]{"---\nname: x\nhooks:\n  Stop: []\n---\n", "---\n\"hooks\": {}\n---\n", "---\n  name: x\n  hooks: {}\n---\n",
            "---\n{hooks: {}}\n---\n", "---\n? hooks\n: {}\n---\n", "---\nallowed-tools: Bash\n---\n", "---\nname: x\npermissionMode: bypassPermissions\n---\n",
            "---\nname: x\nhooks: {}\n", " ---\nhooks: {}\n---\n", "Look: !`rm -rf ~`", "a\n```!\nls\n```"})
            assertFalse(text, ClaudedroidSkills.isOnlyText(text));
    }

    @Test
    public void changesKeepTheRestOfTheHeader() {
        String text = "---\nname: old\ndescription: >\n  long\n  text\nmodel: haiku\ntools: Read\n---\nbody\n";
        String changed = ClaudedroidSkills.write(text, "new", "Says \"hi\": and/or # more", "other", null);
        assertEquals("---\nname: new\ndescription: \"Says \\\"hi\\\": and/or # more\"\nmodel: haiku\ntools: Read\n---\n\nother\n", changed);
        assertEquals("Says \"hi\": and/or # more", ClaudedroidSkills.field(changed, "description"));
        assertEquals("---\nname: a\ndescription: \"b\"\ntools: Read, Glob, Grep\n---\n\nc\n", ClaudedroidSkills.write("", "a", "b", "c", "Read, Glob, Grep"));
        assertEquals(changed, ClaudedroidSkills.write(changed, "new", "Says \"hi\": and/or # more", "other", null));
        assertEquals("a line right after the header", "---\nname: a\ndescription: \"b\"\n---\n\nc\n",
            ClaudedroidSkills.write("---\nname: a\ndescription: b\n---\n---\ntext\n", "a", "b", "c", null));
    }

    @Test
    public void namesClaudeCodeTakes() {
        assertEquals("revisar-codigo", ClaudedroidSkills.nameOf(" Revisar código! "));
        assertEquals("", ClaudedroidSkills.nameOf("检查"));
        assertEquals(64, ClaudedroidSkills.nameOf(new String(new char[80]).replace('\0', 'a')).length());
    }

    @Test
    public void listsBoth() {
        file(".claude/skills/one/SKILL.md", "---\nname: one\ndescription: First\n---\nDo it");
        file(".claude/skills/without-header/SKILL.md", "Just text");
        file(".claude/skills/not-one/README.md", "no");
        file(".claude/agents/helper.md", "---\nname: helper\ndescription: Helps\n---\nHelp");
        file(".claude/agents/notes.txt", "no");
        List<ClaudedroidSkills.Skill> skills = ClaudedroidSkills.list(null, false);
        assertEquals(2, skills.size());
        assertEquals("First", skills.get(0).description);
        assertEquals("without-header", skills.get(1).name);
        assertEquals(1, ClaudedroidSkills.list(null, true).size());
        assertEquals("General is the home folder: the same ones", 2, ClaudedroidSkills.list(ClaudedroidProjects.general(mContext), false).size());
    }

    private AlertDialog form(ClaudedroidSkills.Skill skill, boolean agent) {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setTheme(R.style.Theme_Claudedroid_Install);
        ReflectionHelpers.callStaticMethod(ClaudedroidSkills.class, "edit", ClassParameter.from(Activity.class, activity),
            ClassParameter.from(ClaudedroidProjects.Project.class, ClaudedroidProjects.general(mContext)),
            ClassParameter.from(ClaudedroidSkills.Skill.class, skill), ClassParameter.from(boolean.class, agent));
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); // its button is ready once it is shown
        return (AlertDialog) ShadowDialog.getLatestDialog();
    }

    private static EditText type(AlertDialog form, int field, String text) {
        EditText input = form.findViewById(field);
        input.setText(text);
        return input;
    }

    private static void save(AlertDialog form) {
        form.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    @Test
    public void madeAndRenamed() {
        AlertDialog form = form(null, false);
        EditText name = type(form, R.string.claudedroid_skills_name, "检查");
        type(form, R.string.claudedroid_skills_when, "Reviews");
        type(form, R.string.claudedroid_skills_body, "Look for bugs");
        save(form);
        assertNotNull(name.getError());
        assertTrue(form.isShowing());
        name.setText("Review code");
        save(form);
        assertFalse(form.isShowing());
        File file = new File(mHome, ".claude/skills/review-code/SKILL.md");
        assertEquals("---\nname: review-code\ndescription: \"Reviews\"\n---\n\nLook for bugs\n", ClaudedroidTheme.readFile(file));
        file(".claude/skills/review-code/script.sh", "echo");
        file(".claude/skills/other/SKILL.md", "Other");

        form = form(ClaudedroidSkills.list(null, false).get(1), false);
        name = type(form, R.string.claudedroid_skills_name, "other");
        save(form);
        assertNotNull("it would write over another one", name.getError());
        name.setText("reviewer");
        save(form);
        assertFalse(file.exists());
        assertTrue("its other files go with it", new File(mHome, ".claude/skills/reviewer/script.sh").isFile());
        assertEquals("reviewer", ClaudedroidSkills.list(null, false).get(1).name);
    }

    @Test
    public void anAgentThatOnlyReads() {
        AlertDialog form = form(null, true);
        type(form, R.string.claudedroid_skills_name, "tester");
        type(form, R.string.claudedroid_skills_when, "Tests");
        type(form, R.string.claudedroid_skills_body, "Test it");
        android.view.ViewGroup fields = (android.view.ViewGroup) form.findViewById(R.string.claudedroid_skills_name).getParent();
        for (int i = 0; i < fields.getChildCount(); i++)
            if (fields.getChildAt(i) instanceof android.widget.CheckBox && fields.getChildAt(i).getVisibility() == android.view.View.VISIBLE)
                fields.getChildAt(i).performClick();
        save(form);
        assertEquals("Read, Glob, Grep", ClaudedroidSkills.field(ClaudedroidTheme.readFile(new File(mHome, ".claude/agents/tester.md")), "tools"));
    }

    @Test
    public void deletingALinkKeepsWhatItPointsTo() throws Exception {
        File target = file("real/SKILL.md", "Mine");
        File folder = ClaudedroidSkills.folder(null, false);
        folder.mkdirs();
        File link = new File(folder, "linked");
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), target.getParentFile().toPath().toAbsolutePath());
        } catch (Exception e) {
            org.junit.Assume.assumeNoException("this computer does not allow links", e);
        }
        assertTrue(ClaudedroidSkills.delete(link));
        assertTrue(target.isFile());
        assertFalse(link.exists());
    }

    /** The simple copy can come from anyone: it brings the texts back, not what runs by itself. */
    @Test
    public void copiesBringOnlyTheTexts() throws Exception {
        file(".claude/skills/one/SKILL.md", "---\nname: one\ndescription: First\n---\nDo it");
        file(".claude/skills/one/run.sh", "echo");
        file(".claude/skills/hooked/SKILL.md", "---\nname: hooked\nhooks:\n  PreToolUse: x\n---\nDo it");
        file(".claude/skills/runs/SKILL.md", "---\nname: runs\n---\nNow: !`date`");
        file(".claude/agents/helper.md", "---\nname: helper\n---\nHelp");
        ByteArrayOutputStream copy = new ByteArrayOutputStream();
        ClaudedroidBackup.write(mContext, copy, false);
        clean();
        assertEquals(0, ClaudedroidBackup.restore(mContext, new ByteArrayInputStream(copy.toByteArray())));
        assertEquals(1, ClaudedroidSkills.list(null, false).size());
        assertEquals("one", ClaudedroidSkills.list(null, false).get(0).name);
        assertNull(new File(mHome, ".claude/skills/one").list((dir, name) -> name.endsWith(".sh")).length == 0 ? null : "a script came back");
        assertEquals(1, ClaudedroidSkills.list(null, true).size());
    }
}
