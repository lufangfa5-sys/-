package io.glassreader.store;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class ChapterText {
    private ChapterText() {}

    // Text is stored as UTF-16BE without a BOM. Offsets can be sought without decoding a whole chapter.
    public static String read(Models.Chapter chapter, int offset, int limit) throws IOException {
        int count = Math.min(chapter.length() - offset, limit);
        if (count <= 0) return "";
        try (FileChannel channel = FileChannel.open(chapter.file())) {
            channel.position(offset * 2L);
            ByteBuffer bytes = ByteBuffer.allocate(count * 2);
            while (bytes.hasRemaining()) {
                if (channel.read(bytes) == -1) throw new EOFException(chapter.file().toString());
            }
            bytes.flip();
            StringBuilder result = new StringBuilder(count);
            while (bytes.hasRemaining()) result.append(bytes.getChar());
            return result.toString();
        }
    }

    static void copy(Path chapter, Path destination, int offset, int length) throws IOException {
        try (FileChannel input = FileChannel.open(chapter);
             FileChannel output = FileChannel.open(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            long position = offset * 2L;
            long remaining = length * 2L;
            while (remaining > 0) {
                long copied = input.transferTo(position, remaining, output);
                if (copied == 0) throw new EOFException(chapter.toString());
                position += copied;
                remaining -= copied;
            }
        }
    }

    public static java.io.Writer writer(Path path) throws IOException {
        return Files.newBufferedWriter(path, StandardCharsets.UTF_16BE, StandardOpenOption.CREATE_NEW);
    }
}
