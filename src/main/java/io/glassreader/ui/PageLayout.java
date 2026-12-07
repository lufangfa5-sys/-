package io.glassreader.ui;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

final class PageLayout {
    record Line(int start, int end, String text, double advance) {}

    private final Text measure = new Text();
    private final BreakIterator words = BreakIterator.getLineInstance(Locale.SIMPLIFIED_CHINESE);
    private final BreakIterator graphemes = BreakIterator.getCharacterInstance(Locale.SIMPLIFIED_CHINESE);

    List<Line> layout(String text, int offset, double width, double height, Font font,
                       double lineSpacing, double paragraphSpacing) {
        measure.setFont(font);
        measure.setText("汉Ag");
        double lineHeight = Math.ceil(measure.getLayoutBounds().getHeight()) + lineSpacing;
        words.setText(text);
        graphemes.setText(text);
        var lines = new ArrayList<Line>();
        int start = 0;
        double y = 0;
        while (start < text.length() && (lines.isEmpty() || y + lineHeight <= height)) {
            int paragraphEnd = text.indexOf('\n', start);
            if (paragraphEnd == -1) paragraphEnd = text.length();
            int end = fitting(text, start, paragraphEnd, width);
            boolean paragraph = end == paragraphEnd && end < text.length();
            int after = paragraph ? end + 1 : end;
            if (paragraph) {
                while (after < text.length() && text.charAt(after) == '\n') after++;
            }
            double advance = lineHeight + (paragraph ? paragraphSpacing : 0);
            lines.add(new Line(offset + start, offset + after, text.substring(start, end).stripTrailing(), advance));
            y += advance;
            start = after;
        }
        return lines;
    }

    private int fitting(String text, int start, int limit, double width) {
        if (start == limit) return start;
        int first = graphemes.following(start);
        int low = Math.min(first, limit);
        int high = Math.min(limit, start + 1024);
        while (low < high) {
            int middle = (low + high + 1) / 2;
            measure.setText(text.substring(start, middle));
            if (measure.getLayoutBounds().getWidth() <= width) low = middle;
            else high = middle - 1;
        }
        if (low == limit) return low;
        if (!graphemes.isBoundary(low)) low = Math.max(first, graphemes.preceding(low));
        int natural = words.isBoundary(low) ? low : words.preceding(low);
        return natural > start ? natural : low;
    }
}
