package com.hsk.app.speech;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.speech.PronunciationEvaluator.AnalyzedReference;
import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.ToneReferenceModels.RecommendedCalibrationPhraseDto;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceDto;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceSummaryResponse;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceSyllableDto;
import com.hsk.app.speech.ToneReferenceProfile.ToneCategory;
import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Service managing native Mandarin speaker reference recordings, acoustic Chao contour extraction,
 * and cached {@link ToneReferenceProfile} updates.
 */
@Service
public class ToneReferenceService {

    /**
     * Default speaker label used when the caller leaves {@code speakerLabel} blank.
     */
    private static final String DEFAULT_SPEAKER_LABEL = "Native Reference";

    /**
     * Maximum number of recommended calibration phrases returned in summary responses.
     */
    private static final int MAX_RECOMMENDED_PHRASES = 6;

    /**
     * WAV header and PCM decoder/validator.
     */
    private final WavAudioValidator wavValidator;

    /**
     * Offline speech recognizer used for optional token timestamp alignment when available.
     */
    private final SpeechRecognizer recognizer;

    /**
     * Pronunciation evaluator extracting per-syllable Chao contours and baseline scores.
     */
    private final PronunciationEvaluator evaluator;

    /**
     * Speech repository used for fallback dictionary pinyin lookup.
     */
    private final SpeechRepository speechRepository;

    /**
     * Tone reference repository persisting references and contours.
     */
    private final ToneReferenceRepository repository;

    /**
     * Transaction operations bounding only SQLite write operations.
     */
    private final TransactionOperations transactionOperations;

    /**
     * Lazily loaded immutable snapshots of active native tone references keyed by learner profile ID.
     */
    private final ConcurrentMap<Long, ToneReferenceProfile> cachedProfiles = new ConcurrentHashMap<>();

    /**
     * Constructs the tone reference service with explicit transaction scoping.
     *
     * @param wavValidator WAV validator
     * @param recognizer offline speech recognizer
     * @param evaluator pronunciation evaluator
     * @param speechRepository speech repository
     * @param repository tone reference repository
     * @param transactionTemplate transaction template scoping database writes
     */
    @Autowired
    public ToneReferenceService(
            WavAudioValidator wavValidator,
            SpeechRecognizer recognizer,
            PronunciationEvaluator evaluator,
            SpeechRepository speechRepository,
            ToneReferenceRepository repository,
            TransactionTemplate transactionTemplate) {
        this.wavValidator = wavValidator;
        this.recognizer = recognizer;
        this.evaluator = evaluator;
        this.speechRepository = speechRepository;
        this.repository = repository;
        this.transactionOperations = transactionTemplate != null
                ? transactionTemplate
                : TransactionOperations.withoutTransaction();
    }

    /**
     * Constructs the tone reference service without explicit transaction management.
     *
     * @param wavValidator WAV validator
     * @param recognizer offline speech recognizer
     * @param evaluator pronunciation evaluator
     * @param speechRepository speech repository
     * @param repository tone reference repository
     */
    public ToneReferenceService(
            WavAudioValidator wavValidator,
            SpeechRecognizer recognizer,
            PronunciationEvaluator evaluator,
            SpeechRepository speechRepository,
            ToneReferenceRepository repository) {
        this(wavValidator, recognizer, evaluator, speechRepository, repository, null);
    }

    /**
     * Returns the cached active {@link ToneReferenceProfile} for the current learner profile,
     * loading it from SQLite on demand.
     *
     * @return immutable active tone reference profile
     */
    public ToneReferenceProfile getActiveProfile() {
        long profileId = ProfileContext.currentProfileId();
        return cachedProfiles.computeIfAbsent(profileId, ignored -> repository.loadActiveProfile());
    }

    /**
     * Clears the cached {@link ToneReferenceProfile} for the active learner profile so subsequent
     * evaluations reload from SQLite.
     */
    public void invalidateCache() {
        cachedProfiles.remove(ProfileContext.currentProfileId());
    }

    /**
     * Evicts the cached {@link ToneReferenceProfile} for a specific learner profile ID.
     *
     * @param profileId learner profile primary key
     */
    public void invalidateProfile(long profileId) {
        cachedProfiles.remove(profileId);
    }

    /**
     * Returns the count of currently enabled native speaker reference recordings.
     *
     * @return active reference count
     */
    public int getActiveReferenceCount() {
        return getActiveProfile().activeReferenceCount();
    }

    /**
     * Returns all saved native tone references, aggregate tone coverage across enabled voiced
     * syllables, and suggested calibration phrases.
     *
     * @return tone reference summary payload
     */
    public ToneReferenceSummaryResponse getSummary() {
        List<ToneReferenceDto> refs = repository.findAllReferences();
        Map<String, Integer> coverage = ToneCategory.emptyCoverageMap();
        int enabledCount = 0;
        int totalVoiced = 0;

        for (ToneReferenceDto ref : refs) {
            if (!ref.enabled()) {
                continue;
            }
            enabledCount++;
            for (ToneReferenceSyllableDto syl : ref.syllables()) {
                if (syl.voiced()) {
                    totalVoiced++;
                    String key = ToneCategory.from(syl.spokenTone(), syl.finalSyllable()).coverageKey();
                    coverage.merge(key, 1, Integer::sum);
                }
            }
        }

        List<RecommendedCalibrationPhraseDto> recommended =
                repository.findRecommendedCalibrationPhrases(MAX_RECOMMENDED_PHRASES);
        return new ToneReferenceSummaryResponse(
                refs.size(),
                enabledCount,
                totalVoiced,
                Map.copyOf(coverage),
                refs,
                recommended);
    }

