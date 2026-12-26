package com.termux.app;

import android.graphics.Color;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: a table saved as text (.csv, .tsv), for the preview of files. Reads it as
 * spreadsheets write it: with commas, semicolons, tabs or bars, with quotes around the cells that
 * need them, and in UTF-8 or in the encoding of Windows.
 */
final class ClaudedroidCsv {

    /** A longer table would make the screen slow: the rest is left out, and the preview says so. */
    static final int MAX_BYTES = 1024 * 1024, MAX_ROWS = 2000, MAX_COLUMNS = 60;
    private static final char[] SEPARATORS = {',', ';', '\t', '|'};

    final List<List<String>> rows = new ArrayList<>();
    /** There is more in the file. */
    boolean cut;

    private ClaudedroidCsv() {}

    static boolean isTable(File file) {
        return file.getName().toLowerCase(Locale.ROOT).matches(".*\\.(csv|tsv)");
    }

    static ClaudedroidCsv read(File file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean cut = false;
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) > 0) {
                bytes.write(buffer, 0, count);
                if (bytes.size() < MAX_BYTES) continue;
                cut = in.read() >= 0;
                break;
            }
        }
        byte[] data = bytes.toByteArray();
        int length = data.length;
        if (cut) while (length > 0 && data[length - 1] != '\n') length--; // the last line is not whole
        if (length == 0) length = data.length;
        ClaudedroidCsv table = parse(decode(data, length));
        table.cut |= cut;
        return table;
    }

    /** UTF-8, or the encoding a spreadsheet uses on a Windows computer when it is not. */
    static String decode(byte[] data, int length) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data, 0, length)).toString();
        } catch (CharacterCodingException e) {
            return new String(data, 0, length, Charset.forName("windows-1252"));
        }
    }

    static ClaudedroidCsv parse(String text) {
        ClaudedroidCsv table = new ClaudedroidCsv();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        char separator = 0;
        // Excel can say which one it is in a first line of its own: "sep=;".
        if (text.length() > 5 && text.startsWith("sep=") && (text.charAt(5) == '\n' || text.charAt(5) == '\r')) {
            separator = text.charAt(4);
            text = text.substring(text.indexOf('\n') + 1);
        }
        if (separator == 0) separator = separatorOf(text);
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') cell.append(c);
                else if (i + 1 < text.length() && text.charAt(i + 1) == '"') cell.append(text.charAt(++i)); // "" is one
                else quoted = false;
            } else if (c == '"' && cell.length() == 0) {
                quoted = true;
            } else if (c == separator) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                if (!table.add(row, cell)) return table;
                row = new ArrayList<>();
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        table.add(row, cell);
        return table;
    }

    /** The end of a row; an empty line is not one. False when there is no room for more. */
    private boolean add(List<String> row, StringBuilder last) {
        if (row.isEmpty() && last.length() == 0) return true;
        if (rows.size() >= MAX_ROWS) {
            cut = true;
            return false;
        }
        row.add(last.toString());
        if (row.size() > MAX_COLUMNS) {
            cut = true;
            row = new ArrayList<>(row.subList(0, MAX_COLUMNS));
        }
        rows.add(row);
        return true;
    }

    /** The one that is most times in the first row with something, out of the quotes. */
    static char separatorOf(String text) {
        int[] counts = new int[SEPARATORS.length];
        int decimals = 0; // "1,5;2,5": where decimals have a comma, semicolons separate
        boolean quoted = false, empty = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == '\n' || c == '\r') {
                if (!empty) break;
                continue;
            }
            empty = false;
            if (c == ',' && i > 0 && i + 1 < text.length() && Character.isDigit(text.charAt(i - 1)) && Character.isDigit(text.charAt(i + 1))) decimals++;
            else for (int j = 0; j < SEPARATORS.length; j++) if (c == SEPARATORS[j]) counts[j]++;
        }
        if (counts[1] == 0) counts[0] += decimals;
        int best = 0;
        for (int j = 1; j < counts.length; j++) if (counts[j] > counts[best]) best = j;
        return SEPARATORS[best];
    }

    /** As a page, with the colors of the app. Nothing in it is code: the cells are only text. @param note under the table, or "" */
    String toHtml(int background, int text, int line, int header, String note) {
        int columns = 0;
        for (List<String> row : rows) columns = Math.max(columns, row.size());
        StringBuilder html = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>"
            + "body{margin:0;font:14px sans-serif;background:" + css(background) + ";color:" + css(text) + "}"
            + "table{border-collapse:separate;border-spacing:0}"
            + "td,th{padding:7px 10px;border-right:1px solid " + css(line) + ";border-bottom:1px solid " + css(line)
            + ";text-align:start;vertical-align:top;max-width:280px;overflow-wrap:break-word;white-space:pre-wrap}"
            + "th{position:sticky;top:0;background:" + css(header) + "}td.n{text-align:end}p{padding:10px}"
            + "</style></head><body><table>");
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            html.append(i == 0 ? "<thead><tr>" : "<tr>");
            for (int j = 0; j < columns; j++) {
                String cell = j < row.size() ? row.get(j) : "";
                if (i == 0) html.append("<th>").append(escape(cell)).append("</th>");
                else html.append(isNumber(cell) ? "<td class=\"n\">" : "<td>").append(escape(cell)).append("</td>");
            }
            html.append(i == 0 ? "</tr></thead><tbody>" : "</tr>");
        }
        html.append("</tbody></table>");
        if (!note.isEmpty()) html.append("<p>").append(escape(note)).append("</p>");
        return html.append("</body></html>").toString();
    }

    static boolean isNumber(String cell) {
        return cell.trim().matches("[-+]?[$€£]? ?[0-9][0-9.,\u00A0 ]*%?");
    }

    private static String css(int color) {
        return String.format(Locale.ROOT, "#%02X%02X%02X", Color.red(color), Color.green(color), Color.blue(color));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
