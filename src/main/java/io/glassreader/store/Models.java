package io.glassreader.store;

import java.nio.file.Path;

public final class Models {
    private Models() {}

    public record Chapter(String id, String title, Path file, int length, long start) {
        @Override public String toString() { return title; }
    }

    public record Book(String id, String title, String author, String format, Path original,
                       long length, int chapterCount, long imported, long lastRead, double progress) {
        @Override public String toString() { return title; }
    }

    public record Position(String chapterId, int offset) {}
}
