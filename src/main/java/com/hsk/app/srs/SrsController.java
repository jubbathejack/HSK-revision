package com.hsk.app.srs;

import com.hsk.app.srs.SrsModels.EnrollRequest;
import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsModels.ReviewRequest;
import com.hsk.app.srs.SrsModels.ReviewResponse;
import com.hsk.app.srs.SrsModels.StudySessionResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for spaced-repetition flashcard enrollment, study queue retrieval,
 * and SM-2 review grading.
 */
@RestController
@RequestMapping("/api/flashcards")
@Validated
public class SrsController {

    /**
     * Service coordinating flashcard decks and SM-2 scheduling.
     */
    private final SrsService srsService;

    /**
     * Constructs the flashcard controller.
     *
     * @param srsService SRS service bean
     */
    public SrsController(SrsService srsService) {
        this.srsService = srsService;
    }

    /**
     * Enrolls a single vocabulary entry or an entire HSK level into spaced-repetition flashcards.
     *
     * @param request enrollment payload
     * @return enrollment count summary
     */
    @PostMapping("/enroll")
    public EnrollResponse enroll(@Valid @RequestBody EnrollRequest request) {
        return srsService.enroll(request);
    }

    /**
     * Returns due and new flashcards for an active study session.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param cardType card mode filter ({@code all}, {@code recognition}, {@code recall}, {@code handwriting},
     *                 {@code dictation}, {@code listening}, or {@code speaking})
     * @param dueLimit maximum due cards to return
     * @param newLimit maximum new cards to return
     * @return session queue and deck statistics
     */
    @GetMapping("/session")
    public StudySessionResponse getSession(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "all") @Size(max = 20) String cardType,
            @RequestParam(defaultValue = "30") @Min(0) @Max(100) int dueLimit,
            @RequestParam(defaultValue = "15") @Min(0) @Max(50) int newLimit) {
        return srsService.getStudySession(level, cardType, dueLimit, newLimit);
    }

    /**
     * Grades a flashcard review using SM-2 and schedules its next due timestamp.
     *
     * @param request review rating payload
     * @return updated card schedule or HTTP 404 if card ID does not exist
     */
    @PostMapping("/review")
    public ResponseEntity<ReviewResponse> review(@Valid @RequestBody ReviewRequest request) {
        return srsService.recordReview(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
