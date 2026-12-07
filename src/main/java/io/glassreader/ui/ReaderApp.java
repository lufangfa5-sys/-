package io.glassreader.ui;

import static io.glassreader.store.Models.*;

import io.glassreader.importer.BookImporter;
import io.glassreader.importer.TxtParser;
import io.glassreader.platform.WindowControls;
import io.glassreader.store.Library;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.charset.Charset;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.*;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ReaderApp extends Application {
    private static final Logger LOG = LoggerFactory.getLogger(ReaderApp.class);
    private final PauseTransition progressTimer = new PauseTransition(Duration.millis(450));
    private final PauseTransition settingsTimer = new PauseTransition(Duration.millis(350));
    private final BorderPane root = new BorderPane();
    private final StackPane readingArea = new StackPane();
    private final Label title = new Label("Java Glass Reader");
    private final Label detail = new Label("本地小说阅读器");
    private final Label status = new Label();
    private final Label percent = new Label();
    private final ProgressBar bar = new ProgressBar();
    private final ListView<Book> shelf = new ListView<>();
    private final ListView<Chapter> catalog = new ListView<>();
    private final TextField search = new TextField();
    private final ComboBox<String> sorting = new ComboBox<>();
    private final VBox drawer = new VBox(11);
    private final VBox drawerBody = new VBox(9);
    private List<Book> books = List.of();
    private Stage stage;
    private ReaderSettings settings;
    private ReaderView reader;
    private Library library;
    private WindowControls windows;
    private FileChannel instance;
    private FileLock instanceLock;
    private Book active;
    private List<Chapter> chapters = List.of();
    private int current = -1;
    private boolean selecting, busy, progressDirty, closed;
    private VBox empty;
    private SettingsView settingsView;
    private Button previous, next, pageBack, pageNext, transparentModeButton;
    private final Button transparentNext = new Button("下一章");
    private boolean transparentMode;
    private CheckMenuItem pass;
    private MenuItem split, hide;
    private String pane = "";

    @Override public void start(Stage primary) throws Exception {
        stage = primary;
        Path data = Path.of(System.getProperty("glassreader.data"));
        Files.createDirectories(data);
        instance = FileChannel.open(data.resolve("reader.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        instanceLock = instance.tryLock();
        if (instanceLock == null) {
            new Alert(Alert.AlertType.INFORMATION, "阅读器已打开。可按 Ctrl + Alt + G 显示现有窗口。").showAndWait();
            Platform.exit();
            return;
        }
        library = new Library(data);
        settings = new ReaderSettings(library.settings());
        reader = new ReaderView(settings, this::positionChanged, delta -> changeChapter(delta, delta < 0),
                failure -> showFailure("读取章节失败", failure));
        settingsView = new SettingsView(settings, this::layoutChanged, this::colorsChanged);
        empty = emptyState();
        reader.setVisible(false);
        transparentNext.getStyleClass().add("transparent-next");
        transparentNext.setFocusTraversable(false);
        transparentNext.setAccessibleHelp("切换到下一章。按 Esc 退出全透明阅读。");
        transparentNext.setOnAction(event -> changeChapter(1, false));
        setDisplayed(transparentNext, false);
        StackPane.setAlignment(transparentNext, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(transparentNext, new Insets(0, 16, 12, 0));
        readingArea.getChildren().addAll(reader, empty, transparentNext);
        HBox header = header();
        root.setTop(header);
        root.setCenter(readingArea);
        root.setBottom(footer());
        prepareDrawer();
        applyChromeOpacity();
        progressTimer.setOnFinished(event -> savePosition());
        settingsTimer.setOnFinished(event -> saveSettings());
        stage.initStyle(StageStyle.TRANSPARENT);
        stage.setTitle("Java Glass Reader");
        stage.setMinWidth(560);
        stage.setMinHeight(400);
        var scene = new Scene(root, Math.max(560, settings.width), Math.max(400, settings.height), Color.TRANSPARENT);
        scene.getStylesheets().add(ReaderApp.class.getResource("/reader.css").toExternalForm());
        stage.setScene(scene);
        stage.setAlwaysOnTop(settings.pinned);
        if (Double.isFinite(settings.x) && Double.isFinite(settings.y)
                && !Screen.getScreensForRectangle(settings.x, settings.y, 100, 50).isEmpty()) {
            stage.setX(settings.x);
            stage.setY(settings.y);
        }
        stage.setOnCloseRequest(event -> {
            event.consume();
            requestExit();
        });
        bindKeys(scene);
        new WindowGestures(stage, scene, header);
        refreshShelf();
        refreshControls();
        stage.show();
        windows = new WindowControls(stage, this::restoreControls, this::toggleVisibility);
        pass.setDisable(!windows.canPassthrough());
        hide.setDisable(!windows.canHide());
        Platform.setImplicitExit(false);
        for (var property : List.of(stage.widthProperty(), stage.heightProperty(), stage.xProperty(), stage.yProperty())) {
            property.addListener((obs, before, value) -> scheduleSettings());
        }
        readingArea.requestFocus();
        books.stream().filter(book -> book.id().equals(settings.lastBook)).findFirst().ifPresent(this::openBook);
    }

    private HBox header() {
        var brand = new Label("GL");
        brand.getStyleClass().add("brand");
        title.getStyleClass().add("book-title");
        detail.getStyleClass().add("muted");
        var heading = new VBox(2, title, detail);
        heading.setAlignment(Pos.CENTER_LEFT);
        heading.setMinWidth(0);
        HBox.setHgrow(heading, Priority.ALWAYS);
        var collapse = button("−", "最小化", () -> stage.setIconified(true));
        var exit = button("×", "关闭", this::requestExit);
        collapse.getStyleClass().add("icon-button");
        exit.getStyleClass().addAll("icon-button", "close-button");
        pass = new CheckMenuItem("鼠标穿透");
        pass.setOnAction(event -> togglePassthrough(pass.isSelected()));
        hide = new MenuItem("隐藏窗口");
        hide.setOnAction(event -> toggleVisibility());
        split = new MenuItem("在此处划分 TXT 章节");
        split.setOnAction(event -> splitChapter());
        var more = new MenuButton("⋯", null, split, pass, hide);
        more.setAccessibleText("更多操作");
        more.setFocusTraversable(false);
        transparentModeButton = button("全透明", "只显示正文和下一章 · Ctrl + T", () -> setTransparentMode(true));
        var commands = new HBox(5, button("书架", "本地书架", () -> toggleDrawer("书架")),
                button("目录", "章节目录", () -> toggleDrawer("目录")),
                button("设置", "阅读与窗口设置", () -> toggleDrawer("设置")), transparentModeButton, more, collapse, exit);
        commands.setAlignment(Pos.CENTER_RIGHT);
        var header = new HBox(12, brand, heading, commands);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("header");
        return header;
    }

    private HBox footer() {
        previous = button("上一章", "Ctrl + [", () -> changeChapter(-1, false));
        next = button("下一章", "Ctrl + ]", () -> changeChapter(1, false));
        pageBack = button("‹", "上一页", () -> turn(-1));
        pageNext = button("›", "下一页", () -> turn(1));
        pageBack.getStyleClass().add("icon-button");
        pageNext.getStyleClass().add("icon-button");
        status.getStyleClass().add("muted");
        percent.getStyleClass().add("percent");
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setPrefWidth(200);
        bar.setOnMousePressed(event -> seekBook(event.getX() / bar.getWidth()));
        bar.setOnMouseDragged(event -> seekBook(event.getX() / bar.getWidth()));
        HBox.setHgrow(bar, Priority.ALWAYS);
        var footer = new HBox(9, previous, pageBack, status, bar, percent, pageNext, next);
        footer.getStyleClass().add("footer");
        footer.setAlignment(Pos.CENTER);
        return footer;
    }

    private VBox emptyState() {
        var glyph = new Label("文");
        glyph.getStyleClass().add("empty-icon");
        var headline = new Label("开始阅读");
        headline.getStyleClass().add("empty-title");
        var prompt = new Label("导入本地 TXT 或 EPUB 小说");
        prompt.getStyleClass().add("empty-copy");
        var add = button("导入小说", "Ctrl + O", this::importBook);
        add.getStyleClass().add("primary");
        VBox.setMargin(add, new Insets(10, 0, 0, 0));
        var state = new VBox(12, glyph, headline, prompt, add);
        state.setAlignment(Pos.CENTER);
        state.getStyleClass().add("empty");
        return state;
    }

    private void prepareDrawer() {
        drawer.getStyleClass().add("drawer");
        drawer.setPrefWidth(275);
        VBox.setVgrow(drawerBody, Priority.ALWAYS);
        search.setPromptText("搜索书名或作者");
        search.textProperty().addListener((o, a, b) -> filterShelf());
        sorting.setItems(FXCollections.observableArrayList("最近阅读", "最近导入"));
        sorting.getSelectionModel().selectFirst();
        sorting.setMaxWidth(Double.MAX_VALUE);
        sorting.setOnAction(event -> filterShelf());
        shelf.setPlaceholder(new Label("没有符合条件的书籍"));
        shelf.setCellFactory(view -> new ListCell<>() {
            @Override protected void updateItem(Book book, boolean emptyCell) {
                super.updateItem(book, emptyCell);
                if (emptyCell || book == null) {
                    setGraphic(null);
                    return;
                }
                var name = new Label(book.title());
                name.getStyleClass().add("shelf-title");
                var sub = new Label(book.format() + "  ·  " + (book.author().isBlank() ? book.chapterCount() + " 章" : book.author())
                        + "  ·  " + formatPercent(book.progress()));
                sub.getStyleClass().add("muted");
                setGraphic(new VBox(4, name, sub));
            }
        });
        shelf.setOnMouseClicked(event -> { if (event.getClickCount() == 2) openSelection(); });
        shelf.setOnKeyPressed(event -> { if (event.getCode() == KeyCode.ENTER) openSelection(); });
        catalog.setPlaceholder(new Label("打开一本小说查看目录"));
        catalog.getSelectionModel().selectedIndexProperty().addListener((obs, before, index) -> {
            if (!selecting && index.intValue() >= 0 && current != index.intValue()) showChapter(index.intValue(), 0);
        });
        VBox.setVgrow(catalog, Priority.ALWAYS);
        VBox.setVgrow(shelf, Priority.ALWAYS);
        VBox.setVgrow(settingsView, Priority.ALWAYS);
    }

    private void toggleDrawer(String name) {
        if (pane.equals(name)) {
            pane = "";
            root.setLeft(null);
            readingArea.requestFocus();
            return;
        }
        pane = name;
        var label = new Label(name);
        label.getStyleClass().add("drawer-title");
        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        var close = button("×", "关闭面板", () -> toggleDrawer(name));
        close.getStyleClass().add("icon-button");
        var header = new HBox(6, label, spacer, close);
        header.setAlignment(Pos.CENTER_LEFT);
        switch (name) {
            case "书架" -> {
                savePosition();
                refreshShelf();
                var add = button("＋ 导入", "Ctrl + O", this::importBook);
                add.getStyleClass().add("primary");
                var actions = new HBox(5, add, button("打开", "阅读选中书籍", this::openSelection),
                        button("详情", "书籍信息", this::showBookInfo), button("移除", "移除选中书籍", this::removeBook));
                drawerBody.getChildren().setAll(search, sorting, shelf, actions);
            }
            case "目录" -> drawerBody.getChildren().setAll(catalog);
            default -> drawerBody.getChildren().setAll(settingsView);
        }
        drawer.getChildren().setAll(header, drawerBody);
        root.setLeft(drawer);
    }

    private void refreshShelf() {
        try {
            books = library.books();
            filterShelf();
        } catch (SQLException failure) {
            showFailure("无法打开书架", failure);
        }
    }

    private void filterShelf() {
        String term = search.getText().strip().toLowerCase(Locale.ROOT);
        var selected = shelf.getSelectionModel().getSelectedItem();
        Comparator<Book> recentImport = Comparator.comparingLong(Book::imported).reversed();
        Comparator<Book> order = "最近阅读".equals(sorting.getValue())
                ? Comparator.comparingLong(Book::lastRead).reversed().thenComparing(recentImport) : recentImport;
        shelf.getItems().setAll(books.stream().filter(b -> (b.title() + " " + b.author())
                .toLowerCase(Locale.ROOT).contains(term)).sorted(order).toList());
        if (selected != null) shelf.getItems().stream().filter(b -> b.id().equals(selected.id())).findFirst()
                .ifPresent(shelf.getSelectionModel()::select);
    }

    private void openSelection() {
        Book selected = shelf.getSelectionModel().getSelectedItem();
        if (selected != null) {
            openBook(selected);
            if ("书架".equals(pane)) toggleDrawer("书架");
        }
    }

    private void openBook(Book book) {
        savePosition();
        try {
            var index = library.chapters(book.id());
            if (index.isEmpty()) throw new IOException("书籍没有章节。");
            Position position = library.position(book.id()).orElse(new Position(index.get(0).id(), 0));
            active = book;
            setCatalog(index);
            int at = 0;
            while (at < chapters.size() - 1 && !chapters.get(at).id().equals(position.chapterId())) at++;
            if (!chapters.get(at).id().equals(position.chapterId())) at = 0;
            title.setText(book.title());
            empty.setVisible(false);
            reader.setVisible(true);
            readingArea.requestFocus();
            settings.lastBook = book.id();
            showChapter(at, position.offset());
            scheduleSettings();
        } catch (IOException | SQLException failure) {
            showFailure("无法打开小说", failure);
        }
    }

    private void setCatalog(List<Chapter> index) {
        chapters = index;
        selecting = true;
        catalog.getItems().setAll(index);
        selecting = false;
    }

    private void showChapter(int index, int offset) {
        current = index;
        Chapter chapter = chapters.get(index);
        selecting = true;
        catalog.getSelectionModel().select(index);
        catalog.scrollTo(index);
        selecting = false;
        detail.setText(chapter.title());
        reader.show(chapter, offset);
        refreshControls();
    }

    private void changeChapter(int delta, boolean lastPage) {
        int index = current + delta;
        if (active == null || index < 0 || index >= chapters.size()) return;
        showChapter(index, 0);
        if (lastPage) reader.seekEnd();
    }

    private void turn(int delta) {
        if (active == null) return;
        if (delta > 0) {
            if (!reader.nextPage()) changeChapter(1, false);
        } else if (!reader.previousPage()) changeChapter(-1, true);
    }

    private void seekBook(double fraction) {
        if (active == null) return;
        long at = Math.min(active.length() - 1, (long) (active.length() * Math.max(0, Math.min(1, fraction))));
        int low = 0;
        int high = chapters.size() - 1;
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (chapters.get(middle).start() <= at) low = middle;
            else high = middle - 1;
        }
        showChapter(low, (int) (at - chapters.get(low).start()));
    }

    private void refreshControls() {
        previous.setDisable(current <= 0);
        boolean lastChapter = current < 0 || current >= chapters.size() - 1;
        next.setDisable(lastChapter);
        transparentNext.setDisable(lastChapter);
        transparentModeButton.setDisable(current < 0);
        pageBack.setDisable(current < 0 || (current == 0 && reader.offset() == 0));
        pageNext.setDisable(current < 0);
        split.setDisable(active == null || !active.format().equals("TXT") || reader.offset() == 0);
        status.setText(busy ? "正在导入…" : windows != null && windows.isPassthrough() ? "Ctrl + Alt + G 恢复鼠标"
                : current < 0 ? "" : (current + 1) + " / " + chapters.size() + " 章");
        bar.setVisible(current >= 0);
        percent.setVisible(current >= 0);
        if (current >= 0) {
            double progress = (chapters.get(current).start() + reader.offset()) / (double) active.length();
            bar.setProgress(progress);
            percent.setText(formatPercent(progress));
        }
    }

    private void positionChanged() {
        refreshControls();
        if (active != null && current >= 0) {
            progressDirty = true;
            progressTimer.play();
        }
    }

    private void savePosition() {
        if (!progressDirty || active == null || current < 0) return;
        progressTimer.stop();
        try {
            library.savePosition(active, chapters.get(current), reader.offset());
            progressDirty = false;
        } catch (SQLException failure) {
            LOG.error("Unable to save progress", failure);
            status.setText("进度保存失败");
        }
    }

    private void layoutChanged() {
        reader.applySettings();
        stage.setAlwaysOnTop(settings.pinned);
        scheduleSettings();
    }

    private void colorsChanged() {
        reader.refreshColors();
        applyChromeOpacity();
        scheduleSettings();
    }

    private void applyChromeOpacity() {
        String style = String.format(Locale.ROOT, "-fx-background-color: rgba(36,44,39,%.3f);", settings.chromeOpacity);
        root.getTop().setStyle(style);
        root.getBottom().setStyle(style);
        drawer.setStyle(style);
    }

    private void scheduleSettings() {
        if (!closed) settingsTimer.playFromStart();
    }

    private void saveSettings() {
        if (settings == null) return;
        settings.width = stage.getWidth();
        settings.height = stage.getHeight();
        settings.x = stage.getX();
        settings.y = stage.getY();
        try { library.saveSettings(settings.values()); }
        catch (SQLException failure) {
            LOG.error("Unable to save settings", failure);
            status.setText("设置保存失败");
        }
    }

    private void importBook() {
        if (busy) return;
        var chooser = new FileChooser();
        chooser.setTitle("导入小说");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("小说文件 (*.txt, *.epub)", "*.txt", "*.epub"));
        var file = chooser.showOpenDialog(stage);
        if (file == null) return;
        Path path = file.toPath();
        Charset encoding = null;
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".txt")) {
            try { encoding = chooseEncoding(path); }
            catch (IOException failure) {
                showFailure("无法预览文本", failure);
                return;
            }
            if (encoding == null) return;
        }
        Charset selected = encoding;
        var worker = new Task<Book>() {
            @Override protected Book call() throws Exception { return new BookImporter(library).importFile(path, selected); }
        };
        busy = true;
        refreshControls();
        worker.setOnSucceeded(event -> {
            busy = false;
            refreshShelf();
            openBook(worker.getValue());
            if ("书架".equals(pane)) toggleDrawer("书架");
        });
        worker.setOnFailed(event -> {
            busy = false;
            refreshControls();
            showFailure("导入失败", worker.getException());
        });
        var thread = new Thread(worker, "glass-reader-import");
        thread.setDaemon(true);
        thread.start();
    }

    private Charset chooseEncoding(Path path) throws IOException {
        Charset detected = TxtParser.detect(path);
        var options = new ComboBox<>(FXCollections.observableArrayList(TxtParser.ENCODINGS));
        options.setValue(detected.name());
        var preview = new TextArea(TxtParser.preview(path, detected));
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.setPrefSize(460, 220);
        options.setOnAction(event -> {
            try { preview.setText(TxtParser.preview(path, Charset.forName(options.getValue()))); }
            catch (IOException failure) { preview.setText("无法预览此编码。"); }
        });
        var dialog = new Dialog<Charset>();
        setup(dialog, "确认 TXT 编码");
        var load = new ButtonType("导入", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(load, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(new VBox(10, new Label("检测到 " + detected.displayName() + "，请检查下方文字。"),
                options, preview));
        dialog.setResultConverter(button -> button == load ? Charset.forName(options.getValue()) : null);
        return dialog.showAndWait().orElse(null);
    }

    private void splitChapter() {
        if (active == null || reader.offset() <= 0 || busy) return;
        var dialog = new TextInputDialog("新章节");
        setup(dialog, "从当前阅读位置分章");
        dialog.setHeaderText("输入新章节的标题");
        dialog.showAndWait().map(String::strip).filter(text -> !text.isBlank()).ifPresent(name -> {
            savePosition();
            try {
                Position position = library.split(active, chapters.get(current), reader.offset(), name);
                setCatalog(library.chapters(active.id()));
                for (int i = 0; i < chapters.size(); i++) {
                    if (chapters.get(i).id().equals(position.chapterId())) {
                        showChapter(i, position.offset());
                        break;
                    }
                }
                refreshShelf();
            } catch (IOException | SQLException failure) {
                showFailure("分章失败", failure);
            }
        });
    }

    private void showBookInfo() {
        Book book = shelf.getSelectionModel().getSelectedItem();
        if (book == null) return;
        var date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
        String text = book.format() + "  ·  " + book.chapterCount() + " 章  ·  " + book.length() + " 字符"
                + "\n作者  " + (book.author().isBlank() ? "未知" : book.author())
                + "\n导入时间  " + date.format(Instant.ofEpochMilli(book.imported()))
                + "\n最近阅读  " + (book.lastRead() == 0 ? "—" : date.format(Instant.ofEpochMilli(book.lastRead())))
                + "\n进度  " + formatPercent(book.progress()) + "\n书库副本  " + book.original();
        var dialog = new Alert(Alert.AlertType.INFORMATION, text);
        setup(dialog, "书籍详情");
        dialog.setHeaderText(book.title());
        dialog.showAndWait();
    }

    private void removeBook() {
        Book book = shelf.getSelectionModel().getSelectedItem();
        if (book == null) return;
        var record = new ButtonType("仅移出书架");
        var copy = new ButtonType("移出并删除副本");
        var dialog = new Alert(Alert.AlertType.CONFIRMATION,
                "“删除副本”只处理书库中的副本。你导入前存放的原始文件会保留。",
                record, copy, ButtonType.CANCEL);
        setup(dialog, "移除小说");
        dialog.setHeaderText(book.title());
        var choice = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (choice == ButtonType.CANCEL) return;
        savePosition();
        try {
            library.remove(book, choice == copy);
            if (active != null && active.id().equals(book.id())) {
                active = null;
                current = -1;
                progressDirty = false;
                settings.lastBook = "";
                setCatalog(List.of());
                reader.show(null, 0);
                reader.setVisible(false);
                empty.setVisible(true);
                title.setText("Java Glass Reader");
                detail.setText("本地小说阅读器");
                refreshControls();
                scheduleSettings();
            }
            refreshShelf();
        } catch (IOException | SQLException failure) {
            showFailure("移除失败", failure);
        }
    }


    private void setTransparentMode(boolean enabled) {
        if (enabled == transparentMode || (enabled && active == null)) return;
        if (enabled && windows.isPassthrough()) {
            togglePassthrough(false);
            if (windows.isPassthrough()) return;
        }
        transparentMode = enabled;
        setDisplayed(root.getTop(), !enabled);
        setDisplayed(root.getBottom(), !enabled);
        setDisplayed(drawer, !enabled);
        setDisplayed(transparentNext, enabled);
        reader.setTransparentMode(enabled);
        readingArea.requestFocus();
    }

    private static void setDisplayed(Node node, boolean displayed) {
        node.setVisible(displayed);
        node.setManaged(displayed);
    }

    private void bindKeys(Scene scene) {
        readingArea.setFocusTraversable(true);
        readingArea.setOnMousePressed(event -> readingArea.requestFocus());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            KeyCode key = event.getCode();
            if (event.isControlDown() && key == KeyCode.T) setTransparentMode(!transparentMode);
            else if (key == KeyCode.ESCAPE && transparentMode) setTransparentMode(false);
            else if (event.isControlDown() && key == KeyCode.O) importBook();
            else if (event.isControlDown() && key == KeyCode.OPEN_BRACKET) changeChapter(-1, false);
            else if (event.isControlDown() && key == KeyCode.CLOSE_BRACKET) changeChapter(1, false);
            else if (event.isControlDown() && (key == KeyCode.MINUS || key == KeyCode.EQUALS)) {
                settings.paperOpacity = Math.max(0, Math.min(1, settings.paperOpacity + (key == KeyCode.MINUS ? -.05 : .05)));
                colorsChanged();
                settingsView = new SettingsView(settings, this::layoutChanged, this::colorsChanged);
                VBox.setVgrow(settingsView, Priority.ALWAYS);
                if ("设置".equals(pane)) drawerBody.getChildren().setAll(settingsView);
            } else if (event.getTarget() instanceof Node node && WindowGestures.isControl(node)) {
                return;
            } else if (key == KeyCode.LEFT || key == KeyCode.PAGE_UP) turn(-1);
            else if (key == KeyCode.RIGHT || key == KeyCode.PAGE_DOWN || key == KeyCode.SPACE) turn(1);
            else if (reader.supportsScrolling() && key == KeyCode.UP) reader.moveLines(-1);
            else if (reader.supportsScrolling() && key == KeyCode.DOWN) reader.moveLines(1);
            else return;
            event.consume();
        });
    }

    private void togglePassthrough(boolean enabled) {
        if (windows == null || !windows.setPassthrough(enabled)) {
            pass.setSelected(windows != null && windows.isPassthrough());
            showFailure("鼠标穿透切换失败", new IOException("请确认 Windows 全局快捷键 Ctrl + Alt + G 可用。"));
        } else {
            pass.setSelected(enabled);
            refreshControls();
        }
    }

    private void toggleVisibility() {
        if (stage.isShowing() && !stage.isIconified()) {
            if (windows.isPassthrough()) togglePassthrough(false);
            savePosition();
            stage.hide();
        } else restore();
    }

    private void restoreControls() {
        restore();
        if (!closed) setTransparentMode(false);
    }

    private void restore() {
        if (closed) return;
        if (!stage.isShowing()) stage.show();
        stage.setIconified(false);
        if (windows.isPassthrough()) togglePassthrough(false);
        stage.toFront();
        stage.requestFocus();
    }

    private void requestExit() {
        if (closed) return;
        if (busy) {
            status.setText("正在导入，请稍候");
            return;
        }
        closed = true;
        progressTimer.stop();
        settingsTimer.stop();
        savePosition();
        saveSettings();
        if (windows != null) windows.close();
        Platform.exit();
    }

    @Override public void stop() throws IOException {
        if (instanceLock != null) instanceLock.close();
        if (instance != null) instance.close();
    }

    private void setup(Dialog<?> dialog, String caption) {
        dialog.initOwner(stage);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(caption);
        dialog.getDialogPane().getStylesheets().add(ReaderApp.class.getResource("/reader.css").toExternalForm());
        dialog.getDialogPane().getStyleClass().add("reader-dialog");
    }

    private void showFailure(String caption, Throwable failure) {
        LOG.error(caption, failure);
        var alert = new Alert(Alert.AlertType.ERROR,
                failure.getLocalizedMessage() == null ? failure.toString() : failure.getLocalizedMessage());
        setup(alert, caption);
        alert.setHeaderText(caption);
        alert.show();
    }

    private static Button button(String text, String tooltip, Runnable action) {
        var button = new Button(text);
        button.setTooltip(new Tooltip(tooltip));
        button.setAccessibleText(tooltip);
        button.setOnAction(event -> action.run());
        button.setFocusTraversable(false);
        return button;
    }

    private static String formatPercent(double progress) { return String.format(Locale.ROOT, "%.1f%%", progress * 100); }
}

