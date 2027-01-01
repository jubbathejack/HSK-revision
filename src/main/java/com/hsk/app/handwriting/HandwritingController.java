package com.hsk.app.handwriting;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.ConfusableLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingConfigDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingTargetSummary;
import com.hsk.app.handwriting.HandwritingModels.RadicalSummary;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckRequest;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for stroke-order handwriting practice on touch and pointer devices.
 */
@RestController
@RequestMapping("/api/handwriting")
@Validated
public class HandwritingController {

    /**
     * Service handling stroke data retrieval and strict evaluation.
     */
    private final HandwritingService handwritingService;

    /**
     * Constructs the handwriting REST controller.
     *
     * @param handwritingService handwriting service bean
     */
    public HandwritingController(HandwritingService handwritingService) {
        this.handwritingService = handwritingService;
    }

    /**
     * Returns client-readable handwriting canvas configuration derived from application settings.
     *
     * @return handwriting configuration DTO
     */
    @GetMapping("/config")
    public HandwritingConfigDto getConfig() {
        return handwritingService.getConfig();
    }

    /**
     * Lists HSK characters available for handwriting practice with optional radical, component, and
     * stroke-count filters.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @param radical optional exact Kangxi radical filter
     * @param component optional radical or IDS component filter
     * @param minStrokes optional inclusive minimum stroke count
     * @param maxStrokes optional inclusive maximum stroke count
     * @param limit page size (1–200)
     * @param offset pagination offset
     * @return list of character summaries
     */
    @GetMapping("/characters")
    public List<HandwritingTargetSummary> listCharacters(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level,
            @RequestParam(defaultValue = "") @Size(max = 4) String radical,
            @RequestParam(defaultValue = "") @Size(max = 4) String component,
            @RequestParam(defaultValue = "0") @Min(0) @Max(64) int minStrokes,
            @RequestParam(defaultValue = "0") @Min(0) @Max(64) int maxStrokes,
            @RequestParam(defaultValue = "100") @Min(1) @Max(200) int limit,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10000) int offset) {
        return handwritingService.listCharacters(level, radical, component, minStrokes, maxStrokes, limit, offset);
    }

    /**
     * Lists distinct Kangxi radicals represented in HSK 1–9 characters.
     *
     * @param level optional HSK level filter ({@code 0} for all levels 1–9)
     * @return ordered list of radical summaries
     */
    @GetMapping("/radicals")
    public List<RadicalSummary> listRadicals(
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level) {
        return handwritingService.listRadicals(level);
    }

    /**
     * Finds all characters sharing a radical or IDS structural component, grouped by HSK level.
     *
     * @param component single radical or IDS component character
     * @param level optional HSK level filter ({@code 0} for all levels)
     * @return grouped component lookup response
     */
    @GetMapping("/components/lookup")
    public ComponentLookupResponse lookupComponent(
            @RequestParam @Size(min = 1, max = 4) String component,
            @RequestParam(defaultValue = "0") @Min(0) @Max(9) int level) {
        return handwritingService.lookupComponent(component, level);
    }

    /**
     * Finds visually similar characters and same-pinyin homophones for a target character.
     *
     * @param ch single UTF-8 CJK character
     * @return confusable lookup response or HTTP 404 if unknown
     */
    @GetMapping("/confusables")
    public ResponseEntity<ConfusableLookupResponse> getConfusables(
            @RequestParam("char") @Size(min = 1, max = 4) String ch) {
        return handwritingService.findConfusables(ch)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Loads stroke SVG paths and canonical medians for a single character.
     *
     * @param ch single UTF-8 CJK character
     * @return character practice geometry or HTTP 404 if not found
     */
    @GetMapping("/character")
    public ResponseEntity<CharacterPracticeDto> getCharacter(
            @RequestParam("char") @Size(min = 1, max = 4) String ch) {
        return handwritingService.getCharacter(ch)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Validates one guided stroke in strict order.
     *
     * @param request stroke check payload
     * @return stroke feedback or HTTP 404 if character is unknown
     */
    @PostMapping("/check-stroke")
    public ResponseEntity<StrokeCheckResponse> checkStroke(@Valid @RequestBody StrokeCheckRequest request) {
        return handwritingService.checkStroke(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Evaluates a full character drawing strictly in stroke order and persists the attempt.
     *
     * @param request complete character drawing payload
     * @return evaluation feedback or HTTP 404 if character is unknown
     */
    @PostMapping("/evaluate")
    public ResponseEntity<HandwritingEvaluateResponse> evaluate(
            @Valid @RequestBody HandwritingEvaluateRequest request) {
        return handwritingService.evaluate(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
