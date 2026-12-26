package com.hsk.app.speech;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import com.hsk.app.speech.SpeechModels.SpeechEvaluateResponse;
import com.hsk.app.speech.SpeechModels.SyllableEvaluationDto;
import com.hsk.app.speech.ToneAnalyzer.ContourMetrics;
import com.hsk.app.speech.ToneAnalyzer.SyllableObservation;
import com.hsk.app.speech.ToneAnalyzer.SyllableToneResult;
import com.hsk.app.speech.ToneAnalyzer.UtterancePitch;
import com.hsk.app.speech.ToneReferenceProfile.ToneReferenceContext;
import com.hsk.app.speech.ToneSandhiNormalizer.SandhiSyllable;
import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Evaluates Mandarin pronunciation by combining ASR character-to-pinyin alignment (initial/final
 * diagnostics), Mandarin tone sandhi normalization, and acoustic YIN F0 pitch contour analysis.
 */
@Component
public class PronunciationEvaluator {

    /**
     * Maximum Chinese word span checked during greedy longest-match pinyin lookup.
     */
    private static final int MAX_WORD_LOOKUP_LEN = 4;

    /**
     * Maximum number of slash-separated word or pinyin alternative combinations evaluated per request.
     */
    private static final int MAX_OPTION_COMBINATIONS = 16;

    /**
     * Pattern matching slash-separated single Chinese character alternatives (e.g., {@code 他/她}).
     */
    private static final Pattern HANZI_OPTION_PATTERN = Pattern.compile("\\p{IsHan}(?:/\\p{IsHan})+");

    /**
     * Common Mandarin consonant initial confusion pairs awarded partial credit and specific tips.
     */
    private static final Map<String, String> INITIAL_CONFUSION_TIPS = Map.ofEntries(
            Map.entry("zh:z", "Curl the tongue tip back slightly for retroflex 'zh' (vs flat 'z')."),
            Map.entry("z:zh", "Keep the tongue tip flat behind the teeth for 'z' (vs retroflex 'zh')."),
            Map.entry("ch:c", "Curl the tongue tip back slightly for retroflex 'ch' (vs flat 'c')."),
            Map.entry("c:ch", "Keep the tongue tip flat behind the teeth for 'c' (vs retroflex 'ch')."),
            Map.entry("sh:s", "Curl the tongue tip back slightly for retroflex 'sh' (vs flat 's')."),
            Map.entry("s:sh", "Keep the tongue tip flat behind the teeth for 's' (vs retroflex 'sh')."),
            Map.entry("l:n", "Release air around the sides of the tongue for 'l' (vs nasal 'n')."),
            Map.entry("n:l", "Let air resonate through the nose for 'n' (vs lateral 'l')."),
            Map.entry("r:l", "Curl the tongue back without touching the roof for 'r'."),
            Map.entry("l:r", "Touch the tongue tip lightly behind the upper teeth for 'l'."),
            Map.entry("j:zh", "Press the tongue blade against the hard palate with spread lips for 'j'."),
            Map.entry("q:ch", "Press the tongue blade against the hard palate with strong air puff for 'q'."),
            Map.entry("x:sh", "Flatten the tongue blade near the hard palate with spread lips for 'x'."),
            Map.entry("b:p", "Reduce the burst of air on unaspirated 'b' (vs aspirated 'p')."),
            Map.entry("p:b", "Release a strong puff of air on aspirated 'p' (vs 'b')."),
            Map.entry("d:t", "Reduce the burst of air on unaspirated 'd' (vs aspirated 't')."),
            Map.entry("t:d", "Release a strong puff of air on aspirated 't' (vs 'd')."),
            Map.entry("g:k", "Reduce the burst of air on unaspirated 'g' (vs aspirated 'k')."),
            Map.entry("k:g", "Release a strong puff of air on aspirated 'k' (vs 'g').")
    );

    /**
     * Common Mandarin vowel/nasal final confusion pairs awarded partial credit and specific tips.
     */
    private static final Set<String> CLOSE_FINAL_PAIRS = Set.of(
            "an:ang", "ang:an",
            "en:eng", "eng:en",
            "in:ing", "ing:in",
            "ian:iang", "iang:ian",
            "uan:uang", "uang:uan",
            "u:v", "v:u",
            "uo:o", "o:uo",
            "ui:uei", "uei:ui",
            "iu:iou", "iou:iu",
            "un:uen", "uen:un"
    );

    /**
     * Repository used to resolve recognized Simplified Chinese words/characters into pinyin.
     */
    private final SpeechRepository repository;

    /**
     * Acoustic tone pitch analyzer.
     */
    private final ToneAnalyzer toneAnalyzer;

    /**
     * Speech configuration properties providing pass threshold.
     */
    private final SpeechProperties properties;

    /**
     * Constructs the pronunciation evaluator.
     *
     * @param repository speech repository
     * @param toneAnalyzer YIN tone analyzer
     * @param properties speech properties
     */
    public PronunciationEvaluator(
            SpeechRepository repository,
            ToneAnalyzer toneAnalyzer,
            SpeechProperties properties) {
        this.repository = repository;
        this.toneAnalyzer = toneAnalyzer;
        this.properties = properties;
    }

    /**
     * Evaluates an utterance against the expected Chinese text and canonical pinyin without
     * native reference calibration.
     *
     * @param targetType target context
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param expectedText expected Chinese text
     * @param canonicalPinyin canonical tone-marked or numbered pinyin
     * @param audio validated 16 kHz PCM samples and signal warnings
     * @param recognition offline ASR output
     * @return full pronunciation evaluation breakdown (with {@code attemptId == 0} prior to persistence)
     */
    public SpeechEvaluateResponse evaluate(
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String canonicalPinyin,
            ValidatedAudio audio,
            RecognitionResult recognition) {
        return evaluate(targetType, entryId, phraseId, expectedText, canonicalPinyin, audio, recognition,
                ToneReferenceProfile.EMPTY);
    }

