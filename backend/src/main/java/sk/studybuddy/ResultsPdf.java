package sk.studybuddy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static sk.studybuddy.Domain.*;

@Component
class ResultsPdf {
    private static final long LAYOUT_LIMIT = 20L * 1024 * 1024;
    private static final float OPACITY = .27f;
    private final OfficePdfConverter converter;

    ResultsPdf(OfficePdfConverter converter) {
        this.converter = converter;
    }

    record Export(byte[] bytes, int unmatched) {}

    Export create(Material material, Map<String, Integer> points, Path original, MultipartFile layout) throws IOException {
        var marks = sourceMarks(material, points);
        boolean office = material.type() != MaterialType.PDF;
        if (layout != null && (!office || layout.isEmpty() || layout.getSize() > LAYOUT_LIMIT)) {
            throw invalid("Vyber neprázdny PDF export Wordu alebo PowerPointu do 20 MB.");
        }
        Path work = office ? Files.createTempDirectory("studybuddy-export-") : null;
        try {
            Path input = original;
            if (layout != null) {
                input = work.resolve("layout.pdf");
                layout.transferTo(input);
            } else if (office) {
                try (var bundledLayout = DemoData.exportLayout(material)) {
                    if (bundledLayout == null) {
                        input = converter.convert(original, material.type(), work);
                    } else {
                        input = work.resolve("layout.pdf");
                        Files.copy(bundledLayout, input);
                    }
                } catch (IOException failure) {
                    throw invalid("Automatický prevod do PDF sa nepodaril. Prilož PDF export pôvodného súboru.");
                }
            }
            try (PDDocument pdf = open(input)) {
                int unmatched = material.type() == MaterialType.WORD
                        ? markParagraphs(pdf, material.content().sources(), marks)
                        : markPages(pdf, material.content().sources(), marks, material.type());
                var output = new ByteArrayOutputStream();
                pdf.save(output);
                return new Export(output.toByteArray(), unmatched);
            }
        } finally {
            if (work != null) FileSystemUtils.deleteRecursively(work.toFile());
        }
    }

    private Map<String, Mark> sourceMarks(Material material, Map<String, Integer> points) {
        var marks = new HashMap<String, Mark>();
        for (Topic topic : material.content().topics()) {
            for (Subtopic subtopic : topic.subtopics()) {
                for (Question question : subtopic.questions()) {
                    Integer score = points.get(question.id());
                    if (score == null) throw incomplete();
                    var mark = Mark.fromScore(score);
                    question.sourceIds().forEach(sourceId -> marks.merge(sourceId, mark, Mark::merge));
                }
            }
        }
        if (marks.isEmpty()) throw incomplete();
        return marks;
    }

    private PDDocument open(Path path) {
        try {
            return Loader.loadPDF(path.toFile());
        } catch (IOException failure) {
            throw invalid("PDF sa nepodarilo otvoriť. Použi platný PDF súbor bez hesla.");
        }
    }

    private int markPages(PDDocument pdf, List<Source> sources, Map<String, Mark> marks, MaterialType type) throws IOException {
        int pages = sources.getLast().position();
        if (pages != pdf.getNumberOfPages()) {
            throw invalid(type == MaterialType.PRESENTATION
                    ? "Prilož PDF so všetkými snímkami z pôvodnej prezentácie, po jednej snímke na stranu."
                    : "Počet strán PDF sa líši od spracovaného podkladu.");
        }
        var pageMarks = new HashMap<Integer, Mark>();
        for (Source source : sources) {
            Mark mark = marks.get(source.id());
            if (mark != null) pageMarks.merge(source.position() - 1, mark, Mark::merge);
        }
        for (var entry : pageMarks.entrySet()) {
            var page = pdf.getPage(entry.getKey());
            var box = page.getCropBox();
            try (var stream = overlay(pdf, page, false)) {
                stream.setNonStrokingColor(entry.getValue().color);
                stream.addRect(box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight());
                stream.fill();
            }
        }
        return 0;
    }

