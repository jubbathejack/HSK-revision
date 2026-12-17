package com.hsk.app.reader;

import com.hsk.app.reader.ReaderModels.AnalyzeTextRequest;
import com.hsk.app.reader.ReaderModels.AnalyzeTextResponse;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for offline Chinese text segmentation, HSK-level highlighting, and readability analysis.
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
     * @return segmented tokens and HSK readability breakdown
     */
    @PostMapping("/analyze")
    public AnalyzeTextResponse analyze(@Valid @RequestBody AnalyzeTextRequest request) {
        return readerService.analyze(request.text());
    }
}
