package io.glassreader.ui;

import java.util.HashMap;
import java.util.Map;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

final class ReaderSettings {
    String family = "Microsoft YaHei";
    double size = 23;
    boolean bold;
    Color ink = Color.web("#F4ECD9");
    Color paper = Color.web("#191E1B");
    double brightness = 1;
    double inkOpacity = 1;
    double paperOpacity = .87;
    double chromeOpacity = 1;
    double lineSpacing = 11;
    double paragraphSpacing = 13;
    double textWidth = 730;
    boolean scroll = true;
    boolean pinned = true;
    double width = 960;
    double height = 690;
    double x = Double.NaN;
    double y = Double.NaN;
    String lastBook = "";

    ReaderSettings(Map<String, String> values) {
        family = values.getOrDefault("font", family);
        size = number(values, "size", size, 12, 48);
        bold = flag(values, "bold", bold);
        ink = color(values, "ink", ink);
        paper = color(values, "paper", paper);
        brightness = number(values, "brightness", brightness, .15, 1);
        inkOpacity = number(values, "inkOpacity", inkOpacity, .05, 1);
        paperOpacity = number(values, "paperOpacity", paperOpacity, 0, 1);
        chromeOpacity = number(values, "chromeOpacity", chromeOpacity, .15, 1);
        lineSpacing = number(values, "lineSpacing", lineSpacing, 0, 28);
        paragraphSpacing = number(values, "paragraphSpacing", paragraphSpacing, 0, 40);
        textWidth = number(values, "textWidth", textWidth, 240, 1300);
        scroll = flag(values, "scroll", scroll);
        pinned = flag(values, "pinned", pinned);
        width = number(values, "width", width, 520, 5000);
        height = number(values, "height", height, 390, 3500);
        x = number(values, "x", x, -50000, 50000);
        y = number(values, "y", y, -50000, 50000);
        lastBook = values.getOrDefault("lastBook", "");
    }

    Font font() { return Font.font(family, bold ? FontWeight.BOLD : FontWeight.NORMAL, size); }
    Color textColor() { return ink.deriveColor(0, 1, brightness, inkOpacity); }
    Color background() { return new Color(paper.getRed(), paper.getGreen(), paper.getBlue(), paperOpacity); }

    Map<String, String> values() {
        var values = new HashMap<String, String>();
        Map.ofEntries(Map.entry("font", family), Map.entry("size", size), Map.entry("bold", bold),
                Map.entry("ink", ink), Map.entry("paper", paper), Map.entry("brightness", brightness),
                Map.entry("inkOpacity", inkOpacity), Map.entry("paperOpacity", paperOpacity),
                Map.entry("chromeOpacity", chromeOpacity),
                Map.entry("lineSpacing", lineSpacing), Map.entry("paragraphSpacing", paragraphSpacing),
                Map.entry("textWidth", textWidth), Map.entry("scroll", scroll), Map.entry("pinned", pinned),
                Map.entry("width", width), Map.entry("height", height), Map.entry("x", x),
                Map.entry("y", y), Map.entry("lastBook", lastBook))
                .forEach((key, value) -> values.put(key, value.toString()));
        return values;
    }

    private static boolean flag(Map<String, String> values, String key, boolean fallback) {
        return Boolean.parseBoolean(values.getOrDefault(key, Boolean.toString(fallback)));
    }

    private static double number(Map<String, String> values, String key, double fallback, double min, double max) {
        try {
            double value = Double.parseDouble(values.getOrDefault(key, ""));
            return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
        } catch (NumberFormatException failure) {
            return fallback;
        }
    }

    private static Color color(Map<String, String> values, String key, Color fallback) {
        try { return Color.web(values.getOrDefault(key, "")); }
        catch (IllegalArgumentException failure) { return fallback; }
    }
}
