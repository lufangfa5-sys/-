package io.glassreader.ui;

import io.glassreader.store.ChapterText;
import io.glassreader.store.Models.Chapter;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import javafx.geometry.Orientation;
import javafx.geometry.VPos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ScrollBar;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.geometry.Insets;

final class ReaderView extends Region {
    private static final int WINDOW = 32768;
    private static final double SIDE = 40;
    private static final double TOP = 29;
    // Windows routes zero-alpha pixels of a layered window to the app underneath.
    private static final Background SCROLL_SURFACE = new Background(
            new BackgroundFill(Color.rgb(0, 0, 0, 1.0 / 255), CornerRadii.EMPTY, Insets.EMPTY));
    private final Canvas canvas = new Canvas();
    private final ScrollBar scrollbar = new ScrollBar();
    private final ReaderSettings settings;
    private final PageLayout layout = new PageLayout();
    private final ArrayDeque<Integer> history = new ArrayDeque<>();
    private final Runnable moved;
    private final Consumer<IOException> failed;
    private final IntConsumer crossChapter;
    private List<PageLayout.Line> lines = List.of();
    private Chapter chapter;
    private int offset;
    private String cached = "";
    private int cachedStart;
    private boolean syncing;
    private boolean transparentMode;
    private double wheelDelta;

    ReaderView(ReaderSettings settings, Runnable moved, IntConsumer crossChapter, Consumer<IOException> failed) {
        this.settings = settings;
        this.moved = moved;
        this.failed = failed;
        this.crossChapter = crossChapter;
        scrollbar.setOrientation(Orientation.VERTICAL);
        scrollbar.setAccessibleText("章节位置");
        getChildren().addAll(canvas, scrollbar);
        scrollbar.valueProperty().addListener((obs, before, after) -> {
            if (!syncing && chapter != null) {
                history.clear();
                seek(after.intValue());
            }
        });
        addEventFilter(ScrollEvent.SCROLL, event -> {
            if (chapter == null || !supportsScrolling() || event.getTarget() == scrollbar
                    || event.getDeltaY() == 0) return;
            wheelDelta += event.getDeltaY();
            int count = (int) (wheelDelta / 32);
            if (count != 0) {
                wheelDelta -= count * 32;
                moveLines(-count);
            }
            event.consume();
        });
        applySettings();
    }

    void show(Chapter chapter, int at) {
        this.chapter = chapter;
        offset = 0;
        cached = "";
        cachedStart = 0;
        history.clear();
        wheelDelta = 0;
        seek(at);
        if (chapter == null) render();
    }

    int offset() { return offset; }
    int end() { return lines.isEmpty() ? offset : lines.get(lines.size() - 1).end(); }

    boolean supportsScrolling() { return transparentMode || settings.scroll; }

    void setTransparentMode(boolean enabled) {
        transparentMode = enabled;
        wheelDelta = 0;
        applySettings();
    }

    void applySettings() {
        refreshBackground();
        history.clear();
        requestLayout();
        render();
    }

    void refreshColors() {
        refreshBackground();
        draw();
    }

    private void refreshBackground() {
        setBackground(transparentMode ? SCROLL_SURFACE
                : new Background(new BackgroundFill(settings.background(), CornerRadii.EMPTY, Insets.EMPTY)));
    }

    boolean nextPage() {
        if (chapter == null || end() >= chapter.length() || end() <= offset) return false;
        advance(end());
        return true;
    }

    boolean previousPage() {
        if (chapter == null || offset == 0) return false;
        if (!history.isEmpty()) seek(history.removeLast());
        else seek(previousStart(0));
        return true;
    }

    void seekEnd() {
        if (chapter != null) {
            offset = chapter.length();
            seek(previousStart(0));
        }
    }

    void moveLines(int count) {
        if (chapter == null || count == 0) return;
        history.clear();
        if (count > 0) {
            if (lines.size() > count) seek(lines.get(count).start());
            else if (end() < chapter.length()) seek(end());
            else crossChapter.accept(1);
        } else if (offset > 0) {
            seek(previousStart(Math.min(-count, 30)));
        } else {
            crossChapter.accept(-1);
        }
    }

