package com.hsk.app.reader;

import com.hsk.app.reader.ReaderModels.AnalyzeTextRequest;
import com.hsk.app.reader.ReaderModels.AnalyzeTextResponse;
import com.hsk.app.reader.ReaderModels.IPlusOneFeedResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for offline Chinese text segmentation, HSK-level highlighting, readability
 * analysis, and {@code i+1} sentence mining.
 */
@RestController
@RequestMapping("/api/reader")
@Validated
public class ReaderController {

    /**
     * Service performing offline greedy longest-match segmentation and readability scoring.
     */
    private final ReaderService readerService;

    /**
     * Constructs the reader REST controller.
     *
     * @param readerService reader service bean
     */
    public ReaderController(ReaderService readerService) {
        this.readerService = readerService;
    }

    /**
     * Analyzes pasted Simplified Chinese text offline against HSK 1–9, CC-CEDICT, and SRS history.
     *
     * @param request text payload up to 5,000 characters
     * @return segmented tokens, readability breakdown, and {@code i+1} mining candidates
     */
    @PostMapping("/analyze")
    public AnalyzeTextResponse analyze(@Valid @RequestBody AnalyzeTextRequest request) {
        return readerService.analyze(request.text());
    }

    /**
     * Returns curated corpus sentences containing exactly one unseen HSK word (falling back to
     * {@code i+2} sentences when fewer strict matches exist).
     *
     * @param level optional HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param limit maximum sentences to return ({@code 1..50})
     * @return {@code i+1} reading feed payload
     */
    @GetMapping("/i-plus-one")
    public IPlusOneFeedResponse getIPlusOneFeed(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "15") @Min(1) @Max(50) int limit) {
        return readerService.findIPlusOneFeed(level, limit);
    }
}
