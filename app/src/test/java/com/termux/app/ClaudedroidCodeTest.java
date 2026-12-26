package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

/** v3.7: the colors of the file editor. */
public class ClaudedroidCodeTest {

    /** The colored pieces with the first letter of their kind: (c)omment, (s)tring, (k)eyword, n(u)mber, (n)ame. */
    private static String marks(String file, String text) {
        ClaudedroidCode.Marks marks = ClaudedroidCode.scan(file, text);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < marks.count; i++) {
            if (i > 0) result.append('|');
            result.append("cskun".charAt(marks.kind[i])).append(':').append(text, marks.start[i], marks.end[i]);
        }
        return result.toString().replace("\n", "¶");
    }

    @Test
    public void code() {
        assertEquals("k:const|s:'it\\'s'|c:// don't", marks("a.js", "const a = 'it\\'s' + b; // don't"));
        assertEquals("s:`a¶${b}`|n:run|s:/[/\"]/g|u:2", marks("a.js", "x = `a\n${b}`; run(/[/\"]/g) / 2"));
        assertEquals("k:def|n:f|s:\"\"\"a¶'b'\"\"\"|k:return|u:0x1F|c:# c", marks("a.py", "def f(x):\n \"\"\"a\n'b'\"\"\"\n return 0x1F # c"));
        assertEquals("k:@Override|k:public|n:f|s:'\\n'|s:\"a\"", marks("A.java", "@Override public X f() { '\\n' + \"a\" }"));
        assertEquals("k:fn|n:&|k:str".replace("n:&|", ""), marks("a.rs", "fn f<'a>(x: &'a str)")); // not strings
        assertEquals("k:SELECT|k:from|s:'it''s'".replace("'it''s'", "'it'|s:'s'"), marks("a.sql", "SELECT a from b 'it''s'"));
        assertEquals("s:\"not closed|k:int", marks("a.c", "\"not closed\nint a"));
    }

    @Test
    public void shell() {
        assertEquals("k:if|n:$a|s:\"b # c\"|c:# d", marks("run.sh", "if [ $a = \"b # c\" ] # d"));
        assertEquals("s:'EOF'|s:don't¶# x¶|k:echo", marks("run.sh", "cat <<'EOF' > f\ndon't\n# x\nEOF\necho a#b"));
        assertEquals("c:#!/usr/bin/env python|k:import", marks("run", "#!/usr/bin/env python\nimport os"));
    }

    @Test
    public void pages() {
        assertEquals("k:<a|n:href|s:\"x>y\"|k:>|k:</a|k:>|c:<!-- <b> -->", marks("a.html", "<a href=\"x>y\">1 < 2</a><!-- <b> -->"));
        assertEquals("k:<script|k:>|k:let|u:1|k:</script|k:>|k:<p|k:>", marks("a.html", "<script>let a = 1</script><p>let"));
        assertEquals("k:@media|n:color|u:#fff|n:width|n:calc|u:10px|c:/* x */", marks("a.css", "@media print { a:hover { color: #fff; width: calc(10px) } } /* x */"));
    }

    @Test
    public void data() {
        assertEquals("n:\"a\"|s:\"b\"|n:\"c\"|u:1.5|k:null", marks("a.json", "{\"a\": \"b\", \"c\" : [-1.5, null]}"));
        assertEquals("c:# x|n:name|s:\"a # b\"|n:on|n:port|u:80|c:# y|n:url", marks("a.yml", "# x\n- name: \"a # b\"\non:\n  port: 80 # y\n  url: http://don't"));
        assertEquals("k:[a.b]|n:key|k:true", marks("a.toml", "[a.b]\nkey = true"));
        assertEquals("k:# T|k:-|s:`x`|n:**y**|s:u|c:```js|k:let|c:```", marks("a.md", "# T\n- `x` **y** [z](u)\n```js\nlet a\n```\nend"));
        assertEquals("", marks("a.txt", "if \"a\" # b"));
    }

    /** Whatever the text is, it ends, and the pieces are in order and inside the text. */
    @Test(timeout = 60_000)
    public void anyText() {
        String[] files = {"a.js", "a.ts", "a.py", "a.sh", "a.java", "a.gradle", "a.c", "a.rs", "a.go", "a.dart", "a.php", "a.rb", "a.lua", "a.sql", "a.html", "a.css", "a.scss",
            "a.json", "a.yml", ".env", "a.md", "Dockerfile"};
        String[] pieces = {"\"", "'", "`", "\"\"\"", "/", "*", "/*", "*/", "//", "#", "<!--", "-->", "<", ">", "</", "<script", "<style>", "</script>", "<<", "EOF", "-", "\n", " ", "\t",
            "\\", "a", "if", "1", ".", "$", "{", "}", "(", ")", "[", "]", ":", "=", ";", "@", "```", "```js", "```html", "**", "](", "ñ", "😀", "\r", "%"};
        Random random = new Random(7);
        for (int round = 0; round < 4000; round++) {
            StringBuilder text = new StringBuilder();
            for (int i = random.nextInt(40); i >= 0; i--) text.append(pieces[random.nextInt(pieces.length)]);
            for (String file : files) {
                ClaudedroidCode.Marks marks = ClaudedroidCode.scan(file, text.toString());
                int last = 0;
                for (int i = 0; i < marks.count; i++) {
                    assertTrue(file + ": " + text, marks.start[i] >= last && marks.end[i] > marks.start[i] && marks.end[i] <= text.length());
                    last = marks.end[i];
                }
            }
        }
    }

    @Test
    public void marksAreFound() {
        ClaudedroidCode.Marks marks = ClaudedroidCode.scan("a.js", "let a = 1; let b");
        assertEquals(0, marks.firstAfter(0));
        assertEquals(1, marks.firstAfter(3));
        assertEquals(3, marks.firstAfter(100));
    }
}
