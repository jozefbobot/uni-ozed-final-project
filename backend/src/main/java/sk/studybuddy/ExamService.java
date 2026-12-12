package sk.studybuddy;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static sk.studybuddy.Domain.*;

@Service
class ExamService {
    private final StudyStore store;
    private final StudyService study;

    ExamService(StudyStore store, StudyService study) {
        this.store = store;
        this.study = study;
    }

    ExamRun start(List<String> materialIds, Integer questionCount, Integer minutes) {
        if (minutes != null && minutes < 1) throw bad("Časový limit musí byť aspoň jedna minúta.");
        var questions = study.examQuestions(materialIds, questionCount);
        long startedAt = System.currentTimeMillis();
        Long deadline = minutes == null ? null : startedAt + minutes * 60_000L;
        var exam = new StoredExam(id(), startedAt, deadline, null, questions, List.of());
        store.insertExam(exam);
        return new ExamRun(exam.id(), deadline, questions.stream().map(ExamItem::question).toList());
    }

    List<ExamSummary> history() {
        return store.examHistory();
    }

    ExamDetail detail(String id) {
        return review(submitted(id));
    }

    ExamDetail submit(String id, List<String> answers) {
        StoredExam exam = store.exam(id).orElseThrow(this::missing);
        if (answers == null || answers.size() != exam.questions().size()) {
            throw bad("Prilož odpoveď alebo prázdnu hodnotu ku každej otázke.");
        }
        var responses = new ArrayList<String>(answers.size());
        for (int position = 0; position < answers.size(); position++) {
            responses.add(study.validateExamAnswer(exam.questions().get(position).answerKey(), answers.get(position)));
        }
        store.submitExam(id, System.currentTimeMillis(), responses);
        StoredExam saved = submitted(id);
        if (!saved.answers().equals(responses)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Skúška je už odovzdaná s inými odpoveďami.");
        }
        return review(saved);
    }

    ExamMark grade(String id, int position) {
        StoredExam exam = submitted(id);
        if (position < 0 || position >= exam.questions().size() || exam.answers().get(position).isEmpty()) {
            throw bad("Vyber zodpovedanú otázku.");
        }
        var existing = store.examMark(id, position);
        if (existing.isPresent()) return existing.get();

        ExamItem item = exam.questions().get(position);
        var result = study.grade(item.answerKey(), item.sample(), item.sources(), exam.answers().get(position));
        store.saveExamMark(id, new ExamMark(position, result.halfPoints(), result.feedback()));
        return store.examMark(id, position).orElseThrow(this::missing);
    }

    void delete(String id) {
        store.deleteExam(id);
    }

    private ExamDetail review(StoredExam exam) {
        var marks = new HashMap<Integer, ExamMark>();
        store.examMarks(exam.id()).forEach(mark -> marks.put(mark.position(), mark));
        var questions = new ArrayList<ExamReview>();
        int answered = 0;
        for (int i = 0; i < exam.questions().size(); i++) {
            ExamItem item = exam.questions().get(i);
            String answer = exam.answers().get(i);
            if (!answer.isEmpty()) answered++;
            questions.add(new ExamReview(item.question(), answer, marks.get(i), item.answerKey().modelAnswer(),
                    item.answerKey().explanation(), item.sources()));
        }
        int halfPoints = marks.values().stream().mapToInt(ExamMark::halfPoints).sum();
        return new ExamDetail(new ExamSummary(exam.id(), exam.startedAt(), exam.deadline(), exam.submittedAt(),
                exam.materialNames(), questions.size(), answered, marks.size(), halfPoints), List.copyOf(questions));
    }

    private StoredExam submitted(String id) {
        return store.exam(id).filter(exam -> exam.submittedAt() != null).orElseThrow(this::missing);
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Skúška sa nenašla.");
    }

    private ResponseStatusException bad(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }
}
