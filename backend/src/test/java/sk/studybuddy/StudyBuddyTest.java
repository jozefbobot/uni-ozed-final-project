package sk.studybuddy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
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
                .andExpect(jsonPath("$.material.progress.verified").value(3))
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
    void uploadsWholeDocumentGeneratesQuizAndReplacesScoreForRepeatedQuestion() throws Exception {
        String folder = newFolder("fpvai");
        model.expect(requestTo("https://example.invalid/v1/responses"))
                .andExpect(header("Authorization", "Bearer integration-only"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.text.format.strict").value(true))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.input[0].content[0].text",
                        containsString("Primárny kľúč")))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath("$.input[0].content[0].text",
                        containsString("Cudzí kľúč")))
                .andRespond(withSuccess(modelReply("""
                        {"topics":[{"name":"Kľúče","subtopics":[{"name":"Identifikácia","questions":[
                          {"kind":"CHOICE","prompt":"Čo označuje primárny kľúč?","options":["Riadok","Snímku","Súbor"],
                           "correctIndex":0,"modelAnswer":"Riadok","criteria":[],"explanation":"Je jedinečný.","sourceIds":["s1-1"]},
                          {"kind":"CHOICE","prompt":"Čo spája dve tabuľky?","options":["Predmet","Cudzí kľúč","Čas"],
                           "correctIndex":1,"modelAnswer":"Cudzí kľúč","criteria":[],"explanation":"Tak vytvorí odkaz.","sourceIds":["s2-1"]},
                          {"kind":"OPEN","prompt":"Vysvetli oba kľúče.","options":[],"correctIndex":-1,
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
    void readsPresentationInSlideOrder() throws Exception {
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
        assertThat(reader.read(file, PRESENTATION).stream().map(Domain.Source::text))
                .containsExactly("Prvá snímka", "Druhá snímka");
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
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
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
