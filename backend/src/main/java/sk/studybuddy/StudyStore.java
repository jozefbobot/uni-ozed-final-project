package sk.studybuddy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static sk.studybuddy.Domain.*;

@Repository
class StudyStore {
    static final String STANDARD = "standard";
    static final String FPVAI = "fpvai";
    private static final TypeReference<List<Band>> BAND_LIST = new TypeReference<>() {};
    private static final Logger LOG = LoggerFactory.getLogger(StudyStore.class);

    private final ObjectMapper json;
    private final StudyBuddyApplication.Settings settings;
    private final Path directory;
    private final String url;
    private final boolean sqlite;

    StudyStore(ObjectMapper json, StudyBuddyApplication.Settings settings) {
        this.json = json;
        this.settings = settings;
        directory = Path.of(settings.dataDir()).toAbsolutePath().normalize();
        url = settings.databaseUrl().isBlank() ? "jdbc:sqlite:" + directory.resolve("studybuddy.db") : settings.databaseUrl();
        sqlite = url.startsWith("jdbc:sqlite:");
    }

    @PostConstruct
    void initialize() throws SQLException, IOException {
        Files.createDirectories(directory.resolve("uploads"));
        try (var conn = connection(); var statement = conn.createStatement()) {
            if (sqlite) statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS grading_scale (
                      id TEXT PRIMARY KEY, name TEXT NOT NULL, bands TEXT NOT NULL, built_in BOOLEAN NOT NULL)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_folder (
                      id TEXT PRIMARY KEY, name TEXT NOT NULL,
                      scale_id TEXT NOT NULL REFERENCES grading_scale (id),
                      coverage_target INTEGER NOT NULL DEFAULT %d CHECK (coverage_target BETWEEN 1 AND 100))
                    """.formatted(DEFAULT_COVERAGE_TARGET));
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_material (
                      id TEXT PRIMARY KEY, folder_id TEXT NOT NULL REFERENCES study_folder (id),
                      file_name TEXT NOT NULL, file_type TEXT NOT NULL, state TEXT NOT NULL,
                      file_size BIGINT NOT NULL, created_at BIGINT NOT NULL,
                      sample BOOLEAN NOT NULL, use_images BOOLEAN NOT NULL, error TEXT, content TEXT,
                      coverage_target INTEGER NOT NULL DEFAULT %d CHECK (coverage_target BETWEEN 1 AND 100))
                    """.formatted(DEFAULT_COVERAGE_TARGET));
            ensureCoverageTarget(conn, "study_folder");
            ensureCoverageTarget(conn, "study_material");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_attempt (
                      id TEXT PRIMARY KEY, material_id TEXT NOT NULL REFERENCES study_material (id),
                      question_id TEXT NOT NULL, answer TEXT NOT NULL,
                      half_points INTEGER NOT NULL CHECK (half_points BETWEEN 0 AND 2),
                      feedback TEXT NOT NULL, created_at BIGINT NOT NULL)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_exam (
                      id TEXT PRIMARY KEY, started_at BIGINT NOT NULL, deadline BIGINT, submitted_at BIGINT,
                      question_count INTEGER NOT NULL, answered_count INTEGER NOT NULL DEFAULT 0,
                      material_names TEXT NOT NULL, questions TEXT NOT NULL, answers TEXT)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_exam_mark (
                      exam_id TEXT NOT NULL REFERENCES study_exam (id) ON DELETE CASCADE,
                      position INTEGER NOT NULL, half_points INTEGER NOT NULL CHECK (half_points BETWEEN 0 AND 2),
                      feedback TEXT NOT NULL, PRIMARY KEY (exam_id, position))
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_upload_cleanup (
                      material_id TEXT PRIMARY KEY, file_type TEXT NOT NULL)
                    """);
            statement.execute("CREATE TABLE IF NOT EXISTS study_setup (name TEXT PRIMARY KEY)");
            statement.execute("CREATE INDEX IF NOT EXISTS material_folder ON study_material (folder_id, created_at)");
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS attempt_question
                    ON study_attempt (material_id, question_id, created_at, id)
                    """);
        }
        saveScale(new Scale(STANDARD, "Štandardná", List.of(
                new Band(0, "#D94E5C", ""), new Band(50, "#DB782C", ""),
                new Band(65, "#D6AA20", ""), new Band(80, "#269769", "")), true));
        saveScale(new Scale(FPVAI, "FPVaI", List.of(
                new Band(0, "#D94E5C", "FX"), new Band(70, "#DB782C", "E"),
                new Band(80, "#D6AA20", "D"), new Band(85, "#D6AA20", "C"),
                new Band(90, "#269769", "B"), new Band(95, "#269769", "A")), true));
    }

    private void ensureCoverageTarget(Connection conn, String table) throws SQLException {
        if (hasCoverageTarget(conn, table)) return;
        try (var statement = conn.createStatement()) {
            statement.execute("""
                    ALTER TABLE %s ADD COLUMN coverage_target INTEGER NOT NULL DEFAULT %d
                    CHECK (coverage_target BETWEEN 1 AND 100)
                    """.formatted(table, DEFAULT_COVERAGE_TARGET));
        } catch (SQLException failure) {
            if (!hasCoverageTarget(conn, table)) throw failure;
        }
    }

    private boolean hasCoverageTarget(Connection conn, String table) throws SQLException {
        try (var columns = conn.getMetaData().getColumns(null, conn.getSchema(), table, "coverage_target")) {
            return columns.next();
        }
    }

    Path file(Material material) {
        return file(material.id(), material.type());
    }

    private Path file(String materialId, MaterialType type) {
        return directory.resolve("uploads").resolve(materialId + "." + type.extension);
    }

    boolean demoSeeded() {
        return first("SELECT name FROM study_setup WHERE name = 'demo'", row -> row.getString(1)).isPresent();
    }

    void markDemoSeeded() {
        update("INSERT INTO study_setup (name) VALUES ('demo') ON CONFLICT (name) DO NOTHING");
    }

    List<Scale> scales() {
        return query("""
                SELECT id, name, bands, built_in FROM grading_scale
                ORDER BY CASE id WHEN 'standard' THEN 0 WHEN 'fpvai' THEN 1 ELSE 2 END, name
                """, row -> new Scale(row.getString("id"), row.getString("name"),
                decode(row.getString("bands"), BAND_LIST), row.getBoolean("built_in")));
    }

    boolean scaleExists(String id) {
        return !query("SELECT id FROM grading_scale WHERE id = ?", row -> row.getString(1), id).isEmpty();
    }

    void saveScale(Scale scale) {
        update("INSERT INTO grading_scale VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                scale.id(), scale.name(), encode(scale.bands()), scale.builtIn());
    }

    List<Folder> folders() {
        return query("SELECT * FROM study_folder ORDER BY name, id", this::readFolder);
    }

    Optional<Folder> folder(String id) {
        return first("SELECT * FROM study_folder WHERE id = ?", this::readFolder, id);
    }

    void insertFolder(Folder folder) {
        update("""
                INSERT INTO study_folder (id, name, scale_id, coverage_target)
                VALUES (?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
                """, folder.id(), folder.name(), folder.scaleId(), folder.coverageTarget());
    }

    void updateFolder(Folder folder) {
        update("UPDATE study_folder SET name = ?, scale_id = ?, coverage_target = ? WHERE id = ?",
                folder.name(), folder.scaleId(), folder.coverageTarget(), folder.id());
    }

    void deleteFolder(String id) { delete(id, true); }

    void deleteMaterial(String id) { delete(id, false); }

    private void delete(String id, boolean folder) {
        String selection = folder ? "folder_id = ?" : "id = ?";
        try (var conn = connection()) {
            conn.setAutoCommit(false);
            try {
                update(conn, "DELETE FROM study_attempt WHERE material_id IN (SELECT id FROM study_material WHERE "
                        + selection + ")", id);
                try (var delete = conn.prepareStatement("DELETE FROM study_material WHERE " + selection + " RETURNING id, file_type");
                     var pending = conn.prepareStatement("""
                             INSERT INTO study_upload_cleanup (material_id, file_type) VALUES (?, ?)
                             ON CONFLICT (material_id) DO NOTHING
                             """)) {
                    delete.setString(1, id);
                    try (var rows = delete.executeQuery()) {
                        while (rows.next()) {
                            pending.setString(1, rows.getString("id"));
                            pending.setString(2, rows.getString("file_type"));
                            pending.addBatch();
                        }
                    }
                    pending.executeBatch();
                }
                if (folder) update(conn, "DELETE FROM study_folder WHERE id = ?", id);
                conn.commit();
            } catch (SQLException | RuntimeException failure) {
                try { conn.rollback(); }
                catch (SQLException rollback) { failure.addSuppressed(rollback); }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Záznamy sa nepodarilo odstrániť.", failure);
        }
    }

    void cleanDeletedUploads() {
        var uploads = query("SELECT material_id, file_type FROM study_upload_cleanup", row ->
                new DeletedUpload(row.getString("material_id"), MaterialType.valueOf(row.getString("file_type"))));
        for (DeletedUpload upload : uploads) {
            try {
                Files.deleteIfExists(file(upload.id(), upload.type()));
                update("DELETE FROM study_upload_cleanup WHERE material_id = ?", upload.id());
            } catch (IOException failure) {
                LOG.warn("Súbor odstráneného podkladu {} sa zatiaľ nepodarilo zmazať.", upload.id());
            }
        }
    }

    private record DeletedUpload(String id, MaterialType type) {}

    List<Material> materials(String folderId) {
        return query("SELECT * FROM study_material WHERE folder_id = ? ORDER BY created_at DESC, id",
                this::readMaterial, folderId);
    }

    List<Material> readyMaterials() {
        return query("""
                SELECT * FROM study_material WHERE state = 'READY' AND content IS NOT NULL ORDER BY file_name, id
                """, this::readMaterial);
    }

    Optional<Material> material(String id) {
        return first("SELECT * FROM study_material WHERE id = ?", this::readMaterial, id);
    }

    void insertMaterial(Material material) {
        update("""
                INSERT INTO study_material (id, folder_id, file_name, file_type, state, file_size, created_at,
                    sample, use_images, error, content, coverage_target)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
                """,
                material.id(), material.folderId(), material.fileName(), material.type().name(), material.state().name(),
                material.size(), material.createdAt(), material.sample(), material.useImages(), material.error(),
                material.content() == null ? null : encode(material.content()), material.coverageTarget());
    }

    boolean changeState(String id, MaterialState before, MaterialState after, String error, StudyContent content) {
        return update("UPDATE study_material SET state = ?, error = ?, content = ? WHERE id = ? AND state = ?",
                after.name(), error, content == null ? null : encode(content), id, before.name()) == 1;
    }

    List<String> interruptedJobs() {
        update("UPDATE study_material SET state = 'QUEUED' WHERE state = 'PROCESSING'");
        return query("SELECT id FROM study_material WHERE state = 'QUEUED' ORDER BY created_at",
                row -> row.getString("id"));
    }

    Map<String, Integer> latestPoints(String materialId) {
        var points = new LinkedHashMap<String, Integer>();
        query("""
                SELECT question_id, half_points FROM (
                  SELECT question_id, half_points,
                    ROW_NUMBER() OVER (PARTITION BY question_id ORDER BY created_at DESC, id DESC) AS answer_order
                  FROM study_attempt WHERE material_id = ?
                ) AS recent WHERE answer_order = 1
                """, row -> Map.entry(row.getString("question_id"), row.getInt("half_points")), materialId)
                .forEach(entry -> points.put(entry.getKey(), entry.getValue()));
        return points;
    }

    List<ScoredAttempt> answerHistory(String materialId) {
        return query("""
                SELECT question_id, half_points, created_at FROM study_attempt
                WHERE material_id = ? ORDER BY created_at, id
                """, row -> new ScoredAttempt(row.getString("question_id"), row.getInt("half_points"),
                row.getLong("created_at")), materialId);
    }

    Optional<Attempt> attempt(String id) {
        return first("SELECT * FROM study_attempt WHERE id = ?", row ->
                new Attempt(row.getString("id"), row.getString("material_id"), row.getString("question_id"),
                        row.getString("answer"), row.getInt("half_points"), row.getString("feedback"),
                        row.getLong("created_at")), id);
    }

    void saveAttempt(Attempt attempt) {
        update("""
                INSERT INTO study_attempt (id, material_id, question_id, answer, half_points, feedback, created_at)
                SELECT ?, id, ?, ?, ?, ?, ? FROM study_material WHERE id = ?
                ON CONFLICT (id) DO NOTHING
                """, attempt.id(), attempt.questionId(), attempt.answer(), attempt.halfPoints(), attempt.feedback(),
                attempt.createdAt(), attempt.materialId());
    }

    void insertExam(StoredExam exam) {
        update("""
                INSERT INTO study_exam (id, started_at, deadline, question_count, material_names, questions)
                VALUES (?, ?, ?, ?, ?, ?)
                """, exam.id(), exam.startedAt(), exam.deadline(), exam.questions().size(),
                encode(exam.materialNames()), encode(exam.questions()));
    }

    Optional<StoredExam> exam(String id) {
        return first("SELECT * FROM study_exam WHERE id = ?", row -> {
            String answers = row.getString("answers");
            return new StoredExam(row.getString("id"), row.getLong("started_at"), nullableLong(row, "deadline"),
                    nullableLong(row, "submitted_at"),
                    decode(row.getString("questions"), new TypeReference<List<ExamItem>>() {}),
                    answers == null ? List.of() : decode(answers, new TypeReference<List<String>>() {}));
        }, id);
    }

    void submitExam(String id, long submittedAt, List<String> answers) {
        int answered = (int) answers.stream().filter(answer -> !answer.isEmpty()).count();
        update("""
                UPDATE study_exam SET submitted_at = ?, answers = ?, answered_count = ?
                WHERE id = ? AND submitted_at IS NULL
                """, submittedAt, encode(answers), answered, id);
    }

    List<ExamSummary> examHistory() {
        return query("""
                SELECT e.id, e.started_at, e.deadline, e.submitted_at, e.material_names, e.question_count, e.answered_count,
                       COUNT(m.position) AS graded_count, COALESCE(SUM(m.half_points), 0) AS half_points
                FROM study_exam e LEFT JOIN study_exam_mark m ON m.exam_id = e.id
                WHERE e.submitted_at IS NOT NULL GROUP BY e.id ORDER BY e.submitted_at DESC, e.id
                """, row -> new ExamSummary(row.getString("id"), row.getLong("started_at"),
                nullableLong(row, "deadline"), row.getLong("submitted_at"),
                decode(row.getString("material_names"), new TypeReference<List<String>>() {}),
                row.getInt("question_count"), row.getInt("answered_count"),
                row.getInt("graded_count"), row.getInt("half_points")));
    }

    List<ExamMark> examMarks(String id) {
        return query("SELECT position, half_points, feedback FROM study_exam_mark WHERE exam_id = ? ORDER BY position",
                this::readExamMark, id);
    }

    Optional<ExamMark> examMark(String id, int position) {
        return first("SELECT position, half_points, feedback FROM study_exam_mark WHERE exam_id = ? AND position = ?",
                this::readExamMark, id, position);
    }

    void saveExamMark(String id, ExamMark mark) {
        update("""
                INSERT INTO study_exam_mark (exam_id, position, half_points, feedback)
                SELECT id, ?, ?, ? FROM study_exam WHERE id = ? AND submitted_at IS NOT NULL
                ON CONFLICT (exam_id, position) DO NOTHING
                """, mark.position(), mark.halfPoints(), mark.feedback(), id);
    }

    void deleteExam(String id) {
        update("DELETE FROM study_exam WHERE id = ? AND submitted_at IS NOT NULL", id);
    }

    private ExamMark readExamMark(ResultSet row) throws SQLException {
        return new ExamMark(row.getInt("position"), row.getInt("half_points"), row.getString("feedback"));
    }

    private Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    private Folder readFolder(ResultSet row) throws SQLException {
        return new Folder(row.getString("id"), row.getString("name"), row.getString("scale_id"),
                row.getInt("coverage_target"));
    }

    private Material readMaterial(ResultSet row) throws SQLException {
        String content = row.getString("content");
        return new Material(row.getString("id"), row.getString("folder_id"), row.getString("file_name"),
                MaterialType.valueOf(row.getString("file_type")), MaterialState.valueOf(row.getString("state")),
                row.getLong("file_size"), row.getLong("created_at"), row.getBoolean("sample"),
                row.getBoolean("use_images"), row.getString("error"),
                content == null ? null : decode(content, new TypeReference<StudyContent>() {}),
                row.getInt("coverage_target"));
    }

    private Connection connection() throws SQLException {
        var conn = DriverManager.getConnection(url, settings.databaseUser(), settings.databasePassword());
        if (sqlite) {
            try (var statement = conn.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 5000");
                statement.execute("PRAGMA foreign_keys = ON");
            } catch (SQLException failure) {
                conn.close();
                throw failure;
            }
        }
        return conn;
    }

    private int update(String sql, Object... parameters) {
        try (var conn = connection()) {
            return update(conn, sql, parameters);
        } catch (SQLException e) {
            throw new IllegalStateException("Zápis do databázy zlyhal.", e);
        }
    }

    private int update(Connection conn, String sql, Object... parameters) throws SQLException {
        try (var statement = conn.prepareStatement(sql)) {
            bind(statement, parameters);
            return statement.executeUpdate();
        }
    }

    private <T> Optional<T> first(String sql, Row<T> mapper, Object... parameters) {
        return query(sql, mapper, parameters).stream().findFirst();
    }

    private <T> List<T> query(String sql, Row<T> mapper, Object... parameters) {
        try (var conn = connection(); var statement = conn.prepareStatement(sql)) {
            bind(statement, parameters);
            try (var rows = statement.executeQuery()) {
                var result = new ArrayList<T>();
                while (rows.next()) result.add(mapper.read(rows));
                return result;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Čítanie z databázy zlyhalo.", e);
        }
    }

    private void bind(PreparedStatement statement, Object[] parameters) throws SQLException {
        for (int index = 0; index < parameters.length; index++) {
            statement.setObject(index + 1, parameters[index]);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Dáta sa nepodarilo uložiť.", e);
        }
    }

    private <T> T decode(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Uložené dáta sa nepodarilo načítať.", e);
        }
    }

    @FunctionalInterface
    private interface Row<T> {
        T read(ResultSet row) throws SQLException;
    }
}
