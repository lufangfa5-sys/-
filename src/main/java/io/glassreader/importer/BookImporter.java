package io.glassreader.importer;

import static io.glassreader.store.Models.*;

import io.glassreader.store.Library;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Locale;
import java.util.UUID;

public final class BookImporter {
    private final Library library;

    public BookImporter(Library library) { this.library = library; }

    public Book importFile(Path source, Charset encoding) throws IOException, SQLException {
        String filename = source.getFileName().toString();
        int extension = filename.lastIndexOf('.');
        String format = extension < 0 ? "" : filename.substring(extension + 1).toUpperCase(Locale.ROOT);
        if (!format.equals("TXT") && !format.equals("EPUB")) throw new IOException("请选择 TXT 或 EPUB 文件。");
        String id = UUID.randomUUID().toString();
        Path directory = library.newBookDirectory(id);
        boolean committed = false;
        try {
            Path original = Files.copy(source, directory.resolve("original." + format.toLowerCase(Locale.ROOT)));
            String title = filename.substring(0, extension);
            String author = "";
            try (var output = new BookWriter(directory.resolve("chapters"))) {
                if (format.equals("TXT")) {
                    Charset detected = encoding == null ? TxtParser.detect(original) : encoding;
                    try { TxtParser.parse(original, detected, output); }
                    catch (CharacterCodingException failure) {
                        throw new IOException("无法用 " + detected.displayName() + " 读取此文件，请重新导入并选择编码。", failure);
                    }
                } else {
                    EpubParser.Metadata metadata = EpubParser.parse(original, output);
                    if (!metadata.title().isBlank()) title = metadata.title();
                    author = metadata.author();
                }
                var chapters = output.chapters();
                if (chapters.isEmpty()) throw new IOException("文件中没有可阅读的正文。");
                long length = chapters.stream().mapToLong(Chapter::length).sum();
                Book book = new Book(id, title, author, format, original, length, chapters.size(),
                        System.currentTimeMillis(), 0, 0);
                library.insert(book, chapters);
                committed = true;
                return book;
            }
        } finally {
            if (!committed) Library.removeQuietly(directory);
        }
    }
}
