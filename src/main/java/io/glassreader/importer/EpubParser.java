package io.glassreader.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.select.NodeVisitor;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

final class EpubParser {
    private static final int XML_LIMIT = 8 * 1024 * 1024;
    private static final int HTML_LIMIT = 32 * 1024 * 1024;
    private static final Set<String> BLOCKS = Set.of("p", "div", "section", "article", "li", "blockquote",
            "h1", "h2", "h3", "h4", "h5", "h6", "pre", "figcaption", "hr");
    private static final Set<String> IGNORED = Set.of("script", "style", "head", "svg", "math",
            "audio", "video", "iframe", "object", "noscript", "template");

    record Metadata(String title, String author) {}
    private record Href(String path, String fragment) {}
    private record Item(Href href, String type, String properties) {}

    private EpubParser() {}

    static Metadata parse(Path file, BookWriter output) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            Document container = metadata(zip, "META-INF/container.xml", Parser.xmlParser());
            Element rootfile = container.selectFirst("rootfile[full-path]");
            if (rootfile == null) throw new IOException("EPUB 缺少 OPF 文件索引。");
            String opfPath = rootfile.attr("full-path");
            Document opf = metadata(zip, opfPath, Parser.xmlParser());
            var items = new LinkedHashMap<String, Item>();
            for (Element item : opf.select("manifest > item[id][href]")) {
                Href href = resolve(opfPath, item.attr("href"));
                if (href != null) items.put(item.id(), new Item(href, item.attr("media-type"), item.attr("properties")));
            }
            var titles = new LinkedHashMap<Href, String>();
            for (Item item : items.values()) {
                if (java.util.Arrays.asList(item.properties().split("\\s+")).contains("nav")) {
                    readNavigation(zip, item.href().path(), titles);
                    break;
                }
            }
            Element spine = opf.selectFirst("spine");
            if (spine == null) throw new IOException("EPUB 缺少阅读顺序。");
            if (titles.isEmpty()) {
                Item ncx = items.get(spine.attr("toc"));
                if (ncx == null) ncx = items.values().stream()
                        .filter(item -> item.type().equals("application/x-dtbncx+xml")).findFirst().orElse(null);
                if (ncx != null) readNcx(zip, ncx.href().path(), titles);
            }
            var ordered = new ArrayList<String>();
            for (Element ref : spine.select("itemref[idref]")) {
                Item item = items.get(ref.attr("idref"));
                if (item != null && item.type().contains("html") && !ref.attr("linear").equals("no")) {
                    ordered.add(item.href().path());
                }
            }
            if (ordered.isEmpty()) throw new IOException("EPUB 阅读顺序中没有 XHTML 正文。");
            Map<String, Map<String, String>> navigation = new HashMap<>();
            for (var entry : titles.entrySet()) {
                Href href = entry.getKey();
                navigation.computeIfAbsent(href.path(), unused -> new LinkedHashMap<>())
                        .put(href.fragment(), entry.getValue());
            }
            int index = 0;
            for (String path : ordered) {
                var fragments = navigation.getOrDefault(path, Map.of());
                String title = fragments.get("");
                if (title == null) title = fragments.values().stream().findFirst().orElse("章节 " + (index + 1));
                index++;
                parseContent(zip, path, title, fragments, output);
            }
            return new Metadata(metaValue(opf, "title"), metaValue(opf, "creator"));
        }
    }

    private static String metaValue(Document opf, String name) {
        Element element = opf.selectFirst("metadata > *|" + name);
        return element == null ? "" : element.text();
    }

    private static void readNavigation(ZipFile zip, String path, Map<Href, String> titles) throws IOException {
        if (zip.getEntry(path) == null) return;
        var doc = metadata(zip, path, Parser.htmlParser());
        for (Element nav : doc.select("nav")) {
            if (!nav.attr("epub:type").contains("toc") && !nav.attr("role").equals("doc-toc")) continue;
            for (Element link : nav.select("a[href]")) addLink(titles, path, link.attr("href"), link.text());
            return;
        }
    }

    private static void readNcx(ZipFile zip, String path, Map<Href, String> titles) throws IOException {
        if (zip.getEntry(path) == null) return;
        var doc = metadata(zip, path, Parser.xmlParser());
        for (Element point : doc.select("navPoint")) {
            Element content = point.selectFirst(":root > content[src]");
            Element label = point.selectFirst(":root > navLabel");
            if (content != null && label != null) addLink(titles, path, content.attr("src"), label.text());
        }
    }

    private static void addLink(Map<Href, String> titles, String base, String link, String title) {
        Href href = resolve(base, link);
        if (href != null && !title.isBlank()) titles.putIfAbsent(href, title);
    }

    private static Href resolve(String base, String link) {
        try {
            URI reference = new URI(link.replace(" ", "%20"));
            if (reference.isAbsolute() || reference.getRawAuthority() != null) return null;
            URI current = new URI(null, null, "/" + base, null);
            URI target = current.resolve(reference).normalize();
            String path = target.getPath();
            if (path == null || path.contains("/../") || !path.startsWith("/")) return null;
            return new Href(path.substring(1), target.getFragment() == null ? "" : target.getFragment());
        } catch (URISyntaxException failure) {
            return null;
        }
    }

    private static Document metadata(ZipFile zip, String path, Parser parser) throws IOException {
        byte[] bytes = bounded(zip, path, XML_LIMIT);
        return Jsoup.parse(new java.io.ByteArrayInputStream(bytes), null, "", parser);
    }

    private static byte[] bounded(ZipFile zip, String path, int limit) throws IOException {
        try (var stream = open(zip, path)) {
            byte[] data = stream.readNBytes(limit + 1);
            if (data.length > limit) throw new IOException("EPUB 文档超出兼容解析上限：" + path);
            return data;
        }
    }

    private static InputStream open(ZipFile zip, String path) throws IOException {
        var entry = zip.getEntry(path);
        if (entry == null || entry.isDirectory()) throw new IOException("EPUB 缺少文件：" + path);
        return zip.getInputStream(entry);
    }

    private static void parseContent(ZipFile zip, String path, String title, Map<String, String> fragments,
                                     BookWriter output) throws IOException {
        int checkpoint = output.checkpoint();
        output.begin(title);
        var text = new Content(output, fragments, title);
        try (var stream = open(zip, path)) {
            var factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            var handler = new ContentHandler(text);
            var reader = factory.newSAXParser().getXMLReader();
            reader.setContentHandler(handler);
            reader.setErrorHandler(handler);
            reader.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            reader.parse(new InputSource(stream));
            if (!handler.foundBody) throw new SAXException("Missing body");
        } catch (ParserConfigurationException | SAXException invalidXhtml) {
            if (invalidXhtml.getCause() instanceof IOException failure) throw failure;
            output.rollback(checkpoint);
            var bytes = bounded(zip, path, HTML_LIMIT);
            var doc = Jsoup.parse(new java.io.ByteArrayInputStream(bytes), null, "", Parser.htmlParser());
            output.begin(title);
            var fallback = new Content(output, fragments, title);
            try {
                doc.body().traverse(new NodeVisitor() {
                    @Override public void head(Node node, int depth) {
                        try {
                            if (node instanceof Element element) fallback.start(element.normalName(), element.id(), element.hasAttr("hidden"));
                            if (node instanceof TextNode raw) fallback.text(raw.getWholeText());
                        } catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
                    }

                    @Override public void tail(Node node, int depth) {
                        if (node instanceof Element element) fallback.end(element.normalName());
                    }
                });
            } catch (java.io.UncheckedIOException failure) {
                throw failure.getCause();
            }
        }
        output.finish();
    }

    private static final class ContentHandler extends DefaultHandler {
        private final Content content;
        private boolean foundBody;
        private boolean body;

        ContentHandler(Content content) { this.content = content; }

        @Override public void startElement(String uri, String name, String qName, Attributes attrs) throws SAXException {
            String tag = name.toLowerCase(Locale.ROOT);
            if (tag.equals("body")) {
                foundBody = true;
                body = true;
            }
            if (body) {
                String id = attrs.getValue("id");
                if (id == null) id = attrs.getValue(XMLConstants.XML_NS_URI, "id");
                if (id == null) id = attrs.getValue("name");
                try { content.start(tag, id, attrs.getValue("hidden") != null); }
                catch (IOException failure) { throw new SAXException(failure); }
            }
        }

        @Override public void endElement(String uri, String name, String qName) {
            if (body) content.end(name.toLowerCase(Locale.ROOT));
            if (name.equalsIgnoreCase("body")) body = false;
        }

        @Override public void characters(char[] chars, int start, int length) throws SAXException {
            if (body) {
                try { content.text(new String(chars, start, length)); }
                catch (IOException failure) { throw new SAXException(failure); }
            }
        }

        @Override public void skippedEntity(String name) throws SAXException {
            if (body) throw new SAXException("Unresolved HTML entity: " + name);
        }
    }

    private static final class Content {
        private final BookWriter output;
        private final Map<String, String> fragments;
        private String title;
        private String nextTitle;
        private int ignored;
        private int pendingBreak;
        private boolean pendingSpace;

        Content(BookWriter output, Map<String, String> fragments, String title) {
            this.output = output;
            this.fragments = fragments;
            this.title = title;
        }

        void start(String tag, String id, boolean hidden) throws IOException {
            if (ignored > 0 || IGNORED.contains(tag) || hidden) {
                ignored++;
                return;
            }
            String label = id == null ? null : fragments.get(id);
            if (label != null && (output.length() == 0 || !label.equals(title))) {
                nextTitle = label;
                pendingBreak = 0;
                pendingSpace = false;
            }
            if (BLOCKS.contains(tag)) paragraph();
            else if (tag.equals("br")) pendingBreak = Math.min(2, pendingBreak + 1);
        }

        void end(String tag) {
            if (ignored > 0) {
                ignored--;
                return;
            }
            if (BLOCKS.contains(tag)) paragraph();
        }

        void paragraph() {
            pendingSpace = false;
            pendingBreak = 2;
        }

        void text(String raw) throws IOException {
            if (ignored > 0) return;
            var cleaned = new StringBuilder(raw.length());
            for (int i = 0; i < raw.length(); i++) {
                char ch = raw.charAt(i);
                if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '\u00a0') {
                    pendingSpace = true;
                    continue;
                }
                if (nextTitle != null) {
                    output.begin(nextTitle);
                    title = nextTitle;
                    nextTitle = null;
                }
                if (output.length() > 0 || !cleaned.isEmpty()) {
                    if (pendingBreak > 0) cleaned.append("\n".repeat(pendingBreak));
                    else if (pendingSpace) cleaned.append(' ');
                }
                pendingBreak = 0;
                pendingSpace = false;
                cleaned.append(ch);
            }
            output.append(cleaned.toString());
        }
    }
}
