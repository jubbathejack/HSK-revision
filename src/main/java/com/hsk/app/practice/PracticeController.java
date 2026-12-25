package com.hsk.app.practice;

import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.StartTonePairDrillRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeService.PracticeWordListEmptyException;
import com.hsk.app.practice.PracticeService.PracticeWordListNotFoundException;
import com.hsk.app.practice.PracticeService.QuizSessionAlreadyCompletedException;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for generating and grading HSK 3.0 practice quizzes.
 */
@RestController
@RequestMapping("/api/practice")
public class PracticeController {

    /**
     * Service generating and grading practice quizzes.
     */
    private final PracticeService practiceService;

    /**
     * Constructs the practice controller.
     *
     * @param practiceService practice service bean
     */
    public PracticeController(PracticeService practiceService) {
        this.practiceService = practiceService;
    }

    /**
     * Starts a new practice quiz session.
     *
     * @param request quiz configuration
     * @return session metadata and generated questions
     */
    @PostMapping("/start")
    public QuizSessionDto start(@Valid @RequestBody StartQuizRequest request) {
        return practiceService.startQuiz(request);
    }

    /**
     * Starts a targeted 2-character tone-pair or sandhi drill session.
     *
     * @param request tone-pair drill parameters
     * @return drill session metadata and generated questions
     */
    @PostMapping("/tone-pair/start")
    public QuizSessionDto startTonePairDrill(@Valid @RequestBody StartTonePairDrillRequest request) {
        return practiceService.startTonePairDrill(request);
    }

    /**
     * Grades a completed practice quiz session server-side.
     *
     * @param request submitted answers
     * @return grading results or HTTP 404 if session ID is unknown
     */
    @PostMapping("/submit")
    public ResponseEntity<SubmitQuizResponse> submit(@Valid @RequestBody SubmitQuizRequest request) {
        return practiceService.submitQuiz(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Maps missing or cross-profile custom word list quiz requests to HTTP 404 Not Found.
     *
     * @param ex not-found exception
     * @return HTTP 404 error payload
     */
    @ExceptionHandler(PracticeWordListNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleWordListNotFound(PracticeWordListNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps empty custom word list quiz requests to HTTP 400 Bad Request.
     *
     * @param ex empty-list exception
     * @return HTTP 400 error payload
     */
    @ExceptionHandler(PracticeWordListEmptyException.class)
    public ResponseEntity<Map<String, String>> handleWordListEmpty(PracticeWordListEmptyException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps duplicate quiz submission attempts to HTTP 409 Conflict.
     *
     * @param ex already-completed session exception
     * @return HTTP 409 error payload
     */
    @ExceptionHandler(QuizSessionAlreadyCompletedException.class)
    public ResponseEntity<Map<String, String>> handleSessionCompleted(QuizSessionAlreadyCompletedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }
}
