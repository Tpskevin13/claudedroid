package com.termux.app;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: a code block (``` or ~~~) of a message, for its Copy and Run buttons. One that is not
 * closed yet (Claude is still writing it) does not count.
 */
final class ClaudedroidCodeBlock {

    private static final Pattern FENCE = Pattern.compile("^(\\s*)(`{3,}|~{3,})\\s*([^`]*)$");

    /** What is written after the ```: "bash", "python"... in lower case, or "". */
    final String language;
    final String code;

    private ClaudedroidCodeBlock(String language, String code) {
        this.language = language;
        this.code = code;
    }

    static List<ClaudedroidCodeBlock> in(CharSequence markdown) {
        List<ClaudedroidCodeBlock> blocks = new ArrayList<>();
        StringBuilder code = null;
        String fence = "", language = "";
        int indent = 0;
        for (String line : markdown.toString().split("\r?\n", -1)) {
            Matcher matcher = FENCE.matcher(line);
            boolean isFence = matcher.matches();
            if (code == null) {
                if (!isFence) continue;
                indent = matcher.group(1).length();
                fence = matcher.group(2);
                language = matcher.group(3).trim().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
                code = new StringBuilder();
            } else if (isFence && matcher.group(3).trim().isEmpty() && matcher.group(2).startsWith(fence)) {
                String text = code.toString().replaceAll("\\s+$", "");
                if (!text.trim().isEmpty()) blocks.add(new ClaudedroidCodeBlock(language, text));
                code = null;
            } else {
                // In a list the whole block is moved to the right: that is not part of the code.
                int from = 0;
                while (from < indent && from < line.length() && Character.isWhitespace(line.charAt(from))) from++;
                code.append(line, from, line.length()).append('\n');
            }
        }
        return blocks;
    }

    /** What the Run button runs, or null when it is not for the terminal (python, json...). */
    @Nullable
    String command() {
        switch (language) {
            case "": case "sh": case "bash": case "shell": case "zsh": case "console": case "terminal": break;
            default: return null;
        }
        // "$ ls" and what it answered, as seen in a terminal: only what was typed.
        StringBuilder typed = new StringBuilder();
        boolean goesOn = false;
        for (String line : code.split("\n")) {
            boolean prompt = line.startsWith("$ ");
            if (!prompt && !goesOn) continue;
            if (typed.length() > 0) typed.append('\n');
            typed.append(prompt ? line.substring(2) : line);
            goesOn = line.endsWith("\\");
        }
        return typed.length() > 0 ? typed.toString() : code.trim();
    }

    private static final Pattern FULL_SCREEN = Pattern.compile("(vim?|nvim|nano|micro|emacs|less|more|man|top|htop|tmux|screen|ssh|su|passwd|claude|fzf|dialog|read)( .*)?"
        + "|(python3?|node|bash|sh|zsh|sqlite3|irb)|gh auth .*|ssh-keygen.*");
    private static final Pattern ASKS = Pattern.compile("(pkg|apt|apt-get)( .*)? (install|reinstall|upgrade|full-upgrade|dist-upgrade|remove|uninstall|purge|autoremove)( .*)?|(pkg|apt) up(grade)?");

    /** It asks something or takes the whole screen: without a terminal it would end at once. */
    static boolean needsTerminal(String command) {
        for (String part : command.split("\\|\\||&&|[\n;|]")) {
            String one = part.trim();
            if (FULL_SCREEN.matcher(one).matches()) return true;
            if (ASKS.matcher(one).matches() && !(one + " ").matches(".* (-[a-z]*y[a-z]*|--yes|--assume-yes) .*")) return true;
        }
        return false;
    }

    /** Its first line, to tell one button from another. */
    String title() {
        String text = command() != null ? command() : code.trim();
        String first = text.split("\n", 2)[0].trim();
        boolean more = first.length() < text.length();
        return first.length() > 42 ? first.substring(0, 42) + "…" : more ? first + " …" : first;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ClaudedroidCodeBlock && ((ClaudedroidCodeBlock) other).language.equals(language)
            && ((ClaudedroidCodeBlock) other).code.equals(code);
    }

    @Override
    public int hashCode() {
        return 31 * language.hashCode() + code.hashCode();
    }
}
