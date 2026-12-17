package com.hsk.app.speech;

import java.util.List;

/**
 * Immutable DTOs and internal value records for offline speech recognition and pronunciation scoring.
 */
public final class SpeechModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private SpeechModels() {
        // Container class.
    }

    /**
     * Capability metadata returned by {@code GET /api/speech/capabilities}.
     *
     * @param enabled whether speech evaluation is enabled in configuration
     * @param modelLoaded whether the offline ASR model and native libraries are loaded and ready
     * @param modelName human-readable offline ASR model identifier
     * @param sampleRateHz required input WAV sample rate in Hertz
     * @param maxDurationSeconds maximum accepted recording duration in seconds
     * @param maxAudioBytes maximum accepted WAV file size in bytes
     * @param passThreshold minimum overall score in {@code [0.0, 1.0]} required to pass
     * @param activeReferenceCount number of active native speaker tone references
     */
    public record SpeechCapabilityResponse(
            boolean enabled,
            boolean modelLoaded,
            String modelName,
            int sampleRateHz,
            int maxDurationSeconds,
            long maxAudioBytes,
            double passThreshold,
            int activeReferenceCount) {
    }

    /**
     * Single normalized pitch contour point plotted on the Mandarin Chao 1–5 tone scale.
     *
     * @param timeFraction normalized time offset inside the syllable in {@code [0.0, 1.0]}
     * @param chaoValue normalized speaker pitch height in {@code [1.0, 5.0]}
     */
    public record PitchPointDto(double timeFraction, double chaoValue) {
    }

    /**
     * Detailed per-syllable pronunciation and tone evaluation result.
     *
     * @param character expected Chinese character
     * @param expectedSyllable canonical tone-numbered syllable (e.g. {@code ni3})
     * @param expectedTone canonical citation tone ({@code 1..5})
     * @param spokenExpectedTone sandhi-adjusted spoken tone target ({@code 1..5})
     * @param recognizedSyllable recognized tone-numbered syllable, or empty string if omitted
     * @param detectedTone acoustically detected tone ({@code 1..5}), or {@code null} if unvoiced
     * @param initialCorrect whether the consonant initial matched
     * @param finalCorrect whether the vowel/nasal final matched
     * @param toneCorrect whether the spoken tone contour matched
     * @param syllableScore composite syllable accuracy score in {@code [0.0, 1.0]}
     * @param sandhiNote tone sandhi explanation if a sandhi rule applies, otherwise empty
     * @param feedbackNote actionable learner feedback for this syllable
     * @param pitchContour normalized Chao 1–5 pitch contour points for this syllable
     * @param referencePitchContour native reference Chao 1–5 pitch contour used for calibration, or empty
     * @param toneReferenceSource calibration source ({@code "none"}, {@code "phrase"}, or {@code "profile"})
     */
    public record SyllableEvaluationDto(
            String character,
            String expectedSyllable,
            int expectedTone,
            int spokenExpectedTone,
            String recognizedSyllable,
            Integer detectedTone,
            boolean initialCorrect,
            boolean finalCorrect,
            boolean toneCorrect,
            double syllableScore,
            String sandhiNote,
            String feedbackNote,
            List<PitchPointDto> pitchContour,
            List<PitchPointDto> referencePitchContour,
            String toneReferenceSource) {
    }

    /**
     * Complete pronunciation evaluation response returned by {@code POST /api/speech/evaluate}.
     *
     * @param attemptId persisted {@code speech_attempts.id} primary key
     * @param targetType target context ({@code entry}, {@code phrase}, {@code lesson_phrase}, or {@code quiz})
     * @param entryId optional linked HSK entry ID
     * @param phraseId optional linked example phrase ID
     * @param expectedText expected Simplified Chinese text
     * @param expectedPinyin canonical tone-marked pinyin
     * @param spokenExpectedPinyin sandhi-adjusted tone-marked pinyin reflecting natural spoken tones
     * @param recognizedText recognized Simplified Chinese text from offline ASR
     * @param recognizedPinyin tone-marked pinyin resolved for the recognized text
     * @param overallScore composite overall score in {@code [0.0, 1.0]}
     * @param segmentalScore initial/final segmental accuracy in {@code [0.0, 1.0]}
     * @param toneScore acoustic tone contour accuracy in {@code [0.0, 1.0]}
     * @param completenessScore syllable coverage fraction in {@code [0.0, 1.0]}
     * @param passed whether the attempt met the pass threshold without omitted syllables
     * @param audioWarnings recording quality notices (e.g. quiet or clipped audio)
     * @param syllables per-syllable diagnostic breakdown
     * @param feedbackSummary concise learner-facing summary message
     * @param referenceCalibrationUsed whether native speaker tone calibration was applied
     * @param referenceCalibrationMode calibration mode ({@code "none"}, {@code "phrase"}, {@code "profile"},
     *                                 or {@code "phrase+profile"})
     */
    public record SpeechEvaluateResponse(
            long attemptId,
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String expectedPinyin,
            String spokenExpectedPinyin,
            String recognizedText,
            String recognizedPinyin,
            double overallScore,
            double segmentalScore,
            double toneScore,
            double completenessScore,
            boolean passed,
            List<String> audioWarnings,
            List<SyllableEvaluationDto> syllables,
            String feedbackSummary,
            boolean referenceCalibrationUsed,
            String referenceCalibrationMode) {
    }

    /**
     * Recognized ASR token paired with start timestamp and estimated duration in seconds.
     *
     * @param text recognized token string
     * @param startSec token start timestamp in seconds
     * @param durationSec token duration in seconds
     */
    public record RecognitionToken(String text, float startSec, float durationSec) {
    }

    /**
     * Raw output returned by an offline {@link SpeechRecognizer} implementation.
     *
     * @param rawText cleaned recognized Chinese text
     * @param tokens ordered token list with timestamps
     */
    public record RecognitionResult(String rawText, List<RecognitionToken> tokens) {
    }

    /**
     * Aggregated performance cell for one adjacent Mandarin tone pair {@code (firstTone, secondTone)}
     * inside the 4×4 tone-pair mastery matrix.
     *
     * @param firstTone canonical tone of the first syllable ({@code 1..4})
     * @param secondTone canonical tone of the second syllable ({@code 1..4})
     * @param pairCode canonical pair code (e.g. {@code "3+3"})
     * @param spokenPairCode spoken sandhi target pair code (e.g. {@code "2+3"} for {@code "3+3"})
     * @param sandhiPair whether this canonical pair triggers standard tone sandhi
     * @param sampleCount number of evaluated adjacent pairs recorded
     * @param passCount number of evaluated pairs where both tones were pronounced accurately
     * @param passRate pass fraction in {@code [0.0, 1.0]}, or {@code null} when untested
     * @param status mastery tier ({@code "untested"}, {@code "weak"}, {@code "developing"}, or {@code "strong"})
     */
    public record TonePairCellDto(
            int firstTone,
            int secondTone,
            String pairCode,
            String spokenPairCode,
            boolean sandhiPair,
            int sampleCount,
            int passCount,
            Double passRate,
            String status) {
    }

    /**
     * Aggregated mastery summary for a specific Mandarin tone sandhi rule.
     *
     * @param ruleKey machine-readable sandhi rule identifier
     * @param label concise human-readable sandhi transformation label
     * @param description explanatory note describing when the rule applies
     * @param sampleCount number of evaluated syllable occurrences matching this rule
     * @param passCount number of occurrences where the sandhi tone was pronounced accurately
     * @param passRate pass fraction in {@code [0.0, 1.0]}, or {@code null} when untested
     * @param status mastery tier ({@code "untested"}, {@code "weak"}, {@code "developing"}, or {@code "strong"})
     */
    public record SandhiStatDto(
            String ruleKey,
            String label,
            String description,
            int sampleCount,
            int passCount,
            Double passRate,
            String status) {
    }

    /**
     * Complete 4×4 tone-pair and sandhi mastery matrix returned by {@code GET /api/speech/tone-pairs/matrix}.
     *
     * @param totalAttemptsAnalyzed total persisted speech attempts inspected
     * @param totalPairSamples total adjacent tone-pair samples aggregated
     * @param cells 16 matrix cells ordered row-major from {@code 1+1} to {@code 4+4}
     * @param sandhiStats mastery breakdown for key Mandarin tone sandhi rules
     * @param weakestPairCode pair code of the weakest tested cell, or {@code null} if no cells have samples
     */
    public record TonePairMatrixResponse(
            int totalAttemptsAnalyzed,
            int totalPairSamples,
            List<TonePairCellDto> cells,
            List<SandhiStatDto> sandhiStats,
            String weakestPairCode) {
    }
}
