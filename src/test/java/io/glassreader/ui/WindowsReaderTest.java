package io.glassreader.ui;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.User32;
import io.glassreader.importer.BookImporter;
import io.glassreader.store.Library;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.FutureTask;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ComboBox;
import javafx.scene.control.MenuButton;
import javafx.scene.control.Slider;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.PickResult;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
@EnabledIfSystemProperty(named = "glassreader.desktopTest", matches = "true")
class WindowsReaderTest {
    @TempDir Path temp;

    @Test void resumesReadingAndExercisesWindowAndLayout() throws Exception {
        Path data = temp.resolve("data");
        System.setProperty("glassreader.data", data.toString());
        var library = new Library(data);
        Path txt = temp.resolve("阅读测试.txt");
        Files.writeString(txt, "第一章 风起\n" + "天上人间，山河万里。\n".repeat(240)
                + "第二章 雪停\n" + "此处有光。\n".repeat(30));
        var book = new BookImporter(library).importFile(txt, null);
        var chapters = library.chapters(book.id());
        library.saveSettings(Map.of("lastBook", book.id()));
        library.savePosition(book, chapters.get(0), 77);
        long[] times = new long[20];

        Platform.startup(() -> {});
        var verify = new FutureTask<Void>(() -> {
            var stage = new Stage();
            var app = new ReaderApp();
            try {
                long start = System.nanoTime();
                app.start(stage);
                stage.getScene().getRoot().applyCss();
                stage.getScene().getRoot().layout();
                long firstPaint = System.nanoTime() - start;
                assertTrue(stage.isShowing());
                assertTrue(stage.isAlwaysOnTop());
                assertEquals(Color.TRANSPARENT, stage.getScene().getFill());
                assertEquals(1, stage.getOpacity());
                var reader = (ReaderView) stage.getScene().getRoot().lookupAll("*").stream()
                        .filter(ReaderView.class::isInstance).findFirst().orElseThrow();
                assertEquals(77, reader.offset());
                assertTrue(reader.end() > reader.offset());

                for (int i = 0; i < times.length; i++) {
                    start = System.nanoTime();
                    assertTrue(reader.nextPage());
                    times[i] = System.nanoTime() - start;
                    assertTrue(reader.previousPage());
                    assertEquals(77, reader.offset());
                }

                button(stage, "下一章").fire();
                assertTrue(reader.getAccessibleText().contains("第二章"));
                button(stage, "上一章").fire();
                assertTrue(reader.getAccessibleText().contains("第一章"));

                button(stage, "设置").fire();
                stage.getScene().getRoot().applyCss();
                stage.getScene().getRoot().layout();
                var transparency = stage.getScene().getRoot().lookupAll(".slider").stream()
                        .map(Slider.class::cast).filter(slider -> "背景不透明度".equals(slider.getAccessibleText()))
                        .findFirst().orElseThrow();
                transparency.setValue(0);
                assertEquals(0, reader.getBackground().getFills().get(0).getFill() instanceof Color color
                        ? color.getOpacity() : -1);
                assertEquals(1, stage.getOpacity());
                var chrome = stage.getScene().getRoot().lookupAll(".slider").stream()
                        .map(Slider.class::cast).filter(slider -> "窗口边栏不透明度".equals(slider.getAccessibleText()))
                        .findFirst().orElseThrow();
                chrome.setValue(.5);
                assertTrue(stage.getScene().getRoot().lookup(".header").getStyle().contains("0.500"));
                assertEquals(0, ((Color) reader.getBackground().getFills().get(0).getFill()).getOpacity());

                exerciseTransparentMode(stage, reader, transparency);

                var menu = (MenuButton) stage.getScene().getRoot().lookup(".menu-button");
                var pass = (CheckMenuItem) menu.getItems().stream().filter(item -> item.getText().equals("鼠标穿透"))
                        .findFirst().orElseThrow();
                assertFalse(pass.isDisable(), "The Windows restore hotkey must register for passthrough");
                var hwnd = User32.INSTANCE.FindWindow(null, stage.getTitle());
                assertNotNull(hwnd);
                pass.setSelected(true);
                pass.fire();
                assertEquals(0x20, User32.INSTANCE.GetWindowLong(hwnd, -20) & 0x20, Native.getLastError() + "");
                pass.setSelected(false);
                pass.fire();
                assertEquals(0, User32.INSTANCE.GetWindowLong(hwnd, -20) & 0x20);

                System.out.printf("Windows first show and layout: %.1f ms; warm page median: %.2f ms%n",
                        firstPaint / 1e6, java.util.Arrays.stream(times).sorted().skip(10).findFirst().orElseThrow() / 1e6);
                button(stage, "×").fire();
            } finally {
                if (Platform.isFxApplicationThread()) stage.hide();
                app.stop();
            }
            return null;
        });
        Platform.runLater(verify);
        try { verify.get(30, TimeUnit.SECONDS); }
        finally {
            Platform.exit();
            ((ch.qos.logback.classic.LoggerContext) org.slf4j.LoggerFactory.getILoggerFactory()).stop();
        }
    }