    /**
     * Evaluates an utterance against the expected Chinese text and canonical pinyin using an
     * optional native speaker {@link ToneReferenceProfile}.
     *
     * @param targetType target context
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param expectedText expected Chinese text
     * @param canonicalPinyin canonical tone-marked or numbered pinyin
     * @param audio validated 16 kHz PCM samples and signal warnings
     * @param recognition offline ASR output
     * @param referenceProfile active native speaker tone reference profile
     * @return full pronunciation evaluation breakdown (with {@code attemptId == 0} prior to persistence)
     */
    public SpeechEvaluateResponse evaluate(
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String canonicalPinyin,
            ValidatedAudio audio,
            RecognitionResult recognition,
            ToneReferenceProfile referenceProfile) {
        ToneReferenceProfile safeProfile = referenceProfile == null
                ? ToneReferenceProfile.EMPTY
                : referenceProfile;
        String recognizedText = recognition.rawText() == null ? "" : recognition.rawText().trim();
        List<RecognizedSyllable> recognized = resolveRecognizedSyllables(recognizedText, recognition.tokens());
        String recognizedPinyin = formatRecognizedPinyin(recognized);

        List<ExpectedCandidate> candidates = buildCandidates(expectedText, canonicalPinyin);
        if (audio.silent()) {
            ExpectedCandidate primary = candidates.get(0);
            List<SandhiSyllable> expected = ToneSandhiNormalizer.normalize(primary.text(), primary.pinyin());
            String expectedPinyinTone = PinyinNormalizer.toToneMarkedPinyin(
                    PinyinNormalizer.toNumberedPinyin(primary.pinyin()));
            String spokenExpectedPinyin = ToneSandhiNormalizer.toSpokenToneMarkedPinyin(expected);
            return buildSilentResponse(
                    targetType, entryId, phraseId, expectedText, expectedPinyinTone,
                    spokenExpectedPinyin, recognizedText, recognizedPinyin, audio, expected);
        }

        UtterancePitch pitch = toneAnalyzer.analyzeUtterance(audio.samples(), audio.sampleRateHz());
        SpeechEvaluateResponse best = null;
        for (ExpectedCandidate candidate : candidates) {
            SpeechEvaluateResponse current = evaluateCandidate(
                    targetType, entryId, phraseId, expectedText, candidate,
                    audio, recognition, recognizedText, recognized, recognizedPinyin, pitch, safeProfile);
            if (best == null || isBetterCandidate(current, best)) {
                best = current;
            }
        }
        return best;
    }

    /**
     * Analyzes a native speaker reference recording and extracts per-syllable Chao 1–5 contours,
     * pitch metrics, and baseline uncalibrated tone diagnostics for persistence.
     *
     * @param expectedText expected Simplified Chinese text
     * @param canonicalPinyin canonical tone-marked or numbered pinyin
     * @param audio validated 16 kHz PCM samples
     * @param recognition optional offline ASR output
     * @return extracted reference metadata and per-syllable contours
     */
    public AnalyzedReference analyzeReference(
            String expectedText,
            String canonicalPinyin,
            ValidatedAudio audio,
            RecognitionResult recognition) {
        String recognizedText = recognition.rawText() == null ? "" : recognition.rawText().trim();
        List<RecognizedSyllable> recognized = resolveRecognizedSyllables(recognizedText, recognition.tokens());
        List<ExpectedCandidate> candidates = buildCandidates(expectedText, canonicalPinyin);
        ExpectedCandidate chosen = selectBestCandidateForReference(candidates, recognized);

        List<SandhiSyllable> expected = ToneSandhiNormalizer.normalize(chosen.text(), chosen.pinyin());
        String normalizedText = String.join("", ToneSandhiNormalizer.extractHanziCharacters(chosen.text()));
        String expectedPinyinTone = PinyinNormalizer.toToneMarkedPinyin(
                PinyinNormalizer.toNumberedPinyin(chosen.pinyin()));
        String spokenExpectedPinyin = ToneSandhiNormalizer.toSpokenToneMarkedPinyin(expected);

        UtterancePitch pitch = toneAnalyzer.analyzeUtterance(audio.samples(), audio.sampleRateHz());
        if (expected.isEmpty()) {
            return new AnalyzedReference(
                    expectedText,
                    normalizedText,
                    expectedPinyinTone,
                    spokenExpectedPinyin,
                    recognizedText,
                    pitch.rawSpanSemitones(),
                    0.0,
                    List.of());
        }

        List<double[]> energyBounds = toneAnalyzer.estimateEnergyBoundaries(
                audio.samples(), audio.sampleRateHz(), expected.size());
        int[] alignment = alignSyllables(expected, recognized);

        List<ExtractedReferenceSyllable> extracted = new ArrayList<>(expected.size());
        double baselineSum = 0.0;
        for (int i = 0; i < expected.size(); i++) {
            SandhiSyllable exp = expected.get(i);
            int recIdx = alignment[i];
            RecognizedSyllable rec = recIdx >= 0 ? recognized.get(recIdx) : null;
            double[] fallbackBounds = energyBounds.get(i);
            double tStart = (rec != null && rec.startSec() >= 0.0 && rec.endSec() > rec.startSec())
                    ? rec.startSec()
                    : fallbackBounds[0];
            double tEnd = (rec != null && rec.startSec() >= 0.0 && rec.endSec() > rec.startSec())
                    ? rec.endSec()
                    : fallbackBounds[1];
            boolean isFinal = (i == expected.size() - 1);
            int prevTone = i > 0 ? expected.get(i - 1).spokenTone() : 0;
            int nextTone = i + 1 < expected.size() ? expected.get(i + 1).spokenTone() : 0;

            SyllableObservation obs = toneAnalyzer.extractSyllableObservation(pitch, tStart, tEnd);
            SyllableToneResult baseline = toneAnalyzer.evaluateSyllable(
                    pitch, tStart, tEnd, exp.spokenTone(), isFinal);
            baselineSum += baseline.toneScore();

            extracted.add(new ExtractedReferenceSyllable(
                    i,
                    exp.character(),
                    exp.baseSyllable(),
                    exp.canonicalTone(),
                    exp.spokenTone(),
                    isFinal,
                    prevTone,
                    nextTone,
                    obs.voiced(),
                    obs.chaoPoints(),
                    obs.metrics(),
                    baseline.detectedTone(),
                    baseline.toneScore()));
        }

        return new AnalyzedReference(
                expectedText,
                normalizedText,
                expectedPinyinTone,
                spokenExpectedPinyin,
                recognizedText,
                round3(pitch.rawSpanSemitones()),
                round3(baselineSum / expected.size()),
                List.copyOf(extracted));
    }