    private int markParagraphs(PDDocument pdf, List<Source> sources, Map<String, Mark> marks) throws IOException {
        var text = new PdfText(pdf);
        var keys = sources.stream().map(source -> normalized(source.text())).toList();
        var starts = new int[keys.size()];
        Arrays.fill(starts, -1);
        var nextAnchor = new int[keys.size()];
        int boundary = text.length();
        // Unique paragraphs anchor repeated text such as headings or captions.
        for (int i = keys.size() - 1; i >= 0; i--) {
            String key = keys.get(i);
            nextAnchor[i] = boundary;
            int first = text.find(key, 0, text.length());
            if (first >= 0 && text.find(key, first + 1, text.length()) < 0) {
                starts[i] = first;
                boundary = first;
            }
        }

        var bands = new HashMap<Integer, List<Band>>();
        int lastEnd = 0;
        int unmatched = 0;
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            int start = starts[i];
            if (start < 0) {
                start = text.find(key, lastEnd, nextAnchor[i]);
                if (start >= 0 && text.find(key, start + 1, nextAnchor[i]) >= 0) start = -1;
            }
            Mark mark = marks.get(sources.get(i).id());
            if (start >= 0) {
                lastEnd = start + key.length();
                if (mark != null) text.addBands(start, lastEnd, mark, bands);
            } else if (mark != null) {
                unmatched++;
            }
        }
        if (bands.isEmpty()) {
            throw invalid("V PDF sa nenašli hodnotené odseky. Exportuj pôvodný Word do PDF s označiteľným textom.");
        }
        for (var entry : bands.entrySet()) {
            try (var stream = overlay(pdf, pdf.getPage(entry.getKey()), true)) {
                for (Band band : entry.getValue()) band.draw(stream);
            }
        }
        return unmatched;
    }

    private PDPageContentStream overlay(PDDocument pdf, PDPage page, boolean text) throws IOException {
        var stream = new PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true);
        var style = new PDExtendedGraphicsState();
        style.setNonStrokingAlphaConstant(OPACITY);
        if (text) style.setBlendMode(BlendMode.MULTIPLY);
        stream.setGraphicsStateParameters(style);
        return stream;
    }

    private static String normalized(String text) {
        var normalized = Normalizer.normalize(text, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        var result = new StringBuilder(normalized.length());
        normalized.codePoints().filter(code -> Character.isLetterOrDigit(code) || "<=>≤≥".indexOf(code) >= 0)
                .forEach(result::appendCodePoint);
        return result.toString();
    }

    private ResponseStatusException incomplete() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Na export PDF najprv zodpovedz všetky otázky z podkladu.");
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private enum Mark {
        CORRECT(new Color(34, 197, 94)), PARTIAL(new Color(250, 204, 21)), WRONG(new Color(239, 68, 68));

        final Color color;

        Mark(Color color) { this.color = color; }

        static Mark fromScore(int halfPoints) {
            return switch (halfPoints) {
                case 2 -> CORRECT;
                case 1 -> PARTIAL;
                default -> WRONG;
            };
        }

        Mark merge(Mark other) {
            return this == other ? this : PARTIAL;
        }
    }

    private record Glyph(int page, float x, float y, float ux, float uy, float width, float height) {
        boolean follows(Glyph prior) {
            if (prior.page != page || Math.abs(ux - prior.ux) > .01f || Math.abs(uy - prior.uy) > .01f) return false;
            float distance = along(prior);
            float offset = Math.abs((y - prior.y) * ux - (x - prior.x) * uy);
            return offset <= 2 && distance >= 0 && distance <= prior.width + Math.max(12, height);
        }

        float along(Glyph prior) {
            return (x - prior.x) * ux + (y - prior.y) * uy;
        }
    }

    private record Band(Glyph first, Glyph last, float height, Mark mark) {
        void draw(PDPageContentStream stream) throws IOException {
            stream.saveGraphicsState();
            stream.transform(new Matrix(first.ux, first.uy, -first.uy, first.ux, first.x, first.y));
            stream.setNonStrokingColor(mark.color);
            stream.addRect(-1, -2, last.along(first) + last.width + 2, height + 4);
            stream.fill();
            stream.restoreGraphicsState();
        }
    }

    private static final class PdfText extends PDFTextStripper {
        private final StringBuilder text = new StringBuilder();
        private final BitSet boundaries = new BitSet();
        private final List<Glyph> glyphs = new ArrayList<>();
        private float cropX;
        private float cropY;

        PdfText(PDDocument document) throws IOException {
            setSortByPosition(true);
            writeText(document, java.io.Writer.nullWriter());
            boundary();
        }

        int length() { return text.length(); }

        int find(String key, int start, int end) {
            if (key.isEmpty()) return -1;
            for (int index = text.indexOf(key, start); index >= 0 && index + key.length() <= end;
                 index = text.indexOf(key, index + 1)) {
                if (boundaries.get(index) && boundaries.get(index + key.length())) return index;
            }
            return -1;
        }

        void addBands(int start, int end, Mark mark, Map<Integer, List<Band>> bands) {
            Glyph first = glyphs.get(start);
            Glyph last = first;
            float height = first.height;
            for (int i = start + 1; i < end; i++) {
                Glyph next = glyphs.get(i);
                if (!next.follows(last)) {
                    bands.computeIfAbsent(first.page, ignored -> new ArrayList<>()).add(new Band(first, last, height, mark));
                    first = next;
                    height = next.height;
                }
                last = next;
                height = Math.max(height, next.height);
            }
            bands.computeIfAbsent(first.page, ignored -> new ArrayList<>()).add(new Band(first, last, height, mark));
        }

        @Override
        protected void startPage(PDPage page) {
            cropX = page.getCropBox().getLowerLeftX();
            cropY = page.getCropBox().getLowerLeftY();
            boundary();
        }

        @Override
        protected void writeString(String ignored, List<TextPosition> positions) {
            for (TextPosition position : positions) {
                String key = normalized(position.getUnicode());
                if (key.isEmpty()) {
                    boundary();
                    continue;
                }
                var matrix = position.getTextMatrix();
                float scale = (float) Math.hypot(matrix.getScaleX(), matrix.getShearY());
                float ux = scale > 0 ? matrix.getScaleX() / scale : 1;
                float uy = scale > 0 ? matrix.getShearY() / scale : 0;
                var glyph = new Glyph(getCurrentPageNo() - 1, matrix.getTranslateX() + cropX,
                        matrix.getTranslateY() + cropY, ux, uy, Math.max(1, position.getWidthDirAdj()),
                        Math.max(1, position.getHeightDir()));
                text.append(key);
                for (int i = 0; i < key.length(); i++) glyphs.add(glyph);
            }
        }

        @Override
        protected void writeWordSeparator() { boundary(); }

        @Override
        protected void writeLineSeparator() { boundary(); }

        private void boundary() { boundaries.set(text.length()); }
    }
}