    private static void exerciseTransparentMode(Stage stage, ReaderView reader, Slider paperOpacity) {
        paperOpacity.setValue(.65);
        var scene = stage.getScene();
        var root = (BorderPane) scene.getRoot();
        var mode = root.lookupAll(".combo-box").stream().filter(ComboBox.class::isInstance)
                .map(ComboBox.class::cast).filter(combo -> combo.getItems().contains("分页"))
                .findFirst().orElseThrow();
        mode.getSelectionModel().select(mode.getItems().indexOf("分页"));
        assertFalse(reader.supportsScrolling());
        button(stage, "全透明").fire();
        root.applyCss();
        root.layout();
        var next = (Button) root.lookup(".transparent-next");

        assertFalse(root.getTop().isVisible());
        assertFalse(root.getBottom().isVisible());
        assertFalse(root.getLeft().isVisible());
        assertFalse(reader.lookup(".scroll-bar").isVisible());
        assertTrue(reader.supportsScrolling());
        assertTrue(reader.getAccessibleText().contains("第一章"));
        assertTrue(next.isVisible());
        assertFalse(next.isDisabled());
        assertEquals(1, stage.getOpacity());
        var pixels = scene.snapshot(null).getPixelReader();
        assertEquals(1, pixels.getArgb(8, 8) >>> 24);
        assertEquals(1, pixels.getArgb(8, (int) scene.getHeight() - 8) >>> 24);

        int start = reader.offset();
        wheelAtEmptyMargin(reader, -40);
        int scrolled = reader.offset();
        assertTrue(scrolled > start);
        wheelAtEmptyMargin(reader, 40);
        assertTrue(reader.offset() < scrolled);

        next.fire();
        assertTrue(reader.getAccessibleText().contains("第二章"));
        assertTrue(next.isDisabled());
        Event.fireEvent(scene, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
        root.layout();
        assertFalse(next.isVisible());
        assertTrue(root.getTop().isVisible());
        assertTrue(root.getBottom().isVisible());
        assertTrue(root.getLeft().isVisible());
        assertFalse(reader.supportsScrolling());
        assertFalse(reader.lookup(".scroll-bar").isVisible());
        mode.getSelectionModel().select(mode.getItems().indexOf("滚动"));
        root.layout();
        assertTrue(reader.lookup(".scroll-bar").isVisible());
        assertEquals(.65, ((Color) reader.getBackground().getFills().get(0).getFill()).getOpacity(), .0001);
    }

    private static void wheelAtEmptyMargin(ReaderView reader, double deltaY) {
        Event.fireEvent(reader, new ScrollEvent(ScrollEvent.SCROLL, 8, 80, 8, 80,
                false, false, false, false, false, false, 0, deltaY, 0, deltaY,
                ScrollEvent.HorizontalTextScrollUnits.NONE, 0, ScrollEvent.VerticalTextScrollUnits.NONE, 0,
                0, new PickResult(reader, 8, 80)));
    }

    private static Button button(Stage stage, String text) {
        return stage.getScene().getRoot().lookupAll(".button").stream().filter(Button.class::isInstance)
                .map(Button.class::cast).filter(button -> text.equals(button.getText()))
                .findFirst().orElseThrow();
    }
}