    /**
     * Picks the expanded candidate whose text/pinyin aligns best with ASR output when storing a
     * reference recording, defaulting to the primary candidate if ASR produced no syllables.
     *
     * @param candidates expanded candidate options
     * @param recognized resolved ASR syllables
     * @return chosen {@link ExpectedCandidate}
     */
    private ExpectedCandidate selectBestCandidateForReference(
            List<ExpectedCandidate> candidates,
            List<RecognizedSyllable> recognized) {
        if (candidates.size() <= 1 || recognized.isEmpty()) {
            return candidates.get(0);
        }
        ExpectedCandidate best = candidates.get(0);
        double bestOverlap = -1.0;
        for (ExpectedCandidate candidate : candidates) {
            List<SandhiSyllable> exp = ToneSandhiNormalizer.normalize(candidate.text(), candidate.pinyin());
            if (exp.isEmpty()) {
                continue;
            }
            int[] alignment = alignSyllables(exp, recognized);
            double overlap = 0.0;
            for (int i = 0; i < exp.size(); i++) {
                if (alignment[i] >= 0) {
                    overlap += alignmentSimilarity(exp.get(i), recognized.get(alignment[i]));
                }
            }
            if (overlap > bestOverlap + 1e-6) {
                bestOverlap = overlap;
                best = candidate;
            }
        }
        return best;
    }

    /**
     * Builds the empty/silent fallback response when no speech was detected or no syllables exist.
     *
     * @param targetType target context
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param expectedText original expected Chinese text
     * @param expectedPinyinTone canonical tone-marked pinyin for the chosen candidate
     * @param spokenExpectedPinyin sandhi-adjusted spoken pinyin for the chosen candidate
     * @param recognizedText recognized transcript
     * @param recognizedPinyin recognized tone-marked pinyin
     * @param audio validated audio container
     * @param expected expected sandhi syllables
     * @return zero-scored response
     */
    private SpeechEvaluateResponse buildSilentResponse(
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String expectedPinyinTone,
            String spokenExpectedPinyin,
            String recognizedText,
            String recognizedPinyin,
            ValidatedAudio audio,
            List<SandhiSyllable> expected) {
        List<SyllableEvaluationDto> emptySyllables = expected.stream()
                .map(s -> new SyllableEvaluationDto(
                        s.character(),
                        s.canonicalNumbered(),
                        s.canonicalTone(),
                        s.spokenTone(),
                        "",
                        null,
                        false,
                        false,
                        false,
                        0.0,
                        s.sandhiNote(),
                        "No speech detected for this syllable.",
                        List.of(),
                        List.of(),
                        "none"))
                .toList();
        return new SpeechEvaluateResponse(
                0L,
                targetType,
                entryId,
                phraseId,
                expectedText,
                expectedPinyinTone,
                spokenExpectedPinyin,
                recognizedText,
                recognizedPinyin,
                0.0,
                0.0,
                0.0,
                0.0,
                false,
                audio.warnings(),
                emptySyllables,
                "No speech was detected. Please speak clearly into the microphone and try again.",
                false,
                "none");
    }

