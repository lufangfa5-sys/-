package io.glassreader.importer;

import static io.glassreader.store.Models.*;

import io.glassreader.store.ChapterText;
import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BookWriter implements AutoCloseable {
    private final Path directory;
    private final List<Chapter> chapters = new ArrayList<>();
    private String title;
    private String id;
    private Path file;
    private Writer writer;
    private int length;
    private long offset;

    BookWriter(Path directory) throws IOException {
        this.directory = Files.createDirectory(directory);
    }

    List<Chapter> chapters() { return List.copyOf(chapters); }
    int length() { return length; }
    int checkpoint() { return chapters.size(); }

    void begin(String title) throws IOException {
        finish();
        this.title = title;
    }

    void append(String text) throws IOException {
        if (text.isEmpty()) return;
        if (writer == null) {
            id = UUID.randomUUID().toString();
            file = directory.resolve(id + ".utf16");
            writer = ChapterText.writer(file);
        }
        writer.write(text);
        length = Math.addExact(length, text.length());
    }

    void finish() throws IOException {
        if (writer == null) return;
        writer.close();
        writer = null;
        chapters.add(new Chapter(id, title, file, length, offset));
        offset += length;
        length = 0;
    }

    void rollback(int checkpoint) throws IOException {
        finish();
        while (chapters.size() > checkpoint) {
            Chapter last = chapters.remove(chapters.size() - 1);
            Files.delete(last.file());
            offset = last.start();
        }
    }

    @Override public void close() throws IOException { finish(); }
}
