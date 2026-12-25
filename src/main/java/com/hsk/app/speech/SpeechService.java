package com.hsk.app.speech;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.SpeechCapabilityResponse;
import com.hsk.app.speech.SpeechModels.SpeechEvaluateResponse;
import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Service coordinating WAV validation, offline Mandarin ASR, pronunciation and tone evaluation,
 * and {@code speech_attempts} persistence.
 */
@Service
public class SpeechService {

    /**
     * Allowed {@code targetType} values for evaluation attempts.
     */
    private static final Set<String> VALID_TARGET_TYPES = Set.of("entry", "phrase", "lesson_phrase", "quiz");

    /**
     * Speech configuration properties.
     */
    private final SpeechProperties properties;

    /**
     * WAV header and PCM validator.
     */
    private final WavAudioValidator wavValidator;

    /**
     * Offline ASR recognizer component.
     */
    private final SpeechRecognizer recognizer;

    /**
     * Hybrid segmental + tone pronunciation evaluator.
     */
    private final PronunciationEvaluator evaluator;

    /**
     * Repository persisting speech evaluation attempts and looking up fallback pinyin.
     */
    private final SpeechRepository repository;

    /**
     * Jackson mapper used to serialize syllable diagnostics JSON.
     */
    private final ObjectMapper objectMapper;

    /**
     * Service providing active native speaker tone reference profiles.
     */
    private final ToneReferenceService toneReferenceService;

    /**
     * Transaction operations bounding only the final SQLite write.
     */
    private final TransactionOperations transactionOperations;

    /**
     * Constructs the speech evaluation service with explicit transaction scoping.
     *
     * @param properties speech properties
     * @param wavValidator WAV validator
     * @param recognizer offline speech recognizer
     * @param evaluator pronunciation evaluator
     * @param repository speech repository
     * @param objectMapper Jackson JSON mapper
     * @param toneReferenceService native tone reference service
     * @param transactionTemplate transaction template scoping database writes
     */
    @Autowired
    public SpeechService(
            SpeechProperties properties,
            WavAudioValidator wavValidator,
            SpeechRecognizer recognizer,
            PronunciationEvaluator evaluator,
            SpeechRepository repository,
            ObjectMapper objectMapper,
            ToneReferenceService toneReferenceService,
            TransactionTemplate transactionTemplate) {
        this.properties = properties;
        this.wavValidator = wavValidator;
        this.recognizer = recognizer;
        this.evaluator = evaluator;
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.toneReferenceService = toneReferenceService;
        this.transactionOperations = transactionTemplate != null
                ? transactionTemplate
                : TransactionOperations.withoutTransaction();
    }

    /**
     * Constructs the speech evaluation service without explicit transaction management.
     *
     * @param properties speech properties
     * @param wavValidator WAV validator
     * @param recognizer offline speech recognizer
     * @param evaluator pronunciation evaluator
     * @param repository speech repository
     * @param objectMapper Jackson JSON mapper
     * @param toneReferenceService native tone reference service
     */
    public SpeechService(
            SpeechProperties properties,
            WavAudioValidator wavValidator,
            SpeechRecognizer recognizer,
            PronunciationEvaluator evaluator,
            SpeechRepository repository,
            ObjectMapper objectMapper,
            ToneReferenceService toneReferenceService) {
        this(
                properties,
                wavValidator,
                recognizer,
                evaluator,
                repository,
                objectMapper,
                toneReferenceService,
                null);
    }

    /**
     * Returns current offline speech recognition capabilities and recording limits.
     *
     * @return speech capability response
     */
    public SpeechCapabilityResponse getCapabilities() {
        return new SpeechCapabilityResponse(
                properties.isEnabled(),
                recognizer.isAvailable(),
                recognizer.getModelName(),
                WavAudioValidator.REQUIRED_SAMPLE_RATE,
                properties.getMaxDurationSeconds(),
                properties.getMaxAudioBytes(),
                properties.getPassThreshold(),
                toneReferenceService.getActiveReferenceCount());
    }