    /**
     * Evaluates one concrete expected text + pinyin option against precomputed ASR and pitch outputs.
     *
     * @param targetType target context
     * @param entryId optional HSK entry ID
     * @param phraseId optional phrase ID
     * @param originalExpectedText original caller-supplied expected Chinese text
     * @param candidate single expanded Chinese text + pinyin option
     * @param audio validated 16 kHz PCM samples and signal warnings
     * @param recognition offline ASR output
     * @param recognizedText trimmed recognized text
     * @param recognized resolved recognized syllables
     * @param recognizedPinyin formatted recognized pinyin
     * @param pitch precomputed F0 pitch contour
     * @param referenceProfile active native speaker tone reference profile
     * @return evaluation response for this option
     */
    private SpeechEvaluateResponse evaluateCandidate(
            String targetType,
            Long entryId,
            Long phraseId,
            String originalExpectedText,
            ExpectedCandidate candidate,
            ValidatedAudio audio,
            RecognitionResult recognition,
            String recognizedText,
            List<RecognizedSyllable> recognized,
            String recognizedPinyin,
            UtterancePitch pitch,
            ToneReferenceProfile referenceProfile) {
        List<SandhiSyllable> expected = ToneSandhiNormalizer.normalize(candidate.text(), candidate.pinyin());
        String expectedPinyinTone = PinyinNormalizer.toToneMarkedPinyin(
                PinyinNormalizer.toNumberedPinyin(candidate.pinyin()));
        String spokenExpectedPinyin = ToneSandhiNormalizer.toSpokenToneMarkedPinyin(expected);

        if (expected.isEmpty()) {
            return buildSilentResponse(
                    targetType, entryId, phraseId, originalExpectedText, expectedPinyinTone,
                    spokenExpectedPinyin, recognizedText, recognizedPinyin, audio, expected);
        }

        List<double[]> syllableBounds = resolveSyllableBounds(audio, expected.size(), recognized, recognition.tokens());
        int[] alignment = alignSyllables(expected, recognized);
        String normalizedText = String.join("", ToneSandhiNormalizer.extractHanziCharacters(candidate.text()));

        List<SyllableEvaluationDto> evals = new ArrayList<>(expected.size());
        double segSum = 0.0;
        double toneSum = 0.0;
        int matchedCount = 0;
        int omittedCount = 0;
        boolean usedPhraseCal = false;
        boolean usedProfileCal = false;

        for (int i = 0; i < expected.size(); i++) {
            SandhiSyllable exp = expected.get(i);
            int recIdx = alignment[i];
            RecognizedSyllable rec = recIdx >= 0 ? recognized.get(recIdx) : null;
            double[] bounds = syllableBounds.get(i);
            boolean isFinal = (i == expected.size() - 1);

            if (rec == null) {
                omittedCount++;
                evals.add(new SyllableEvaluationDto(
                        exp.character(),
                        exp.canonicalNumbered(),
                        exp.canonicalTone(),
                        exp.spokenTone(),
                        "",
                        null,
                        false,
                        false,
                        false,
                        0.0,
                        exp.sandhiNote(),
                        "Syllable was omitted or unclear.",
                        List.of(),
                        List.of(),
                        "none"));
                continue;
            }

            matchedCount++;
            SegmentalOutcome seg = scoreSegmentals(exp.baseSyllable(), rec.baseSyllable());

            double tStart = rec.startSec() >= 0.0 ? rec.startSec() : bounds[0];
            double tEnd = rec.endSec() > tStart ? rec.endSec() : bounds[1];
            ToneReferenceContext refCtx = referenceProfile.contextFor(
                    phraseId, normalizedText, expected.size(), i);
            SyllableToneResult toneRes = toneAnalyzer.evaluateSyllable(
                    pitch, tStart, tEnd, exp.spokenTone(), isFinal, refCtx);

            if ("phrase".equals(toneRes.referenceSource())) {
                usedPhraseCal = true;
            } else if ("profile".equals(toneRes.referenceSource())) {
                usedProfileCal = true;
            }

            // Gently blend if F0 was ambiguous on an extremely brief syllable whose dictionary tone matches
            double toneScore = toneRes.toneScore();
            boolean toneCorrect = toneRes.toneCorrect();
            if (toneRes.detectedTone() == null && rec.tone() == exp.spokenTone() && seg.score() >= 0.99) {
                toneScore = Math.max(toneScore, 0.72);
                toneCorrect = true;
            }

            double syllableScore = round3((0.60 * seg.score()) + (0.40 * toneScore));
            segSum += seg.score();
            toneSum += toneScore;

            String note = combineFeedback(seg.tip(), toneRes.toneFeedback());
            evals.add(new SyllableEvaluationDto(
                    exp.character(),
                    exp.canonicalNumbered(),
                    exp.canonicalTone(),
                    exp.spokenTone(),
                    rec.numbered(),
                    toneRes.detectedTone(),
                    seg.initialCorrect(),
                    seg.finalCorrect(),
                    toneCorrect,
                    syllableScore,
                    exp.sandhiNote(),
                    note,
                    toneRes.pitchContour(),
                    toneRes.referencePitchContour(),
                    toneRes.referenceSource()));
        }

        int n = expected.size();
        double segmentalScore = round3(segSum / n);
        double toneScore = round3(toneSum / n);
        double completenessScore = round3((double) matchedCount / n);
        double overallScore = round3((0.50 * segmentalScore) + (0.35 * toneScore) + (0.15 * completenessScore));
        boolean passed = overallScore >= properties.getPassThreshold() && omittedCount == 0;
        String calMode = formatCalibrationMode(usedPhraseCal, usedProfileCal);
        boolean calUsed = usedPhraseCal || usedProfileCal;

        String summary = buildSummary(passed, overallScore, segmentalScore, toneScore, omittedCount, evals);
        return new SpeechEvaluateResponse(
                0L,
                targetType,
                entryId,
                phraseId,
                originalExpectedText,
                expectedPinyinTone,
                spokenExpectedPinyin,
                recognizedText,
                recognizedPinyin,
                overallScore,
                segmentalScore,
                toneScore,
                completenessScore,
                passed,
                audio.warnings(),
                List.copyOf(evals),
                summary,
                calUsed,
                calMode);
    }

    /**
     * Formats the utterance-level reference calibration mode summary string.
     *
     * @param usedPhrase whether any syllable used an exact-phrase native reference
     * @param usedProfile whether any syllable used global native tone exemplars
     * @return calibration mode label
     */
    private static String formatCalibrationMode(boolean usedPhrase, boolean usedProfile) {
        if (usedPhrase && usedProfile) {
            return "phrase+profile";
        }
        if (usedPhrase) {
            return "phrase";
        }
        if (usedProfile) {
            return "profile";
        }
        return "none";
    }

    /**
     * Compares two evaluated pronunciation option candidates, preferring passing takes and higher
     * scores while preserving the earlier primary candidate on exact ties.
     *
     * @param challenger candidate response under consideration
     * @param best current best response
     * @return {@code true} if {@code challenger} strictly outperforms {@code best}
     */
    private static boolean isBetterCandidate(SpeechEvaluateResponse challenger, SpeechEvaluateResponse best) {
        if (challenger.passed() != best.passed()) {
            return challenger.passed();
        }
        if (Math.abs(challenger.overallScore() - best.overallScore()) > 1e-9) {
            return challenger.overallScore() > best.overallScore();
        }
        if (Math.abs(challenger.segmentalScore() - best.segmentalScore()) > 1e-9) {
            return challenger.segmentalScore() > best.segmentalScore();
        }
        return challenger.toneScore() > best.toneScore() + 1e-9;
    }

    /**
     * Expands slash-separated Chinese text and pinyin options into concrete aligned candidates,
     * bounded by {@link #MAX_OPTION_COMBINATIONS}.
     *
     * @param expectedText raw expected Chinese text
     * @param canonicalPinyin raw expected pinyin
     * @return non-empty list of candidate text/pinyin pairs
     */
    private List<ExpectedCandidate> buildCandidates(String expectedText, String canonicalPinyin) {
        List<String> textOptions = expandChineseOptions(expectedText);
        List<String> pinyinOptions = expandPinyinOptions(canonicalPinyin);
        List<ExpectedCandidate> candidates = new ArrayList<>();
        if (textOptions.size() == pinyinOptions.size()) {
            for (int i = 0; i < textOptions.size(); i++) {
                candidates.add(new ExpectedCandidate(textOptions.get(i), pinyinOptions.get(i)));
            }
            return candidates;
        }
        for (String textOpt : textOptions) {
            for (String pinyinOpt : pinyinOptions) {
                candidates.add(new ExpectedCandidate(textOpt, pinyinOpt));
                if (candidates.size() >= MAX_OPTION_COMBINATIONS) {
                    return candidates;
                }
            }
        }
        return candidates;
    }

