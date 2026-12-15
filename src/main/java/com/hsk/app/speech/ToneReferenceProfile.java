package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.PitchPointDto;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable in-memory snapshot of enabled native speaker tone reference contours used during
 * pronunciation evaluation for both exact-phrase matching and global tone-profile calibration.
 */
public final class ToneReferenceProfile {

    /**
     * Empty profile used when no native reference recordings are enabled.
     */
    public static final ToneReferenceProfile EMPTY = new ToneReferenceProfile(0, Map.of(), Map.of(), Map.of());

    /**
     * Number of enabled native reference recordings represented in this profile.
     */
    private final int activeReferenceCount;

    /**
     * Enabled phrase references indexed by {@code example_phrases.id}.
     */
    private final Map<Long, List<PhraseReference>> byPhraseId;

    /**
     * Enabled phrase references indexed by Hanzi-only normalized Chinese text.
     */
    private final Map<String, List<PhraseReference>> byNormalizedText;

    /**
     * Global voiced syllable reference exemplars grouped by {@link ToneCategory}.
     */
    private final Map<ToneCategory, List<ReferenceContour>> globalByCategory;

    /**
     * Constructs an immutable tone reference profile.
     *
     * @param activeReferenceCount count of enabled references
     * @param byPhraseId phrase references indexed by {@code phraseId}
     * @param byNormalizedText phrase references indexed by normalized Hanzi text
     * @param globalByCategory global voiced contours indexed by {@link ToneCategory}
     */
    public ToneReferenceProfile(
            int activeReferenceCount,
            Map<Long, List<PhraseReference>> byPhraseId,
            Map<String, List<PhraseReference>> byNormalizedText,
            Map<ToneCategory, List<ReferenceContour>> globalByCategory) {
        this.activeReferenceCount = activeReferenceCount;
        this.byPhraseId = Map.copyOf(byPhraseId);
        this.byNormalizedText = Map.copyOf(byNormalizedText);
        this.globalByCategory = Map.copyOf(globalByCategory);
    }

    /**
     * Returns the count of enabled native reference recordings in this profile.
     *
     * @return enabled reference count
     */
    public int activeReferenceCount() {
        return activeReferenceCount;
    }

    /**
     * Returns whether this profile contains any active native reference contours.
     *
     * @return {@code true} if at least one enabled reference exists
     */
    public boolean isEmpty() {
        return activeReferenceCount <= 0 && globalByCategory.isEmpty();
    }

    /**
     * Resolves the phrase-specific and global tone reference context for a single target syllable.
     *
     * @param phraseId optional linked example phrase ID
     * @param normalizedText Hanzi-only concatenated Chinese text
     * @param expectedSyllableCount total expected syllable count in the target utterance
     * @param syllableIndex zero-based syllable index within the target utterance
     * @return matching reference context (never {@code null})
     */
    public ToneReferenceContext contextFor(
            Long phraseId,
            String normalizedText,
            int expectedSyllableCount,
            int syllableIndex) {
        if (isEmpty() || syllableIndex < 0 || syllableIndex >= expectedSyllableCount) {
            return ToneReferenceContext.NONE;
        }

        List<ReferenceContour> matchingContours = new ArrayList<>();
        Set<Long> seenRefIds = new LinkedHashSet<>();

        if (phraseId != null) {
            collectPhraseContours(byPhraseId.get(phraseId), expectedSyllableCount, syllableIndex,
                    seenRefIds, matchingContours);
        }
        if (normalizedText != null && !normalizedText.isEmpty()) {
            collectPhraseContours(byNormalizedText.get(normalizedText), expectedSyllableCount, syllableIndex,
                    seenRefIds, matchingContours);
        }

        return new ToneReferenceContext(
                matchingContours.isEmpty() ? List.of() : List.copyOf(matchingContours),
                globalByCategory);
    }

