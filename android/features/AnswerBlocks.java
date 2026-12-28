package app.vivy.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One visible answer. Only immutable, newline-terminated blocks can be reused. */
final class AnswerBlocks {
    private final List<String> complete = new ArrayList<>();
    private String previous = "";
    private int prefix;

    List<String> split(String text) {
        if (!text.startsWith(previous)) {
            complete.clear();
            prefix = 0;
        }
        previous = text;
        int length = text.length();
        if (length <= 1100) return Collections.singletonList(text);
        int start = prefix, provisional = -1;
        boolean fenced = false;
        for (int line = start; line < length;) {
            int end = text.indexOf('\n', line);
            if (end < 0) break;
            if (text.startsWith("```", line)) fenced = !fenced;
            int next = end + 1;
            if (!fenced && next - start >= 750) {
                if (hasPipe(text, line, end)) {
                    // A still growing line could become the next table row.
                    int following = text.indexOf('\n', next);
                    if (following < 0) {
                        if (!hasPipe(text, next, length)) provisional = next;
                        break;
                    }
                    if (hasPipe(text, next, following)) { line = next; continue; }
                }
                complete.add(text.substring(start, next));
                prefix = start = next;
            }
            line = next;
        }
        List<String> parts = new ArrayList<>(complete);
        if (provisional > start) {
            parts.add(text.substring(start, provisional));
            start = provisional;
        }
        if (start < length) parts.add(text.substring(start));
        return parts;
    }

    private static boolean hasPipe(String text, int start, int end) {
        for (int i = start; i < end; i++) if (text.charAt(i) == '|') return true;
        return false;
    }
}