    /**
     * Validates a submitted 16 kHz mono WAV reference recording, extracts per-syllable Chao 1–5
     * pitch contours, stores the recording in SQLite, and invalidates the active profile cache.
     *
     * @param wavBytes uploaded 16 kHz mono PCM WAV bytes
     * @param phraseId optional linked {@code example_phrases.id}
     * @param expectedText expected Simplified Chinese phrase or word
     * @param expectedPinyin optional canonical pinyin
     * @param speakerLabel optional speaker label (defaults to {@code "Native Reference"})
     * @return persisted {@link ToneReferenceDto}
     */
    public ToneReferenceDto submitReference(
            byte[] wavBytes,
            Long phraseId,
            String expectedText,
            String expectedPinyin,
            String speakerLabel) {
        String cleanText = expectedText == null ? "" : expectedText.trim();
        if (cleanText.isEmpty() || cleanText.length() > 120) {
            throw new InvalidAudioException("expectedText must be between 1 and 120 characters.");
        }
        String cleanSpeaker = (speakerLabel == null || speakerLabel.isBlank())
                ? DEFAULT_SPEAKER_LABEL
                : speakerLabel.trim();
        if (cleanSpeaker.length() > 40) {
            cleanSpeaker = cleanSpeaker.substring(0, 40);
        }

        ValidatedAudio audio = wavValidator.validateAndDecode(wavBytes);
        if (audio.silent()) {
            throw new InvalidAudioException(
                    "Reference recording appears silent. Please record clear Mandarin speech.");
        }

        String resolvedPinyin = resolveExpectedPinyin(cleanText, phraseId, expectedPinyin);
        RecognitionResult recognition = recognizer.isAvailable()
                ? recognizer.recognize(audio.samples(), audio.sampleRateHz())
                : new RecognitionResult("", List.of());

        AnalyzedReference analyzed = evaluator.analyzeReference(cleanText, resolvedPinyin, audio, recognition);
        if (analyzed.syllables().isEmpty()) {
            throw new InvalidAudioException("Could not extract Mandarin syllables for expectedText.");
        }

        boolean anyVoiced = analyzed.syllables().stream().anyMatch(s -> s.voiced());
        if (!anyVoiced) {
            throw new InvalidAudioException(
                    "No voiced pitch contour could be extracted from this reference recording.");
        }

        String finalSpeaker = cleanSpeaker;
        ToneReferenceDto saved = transactionOperations.execute(status -> {
            long id = repository.saveReference(finalSpeaker, phraseId, analyzed, wavBytes, Instant.now());
            repository.updateDurationSeconds(id, audio.durationSeconds());
            return repository.findReferenceById(id)
                    .orElseThrow(() -> new IllegalStateException("Saved tone reference not found: " + id));
        });
        invalidateCache();
        return saved;
    }

    /**
     * Retrieves stored 16 kHz mono WAV audio bytes for a reference recording.
     *
     * @param id reference primary key
     * @return optional WAV bytes
     */
    public Optional<byte[]> getAudioWav(long id) {
        return repository.findAudioWavById(id);
    }

    /**
     * Enables or pauses a native speaker tone reference and refreshes the active calibration cache.
     *
     * @param id reference primary key
     * @param enabled desired active flag
     * @return updated {@link ToneReferenceDto} if found
     */
    @Transactional
    public Optional<ToneReferenceDto> setEnabled(long id, boolean enabled) {
        int updated = repository.updateEnabled(id, enabled);
        if (updated <= 0) {
            return Optional.empty();
        }
        invalidateCache();
        return repository.findReferenceById(id);
    }

    /**
     * Deletes a native speaker tone reference and refreshes the active calibration cache.
     *
     * @param id reference primary key
     * @return {@code true} if a row was deleted
     */
    @Transactional
    public boolean delete(long id) {
        int deleted = repository.deleteById(id);
        if (deleted > 0) {
            invalidateCache();
            return true;
        }
        return false;
    }

    /**
     * Resolves canonical pinyin from caller input, linked phrase ID, or dictionary word lookup.
     *
     * @param expectedText expected Chinese text
     * @param phraseId optional {@code example_phrases.id}
     * @param expectedPinyin caller-supplied pinyin
     * @return non-empty canonical pinyin
     */
    private String resolveExpectedPinyin(String expectedText, Long phraseId, String expectedPinyin) {
        if (expectedPinyin != null && !expectedPinyin.isBlank()) {
            return expectedPinyin.trim();
        }
        if (phraseId != null) {
            String fromPhrase = repository.findPhrasePinyinById(phraseId).orElse("");
            if (!fromPhrase.isBlank()) {
                return fromPhrase;
            }
        }
        String fromWord = speechRepository.findWordPinyinNumbered(expectedText)
                .map(PinyinNormalizer::toToneMarkedPinyin)
                .orElse("");
        if (!fromWord.isBlank()) {
            return fromWord;
        }
        throw new InvalidAudioException("expectedPinyin is required when pinyin cannot be resolved.");
    }
}
