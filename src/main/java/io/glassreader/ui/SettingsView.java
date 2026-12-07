package io.glassreader.ui;

import java.util.List;
import java.util.function.DoubleConsumer;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

final class SettingsView extends ScrollPane {
    SettingsView(ReaderSettings settings, Runnable changed, Runnable colors) {
        var body = new VBox(10);
        body.setPadding(new Insets(0, 8, 24, 0));
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        setContent(body);

        var fonts = new ComboBox<String>(FXCollections.observableArrayList(Font.getFamilies()));
        fonts.setMaxWidth(Double.MAX_VALUE);
        fonts.setValue(settings.family);
        fonts.valueProperty().addListener((o, a, value) -> {
            if (value != null) { settings.family = value; changed.run(); }
        });
        var ink = new ColorPicker(settings.ink);
        ink.setOnAction(event -> { settings.ink = ink.getValue(); colors.run(); });
        var background = new ColorPicker(settings.paper);
        background.setOnAction(event -> { settings.paper = background.getValue(); colors.run(); });
        var mode = new ComboBox<>(FXCollections.observableArrayList("滚动", "分页"));
        mode.setMaxWidth(Double.MAX_VALUE);
        mode.setValue(settings.scroll ? "滚动" : "分页");
        mode.setOnAction(event -> { settings.scroll = mode.getValue().equals("滚动"); changed.run(); });

        var themes = new HBox(6);
        for (String name : List.of("夜读", "纸页", "冷灰")) {
            var button = new Button(name);
            button.setOnAction(event -> {
                settings.ink = Color.web(name.equals("纸页") ? "#352B21" : name.equals("冷灰") ? "#D5E4F0" : "#F4ECD9");
                settings.paper = Color.web(name.equals("纸页") ? "#F3E4CA" : name.equals("冷灰") ? "#202935" : "#191E1B");
                ink.setValue(settings.ink);
                background.setValue(settings.paper);
                colors.run();
            });
            themes.getChildren().add(button);
        }

        body.getChildren().addAll(section("阅读"), field("模式", mode),
                slider("阅读宽度", 240, 1300, settings.textWidth, value -> settings.textWidth = value, changed, false),
                slider("行间距", 0, 28, settings.lineSpacing, value -> settings.lineSpacing = value, changed, false),
                slider("段落间距", 0, 40, settings.paragraphSpacing, value -> settings.paragraphSpacing = value, changed, false),
                section("文字"), field("字体", fonts),
                slider("字号", 12, 48, settings.size, value -> settings.size = value, changed, false),
                checkbox("粗体", settings.bold, selected -> settings.bold = selected, changed),
                field("文字颜色", ink),
                slider("文字亮度", .15, 1, settings.brightness, value -> settings.brightness = value, colors, true),
                slider("文字不透明度", .05, 1, settings.inkOpacity, value -> settings.inkOpacity = value, colors, true),
                section("背景"), themes, field("背景颜色", background),
                slider("背景不透明度", 0, 1, settings.paperOpacity, value -> settings.paperOpacity = value, colors, true),
                section("窗口"),
                slider("窗口边栏不透明度", .15, 1, settings.chromeOpacity, value -> settings.chromeOpacity = value, colors, true),
                checkbox("窗口置顶", settings.pinned, selected -> settings.pinned = selected, changed),
                section("快捷键"), new Label("← / → 或 Page Up / Down  翻页\nCtrl + O  导入\nCtrl + T  切换全透明阅读\nEsc  退出全透明阅读\nCtrl + [ / ]  切换章节\nCtrl + Alt + H  隐藏或显示\nCtrl + Alt + G  恢复窗口和鼠标"));
    }

    private static Label section(String name) {
        var label = new Label(name);
        label.getStyleClass().add("section-title");
        return label;
    }

    private static VBox field(String name, Node control) {
        return new VBox(5, new Label(name), control);
    }

    private static CheckBox checkbox(String name, boolean value, java.util.function.Consumer<Boolean> setter, Runnable changed) {
        var control = new CheckBox(name);
        control.setSelected(value);
        control.setOnAction(event -> { setter.accept(control.isSelected()); changed.run(); });
        return control;
    }

    private static VBox slider(String name, double min, double max, double value, DoubleConsumer setter,
                               Runnable changed, boolean percent) {
        var valueLabel = new Label(valueLabel(value, percent));
        valueLabel.getStyleClass().add("muted");
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var slider = new Slider(min, max, value);
        slider.setAccessibleText(name);
        slider.valueProperty().addListener((obs, previous, next) -> {
            setter.accept(next.doubleValue());
            valueLabel.setText(valueLabel(next.doubleValue(), percent));
            changed.run();
        });
        return new VBox(4, new HBox(5, new Label(name), spacer, valueLabel), slider);
    }

    private static String valueLabel(double value, boolean percent) {
        return percent ? Math.round(value * 100) + "%" : Long.toString(Math.round(value));
    }
}
