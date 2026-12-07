package io.glassreader.store;

import static io.glassreader.store.Models.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Library {
    private static final Logger LOG = LoggerFactory.getLogger(Library.class);
    private final Path root;
    private final String url;

    public Library(Path root) throws IOException, SQLException {
        this.root = root.toAbsolutePath();
        Files.createDirectories(this.root.resolve("books"));
        url = "jdbc:sqlite:" + this.root.resolve("reader.db");
        try (var connection = connect(); var ddl = connection.createStatement()) {
            ddl.execute("PRAGMA journal_mode=WAL");
            ddl.execute("""
                CREATE TABLE IF NOT EXISTS books (
                    id TEXT PRIMARY KEY, title TEXT NOT NULL, author TEXT NOT NULL, format TEXT NOT NULL,
                    original TEXT NOT NULL, length INTEGER NOT NULL, chapter_count INTEGER NOT NULL, imported INTEGER NOT NULL
                )
                """);
            ddl.execute("""
                CREATE TABLE IF NOT EXISTS chapters (
                    id TEXT PRIMARY KEY, book_id TEXT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
                    ordinal INTEGER NOT NULL, title TEXT NOT NULL, file TEXT NOT NULL,
                    length INTEGER NOT NULL, start_offset INTEGER NOT NULL
                )
                """);
            ddl.execute("CREATE INDEX IF NOT EXISTS chapter_order ON chapters(book_id, ordinal)");
            ddl.execute("""
                CREATE TABLE IF NOT EXISTS reading_progress (
                    book_id TEXT PRIMARY KEY REFERENCES books(id) ON DELETE CASCADE,
                    chapter_id TEXT NOT NULL REFERENCES chapters(id) ON DELETE CASCADE, offset INTEGER NOT NULL,
                    progress REAL NOT NULL, last_read INTEGER NOT NULL
                )
                """);
            ddl.execute("CREATE TABLE IF NOT EXISTS reader_settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)");
        }
    }

    private Connection connect() throws SQLException {
        var connection = DriverManager.getConnection(url);
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=5000");
            return connection;
        } catch (SQLException failure) {
            connection.close();
            throw failure;
        }
    }

    public Path newBookDirectory(String id) throws IOException {
        return Files.createDirectory(root.resolve("books").resolve(id));
    }

    public void insert(Book book, List<Chapter> chapters) throws SQLException {
        transaction(connection -> {
            try (var statement = connection.prepareStatement("INSERT INTO books VALUES(?,?,?,?,?,?,?,?)")) {
                statement.setString(1, book.id());
                statement.setString(2, book.title());
                statement.setString(3, book.author());
                statement.setString(4, book.format());
                statement.setString(5, relative(book.original()));
                statement.setLong(6, book.length());
                statement.setInt(7, chapters.size());
                statement.setLong(8, book.imported());
                statement.executeUpdate();
            }
            try (var statement = connection.prepareStatement("INSERT INTO chapters VALUES(?,?,?,?,?,?,?)")) {
                for (int ordinal = 0; ordinal < chapters.size(); ordinal++) {
                    bindChapter(statement, book.id(), chapters.get(ordinal), ordinal);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            return null;
        });
    }

    private void bindChapter(PreparedStatement statement, String bookId, Chapter chapter, int ordinal) throws SQLException {
        statement.setString(1, chapter.id());
        statement.setString(2, bookId);
        statement.setInt(3, ordinal);
        statement.setString(4, chapter.title());
        statement.setString(5, relative(chapter.file()));
        statement.setInt(6, chapter.length());
        statement.setLong(7, chapter.start());
    }

    public List<Book> books() throws SQLException {
        var books = new ArrayList<Book>();
        try (var connection = connect(); var query = connection.createStatement();
             var rows = query.executeQuery("""
                SELECT b.*, COALESCE(p.last_read, 0), COALESCE(p.progress, 0)
                FROM books b LEFT JOIN reading_progress p ON b.id=p.book_id ORDER BY b.imported DESC
                """)) {
            while (rows.next()) books.add(new Book(rows.getString(1), rows.getString(2), rows.getString(3),
                    rows.getString(4), stored(rows.getString(5)), rows.getLong(6), rows.getInt(7),
                    rows.getLong(8), rows.getLong(9), rows.getDouble(10)));
        }
        return books;
    }

    public List<Chapter> chapters(String bookId) throws SQLException {
        try (var connection = connect()) { return chapters(connection, bookId); }
    }

    private List<Chapter> chapters(Connection connection, String bookId) throws SQLException {
        var chapters = new ArrayList<Chapter>();
        try (var query = connection.prepareStatement("""
                SELECT id, title, file, length, start_offset FROM chapters WHERE book_id=? ORDER BY ordinal
                """)) {
            query.setString(1, bookId);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) chapters.add(new Chapter(rows.getString(1), rows.getString(2),
                        stored(rows.getString(3)), rows.getInt(4), rows.getLong(5)));
            }
        }
        return chapters;
    }

    public Optional<Position> position(String bookId) throws SQLException {
        try (var connection = connect();
             var query = connection.prepareStatement("SELECT chapter_id, offset FROM reading_progress WHERE book_id=?")) {
            query.setString(1, bookId);
            try (var result = query.executeQuery()) {
                return result.next() ? Optional.of(new Position(result.getString(1), result.getInt(2))) : Optional.empty();
            }
        }
    }

    public void savePosition(Book book, Chapter chapter, int offset) throws SQLException {
        int safeOffset = Math.max(0, Math.min(offset, chapter.length()));
        try (var connection = connect(); var upsert = connection.prepareStatement("""
                INSERT INTO reading_progress VALUES(?,?,?,?,?)
                ON CONFLICT(book_id) DO UPDATE SET chapter_id=excluded.chapter_id, offset=excluded.offset,
                    progress=excluded.progress, last_read=excluded.last_read
                """)) {
            upsert.setString(1, book.id());
            upsert.setString(2, chapter.id());
            upsert.setInt(3, safeOffset);
            upsert.setDouble(4, (chapter.start() + safeOffset) / (double) Math.max(1, book.length()));
            upsert.setLong(5, System.currentTimeMillis());
            upsert.executeUpdate();
        }
    }

    public Position split(Book book, Chapter chapter, int offset, String title) throws IOException, SQLException {
        if (!"TXT".equals(book.format()) || offset <= 0 || offset >= chapter.length()
                || Character.isLowSurrogate(ChapterText.read(chapter, offset, 1).charAt(0))) {
            throw new IOException("请在 TXT 章节正文中选择有效的分章位置。");
        }
        String rightId = UUID.randomUUID().toString();
        Path left = chapter.file().resolveSibling(UUID.randomUUID() + ".utf16");
        Path right = chapter.file().resolveSibling(rightId + ".utf16");
        boolean committed = false;
        try {
            ChapterText.copy(chapter.file(), left, 0, offset);
            ChapterText.copy(chapter.file(), right, offset, chapter.length() - offset);
            transaction(connection -> {
                var current = chapters(connection, book.id());
                int ordinal = current.indexOf(chapter);
                if (ordinal < 0) throw new SQLException("章节已更改，请重新打开。");
                try (var shift = connection.prepareStatement("UPDATE chapters SET ordinal=ordinal+1 WHERE book_id=? AND ordinal>?");
                     var update = connection.prepareStatement("UPDATE chapters SET file=?, length=? WHERE id=?");
                     var insert = connection.prepareStatement("INSERT INTO chapters VALUES(?,?,?,?,?,?,?)");
                     var count = connection.prepareStatement("UPDATE books SET chapter_count=chapter_count+1 WHERE id=?");
                     var progress = connection.prepareStatement("""
                         UPDATE reading_progress SET chapter_id=?, offset=offset-? WHERE book_id=? AND chapter_id=? AND offset>=?
                         """)) {
                    shift.setString(1, book.id()); shift.setInt(2, ordinal); shift.executeUpdate();
                    update.setString(1, relative(left)); update.setInt(2, offset);
                    update.setString(3, chapter.id()); update.executeUpdate();
                    bindChapter(insert, book.id(), new Chapter(rightId, title, right, chapter.length() - offset,
                            chapter.start() + offset), ordinal + 1);
                    insert.executeUpdate();
                    count.setString(1, book.id()); count.executeUpdate();
                    progress.setString(1, rightId); progress.setInt(2, offset); progress.setString(3, book.id());
                    progress.setString(4, chapter.id()); progress.setInt(5, offset); progress.executeUpdate();
                }
                return null;
            });
            committed = true;
            return new Position(rightId, 0);
        } finally {
            if (committed) removeQuietly(chapter.file());
            else {
                removeQuietly(left);
                removeQuietly(right);
            }
        }
    }

    public void remove(Book book, boolean removeCopy) throws IOException, SQLException {
        try (var connection = connect(); var delete = connection.prepareStatement("DELETE FROM books WHERE id=?")) {
            delete.setString(1, book.id());
            delete.executeUpdate();
        }
        if (removeCopy) removeQuietly(book.original().getParent());
    }

    public java.util.Map<String, String> settings() throws SQLException {
        var values = new java.util.HashMap<String, String>();
        try (var connection = connect(); var query = connection.createStatement();
             var result = query.executeQuery("SELECT name, value FROM reader_settings")) {
            while (result.next()) values.put(result.getString(1), result.getString(2));
        }
        return values;
    }

    public void saveSettings(java.util.Map<String, String> values) throws SQLException {
        transaction(connection -> {
            try (var update = connection.prepareStatement("""
                    INSERT INTO reader_settings VALUES(?,?) ON CONFLICT(name) DO UPDATE SET value=excluded.value
                    """)) {
                for (var entry : values.entrySet()) {
                    update.setString(1, entry.getKey());
                    update.setString(2, entry.getValue());
                    update.addBatch();
                }
                update.executeBatch();
            }
            return null;
        });
    }

    private String relative(Path file) { return root.relativize(file).toString(); }

    private Path stored(String path) throws SQLException {
        Path resolved = root.resolve(path).normalize();
        if (!resolved.startsWith(root.resolve("books"))) throw new SQLException("书库文件路径无效。");
        return resolved;
    }

    private <T> T transaction(Query<T> query) throws SQLException {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                T value = query.run(connection);
                connection.commit();
                return value;
            } catch (SQLException | RuntimeException failure) {
                try { connection.rollback(); } catch (SQLException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
        }
    }

    public static void removeQuietly(Path path) {
        if (!Files.exists(path)) return;
        try (var entries = Files.walk(path)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(entry);
        } catch (IOException failure) {
            LOG.warn("Unable to clean {}", path, failure);
        }
    }

    private interface Query<T> {
        T run(Connection connection) throws SQLException;
    }
}
