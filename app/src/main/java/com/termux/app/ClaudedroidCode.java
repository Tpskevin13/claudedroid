package com.termux.app;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Claudedroid: the colors of code in the file editor ({@link ClaudedroidEditorActivity}): finds the
 * comments, strings, keywords, numbers and names of a text. It does not understand the code, it only
 * recognizes its pieces, and stays quick with any text: what it does not know has no color.
 */
final class ClaudedroidCode {

    static final int COMMENT = 0, STRING = 1, KEYWORD = 2, NUMBER = 3, NAME = 4;

    /** The colored pieces of a text, in order and without overlaps. */
    static final class Marks {
        int count;
        int[] start = new int[256], end = new int[256], kind = new int[256];

        private void add(int from, int to, int what) {
            if (to <= from) return;
            if (count == start.length) {
                start = Arrays.copyOf(start, count * 2);
                end = Arrays.copyOf(end, count * 2);
                kind = Arrays.copyOf(kind, count * 2);
            }
            start[count] = from;
            end[count] = to;
            kind[count++] = what;
        }

        /** The first one that ends after this place. */
        int firstAfter(int position) {
            int low = 0, high = count;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (end[middle] > position) high = middle;
                else low = middle + 1;
            }
            return low;
        }
    }

    private enum Kind { CODE, MARKUP, CSS, JSON, KEYS, MARKDOWN }

    /** What is different from one language to another. */
    private static final class Language {
        final Kind kind;
        /** How a comment starts that lasts to the end of the line. */
        String[] lineComments = {};
        /** Has /* comments like this one. */
        boolean blockComments;
        /** What opens a string. */
        String quotes = "\"";
        /** Those that can go on in the next line. */
        String longQuotes = "";
        /** Three quotes in a row open a string of many lines. */
        boolean tripleQuotes;
        /** ' is for one character ('a'), and in Rust also for something else. */
        boolean characters;
        /** /like this/ */
        boolean expressions;
        boolean shell, ignoreCase;
        Set<String> keywords = new HashSet<>();

        Language(Kind kind) {
            this.kind = kind;
        }

        Language comments(boolean block, String... line) {
            blockComments = block;
            lineComments = line;
            return this;
        }

        Language quotes(String all, String many) {
            quotes = all;
            longQuotes = many;
            return this;
        }

        Language words(String... lists) {
            for (String list : lists) keywords.addAll(Arrays.asList(list.split(" ")));
            return this;
        }
    }

    private static Language code() {
        return new Language(Kind.CODE);
    }

    private static final String C_WORDS = "break case continue default do else false for goto if new null return static switch this throw true try catch finally while class enum interface public private protected";

    private static final Language SCRIPT = code().comments(true, "//").quotes("\"'`", "`")
        .words(C_WORDS, "async await const debugger delete export extends from function import in instanceof let of super typeof undefined var void with yield");
    private static final Language STYLE = new Language(Kind.CSS).quotes("\"'", "");
    private static final Language MARKUP = new Language(Kind.MARKUP);
    private static final Language KEYS = new Language(Kind.KEYS);

    static {
        SCRIPT.expressions = true;
    }

    /** The language of a file, or null: no colors. @param start the beginning of its text, for the scripts without extension */
    @Nullable
    private static Language of(String file, String start) {
        String name = file.toLowerCase(Locale.ROOT);
        String extension = name.substring(name.lastIndexOf('.') + 1);
        Language language = byName(extension);
        if (language != null) return language;
        if (name.equals("dockerfile") || name.equals("makefile") || name.startsWith(".bash") || name.equals(".profile") || name.equals(".zshrc")) return byName("sh");
        if (name.startsWith(".env") || name.startsWith(".git") || name.equals(".npmrc") || name.equals("requirements.txt")) return KEYS;
        if (start.startsWith("#!")) {
            String first = start.substring(0, start.indexOf('\n') < 0 ? start.length() : start.indexOf('\n'));
            return byName(first.contains("python") ? "py" : first.contains("node") ? "js" : first.contains("ruby") ? "rb" : "sh");
        }
        return null;
    }

    /** By extension, or by the name after the ``` of a Markdown block. */
    @Nullable
    private static Language byName(String name) {
        switch (name) {
            case "js": case "mjs": case "cjs": case "jsx": case "javascript":
                return SCRIPT;
            case "ts": case "tsx": case "typescript": {
                Language language = code().comments(true, "//").quotes("\"'`", "`").words(String.join(" ", SCRIPT.keywords),
                    "abstract any as boolean declare implements is keyof namespace never number readonly string type unknown");
                language.expressions = true;
                return language;
            }
            case "py": case "pyw": case "python": {
                Language language = code().comments(false, "#").quotes("\"'", "")
                    .words("and as assert async await break case class continue def del elif else except False finally for from global if import in is lambda match None nonlocal not or pass raise return self True try while with yield");
                language.tripleQuotes = true;
                return language;
            }
            case "sh": case "bash": case "zsh": case "shell": case "console": {
                Language language = code().comments(false, "#").quotes("\"'`", "\"'`")
                    .words("alias break case cd continue do done echo elif else esac eval exec exit export fi for function if in local printf read readonly return select set shift source then trap unset until while");
                language.shell = true;
                return language;
            }
            case "java": case "kt": case "kts": case "kotlin": case "gradle": case "groovy": case "scala": {
                Language language = code().comments(true, "//").quotes("\"'", "").words(C_WORDS,
                    "abstract as boolean by byte char companion const data def double extends final float fun implements import in init inline instanceof int internal is lateinit long native object open operator override package record sealed short super suspend synchronized throws transient typealias val var void volatile when yield");
                language.tripleQuotes = true;
                language.characters = !name.equals("gradle") && !name.equals("groovy");
                return language;
            }
            case "c": case "h": case "cpp": case "cc": case "hpp": case "cs": case "ino": case "aidl": {
                Language language = code().comments(true, "//").quotes("\"'", "").words(C_WORDS,
                    "abstract as async auto await base bool char const constexpr decimal delete double event explicit extern float foreach friend get in inline int internal is long namespace nullptr object operator out override params readonly ref register sealed set short signed sizeof string struct template typedef typename union unsigned using var virtual void volatile where yield NULL");
                language.characters = true;
                return language;
            }
            case "go": case "rs": case "rust": case "swift": case "dart": {
                Language language = code().comments(true, "//").quotes(name.equals("dart") ? "\"'" : "\"'`", "`").words(C_WORDS,
                    "as async await bool byte chan const crate defer dyn error extension fallthrough fn func go guard impl import in inout int int64 is late lazy let loop map match mod move mut nil package pub range self Self some str string String struct super trait type unsafe use usize i32 i64 u8 u32 u64 f32 f64 var void weak where with final extends implements mixin required double dynamic num");
                language.characters = name.equals("go") || name.startsWith("r");
                return language;
            }
            case "php": {
                return code().comments(true, "//", "#").quotes("\"'", "\"'").words(C_WORDS,
                    "abstract and array as echo elseif empty extends final fn foreach function global implements include include_once instanceof isset list match namespace or print readonly require require_once trait unset use var yield");
            }
            case "rb": case "ruby":
                return code().comments(false, "#").quotes("\"'", "").words(
                    "alias and attr_accessor begin break case class def do else elsif end ensure false for if in module next nil not or puts redo require rescue retry return self super then true undef unless until when while yield");
            case "lua":
                return code().comments(false, "--").quotes("\"'", "").words(
                    "and break do else elseif end false for function goto if in local nil not or repeat return then true until while");
            case "sql": {
                Language language = code().comments(true, "--").quotes("\"'`", "'").words(
                    "add all alter and as asc begin between by cascade case check column commit constraint create cross database default delete desc distinct drop else end exists false foreign from full group having if in index inner insert integer into is join key left like limit not null offset on or order outer primary references returning right rollback select set table text then transaction trigger true union unique update using values varchar view when where with");
                language.ignoreCase = true;
                return language;
            }
            case "html": case "htm": case "xml": case "svg": case "vue": case "svelte": case "xhtml":
                return MARKUP;
            case "css": return STYLE;
            case "scss": case "less": return new Language(Kind.CSS).comments(true, "//").quotes("\"'", "");
            case "json": case "jsonc": case "json5": case "webmanifest": return new Language(Kind.JSON);
            case "yml": case "yaml": case "toml": case "ini": case "cfg": case "conf": case "properties": case "env": case "pro":
                return KEYS;
            case "md": case "markdown": return new Language(Kind.MARKDOWN);
            default: return null;
        }
    }

    static boolean isKnown(String file, String text) {
        return of(file, text) != null;
    }

    static Marks scan(String file, String text) {
        Marks marks = new Marks();
        Language language = of(file, text);
        if (language != null) new ClaudedroidCode(text, marks).scan(0, text.length(), language);
        return marks;
    }

    /** The colors of the pieces (COMMENT, STRING, KEYWORD, NUMBER, NAME), light theme or dark. */
    static int[] colors(boolean light) {
        return light
            ? new int[]{0xFF6E7781, 0xFF0A3069, 0xFFCF222E, 0xFF0550AE, 0xFF8250DF}
            : new int[]{0xFF8B949E, 0xFFA5D6FF, 0xFFFF7B72, 0xFF79C0FF, 0xFFD2A8FF};
    }

    /** A code block of a chat message, colored: its text with color spans. @param info the name after the ``` (may be null). */
    static CharSequence highlight(@Nullable String info, String code, int[] colors) {
        SpannableStringBuilder out = new SpannableStringBuilder(code);
        String name = info == null ? "" : info.trim().split("\\s+", 2)[0];
        Marks marks = scan(name, code);
        for (int i = 0; i < marks.count; i++) {
            int end = Math.min(marks.end[i], code.length());
            if (marks.start[i] < end) out.setSpan(new ForegroundColorSpan(colors[marks.kind[i]]), marks.start[i], end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private final String mText;
    private final Marks mMarks;

    private ClaudedroidCode(String text, Marks marks) {
        mText = text;
        mMarks = marks;
    }

    private void scan(int from, int to, Language language) {
        switch (language.kind) {
            case MARKUP: markup(from, to); break;
            case CSS: style(from, to, language); break;
            case JSON: json(from, to); break;
            case KEYS: keys(from, to); break;
            case MARKDOWN: markdown(from, to); break;
            default: code(from, to, language);
        }
    }

    // ---------------------------------------------------------------- languages

    private void code(int from, int to, Language language) {
        int heredoc = -1; // shell: where the name after a << is
        for (int i = from; i < to; ) {
            char c = mText.charAt(i);
            if (c == '\n' && heredoc >= 0) {
                i = heredoc(i + 1, to, heredoc);
                heredoc = -1;
                continue;
            }
            int comment = comment(i, to, language);
            if (comment > i) {
                mMarks.add(i, comment, COMMENT);
                i = comment;
            } else if (language.quotes.indexOf(c) >= 0) {
                int end = string(i, to, language);
                if (end > i) mMarks.add(i, end, STRING);
                i = Math.max(end, i + 1);
            } else if (c == '/' && language.expressions && startsExpression(i, from)) {
                int end = expression(i, to);
                if (end > i) mMarks.add(i, end, STRING);
                i = Math.max(end, i + 1);
            } else if (isDigit(c)) {
                i = number(i, to);
            } else if (isWord(c) || c == '@' || c == '#') {
                int end = i + 1;
                while (end < to && isWord(mText.charAt(end))) end++;
                String word = mText.substring(i, end);
                if (language.keywords.contains(language.ignoreCase ? word.toLowerCase(Locale.ROOT) : word)) mMarks.add(i, end, KEYWORD);
                else if (end > i + 1 && (c == '@' || c == '#' && !language.shell)) mMarks.add(i, end, KEYWORD); // @Override, #include
                else if (language.shell && c == '$' || isCall(end, to)) mMarks.add(i, end, NAME);
                i = end;
            } else {
                if (c == '<' && language.shell && mText.startsWith("<<", i) && !mText.startsWith("<<<", i)) {
                    heredoc = i + 2;
                    i++;
                }
                i++;
            }
        }
    }

    private void markup(int from, int to) {
        for (int i = from; i < to; ) {
            if (mText.charAt(i) != '<' || i + 1 >= to) {
                i++;
                continue;
            }
            if (mText.startsWith("<!--", i)) {
                int end = after("-->", i + 4, to);
                mMarks.add(i, end, COMMENT);
                i = end;
                continue;
            }
            char next = mText.charAt(i + 1);
            if (!Character.isLetter(next) && next != '/' && next != '!' && next != '?') {
                i++;
                continue;
            }
            int end = i + 2;
            while (end < to && (isWord(mText.charAt(end)) || "-:.".indexOf(mText.charAt(end)) >= 0)) end++;
            mMarks.add(i, end, KEYWORD);
            String tag = mText.substring(i + 1, end).toLowerCase(Locale.ROOT);
            i = end;
            while (i < to && mText.charAt(i) != '>') { // its attributes
                char c = mText.charAt(i);
                if (c == '"' || c == '\'') {
                    int close = mText.indexOf(c, i + 1);
                    end = close < 0 || close >= to ? to : close + 1;
                    mMarks.add(i, end, STRING);
                    i = end;
                } else if (isWord(c) || c == '@' || c == ':') {
                    end = i + 1;
                    while (end < to && (isWord(mText.charAt(end)) || "-:.@".indexOf(mText.charAt(end)) >= 0)) end++;
                    mMarks.add(i, end, NAME);
                    i = end;
                } else if (c == '<') {
                    break; // it was not closed: another one starts here
                } else {
                    i++;
                }
            }
            if (i >= to || mText.charAt(i) != '>') continue;
            mMarks.add(i, ++i, KEYWORD);
            if (tag.equals("script") || tag.equals("style")) {
                end = i;
                while (end < to && !mText.regionMatches(true, end, "</" + tag, 0, tag.length() + 2)) end++;
                scan(i, end, tag.equals("script") ? SCRIPT : STYLE);
                i = end;
            }
        }
    }

    private void style(int from, int to, Language language) {
        for (int i = from; i < to; ) {
            char c = mText.charAt(i);
            int comment = mText.startsWith("/*", i) ? after("*/", i + 2, to) : comment(i, to, language);
            if (comment > i) {
                mMarks.add(i, comment, COMMENT);
                i = comment;
            } else if (c == '"' || c == '\'') {
                int end = string(i, to, language);
                mMarks.add(i, end, STRING);
                i = end;
            } else if (isDigit(c)) {
                i = number(i, to);
            } else if (isWord(c) || c == '-' || c == '@' || c == '#') {
                int end = i + 1;
                while (end < to && (isWord(mText.charAt(end)) || mText.charAt(end) == '-')) end++;
                if (c == '@') mMarks.add(i, end, KEYWORD);
                else if (c == '#') {
                    if (mText.substring(i + 1, end).matches("[0-9a-fA-F]{3,8}")) mMarks.add(i, end, NUMBER);
                } else if (isProperty(end, to) || isCall(end, to)) mMarks.add(i, end, NAME);
                i = end;
            } else {
                i++;
            }
        }
    }

    /** "color: red;", and not "a:hover {". */
    private boolean isProperty(int position, int to) {
        position = skipSpaces(position, to);
        if (position >= to || mText.charAt(position) != ':') return false;
        for (int i = position; i < to; i++) {
            char c = mText.charAt(i);
            if (c == ';' || c == '}' || c == '\n') return true;
            if (c == '{') return false;
        }
        return true;
    }

    private void json(int from, int to) {
        Language language = code().comments(true, "//").quotes("\"'", "");
        for (int i = from; i < to; ) {
            char c = mText.charAt(i);
            int comment = comment(i, to, language);
            if (comment > i) {
                mMarks.add(i, comment, COMMENT);
                i = comment;
            } else if (c == '"') {
                int end = string(i, to, language), next = skipSpaces(end, to);
                mMarks.add(i, end, next < to && mText.charAt(next) == ':' ? NAME : STRING);
                i = end;
            } else if (isDigit(c)) {
                i = number(i, to);
            } else if (isWord(c)) {
                i = constant(i, to);
            } else {
                i++;
            }
        }
    }

    /** "key: value" and "key = value", one on each line: YAML, TOML, .env... */
    private void keys(int from, int to) {
        Language language = code().quotes("\"'", "");
        for (int line = from; line < to; ) {
            int end = lineEnd(line, to), i = line;
            while (i < end && (mText.charAt(i) == ' ' || mText.charAt(i) == '\t' || mText.startsWith("- ", i))) i++;
            if (i < end && mText.charAt(i) == '[') {
                int close = mText.indexOf(']', i);
                if (close > 0 && close < end && skipSpaces(close + 1, end) >= end) { // [section]
                    mMarks.add(i, close + 1, KEYWORD);
                    i = close + 1;
                }
            }
            int key = i;
            while (key < end && "=:#\"'[{ \t".indexOf(mText.charAt(key)) < 0) key++;
            int sign = skipSpaces(key, end);
            if (key > i && sign < end && (mText.charAt(sign) == '=' || mText.charAt(sign) == ':' && (sign + 1 >= end || mText.charAt(sign + 1) <= ' '))) {
                mMarks.add(i, key, NAME);
                i = sign + 1;
            }
            while (i < end) {
                char c = mText.charAt(i);
                boolean first = i == line || mText.charAt(i - 1) <= ' ';
                if ((c == '#' || c == ';' && i == line) && first) {
                    mMarks.add(i, end, COMMENT);
                    i = end;
                } else if ((c == '"' || c == '\'') && !isWordBefore(i, line)) { // not the one in "don't"
                    int close = string(i, end, language);
                    mMarks.add(i, close, STRING);
                    i = close;
                } else if (isDigit(c) && !isWordBefore(i, line)) {
                    i = number(i, end);
                } else if (isWord(c)) {
                    i = constant(i, end);
                } else {
                    i++;
                }
            }
            line = end + 1;
        }
    }

    private void markdown(int from, int to) {
        for (int line = from; line < to; ) {
            int end = lineEnd(line, to), i = skipSpaces(line, end);
            if (mText.startsWith("```", i)) {
                Language language = byName(mText.substring(i + 3, end).trim().toLowerCase(Locale.ROOT));
                int close = Math.min(end + 1, to);
                while (close < to && !mText.startsWith("```", skipSpaces(close, to))) close = Math.min(lineEnd(close, to) + 1, to);
                mMarks.add(i, end, COMMENT);
                if (language != null) scan(Math.min(end + 1, to), close, language);
                else mMarks.add(Math.min(end + 1, to), close, STRING);
                int last = lineEnd(close, to);
                mMarks.add(close, last, COMMENT);
                line = last + 1;
                continue;
            }
            char c = i < end ? mText.charAt(i) : ' ';
            if (c == '#') {
                mMarks.add(i, end, KEYWORD);
            } else if (c == '>') {
                mMarks.add(i, end, COMMENT);
            } else {
                if ((c == '-' || c == '*' || c == '+') && i + 1 < end && mText.charAt(i + 1) == ' ') mMarks.add(i, ++i, KEYWORD);
                while (i < end) {
                    String mark = mText.startsWith("**", i) ? "**" : mText.charAt(i) == '`' ? "`" : mText.startsWith("](", i) ? "](" : null;
                    int close = mark == null ? -1 : mText.indexOf(mark.equals("](") ? ")" : mark, i + mark.length());
                    if (close < 0 || close >= end) {
                        i++;
                        continue;
                    }
                    if (mark.equals("](")) mMarks.add(i + 2, close, STRING);
                    else mMarks.add(i, close + mark.length(), mark.equals("`") ? STRING : NAME);
                    i = close + (mark.equals("](") ? 1 : mark.length());
                }
            }
            line = end + 1;
        }
    }

    // ---------------------------------------------------------------- pieces

    /** Where the comment that starts here ends, or -1. */
    private int comment(int i, int to, Language language) {
        if (language.blockComments && mText.startsWith("/*", i)) return after("*/", i + 2, to);
        for (String start : language.lineComments) {
            // "#" in the middle of a word is not a comment in a shell: ${#list}, color#1.
            if (mText.startsWith(start, i) && !(language.shell && i > 0 && " \t\n;(".indexOf(mText.charAt(i - 1)) < 0)) return lineEnd(i, to);
        }
        return -1;
    }

    /** Where the string that starts here ends, or -1 when it is only a quote. */
    private int string(int i, int to, Language language) {
        char quote = mText.charAt(i);
        if (language.tripleQuotes && i + 2 < to && mText.charAt(i + 1) == quote && mText.charAt(i + 2) == quote)
            return after(mText.substring(i, i + 3), i + 3, to);
        if (quote == '\'' && language.characters) {
            int close = i + 1;
            if (close < to && mText.charAt(close) == '\\') close = mText.indexOf('\'', close + 2);
            else if (close < to) close += Character.charCount(mText.codePointAt(close));
            return close > i + 1 && close < to && close < i + 12 && mText.charAt(close) == '\'' ? close + 1 : -1;
        }
        boolean many = language.longQuotes.indexOf(quote) >= 0, escapes = !(language.shell && quote == '\'');
        for (int j = i + 1; j < to; j++) {
            char c = mText.charAt(j);
            if (c == '\\' && escapes) j++;
            else if (c == quote) return j + 1;
            else if (c == '\n' && !many) return j; // it was not closed
        }
        return to;
    }

    /** A / starts an expression, and does not divide, after an operator or an opening bracket. */
    private boolean startsExpression(int i, int from) {
        int before = i - 1;
        while (before >= from && (mText.charAt(before) == ' ' || mText.charAt(before) == '\t')) before--;
        return before < from || "(,=:[!&|?{};\n>".indexOf(mText.charAt(before)) >= 0 || before >= from + 5 && mText.startsWith("return", before - 5);
    }

    private int expression(int i, int to) {
        boolean list = false; // in [...] a / is one more character
        for (int j = i + 1; j < to; j++) {
            char c = mText.charAt(j);
            if (c == '\\') j++;
            else if (c == '\n') return -1;
            else if (c == '[') list = true;
            else if (c == ']') list = false;
            else if (c == '/' && !list) {
                j++;
                while (j < to && Character.isLetter(mText.charAt(j))) j++; // its flags
                return j;
            }
        }
        return -1;
    }

    /** Shell: the lines from here to the one with the name after the "<<" are text. */
    private int heredoc(int from, int to, int name) {
        boolean tabs = mText.startsWith("-", name);
        int start = skipSpaces(tabs ? name + 1 : name, to);
        while (start < to && "\"'\\".indexOf(mText.charAt(start)) >= 0) start++;
        int end = start;
        while (end < to && isWord(mText.charAt(end))) end++;
        if (end == start) return from;
        String word = mText.substring(start, end);
        for (int line = from; line < to; line = lineEnd(line, to) + 1) {
            String text = mText.substring(line, lineEnd(line, to));
            if (!(tabs ? text.trim() : text).equals(word)) continue;
            mMarks.add(from, line, STRING);
            return line;
        }
        return from; // it was not one
    }

    private int number(int i, int to) {
        int end = i + 1;
        while (end < to && (isWord(mText.charAt(end)) || mText.charAt(end) == '%'
            || mText.charAt(end) == '.' && end + 1 < to && isDigit(mText.charAt(end + 1)))) end++;
        mMarks.add(i, end, NUMBER);
        return end;
    }

    /** true, false, null... or a word like any other. */
    private int constant(int i, int to) {
        int end = i;
        while (end < to && (isWord(mText.charAt(end)) || mText.charAt(end) == '-')) end++;
        switch (mText.substring(i, end).toLowerCase(Locale.ROOT)) {
            case "true": case "false": case "null": case "yes": case "no": case "on": case "off": mMarks.add(i, end, KEYWORD);
        }
        return end;
    }

    private boolean isCall(int position, int to) {
        return position < to && mText.charAt(position) == '(';
    }

    private boolean isWordBefore(int i, int from) {
        return i > from && isWord(mText.charAt(i - 1));
    }

    private int skipSpaces(int i, int to) {
        while (i < to && (mText.charAt(i) == ' ' || mText.charAt(i) == '\t')) i++;
        return i;
    }

    private int lineEnd(int i, int to) {
        int end = mText.indexOf('\n', i);
        return end < 0 || end > to ? to : end;
    }

    private int after(String what, int i, int to) {
        int found = mText.indexOf(what, i);
        return found < 0 || found + what.length() > to ? to : found + what.length();
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }
}
