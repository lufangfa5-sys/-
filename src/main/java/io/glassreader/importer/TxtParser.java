package io.glassreader.importer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.mozilla.universalchardet.UniversalDetector;

public final class TxtParser {
    public static final List<String> ENCODINGS = List.of("UTF-8", "GB18030", "GBK", "GB2312", "UTF-16LE", "UTF-16BE", "Big5");
    private static final Pattern HEADING = Pattern.compile(
            "^(?:第[〇零一二三四五六七八九十百千万两廿壹贰叁肆伍陆柒捌玖拾0-9０-９]+[章节卷篇部回集].*"
            + "|(?:序章|楔子|序言|尾声|后记|终章|番外)(?:$|[\\s　：:·].*)"
            + "|(?:chapter|volume|part)\\s+(?:\\d+|[ivxlcdm]+)(?:$|[\\s.：:–—-].*))$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final int BUFFER = 8192;
    private static final int SECTION = 32000;

    private TxtParser() {}

    public static Charset detect(Path path) throws IOException {
        byte[] sample;
        try (var input = Files.newInputStream(path)) { sample = input.readNBytes(65536); }
        if (prefix(sample, 0xFF, 0xFE)) return StandardCharsets.UTF_16LE;
        if (prefix(sample, 0xFE, 0xFF)) return StandardCharsets.UTF_16BE;
        if (prefix(sample, 0xEF, 0xBB, 0xBF)) return StandardCharsets.UTF_8;
        int evenZero = 0;
        int oddZero = 0;
        for (int i = 0; i + 1 < sample.length; i += 2) {
            if (sample[i] == 0) evenZero++;
            if (sample[i + 1] == 0) oddZero++;
        }
        int threshold = Math.max(2, sample.length / 30);
        if (oddZero >= threshold && oddZero > evenZero * 3) return StandardCharsets.UTF_16LE;
        if (evenZero >= threshold && evenZero > oddZero * 3) return StandardCharsets.UTF_16BE;
        var utf8 = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(sample),
                CharBuffer.allocate(sample.length), sample.length < 65536);
        if (!utf8.isError()) return StandardCharsets.UTF_8;
        var detector = new UniversalDetector();
        detector.handleData(sample);
        detector.dataEnd();
        String detected = detector.getDetectedCharset();
        if (detected != null && ENCODINGS.contains(detected)) return Charset.forName(detected);
        return Charset.forName("GB18030");
    }

    public static String preview(Path path, Charset encoding) throws IOException {
        try (var reader = reader(path, encoding, false)) {
            char[] chars = new char[1200];
            int count = reader.read(chars);
            return count < 0 ? "" : new String(chars, 0, count);
        }
    }

    static void parse(Path path, Charset encoding, BookWriter output) throws IOException {
        int section = 1;
        output.begin("正文 " + section);
        boolean foundHeading = false;
        boolean continuation = false;
        boolean previousCr = false;
        var line = new StringBuilder(BUFFER + 2);
        try (var input = reader(path, encoding, true)) {
            char[] buffer = new char[BUFFER];
            int count;
            while ((count = input.read(buffer)) != -1) {
                for (int i = 0; i < count; i++) {
                    char ch = buffer[i];
                    if (ch == '\n' && previousCr) {
                        previousCr = false;
                        continue;
                    }
                    previousCr = ch == '\r';
                    boolean lineEnd = ch == '\r' || ch == '\n';
                    if (!lineEnd) line.append(ch);
                    if (!lineEnd && (line.length() < BUFFER || Character.isHighSurrogate(ch))) continue;
                    String text = line.toString();
                    boolean heading = lineEnd && !continuation && isHeading(text);
                    if (heading) {
                        output.begin(text.strip());
                        foundHeading = true;
                    } else if (!foundHeading && output.length() >= SECTION) {
                        output.begin("正文 " + ++section);
                    }
                    output.append(lineEnd ? text + "\n" : text);
                    continuation = !lineEnd;
                    line.setLength(0);
                }
            }
        }
        if (!line.isEmpty()) {
            String text = line.toString();
            if (!continuation && isHeading(text)) output.begin(text.strip());
            else if (!foundHeading && output.length() >= SECTION) output.begin("正文 " + ++section);
            output.append(text);
        }
        output.finish();
    }

    private static boolean isHeading(String line) {
        return line.length() <= 100 && HEADING.matcher(line.strip()).matches();
    }

    private static boolean prefix(byte[] sample, int... magic) {
        if (sample.length < magic.length) return false;
        for (int index = 0; index < magic.length; index++) {
            if (Byte.toUnsignedInt(sample[index]) != magic[index]) return false;
        }
        return true;
    }

    private static BufferedReader reader(Path path, Charset encoding, boolean strict) throws IOException {
        var input = new PushbackInputStream(Files.newInputStream(path), 3);
        try {
            byte[] leading = input.readNBytes(3);
            int skip = 0;
            if (encoding.equals(StandardCharsets.UTF_8) && prefix(leading, 0xEF, 0xBB, 0xBF)) skip = 3;
            if (encoding.equals(StandardCharsets.UTF_16LE) && prefix(leading, 0xFF, 0xFE)) skip = 2;
            if (encoding.equals(StandardCharsets.UTF_16BE) && prefix(leading, 0xFE, 0xFF)) skip = 2;
            input.unread(leading, skip, leading.length - skip);
            return new BufferedReader(strict ? new InputStreamReader(input, encoding.newDecoder())
                    : new InputStreamReader(input, encoding));
        } catch (IOException | RuntimeException failure) {
            input.close();
            throw failure;
        }
    }
}