    private void advance(int next) {
        if (next <= offset || next >= chapter.length()) return;
        if (history.size() >= 80) history.removeFirst();
        history.addLast(offset);
        seek(next);
    }

    private int previousStart(int count) {
        try {
            int base = Math.max(0, offset - 4096);
            String earlier = ChapterText.read(chapter, base, offset - base);
            int newline = earlier.indexOf('\n');
            if (base > 0) {
                int skip = newline >= 0 && newline < earlier.length() / 2 ? newline + 1
                        : Character.isLowSurrogate(earlier.charAt(0)) ? 1 : 0;
                base += skip;
                earlier = earlier.substring(skip);
            }
            var preceding = layout.layout(earlier, base, textWidth(), Double.POSITIVE_INFINITY, settings.font(),
                    settings.lineSpacing, settings.paragraphSpacing);
            if (preceding.isEmpty()) return base;
            if (count > 0) return preceding.get(Math.max(0, preceding.size() - count)).start();
            double remaining = textHeight();
            for (int i = preceding.size() - 1; i >= 0; i--) {
                remaining -= preceding.get(i).advance();
                if (remaining < 0 && i < preceding.size() - 1) return preceding.get(i + 1).start();
            }
            return base;
        } catch (IOException failure) {
            failed.accept(failure);
            return 0;
        }
    }

    private void seek(int requested) {
        if (chapter == null) return;
        offset = Math.max(0, Math.min(requested, chapter.length() - 1));
        render();
        moved.run();
    }

    @Override protected void layoutChildren() {
        boolean showBar = chapter != null && settings.scroll && !transparentMode;
        canvas.setWidth(getWidth());
        canvas.setHeight(getHeight());
        scrollbar.setVisible(showBar);
        if (showBar) scrollbar.resizeRelocate(Math.max(0, getWidth() - 16), 15, 12, Math.max(0, getHeight() - 30));
        render();
    }

    private double textWidth() { return Math.min(settings.textWidth, Math.max(110, getWidth() - SIDE * 2)); }
    private double textHeight() {
        double bottom = transparentMode ? 48 : TOP;
        return Math.max(35, getHeight() - TOP - bottom);
    }

    private void render() {
        if (chapter == null || getWidth() <= 0 || getHeight() <= 0) {
            lines = List.of();
            draw();
            return;
        }
        try {
            int needed = Math.min(12000, chapter.length() - offset);
            if (cached.isEmpty() || offset < cachedStart || offset + needed > cachedStart + cached.length()) {
                cachedStart = Math.max(0, offset - 1);
                cached = ChapterText.read(chapter, cachedStart, WINDOW);
            }
            int local = offset - cachedStart;
            if (local > 0 && Character.isLowSurrogate(cached.charAt(local))) {
                local--;
                offset--;
            }
            int end = Math.min(local + needed, cached.length());
            if (end < cached.length() && Character.isLowSurrogate(cached.charAt(end))) end--;
            lines = layout.layout(cached.substring(local, end), offset, textWidth(), textHeight(),
                    settings.font(), settings.lineSpacing, settings.paragraphSpacing);
        } catch (IOException failure) {
            lines = List.of();
            failed.accept(failure);
        }
        syncing = true;
        try {
            scrollbar.setMax(Math.max(1, chapter.length() - 1));
            scrollbar.setVisibleAmount(Math.max(1, end() - offset));
            scrollbar.setBlockIncrement(Math.max(1, end() - offset));
            scrollbar.setValue(offset);
        } finally {
            syncing = false;
        }
        draw();
    }

    private void draw() {
        var graphics = canvas.getGraphicsContext2D();
        graphics.clearRect(0, 0, canvas.getWidth(), canvas.getHeight());
        graphics.setFont(settings.font());
        graphics.setFill(settings.textColor());
        graphics.setTextBaseline(VPos.TOP);
        double x = (getWidth() - textWidth()) / 2;
        double y = TOP;
        for (var line : lines) {
            graphics.fillText(line.text(), x, y);
            y += line.advance();
        }
        setAccessibleText(lines.stream().map(PageLayout.Line::text).collect(java.util.stream.Collectors.joining("\n")));
    }
}
