package sk.studybuddy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static sk.studybuddy.Domain.*;

@Component
final class DemoData {
    static final String FOLDER_ID = "databazy";
    static final String MATERIAL_ID = "zaklady-relacnych-databaz";
    static final String VZA_FOLDER_ID = "vza";
    static final String VZA_MATERIAL_ID = "vza-podklad";
    private static final String FILE_NAME = "Základy relačných databáz.pdf";
    private static final String VZA_FILE_NAME = "VZA.docx";
    private static final String VZA_RESOURCES = "demo/vza/";

    private static final StudyContent CONTENT = new StudyContent(
            List.of(
                    new Source("s1-1", 1, "Strana 1", """
                            Relačný model
                            Relačná databáza uchováva údaje v tabuľkách. Riadok predstavuje jeden záznam
                            (napríklad jedného študenta). Stĺpec predstavuje atribút, napríklad meno.
                            Údaje z dvoch tabuliek možno spojiť, keď poznáme hodnoty, ktoré ich prepájajú.
                            """.strip()),
                    new Source("s2-1", 2, "Strana 2", """
                            Primárne a cudzie kľúče
                            Primárny kľúč jednoznačne identifikuje riadok. Jeho hodnota musí byť jedinečná
                            a vyplnená. Cudzí kľúč odkazuje na kľúč v súvisiacej tabuľke. Napríklad v tabuľke
                            Zápis stĺpec student_id odkazuje na identifikátor v tabuľke Študent.
                            """.strip()),
                    new Source("s3-1", 3, "Strana 3", """
                            Normalizácia
                            Normalizácia rozdeľuje údaje do súvisiacich tabuliek, aby sa obmedzilo
                            opakovanie údajov a chyby pri úpravách. Ak je názov fakulty uložený iba raz
                            v samostatnej tabuľke, pri premenovaní stačí upraviť jeden záznam.
                            """.strip())),
            List.of(
                    new Topic("model", "Štruktúra databázy", List.of(
                            new Subtopic("relacny-model", "Relačný model", List.of(
                                    choice("rel-1", "Čo predstavuje jeden riadok v tabuľke Študent?",
                                            List.of("Jeden záznam o študentovi", "Meno všetkých študentov", "Celú databázu"),
                                            0, "Riadok je záznam o jednom študentovi.", "s1-1"),
                                    choice("rel-2", "Ako sa nazýva časť tabuľky, ktorá uchováva mená študentov?",
                                            List.of("Riadok", "Stĺpec", "Kľúč"), 1,
                                            "Stĺpec reprezentuje atribút, napríklad meno.", "s1-1"),
                                    open("rel-3", "Vysvetli na tabuľke Študent, čo predstavuje riadok a čo stĺpec.",
                                            "Riadok je jeden záznam o študentovi. Stĺpec je jeden atribút, napríklad meno.",
                                            List.of("Riadok je záznam jedného študenta.", "Stĺpec reprezentuje atribút."),
                                            "Každý riadok je iný záznam. Stĺpec má rovnaký význam pre všetky riadky.", "s1-1"))),
                            new Subtopic("kluce", "Primárne a cudzie kľúče", List.of(
                                    choice("key-1", "Akú vlastnosť musí mať hodnota primárneho kľúča?",
                                            List.of("Musí byť vždy text", "Musí byť jedinečná", "Musí byť opakovaná"),
                                            1, "Jedinečnosť umožňuje označiť presne jeden riadok.", "s2-1"),
                                    choice("key-2", "Čo v tabuľke Zápis robí stĺpec student_id?",
                                            List.of("Uchováva názov predmetu", "Určuje počet zápisov", "Odkazuje na tabuľku Študent"),
                                            2, "Cudzí kľúč prepája zápis s príslušným študentom.", "s2-1"),
                                    open("key-3", "Aký je rozdiel medzi primárnym a cudzím kľúčom?",
                                            "Primárny kľúč jedinečne identifikuje riadok. Cudzí kľúč odkazuje na kľúč v súvisiacej tabuľke.",
                                            List.of("Primárny kľúč identifikuje jedinečný riadok.", "Cudzí kľúč odkazuje na súvisiacu tabuľku."),
                                            "Primárny kľúč identifikuje záznam. Cudzí kľúč vytvára vzťah.", "s2-1"))))),
                    new Topic("udaje", "Kvalita údajov", List.of(
                            new Subtopic("normalizacia", "Normalizácia", List.of(
                                    choice("norm-1", "Ako zjednodušíš premenovanie fakulty v databáze?",
                                            List.of("Premenuješ každý riadok študenta", "Uložíš ďalšiu kópiu názvu",
                                                    "Uchováš názov raz v samostatnej tabuľke"), 2,
                                            "Upravíš jediný záznam a prepojené údaje získajú názov z neho.", "s3-1"),
                                    choice("norm-2", "Ktorý problém normalizácia pomáha zmierniť?",
                                            List.of("Opakovanie údajov a chyby pri úprave", "Jedinečnosť kľúča", "Používanie stĺpcov"),
                                            0, "Menej kópií rovnakého údaja znamená menej možností pre rozpory.", "s3-1"),
                                    open("norm-3", "Vysvetli, ako normalizácia uľahčí premenovanie fakulty.",
                                            "Názov fakulty je uložený iba raz v samostatnej tabuľke. Stačí teda upraviť jeden záznam.",
                                            List.of("Názov je uložený raz v samostatnej tabuľke.", "Pri premenovaní stačí upraviť jeden záznam."),
                                            "Normalizácia tu odstraňuje duplicitné názvy a zjednoduší zmeny.", "s3-1")))))));

