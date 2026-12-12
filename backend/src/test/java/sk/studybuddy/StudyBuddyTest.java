package sk.studybuddy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.web.client.RestClient;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static sk.studybuddy.Domain.MaterialType.PRESENTATION;
import static sk.studybuddy.Domain.MaterialType.WORD;

@SpringBootTest(properties = {
        "studybuddy.openai-api-key=integration-only",
        "studybuddy.openai-base-url=https://example.invalid/v1"
})
@AutoConfigureMockMvc
class StudyBuddyTest {
    @TempDir
    static Path data;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RestClient.Builder modelClient;
    @Autowired DocumentReader reader;
    @Autowired StudyStore store;
    @Autowired ResultsPdf resultsPdf;
    private MockRestServiceServer model;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("studybuddy.data-dir", () -> data.toString());
    }

    @BeforeEach
    void setUpModel() {
        model = MockRestServiceServer.bindTo(modelClient).build();
    }

    @Test
    void storesScaleAndFolderAndServesDemoPdf() throws Exception {
        var workspace = parse(mvc.perform(get("/api/workspace"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scales[1].name").value("FPVaI"))
                .andReturn().getResponse().getContentAsByteArray());
        var bands = java.util.stream.StreamSupport.stream(workspace.at("/scales/1/bands").spliterator(), false).toList();
        assertThat(bands).extracting(band -> band.path("min").asInt())
                .containsExactly(0, 70, 80, 85, 90, 95);
        assertThat(bands).extracting(band -> band.path("label").asText())
                .containsExactly("FX", "E", "D", "C", "B", "A");
        JsonNode scale = parse(mvc.perform(post("/api/scales").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Môj predmet","bands":[
                                  {"min":75,"color":"#0000ff","label":"Splnené"},
                                  {"min":0,"color":"#ff0000","label":"Zopakovať"}
                                ]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.bands[0].min").value(0))
                .andReturn().getResponse().getContentAsByteArray());
        String folder = newFolder(scale.path("id").asText());
        mvc.perform(get("/api/folders/{id}", folder))
                .andExpect(status().isOk()).andExpect(jsonPath("$.folder.scaleId").value(scale.path("id").asText()));
        mvc.perform(get("/api/materials/{id}", DemoData.MATERIAL_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.material.progress.answered").value(0))
                .andExpect(jsonPath("$.material.progress.verified").value(0))
                .andExpect(jsonPath("$.topics[0].subtopics[1].sources[0].label").value("Strana 2"));
        byte[] pdf = mvc.perform(get("/api/materials/{id}/file", DemoData.MATERIAL_ID))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("%PDF");
        var saved = data.resolve("read-test.pdf");
        Files.write(saved, pdf);
        assertThat(reader.read(saved, Domain.MaterialType.PDF).stream().map(Domain.Source::position))
                .containsExactly(1, 2, 3);
    }

    @Test
    void seedsCompletedVzaAndExportsAllThreeColors() throws Exception {
        JsonNode folder = parse(mvc.perform(get("/api/folders/{id}", DemoData.VZA_FOLDER_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.folder.scaleId").value(StudyStore.FPVAI))
                .andExpect(jsonPath("$.materials.length()").value(1))
                .andExpect(jsonPath("$.materials[0].fileName").value("VZA.docx"))
                .andExpect(jsonPath("$.materials[0].progress.answered").value(117))
                .andExpect(jsonPath("$.materials[0].progress.verified").value(39))
                .andReturn().getResponse().getContentAsByteArray());
        double percent = folder.at("/materials/0/progress/percent").asDouble();
        var scale = store.scales().stream().filter(item -> item.id().equals(StudyStore.FPVAI)).findFirst().orElseThrow();
        assertThat(scale.bands().stream().filter(band -> percent >= band.min()).toList().getLast().label()).isEqualTo("C");

        byte[] output = mvc.perform(multipart("/api/materials/{id}/results-pdf", DemoData.VZA_MATERIAL_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(MockMvcResultMatchers.header().string("X-StudyBuddy-Unmatched-Sources", "0"))
                .andReturn().getResponse().getContentAsByteArray();
        try (var pdf = Loader.loadPDF(output)) {
            var image = new PDFRenderer(pdf).renderImage(2);
            assertTint(image, 135, 87, new Color(195, 239, 212));
            assertTint(image, 135, 131, new Color(254, 241, 192));
            assertTint(image, 135, 187, new Color(251, 205, 205));
        }
    }

    @Test
    void createsExamFromAllSelectedMaterialsWithoutRevealingAnswers() throws Exception {
        JsonNode available = parse(mvc.perform(get("/api/exams/materials"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        assertThat(available.findValuesAsText("id")).contains(DemoData.MATERIAL_ID, DemoData.VZA_MATERIAL_ID);

        var selected = List.of(DemoData.MATERIAL_ID, DemoData.VZA_MATERIAL_ID);
        JsonNode exam = parse(mvc.perform(post("/api/exams").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("materialIds", selected, "questionCount", 2))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.questions[0].question.correctIndex").doesNotExist())
                .andExpect(jsonPath("$.questions[0].question.modelAnswer").doesNotExist())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(exam.findValuesAsText("materialId")).containsExactlyInAnyOrderElementsOf(selected);

        for (int impossibleCount : List.of(1, 127)) {
            mvc.perform(post("/api/exams").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("materialIds", selected, "questionCount", impossibleCount))))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/materials/{id}/quiz", DemoData.MATERIAL_ID).param("subtopic", "relacny-model"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Relačný model"));
    }

    @Test
    void storesExamHistorySeparatelyFromPracticeAndDeletesOnlyTheChosenResult() throws Exception {
        var demo = store.material(DemoData.MATERIAL_ID).orElseThrow();
        var subtopic = demo.content().topics().getFirst().subtopics().getFirst();
        var quizQuestions = subtopic.questions().stream().filter(question -> question.kind() == Domain.QuestionKind.CHOICE).toList();
        var content = new Domain.StudyContent(demo.content().sources(), List.of(new Domain.Topic("test", "Téma",
                List.of(new Domain.Subtopic(subtopic.id(), subtopic.name(), quizQuestions)))));
        String material = Domain.id();
        store.insertMaterial(new Domain.Material(material, newFolder("standard"), "Skúška.pdf", demo.type(),
                Domain.MaterialState.READY, demo.size(), 1, true, false, null, content, 75));
        store.saveAttempt(new Domain.Attempt("exam-history-practice", material, "rel-1", "0", 2, "", 10));
        var before = parse(mvc.perform(get("/api/materials/{id}", material)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());

        String examInput = json.writeValueAsString(Map.of("materialIds", List.of(material), "questionCount", 2, "minutes", 5));
        JsonNode run = parse(mvc.perform(post("/api/exams").contentType(MediaType.APPLICATION_JSON).content(examInput))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray());
        String exam = run.path("id").asText();
        int position = run.at("/questions/0/question/id").asText().equals("rel-1") ? 0 : 1;
        var answers = position == 0 ? List.of("1", "") : List.of("", "1");
        String submission = json.writeValueAsString(Map.of("answers", answers));
        mvc.perform(get("/api/exams/{id}", exam)).andExpect(status().isNotFound());
        mvc.perform(put("/api/exams/{id}/submission", exam).contentType(MediaType.APPLICATION_JSON).content(submission))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.answeredCount").value(1));
        mvc.perform(put("/api/exams/{id}/submission", exam).contentType(MediaType.APPLICATION_JSON).content(submission))
                .andExpect(status().isOk());
        mvc.perform(put("/api/exams/{id}/submission", exam).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[\"\",\"\"]}"))
                .andExpect(status().isConflict());
        for (int repeat = 0; repeat < 2; repeat++) {
            mvc.perform(post("/api/exams/{id}/questions/{position}/grade", exam, position))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.halfPoints").value(0));
        }
        mvc.perform(post("/api/exams/{id}/questions/{position}/grade", exam, 1 - position))
                .andExpect(status().isBadRequest());

        JsonNode after = parse(mvc.perform(get("/api/materials/{id}", material)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(after.at("/topics/0/subtopics/0/history")).isEqualTo(before.at("/topics/0/subtopics/0/history"));
        assertThat(after.at("/material/progress")).isEqualTo(before.at("/material/progress"));
        assertThat(store.answerHistory(material)).hasSize(1);

        String other = parse(mvc.perform(post("/api/exams").contentType(MediaType.APPLICATION_JSON).content(examInput))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        mvc.perform(put("/api/exams/{id}/submission", other).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[\"\",\"\"]}"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/materials/{id}", material)).andExpect(status().isNoContent());
        mvc.perform(get("/api/exams/{id}", exam)).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.gradedCount").value(1))
                .andExpect(jsonPath("$.questions[" + position + "].answer").value("1"))
                .andExpect(jsonPath("$.questions[" + position + "].modelAnswer").value("Jeden záznam o študentovi"))
                .andExpect(jsonPath("$.questions[" + position + "].sources[0].text").isNotEmpty());
        JsonNode history = parse(mvc.perform(get("/api/exams/history")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(history.findValuesAsText("id")).contains(exam, other);

        mvc.perform(delete("/api/exams/{id}", exam)).andExpect(status().isNoContent());
        mvc.perform(get("/api/exams/{id}", exam)).andExpect(status().isNotFound());
        mvc.perform(get("/api/exams/{id}", other)).andExpect(status().isOk());
        assertThat(store.examMarks(exam)).isEmpty();
        history = parse(mvc.perform(get("/api/exams/history")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(history.findValuesAsText("id")).contains(other).doesNotContain(exam);
    }

    @Test
    void plotsHistoricalSubtopicScoresFromLatestAnswersAtEachPoint() throws Exception {
        var demo = store.material(DemoData.MATERIAL_ID).orElseThrow();
        String id = Domain.id();
        store.insertMaterial(new Domain.Material(id, newFolder("standard"), "Pokrok.pdf", demo.type(),
                Domain.MaterialState.READY, demo.size(), 1, true, false, null, demo.content(), 75));
        store.saveAttempt(new Domain.Attempt("chart-1", id, "rel-1", "0", 2, "", 10));
        store.saveAttempt(new Domain.Attempt("chart-2", id, "rel-2", "0", 0, "", 10));
        store.saveAttempt(new Domain.Attempt("chart-3", id, "rel-2", "1", 2, "", 20));
        store.saveAttempt(new Domain.Attempt("chart-4", id, "rel-3", "Riadok je záznam.", 1, "", 30));

        JsonNode detail = parse(mvc.perform(get("/api/materials/{id}", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.topics[0].subtopics[0].progress.answered").value(3))
                .andExpect(jsonPath("$.topics[0].subtopics[1].history.length()").value(0))
                .andReturn().getResponse().getContentAsByteArray());
        var subtopic = detail.at("/topics/0/subtopics/0");
        var history = subtopic.path("history");
        assertThat(history.size()).isEqualTo(3);
        assertThat(history.get(0).path("percent").asDouble()).isEqualTo(50);
        assertThat(history.get(1).path("percent").asDouble()).isEqualTo(100);
        assertThat(history.get(2).path("percent")).isEqualTo(subtopic.at("/progress/percent"));
    }

    @Test
    void uploadsWholeDocumentGeneratesQuizAndReplacesScoreForRepeatedQuestion() throws Exception {
        String folder = newFolder("fpvai");
        model.expect(requestTo("https://example.invalid/v1/responses"))
                .andExpect(header("Authorization", "Bearer integration-only"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.text.format.strict").value(true))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers
                        .jsonPath("$.text.format.schema['$defs'].question.properties.sourceIds.items.enum",
                                org.hamcrest.Matchers.contains("s1-1", "s2-1")))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.input[0].content[0].text",
                        containsString("Primárny kľúč")))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.input[0].content[0].text",
                        containsString("Cudzí kľúč")))
                .andRespond(withSuccess(modelReply("""
                        {"topics":[{"name":"Kľúče","subtopics":[{"name":"Identifikácia","questions":[
                          {"kind":"CHOICE","prompt":"Čo označuje primárny kľúč?","options":["Riadok","Snímku","Súbor"],
                           "correctIndex":0,"modelAnswer":"Riadok","criteria":["Jedinečnosť"],
                           "explanation":"Je jedinečný.","sourceIds":["s1-1"]},
                          {"kind":"CHOICE","prompt":"Čo spája dve tabuľky?","options":["Predmet","Cudzí kľúč","Čas"],
                           "correctIndex":1,"modelAnswer":"Cudzí kľúč","criteria":[],"explanation":"Tak vytvorí odkaz.","sourceIds":["s2-1"]},
                          {"kind":"OPEN","prompt":"Vysvetli oba kľúče.","options":["Primárny kľúč"],"correctIndex":0,
                           "modelAnswer":"Primárny je jedinečný. Cudzí odkazuje na iný kľúč.","criteria":["Jedinečnosť","Odkaz"],
                           "explanation":"Majú rozdielne úlohy.","sourceIds":["s1-1","s2-1"]}
                        ]}]}]}
                        """), MediaType.APPLICATION_JSON));
        model.expect(requestTo("https://example.invalid/v1/responses"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.text.format.name").value("studybuddy_grade"))
                .andRespond(withSuccess(modelReply("""
                        {"first":true,"second":false,"feedback":"Vysvetli ešte cudzí kľúč."}
                        """), MediaType.APPLICATION_JSON));
        var upload = new MockMultipartFile("file", "Kľúče.docx", MediaType.APPLICATION_OCTET_STREAM_VALUE, wordFile());
        String id = parse(mvc.perform(multipart("/api/folders/{id}/materials", folder).file(upload))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        JsonNode detail = waitForReady(id);
        assertThat(detail.at("/topics/0/subtopics/0/sources/0/label").asText()).contains("Primárny kľúč");
        assertThat(detail.at("/topics/0/subtopics/0/sources/1/position").asInt()).isEqualTo(2);
        assertThat(detail.at("/material/progress/percent").isNull()).isTrue();
        assertThat(detail.at("/coverage/target").asInt()).isEqualTo(75);
        assertThat(detail.at("/coverage/covered")).isEqualTo(detail.at("/coverage/total"));

        JsonNode quiz = parse(mvc.perform(get("/api/materials/{id}/quiz", id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[0].correctIndex").doesNotExist())
                .andExpect(jsonPath("$.questions[0].modelAnswer").doesNotExist())
                .andReturn().getResponse().getContentAsByteArray());
        var questions = new java.util.HashMap<String, String>();
        quiz.path("questions").forEach(question -> questions.put(question.path("prompt").asText(), question.path("id").asText()));
        String first = questions.get("Čo označuje primárny kľúč?");
        String second = questions.get("Čo spája dve tabuľky?");
        String open = questions.get("Vysvetli oba kľúče.");
        String attempt = UUID.randomUUID().toString();
        assertThat(answer(id, first, attempt, "0").path("halfPoints").asInt()).isEqualTo(2);
        assertThat(answer(id, first, attempt, "0").at("/subtopicProgress/answered").asInt()).isEqualTo(1);
        answer(id, second, UUID.randomUUID().toString(), "1");
        JsonNode result = answer(id, open, UUID.randomUUID().toString(), "Primárny kľúč je jedinečný.");
        assertThat(result.path("halfPoints").asInt()).isEqualTo(1);
        assertThat(result.at("/materialProgress/verified").asInt()).isEqualTo(1);
        assertThat(result.at("/materialProgress/percent").asDouble()).isCloseTo(83.3333, org.assertj.core.data.Offset.offset(0.001));
        JsonNode changed = answer(id, first, UUID.randomUUID().toString(), "2");
        assertThat(changed.at("/materialProgress/percent").asDouble()).isEqualTo(50);
        assertThat(changed.at("/materialProgress/answered").asInt()).isEqualTo(3);
        model.verify();
    }

    @Test
    void fillsCoverageGapsAtTheFileTargetAndKeepsExistingAnswers() throws Exception {
        String folder = parse(mvc.perform(post("/api/folders").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Pokrytie", "coverageTarget", 60))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.coverageTarget").value(60))
                .andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        expectCoveragePass(List.of("s1-1", "s2-1", "s3-1", "s4-1"), "s1-1");
        expectCoveragePass(List.of("s2-1", "s3-1", "s4-1"), "s2-1");
        model.expect(requestTo("https://example.invalid/v1/responses"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        expectCoveragePass(List.of("s3-1", "s4-1"), "s3-1");

        var upload = new MockMultipartFile("file", "Pokrytie.docx", MediaType.APPLICATION_OCTET_STREAM_VALUE,
                coverageDocument());
        String id = parse(mvc.perform(multipart("/api/folders/{id}/materials", folder).file(upload)
                        .param("coverageTarget", "75"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        JsonNode detail = waitForReady(id);
        assertThat(detail.at("/coverage/target").asInt()).isEqualTo(75);
        assertThat(detail.at("/coverage/total").asInt()).isEqualTo(8);
        assertThat(detail.at("/coverage/covered").asInt()).isEqualTo(4);
        String subtopicId = detail.at("/topics/0/subtopics/0/id").asText();

        JsonNode quiz = parse(mvc.perform(get("/api/materials/{id}/quiz", id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        List<String> originalQuestions = quiz.path("questions").findValuesAsText("id");
        String questionId = StreamSupport.stream(quiz.path("questions").spliterator(), false)
                .filter(question -> question.path("kind").asText().equals("CHOICE"))
                .findFirst().orElseThrow().path("id").asText();
        answer(id, questionId, UUID.randomUUID().toString(), "0");

        mvc.perform(post("/api/materials/{id}/retry", id)).andExpect(status().isAccepted());
        JsonNode limited = waitForReady(id);
        assertThat(limited.at("/material/error").asText()).contains("limit");
        assertThat(limited.at("/coverage/covered").asInt()).isEqualTo(4);
        assertThat(limited.at("/material/progress/answered").asInt()).isEqualTo(1);

        mvc.perform(post("/api/materials/{id}/retry", id)).andExpect(status().isAccepted());
        JsonNode expanded = waitForReady(id);
        assertThat(expanded.at("/coverage/covered").asInt()).isEqualTo(6);
        assertThat(expanded.at("/material/progress/answered").asInt()).isEqualTo(1);
        assertThat(expanded.at("/topics/0/subtopics/0/id").asText()).isEqualTo(subtopicId);
        JsonNode expandedQuiz = parse(mvc.perform(get("/api/materials/{id}/quiz", id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertThat(expandedQuiz.path("questions").findValuesAsText("id")).hasSize(9).containsAll(originalQuestions);
        mvc.perform(post("/api/materials/{id}/retry", id)).andExpect(status().isConflict());
        model.verify();
    }

    @Test
    void deletesIndividualMaterialsAndFoldersWithTheirFilesAndAttempts() throws Exception {
        String folder = newFolder("standard");
        var single = storedMaterial(folder);
        var sibling = storedMaterial(folder);
        var other = storedMaterial(newFolder("standard"));
        var singleAttempt = Domain.id();
        var siblingAttempt = Domain.id();
        store.saveAttempt(new Domain.Attempt(singleAttempt, single.id(), "one", "Odpoveď", 2, "", 1));
        store.saveAttempt(new Domain.Attempt(siblingAttempt, sibling.id(), "one", "Odpoveď", 1, "", 1));

        mvc.perform(delete("/api/materials/{id}", single.id())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/materials/{id}", single.id())).andExpect(status().isNoContent());
        mvc.perform(get("/api/materials/{id}", single.id())).andExpect(status().isNotFound());
        assertThat(store.attempt(singleAttempt)).isEmpty();
        assertThat(store.file(single)).doesNotExist();
        assertThat(store.file(sibling)).exists();
        assertThat(store.attempt(siblingAttempt)).isPresent();
        mvc.perform(get("/api/folders/{id}", folder))
                .andExpect(status().isOk()).andExpect(jsonPath("$.materials[0].id").value(sibling.id()));

        mvc.perform(delete("/api/folders/{id}", folder)).andExpect(status().isNoContent());
        mvc.perform(get("/api/folders/{id}", folder)).andExpect(status().isNotFound());
        mvc.perform(get("/api/materials/{id}", sibling.id())).andExpect(status().isNotFound());
        assertThat(store.attempt(siblingAttempt)).isEmpty();
        assertThat(store.file(sibling)).doesNotExist();
        assertThat(store.file(other)).exists();
        mvc.perform(get("/api/materials/{id}", other.id())).andExpect(status().isOk());
    }

    private Domain.Material storedMaterial(String folder) throws IOException {
        byte[] source = wordFile();
        var material = new Domain.Material(Domain.id(), folder, "Učivo.docx", WORD, Domain.MaterialState.FAILED,
                source.length, 1, false, false, null, null, 75);
        Files.write(store.file(material), source);
        store.insertMaterial(material);
        return material;
    }

    @Test
    void exportsWordResultsFromTheLatestAnswersAndPreservesThePdfLayout() throws Exception {
        String id = Domain.id();
        var paragraphs = List.of("Correct paragraph alpha", "Partial paragraph beta",
                "Wrong paragraph gamma", "Another missing paragraph", "Untested paragraph delta");
        String xml = """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>%s</w:body>
                </w:document>
                """.formatted(paragraphs.stream().map(text -> "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>")
                .collect(java.util.stream.Collectors.joining()));
        byte[] original = zipped(Map.of("word/document.xml", xml));
        Path document = data.resolve("uploads").resolve(id + ".docx");
        Files.write(document, original);
        var sources = reader.read(document, WORD);
        var questions = IntStream.range(0, 4)
                .mapToObj(index -> new Domain.Question("q" + index, Domain.QuestionKind.OPEN, "Otázka " + index,
                        List.of(), -1, "Odpoveď", List.of(), "", List.of(sources.get(index).id())))
                .toList();
        var studyContent = new Domain.StudyContent(sources,
                List.of(new Domain.Topic("t", "Téma", List.of(new Domain.Subtopic("st", "Podtéma", questions)))));
        store.insertMaterial(new Domain.Material(id, newFolder("standard"), "Učivo.docx", WORD, Domain.MaterialState.READY,
                original.length, 1, false, false, null, studyContent, 75));

        byte[] layout = resultsLayout();
        var upload = new MockMultipartFile("layout", "Ucivo.pdf", "application/pdf", layout);
        mvc.perform(multipart("/api/materials/{id}/results-pdf", id).file(upload))
                .andExpect(status().isConflict());
        store.saveAttempt(new Domain.Attempt(Domain.id(), id, "q0", "Prvý pokus", 0, "", 1));
        int[] scores = {2, 1, 0, 2};
        for (int i = 0; i < scores.length; i++) {
            store.saveAttempt(new Domain.Attempt(Domain.id(), id, "q" + i, "Nová odpoveď", scores[i], "", 2));
        }

        byte[] output = mvc.perform(multipart("/api/materials/{id}/results-pdf", id).file(upload))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(MockMvcResultMatchers.header().string("X-StudyBuddy-Unmatched-Sources", "1"))
                .andReturn().getResponse().getContentAsByteArray();
        try (var before = Loader.loadPDF(layout); var after = Loader.loadPDF(output)) {
            assertThat(after.getNumberOfPages()).isEqualTo(before.getNumberOfPages());
            assertThat(after.getPage(0).getCropBox().getWidth()).isEqualTo(before.getPage(0).getCropBox().getWidth());
            assertThat(new PDFTextStripper().getText(after)).isEqualTo(new PDFTextStripper().getText(before));
            var image = new PDFRenderer(after).renderImage(0);
            assertTint(image, 54, 93, new Color(195, 239, 212));
            assertTint(image, 54, 133, new Color(254, 241, 192));
            assertTint(image, 54, 151, new Color(254, 241, 192));
            assertTint(image, 54, 193, new Color(251, 205, 205));
            assertThat(new Color(image.getRGB(54, 243))).isEqualTo(Color.WHITE);
            assertThat(new Color(image.getRGB(302, 93))).isEqualTo(Color.BLUE);
        }
        assertThat(Files.readAllBytes(document)).isEqualTo(original);
    }

    private void assertTint(BufferedImage image, int x, int y, Color expected) {
        var actual = new Color(image.getRGB(x, y));
        var rounding = org.assertj.core.data.Offset.offset(2);
        assertThat(actual.getRed()).isCloseTo(expected.getRed(), rounding);
        assertThat(actual.getGreen()).isCloseTo(expected.getGreen(), rounding);
        assertThat(actual.getBlue()).isCloseTo(expected.getBlue(), rounding);
    }

    private byte[] resultsLayout() throws IOException {
        var output = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            var page = new PDPage(PDRectangle.LETTER);
            pdf.addPage(page);
            try (var stream = new PDPageContentStream(pdf, page)) {
                var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                var lines = List.of("Correct paragraph alpha", "Partial paragraph", "beta",
                        "Wrong paragraph gamma", "Untested paragraph delta");
                int[] baselines = {700, 660, 642, 600, 550};
                for (int i = 0; i < lines.size(); i++) {
                    stream.beginText();
                    stream.setFont(font, 12);
                    stream.newLineAtOffset(50, baselines[i]);
                    stream.showText(lines.get(i));
                    stream.endText();
                }
                stream.setNonStrokingColor(Color.BLUE);
                stream.addRect(300, 690, 50, 20);
                stream.fill();
            }
            pdf.save(output);
        }
        return output.toByteArray();
    }

    @Test
    void readsAndExportsPresentationInSlideOrder() throws Exception {
        String presentation = """
                <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                 xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                 <p:sldIdLst><p:sldId id="256" r:id="rId3"/><p:sldId id="257" r:id="rId1"/></p:sldIdLst>
                </p:presentation>
                """;
        String relationships = """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Target="slides/slide1.xml"/>
                <Relationship Id="rId3" Target="slides/slide2.xml"/>
                </Relationships>
                """;
        String slide = """
                <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                  xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <a:p><a:r><a:t>%s</a:t></a:r></a:p>
                </p:sld>
                """;
        Path file = data.resolve("slides.pptx");
        Files.write(file, zipped(Map.of("ppt/presentation.xml", presentation,
                "ppt/_rels/presentation.xml.rels", relationships,
                "ppt/slides/slide1.xml", slide.formatted("Druhá snímka"),
                "ppt/slides/slide2.xml", slide.formatted("Prvá snímka"))));
        var sources = reader.read(file, PRESENTATION);
        assertThat(sources.stream().map(Domain.Source::text))
                .containsExactly("Prvá snímka", "Druhá snímka");
        var questions = List.of(
                new Domain.Question("q1", Domain.QuestionKind.OPEN, "Prvá", List.of(), -1, "", List.of(), "",
                        List.of(sources.getFirst().id())),
                new Domain.Question("q2", Domain.QuestionKind.OPEN, "Druhá", List.of(), -1, "", List.of(), "",
                        List.of(sources.getLast().id())));
        var studyContent = new Domain.StudyContent(sources,
                List.of(new Domain.Topic("t", "Téma", List.of(new Domain.Subtopic("st", "Podtéma", questions)))));
        var material = new Domain.Material(Domain.id(), "folder", "snímky.pptx", PRESENTATION, Domain.MaterialState.READY,
                Files.size(file), 1, false, false, null, studyContent, 75);
        var layout = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            pdf.addPage(new PDPage(new PDRectangle(720, 405)));
            pdf.addPage(new PDPage(new PDRectangle(720, 405)));
            pdf.save(layout);
        }
        var upload = new MockMultipartFile("layout", "snímky.pdf", "application/pdf", layout.toByteArray());
        var output = resultsPdf.create(material, Map.of("q1", 2, "q2", 0), file, upload);
        try (var pdf = Loader.loadPDF(output.bytes())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(pdf.getPage(0).getCropBox().getWidth()).isEqualTo(720);
            var renderer = new PDFRenderer(pdf);
            assertTint(renderer.renderImage(0), 300, 200, new Color(195, 239, 212));
            assertTint(renderer.renderImage(1), 300, 200, new Color(251, 205, 205));
        }
        Path word = data.resolve("word.docx");
        Files.write(word, wordFile());
        assertThat(reader.read(word, WORD).stream().map(Domain.Source::label))
                .containsExactly("Odsek 1 · Primárny kľúč", "Odsek 2 · Primárny kľúč");
    }

    @Test
    void localModelUsesStructuredChatWithoutApiKey() throws Exception {
        var client = RestClient.builder();
        var localServer = MockRestServiceServer.bindTo(client).build();
        var settings = new StudyBuddyApplication.Settings(data.toString(), "", "", "",
                "ollama", "", "https://example.invalid/v1", "gpt-4.1-mini",
                "http://localhost:11434", "test-model", 16_384, false);
        var localAi = new AiClient(json, client, settings);
        localServer.expect(requestTo("http://localhost:11434/api/chat"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.model").value("test-model"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.format.type").value("object"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.messages[1].role").value("user"))
                .andRespond(withSuccess(json.writeValueAsString(Map.of("message", Map.of("content", "{\"first\":true}"))),
                        MediaType.APPLICATION_JSON));
        assertThat(localAi.status().configured()).isTrue();
        JsonNode result = localAi.complete("studybuddy_grade", "Vyhodnoť odpoveď.", Map.of("answer", "Odpoveď."),
                json.readTree("{\"type\":\"object\"}"), null);
        assertThat(result.path("first").asBoolean()).isTrue();
        localServer.verify();
    }

    private String newFolder(String scaleId) throws Exception {
        return parse(mvc.perform(post("/api/folders").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Testovacia zložka", "scaleId", scaleId))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.coverageTarget").value(75))
                .andReturn().getResponse().getContentAsByteArray()).path("id").asText();
    }

    private void expectCoveragePass(List<String> priority, String sourceId) throws Exception {
        model.expect(requestTo("https://example.invalid/v1/responses"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath(
                        "$.input[0].content[0].text", allOf(containsString("\"coverageTargetPercent\":75"),
                                containsString("\"prioritySourceIds\":" + json.writeValueAsString(priority)))))
                .andRespond(withSuccess(modelReply("""
                        {"topics":[{"name":"Pojmy","subtopics":[{"name":"Pojmy v podklade","questions":[
                          {"kind":"CHOICE","prompt":"Výber 1 pre %1$s","options":["A","B","C"],"correctIndex":0,
                           "modelAnswer":"A","criteria":[],"explanation":"Zdôvodnenie.","sourceIds":["%1$s"]},
                          {"kind":"CHOICE","prompt":"Výber 2 pre %1$s","options":["A","B","C"],"correctIndex":0,
                           "modelAnswer":"A","criteria":[],"explanation":"Zdôvodnenie.","sourceIds":["%1$s"]},
                          {"kind":"OPEN","prompt":"Otvorená otázka pre %1$s","options":[],"correctIndex":-1,
                           "modelAnswer":"Odpoveď.","criteria":["Prvý pojem","Druhý pojem"],
                           "explanation":"Zdôvodnenie.","sourceIds":["%1$s"]}
                        ]}]}]}
                        """.formatted(sourceId)), MediaType.APPLICATION_JSON));
    }

    private JsonNode waitForReady(String id) throws Exception {
        for (int attempt = 0; attempt < 120; attempt++) {
            JsonNode detail = parse(mvc.perform(get("/api/materials/{id}", id)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray());
            String state = detail.at("/material/state").asText();
            if (state.equals("READY")) return detail;
            if (state.equals("FAILED")) throw new AssertionError(detail.at("/material/error").asText());
            Thread.sleep(25);
        }
        throw new AssertionError("Spracovanie sa nedokončilo.");
    }

    private JsonNode answer(String id, String question, String attempt, String response) throws Exception {
        return parse(mvc.perform(post("/api/materials/{id}/answers", id).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("attemptId", attempt, "questionId", question, "answer", response))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private String modelReply(String result) throws Exception {
        return json.writeValueAsString(Map.of("status", "completed",
                "output", List.of(Map.of("content", List.of(Map.of("type", "output_text", "text", result))))));
    }

    private JsonNode parse(byte[] value) throws IOException {
        return json.readTree(value);
    }

    private static byte[] wordFile() throws IOException {
        return zipped(Map.of("word/document.xml", """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                 <w:body>
                  <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Primárny kľúč</w:t></w:r></w:p>
                  <w:p><w:r><w:t>Cudzí kľúč prepája tabuľky.</w:t></w:r></w:p>
                 </w:body>
                </w:document>
                """));
    }

    private static byte[] coverageDocument() throws IOException {
        return zipped(Map.of("word/document.xml", """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>Prvá jednotka</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Druhá jednotka</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Tretia jednotka</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Štvrtá jednotka</w:t></w:r></w:p>
                  </w:body>
                </w:document>
                """));
    }

    private static byte[] zipped(Map<String, String> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @TestConfiguration
    static class ModelClient {
        @Bean
        @Primary
        RestClient.Builder fakeableRestClient() {
            return RestClient.builder();
        }
    }
}