    /**
     * Expands slash-separated pinyin alternatives (e.g., {@code "tā shì shéi/shuí？"}) into separate
     * single-option strings ({@code ["tā shì shéi", "tā shì shuí"]}).
     *
     * @param canonicalPinyin raw canonical pinyin input
     * @return non-empty list of expanded pinyin strings
     */
    private List<String> expandPinyinOptions(String canonicalPinyin) {
        String trimmed = canonicalPinyin == null ? "" : canonicalPinyin.trim();
        if (trimmed.isEmpty()) {
            return List.of("");
        }
        String normalized = normalizeSpacesAroundSlashes(trimmed);
        String[] rawTokens = normalized.split("\\s+");
        List<List<String>> tokenOptions = new ArrayList<>();
        for (String rawTok : rawTokens) {
            if (rawTok.isEmpty()) {
                continue;
            }
            Set<String> alts = new LinkedHashSet<>();
            for (String part : rawTok.split("/")) {
                String cleaned = stripEdgePunctuation(part);
                if (!cleaned.isEmpty() && cleaned.codePoints().anyMatch(Character::isLetter)) {
                    alts.add(cleaned);
                }
            }
            if (!alts.isEmpty()) {
                tokenOptions.add(List.copyOf(alts));
            }
        }
        if (tokenOptions.isEmpty()) {
            return List.of(trimmed);
        }

        List<String> combinations = new ArrayList<>();
        combinations.add("");
        for (List<String> alts : tokenOptions) {
            List<String> next = new ArrayList<>();
            for (String prefix : combinations) {
                for (String alt : alts) {
                    next.add(prefix.isEmpty() ? alt : prefix + " " + alt);
                    if (next.size() >= MAX_OPTION_COMBINATIONS) {
                        break;
                    }
                }
                if (next.size() >= MAX_OPTION_COMBINATIONS) {
                    break;
                }
            }
            combinations = next;
        }
        return combinations.isEmpty() ? List.of(trimmed) : combinations;
    }

