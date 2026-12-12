package sk.studybuddy;

import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static sk.studybuddy.Domain.*;

@Service
class StudyService {
    private static final int QUESTIONS_TO_VERIFY = 3;
    private static final int HISTORY_POINTS = 12;
    private static final MathContext SCORE_PRECISION = MathContext.DECIMAL128;
    private static final long FILE_LIMIT = 20L * 1024 * 1024;
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(StudyService.class);

    private final StudyStore store;
    private final DocumentReader reader;
    private final QuizGenerator generator;
    private final ResultsPdf resultsPdf;
    private final DemoData demo;
    private final AiClient ai;
    private final ThreadPoolTaskExecutor jobs;
    private final StudyBuddyApplication.Settings settings;

    StudyService(StudyStore store, DocumentReader reader, QuizGenerator generator, AiClient ai,
                 ThreadPoolTaskExecutor jobs, StudyBuddyApplication.Settings settings, ResultsPdf resultsPdf, DemoData demo) {
        this.store = store;
        this.reader = reader;
        this.generator = generator;
        this.resultsPdf = resultsPdf;
        this.demo = demo;
        this.ai = ai;
        this.jobs = jobs;
        this.settings = settings;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() throws IOException {
        store.cleanDeletedUploads();
        if (settings.demoEnabled() && !store.demoSeeded()) {
            demo.seed();
            store.markDemoSeeded();
        }
        for (String materialId : store.interruptedJobs()) enqueue(materialId);
    }

    Workspace workspace() {
        return new Workspace(store.folders(), store.scales(), ai.status());
    }

    Scale createScale(String name, List<Band> bands) {
        String title = required(name, 70, "Zadaj názov stupnice.");
        if (bands == null || bands.isEmpty() || bands.size() > 25) {
            throw bad("Stupnica musí mať 1 až 25 pásiem.");
        }
        var savedBands = new ArrayList<Band>();
        var boundaries = new HashSet<Integer>();
        for (Band band : bands) {
            if (band == null || band.min() == null || band.min() < 0 || band.min() > 100 || !boundaries.add(band.min())) {
                throw bad("Dolná hranica musí byť jedinečné celé číslo od 0 do 100.");
            }
            if (band.color() == null || !band.color().matches("#[a-fA-F0-9]{6}")) {
                throw bad("Pre každé pásmo vyber farbu vo formáte #RRGGBB.");
            }
            String label = band.label() == null ? "" : band.label().strip();
            if (label.length() > 24) throw bad("Označenie pásma môže mať najviac 24 znakov.");
            savedBands.add(new Band(band.min(), band.color().toUpperCase(Locale.ROOT), label));
        }
        if (!boundaries.contains(0)) throw bad("Prvé pásmo musí začínať od 0 %.");
        savedBands.sort(Comparator.comparingInt(Band::min));
        var scale = new Scale(id(), title, List.copyOf(savedBands), false);
        store.saveScale(scale);
        return scale;
    }

    Folder saveFolder(String id, String name, String scaleId, Integer coverageTarget) {
        Folder current = id == null ? null : folder(id);
        String title = required(name, 90, "Zadaj názov zložky.");
        String scale = (scaleId != null && !scaleId.isBlank()) ? scaleId
                : current == null ? StudyStore.STANDARD : current.scaleId();
        if (!store.scaleExists(scale)) throw bad("Vyber existujúcu stupnicu.");
        int defaultTarget = current == null ? DEFAULT_COVERAGE_TARGET : current.coverageTarget();
        var saved = new Folder(current == null ? id() : current.id(), title, scale,
                coverageTarget(coverageTarget, defaultTarget));
        if (current == null) store.insertFolder(saved);
        else store.updateFolder(saved);
        return saved;
    }

    FolderOverview overview(String id) {
        Folder folder = folder(id);
        return new FolderOverview(folder, store.materials(id).stream()
                .map(material -> summary(material, material.content() == null ? Map.of() : store.latestPoints(material.id())))
                .toList());
    }

    void deleteFolder(String id) {
        store.deleteFolder(id);
        store.cleanDeletedUploads();
    }

    void deleteMaterial(String id) {
        store.deleteMaterial(id);
        store.cleanDeletedUploads();
    }

    MaterialDetail detail(String id) {
        Material material = material(id);
        ProgressHistory history = progressHistory(material);
        Map<String, Integer> points = history.latestPoints();
        var topics = new ArrayList<TopicView>();
        if (material.content() != null) {
            for (Topic topic : material.content().topics()) {
                var views = new ArrayList<SubtopicView>();
                for (Subtopic subtopic : topic.subtopics()) {
                    var sourceIds = subtopic.questions().stream().flatMap(question -> question.sourceIds().stream()).toList();
                    views.add(new SubtopicView(subtopic.id(), subtopic.name(), subtopic.questions().size(),
                            subtopicProgress(subtopic, points), labels(material, sourceIds),
                            List.copyOf(history.subtopics().getOrDefault(subtopic.id(), List.of()))));
                }
                topics.add(new TopicView(topic.id(), topic.name(), aggregate(topic.subtopics(), points), views));
            }
        }
        return new MaterialDetail(summary(material, points), folder(material.folderId()), topics,
                QuizCoverage.forMaterial(material));
    }

    MaterialSummary upload(String folderId, MultipartFile file, boolean useImages, Integer coverageTarget) throws IOException {
        Folder folder = folder(folderId);
        if (file.isEmpty() || file.getSize() > FILE_LIMIT) {
            throw bad("Vyber neprázdny súbor s veľkosťou najviac 20 MB.");
        }
        String inputName = Objects.requireNonNullElse(file.getOriginalFilename(), "").replace('\\', '/');
        String filename = required(inputName.substring(inputName.lastIndexOf('/') + 1)
                .replaceAll("\\p{Cntrl}", ""), 240, "Súbor musí mať názov.");
        var type = MaterialType.fromName(filename);
        if (useImages && type != MaterialType.PDF) throw bad("Obrázkové spracovanie je dostupné pri PDF.");
        var material = new Material(id(), folderId, filename, type, MaterialState.QUEUED, file.getSize(),
                System.currentTimeMillis(), false, useImages, null, null,
                coverageTarget(coverageTarget, folder.coverageTarget()));
        Path destination = store.file(material);
        try {
            file.transferTo(destination);
            store.insertMaterial(material);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(destination);
            throw e;
        }
        enqueue(material.id());
        return summary(material(material.id()), Map.of());
    }

    MaterialSummary retry(String id) {
        Material current = material(id);
        Coverage coverage = QuizCoverage.forMaterial(current);
        boolean canExpand = current.state() == MaterialState.READY && !current.sample()
                && coverage != null && !coverage.reachedTarget();
        if ((current.state() != MaterialState.FAILED && !canExpand)
                || !store.changeState(id, current.state(), MaterialState.QUEUED, null, current.content())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Spracovanie sa dá zopakovať po chybe alebo doplniť, kým podklad nedosiahne cieľ pokrytia.");
        }
        enqueue(id);
        Material queued = material(id);
        return summary(queued, queued.content() == null ? Map.of() : store.latestPoints(id));
    }

    private int coverageTarget(Integer target, int fallback) {
        if (target == null) return fallback;
        if (target < 1 || target > 100) throw bad("Cieľ pokrytia musí byť od 1 do 100 %.");
        return target;
    }

    Material material(String id) {
        return store.material(id).orElseThrow(() -> missing("Podklad sa nenašiel."));
    }

    Path original(Material material) {
        Path path = store.file(material);
        if (!Files.isRegularFile(path)) throw missing("Pôvodný súbor sa nenašiel.");
        return path;
    }

    ResultsPdf.Export resultsPdf(Material material, MultipartFile layout) throws IOException {
        if (material.state() != MaterialState.READY || material.content() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Na export PDF počkaj, kým bude podklad pripravený.");
        }
        return resultsPdf.create(material, store.latestPoints(material.id()), original(material), layout);
    }

    Source source(String materialId, String sourceId) {
        return ready(materialId).content().sources().stream()
                .filter(source -> source.id().equals(sourceId)).findFirst()
                .orElseThrow(() -> missing("Úryvok sa nenašiel."));
    }

    Quiz quiz(String materialId, String topicId, String subtopicId) {
        Material material = ready(materialId);
        var questions = quizQuestions(material, topicId, subtopicId, true);
        if (questions.isEmpty()) throw missing("Pre vybranú tému sa nenašli otázky.");
        String title = material.fileName();
        if (topicId != null) title = questions.getFirst().topic();
        if (subtopicId != null) title = questions.getFirst().subtopic();
        Collections.shuffle(questions);
        return new Quiz(title, List.copyOf(questions));
    }

    List<ExamMaterial> examMaterials() {
        boolean includeOpen = ai.status().configured();
        return store.readyMaterials().stream()
                .map(material -> new ExamMaterial(material.id(), material.folderId(), material.fileName(),
                        material.type(), quizQuestions(material, null, null, includeOpen).size()))
                .filter(material -> material.questionCount() > 0)
                .toList();
    }

    List<ExamItem> examQuestions(List<String> materialIds, Integer questionCount) {
        if (materialIds == null || materialIds.isEmpty()
                || materialIds.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw bad("Vyber aspoň jeden podklad.");
        }
        var selected = new LinkedHashSet<>(materialIds);
        if (questionCount == null || questionCount < selected.size()) {
            throw bad("Vyber aspoň jednu otázku na každý podklad.");
        }

        boolean includeOpen = ai.status().configured();
        var exam = new ArrayList<ExamPick>();
        var remaining = new ArrayList<ExamPick>();
        for (String id : selected) {
            Material material = ready(id);
            var questions = quizQuestions(material, null, null, includeOpen);
            if (questions.isEmpty()) throw bad("Podklad " + material.fileName() + " nemá dostupné otázky na skúšku.");
            Collections.shuffle(questions);
            exam.add(new ExamPick(material, questions.getFirst()));
            for (QuizQuestion question : questions.subList(1, questions.size())) {
                remaining.add(new ExamPick(material, question));
            }
        }
        int additional = questionCount - exam.size();
        if (additional > remaining.size()) throw bad("Vo vybraných podkladoch nie je dosť dostupných otázok.");
        Collections.shuffle(remaining);
        exam.addAll(remaining.subList(0, additional));
        Collections.shuffle(exam);
        return exam.stream().map(this::snapshotExamItem).toList();
    }

    private ExamItem snapshotExamItem(ExamPick pick) {
        Material material = pick.material();
        QuizQuestion view = pick.question();
        Question question = subtopics(material).stream().flatMap(subtopic -> subtopic.questions().stream())
                .filter(item -> item.id().equals(view.id())).findFirst().orElseThrow();
        return new ExamItem(new ExamQuestion(material.id(), material.fileName(), material.type(), view),
                question, material.sample(), matchingSources(material.content().sources(), question));
    }

    private record ExamPick(Material material, QuizQuestion question) {}

    private List<QuizQuestion> quizQuestions(Material material, String topicId, String subtopicId, boolean includeOpen) {
        var questions = new ArrayList<QuizQuestion>();
        for (Topic topic : material.content().topics()) {
            if (topicId != null && !topic.id().equals(topicId)) continue;
            for (Subtopic subtopic : topic.subtopics()) {
                if (subtopicId != null && !subtopic.id().equals(subtopicId)) continue;
                for (Question question : subtopic.questions()) {
                    if (question.kind() == QuestionKind.OPEN && !includeOpen && !material.sample()) continue;
                    questions.add(new QuizQuestion(question.id(), topic.name(), subtopic.name(),
                            question.kind(), question.prompt(), question.options()));
                }
            }
        }
        return questions;
    }

    AnswerResult answer(String materialId, String questionId, String requestId, String answer) {
        Material material = ready(materialId);
        var subtopic = subtopics(material).stream()
                .filter(leaf -> leaf.questions().stream().anyMatch(question -> question.id().equals(questionId)))
                .findFirst().orElseThrow(() -> missing("Otázka k tomuto podkladu sa nenašla."));
        Question question = subtopic.questions().stream()
                .filter(item -> item.id().equals(questionId)).findFirst().orElseThrow();
        String response = required(answer, 4_000, "Zadaj odpoveď.");
        String attemptId = attemptId(requestId);
        var existing = store.attempt(attemptId).orElse(null);
        if (existing == null) {
            long submittedAt = System.currentTimeMillis();
            var grade = grade(question, material.sample(), material.content().sources(), response);
            store.saveAttempt(new Attempt(attemptId, materialId, questionId, response, grade.halfPoints(),
                    grade.feedback(), submittedAt));
            existing = store.attempt(attemptId).orElseThrow(() -> missing("Podklad sa nenašiel."));
        }
        if (!existing.materialId().equals(materialId) || !existing.questionId().equals(questionId)
                || !existing.answer().equals(response)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tento pokus je už uložený s inou odpoveďou.");
        }
        var points = store.latestPoints(materialId);
        return new AnswerResult(existing.halfPoints(), existing.feedback(), question.modelAnswer(),
                question.explanation(), labels(material, question.sourceIds()), subtopicProgress(subtopic, points),
                aggregate(subtopics(material), points));
    }

    String validateExamAnswer(Question question, String answer) {
        if (answer == null || answer.isBlank()) return "";
        String response = required(answer, 4_000, "Zadaj odpoveď.");
        if (question.kind() == QuestionKind.CHOICE) option(response, question.options().size());
        return response;
    }

    QuizGenerator.Grade grade(Question question, boolean sample, List<Source> sources, String response) {
        if (question.kind() == QuestionKind.CHOICE) {
            return option(response, question.options().size()) == question.correctIndex()
                    ? new QuizGenerator.Grade(2, "Správna odpoveď.")
                    : new QuizGenerator.Grade(0, "Pozri si správnu odpoveď a vysvetlenie.");
        }
        if (sample) return DemoData.grade(question, response);
        return generator.grade(question, matchingSources(sources, question), response);
    }

    private List<Source> matchingSources(List<Source> sources, Question question) {
        return sources.stream().filter(source -> question.sourceIds().contains(source.id())).toList();
    }

    private void enqueue(String id) {
        try {
            jobs.execute(() -> process(id));
        } catch (TaskRejectedException e) {
            store.material(id).ifPresent(material -> fail(material, MaterialState.QUEUED,
                    "Spracúva sa veľa podkladov. Skús spracovanie znova o chvíľu."));
        }
    }

    private void process(String id) {
        Material material = store.material(id).orElse(null);
        if (material == null || !store.changeState(id, MaterialState.QUEUED, MaterialState.PROCESSING, null, material.content())) return;
        try {
            Path file = original(material);
            var sources = material.content() == null ? reader.read(file, material.type()) : material.content().sources();
            var result = generator.generate(material, sources, file);
            store.changeState(id, MaterialState.PROCESSING, MaterialState.READY, result.warning(), result.content());
        } catch (AiClient.Failure | IllegalArgumentException e) {
            fail(material, MaterialState.PROCESSING, e.getMessage());
        } catch (IOException e) {
            fail(material, MaterialState.PROCESSING,
                    "Podklad sa nepodarilo prečítať. Skontroluj formát a či sa dá otvoriť bez hesla.");
        } catch (RuntimeException e) {
            LOG.error("Spracovanie podkladu {} zlyhalo: {}", id, e.getClass().getSimpleName());
            fail(material, MaterialState.PROCESSING, "Spracovanie podkladu zlyhalo. Skús znova.");
        }
    }

    private void fail(Material material, MaterialState before, String error) {
        MaterialState after = material.content() == null ? MaterialState.FAILED : MaterialState.READY;
        store.changeState(material.id(), before, after, error, material.content());
    }

    private Folder folder(String id) {
        return store.folder(id).orElseThrow(() -> missing("Zložka sa nenašla."));
    }

    private Material ready(String id) {
        Material material = material(id);
        if (material.state() != MaterialState.READY || material.content() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Podklad ešte nie je pripravený na kvíz.");
        }
        return material;
    }

    private MaterialSummary summary(Material material, Map<String, Integer> points) {
        return new MaterialSummary(material.id(), material.folderId(), material.fileName(), material.type(),
                material.state(), material.size(), material.createdAt(), material.sample(), material.error(),
                aggregate(subtopics(material), points));
    }

    private List<Subtopic> subtopics(Material material) {
        if (material.content() == null) return List.of();
        return material.content().topics().stream().flatMap(topic -> topic.subtopics().stream()).toList();
    }

    private ProgressHistory progressHistory(Material material) {
        var latest = new HashMap<String, Integer>();
        var history = new HashMap<String, List<ScorePoint>>();
        if (material.content() == null) return new ProgressHistory(latest, history);

        var byQuestion = new HashMap<String, Subtopic>();
        for (Subtopic subtopic : subtopics(material)) {
            for (Question question : subtopic.questions()) byQuestion.put(question.id(), subtopic);
        }
        for (ScoredAttempt attempt : store.answerHistory(material.id())) {
            Subtopic subtopic = byQuestion.get(attempt.questionId());
            if (subtopic == null) continue;
            latest.put(attempt.questionId(), attempt.halfPoints());
            var series = history.computeIfAbsent(subtopic.id(), key -> new ArrayList<>());
            var point = new ScorePoint(attempt.createdAt(), subtopicProgress(subtopic, latest).percent());
            if (!series.isEmpty() && series.getLast().createdAt() == point.createdAt()) {
                series.set(series.size() - 1, point);
            } else {
                series.add(point);
                if (series.size() > HISTORY_POINTS) series.removeFirst();
            }
        }
        return new ProgressHistory(latest, history);
    }

    private record ProgressHistory(Map<String, Integer> latestPoints, Map<String, List<ScorePoint>> subtopics) {}

    private Progress aggregate(List<Subtopic> subtopics, Map<String, Integer> points) {
        int answered = 0;
        int verified = 0;
        BigDecimal sum = BigDecimal.ZERO;
        for (Subtopic subtopic : subtopics) {
            Progress progress = subtopicProgress(subtopic, points);
            answered += progress.answered();
            if (progress.verified() > 0) {
                verified++;
                sum = sum.add(progress.percent());
            }
        }
        BigDecimal percent = verified == 0 ? null : sum.divide(BigDecimal.valueOf(verified), SCORE_PRECISION);
        return new Progress(percent, answered, verified, subtopics.size());
    }

    private Progress subtopicProgress(Subtopic subtopic, Map<String, Integer> points) {
        int sum = 0;
        int answered = 0;
        for (Question question : subtopic.questions()) {
            Integer value = points.get(question.id());
            if (value != null) {
                sum += value;
                answered++;
            }
        }
        BigDecimal percent = answered == 0 ? null : BigDecimal.valueOf(sum * 50L)
                .divide(BigDecimal.valueOf(answered), SCORE_PRECISION);
        return new Progress(percent, answered, answered >= QUESTIONS_TO_VERIFY ? 1 : 0, 1);
    }

    private List<SourceLabel> labels(Material material, List<String> ids) {
        var included = new HashSet<>(ids);
        return material.content().sources().stream().filter(source -> included.contains(source.id()))
                .map(source -> new SourceLabel(source.id(), source.position(), source.label()))
                .toList();
    }

    private String required(String value, int limit, String message) {
        if (value == null || value.isBlank()) throw bad(message);
        if (value.strip().length() > limit) throw bad("Text môže mať najviac " + limit + " znakov.");
        return value.strip();
    }

    private String attemptId(String value) {
        try {
            return UUID.fromString(Objects.requireNonNullElse(value, "")).toString();
        } catch (IllegalArgumentException e) {
            throw bad("Identifikátor pokusu je neplatný.");
        }
    }

    private int option(String answer, int size) {
        try {
            int index = Integer.parseInt(answer);
            if (index >= 0 && index < size) return index;
        } catch (NumberFormatException ignored) {
            // Only a valid option index represents a multiple-choice answer.
        }
        throw bad("Vyber jednu z možností.");
    }

    private ResponseStatusException bad(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }

    private ResponseStatusException missing(String text) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, text);
    }
}
