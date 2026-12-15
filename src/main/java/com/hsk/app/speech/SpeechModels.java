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
}
