package uz.shukurov.izohlilugat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Detect only printed, paragraph-initial sense numbers. Never infer or renumber meanings. */
final class DefinitionText {
    private static final Pattern ORIGIN = Pattern.compile("^\\[[^\\]\\n]{1,220}\\](?= )");
    // Grammatical labels can precede the numeral, e.g. “snq. son 1.” or “(3-sh. birl. burni) 1.”.
    private static final String LABEL = "(?:(?:[a-z‘’]{1,9}\\.){1,2}|[1-3]-sh\\.|ot,?|son"
            + "|kam qo‘ll\\.|dona son|\\([^()\\n]{1,110}\\))";
    private static final Pattern SENSE = Pattern.compile(
            "(?m)^(?:" + LABEL + " ){0,5}([1-9][0-9]?)[.)](?= )");
    final String text;
    final int originEnd;
    final List<LookupText.Hit> numbers = new ArrayList<>();
    final boolean navigable;

    DefinitionText(String original) {
        Matcher origin = ORIGIN.matcher(original);
        originEnd = origin.find() ? origin.end() : 0;
        // Break after the etymology without changing offsets used for text selection and search.
        text = originEnd == 0 ? original
                : original.substring(0, originEnd) + '\n' + original.substring(originEnd + 1);
        Matcher senses = SENSE.matcher(text);
        boolean contiguous = true;
        while (senses.find()) {
            if (Integer.parseInt(senses.group(1)) != numbers.size() + 1) contiguous = false;
            numbers.add(new LookupText.Hit(senses.start(1), senses.end()));
        }
        navigable = contiguous && numbers.size() >= 3 && text.length() >= 640;
    }

    String preview(int index) {
        int start = numbers.get(index).start;
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        if (end - start <= 96) return text.substring(start, end);
        int stop = text.lastIndexOf(' ', start + 95);
        if (stop <= start + 4) {
            stop = start + 95;
            if (Character.isHighSurrogate(text.charAt(stop - 1))) stop--;
        }
        String prefix = text.substring(start, stop);
        return prefix.endsWith("…") ? prefix : prefix + "…";
    }
}
