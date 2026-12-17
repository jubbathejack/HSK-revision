package com.hsk.app.practice;

import com.hsk.app.practice.MockExamModels.MockExamSessionDto;
import com.hsk.app.practice.MockExamModels.StartMockExamRequest;
import com.hsk.app.practice.MockExamModels.SubmitMockExamRequest;
import com.hsk.app.practice.MockExamService.SubmitOutcome;
import com.hsk.app.practice.MockExamService.SubmitStatus;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for starting and grading timed mock HSK 3.0 mini-exams.
 */
@RestController
@RequestMapping("/api/practice/mock-exam")
public class MockExamController {

    /**
     * Service generating and grading timed mock HSK exams.
     */
    private final MockExamService mockExamService;

    /**
     * Constructs the mock exam controller.
     *
     * @param mockExamService mock exam service bean
     */
    public MockExamController(MockExamService mockExamService) {
        this.mockExamService = mockExamService;
    }

    /**
     * Starts a new timed mock HSK exam session with balanced sections for the requested HSK level.
     *
     * @param request validated exam setup parameters
     * @return generated session metadata, section summaries, and exam questions
     */
    @PostMapping("/start")
    public MockExamSessionDto start(@Valid @RequestBody StartMockExamRequest request) {
        return mockExamService.startMockExam(request);
    }

    /**
     * Grades all questions of a timed mock HSK exam in one deferred batch and persists section
     * scores, elapsed duration, and missed vocabulary items.
     *
     * @param request validated batch exam submission
     * @return HTTP 200 with {@code MockExamResultDto}, HTTP 404 if session is unknown for the active
     *         profile, or HTTP 409 if the session was already submitted
     */
    @PostMapping("/submit")
    public ResponseEntity<?> submit(@Valid @RequestBody SubmitMockExamRequest request) {
        SubmitOutcome outcome = mockExamService.submitMockExam(request);
        if (outcome.status() == SubmitStatus.NOT_FOUND) {
            return ResponseEntity.notFound().build();
        }
        if (outcome.status() == SubmitStatus.ALREADY_COMPLETED) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "Mock exam session has already been submitted."));
        }
        return ResponseEntity.ok(outcome.result());
    }
}
