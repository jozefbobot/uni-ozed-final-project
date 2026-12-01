package sk.studybuddy;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static sk.studybuddy.Domain.*;

final class DemoData {
    static final String FOLDER_ID = "databazy";
    static final String MATERIAL_ID = "zaklady-relacnych-databaz";
    private static final String FILE_NAME = "Základy relačných databáz.pdf";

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

    private DemoData() {}

    static void seed(StudyStore store) throws IOException {
        store.insertFolder(new Folder(FOLDER_ID, "Databázy", StudyStore.STANDARD));
        store.insertFolder(new Folder("moje-podklady", "Moje podklady", StudyStore.STANDARD));
        var existing = store.material(MATERIAL_ID).orElse(null);
        var draft = new Material(MATERIAL_ID, FOLDER_ID, FILE_NAME, MaterialType.PDF, MaterialState.READY,
                0, System.currentTimeMillis(), true, false, null, CONTENT);
        Path file = store.file(draft);
        if (!Files.isRegularFile(file)) writePdf(file);
        if (existing == null) {
            store.insertMaterial(new Material(MATERIAL_ID, FOLDER_ID, FILE_NAME, MaterialType.PDF, MaterialState.READY,
                    Files.size(file), draft.createdAt(), true, false, null, CONTENT));
        }
        String[] questions = {"rel-1", "rel-2", "rel-3", "key-1", "key-2", "key-3", "norm-1", "norm-2", "norm-3"};
        String[] answers = {"0", "1", "Riadok je jeden záznam.", "1", "2", "Cudzí kľúč je názov.",
                "0", "0", "Fakulta je názov."};
        int[] points = {2, 2, 1, 2, 2, 0, 0, 2, 0};
        for (int i = 0; i < questions.length; i++) {
            store.saveAttempt(new Attempt("sample-" + questions[i], MATERIAL_ID, questions[i], answers[i], points[i],
                    "Ukážkový pokus", i + 1));
        }
    }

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
