package sk.studybuddy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class Domain {
    private Domain() {}

    static String id() {
        return UUID.randomUUID().toString();
    }

    enum MaterialType {
        PDF("pdf"), WORD("docx"), PRESENTATION("pptx");

        final String extension;

        MaterialType(String extension) {
            this.extension = extension;
        }

        static MaterialType fromName(String name) {
            String filename = name.toLowerCase(Locale.ROOT);
            for (MaterialType type : values()) {
                if (filename.endsWith("." + type.extension)) return type;
            }
            throw new IllegalArgumentException("Vyber súbor vo formáte PDF, DOCX alebo PPTX.");
        }
    }

    enum MaterialState { QUEUED, PROCESSING, READY, FAILED }
    enum QuestionKind { CHOICE, OPEN }

    record Band(Integer min, String color, String label) {}
    record Scale(String id, String name, List<Band> bands, boolean builtIn) {}
    record Folder(String id, String name, String scaleId) {}
    record ModelStatus(String provider, String model, boolean configured, boolean pdfImages) {}

    record Source(String id, int position, String label, String text) {}
    record SourceLabel(String id, int position, String label) {}

    record Question(String id, QuestionKind kind, String prompt, List<String> options, int correctIndex,
                    String modelAnswer, List<String> criteria, String explanation, List<String> sourceIds) {}
    record Subtopic(String id, String name, List<Question> questions) {}
    record Topic(String id, String name, List<Subtopic> subtopics) {}
    record StudyContent(List<Source> sources, List<Topic> topics) {}

    record Material(String id, String folderId, String fileName, MaterialType type, MaterialState state,
                    long size, long createdAt, boolean sample, boolean useImages, String error, StudyContent content) {}

    record Attempt(String id, String materialId, String questionId, String answer, int halfPoints,
                   String feedback, long createdAt) {}

    record Progress(BigDecimal percent, int answered, int verified, int total) {}

    record MaterialSummary(String id, String folderId, String fileName, MaterialType type, MaterialState state,
                           long size, long createdAt, boolean sample, String error, Progress progress) {}
    record SubtopicView(String id, String name, int questionCount, Progress progress, List<SourceLabel> sources) {}
    record TopicView(String id, String name, Progress progress, List<SubtopicView> subtopics) {}
    record MaterialDetail(MaterialSummary material, Folder folder, List<TopicView> topics) {}
    record FolderOverview(Folder folder, List<MaterialSummary> materials) {}
    record Workspace(List<Folder> folders, List<Scale> scales, ModelStatus model) {}

    record QuizQuestion(String id, String topic, String subtopic, QuestionKind kind, String prompt, List<String> options) {}
    record Quiz(String title, List<QuizQuestion> questions) {}
    record AnswerResult(int halfPoints, String feedback, String modelAnswer, String explanation,
                        List<SourceLabel> sources, Progress subtopicProgress, Progress materialProgress) {}
}
