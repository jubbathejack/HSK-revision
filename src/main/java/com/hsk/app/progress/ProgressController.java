package com.hsk.app.progress;

import com.hsk.app.progress.ProgressModels.ProgressBackupPayload;
import com.hsk.app.progress.ProgressModels.ProgressImportResult;
import com.hsk.app.progress.ProgressModels.ProgressSummaryResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for learner progress analytics and portable JSON backup export/import.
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
}
