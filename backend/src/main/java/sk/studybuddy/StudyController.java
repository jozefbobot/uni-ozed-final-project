package sk.studybuddy;

import org.springframework.core.io.PathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static sk.studybuddy.Domain.*;

@RestController
@RequestMapping("/api")
class StudyController {
    private final StudyService study;

    StudyController(StudyService study) {
        this.study = study;
    }

    @GetMapping("/workspace")
    Workspace workspace() {
        return study.workspace();
    }

    @GetMapping("/folders/{id}")
    FolderOverview folder(@PathVariable String id) {
        return study.overview(id);
    }

    @PostMapping("/folders")
    @ResponseStatus(HttpStatus.CREATED)
    Folder createFolder(@RequestBody FolderInput input) {
        return study.saveFolder(null, input.name(), input.scaleId());
    }

    @PutMapping("/folders/{id}")
    Folder updateFolder(@PathVariable String id, @RequestBody FolderInput input) {
        return study.saveFolder(id, input.name(), input.scaleId());
    }

    @PostMapping("/scales")
    @ResponseStatus(HttpStatus.CREATED)
    Scale createScale(@RequestBody ScaleInput input) {
        return study.createScale(input.name(), input.bands());
    }

    @PostMapping(path = "/folders/{id}/materials", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    MaterialSummary upload(@PathVariable String id, @RequestParam MultipartFile file,
                           @RequestParam(defaultValue = "false") boolean useImages) throws IOException {
        return study.upload(id, file, useImages);
    }

    @GetMapping("/materials/{id}")
    MaterialDetail material(@PathVariable String id) {
        return study.detail(id);
    }

    @PostMapping("/materials/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    MaterialSummary retry(@PathVariable String id) {
        return study.retry(id);
    }

    @GetMapping("/materials/{id}/file")
    ResponseEntity<PathResource> original(@PathVariable String id) {
        Material material = study.material(id);
        var resource = new PathResource(study.original(material));
        boolean pdf = material.type() == MaterialType.PDF;
        var disposition = (pdf ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(material.fileName(), StandardCharsets.UTF_8).build();
        var contentType = switch (material.type()) {
            case PDF -> MediaType.APPLICATION_PDF;
            case WORD -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            case PRESENTATION -> MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");
        };
        return ResponseEntity.ok().contentType(contentType).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(resource);
    }

    @GetMapping("/materials/{id}/sources/{sourceId}")
    Source source(@PathVariable String id, @PathVariable String sourceId) {
        return study.source(id, sourceId);
    }

    @GetMapping("/materials/{id}/quiz")
    Quiz quiz(@PathVariable String id, @RequestParam(required = false) String topic,
              @RequestParam(required = false) String subtopic) {
        return study.quiz(id, topic, subtopic);
    }

    @PostMapping("/materials/{id}/answers")
    AnswerResult answer(@PathVariable String id, @RequestBody AnswerInput input) {
        return study.answer(id, input.questionId(), input.attemptId(), input.answer());
    }

    record FolderInput(String name, String scaleId) {}
    record ScaleInput(String name, List<Band> bands) {}
    record AnswerInput(String attemptId, String questionId, String answer) {}
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(AiClient.Failure.class)
    ProblemDetail model(AiClient.Failure exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, exception.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ProblemDetail size() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE, "Súbor môže mať najviac 20 MB.");
    }
}
