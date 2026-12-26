package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** v3.7: Git, projects from GitHub and projects that start with files. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidProjectsTest {

    private static String changes(ClaudedroidGit.State state) {
        List<String> changes = new ArrayList<>();
        for (ClaudedroidGit.Change change : state.changes)
            changes.add(change.kind + (change.staged ? "+" : "") + change.path + (change.from == null ? "" : "<" + change.from));
        return String.join("|", changes);
    }

    @Test
    public void gitStateIsRead() {
        ClaudedroidGit.State state = ClaudedroidGit.parse("## main...origin/main [ahead 2, behind 1]\0"
            + " M b.txt\0D  d\0R  new name\0old name\0?? carpeta ñ/\0AM a\0UU both\0"
            + "\u001eabc123\u001fFix: a | b\u001fAda\u001f1700000000\u001d\ndef456\u001f\u001fAda\u001f1600000000\u001d"
            + "\u001erefs/heads/main\nrefs/heads/fix/one\nrefs/remotes/origin/HEAD\nrefs/remotes/origin/main\nrefs/remotes/origin/fix/two\n"
            + "\u001eorigin\n");
        assertEquals("main", state.branch);
        assertEquals("origin/main", state.upstream);
        assertEquals(2, state.ahead);
        assertEquals(1, state.behind);
        assertEquals("Mb.txt|D+d|R+new name<old name|?carpeta ñ/|Aa|Uboth", changes(state));
        assertTrue(state.hasConflicts());
        assertEquals(2, state.commits.size());
        assertEquals("Fix: a | b", state.commits.get(0).subject);
        assertEquals(1700000000000L, state.commits.get(0).time);
        assertEquals("[main, fix/one]", state.branches.toString());
        assertEquals("[origin/main, origin/fix/two]", state.remoteBranches.toString());
        assertEquals("[origin]", state.remotes.toString());
    }

    @Test
    public void gitBranchesAreRead() {
        assertEquals("main", ClaudedroidGit.parse("## No commits yet on main\0\u001e\u001e\u001e").branch);
        assertNull(ClaudedroidGit.parse("## HEAD (no branch)\0\u001e\u001e\u001e").branch);
        assertEquals("v1.2.x", ClaudedroidGit.parse("## v1.2.x...origin/v1.2.x\0\u001e\u001e\u001e").branch);
        ClaudedroidGit.State gone = ClaudedroidGit.parse("## fix...origin/fix [gone]\0\u001e\u001e\u001e");
        assertEquals("fix", gone.branch);
        assertNull(gone.upstream); // push creates it again
        ClaudedroidGit.State behind = ClaudedroidGit.parse("## a...o/a [behind 3]\0\u001e\u001e\u001e");
        assertEquals(0, behind.ahead);
        assertEquals(3, behind.behind);
        ClaudedroidGit.parse(""); // git could not run
    }

    @Test
    public void repositoryAddresses() {
        assertEquals("https://github.com/ada/engine", ClaudedroidClone.address(" ada/engine "));
        assertEquals("https://github.com/ada/engine", ClaudedroidClone.address("https://github.com/ada/engine/tree/main/src?x=1"));
        assertEquals("https://github.com/ada/engine.git", ClaudedroidClone.address("github.com/ada/engine.git"));
        assertEquals("https://gitlab.com/a/b/c.git", ClaudedroidClone.address("https://gitlab.com/a/b/c.git"));
        assertEquals("git@github.com:ada/engine.git", ClaudedroidClone.address("git@github.com:ada/engine.git"));
        assertEquals("ssh://git@host.com:22/a/b.git", ClaudedroidClone.address("ssh://git@host.com:22/a/b.git"));
        // Addresses git would run commands from, options, and folders of the phone.
        for (String bad : new String[]{"", "engine", "ext::sh -c id", "--upload-pack=id", "-a/b", "../b", "file:///data", "/data/a", "ssh://-oProxyCommand=id/x",
            "git@-oProxyCommand=id:x", "https://a.com/x y"})
            assertNull(bad, ClaudedroidClone.address(bad));
        assertEquals("engine", ClaudedroidClone.folderName("https://github.com/ada/Engine.git"));
        assertEquals("engine", ClaudedroidClone.folderName("git@github.com:engine.git"));
        assertEquals("c", ClaudedroidClone.folderName("https://gitlab.com/a/b/c/"));
    }

    @Test
    public void repositoryList() {
        List<ClaudedroidClone.Repository> list = ClaudedroidClone.parse("A new release of gh is available\n[\"ada/engine\",\"It \\\"computes\\\"\",true]\n[\"ada/notes\",\"\",false]\n");
        assertEquals(2, list.size());
        assertEquals("ada/engine", list.get(0).name);
        assertEquals("It \"computes\"", list.get(0).description);
        assertTrue(list.get(0).isPrivate);
        assertFalse(list.get(1).isPrivate);
    }

    @Test
    public void templatesWriteTheirFiles() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        for (ClaudedroidTemplates.Template template : ClaudedroidTemplates.ALL) {
            ClaudedroidProjects.Project project = ClaudedroidProjects.create(context, "Mi \"app\" <1>");
            assertTrue(template.id, ClaudedroidTemplates.write(context, template, project));
            List<String> files = new ArrayList<>();
            for (File file : project.getDirectory().listFiles()) {
                files.add(file.getName());
                assertFalse(file.getName(), ClaudedroidTheme.readFile(file).contains("{{"));
            }
            Collections.sort(files);
            switch (template.id) {
                case "web":
                    assertEquals("[CLAUDE.md, README.md, index.html, script.js, style.css]", files.toString());
                    assertTrue(ClaudedroidTheme.readFile(new File(project.getDirectory(), "index.html")).contains("<h1>Mi &quot;app&quot; &lt;1&gt;</h1>"));
                    break;
                case "python": assertEquals("[.gitignore, CLAUDE.md, README.md, main.py, test_main.py]", files.toString()); break;
                case "bot": assertEquals("[.env.example, .gitignore, CLAUDE.md, README.md, bot.py]", files.toString()); break;
                default: assertEquals("[.gitignore, CLAUDE.md, README.md, app.py, requirements.txt]", files.toString());
            }
            assertTrue(ClaudedroidTheme.readFile(new File(project.getDirectory(), "README.md")).startsWith("# Mi \"app\" <1>\n\n"));
            if (template.id.equals("api")) // the quotes of the command arrive as they are
                assertTrue(ClaudedroidTheme.readFile(new File(project.getDirectory(), "README.md")).contains("-d '{\"text\": \"Hello\"}'"));
        }
    }
}
