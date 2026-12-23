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

    /** Where these words are in a text, or -1. @param find through {@link #fold} */
    static int indexOf(String text, String find) {
        return fold(text).indexOf(find);
    }
}
