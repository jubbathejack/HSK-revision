package com.hsk.app.handwriting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for strict stroke-order handwriting practice.
 */
public final class HandwritingModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private HandwritingModels() {
        // Container class.
    }

    /**
     * Normalized 2D coordinate inside a {@code 1024x1024} top-down character canvas.
     *
     * @param x horizontal coordinate in {@code [0, 1024]}
     * @param y vertical coordinate in {@code [0, 1024]}
     */
    public record PointDto(
            @Min(-256) @Max(1280) double x,
            @Min(-256) @Max(1280) double y) {
    }

    /**
     * Full character geometry and metadata needed for interactive handwriting practice.
     *
     * @param character single UTF-8 CJK character
     * @param firstHskLevel lowest HSK 3.0 level containing this character, or {@code null}
     * @param strokeCount expected number of strokes
     * @param radical Kangxi radical
     * @param decomposition IDS structural decomposition
     * @param pinyin list of character readings
     * @param svgPaths Make Me a Hanzi SVG path strings (in native Y-up viewBox coordinates)
     * @param medians canonical stroke median polylines transformed to {@code 1024x1024} top-down canvas space
     * @param audioClipKey deterministic offline audio clip key for the primary reading, or {@code null}
     */
    public record CharacterPracticeDto(
            String character,
            Integer firstHskLevel,
            int strokeCount,
            String radical,
            String decomposition,
            List<String> pinyin,
            List<String> svgPaths,
            List<List<PointDto>> medians,
            String audioClipKey) {
    }

    /**
     * Summary of a character available for handwriting practice alongside user attempt metrics.
     *
     * @param character single UTF-8 CJK character
     * @param firstHskLevel lowest HSK level containing this character
     * @param strokeCount expected stroke count
     * @param pinyin primary pinyin reading
     * @param radical Kangxi radical
     * @param attemptCount total saved handwriting attempts
     * @param passCount total passed attempts
     */
    public record HandwritingTargetSummary(
            String character,
            Integer firstHskLevel,
            int strokeCount,
            String pinyin,
            String radical,
            long attemptCount,
            long passCount) {
    }

    /**
     * Request validating a single stroke at a specific stroke-order index during Guided mode.
     *
     * @param character target single UTF-8 CJK character
     * @param strokeIndex zero-based expected stroke index
     * @param points captured pointer polyline in {@code 1024x1024} canvas coordinates
     */
    public record StrokeCheckRequest(
            @NotBlank @Size(min = 1, max = 4) String character,
            @Min(0) @Max(63) int strokeIndex,
            @NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto> points) {
    }

    /**
     * Result of checking one guided stroke in strict sequence order.
     *
     * @param accepted {@code true} if stroke matches expected index, direction, and path
     * @param strokeIndex evaluated zero-based stroke index
     * @param score similarity score in {@code [0.0, 1.0]}
     * @param reason machine-readable diagnostic code
     * @param message user-facing guidance message
     */
    public record StrokeCheckResponse(
            boolean accepted,
            int strokeIndex,
            double score,
            String reason,
            String message) {
    }

    /**
     * Request evaluating a complete character drawing against strict stroke order.
     *
     * @param character target single UTF-8 CJK character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param strokes ordered list of strokes drawn by the learner
     */
    public record HandwritingEvaluateRequest(
            @NotBlank @Size(min = 1, max = 4) String character,
            @NotBlank @Pattern(regexp = "guided|freehand") String mode,
            @NotEmpty @Size(min = 1, max = 64) List<@NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto>> strokes) {
    }

    /**
     * Per-stroke evaluation result for a full character submission.
     *
     * @param strokeIndex zero-based stroke index
     * @param matched {@code true} if the stroke passed strict order and shape checks
     * @param score stroke similarity score in {@code [0.0, 1.0]}
     * @param reason diagnostic reason code ({@code ok}, {@code wrong_direction}, {@code wrong_position}, etc.)
     */
    public record StrokeFeedback(
            int strokeIndex,
            boolean matched,
            double score,
            String reason) {
    }

    /**
     * Aggregate result for a complete character handwriting attempt.
     *
     * @param character target character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param passed {@code true} if stroke count, stroke order, and every stroke passed
     * @param orderMatched {@code true} if strokes matched strictly in sequence {@code 0..N-1}
     * @param expectedStrokeCount expected stroke count
     * @param actualStrokeCount number of strokes submitted
     * @param overallScore average similarity score across strokes in {@code [0.0, 1.0]}
     * @param feedbackSummary concise human-readable summary
     * @param strokeResults per-stroke feedback entries
     */
    public record HandwritingEvaluateResponse(
            String character,
            String mode,
            boolean passed,
            boolean orderMatched,
            int expectedStrokeCount,
            int actualStrokeCount,
            double overallScore,
            String feedbackSummary,
            List<StrokeFeedback> strokeResults) {
    }
}
