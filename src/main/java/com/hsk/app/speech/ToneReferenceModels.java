package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.PitchPointDto;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * Immutable DTOs for native speaker tone reference submission, calibration summary, and toggle APIs.
 */
public final class ToneReferenceModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private ToneReferenceModels() {
        // Container class.
    }

    /**
     * Extracted acoustic contour and baseline diagnostic metrics for one syllable of a native
     * reference recording.
     *
     * @param syllableIndex zero-based syllable position inside the utterance
     * @param character expected Chinese character
     * @param baseSyllable toneless pinyin letters
     * @param canonicalTone citation tone ({@code 1..5})
     * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
     * @param finalSyllable whether this syllable is utterance-final
     * @param voiced whether a voiced F0 contour of sufficient length was captured
     * @param baselineDetectedTone tone detected by the uncalibrated baseline classifier, or {@code null}
     * @param baselineToneScore uncalibrated baseline tone score in {@code [0.0, 1.0]}
     * @param pitchContour normalized Chao 1–5 pitch contour points for UI preview
     */
    public record ToneReferenceSyllableDto(
            int syllableIndex,
            String character,
            String baseSyllable,
            int canonicalTone,
            int spokenTone,
            boolean finalSyllable,
            boolean voiced,
            Integer baselineDetectedTone,
            double baselineToneScore,
            List<PitchPointDto> pitchContour) {
    }

    /**
     * Persisted native speaker reference recording metadata and per-syllable extracted contours.
     *
     * @param id primary key in {@code speech_tone_references}
     * @param speakerLabel speaker identifier (e.g. partner name)
     * @param phraseId optional linked {@code example_phrases.id}
     * @param expectedText expected Simplified Chinese text
     * @param expectedPinyin canonical tone-marked pinyin
     * @param spokenExpectedPinyin sandhi-adjusted spoken tone-marked pinyin
     * @param recognizedText recognized ASR transcript from the reference recording
     * @param syllableCount total expected syllables
     * @param voicedSyllableCount number of voiced syllables extracted for calibration
     * @param durationSeconds validated audio duration in seconds
     * @param baselineToneScore average uncalibrated tone score across syllables
     * @param baselineMissedTones count of voiced syllables that failed uncalibrated scoring
     * @param enabled whether this reference is currently active for tone calibration
     * @param hasAudio whether playable WAV bytes are stored in SQLite
     * @param createdAt ISO-8601 creation timestamp
     * @param syllables per-syllable extracted contours and baseline diagnostics
     */
    public record ToneReferenceDto(
            long id,
            String speakerLabel,
            Long phraseId,
            String expectedText,
            String expectedPinyin,
            String spokenExpectedPinyin,
            String recognizedText,
            int syllableCount,
            int voicedSyllableCount,
            double durationSeconds,
            double baselineToneScore,
            int baselineMissedTones,
            boolean enabled,
            boolean hasAudio,
            String createdAt,
            List<ToneReferenceSyllableDto> syllables) {
    }

    /**
     * Suggested HSK calibration phrase maximizing coverage across Mandarin tones and sandhi patterns.
     *
     * @param phraseId primary key in {@code example_phrases}
     * @param hskLevel HSK level (1–3)
     * @param chineseText Chinese phrase text
     * @param pinyinTone canonical tone-marked pinyin
     * @param englishTranslation English translation
     * @param coverageNote concise summary of tones/sandhi covered by this phrase
     */
    public record RecommendedCalibrationPhraseDto(
            long phraseId,
            int hskLevel,
            String chineseText,
            String pinyinTone,
            String englishTranslation,
            String coverageNote) {
    }

    /**
     * Overview response returned by {@code GET /api/speech/references}.
     *
     * @param totalReferences total saved native reference recordings
     * @param enabledReferences count of currently enabled native reference recordings
     * @param totalVoicedSyllables total voiced syllables across enabled references
     * @param toneCoverage count of enabled voiced exemplars keyed by tone category
     * @param references saved reference recordings ordered newest-first
     * @param recommendedPhrases suggested calibration phrases covering all Mandarin tones
     */
    public record ToneReferenceSummaryResponse(
            int totalReferences,
            int enabledReferences,
            int totalVoicedSyllables,
            Map<String, Integer> toneCoverage,
            List<ToneReferenceDto> references,
            List<RecommendedCalibrationPhraseDto> recommendedPhrases) {
    }

    /**
     * Request body for toggling whether a native reference recording is active via
     * {@code PATCH /api/speech/references/{id}}.
     *
     * @param enabled desired active state
     */
    public record ToneReferenceToggleRequest(@NotNull Boolean enabled) {
    }
}
