package com.hsk.app.interop;

import com.hsk.app.interop.InteropModels.ExportPayload;
import com.hsk.app.interop.InteropModels.InteropImportRequest;
import com.hsk.app.interop.InteropModels.InteropImportResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for offline Pleco ({@code .txt}/XML), Skritter CSV, and Anki TSV vocabulary
 * import and export interoperability.
 */
@RestController
@RequestMapping("/api/interop")
@Validated
public class InteropController {

    /**
     * Service executing vocabulary serialization, parsing, matching, and import writes.
     */
    private final InteropService interopService;

    /**
     * Constructs the interoperability controller.
     *
     * @param interopService interoperability service bean
     */
    public InteropController(InteropService interopService) {
        this.interopService = interopService;
    }

    /**
     * Downloads a vocabulary export file for the active learner profile.
     *
     * @param format export format ({@code pleco_txt}, {@code pleco_xml}, {@code skritter_csv}, or {@code anki_tsv})
     * @param scope export scope ({@code srs}, {@code list}, or {@code level})
     * @param level HSK level filter ({@code 1..7}) when {@code scope=level}
     * @param listId custom word list primary key when {@code scope=list}
     * @return downloadable UTF-8 file response
     */
    @GetMapping("/export")
    public ResponseEntity<byte[]> exportVocabulary(
            @RequestParam(defaultValue = "pleco_txt") @Size(max = 20) String format,
            @RequestParam(defaultValue = "level") @Size(max = 16) String scope,
            @RequestParam(defaultValue = "1") @Min(1) @Max(7) int level,
            @RequestParam(required = false) @Min(1) Long listId) {
        ExportPayload payload = interopService.exportVocabulary(format, scope, level, listId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + payload.filename() + "\"")
                .contentType(MediaType.parseMediaType(payload.contentType()))
                .body(payload.bytes());
    }

    /**
     * Previews or imports an uploaded/pasted Pleco, Skritter, or Anki vocabulary file.
     *
     * @param request validated import request payload
     * @return match summary counts and sample previews
     */
    @PostMapping("/import")
    public InteropImportResponse importVocabulary(@Valid @RequestBody InteropImportRequest request) {
        return interopService.importVocabulary(request);
    }

    /**
     * Maps malformed import payloads (including disallowed XML DTDs) to HTTP 400 JSON errors.
     *
     * @param ex illegal argument exception
     * @return HTTP 400 error body
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("error", ex.getMessage() == null ? "Invalid request." : ex.getMessage()));
    }
}
