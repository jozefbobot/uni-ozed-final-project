package sk.studybuddy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipFile;

import static sk.studybuddy.Domain.*;

@Component
class DocumentReader {
    private static final int XML_BYTE_LIMIT = 12 * 1024 * 1024;
    private static final int SOURCE_CHARS = 2_400;
    private static final int TEXT_LIMIT = 300_000;
    private static final int PAGE_LIMIT = 250;

    List<Source> read(Path path, MaterialType type) throws IOException {
        var sources = switch (type) {
            case PDF -> pdf(path);
            case WORD -> word(path);
            case PRESENTATION -> presentation(path);
        };
        if (sources.stream().mapToLong(source -> source.text().length()).sum() > TEXT_LIMIT) {
            throw new IllegalArgumentException("Text podkladu je príliš dlhý. Nahraj ho po kapitolách.");
        }
        return List.copyOf(sources);
    }

    private List<Source> pdf(Path path) throws IOException {
        var sources = new ArrayList<Source>();
        try (var document = Loader.loadPDF(path.toFile())) {
            checkUnits(document.getNumberOfPages());
            var stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                add(sources, page, "Strana " + page, stripper.getText(document));
            }
        }
        return sources;
    }

    private List<Source> word(Path path) throws IOException {
        var sources = new ArrayList<Source>();
        try (var zip = new ZipFile(path.toFile())) {
            var doc = xml(zip, "word/document.xml");
            var paragraphs = doc.getElementsByTagNameNS("*", "p");
            String heading = "";
            int position = 0;
            for (int i = 0; i < paragraphs.getLength(); i++) {
                var paragraph = (Element) paragraphs.item(i);
                if (!paragraph.getNamespaceURI().contains("wordprocessingml")) continue;
                String text = nodeText(paragraph);
                if (text.isBlank()) continue;
                position++;
                var styles = paragraph.getElementsByTagNameNS("*", "pStyle");
                var outline = paragraph.getElementsByTagNameNS("*", "outlineLvl");
                if (outline.getLength() > 0 ||
                        (styles.getLength() > 0 && headingStyle(attribute(styles.item(0), "val")))) {
                    heading = text.length() <= 100 ? text : text.substring(0, 97) + "…";
                }
                String label = "Odsek " + position + (heading.isEmpty() ? "" : " · " + heading);
                add(sources, position, label, text);
            }
        }
        return sources;
    }

    private List<Source> presentation(Path path) throws IOException {
        var sources = new ArrayList<Source>();
        try (var zip = new ZipFile(path.toFile())) {
            var ids = xml(zip, "ppt/presentation.xml").getElementsByTagNameNS("*", "sldId");
            checkUnits(ids.getLength());
            var relations = xml(zip, "ppt/_rels/presentation.xml.rels")
                    .getElementsByTagNameNS("*", "Relationship");
            var targets = new HashMap<String, String>();
            for (int i = 0; i < relations.getLength(); i++) {
                var relation = (Element) relations.item(i);
                if ("External".equals(relation.getAttribute("TargetMode"))) continue;
                String pathInZip = URI.create("file:/ppt/").resolve(relation.getAttribute("Target")).normalize().getPath();
                if (pathInZip != null && pathInZip.startsWith("/ppt/slides/")) {
                    targets.put(relation.getAttribute("Id"), pathInZip.substring(1));
                }
            }
            for (int index = 0; index < ids.getLength(); index++) {
                var slide = (Element) ids.item(index);
                String target = targets.get(relationshipId(slide));
                if (target == null) throw new IOException("Chýba snímka prezentácie.");
                var slideDoc = xml(zip, target);
                var text = new StringBuilder();
                var paragraphs = slideDoc.getElementsByTagNameNS("*", "p");
                for (int j = 0; j < paragraphs.getLength(); j++) {
                    String paragraph = nodeText((Element) paragraphs.item(j));
                    if (!paragraph.isBlank()) text.append(paragraph).append('\n');
                }
                int position = index + 1;
                add(sources, position, "Snímka " + position, text.toString());
            }
        }
        return sources;
    }

    private void add(List<Source> result, int position, String label, String rawText) {
        String remaining = rawText.replace("\r\n", "\n").replace('\r', '\n').strip();
        int part = 1;
        while (remaining.length() > SOURCE_CHARS) {
            int split = Math.max(remaining.lastIndexOf('\n', SOURCE_CHARS), remaining.lastIndexOf(' ', SOURCE_CHARS));
            if (split < SOURCE_CHARS / 2) split = SOURCE_CHARS;
            if (Character.isHighSurrogate(remaining.charAt(split - 1))) split--;
            result.add(new Source(sourceId(position, part++), position, label, remaining.substring(0, split).strip()));
            remaining = remaining.substring(split).strip();
        }
        result.add(new Source(sourceId(position, part), position, label, remaining));
    }

    private String sourceId(int position, int part) {
        return "s" + position + "-" + part;
    }

    private String nodeText(Element paragraph) {
        var runs = paragraph.getElementsByTagNameNS("*", "t");
        var text = new StringBuilder();
        for (int i = 0; i < runs.getLength(); i++) {
            text.append(runs.item(i).getTextContent());
        }
        return text.toString().strip();
    }

    private boolean headingStyle(String name) {
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
        return normalized.startsWith("heading") || normalized.startsWith("nadpis")
                || normalized.equals("title");
    }

    private String attribute(Node element, String name) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            if (name.equals(attr.getLocalName())) return attr.getNodeValue();
        }
        return "";
    }

    private String relationshipId(Element slide) {
        var attrs = slide.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            if ("id".equals(attr.getLocalName()) && attr.getNamespaceURI() != null
                    && attr.getNamespaceURI().contains("relationships")) return attr.getNodeValue();
        }
        return "";
    }

    private Document xml(ZipFile zip, String entryName) throws IOException {
        var entry = zip.getEntry(entryName);
        if (entry == null || entry.getSize() > XML_BYTE_LIMIT) throw new IOException("Neplatný súbor Office.");
        try (var stream = zip.getInputStream(entry)) {
            byte[] data = stream.readNBytes(XML_BYTE_LIMIT + 1);
            if (data.length > XML_BYTE_LIMIT) throw new IOException("Neplatný súbor Office.");
            var factory = DocumentBuilderFactory.newDefaultInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(data));
        } catch (ParserConfigurationException | org.xml.sax.SAXException e) {
            throw new IOException("Neplatný súbor Office.", e);
        }
    }

    private void checkUnits(int units) {
        if (units > PAGE_LIMIT) {
            throw new IllegalArgumentException("Podklad môže mať najviac 250 strán alebo snímok.");
        }
    }
}