    /**
     * Validates an uploaded 16 kHz mono WAV recording, runs offline ASR and tone analysis, and
     * records the scored attempt in SQLite.
     *
     * @param wavBytes uploaded WAV audio bytes
     * @param targetType target context ({@code entry}, {@code phrase}, {@code lesson_phrase}, or {@code quiz})
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param expectedText expected Simplified Chinese text
     * @param expectedPinyin optional canonical pinyin
     * @return scored pronunciation evaluation response
     * @throws InvalidAudioException if audio validation or request text fails checks
     * @throws SpeechUnavailableException if the offline ASR engine is disabled or unloaded
     */
    public SpeechEvaluateResponse evaluate(
            byte[] wavBytes,
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String expectedPinyin) {
        if (!recognizer.isAvailable()) {
            throw new SpeechUnavailableException("Offline speech recognition model is not loaded.");
        }

        String safeTargetType = normalizeTargetType(targetType);
        String cleanExpectedText = expectedText == null ? "" : expectedText.trim();
        if (cleanExpectedText.isEmpty() || cleanExpectedText.length() > 120) {
            throw new InvalidAudioException("expectedText must be between 1 and 120 characters.");
        }

        String resolvedPinyin = resolveExpectedPinyin(cleanExpectedText, entryId, expectedPinyin);
        ValidatedAudio audio = wavValidator.validateAndDecode(wavBytes);
        RecognitionResult recognition = audio.silent()
                ? new RecognitionResult("", java.util.List.of())
                : recognizer.recognize(audio.samples(), audio.sampleRateHz());

        SpeechEvaluateResponse evaluated = evaluator.evaluate(
                safeTargetType,
                entryId,
                phraseId,
                cleanExpectedText,
                resolvedPinyin,
                audio,
                recognition,
                toneReferenceService.getActiveProfile());

        String syllablesJson = objectMapper.writeValueAsString(evaluated.syllables());
        Long persistedId = transactionOperations.execute(status -> repository.saveAttempt(
                safeTargetType,
                entryId,
                phraseId,
                evaluated.expectedText(),
                evaluated.expectedPinyin(),
                evaluated.recognizedText(),
                evaluated.recognizedPinyin(),
                evaluated.overallScore(),
                evaluated.segmentalScore(),
                evaluated.toneScore(),
                evaluated.passed(),
                syllablesJson,
                Instant.now()));
        long attemptId = persistedId == null ? 0L : persistedId;

        return new SpeechEvaluateResponse(
                attemptId,
                evaluated.targetType(),
                evaluated.entryId(),
                evaluated.phraseId(),
                evaluated.expectedText(),
                evaluated.expectedPinyin(),
                evaluated.spokenExpectedPinyin(),
                evaluated.recognizedText(),
                evaluated.recognizedPinyin(),
                evaluated.overallScore(),
                evaluated.segmentalScore(),
                evaluated.toneScore(),
                evaluated.completenessScore(),
                evaluated.passed(),
                evaluated.audioWarnings(),
                evaluated.syllables(),
                evaluated.feedbackSummary(),
                evaluated.referenceCalibrationUsed(),
                evaluated.referenceCalibrationMode());
    }

    /**
     * Resolves canonical pinyin from caller input, linked HSK entry ID, or dictionary lookup.
     *
     * @param expectedText expected Chinese text
     * @param entryId optional HSK entry ID
     * @param expectedPinyin caller-supplied pinyin
     * @return non-empty tone-marked or numbered pinyin
     */
    private String resolveExpectedPinyin(String expectedText, Long entryId, String expectedPinyin) {
        if (expectedPinyin != null && !expectedPinyin.isBlank()) {
            return expectedPinyin.trim();
        }
        if (entryId != null) {
            String fromEntry = repository.findEntryPrimaryPinyinTone(entryId).orElse("");
            if (!fromEntry.isBlank()) {
                return fromEntry;
            }
        }
        String fromWord = repository.findWordPinyinNumbered(expectedText)
                .map(PinyinNormalizer::toToneMarkedPinyin)
                .orElse("");
        if (!fromWord.isBlank()) {
            return fromWord;
        }
        throw new InvalidAudioException("expectedPinyin is required when pinyin cannot be resolved.");
    }

    /**
     * Validates and normalizes the attempt target type against an explicit allowlist.
     *
     * @param raw raw target type parameter
     * @return normalized target type
     */
    private String normalizeTargetType(String raw) {
        if (raw == null) {
            return "entry";
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (!VALID_TARGET_TYPES.contains(lower)) {
            throw new InvalidAudioException("Unsupported speech targetType.");
        }
        return lower;
    }

    /**
     * Runtime exception signaling the offline ASR engine is currently unavailable (HTTP 503).
     */
    public static class SpeechUnavailableException extends RuntimeException {

        /**
         * Constructs an unavailable-speech exception.
         *
         * @param message diagnostic reason
         */
        public SpeechUnavailableException(String message) {
            super(message);
        }
    }
}
