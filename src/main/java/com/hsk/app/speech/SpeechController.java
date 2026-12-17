package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.SpeechCapabilityResponse;
import com.hsk.app.speech.SpeechModels.SpeechEvaluateResponse;
import com.hsk.app.speech.SpeechModels.TonePairMatrixResponse;
import com.hsk.app.speech.SpeechService.SpeechUnavailableException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST endpoints exposing offline speech recognition capabilities and multipart WAV pronunciation
 * evaluation.
 */
@RestController
@RequestMapping("/api/speech")
@Validated
public class SpeechController {

    /**
     * Service handling speech capabilities, validation, ASR inference, and scoring.
     */
    private final SpeechService speechService;

    /**
     * Service aggregating 4×4 tone-pair and sandhi mastery statistics from speech attempts.
     */
    private final TonePairService tonePairService;

    /**
     * Constructs the speech REST controller.
     *
     * @param speechService speech evaluation service
     * @param tonePairService tone-pair matrix service
     */
    public SpeechController(SpeechService speechService, TonePairService tonePairService) {
        this.speechService = speechService;
        this.tonePairService = tonePairService;
    }

    /**
     * Returns whether offline speech recognition is enabled and loaded along with upload limits.
     *
     * @return speech capability status
     */
    @GetMapping("/capabilities")
    public SpeechCapabilityResponse getCapabilities() {
        return speechService.getCapabilities();
    }

    /**
     * Returns the 4×4 Mandarin tone-pair and sandhi mastery matrix aggregated from persisted
     * pronunciation attempts.
     *
     * @return 4×4 tone-pair matrix and sandhi accuracy stats
     */
    @GetMapping("/tone-pairs/matrix")
    public TonePairMatrixResponse getTonePairMatrix() {
        return tonePairService.getTonePairMatrix();
    }

    /**
     * Evaluates an uploaded 16 kHz mono 16-bit PCM WAV recording against expected Mandarin text and
     * pinyin, returning segmental and tone scores.
     *
     * @param audio uploaded WAV file part
     * @param targetType target context ({@code entry}, {@code phrase}, {@code lesson_phrase}, or {@code quiz})
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param expectedText expected Simplified Chinese word or sentence
     * @param expectedPinyin optional canonical pinyin
     * @return pronunciation evaluation response
     * @throws IOException if reading the uploaded multipart bytes fails
     */
    @PostMapping(value = "/evaluate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SpeechEvaluateResponse evaluate(
            @RequestPart("audio") MultipartFile audio,
            @RequestParam(defaultValue = "entry") @Size(max = 24) String targetType,
            @RequestParam(required = false) @Min(1) @Max(1_000_000) Long entryId,
            @RequestParam(required = false) @Min(1) @Max(1_000_000) Long phraseId,
            @RequestParam @Size(min = 1, max = 120) String expectedText,
            @RequestParam(required = false) @Size(max = 240) String expectedPinyin) throws IOException {
        if (audio == null || audio.isEmpty()) {
            throw new InvalidAudioException("An audio WAV file is required.");
        }
        return speechService.evaluate(
                audio.getBytes(),
                targetType,
                entryId,
                phraseId,
                expectedText,
                expectedPinyin);
    }

    /**
     * Maps invalid WAV payloads or parameters to HTTP 400 with a JSON error description.
     *
     * @param ex validation exception
     * @return HTTP 400 JSON error body
     */
    @ExceptionHandler(InvalidAudioException.class)
    public ResponseEntity<Map<String, String>> handleInvalidAudio(InvalidAudioException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps unavailable offline ASR model errors to HTTP 503 with a JSON error description.
     *
     * @param ex unavailable speech exception
     * @return HTTP 503 JSON error body
     */
    @ExceptionHandler(SpeechUnavailableException.class)
    public ResponseEntity<Map<String, String>> handleSpeechUnavailable(SpeechUnavailableException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", ex.getMessage()));
    }
}
