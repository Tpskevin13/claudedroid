package com.termux.app;

import java.text.Normalizer;

/** Claudedroid: texts compared as people search them, without minding capitals or accents. */
final class ClaudedroidText {

    private ClaudedroidText() {}

    /**
     * Lowercase and without accents ("Qué" → "que"), letter by letter: a position in the result is
     * the same position in the original.
     */
    static String fold(String text) {
        char[] letters = text.toCharArray();
        for (int i = 0; i < letters.length; i++) letters[i] = fold(letters[i]);
        return new String(letters);
    }

    private static char fold(char letter) {
        if (letter < 128) return letter >= 'A' && letter <= 'Z' ? (char) (letter + 32) : letter;
        char lower = Character.toLowerCase(letter);
        // Latin letters with accents; the rest of the alphabets stay as they are.
        if (lower >= 0xC0 && lower < 0x250 || lower >= 0x1E00 && lower < 0x1F00) {
            char base = Normalizer.normalize(String.valueOf(lower), Normalizer.Form.NFD).charAt(0);
            if (base < 128) return Character.toLowerCase(base);
        }
        return lower;
    }

    /** Without Markdown's marks (bold, code, titles...): what is read, and searched. */
    static String plain(String markdown) {
        return markdown.replaceAll("\\*+|`+|~~|__|(?m)^ {0,3}(#{1,6}|>) +", "");
    }

    /** In one line: line breaks and runs of spaces become one space. */
    static String oneLine(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    /** A message as it is searched, and shown in the results: what is read of it, in one line. */
    static String searchable(String text) {
        return oneLine(plain(text));
    }

    /** The end of what a terminal shows, as code for a message: the error is there. Null when there is nothing. */
    @androidx.annotation.Nullable
    static String terminalEnd(@androidx.annotation.Nullable String text) {
        if (text == null || text.trim().isEmpty()) return null;
        text = text.replaceAll("[ \t]+(?=\n|$)", "").replaceAll("\n{3,}", "\n\n").replaceAll("^\n+|\n+$", "");
        int start = Math.max(0, text.length() - 4000), lines = 0;
        for (int i = text.length() - 1; i >= start; i--)
            if (text.charAt(i) == '\n' && ++lines == 80) start = i + 1;
        // Whole lines, unless one alone is longer than that.
        int line = start > 0 && text.charAt(start - 1) != '\n' ? text.indexOf('\n', start) : -1;
        text = text.substring(line >= 0 ? line + 1 : start);
        String fence = text.contains("```") ? "~~~~" : "```";
        return fence + "\n" + text + "\n" + fence;
    }

    /** Through {@link #fold}, and every kind of space or line break is a space: positions stay the same too. */
    static String spaced(String text) {
        char[] letters = fold(text).toCharArray();
        for (int i = 0; i < letters.length; i++) if (Character.isWhitespace(letters[i]) || letters[i] == 0xA0) letters[i] = ' ';
        return new String(letters);
    }

    /** How many times these words are in a text (both through {@link #spaced}). */
    static int count(String text, String find) {
        int count = 0;
        for (int at = text.indexOf(find); at >= 0 && !find.isEmpty(); at = text.indexOf(find, at + find.length())) count++;
        return count;
    }

    /** Where they are for this time (0: the first one), or for the last time when there are not so many; -1: nowhere. */
    static int indexOf(String text, String find, int number) {
        int found = -1;
        for (int at = text.indexOf(find); at >= 0 && number >= 0 && !find.isEmpty(); at = text.indexOf(find, at + find.length())) {
            found = at;
            number--;
        }
        return found;
    }

    /** Where these words are in a text, or -1. @param find through {@link #fold} */
    static int indexOf(String text, String find) {
        return fold(text).indexOf(find);
    }
}
