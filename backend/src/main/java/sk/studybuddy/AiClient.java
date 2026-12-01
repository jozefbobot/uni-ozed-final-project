package sk.studybuddy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

import static sk.studybuddy.Domain.ModelStatus;

@Component
class AiClient {
    private final ObjectMapper json;
    private final RestClient.Builder client;
    private final StudyBuddyApplication.Settings settings;
    private final String provider;

    AiClient(ObjectMapper json, RestClient.Builder client, StudyBuddyApplication.Settings settings) {
        this.json = json;
        this.client = client;
        this.settings = settings;
        provider = settings.aiProvider().strip().toLowerCase(Locale.ROOT);
        if (!provider.equals("openai") && !provider.equals("ollama")) {
            throw new IllegalArgumentException("AI_PROVIDER musí byť openai alebo ollama.");
        }
        if (provider.equals("ollama") && settings.ollamaContextWindow() < 4096) {
            throw new IllegalArgumentException("OLLAMA_CONTEXT_WINDOW musí byť aspoň 4096.");
        }
    }

    ModelStatus status() {
        boolean openai = provider.equals("openai");
        boolean configured = openai ? !settings.openaiApiKey().isBlank() : !settings.ollamaModel().isBlank();
        return new ModelStatus(provider, openai ? settings.openaiModel() : settings.ollamaModel(),
                configured, openai && configured);
    }

    int inputBudget() {
        return provider.equals("openai") ? 62_000 : Math.min(42_000, settings.ollamaContextWindow() * 3 / 4);
    }

    JsonNode schema(String definition) {
        try {
            return json.readTree(definition);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Chybná schéma AI.", e);
        }
    }

    JsonNode complete(String name, String instructions, Object data, JsonNode schema, Path attachment) {
        if (!status().configured()) {
            if (provider.equals("openai")) {
                throw new Failure("Doplň OPENAI_API_KEY v súbore .env, reštartuj aplikáciu a spusti spracovanie znova.");
            }
            throw new Failure("V súbore .env nastav názov lokálneho modelu v OLLAMA_MODEL.");
        }
        try {
            String input = json.writeValueAsString(data);
            String answer = provider.equals("openai")
                    ? fromOpenAi(name, instructions, input, schema, attachment)
                    : fromOllama(instructions, input, schema, name.equals("studybuddy_grade"));
            if (answer.isBlank()) throw new Failure("Model nevrátil úplný výsledok. Skús spracovanie znova.");
            return json.readTree(answer);
        } catch (RestClientResponseException e) {
            throw switch (e.getStatusCode().value()) {
                case 401, 403 -> new Failure("Model odmietol prístup. Skontroluj API kľúč a prístup k modelu.");
                case 404 -> new Failure("Nastavený model sa nenašiel. Skontroluj jeho názov a adresu služby.");
                case 429 -> new Failure("Služba dosiahla svoj limit. Skontroluj využitie API alebo skús o chvíľu znova.");
                default -> new Failure("Služba AI vrátila chybu (" + e.getStatusCode().value() + "). Skús znova.");
            };
        } catch (RestClientException e) {
            throw new Failure("K službe AI sa nepodarilo pripojiť. Skontroluj pripojenie a nastavenie poskytovateľa.");
        } catch (JsonProcessingException e) {
            throw new Failure("Model vrátil neplatný formát. Skús znova alebo zvoľ iný model.");
        } catch (IOException e) {
            throw new Failure("Súbor pre spracovanie obrázkov sa nepodarilo načítať.");
        }
    }

    private String fromOpenAi(String name, String instructions, String input, JsonNode schema, Path attachment)
            throws IOException {
        var userContent = json.createArrayNode();
        if (attachment != null) {
            String bytes = Base64.getEncoder().encodeToString(Files.readAllBytes(attachment));
            userContent.addObject().put("type", "input_file")
                    .put("filename", "study-material.pdf")
                    .put("file_data", "data:application/pdf;base64," + bytes);
        }
        userContent.addObject().put("type", "input_text").put("text", input);
        var body = json.createObjectNode();
        body.put("model", settings.openaiModel());
        body.put("instructions", instructions);
        body.put("max_output_tokens", name.equals("studybuddy_grade") ? 1_800 : 12_000);
        body.put("store", false);
        body.putArray("input").addObject().put("role", "user").set("content", userContent);
        var format = body.putObject("text").putObject("format");
        format.put("type", "json_schema").put("name", name).put("strict", true).set("schema", schema);

        JsonNode response = client.build().post()
                .uri(endpoint(settings.openaiBaseUrl(), "/responses"))
                .headers(headers -> headers.setBearerAuth(settings.openaiApiKey().strip()))
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(JsonNode.class);
        if (response == null || !response.path("status").asText().equals("completed")) {
            throw new Failure("GPT nedokončil spracovanie. Skús znova alebo rozdeľ podklad na menšie časti.");
        }
        var result = new StringBuilder();
        for (JsonNode message : response.path("output")) {
            for (JsonNode item : message.path("content")) {
                if (item.path("type").asText().equals("output_text")) result.append(item.path("text").asText());
            }
        }
        return result.toString();
    }

    private String fromOllama(String instructions, String input, JsonNode schema, boolean grading) {
        var body = json.createObjectNode();
        body.put("model", settings.ollamaModel()).put("stream", false).put("think", false);
        body.set("format", schema);
        body.set("options", json.valueToTree(Map.of("temperature", 0.1,
                "num_ctx", settings.ollamaContextWindow(), "num_predict",
                grading ? 768 : Math.min(7_500, settings.ollamaContextWindow() / 2))));
        var messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", instructions);
        messages.addObject().put("role", "user").put("content", input);
        JsonNode response = client.build().post()
                .uri(endpoint(settings.ollamaBaseUrl(), "/api/chat"))
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(JsonNode.class);
        return response == null ? "" : response.path("message").path("content").asText("");
    }

    private URI endpoint(String baseUrl, String path) {
        return URI.create(baseUrl.strip().replaceAll("/+$", "") + path);
    }

    static class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
