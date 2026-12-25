package com.hsk.app.speech;

import com.hsk.app.speech.ToneReferenceModels.ToneReferenceDto;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceSummaryResponse;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceToggleRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST endpoints for submitting, inspecting, toggling, playing back, and deleting native Mandarin
 * speaker tone reference recordings.
 */
@RestController
@RequestMapping("/api/speech/references")
@Validated
public class ToneReferenceController {

    /**
     * Media type for stored 16 kHz mono WAV reference recordings.
     */
    private static final MediaType WAV_MEDIA_TYPE = MediaType.parseMediaType("audio/wav");

    /**
     * Service managing native tone reference submission and caching.
     */
    private final ToneReferenceService toneReferenceService;

    /**
     * Constructs the tone reference REST controller.
     *
     * @param toneReferenceService tone reference service
     */
    public ToneReferenceController(ToneReferenceService toneReferenceService) {
        this.toneReferenceService = toneReferenceService;
    }

    /**
     * Lists all saved native speaker tone references, tone coverage metrics, and suggested
     * calibration phrases.
     *
     * @return tone reference calibration summary
     */
    @GetMapping
    public ToneReferenceSummaryResponse getSummary() {
        return toneReferenceService.getSummary();
    }

    /**
     * Submits a native Mandarin speaker 16 kHz mono WAV recording as calibration reference material.
     *
     * @param audio uploaded WAV file part
     * @param expectedText expected Simplified Chinese phrase or word
     * @param expectedPinyin optional canonical pinyin
     * @param phraseId optional linked {@code example_phrases.id}
     * @param speakerLabel optional speaker label
     * @return HTTP 201 Created with the persisted reference DTO and extracted contours
     * @throws IOException if reading the uploaded multipart bytes fails
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ToneReferenceDto> submitReference(
            @RequestPart("audio") MultipartFile audio,
            @RequestParam @Size(min = 1, max = 120) String expectedText,
            @RequestParam(required = false) @Size(max = 240) String expectedPinyin,
            @RequestParam(required = false) @Min(1) @Max(1_000_000) Long phraseId,
            @RequestParam(required = false) @Size(max = 40) String speakerLabel) throws IOException {
        if (audio == null || audio.isEmpty()) {
            throw new InvalidAudioException("An audio WAV file is required.");
        }
        ToneReferenceDto created = toneReferenceService.submitReference(
                audio.getBytes(),
                phraseId,
                expectedText,
                expectedPinyin,
                speakerLabel);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Streams the stored 16 kHz mono WAV audio recording for a reference clip.
     *
     * @param id reference primary key
     * @return WAV bytes with {@code audio/wav} content type, or HTTP 404 if missing
     */
    @GetMapping("/{id}/audio")
    public ResponseEntity<org.springframework.core.io.Resource> getReferenceAudio(@PathVariable @Min(1) long id) {
        return toneReferenceService.getAudioWav(id)
                .map(bytes -> ResponseEntity.ok()
                        .contentType(WAV_MEDIA_TYPE)
                        .contentLength(bytes.length)
                        .header("Accept-Ranges", "bytes")
                        .cacheControl(CacheControl.noStore())
                        .body((org.springframework.core.io.Resource) new org.springframework.core.io.ByteArrayResource(bytes)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Enables or pauses an existing native speaker tone reference.
     *
     * @param id reference primary key
     * @param request toggle request body
     * @return updated {@link ToneReferenceDto}, or HTTP 404 if not found
     */
    @PatchMapping("/{id}")
    public ResponseEntity<ToneReferenceDto> toggleEnabled(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody ToneReferenceToggleRequest request) {
        return toneReferenceService.setEnabled(id, Boolean.TRUE.equals(request.enabled()))
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Deletes a saved native speaker tone reference.
     *
     * @param id reference primary key
     * @return HTTP 204 No Content if deleted, or HTTP 404 if not found
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteReference(@PathVariable @Min(1) long id) {
        if (toneReferenceService.delete(id)) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.notFound().build();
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
}