    /**
     * Collects voiced contours at {@code syllableIndex} from matching {@link PhraseReference} entries.
     *
     * @param candidates phrase references matching the key
     * @param expectedSyllableCount expected syllable count
     * @param syllableIndex zero-based target syllable index
     * @param seenRefIds deduplication set of reference IDs
     * @param out accumulator list of matching syllable contours
     */
    private static void collectPhraseContours(
            List<PhraseReference> candidates,
            int expectedSyllableCount,
            int syllableIndex,
            Set<Long> seenRefIds,
            List<ReferenceContour> out) {
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        for (PhraseReference ref : candidates) {
            if (ref.syllableCount() != expectedSyllableCount || !seenRefIds.add(ref.referenceId())) {
                continue;
            }
            if (syllableIndex < ref.syllables().size()) {
                ReferenceContour contour = ref.syllables().get(syllableIndex);
                if (contour != null && contour.chaoPoints().length >= 2) {
                    out.add(contour);
                }
            }
        }
    }

    /**
     * Spoken Mandarin tone categories used to partition reference exemplars (separating non-final
     * half-third contours from utterance-final third-tone contours).
     */
    public enum ToneCategory {
        /**
         * Tone 1 (high level).
         */
        TONE_1("tone1"),
        /**
         * Tone 2 (rising).
         */
        TONE_2("tone2"),
        /**
         * Non-final Tone 3 (half-third low realization).
         */
        TONE_3_NONFINAL("tone3Half"),
        /**
         * Utterance-final Tone 3 (dipping or low-floor realization).
         */
        TONE_3_FINAL("tone3Full"),
        /**
         * Tone 4 (falling).
         */
        TONE_4("tone4"),
        /**
         * Tone 5 (neutral tone).
         */
        TONE_5("tone5");

        /**
         * JSON summary coverage key associated with this category.
         */
        private final String coverageKey;

        /**
         * Constructs a tone category constant.
         *
         * @param coverageKey JSON key used in coverage maps
         */
        ToneCategory(String coverageKey) {
            this.coverageKey = coverageKey;
        }

        /**
         * Returns the JSON coverage map key for this category.
         *
         * @return coverage key string
         */
        public String coverageKey() {
            return coverageKey;
        }

        /**
         * Maps a spoken tone number ({@code 1..5}) and finality flag to its {@link ToneCategory}.
         *
         * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
         * @param isFinal whether the syllable is utterance-final
         * @return corresponding {@link ToneCategory}
         */
        public static ToneCategory from(int spokenTone, boolean isFinal) {
            return switch (spokenTone) {
                case 1 -> TONE_1;
                case 2 -> TONE_2;
                case 3 -> isFinal ? TONE_3_FINAL : TONE_3_NONFINAL;
                case 4 -> TONE_4;
                default -> TONE_5;
            };
        }

        /**
         * Creates an ordered zero-initialized coverage map containing every tone category key.
         *
         * @return mutable zero-initialized coverage map
         */
        public static Map<String, Integer> emptyCoverageMap() {
            Map<String, Integer> map = new LinkedHashMap<>();
            for (ToneCategory cat : values()) {
                map.put(cat.coverageKey, 0);
            }
            return map;
        }
    }

    /**
     * Immutable Chao 1–5 contour and shape descriptors for one voiced syllable in a native recording.
     *
     * @param chaoPoints resampled 7-point Chao 1–5 pitch contour
     * @param startMean mean Chao height over the initial third
     * @param endMean mean Chao height over the final third
     * @param mean overall mean Chao height
     * @param min minimum Chao height
     * @param max maximum Chao height
     * @param slope {@code endMean - startMean}
     * @param dip {@code min(startMean, endMean) - min}
     * @param minPosFraction normalized index of minimum pitch
     * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
     * @param finalSyllable whether the reference syllable was utterance-final
     * @param speakerLabel speaker label of the source recording
     */
    public record ReferenceContour(
            double[] chaoPoints,
            double startMean,
            double endMean,
            double mean,
            double min,
            double max,
            double slope,
            double dip,
            double minPosFraction,
            int spokenTone,
            boolean finalSyllable,
            String speakerLabel) {

        /**
         * Defensively copies the Chao pitch point array upon construction.
         *
         * @param chaoPoints resampled Chao points
         * @param startMean initial-third mean
         * @param endMean final-third mean
         * @param mean overall mean
         * @param min minimum height
         * @param max maximum height
         * @param slope pitch slope
         * @param dip dip depth
         * @param minPosFraction normalized minimum position
         * @param spokenTone spoken tone
         * @param finalSyllable finality flag
         * @param speakerLabel speaker label
         */
        public ReferenceContour {
            chaoPoints = chaoPoints == null ? new double[0] : Arrays.copyOf(chaoPoints, chaoPoints.length);
        }

        /**
         * Returns a defensive copy of the Chao 1–5 points.
         *
         * @return copy of {@code chaoPoints}
         */
        @Override
        public double[] chaoPoints() {
            return Arrays.copyOf(chaoPoints, chaoPoints.length);
        }

        /**
         * Converts the internal Chao point array into normalized {@link PitchPointDto} objects.
         *
         * @return immutable list of {@link PitchPointDto}
         */
        public List<PitchPointDto> toPitchPoints() {
            return toPitchPoints(chaoPoints);
        }

        /**
         * Converts an array of Chao 1–5 values into normalized {@link PitchPointDto} coordinates.
         *
         * @param points ordered Chao values
         * @return immutable list of {@link PitchPointDto}
         */
        public static List<PitchPointDto> toPitchPoints(double[] points) {
            if (points == null || points.length == 0) {
                return List.of();
            }
            List<PitchPointDto> out = new ArrayList<>(points.length);
            int denom = Math.max(1, points.length - 1);
            for (int i = 0; i < points.length; i++) {
                double frac = points.length == 1 ? 0.0 : (double) i / denom;
                out.add(new PitchPointDto(
                        Math.round(frac * 1000.0) / 1000.0,
                        Math.round(points[i] * 1000.0) / 1000.0));
            }
            return List.copyOf(out);
        }
    }

