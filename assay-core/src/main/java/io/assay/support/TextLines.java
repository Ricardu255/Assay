package io.assay.support;

import java.util.ArrayList;
import java.util.List;

/** Unicode-aware line splitting shared by diff and scope audits. */
public final class TextLines {

    private TextLines() {
    }

    /**
     * Splits on every line boundary the Unicode standard defines, not just LF and CRLF. The
     * terminators are not included in the returned lines, and a trailing terminator does not
     * produce an extra empty line.
     */
    public static List<String> split(String text) {
        List<String> lines = new ArrayList<>();
        int length = text.length();
        int start = 0;
        int index = 0;
        while (index < length) {
            int boundary = boundaryLength(text, index);
            if (boundary > 0) {
                lines.add(text.substring(start, index));
                index += boundary;
                start = index;
            } else {
                index++;
            }
        }
        if (start < length) {
            lines.add(text.substring(start, length));
        }
        return lines;
    }

    private static int boundaryLength(String text, int index) {
        char character = text.charAt(index);
        if (character == '\n'
                || character == '\r'
                || character == '\u000b'
                || character == '\u000c'
                || character == '\u001c'
                || character == '\u001d'
                || character == '\u001e'
                || character == '\u0085'
                || character == '\u2028'
                || character == '\u2029') {
            if (character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                return 2;
            }
            return 1;
        }
        return 0;
    }
}
