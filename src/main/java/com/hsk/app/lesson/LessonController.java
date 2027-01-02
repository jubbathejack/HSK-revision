package com.hsk.app.lesson;

import com.hsk.app.lesson.LessonModels.LessonDetailDto;
import com.hsk.app.lesson.LessonModels.LessonEnrollSrsRequest;
import com.hsk.app.lesson.LessonModels.LessonEnrollSrsResponse;
import com.hsk.app.lesson.LessonModels.LessonListResponse;
import com.hsk.app.lesson.LessonModels.LessonProgressDto;
import com.hsk.app.lesson.LessonModels.LessonQuizSubmitResponse;
import com.hsk.app.lesson.LessonModels.UpdateLessonProgressRequest;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for browsing HSK 3.0 thematic lessons, updating step progress,
 * enrolling lesson vocabulary in SRS flashcards, and running checkpoint quizzes.
 */
@RestController
@RequestMapping("/api/lessons")
@Validated
public class LessonController {

    /**
     * Service coordinating lesson curriculum retrieval, progress updates, and checkpoints.
     */
    private final LessonService lessonService;

    /**
     * Constructs the lesson controller.
     *
     * @param lessonService lesson service bean
     */
    public LessonController(LessonService lessonService) {
        this.lessonService = lessonService;
    }

    /**
     * Lists thematic lessons optionally filtered by HSK level.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9, or {@code 1..7})
     * @return lesson directory summary with completion counts and next recommendation
     */
    @GetMapping
    public LessonListResponse listLessons(@RequestParam(defaultValue = "0") @Min(0) @Max(9) int level) {
        return lessonService.listLessons(level);
    }

    /**
     * Loads full lesson content including objectives, grammar notes, vocabulary, characters,
     * contextual phrases, and current learner progress.
     *
     * @param id lesson primary key
     * @return complete lesson payload or HTTP 404 if not found
     */
    @GetMapping("/{id}")
    public ResponseEntity<LessonDetailDto> getLesson(@PathVariable @Min(1) long id) {
        return lessonService.getLessonDetail(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Updates stepper progress or records a passed character drill for a lesson.
     *
     * @param id lesson primary key
     * @param request step progress update payload
     * @return updated progress snapshot or HTTP 404 if lesson is not found
     */
    @PostMapping("/{id}/progress")
    public ResponseEntity<LessonProgressDto> updateProgress(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody UpdateLessonProgressRequest request) {
        return lessonService.updateProgress(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Enrolls all vocabulary entries of a lesson into the requested spaced-repetition card modes.
     *
     * @param id lesson primary key
     * @param request enrollment card types payload
     * @return enrollment count summary or HTTP 404 if lesson is not found
     */
    @PostMapping("/{id}/enroll-srs")
    public ResponseEntity<LessonEnrollSrsResponse> enrollInSrs(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody LessonEnrollSrsRequest request) {
        return lessonService.enrollInSrs(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Starts a checkpoint quiz scoped to a lesson's vocabulary entries, optionally restricted to
     * {@code retryEntryIds} for missed-item remediation.
     *
     * @param id lesson primary key
     * @param request optional retry payload
     * @return started checkpoint quiz session or HTTP 404 if lesson is not found
     */
    @PostMapping("/{id}/quiz/start")
    public ResponseEntity<QuizSessionDto> startCheckpointQuiz(
            @PathVariable @Min(1) long id,
            @RequestBody(required = false) @Valid LessonModels.StartLessonQuizRequest request) {
        java.util.List<Long> retryIds = request == null || request.retryEntryIds() == null
                ? java.util.List.of()
                : request.retryEntryIds();
        return lessonService.startCheckpointQuiz(id, retryIds)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Grades a lesson checkpoint quiz submission and updates lesson completion status.
     *
     * @param id lesson primary key
     * @param request submitted quiz answers
     * @return checkpoint grading result or HTTP 404 if lesson or session does not match
     */
    @PostMapping("/{id}/quiz/submit")
    public ResponseEntity<LessonQuizSubmitResponse> submitCheckpointQuiz(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody SubmitQuizRequest request) {
        return lessonService.submitCheckpointQuiz(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Maps duplicate lesson checkpoint quiz submissions to HTTP 409 Conflict.
     *
     * @param ex already-completed session exception
     * @return HTTP 409 error payload
     */
    @org.springframework.web.bind.annotation.ExceptionHandler(
            com.hsk.app.practice.PracticeService.QuizSessionAlreadyCompletedException.class)
    public ResponseEntity<java.util.Map<String, String>> handleSessionCompleted(
            com.hsk.app.practice.PracticeService.QuizSessionAlreadyCompletedException ex) {
        return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                .body(java.util.Map.of("error", ex.getMessage()));
    }
}
