package sk.studybuddy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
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
                      scale_id TEXT NOT NULL REFERENCES grading_scale (id))
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_material (
                      id TEXT PRIMARY KEY, folder_id TEXT NOT NULL REFERENCES study_folder (id),
                      file_name TEXT NOT NULL, file_type TEXT NOT NULL, state TEXT NOT NULL,
                      file_size BIGINT NOT NULL, created_at BIGINT NOT NULL,
                      sample BOOLEAN NOT NULL, use_images BOOLEAN NOT NULL, error TEXT, content TEXT)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS study_attempt (
                      id TEXT PRIMARY KEY, material_id TEXT NOT NULL REFERENCES study_material (id),
                      question_id TEXT NOT NULL, answer TEXT NOT NULL,
                      half_points INTEGER NOT NULL CHECK (half_points BETWEEN 0 AND 2),
                      feedback TEXT NOT NULL, created_at BIGINT NOT NULL)
                    """);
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

    Path file(Material material) {
        return directory.resolve("uploads").resolve(material.id() + "." + material.type().extension);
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
        update("INSERT INTO study_folder VALUES (?, ?, ?) ON CONFLICT (id) DO NOTHING",
                folder.id(), folder.name(), folder.scaleId());
    }

    void updateFolder(Folder folder) {
        update("UPDATE study_folder SET name = ?, scale_id = ? WHERE id = ?",
                folder.name(), folder.scaleId(), folder.id());
    }

    List<Material> materials(String folderId) {
        return query("SELECT * FROM study_material WHERE folder_id = ? ORDER BY created_at DESC, id",
                this::readMaterial, folderId);
    }

    Optional<Material> material(String id) {
        return first("SELECT * FROM study_material WHERE id = ?", this::readMaterial, id);
    }

    void insertMaterial(Material material) {
        update("INSERT INTO study_material VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                material.id(), material.folderId(), material.fileName(), material.type().name(), material.state().name(),
                material.size(), material.createdAt(), material.sample(), material.useImages(), material.error(),
                material.content() == null ? null : encode(material.content()));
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

    Optional<Attempt> attempt(String id) {
        return first("SELECT * FROM study_attempt WHERE id = ?", row ->
                new Attempt(row.getString("id"), row.getString("material_id"), row.getString("question_id"),
                        row.getString("answer"), row.getInt("half_points"), row.getString("feedback"),
                        row.getLong("created_at")), id);
    }

    void saveAttempt(Attempt attempt) {
        update("INSERT INTO study_attempt VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING",
                attempt.id(), attempt.materialId(), attempt.questionId(), attempt.answer(), attempt.halfPoints(),
                attempt.feedback(), attempt.createdAt());
    }

    private Folder readFolder(ResultSet row) throws SQLException {
        return new Folder(row.getString("id"), row.getString("name"), row.getString("scale_id"));
    }

    private Material readMaterial(ResultSet row) throws SQLException {
        String content = row.getString("content");
        return new Material(row.getString("id"), row.getString("folder_id"), row.getString("file_name"),
                MaterialType.valueOf(row.getString("file_type")), MaterialState.valueOf(row.getString("state")),
                row.getLong("file_size"), row.getLong("created_at"), row.getBoolean("sample"),
                row.getBoolean("use_images"), row.getString("error"),
                content == null ? null : decode(content, new TypeReference<StudyContent>() {}));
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
        try (var conn = connection(); var statement = conn.prepareStatement(sql)) {
            bind(statement, parameters);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Zápis do databázy zlyhal.", e);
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
