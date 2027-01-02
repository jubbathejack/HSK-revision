package com.hsk.app.progress;

import com.hsk.app.progress.ProgressModels.DailyPlanResponse;
import com.hsk.app.progress.ProgressModels.LearnerPreferencesDto;
import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import com.hsk.app.progress.ProgressModels.UpdateLearnerPreferencesRequest;
import com.hsk.app.progress.ProgressService.InvalidBackupException;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for learner progress analytics, goals/onboarding preferences, and portable JSON
 * backup export/import.
 */
@RestController
@RequestMapping("/api/progress")
public class ProgressController {

    /**
     * Service computing progress summaries and backup operations.
     */
    private final ProgressService progressService;

    /**
     * Constructs the progress controller.
     *
     * @param progressService progress service bean
     */
    public ProgressController(ProgressService progressService) {
        this.progressService = progressService;
    }

    /**
     * Returns full learner progress analytics across HSK levels, SRS, handwriting, and quizzes.
     *
     * @return progress summary response
     */
    @GetMapping("/summary")
    public ProgressSummaryResponse summary() {
        return progressService.getSummary();
    }

    /**
     * Returns the personalized daily study plan checklist for the active learner profile.
     *
     * @return daily study plan response
     */
    @GetMapping("/daily-plan")
    public DailyPlanResponse dailyPlan() {
        return progressService.getDailyPlan();
    }

    /**
     * Returns onboarding completion, target HSK goal, exam date, and streak-freeze status for the
     * active learner profile.
     *
     * @return learner preferences snapshot
     */
    @GetMapping("/preferences")
    public LearnerPreferencesDto getPreferences() {
        return progressService.getLearnerPreferences();
    }

    /**
     * Updates onboarding completion, target HSK level, optional exam date, and daily study minutes
     * goal for the active learner profile.
     *
     * @param request validated learner preferences update payload
     * @return updated learner preferences snapshot
     */
    @PutMapping("/preferences")
    public LearnerPreferencesDto updatePreferences(@Valid @RequestBody UpdateLearnerPreferencesRequest request) {
        return progressService.updateLearnerPreferences(request);
    }

    /**
     * Exports learner progress as a JSON backup payload.
     *
     * @return backup payload
     */
    @GetMapping("/export")
    public ProgressBackupPayload exportBackup() {
        return progressService.exportBackup();
    }

    /**
     * Imports a JSON progress backup payload into SQLite.
     *
     * @param payload validated backup payload
     * @return restored record counts
     */
    @PostMapping("/import")
    public ProgressImportResult importBackup(@Valid @RequestBody ProgressBackupPayload payload) {
        return progressService.importBackup(payload);
    }

    /**
     * Maps malformed backup timestamps or non-finite numeric fields to HTTP 400 Bad Request.
     *
     * @param ex invalid backup exception
     * @return HTTP 400 JSON error body
     */
    @ExceptionHandler(InvalidBackupException.class)
    public ResponseEntity<Map<String, String>> handleInvalidBackup(InvalidBackupException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }
}
