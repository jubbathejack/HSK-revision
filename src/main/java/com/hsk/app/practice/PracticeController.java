package com.hsk.app.practice;

import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.StartTonePairDrillRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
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
}