    /**
     * Removes whitespace immediately preceding or following {@code '/'} delimiters in linear time,
     * avoiding polynomial regular expression backtracking on whitespace-heavy inputs.
     *
     * @param text input pinyin text
     * @return normalized text with spaces around slashes removed
     */
    private static String normalizeSpacesAroundSlashes(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        int len = text.length();
        while (i < len) {
            char ch = text.charAt(i);
            if (ch == '/') {
                while (!sb.isEmpty() && Character.isWhitespace(sb.charAt(sb.length() - 1))) {
                    sb.deleteCharAt(sb.length() - 1);
                }
                sb.append('/');
                i++;
                while (i < len && Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
            } else {
                sb.append(ch);
                i++;
            }
        }
        return sb.toString();
    }

    /**
     * Strips leading and trailing non-letter, non-ASCII-digit code points in linear time using
     * two-pointer Unicode code-point scanning.
     *
     * @param text raw token text
     * @return trimmed token without edge punctuation
     */
    private static String stripEdgePunctuation(String text) {
        int start = 0;
        int end = text.length();
        while (start < end) {
            int cp = text.codePointAt(start);
            if (isLetterOrAsciiDigit(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = text.codePointBefore(end);
            if (isLetterOrAsciiDigit(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        return (start == 0 && end == text.length()) ? text : text.substring(start, end);
    }

    /**
     * Checks whether a Unicode code point is a letter or an ASCII digit ({@code '0'..'9'}).
     *
     * @param codePoint Unicode code point to classify
     * @return {@code true} if the code point matches {@code \p{L}} or {@code [0-9]}
     */
    private static boolean isLetterOrAsciiDigit(int codePoint) {
        return Character.isLetter(codePoint) || (codePoint >= '0' && codePoint <= '9');
    }

    /**
     * Expands slash-separated Hanzi character alternatives (e.g., {@code "他/她是谁"}) into
     * single-option Chinese strings, bounded by {@link #MAX_OPTION_COMBINATIONS}.
     *
     * @param expectedText raw expected Chinese text
     * @return non-empty list of Chinese text alternatives
     */
    private List<String> expandChineseOptions(String expectedText) {
        String base = expectedText == null ? "" : expectedText;
        if (!base.contains("/")) {
            return List.of(base);
        }
        Matcher matcher = HANZI_OPTION_PATTERN.matcher(base);
        List<List<String>> segments = new ArrayList<>();
        int cursor = 0;
        boolean matchedAny = false;
        while (matcher.find()) {
            matchedAny = true;
            if (matcher.start() > cursor) {
                segments.add(List.of(base.substring(cursor, matcher.start())));
            }
            segments.add(List.of(matcher.group().split("/")));
            cursor = matcher.end();
        }
        if (!matchedAny) {
            return List.of(base);
        }
        if (cursor < base.length()) {
            segments.add(List.of(base.substring(cursor)));
        }

        List<String> combinations = new ArrayList<>();
        combinations.add("");
        for (List<String> segAlts : segments) {
            List<String> next = new ArrayList<>();
            for (String prefix : combinations) {
                for (String alt : segAlts) {
                    next.add(prefix + alt);
                    if (next.size() >= MAX_OPTION_COMBINATIONS) {
                        break;
                    }
                }
                if (next.size() >= MAX_OPTION_COMBINATIONS) {
                    break;
                }
            }
            combinations = next;
        }
        return combinations.isEmpty() ? List.of(base) : combinations;
    }

    /**
     * Resolves recognized Chinese text into syllable entries using longest-match dictionary lookup
     * and attaches token timestamps when available.
     *
     * @param recognizedText raw Chinese text from ASR
     * @param tokens ASR tokens with timestamps
     * @return ordered list of recognized syllables
     */
    private List<RecognizedSyllable> resolveRecognizedSyllables(
            String recognizedText,
            List<RecognitionToken> tokens) {
        List<String> chars = ToneSandhiNormalizer.extractHanziCharacters(recognizedText);
        if (chars.isEmpty()) {
            return List.of();
        }

        List<double[]> charTimes = mapTokensToCharacters(chars, tokens);
        List<RecognizedSyllable> result = new ArrayList<>(chars.size());
        int idx = 0;
        while (idx < chars.size()) {
            int maxSpan = Math.min(MAX_WORD_LOOKUP_LEN, chars.size() - idx);
            boolean matchedWord = false;
            for (int len = maxSpan; len >= 2; len--) {
                String candidate = String.join("", chars.subList(idx, idx + len));
                Optional<String> wordPinyin = repository.findWordPinyinNumbered(candidate);
                if (wordPinyin.isPresent()) {
                    String normalized = normalizeNumberedPinyin(wordPinyin.get());
                    String[] syls = normalized.isBlank() ? new String[0] : normalized.split("\\s+");
                    if (syls.length == len) {
                        for (int k = 0; k < len; k++) {
                            double[] t = charTimes.get(idx + k);
                            result.add(makeRecognizedSyllable(chars.get(idx + k), syls[k], t[0], t[1]));
                        }
                        idx += len;
                        matchedWord = true;
                        break;
                    }
                }
            }
            if (!matchedWord) {
                String ch = chars.get(idx);
                String numbered = repository.findWordPinyinNumbered(ch)
                        .map(PronunciationEvaluator::normalizeNumberedPinyin)
                        .or(() -> repository.findCharPinyin(ch).map(PinyinNormalizer::toNumberedPinyin))
                        .orElse("");
                String firstSyl = numbered.isBlank() ? "" : numbered.split("\\s+")[0];
                double[] t = charTimes.get(idx);
                result.add(makeRecognizedSyllable(ch, firstSyl, t[0], t[1]));
                idx++;
            }
        }
        return result;
    }

    /**
     * Maps ASR token timestamps sequentially onto extracted CJK characters.
     *
     * @param chars extracted CJK characters
     * @param tokens ASR tokens with timestamps
     * @return per-character {@code [startSec, endSec]} pairs (or {@code [-1, -1]} when unavailable)
     */
    private List<double[]> mapTokensToCharacters(List<String> chars, List<RecognitionToken> tokens) {
        List<double[]> perChar = new ArrayList<>(chars.size());
        List<double[]> tokenCharBounds = new ArrayList<>();
        for (RecognitionToken tok : tokens) {
            List<String> tokHanzi = ToneSandhiNormalizer.extractHanziCharacters(tok.text());
            if (tokHanzi.isEmpty()) {
                continue;
            }
            double step = Math.max(0.05, tok.durationSec()) / tokHanzi.size();
            for (int k = 0; k < tokHanzi.size(); k++) {
                tokenCharBounds.add(new double[]{
                        tok.startSec() + (k * step),
                        tok.startSec() + ((k + 1) * step)});
            }
        }
        for (int i = 0; i < chars.size(); i++) {
            if (i < tokenCharBounds.size()) {
                perChar.add(tokenCharBounds.get(i));
            } else {
                perChar.add(new double[]{-1.0, -1.0});
            }
        }
        return perChar;
    }

    /**
     * Computes fallback syllable time intervals when ASR timestamps are absent.
     *
     * @param audio validated PCM audio
     * @param expectedCount number of expected syllables
     * @param recognized recognized syllables
     * @param tokens raw ASR tokens
     * @return ordered list of {@code [startSec, endSec]} intervals
     */
    private List<double[]> resolveSyllableBounds(
            ValidatedAudio audio,
            int expectedCount,
            List<RecognizedSyllable> recognized,
            List<RecognitionToken> tokens) {
        if (recognized.size() == expectedCount
                && recognized.stream().allMatch(r -> r.startSec() >= 0.0 && r.endSec() > r.startSec())) {
            List<double[]> exact = new ArrayList<>(expectedCount);
            for (RecognizedSyllable r : recognized) {
                exact.add(new double[]{r.startSec(), r.endSec()});
            }
            return exact;
        }
        return toneAnalyzer.estimateEnergyBoundaries(audio.samples(), audio.sampleRateHz(), expectedCount);
    }

    /**
     * Aligns expected syllables against recognized syllables using Needleman-Wunsch dynamic programming.
     *
     * @param expected expected sandhi syllables
     * @param recognized recognized syllables
     * @return array of length {@code expected.size()} holding matched index in {@code recognized}, or {@code -1}
     */
    private int[] alignSyllables(List<SandhiSyllable> expected, List<RecognizedSyllable> recognized) {
        int m = expected.size();
        int n = recognized.size();
        int[] mapping = new int[m];
        for (int i = 0; i < m; i++) {
            mapping[i] = -1;
        }
        if (n == 0) {
            return mapping;
        }

        double[][] dp = new double[m + 1][n + 1];
        double gap = -0.60;
        for (int i = 1; i <= m; i++) {
            dp[i][0] = i * gap;
        }
        for (int j = 1; j <= n; j++) {
            dp[0][j] = j * gap;
        }

        for (int i = 1; i <= m; i++) {
            for (int j = 1; j <= n; j++) {
                double sim = alignmentSimilarity(expected.get(i - 1), recognized.get(j - 1));
                double diag = dp[i - 1][j - 1] + sim;
                double up = dp[i - 1][j] + gap;
                double left = dp[i][j - 1] + gap;
                dp[i][j] = Math.max(diag, Math.max(up, left));
            }
        }

        int i = m;
        int j = n;
        while (i > 0 && j > 0) {
            double sim = alignmentSimilarity(expected.get(i - 1), recognized.get(j - 1));
            if (Math.abs(dp[i][j] - (dp[i - 1][j - 1] + sim)) < 1e-6) {
                mapping[i - 1] = j - 1;
                i--;
                j--;
            } else if (Math.abs(dp[i][j] - (dp[i - 1][j] + gap)) < 1e-6) {
                i--;
            } else {
                j--;
            }
        }
        return mapping;
    }

    /**
     * Computes pairwise DP alignment score between an expected syllable and a recognized syllable.
     *
     * @param exp expected syllable
     * @param rec recognized syllable
     * @return similarity reward in {@code [-0.4, 2.0]}
     */
    private double alignmentSimilarity(SandhiSyllable exp, RecognizedSyllable rec) {
        if (!exp.character().isEmpty() && exp.character().equals(rec.character())) {
            return 2.0;
        }
        SegmentalOutcome seg = scoreSegmentals(exp.baseSyllable(), rec.baseSyllable());
        if (seg.score() >= 0.99) {
            return 1.7;
        }
        if (seg.score() >= 0.5) {
            return 1.0;
        }
        return -0.2;
    }

    /**
     * Evaluates segmental initial and final accuracy for two toneless pinyin syllables.
     *
     * @param expectedBase expected toneless syllable
     * @param recognizedBase recognized toneless syllable
     * @return initial/final match flags, score, and optional articulatory tip
     */
    private SegmentalOutcome scoreSegmentals(String expectedBase, String recognizedBase) {
        String exp = normalizeBase(expectedBase);
        String rec = normalizeBase(recognizedBase);
        if (exp.isEmpty() || rec.isEmpty()) {
            return new SegmentalOutcome(false, false, 0.0, "");
        }
        if (exp.equals(rec)) {
            return new SegmentalOutcome(true, true, 1.0, "");
        }

        String[] expParts = splitInitialFinal(exp);
        String[] recParts = splitInitialFinal(rec);
        String expInit = expParts[0];
        String expFin = expParts[1];
        String recInit = recParts[0];
        String recFin = recParts[1];

        boolean initExact = expInit.equals(recInit);
        boolean finExact = expFin.equals(recFin);

        String initPairKey = expInit + ":" + recInit;
        String finPairKey = expFin + ":" + recFin;
        String initTip = INITIAL_CONFUSION_TIPS.get(initPairKey);
        boolean finClose = CLOSE_FINAL_PAIRS.contains(finPairKey);

        double initScore = initExact ? 1.0 : (initTip != null ? 0.55 : 0.0);
        double finScore = finExact ? 1.0 : (finClose ? 0.55 : 0.0);
        double total = (0.45 * initScore) + (0.55 * finScore);

        String tip = "";
        if (!initExact && initTip != null) {
            tip = initTip;
        } else if (!initExact) {
            tip = "Expected initial '" + (expInit.isEmpty() ? "(none)" : expInit)
                    + "' (heard '" + (recInit.isEmpty() ? "(none)" : recInit) + "').";
        } else if (!finExact && finClose) {
            tip = "Watch the final '" + expFin + "' vs '" + recFin + "' ending.";
        } else if (!finExact) {
            tip = "Expected final '" + expFin + "' (heard '" + recFin + "').";
        }

        return new SegmentalOutcome(initExact, finExact, round3(total), tip);
    }

    /**
     * Splits a normalized toneless pinyin syllable into {@code [initial, final]}.
     *
     * @param base toneless lowercase syllable
     * @return two-element array {@code [initial, final]}
     */
    private String[] splitInitialFinal(String base) {
        for (String multi : List.of("zh", "ch", "sh")) {
            if (base.startsWith(multi)) {
                return new String[]{multi, base.substring(2)};
            }
        }
        if (!base.isEmpty() && "bpmfdtnlgkhjqxzcsryw".indexOf(base.charAt(0)) >= 0) {
            return new String[]{base.substring(0, 1), base.substring(1)};
        }
        return new String[]{"", base};
    }

    /**
     * Normalizes already tone-numbered pinyin strings (preserving digits {@code 1..5}).
     *
     * @param numberedPinyin raw tone-numbered pinyin string
     * @return lowercase normalized tone-numbered pinyin
     */
    private static String normalizeNumberedPinyin(String numberedPinyin) {
        if (numberedPinyin == null || numberedPinyin.isBlank()) {
            return "";
        }
        return numberedPinyin.trim()
                .toLowerCase(Locale.ROOT)
                .replace("u:", "v")
                .replace("ü", "v")
                .replaceAll("\\s+", " ");
    }

    /**
     * Normalizes equivalent toneless pinyin spellings (such as {@code er}/{@code r} and {@code ü}/{@code v}).
     *
     * @param base raw toneless syllable
     * @return normalized syllable
     */
    private String normalizeBase(String base) {
        if (base == null) {
            return "";
        }
        return base.trim().toLowerCase(Locale.ROOT).replace('ü', 'v');
    }

    /**
     * Builds a {@link RecognizedSyllable} from a character, numbered pinyin, and timing bounds.
     *
     * @param ch CJK character
     * @param numbered tone-numbered syllable
     * @param startSec start timestamp in seconds
     * @param endSec end timestamp in seconds
     * @return constructed {@link RecognizedSyllable}
     */
    private RecognizedSyllable makeRecognizedSyllable(String ch, String numbered, double startSec, double endSec) {
        int tone = ToneSandhiNormalizer.extractTone(numbered);
        String base = numbered.replaceAll("[1-5]$", "");
        return new RecognizedSyllable(ch, base, numbered, tone, startSec, endSec);
    }

    /**
     * Formats recognized syllables as a space-separated tone-marked pinyin string.
     *
     * @param recognized recognized syllables
     * @return tone-marked pinyin string
     */
    private String formatRecognizedPinyin(List<RecognizedSyllable> recognized) {
        if (recognized.isEmpty()) {
            return "";
        }
        List<String> nums = new ArrayList<>(recognized.size());
        for (RecognizedSyllable r : recognized) {
            if (!r.numbered().isBlank()) {
                nums.add(r.numbered());
            }
        }
        return PinyinNormalizer.toToneMarkedPinyin(String.join(" ", nums));
    }

    /**
     * Combines segmental and tone tips into a concise single feedback note.
     *
     * @param segTip segmental tip
     * @param toneTip tone tip
     * @return combined note
     */
    private String combineFeedback(String segTip, String toneTip) {
        if (segTip.isEmpty()) {
            return toneTip;
        }
        if (toneTip.isEmpty()) {
            return segTip;
        }
        return segTip + " " + toneTip;
    }

    /**
     * Builds the top-level summary feedback banner for the learner.
     *
     * @param passed whether attempt passed
     * @param overall composite score
     * @param segmental segmental score
     * @param tone tone score
     * @param omittedCount omitted syllable count
     * @param evals per-syllable results
     * @return concise summary sentence
     */
    private String buildSummary(
            boolean passed,
            double overall,
            double segmental,
            double tone,
            int omittedCount,
            List<SyllableEvaluationDto> evals) {
        int pct = (int) Math.round(overall * 100.0);
        if (passed) {
            return "Great pronunciation! Score: " + pct + "% (Sounds: "
                    + Math.round(segmental * 100.0) + "%, Tones: " + Math.round(tone * 100.0) + "%).";
        }
        if (omittedCount > 0) {
            return "Score: " + pct + "%. Some syllables were missed or unclear — try speaking steadily through the whole item.";
        }
        for (SyllableEvaluationDto s : evals) {
            if (!s.feedbackNote().isBlank()) {
                return "Score: " + pct + "%. Focus on '" + s.character() + "': " + s.feedbackNote();
            }
        }
        return "Score: " + pct + "%. Listen to the reference clip and try once more.";
    }

    /**
     * Rounds a score to three decimal places.
     *
     * @param value input score
     * @return rounded value
     */
    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /**
     * Resolved syllable for a recognized Chinese character.
     *
     * @param character CJK character
     * @param baseSyllable toneless pinyin letters
     * @param numbered tone-numbered pinyin
     * @param tone lexical tone {@code 1..5}
     * @param startSec start timestamp in seconds, or {@code -1} if unavailable
     * @param endSec end timestamp in seconds, or {@code -1} if unavailable
     */
    private record RecognizedSyllable(
            String character,
            String baseSyllable,
            String numbered,
            int tone,
            double startSec,
            double endSec) {
    }

    /**
     * Expanded Chinese text and canonical pinyin candidate option.
     *
     * @param text Chinese text option
     * @param pinyin single-option canonical pinyin
     */
    private record ExpectedCandidate(String text, String pinyin) {
    }

    /**
     * Segmental comparison outcome between expected and recognized syllables.
     *
     * @param initialCorrect whether initial matched
     * @param finalCorrect whether final matched
     * @param score segmental score in {@code [0.0, 1.0]}
     * @param tip optional learner tip
     */
    private record SegmentalOutcome(boolean initialCorrect, boolean finalCorrect, double score, String tip) {
    }

    /**
     * Extracted acoustic contour and baseline diagnostic metadata for one syllable in a native
     * reference recording.
     *
     * @param syllableIndex zero-based syllable index
     * @param character Chinese character
     * @param baseSyllable toneless pinyin letters
     * @param canonicalTone citation tone ({@code 1..5})
     * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
     * @param finalSyllable whether syllable is utterance-final
     * @param prevTone preceding spoken tone ({@code 0} if first)
     * @param nextTone following spoken tone ({@code 0} if final)
     * @param voiced whether a voiced F0 contour was captured
     * @param chaoPoints resampled 7-point Chao contour (empty if unvoiced)
     * @param metrics summary contour metrics
     * @param baselineDetectedTone uncalibrated baseline detected tone
     * @param baselineToneScore uncalibrated baseline tone score
     */
    public record ExtractedReferenceSyllable(
            int syllableIndex,
            String character,
            String baseSyllable,
            int canonicalTone,
            int spokenTone,
            boolean finalSyllable,
            int prevTone,
            int nextTone,
            boolean voiced,
            double[] chaoPoints,
            ContourMetrics metrics,
            Integer baselineDetectedTone,
            double baselineToneScore) {

        /**
         * Defensively copies the Chao point array upon construction.
         *
         * @param syllableIndex syllable index
         * @param character Chinese character
         * @param baseSyllable toneless syllable
         * @param canonicalTone canonical tone
         * @param spokenTone spoken tone
         * @param finalSyllable finality flag
         * @param prevTone previous tone
         * @param nextTone next tone
         * @param voiced voiced flag
         * @param chaoPoints Chao points array
         * @param metrics contour metrics
         * @param baselineDetectedTone baseline detected tone
         * @param baselineToneScore baseline tone score
         */
        public ExtractedReferenceSyllable {
            chaoPoints = chaoPoints == null ? new double[0] : java.util.Arrays.copyOf(chaoPoints, chaoPoints.length);
        }

        /**
         * Returns a defensive copy of the resampled Chao points.
         *
         * @return copy of {@code chaoPoints}
         */
        @Override
        public double[] chaoPoints() {
            return java.util.Arrays.copyOf(chaoPoints, chaoPoints.length);
        }
    }

    /**
     * Full acoustic extraction result returned by {@link #analyzeReference}.
     *
     * @param expectedText expected Chinese text
     * @param normalizedText Hanzi-only concatenated Chinese text
     * @param expectedPinyinTone canonical tone-marked pinyin
     * @param spokenExpectedPinyin sandhi-adjusted spoken tone-marked pinyin
     * @param recognizedText recognized ASR transcript
     * @param utteranceSpanSemitones speaker utterance pitch range in semitones
     * @param baselineToneScore average uncalibrated baseline tone score
     * @param syllables extracted per-syllable contours and baseline diagnostics
     */
    public record AnalyzedReference(
            String expectedText,
            String normalizedText,
            String expectedPinyinTone,
            String spokenExpectedPinyin,
            String recognizedText,
            double utteranceSpanSemitones,
            double baselineToneScore,
            List<ExtractedReferenceSyllable> syllables) {
    }
}