    private final StudyStore store;
    private final ObjectMapper json;

    DemoData(StudyStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    void seed() throws IOException {
        seedDatabases();
        seedVza();
    }

    private void seedDatabases() throws IOException {
        store.insertFolder(new Folder(FOLDER_ID, "Databázy", StudyStore.FPVAI, DEFAULT_COVERAGE_TARGET));
        var draft = new Material(MATERIAL_ID, FOLDER_ID, FILE_NAME, MaterialType.PDF, MaterialState.READY,
                0, System.currentTimeMillis(), true, false, null, CONTENT, DEFAULT_COVERAGE_TARGET);
        Path file = store.file(draft);
        if (store.material(MATERIAL_ID).isEmpty() || !Files.isRegularFile(file)) writePdf(file);
        store.insertMaterial(new Material(MATERIAL_ID, FOLDER_ID, FILE_NAME, MaterialType.PDF, MaterialState.READY,
                Files.size(file), draft.createdAt(), true, false, null, CONTENT, DEFAULT_COVERAGE_TARGET));
    }

    private void seedVza() throws IOException {
        VzaQuiz quiz;
        try (InputStream input = vzaResource("quiz.json")) {
            quiz = json.readValue(input, VzaQuiz.class);
        }
        store.insertFolder(new Folder(VZA_FOLDER_ID, "VZA", StudyStore.FPVAI, DEFAULT_COVERAGE_TARGET));
        long createdAt = System.currentTimeMillis();
        var draft = new Material(VZA_MATERIAL_ID, VZA_FOLDER_ID, VZA_FILE_NAME, MaterialType.WORD, MaterialState.READY,
                0, createdAt, false, false, null, quiz.content(), DEFAULT_COVERAGE_TARGET);
        Path file = store.file(draft);
        if (store.material(VZA_MATERIAL_ID).isEmpty() || !Files.isRegularFile(file)) {
            try (InputStream input = vzaResource(VZA_FILE_NAME)) {
                Files.copy(input, file, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        store.insertMaterial(new Material(VZA_MATERIAL_ID, VZA_FOLDER_ID, VZA_FILE_NAME, MaterialType.WORD, MaterialState.READY,
                Files.size(file), createdAt, false, false, null, quiz.content(), DEFAULT_COVERAGE_TARGET));
        var questions = quiz.content().topics().stream().flatMap(topic -> topic.subtopics().stream())
                .flatMap(subtopic -> subtopic.questions().stream()).toList();
        for (Question question : questions) {
            VzaMistake mistake = quiz.mistakes().get(question.id());
            String correct = question.kind() == QuestionKind.CHOICE
                    ? Integer.toString(question.correctIndex()) : question.modelAnswer();
            store.saveAttempt(new Attempt("sample-vza-" + question.id(), VZA_MATERIAL_ID, question.id(),
                    mistake == null ? correct : mistake.answer(), mistake == null ? 2 : mistake.halfPoints(),
                    "Ukážkový pokus", createdAt));
        }
    }

    static InputStream exportLayout(Material material) throws IOException {
        return VZA_MATERIAL_ID.equals(material.id()) ? vzaResource("layout.pdf") : null;
    }

    private static InputStream vzaResource(String name) throws IOException {
        return new ClassPathResource(VZA_RESOURCES + name).getInputStream();
    }

    private record VzaQuiz(StudyContent content, Map<String, VzaMistake> mistakes) {}

    private record VzaMistake(String answer, int halfPoints) {}

    static QuizGenerator.Grade grade(Question question, String studentAnswer) {
        String answer = ascii(studentAnswer).toLowerCase(Locale.ROOT);
        int halfPoints = switch (question.id()) {
            case "rel-3" -> point(answer, "riad", "zaznam", "student") + point(answer, "stlp", "atribut", "meno");
            case "key-3" -> point(answer, "primarn", "jedine", "unikat", "identif")
                    + point(answer, "cud", "odkaz", "prepaj", "suvis");
            case "norm-3" -> point(answer, "tabulk", "raz", "samostatn") + point(answer, "upravi", "zmen", "zaznam");
            default -> 0;
        };
        String feedback = switch (halfPoints) {
            case 2 -> "Obe časti odpovede zodpovedajú ukážkovým kritériám.";
            case 1 -> "Odpoveď pokrýva jedno kritérium. Druhé nájdeš vo vzorovej odpovedi.";
            default -> "Skús porovnať svoju odpoveď s vysvetlením v podklade.";
        };
        return new QuizGenerator.Grade(halfPoints, feedback);
    }

    private static int point(String answer, String subject, String... meanings) {
        if (!answer.contains(subject)) return 0;
        for (String meaning : meanings) {
            if (answer.contains(meaning)) return 1;
        }
        return 0;
    }

    private static Question choice(String id, String prompt, List<String> options, int index, String explanation, String source) {
        return new Question(id, QuestionKind.CHOICE, prompt, options, index, options.get(index), List.of(), explanation, List.of(source));
    }

    private static Question open(String id, String prompt, String answer, List<String> criteria, String explanation, String source) {
        return new Question(id, QuestionKind.OPEN, prompt, List.of(), -1, answer, criteria, explanation, List.of(source));
    }

    private static void writePdf(Path path) throws IOException {
        try (var document = new PDDocument()) {
            for (Source source : CONTENT.sources()) {
                var page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (var writer = new PDPageContentStream(document, page)) {
                    writer.beginText();
                    writer.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 20);
                    writer.newLineAtOffset(58, 770);
                    writer.showText("Zaklady relacnych databaz");
                    writer.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    writer.setLeading(19);
                    writer.newLineAtOffset(0, -38);
                    var lines = new ArrayList<>(List.of(ascii(source.text()).split("\\R")));
                    lines.add("");
                    lines.add("StudyBuddy  /  strana " + source.position());
                    for (String line : lines) {
                        writer.showText(line);
                        writer.newLine();
                    }
                    writer.endText();
                }
            }
            document.save(path.toFile());
        }
    }

    private static String ascii(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
    }
}
