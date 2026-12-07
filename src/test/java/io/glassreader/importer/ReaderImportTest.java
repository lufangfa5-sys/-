package io.glassreader.importer;

import static org.junit.jupiter.api.Assertions.*;

import io.glassreader.store.ChapterText;
import io.glassreader.store.Library;
import io.glassreader.store.Models.Chapter;
import io.glassreader.store.Models.Position;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReaderImportTest {
    @TempDir Path temp;

    @Test void importsChineseEncodingsAndNormalizesLineEndings() throws Exception {
        var library = new Library(temp.resolve("library"));
        String text = "第一卷 风雪\r\n山间忽然亮了起来。\r\n第002章 下山\r夜里没有风。\nChapter 3\nRoad.";
        for (String name : List.of("UTF-8", "GBK", "GB2312", "UTF-16", "UTF-16LE", "UTF-16BE")) {
            Path source = temp.resolve(name + ".txt");
            Files.writeString(source, text, Charset.forName(name));
            Charset override = name.equals("UTF-16LE") || name.equals("UTF-16BE") ? Charset.forName(name) : null;
            var book = new BookImporter(library).importFile(source, override);
            var chapters = library.chapters(book.id());
            assertEquals(List.of("第一卷 风雪", "第002章 下山", "Chapter 3"),
                    chapters.stream().map(Chapter::title).toList(), name);
            assertEquals("第002章 下山\n夜里没有风。\n", ChapterText.read(chapters.get(1), 0, 100), name);
            assertEquals(-1, Files.mismatch(source, book.original()), name);
        }
    }

    @Test void preservesSourceAndReopensSplitProgressAndSettings() throws Exception {
        Path data = temp.resolve("library");
        var library = new Library(data);
        Path source = temp.resolve("book.txt");
        Files.writeString(source, "第一章\n甲😀乙\n第二章\n丙丁");
        var book = new BookImporter(library).importFile(source, null);
        var chapter = library.chapters(book.id()).get(0);
        library.savePosition(book, chapter, 7);
        library.saveSettings(Map.of("paperOpacity", "0.37"));
        assertThrows(IOException.class, () -> library.split(book, chapter, 6, "拆错"));
        var split = library.split(book, chapter, 5, "手动分章");
        var reopened = new Library(data);
        assertEquals(new Position(split.chapterId(), 2), reopened.position(book.id()).orElseThrow());
        assertEquals("0.37", reopened.settings().get("paperOpacity"));
        var chapters = reopened.chapters(book.id());
        assertEquals(List.of("第一章", "手动分章", "第二章"), chapters.stream().map(Chapter::title).toList());
        assertEquals("😀乙\n", ChapterText.read(chapters.get(1), 0, 100));
        assertEquals(5, chapters.get(1).start());
        assertEquals(3, reopened.books().get(0).chapterCount());
        reopened.remove(book, false);
        assertTrue(reopened.books().isEmpty());
        assertTrue(Files.exists(book.original()));
        var second = new BookImporter(reopened).importFile(source, null);
        reopened.remove(second, true);
        assertFalse(Files.exists(second.original()));
        assertTrue(Files.exists(source));
    }

    @Test void failedDecodeLeavesNoRecordOrPartialCopy() throws Exception {
        Path data = temp.resolve("library");
        var library = new Library(data);
        Path source = temp.resolve("bad.txt");
        Files.write(source, new byte[]{(byte) 0xff, (byte) 0xa2});
        assertThrows(IOException.class, () -> new BookImporter(library).importFile(source, StandardCharsets.UTF_8));
        assertTrue(library.books().isEmpty());
        try (var entries = Files.list(data.resolve("books"))) {
            assertEquals(0, entries.count());
        }
    }

    @Test void usesEpub3NavigationAndSpineWithFragmentChaptersAndHtmlEntities() throws Exception {
        var library = new Library(temp.resolve("library"));
        Path source = temp.resolve("epub3.epub");
        try (var zip = new ZipOutputStream(Files.newOutputStream(source))) {
            base(zip, "<item id='nav' href='nav.xhtml' properties='nav' media-type='application/xhtml+xml'/>",
                    "<itemref idref='cover' linear='no'/><itemref idref='b'/><itemref idref='a'/>", "");
            entry(zip, "OPS/nav.xhtml", """
                <html><body><nav epub:type='toc'><ol><li><a href='chapter%20a.xhtml'>末章</a></li>
                <li><a href='b.xhtml#start'>初章</a><ol><li><a href='b.xhtml#middle'>中章</a></li></ol></li>
                </ol></nav></body></html>
                """);
            entry(zip, "OPS/b.xhtml", """
                <html xmlns='http://www.w3.org/1999/xhtml'><body>
                <h1 id='start'>雪夜</h1><p>甲&nbsp;乙<script>删除这段</script><br>丙</p>
                <h1 id='middle'>中段</h1><p hidden='hidden'>隐文</p><p>留下内容📖</p></body></html>
                """);
            entry(zip, "OPS/chapter a.xhtml", "<html><body><p>最后的正文。</p></body></html>");
        }
        var book = new BookImporter(library).importFile(source, null);
        assertEquals("长篇小说", book.title());
        assertEquals("作者甲", book.author());
        var chapters = library.chapters(book.id());
        assertEquals(List.of("初章", "中章", "末章"), chapters.stream().map(Chapter::title).toList());
        assertEquals("雪夜\n\n甲 乙\n丙", ChapterText.read(chapters.get(0), 0, 100));
        assertEquals("中段\n\n留下内容📖", ChapterText.read(chapters.get(1), 0, 100));
        assertEquals("最后的正文。", ChapterText.read(chapters.get(2), 0, 100));
    }

    @Test void readsEpub2NestedNcx() throws Exception {
        Path source = temp.resolve("epub2.epub");
        try (var zip = new ZipOutputStream(Files.newOutputStream(source))) {
            base(zip, "<item id='ncx' href='toc.ncx' media-type='application/x-dtbncx+xml'/>",
                    "<itemref idref='a'/><itemref idref='b'/>", "toc='ncx'");
            entry(zip, "OPS/toc.ncx", """
                <ncx xmlns='http://www.daisy.org/z3986/2005/ncx/'><navMap>
                <navPoint><navLabel><text>卷一</text></navLabel><content src='chapter%20a.xhtml'/>
                <navPoint><navLabel><text>卷二</text></navLabel><content src='b.xhtml'/></navPoint>
                </navPoint></navMap></ncx>
                """);
            entry(zip, "OPS/chapter a.xhtml", "<html><body><p>卷一正文</p></body></html>");
            entry(zip, "OPS/b.xhtml", "<html><body><p>卷二正文</p></body></html>");
        }
        var library = new Library(temp.resolve("library"));
        var book = new BookImporter(library).importFile(source, null);
        assertEquals(List.of("卷一", "卷二"), library.chapters(book.id()).stream().map(Chapter::title).toList());
    }

    @Test void importsUpToTwentyMillionCharactersWithBoundedReading() throws Exception {
        var library = new Library(temp.resolve("library"));
        var importer = new BookImporter(library);
        String paragraph = "春".repeat(10_000);
        for (int size : new int[]{1, 5, 10, 20}) {
            int length = size * 1_000_000;
            Path txt = temp.resolve("large.txt");
            try (var out = Files.newBufferedWriter(txt)) {
                for (int i = 0; i < length / paragraph.length(); i++) out.write(paragraph);
            }
            long start = System.nanoTime();
            var text = importer.importFile(txt, null);
            long txtMs = (System.nanoTime() - start) / 1_000_000;
            assertEquals(length, text.length());
            assertTrue(text.chapterCount() > 1);
            library.remove(text, true);
            Files.delete(txt);

            Path epub = temp.resolve("large.epub");
            try (var zip = new ZipOutputStream(Files.newOutputStream(epub))) {
                base(zip, "", "<itemref idref='b'/>", "");
                zip.putNextEntry(new ZipEntry("OPS/b.xhtml"));
                var out = new OutputStreamWriter(zip, StandardCharsets.UTF_8);
                out.write("<html xmlns='http://www.w3.org/1999/xhtml'><body><p>");
                for (int i = 0; i < length / paragraph.length(); i++) out.write(paragraph);
                out.write("</p></body></html>");
                out.flush();
                zip.closeEntry();
            }
            start = System.nanoTime();
            var html = importer.importFile(epub, null);
            long epubMs = (System.nanoTime() - start) / 1_000_000;
            assertEquals(length, html.length());
            var chapters = library.chapters(html.id());
            assertEquals(1, chapters.size());
            assertEquals("春".repeat(15), ChapterText.read(chapters.get(0), length - 15, 20));
            library.remove(html, true);
            Files.delete(epub);
            System.out.printf("%d million characters: TXT %d ms, EPUB %d ms%n", size, txtMs, epubMs);
        }
    }

    private static void base(ZipOutputStream zip, String extraItems, String spine, String attrs) throws IOException {
        entry(zip, "META-INF/container.xml", """
            <container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'>
            <rootfiles><rootfile full-path='OPS/book.opf'/></rootfiles></container>
            """);
        entry(zip, "OPS/book.opf", """
            <package xmlns='http://www.idpf.org/2007/opf' xmlns:dc='http://purl.org/dc/elements/1.1/'>
            <metadata><dc:title>长篇小说</dc:title><dc:creator>作者甲</dc:creator></metadata><manifest>
            <item id='a' href='chapter%%20a.xhtml' media-type='application/xhtml+xml'/>
            <item id='b' href='b.xhtml' media-type='application/xhtml+xml'/>
            <item id='cover' href='cover.xhtml' media-type='application/xhtml+xml'/>
            %s</manifest><spine %s>%s</spine></package>
            """.formatted(extraItems, attrs, spine));
    }

    private static void entry(ZipOutputStream zip, String path, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