    /**
     * Indexed native speaker phrase recording holding per-syllable {@link ReferenceContour} entries
     * (with {@code null} elements allowed for unvoiced syllables).
     *
     * @param referenceId database ID in {@code speech_tone_references}
     * @param speakerLabel speaker label
     * @param syllableCount expected syllable count
     * @param syllables ordered list of syllable contours ({@code null} for unvoiced slots)
     */
    public record PhraseReference(
            long referenceId,
            String speakerLabel,
            int syllableCount,
            List<ReferenceContour> syllables) {

        /**
         * Wraps the syllable contour list as unmodifiable while permitting {@code null} unvoiced slots.
         *
         * @param referenceId database ID
         * @param speakerLabel speaker label
         * @param syllableCount expected syllable count
         * @param syllables syllable list
         */
        public PhraseReference {
            syllables = syllables == null
                    ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(syllables));
        }
    }

    /**
     * Syllable-level lookup context passed into {@link ToneAnalyzer#evaluateSyllable} containing
     * matching phrase-specific contours and global tone-category exemplars.
     *
     * @param phraseSyllableRefs matching contours from enabled recordings of the exact same phrase
     * @param globalByCategory global voiced reference contours grouped by {@link ToneCategory}
     */
    public record ToneReferenceContext(
            List<ReferenceContour> phraseSyllableRefs,
            Map<ToneCategory, List<ReferenceContour>> globalByCategory) {

        /**
         * Empty context used when no calibration data is available.
         */
        public static final ToneReferenceContext NONE = new ToneReferenceContext(List.of(), Map.of());

        /**
         * Returns whether phrase-specific contours are available for this syllable.
         *
         * @return {@code true} when at least one exact-phrase contour exists
         */
        public boolean hasPhraseRefs() {
            return phraseSyllableRefs != null && !phraseSyllableRefs.isEmpty();
        }

        /**
         * Returns whether global tone-category exemplars exist for the target spoken tone.
         *
         * @param spokenTone expected spoken tone ({@code 1..5})
         * @param isFinal whether the syllable is utterance-final
         * @return {@code true} when global exemplars exist for that tone category
         */
        public boolean hasGlobalRefsFor(int spokenTone, boolean isFinal) {
            if (globalByCategory == null || globalByCategory.isEmpty()) {
                return false;
            }
            List<ReferenceContour> list = globalByCategory.get(ToneCategory.from(spokenTone, isFinal));
            return list != null && !list.isEmpty();
        }

        /**
         * Returns whether either phrase-specific or global reference data is available for scoring
         * the target syllable.
         *
         * @param spokenTone expected spoken tone ({@code 1..5})
         * @param isFinal whether the syllable is utterance-final
         * @return {@code true} if calibration applies
         */
        public boolean hasAnyReferenceFor(int spokenTone, boolean isFinal) {
            return hasPhraseRefs() || hasGlobalRefsFor(spokenTone, isFinal);
        }
    }
}
