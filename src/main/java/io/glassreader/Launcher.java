package io.glassreader;

import io.glassreader.ui.ReaderApp;
import javafx.application.Application;

public final class Launcher {
    private Launcher() {}

    public static void main(String[] args) {
        String local = System.getenv("LOCALAPPDATA");
        var fallback = local == null ? java.nio.file.Path.of(System.getProperty("user.home"))
                                     : java.nio.file.Path.of(local);
        String data = System.getProperty("glassreader.data", fallback.resolve("JavaGlassReader").toString());
        System.setProperty("glassreader.data", data);
        Application.launch(ReaderApp.class, args);
    }
}
