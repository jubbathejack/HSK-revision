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
     * Make Me a Hanzi etymological breakdown for a character.
     *
     * @param type formation category ({@code pictophonetic}, {@code ideographic}, or {@code pictographic})
     * @param hint concise mnemonic or structural explanation
     * @param phonetic phonetic component character providing sound hint, or {@code null}
     * @param semantic semantic component character providing meaning hint, or {@code null}
     */
    public record EtymologyDto(
            String type,
            String hint,
            String phonetic,
            String semantic) {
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
     * @param etymology Make Me a Hanzi etymological breakdown, or {@code null} if unavailable
     * @param strokeComponents top-level IDS component index per stroke ({@code -1} if unmatched)
     * @param weakStrokeIndices historically most-missed zero-based stroke indices for the active profile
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
            String audioClipKey,
            EtymologyDto etymology,
            List<Integer> strokeComponents,
            List<Integer> weakStrokeIndices) {

        /**
         * Compact constructor normalizing optional lists to immutable empty lists.
         *
         * @param character single UTF-8 CJK character
         * @param firstHskLevel lowest HSK 3.0 level containing this character, or {@code null}
         * @param strokeCount expected number of strokes
         * @param radical Kangxi radical
         * @param decomposition IDS structural decomposition
         * @param pinyin list of character readings
         * @param svgPaths Make Me a Hanzi SVG path strings
         * @param medians canonical stroke median polylines
         * @param audioClipKey deterministic offline audio clip key, or {@code null}
         * @param etymology Make Me a Hanzi etymological breakdown, or {@code null}
         * @param strokeComponents top-level IDS component index per stroke
         * @param weakStrokeIndices historically missed stroke indices
         */
        public CharacterPracticeDto {
            strokeComponents = strokeComponents == null ? List.of() : List.copyOf(strokeComponents);
            weakStrokeIndices = weakStrokeIndices == null ? List.of() : List.copyOf(weakStrokeIndices);
        }

        /**
         * Backward-compatible constructor omitting etymology, stroke-component mapping, and weak stroke indices.
         *
         * @param character single UTF-8 CJK character
         * @param firstHskLevel lowest HSK 3.0 level containing this character, or {@code null}
         * @param strokeCount expected number of strokes
         * @param radical Kangxi radical
         * @param decomposition IDS structural decomposition
         * @param pinyin list of character readings
         * @param svgPaths Make Me a Hanzi SVG path strings
         * @param medians canonical stroke median polylines
         * @param audioClipKey deterministic offline audio clip key, or {@code null}
         */
        public CharacterPracticeDto(
                String character,
                Integer firstHskLevel,
                int strokeCount,
                String radical,
                String decomposition,
                List<String> pinyin,
                List<String> svgPaths,
                List<List<PointDto>> medians,
                String audioClipKey) {
            this(character, firstHskLevel, strokeCount, radical, decomposition,
                    pinyin, svgPaths, medians, audioClipKey, null, List.of(), List.of());
        }

        /**
         * Backward-compatible constructor omitting weak stroke indices.
         *
         * @param character single UTF-8 CJK character
         * @param firstHskLevel lowest HSK 3.0 level containing this character, or {@code null}
         * @param strokeCount expected number of strokes
         * @param radical Kangxi radical
         * @param decomposition IDS structural decomposition
         * @param pinyin list of character readings
         * @param svgPaths Make Me a Hanzi SVG path strings
         * @param medians canonical stroke median polylines
         * @param audioClipKey deterministic offline audio clip key, or {@code null}
         * @param etymology Make Me a Hanzi etymological breakdown, or {@code null}
         * @param strokeComponents top-level IDS component index per stroke
         */
        public CharacterPracticeDto(
                String character,
                Integer firstHskLevel,
                int strokeCount,
                String radical,
                String decomposition,
                List<String> pinyin,
                List<String> svgPaths,
                List<List<PointDto>> medians,
                String audioClipKey,
                EtymologyDto etymology,
                List<Integer> strokeComponents) {
            this(character, firstHskLevel, strokeCount, radical, decomposition,
                    pinyin, svgPaths, medians, audioClipKey, etymology, strokeComponents, List.of());
        }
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
     * Request validating a single stroke at a specific stroke-order index during Guided or Freehand live mode.
     *
     * @param character target single UTF-8 CJK character
     * @param strokeIndex zero-based expected stroke index
     * @param points captured pointer polyline in {@code 1024x1024} canvas coordinates
     * @param mode optional practice mode ({@code guided} or {@code freehand}; defaults to {@code guided})
     */
    public record StrokeCheckRequest(
            @NotBlank @Size(min = 1, max = 4) String character,
            @Min(0) @Max(63) int strokeIndex,
            @NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto> points,
            @Pattern(regexp = "guided|freehand") String mode) {

        /**
         * Backward-compatible constructor defaulting {@code mode} to {@code guided}.
         *
         * @param character target single UTF-8 CJK character
         * @param strokeIndex zero-based expected stroke index
         * @param points captured pointer polyline in {@code 1024x1024} canvas coordinates
         */
        public StrokeCheckRequest(String character, int strokeIndex, List<PointDto> points) {
            this(character, strokeIndex, points, "guided");
        }
    }

    /**
     * Result of checking one guided stroke in strict sequence order.
     *
     * @param accepted {@code true} if stroke matches expected index, direction, and path
     * @param strokeIndex evaluated zero-based stroke index
     * @param score similarity score in {@code [0.0, 1.0]}
     * @param reason machine-readable diagnostic code
     * @param message user-facing guidance message
     * @param hintDx optional horizontal nudge toward the canonical stroke centroid in {@code 1024x1024} space
     * @param hintDy optional vertical nudge toward the canonical stroke centroid in {@code 1024x1024} space
     */
    public record StrokeCheckResponse(
            boolean accepted,
            int strokeIndex,
            double score,
            String reason,
            String message,
            Double hintDx,
            Double hintDy) {

        /**
         * Backward-compatible constructor omitting hint nudge offsets.
         *
         * @param accepted {@code true} if stroke matched
         * @param strokeIndex zero-based stroke index
         * @param score similarity score
         * @param reason machine-readable diagnostic code
         * @param message user-facing guidance message
         */
        public StrokeCheckResponse(
                boolean accepted,
                int strokeIndex,
                double score,
                String reason,
                String message) {
            this(accepted, strokeIndex, score, reason, message, null, null);
        }
    }

    /**
     * Request evaluating a complete character drawing against strict stroke order.
     *
     * @param character target single UTF-8 CJK character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param strokes ordered list of strokes drawn by the learner
     * @param missedStrokeIndices optional zero-based stroke indices missed during live client-side retries
     */
    public record HandwritingEvaluateRequest(
            @NotBlank @Size(min = 1, max = 4) String character,
            @NotBlank @Pattern(regexp = "guided|freehand") String mode,
            @NotEmpty @Size(min = 1, max = 64) List<@NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto>> strokes,
            @Size(max = 64) List<@Min(0) @Max(63) Integer> missedStrokeIndices) {

        /**
         * Backward-compatible constructor omitting client-reported missed stroke indices.
         *
         * @param character target single UTF-8 CJK character
         * @param mode practice mode ({@code guided} or {@code freehand})
         * @param strokes ordered list of strokes drawn by the learner
         */
        public HandwritingEvaluateRequest(
                String character,
                String mode,
                List<List<PointDto>> strokes) {
            this(character, mode, strokes, List.of());
        }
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

    /**
     * Radical filter summary with character count and stroke-count span.
     *
     * @param radical Kangxi radical character
     * @param characterCount number of HSK characters indexed under this radical
     * @param minStrokes minimum stroke count among matching characters
     * @param maxStrokes maximum stroke count among matching characters
     */
    public record RadicalSummary(
            String radical,
            int characterCount,
            int minStrokes,
            int maxStrokes) {
    }

    /**
     * Character entry returned when exploring characters sharing a radical or IDS component.
     *
     * @param character single UTF-8 CJK character
     * @param firstHskLevel lowest HSK 3.0 level containing this character, or {@code null}
     * @param strokeCount expected stroke count
     * @param primaryPinyin primary tone-marked pinyin reading
     * @param radical Kangxi radical
     * @param decomposition IDS structural decomposition string
     * @param primaryEntryId linked single-character {@code hsk_entries.id}, or {@code null}
     * @param primaryDefinition concise English definition if present in HSK 1–9
     */
    public record ComponentCharacterDto(
            String character,
            Integer firstHskLevel,
            int strokeCount,
            String primaryPinyin,
            String radical,
            String decomposition,
            Long primaryEntryId,
            String primaryDefinition) {
    }

    /**
     * HSK level bucket grouping characters that share a searched component or radical.
     *
     * @param hskLevel HSK level ({@code 1..7}), or {@code null} for extended non-HSK characters
     * @param characters ordered list of characters in this level group
     */
    public record ComponentLevelGroup(
            Integer hskLevel,
            List<ComponentCharacterDto> characters) {
    }

    /**
     * Response returned by {@code GET /api/handwriting/components/lookup}.
     *
     * @param component queried radical or IDS component character
     * @param totalCharacters total matching characters across all levels
     * @param groups characters grouped by HSK level
     */
    public record ComponentLookupResponse(
            String component,
            int totalCharacters,
            List<ComponentLevelGroup> groups) {
    }

    /**
     * Candidate visually similar character or same-pinyin homophone for a target Hanzi.
     *
     * @param character confusable single UTF-8 CJK character
     * @param entryId linked single-character {@code hsk_entries.id}, or {@code null}
     * @param hskLevel lowest HSK level containing this character, or {@code null}
     * @param pinyinTone primary tone-marked pinyin
     * @param definition primary English definition
     * @param strokeCount total strokes
     * @param radical Kangxi radical
     * @param decomposition IDS decomposition string
     * @param reason human-readable explanation of why this character is confusable
     */
    public record ConfusableItemDto(
            String character,
            Long entryId,
            Integer hskLevel,
            String pinyinTone,
            String definition,
            int strokeCount,
            String radical,
            String decomposition,
            String reason) {
    }

    /**
     * Response returned by {@code GET /api/handwriting/confusables}.
     *
     * @param character target single UTF-8 CJK character
     * @param visuallySimilar ranked visually similar characters sharing structure, radical, or classic pair
     * @param homophones same-base-pinyin homophones
     */
    public record ConfusableLookupResponse(
            String character,
            List<ConfusableItemDto> visuallySimilar,
            List<ConfusableItemDto> homophones) {
    }

    /**
     * Client-readable handwriting canvas configuration returned by {@code GET /api/handwriting/config}.
     *
     * @param strokeAnimationMode normalized stroke-order animation mode ({@code smooth} or {@code instant})
     * @param smoothStrokeAnimation {@code true} when strokes animate progressively along their direction
     * @param snapStrokes {@code true} when accepted strokes snap into crisp calligraphy glyphs by default
     * @param thinStylusInk {@code true} when thinner pressure-sensitive raw pen ink is enabled by default
     */
    public record HandwritingConfigDto(
            String strokeAnimationMode,
            boolean smoothStrokeAnimation,
            boolean snapStrokes,
            boolean thinStylusInk) {
    }
}
