package sk.studybuddy;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static sk.studybuddy.Domain.*;

@RestController
@RequestMapping("/api/exams")
class ExamController {
    private final ExamService exams;

    ExamController(ExamService exams) {
        this.exams = exams;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ExamRun start(@RequestBody ExamInput input) {
        return exams.start(input.materialIds(), input.questionCount(), input.minutes());
    }

    @GetMapping("/history")
    List<ExamSummary> history() {
        return exams.history();
    }

    @GetMapping("/{id}")
    ExamDetail detail(@PathVariable String id) {
        return exams.detail(id);
    }

    @PutMapping("/{id}/submission")
    ExamDetail submit(@PathVariable String id, @RequestBody SubmissionInput input) {
        return exams.submit(id, input.answers());
    }

    @PostMapping("/{id}/questions/{position}/grade")
    ExamMark grade(@PathVariable String id, @PathVariable int position) {
        return exams.grade(id, position);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) {
        exams.delete(id);
    }

    record ExamInput(List<String> materialIds, Integer questionCount, Integer minutes) {}
    record SubmissionInput(List<String> answers) {}
}
