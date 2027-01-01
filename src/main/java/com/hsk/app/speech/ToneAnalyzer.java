package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.PitchPointDto;
import com.hsk.app.speech.ToneReferenceProfile.ReferenceContour;
import com.hsk.app.speech.ToneReferenceProfile.ToneCategory;
import com.hsk.app.speech.ToneReferenceProfile.ToneReferenceContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Pure-Java acoustic pitch contour analyzer using the YIN fundamental frequency (F0) estimator
 * normalized onto the Mandarin Chao 1–5 tone scale.
 */
@Component
public class ToneAnalyzer {

    /**
     * Analysis window size in samples (40 ms at 16 kHz).
     */
    private static final int FRAME_SIZE = 640;

    /**
     * Analysis hop stride in samples (10 ms at 16 kHz).
     */
    private static final int HOP_SIZE = 160;

    /**
     * Minimum pitch period lag in samples corresponding to 500 Hz at 16 kHz.
     */
    private static final int MIN_LAG = 32;

    /**
     * Maximum pitch period lag in samples corresponding to 75 Hz at 16 kHz.
     */
    private static final int MAX_LAG = 213;

    /**
     * YIN cumulative mean normalized difference threshold for confident periodicity.
     */
    private static final double YIN_STRICT_THRESHOLD = 0.15;

    /**
     * Fallback YIN threshold when no strict crossing occurs.
     */
    private static final double YIN_FALLBACK_THRESHOLD = 0.30;

    /**
     * Number of resampled Chao contour points emitted per syllable for UI visualization.
     */
    private static final int CONTOUR_POINTS = 7;

    /**
     * Sakoe-Chiba warping window radius applied to 7-point Chao contour DTW distance.
     */
    private static final int DTW_BAND_RADIUS = 1;

    /**
     * Gaussian kernel bandwidth for exact-phrase Chao contour similarity.
     */
    private static final double PHRASE_SIM_SIGMA = 0.55;

    /**
     * Gaussian kernel bandwidth for global tone-category exemplar similarity.
     */
    private static final double GLOBAL_SIM_SIGMA = 0.52;

    /**
     * Theoretical 7-point Chao 1–5 templates used as competing-tone anchors when a competing tone
     * category has no native speaker exemplars yet.
     */
    private static final Map<ToneCategory, List<double[]>> CANONICAL_TEMPLATES = createCanonicalTemplates();

    /**
     * Constructs the tone analyzer component.
     */
    public ToneAnalyzer() {
        // Stateless DSP component.
    }

    /**
     * Builds the static map of canonical Chao 1–5 templates per tone category.
     *
     * @return immutable map of theoretical 7-point Chao templates
     */
    private static Map<ToneCategory, List<double[]>> createCanonicalTemplates() {
        Map<ToneCategory, List<double[]>> map = new EnumMap<>(ToneCategory.class);
        map.put(ToneCategory.TONE_1, List.of(
                new double[]{4.3, 4.3, 4.3, 4.3, 4.3, 4.3, 4.3},
                new double[]{4.4, 4.3, 4.2, 4.1, 4.0, 3.9, 3.8}));
        map.put(ToneCategory.TONE_2, List.of(
                new double[]{2.5, 2.6, 2.9, 3.3, 3.7, 4.1, 4.4}));
        map.put(ToneCategory.TONE_3_NONFINAL, List.of(
                new double[]{2.3, 2.0, 1.8, 1.6, 1.5, 1.4, 1.4}));
        map.put(ToneCategory.TONE_3_FINAL, List.of(
                new double[]{2.2, 1.7, 1.3, 1.2, 1.5, 2.2, 3.1},
                new double[]{2.2, 1.8, 1.5, 1.3, 1.2, 1.2, 1.2}));
        map.put(ToneCategory.TONE_4, List.of(
                new double[]{4.6, 4.1, 3.5, 2.9, 2.3, 1.9, 1.6}));
        map.put(ToneCategory.TONE_5, List.of(
                new double[]{3.0, 2.9, 2.8, 2.7, 2.6, 2.6, 2.5}));
        return Map.copyOf(map);
    }

    /**
     * Extracts a smoothed utterance-wide F0 contour (in Hertz, {@code 0.0} for unvoiced frames)
     * and computes speaker-normalized Chao 1–5 pitch scaling parameters.
     *
     * @param samples normalized 16 kHz mono PCM samples
     * @param sampleRateHz sample rate in Hertz
     * @return analyzed utterance pitch profile
     */
    public UtterancePitch analyzeUtterance(float[] samples, int sampleRateHz) {
        if (samples == null || samples.length < FRAME_SIZE) {
            return new UtterancePitch(new double[0], HOP_SIZE / (double) sampleRateHz, 0.0, 4.0, 0.0);
        }

        double frameDurationSec = (double) HOP_SIZE / sampleRateHz;
        int frameCount = 1 + ((samples.length - FRAME_SIZE) / HOP_SIZE);
        double[] rawF0 = new double[frameCount];
        double[] frameRms = new double[frameCount];

        double maxRms = 0.0;
        for (int f = 0; f < frameCount; f++) {
            int start = f * HOP_SIZE;
            double sumSq = 0.0;
            for (int i = 0; i < FRAME_SIZE; i++) {
                double s = samples[start + i];
                sumSq += s * s;
            }
            double rms = Math.sqrt(sumSq / FRAME_SIZE);
            frameRms[f] = rms;
            if (rms > maxRms) {
                maxRms = rms;
            }
        }

        double energyGate = Math.max(0.008, maxRms * 0.08);
        for (int f = 0; f < frameCount; f++) {
            if (frameRms[f] >= energyGate) {
                rawF0[f] = estimateYinF0(samples, f * HOP_SIZE, sampleRateHz);
            }
        }

        double[] smoothedF0 = medianFilter3(rawF0);
        List<Double> voicedSemitones = new ArrayList<>();
        for (double f0 : smoothedF0) {
            if (f0 > 0.0) {
                voicedSemitones.add(hzToSemitones(f0));
            }
        }

        if (voicedSemitones.isEmpty()) {
            return new UtterancePitch(smoothedF0, frameDurationSec, 0.0, 4.0, 0.0);
        }

        double[] sorted = voicedSemitones.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        double p10 = percentile(sorted, 0.10);
        double p90 = percentile(sorted, 0.90);
        double rawSpan = p90 - p10;
        double span = Math.clamp(rawSpan, 3.5, 14.0);
        double mid = (p10 + p90) / 2.0;
        double lowSemitone = mid - (span / 2.0);
        return new UtterancePitch(smoothedF0, frameDurationSec, lowSemitone, span, rawSpan);
    }

    /**
     * Evaluates a single syllable's pitch contour inside {@code [startSec, endSec]} against the
     * expected spoken Mandarin tone ({@code 1..5}) without native speaker reference calibration.
     *
     * @param pitch utterance pitch profile
     * @param startSec syllable start time in seconds
     * @param endSec syllable end time in seconds
     * @param expectedSpokenTone sandhi-adjusted expected tone ({@code 1..5})
     * @param isFinalSyllable whether this syllable is utterance-final (affects Tone 3 half-third rules)
     * @return tone score, detected tone, and normalized Chao pitch contour
     */
    public SyllableToneResult evaluateSyllable(
            UtterancePitch pitch,
            double startSec,
            double endSec,
            int expectedSpokenTone,
            boolean isFinalSyllable) {
        return evaluateSyllable(pitch, startSec, endSec, expectedSpokenTone, isFinalSyllable,
                ToneReferenceContext.NONE);
    }

    /**
     * Evaluates a single syllable's pitch contour inside {@code [startSec, endSec]} against the
     * expected spoken Mandarin tone ({@code 1..5}), optionally calibrating against native speaker
     * phrase-specific and global tone reference contours.
     *
     * @param pitch utterance pitch profile
     * @param startSec syllable start time in seconds
     * @param endSec syllable end time in seconds
     * @param expectedSpokenTone sandhi-adjusted expected tone ({@code 1..5})
     * @param isFinalSyllable whether this syllable is utterance-final (affects Tone 3 half-third rules)
     * @param refCtx optional native speaker reference context for phrase/global calibration
     * @return tone score, detected tone, normalized Chao pitch contour, and optional reference contour
     */
    public SyllableToneResult evaluateSyllable(
            UtterancePitch pitch,
            double startSec,
            double endSec,
            int expectedSpokenTone,
            boolean isFinalSyllable,
            ToneReferenceContext refCtx) {
        if (pitch.f0Hz().length == 0 || endSec <= startSec) {
            return new SyllableToneResult(null, expectedSpokenTone == 5 ? 0.80 : 0.45, false, List.of(),
                    "No voiced pitch contour captured.", List.of(), "none");
        }

        List<Double> chaoSamples = extractChaoSamples(pitch, startSec, endSec);
        if (chaoSamples.size() < 2) {
            if (expectedSpokenTone == 5) {
                return new SyllableToneResult(5, 0.85, true, List.of(), "Neutral tone.", List.of(), "none");
            }
            return new SyllableToneResult(null, 0.40, false, List.of(),
                    "Pitch was too brief or unvoiced to score tone clearly.", List.of(), "none");
        }

        double[] resampledArray = resampleContourArray(chaoSamples);
        List<PitchPointDto> contour = ReferenceContour.toPitchPoints(resampledArray);
        ContourMetrics metrics = computeMetrics(chaoSamples);
        Integer baselineDetectedTone = classifyTone(metrics, pitch.rawSpanSemitones());
        double baselineScore = scoreAgainstExpectedTone(
                metrics, expectedSpokenTone, isFinalSyllable, pitch.rawSpanSemitones());

        if (refCtx == null || !refCtx.hasAnyReferenceFor(expectedSpokenTone, isFinalSyllable)) {
            boolean baselineCorrect = baselineScore >= 0.65;
            String feedback = buildToneFeedback(expectedSpokenTone, baselineDetectedTone, baselineCorrect,
                    isFinalSyllable);
            ToneCategory category = ToneCategory.from(expectedSpokenTone, isFinalSyllable);
            List<double[]> templates = category != null ? CANONICAL_TEMPLATES.getOrDefault(category, List.of()) : List.of();
            if (!templates.isEmpty()) {
                List<PitchPointDto> canonicalContour = ReferenceContour.toPitchPoints(templates.get(0));
                return new SyllableToneResult(baselineDetectedTone, round3(baselineScore), baselineCorrect, contour,
                        feedback, canonicalContour, "canonical");
            }
            return new SyllableToneResult(baselineDetectedTone, round3(baselineScore), baselineCorrect, contour,
                    feedback, List.of(), "none");
        }

        return evaluateWithReferences(
                resampledArray, contour, metrics, expectedSpokenTone, isFinalSyllable,
                baselineDetectedTone, baselineScore, refCtx);
    }

    /**
     * Extracts the resampled 7-point Chao 1–5 contour and summary metrics for a syllable interval,
     * used when persisting native speaker reference recordings.
     *
     * @param pitch utterance pitch profile
     * @param startSec syllable start time in seconds
     * @param endSec syllable end time in seconds
     * @return extracted observation indicating whether a voiced contour was captured
     */
    public SyllableObservation extractSyllableObservation(
            UtterancePitch pitch,
            double startSec,
            double endSec) {
        if (pitch.f0Hz().length == 0 || endSec <= startSec) {
            return SyllableObservation.UNVOICED;
        }
        List<Double> chaoSamples = extractChaoSamples(pitch, startSec, endSec);
        if (chaoSamples.size() < 2) {
            return SyllableObservation.UNVOICED;
        }
        double[] resampled = resampleContourArray(chaoSamples);
        List<PitchPointDto> contour = ReferenceContour.toPitchPoints(resampled);
        ContourMetrics metrics = computeMetrics(chaoSamples);
        return new SyllableObservation(true, resampled, contour, metrics);
    }

    /**
     * Extracts voiced Chao 1–5 pitch samples inside a trimmed syllable interval.
     *
     * @param pitch utterance pitch profile
     * @param startSec syllable start time in seconds
     * @param endSec syllable end time in seconds
     * @return ordered Chao values for voiced frames inside the syllable
     */
    private List<Double> extractChaoSamples(UtterancePitch pitch, double startSec, double endSec) {
        double duration = endSec - startSec;
        double trim = Math.min(0.04, duration * 0.10);
        int startFrame = Math.max(0, (int) Math.floor((startSec + trim) / pitch.frameDurationSec()));
        int endFrame = Math.min(pitch.f0Hz().length - 1,
                (int) Math.ceil((endSec - trim) / pitch.frameDurationSec()));
        if (endFrame < startFrame) {
            startFrame = Math.max(0, (int) Math.floor(startSec / pitch.frameDurationSec()));
            endFrame = Math.min(pitch.f0Hz().length - 1, (int) Math.ceil(endSec / pitch.frameDurationSec()));
        }

        List<Double> chaoSamples = new ArrayList<>();
        for (int f = startFrame; f <= endFrame; f++) {
            double f0 = pitch.f0Hz()[f];
            if (f0 > 0.0) {
                chaoSamples.add(toChao(f0, pitch.lowSemitone(), pitch.spanSemitones()));
            }
        }
        return chaoSamples;
    }

    /**
     * Scores an observed syllable contour using phrase-specific and/or global native speaker
     * reference contours combined with discriminative competing-tone guards and baseline scoring.
     *
     * @param obsPoints observed 7-point Chao contour
     * @param contour observed contour DTO list
     * @param metrics observed contour summary metrics
     * @param expectedSpokenTone expected spoken tone ({@code 1..5})
     * @param isFinalSyllable whether syllable is utterance-final
     * @param baselineDetectedTone uncalibrated baseline detected tone
     * @param baselineScore uncalibrated baseline tone score
     * @param refCtx native reference context
     * @return calibrated syllable tone result
     */
    private SyllableToneResult evaluateWithReferences(
            double[] obsPoints,
            List<PitchPointDto> contour,
            ContourMetrics metrics,
            int expectedSpokenTone,
            boolean isFinalSyllable,
            Integer baselineDetectedTone,
            double baselineScore,
            ToneReferenceContext refCtx) {
        Map<ToneCategory, List<ReferenceContour>> globalByCategory = refCtx.globalByCategory();
        CompetingMatch competing = expectedSpokenTone >= 1 && expectedSpokenTone <= 4
                ? bestCompetingTone(obsPoints, metrics.slope(), expectedSpokenTone, isFinalSyllable, globalByCategory)
                : new CompetingMatch(5, Double.POSITIVE_INFINITY);

        double phraseScore = -1.0;
        double phraseSim = 0.0;
        double dPhrase = Double.POSITIVE_INFINITY;
        List<PitchPointDto> phraseRefContour = List.of();
        if (refCtx.hasPhraseRefs()) {
            List<ReferenceContour> phraseRefs = refCtx.phraseSyllableRefs();
            for (ReferenceContour ref : phraseRefs) {
                double d = contourDistance(obsPoints, metrics.slope(), ref.chaoPoints(), ref.slope());
                if (d < dPhrase) {
                    dPhrase = d;
                }
            }
            phraseRefContour = averageReferenceContour(phraseRefs);
            phraseSim = Math.exp(-(dPhrase * dPhrase) / (2.0 * PHRASE_SIM_SIGMA * PHRASE_SIM_SIGMA));
            if (expectedSpokenTone >= 1 && expectedSpokenTone <= 4 && competing.distance() + 0.12 < dPhrase) {
                phraseSim *= Math.clamp(competing.distance() / Math.max(0.05, dPhrase), 0.35, 1.0);
            }
            phraseScore = (0.70 * phraseSim) + (0.30 * baselineScore);
        }

        double globalScore = -1.0;
        double globalSim = 0.0;
        double dExpected = Double.POSITIVE_INFINITY;
        List<PitchPointDto> profileRefContour = List.of();
        if (refCtx.hasGlobalRefsFor(expectedSpokenTone, isFinalSyllable)) {
            ToneCategory expectedCat = ToneCategory.from(expectedSpokenTone, isFinalSyllable);
            List<ReferenceContour> exemplars = globalByCategory.get(expectedCat);
            CategoryMatch match = categoryMatch(obsPoints, metrics.slope(), exemplars);
            dExpected = match.distance();
            profileRefContour = match.closestContour().toPitchPoints();
            globalSim = Math.exp(-(dExpected * dExpected) / (2.0 * GLOBAL_SIM_SIGMA * GLOBAL_SIM_SIGMA));
            if (expectedSpokenTone >= 1 && expectedSpokenTone <= 4 && competing.distance() < dExpected) {
                globalSim *= Math.clamp(competing.distance() / Math.max(0.05, dExpected), 0.30, 1.0);
            }
            globalScore = (0.60 * globalSim) + (0.40 * baselineScore);
        }

        String referenceSource;
        List<PitchPointDto> referenceContour;
        double finalScore;

        if (expectedSpokenTone == 5) {
            double bestRefScore = Math.max(phraseScore, globalScore);
            finalScore = Math.clamp(Math.max(baselineScore, bestRefScore), 0.0, 1.0);
            if (refCtx.hasPhraseRefs()) {
                referenceSource = "phrase";
                referenceContour = phraseRefContour;
            } else {
                referenceSource = "profile";
                referenceContour = profileRefContour;
            }
        } else if (refCtx.hasPhraseRefs()) {
            referenceSource = "phrase";
            referenceContour = phraseRefContour;
            finalScore = Math.clamp(Math.max(phraseScore, globalScore), 0.0, 1.0);
        } else {
            referenceSource = "profile";
            referenceContour = profileRefContour;
            finalScore = Math.clamp(globalScore, 0.0, 1.0);
        }

        Integer finalDetectedTone = baselineDetectedTone;
        if (expectedSpokenTone >= 1 && expectedSpokenTone <= 4) {
            boolean matchesExpected = finalScore >= 0.65
                    && (phraseSim >= 0.70 || (globalSim >= 0.70 && competing.distance() >= dExpected + 0.05));
            double bestExpectedDist = Math.min(dPhrase, dExpected);
            if (matchesExpected) {
                finalDetectedTone = expectedSpokenTone;
            } else if (finalScore < 0.65 && competing.distance() < bestExpectedDist) {
                finalDetectedTone = competing.tone();
            }
        }

        boolean correct = finalScore >= 0.65;
        String feedback = buildToneFeedback(expectedSpokenTone, finalDetectedTone, correct, isFinalSyllable);
        return new SyllableToneResult(
                finalDetectedTone,
                round3(finalScore),
                correct,
                contour,
                feedback,
                referenceContour,
                referenceSource);
    }

    /**
     * Computes the best-matching competing Mandarin tone ({@code 1..4}) other than
     * {@code expectedSpokenTone} using native exemplars when available and canonical templates
     * otherwise.
     *
     * @param obs observed 7-point Chao contour
     * @param obsSlope observed Chao slope
     * @param expectedSpokenTone expected tone {@code 1..4}
     * @param isFinalSyllable whether the syllable is utterance-final
     * @param globalByCategory native global exemplars map
     * @return closest competing tone and its contour distance
     */
    private CompetingMatch bestCompetingTone(
            double[] obs,
            double obsSlope,
            int expectedSpokenTone,
            boolean isFinalSyllable,
            Map<ToneCategory, List<ReferenceContour>> globalByCategory) {
        int bestTone = expectedSpokenTone == 1 ? 4 : 1;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int candidateTone = 1; candidateTone <= 4; candidateTone++) {
            if (candidateTone == expectedSpokenTone) {
                continue;
            }
            double d;
            if (candidateTone == 3) {
                double dNonFinal = categoryDistance(obs, obsSlope, ToneCategory.TONE_3_NONFINAL, globalByCategory);
                if (isFinalSyllable) {
                    double dFinal = categoryDistance(obs, obsSlope, ToneCategory.TONE_3_FINAL, globalByCategory);
                    d = Math.min(dNonFinal, dFinal);
                } else {
                    d = dNonFinal;
                }
            } else {
                d = categoryDistance(obs, obsSlope, ToneCategory.from(candidateTone, isFinalSyllable), globalByCategory);
            }
            if (d < bestDist) {
                bestDist = d;
                bestTone = candidateTone;
            }
        }
        return new CompetingMatch(bestTone, bestDist);
    }

    /**
     * Computes the distance from an observed contour to a tone category using native exemplars if
     * available (average of the closest 2), or canonical templates otherwise.
     *
     * @param obs observed 7-point Chao contour
     * @param obsSlope observed Chao slope
     * @param category target tone category
     * @param globalByCategory native global exemplars
     * @return representative distance in Chao scale units
     */
    private double categoryDistance(
            double[] obs,
            double obsSlope,
            ToneCategory category,
            Map<ToneCategory, List<ReferenceContour>> globalByCategory) {
        List<ReferenceContour> exemplars = globalByCategory == null ? null : globalByCategory.get(category);
        if (exemplars != null && !exemplars.isEmpty()) {
            return categoryMatch(obs, obsSlope, exemplars).distance();
        }
        List<double[]> templates = CANONICAL_TEMPLATES.getOrDefault(category, List.of());
        double minDist = Double.POSITIVE_INFINITY;
        for (double[] tpl : templates) {
            double tplSlope = templateSlope(tpl);
            double d = contourDistance(obs, obsSlope, tpl, tplSlope);
            if (d < minDist) {
                minDist = d;
            }
        }
        return minDist;
    }

    /**
     * Finds the closest native exemplar in a category and computes the top-2 average distance.
     *
     * @param obs observed 7-point Chao contour
     * @param obsSlope observed Chao slope
     * @param exemplars non-empty list of native reference contours
     * @return top-2 average distance and closest exemplar
     */
    private CategoryMatch categoryMatch(double[] obs, double obsSlope, List<ReferenceContour> exemplars) {
        double best1 = Double.POSITIVE_INFINITY;
        double best2 = Double.POSITIVE_INFINITY;
        ReferenceContour closest = exemplars.get(0);
        for (ReferenceContour ref : exemplars) {
            double d = contourDistance(obs, obsSlope, ref.chaoPoints(), ref.slope());
            if (d < best1) {
                best2 = best1;
                best1 = d;
                closest = ref;
            } else if (d < best2) {
                best2 = d;
            }
        }
        double agg = Double.isFinite(best2) ? (best1 + best2) / 2.0 : best1;
        return new CategoryMatch(agg, closest);
    }

    /**
     * Averages multiple aligned 7-point Chao contours from phrase-specific references for display.
     *
     * @param refs non-empty list of phrase syllable reference contours
     * @return averaged 7-point {@link PitchPointDto} list
     */
    private static List<PitchPointDto> averageReferenceContour(List<ReferenceContour> refs) {
        if (refs.size() == 1) {
            return refs.get(0).toPitchPoints();
        }
        double[] avg = new double[CONTOUR_POINTS];
        int[] counts = new int[CONTOUR_POINTS];
        for (ReferenceContour ref : refs) {
            double[] pts = ref.chaoPoints();
            for (int i = 0; i < Math.min(CONTOUR_POINTS, pts.length); i++) {
                avg[i] += pts[i];
                counts[i]++;
            }
        }
        for (int i = 0; i < CONTOUR_POINTS; i++) {
            if (counts[i] > 0) {
                avg[i] = avg[i] / counts[i];
            }
        }
        return ReferenceContour.toPitchPoints(avg);
    }

    /**
     * Computes composite distance between two 7-point Chao pitch contours combining absolute
     * register DTW, shape-only (mean-centered) DTW, and overall pitch slope difference.
     *
     * @param obs observed 7-point Chao contour
     * @param obsSlope observed slope
     * @param ref reference 7-point Chao contour
     * @param refSlope reference slope
     * @return non-negative contour distance
     */
    private static double contourDistance(double[] obs, double obsSlope, double[] ref, double refSlope) {
        double absDtw = dtwDistance(obs, ref);
        double shapeDtw = dtwDistance(meanCentered(obs), meanCentered(ref));
        double slopeDiff = Math.abs(obsSlope - refSlope);
        return (0.45 * absDtw) + (0.40 * shapeDtw) + (0.15 * slopeDiff);
    }

    /**
     * Computes normalized L1 Dynamic Time Warping distance constrained to a Sakoe-Chiba band of
     * {@link #DTW_BAND_RADIUS}.
     *
     * @param a first sequence
     * @param b second sequence
     * @return normalized path distance
     */
    private static double dtwDistance(double[] a, double[] b) {
        if (a.length == 0 || b.length == 0) {
            return 2.0;
        }
        int n = a.length;
        int m = b.length;
        double[][] dp = new double[n + 1][m + 1];
        int[][] steps = new int[n + 1][m + 1];
        for (double[] row : dp) {
            Arrays.fill(row, Double.POSITIVE_INFINITY);
        }
        dp[0][0] = 0.0;
        steps[0][0] = 0;

        for (int i = 1; i <= n; i++) {
            int jStart = Math.max(1, i - DTW_BAND_RADIUS);
            int jEnd = Math.min(m, i + DTW_BAND_RADIUS);
            for (int j = jStart; j <= jEnd; j++) {
                double cost = Math.abs(a[i - 1] - b[j - 1]);
                double bestPrev = dp[i - 1][j - 1];
                int prevSteps = steps[i - 1][j - 1];
                if (dp[i - 1][j] < bestPrev) {
                    bestPrev = dp[i - 1][j];
                    prevSteps = steps[i - 1][j];
                }
                if (dp[i][j - 1] < bestPrev) {
                    bestPrev = dp[i][j - 1];
                    prevSteps = steps[i][j - 1];
                }
                if (Double.isFinite(bestPrev)) {
                    dp[i][j] = cost + bestPrev;
                    steps[i][j] = prevSteps + 1;
                }
            }
        }
        if (!Double.isFinite(dp[n][m]) || steps[n][m] == 0) {
            return 2.0;
        }
        return dp[n][m] / steps[n][m];
    }

    /**
     * Subtracts the arithmetic mean from a contour array so shape comparisons are register-invariant.
     *
     * @param values input contour
     * @return mean-centered contour copy
     */
    private static double[] meanCentered(double[] values) {
        if (values.length == 0) {
            return values;
        }
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double mean = sum / values.length;
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = values[i] - mean;
        }
        return out;
    }

    /**
     * Computes {@code endMean - startMean} slope across the first and final thirds of a template.
     *
     * @param template ordered Chao values
     * @return template slope
     */
    private static double templateSlope(double[] template) {
        if (template.length == 0) {
            return 0.0;
        }
        int third = Math.max(1, template.length / 3);
        double startSum = 0.0;
        double endSum = 0.0;
        for (int i = 0; i < third; i++) {
            startSum += template[i];
            endSum += template[template.length - third + i];
        }
        return (endSum - startSum) / third;
    }

    /**
     * Segments active speech into {@code syllableCount} approximate intervals based on short-time
     * signal energy when ASR token timestamps are unavailable or collapsed.
     *
     * @param samples normalized 16 kHz PCM samples
     * @param sampleRateHz sample rate in Hertz
     * @param syllableCount expected number of syllables
     * @return list of {@code [startSec, endSec]} pairs of length {@code syllableCount}
     */
    public List<double[]> estimateEnergyBoundaries(float[] samples, int sampleRateHz, int syllableCount) {
        if (syllableCount <= 0 || samples == null || samples.length == 0) {
            return List.of();
        }
        double totalSec = (double) samples.length / sampleRateHz;
        double maxAbs = 0.0;
        for (float s : samples) {
            double a = Math.abs(s);
            if (a > maxAbs) {
                maxAbs = a;
            }
        }
        double thresh = Math.max(0.015, maxAbs * 0.08);
        int firstIdx = 0;
        int lastIdx = samples.length - 1;
        while (firstIdx < samples.length && Math.abs(samples[firstIdx]) < thresh) {
            firstIdx++;
        }
        while (lastIdx > firstIdx && Math.abs(samples[lastIdx]) < thresh) {
            lastIdx--;
        }
        double activeStart = Math.max(0.0, (double) firstIdx / sampleRateHz);
        double activeEnd = Math.min(totalSec, (double) (lastIdx + 1) / sampleRateHz);
        if (activeEnd - activeStart < 0.10) {
            activeStart = 0.0;
            activeEnd = totalSec;
        }

        List<double[]> bounds = new ArrayList<>(syllableCount);
        double step = (activeEnd - activeStart) / syllableCount;
        for (int i = 0; i < syllableCount; i++) {
            bounds.add(new double[]{activeStart + (i * step), activeStart + ((i + 1) * step)});
        }
        return bounds;
    }

    /**
     * Runs the YIN pitch period estimator on a single frame.
     *
     * @param samples PCM buffer
     * @param offset starting sample index
     * @param sampleRateHz sample rate in Hertz
     * @return estimated F0 in Hertz, or {@code 0.0} if unvoiced
     */
    private double estimateYinF0(float[] samples, int offset, int sampleRateHz) {
        int windowLen = FRAME_SIZE - MAX_LAG - 1;
        double[] diff = new double[MAX_LAG + 1];
        for (int tau = 1; tau <= MAX_LAG; tau++) {
            double sum = 0.0;
            for (int j = 0; j < windowLen; j++) {
                double d = samples[offset + j] - samples[offset + j + tau];
                sum += d * d;
            }
            diff[tau] = sum;
        }

        double[] cmndf = new double[MAX_LAG + 1];
        cmndf[0] = 1.0;
        double runningSum = 0.0;
        for (int tau = 1; tau <= MAX_LAG; tau++) {
            runningSum += diff[tau];
            cmndf[tau] = runningSum > 1e-12 ? (diff[tau] * tau / runningSum) : 1.0;
        }

        int bestTau = -1;
        for (int tau = MIN_LAG; tau < MAX_LAG; tau++) {
            if (cmndf[tau] < YIN_STRICT_THRESHOLD && cmndf[tau] <= cmndf[tau + 1]) {
                bestTau = tau;
                break;
            }
        }
        if (bestTau < 0) {
            double minVal = Double.MAX_VALUE;
            int minIdx = -1;
            for (int tau = MIN_LAG; tau <= MAX_LAG; tau++) {
                if (cmndf[tau] < minVal) {
                    minVal = cmndf[tau];
                    minIdx = tau;
                }
            }
            if (minIdx > 0 && minVal < YIN_FALLBACK_THRESHOLD) {
                bestTau = minIdx;
            }
        }

        if (bestTau <= 0) {
            return 0.0;
        }

        double refinedTau = bestTau;
        if (bestTau > MIN_LAG && bestTau < MAX_LAG) {
            double s0 = cmndf[bestTau - 1];
            double s1 = cmndf[bestTau];
            double s2 = cmndf[bestTau + 1];
            double denom = 2.0 * (s0 - (2.0 * s1) + s2);
            if (Math.abs(denom) > 1e-12) {
                double delta = (s0 - s2) / denom;
                refinedTau = bestTau + Math.clamp(delta, -0.5, 0.5);
            }
        }
        return sampleRateHz / refinedTau;
    }

    /**
     * Applies a 3-point median filter across voiced F0 frames to suppress isolated octave errors.
     *
     * @param raw raw F0 array
     * @return smoothed F0 array
     */
    private double[] medianFilter3(double[] raw) {
        double[] out = Arrays.copyOf(raw, raw.length);
        for (int i = 1; i < raw.length - 1; i++) {
            if (raw[i - 1] > 0.0 && raw[i] > 0.0 && raw[i + 1] > 0.0) {
                double[] tri = {raw[i - 1], raw[i], raw[i + 1]};
                Arrays.sort(tri);
                out[i] = tri[1];
            }
        }
        return out;
    }

    /**
     * Converts Hertz frequency to semitones relative to 100 Hz.
     *
     * @param f0Hz frequency in Hertz
     * @return semitone value
     */
    private double hzToSemitones(double f0Hz) {
        return 12.0 * (Math.log(f0Hz / 100.0) / Math.log(2.0));
    }

    /**
     * Maps an F0 value in Hertz onto the Chao 1.0–5.0 pitch scale.
     *
     * @param f0Hz frequency in Hertz
     * @param lowSemitone speaker lower reference semitone
     * @param spanSemitones speaker semitone span
     * @return clamped Chao pitch value in {@code [1.0, 5.0]}
     */
    private double toChao(double f0Hz, double lowSemitone, double spanSemitones) {
        double st = hzToSemitones(f0Hz);
        double norm = (st - lowSemitone) / spanSemitones;
        return Math.clamp(1.0 + (4.0 * norm), 1.0, 5.0);
    }

    /**
     * Computes summary statistics over a Chao-scaled pitch contour.
     *
     * @param chao ordered Chao pitch samples
     * @return contour metrics
     */
    private ContourMetrics computeMetrics(List<Double> chao) {
        int n = chao.size();
        int third = Math.max(1, n / 3);
        double startMean = averageSlice(chao, 0, third);
        double endMean = averageSlice(chao, n - third, n);
        double mean = averageSlice(chao, 0, n);
        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        int minIdx = 0;
        for (int i = 0; i < n; i++) {
            double v = chao.get(i);
            if (v < min) {
                min = v;
                minIdx = i;
            }
            if (v > max) {
                max = v;
            }
        }
        double firstVal = averageSlice(chao, 0, Math.min(2, n));
        double lastVal = averageSlice(chao, Math.max(0, n - 2), n);
        double slope = endMean - startMean;
        double dip = Math.max(0.0, Math.min(firstVal, lastVal) - min);
        return new ContourMetrics(startMean, endMean, mean, min, max, slope, dip, minIdx / (double) Math.max(1, n - 1));
    }

    /**
     * Classifies an observed syllable pitch contour into Mandarin tones 1–4.
     *
     * @param m contour metrics
     * @param utteranceSpanSemitones speaker utterance semitone span
     * @return detected tone {@code 1..4}
     */
    private int classifyTone(ContourMetrics m, double utteranceSpanSemitones) {
        if (m.dip() >= 0.40 && m.minPosFraction() >= 0.15 && m.minPosFraction() <= 0.88) {
            return 3;
        }
        boolean lowFloorTone3 = m.min() <= 1.45 && m.endMean() <= 2.25 && m.startMean() < 3.4;
        if (m.slope() <= -0.85 && !lowFloorTone3) {
            return 4;
        }
        if (m.slope() >= 0.65) {
            return 2;
        }
        if (lowFloorTone3 || (m.min() <= 2.35 && m.mean() <= 3.1 && m.slope() < 0.45)) {
            return 3;
        }
        if (Math.abs(m.slope()) <= 1.0 && (utteranceSpanSemitones < 2.0 || m.mean() >= 2.8)) {
            return 1;
        }
        if (m.mean() < 2.6) {
            return 3;
        }
        return m.slope() >= 0.0 ? 2 : 4;
    }

    /**
     * Scores a syllable contour against a specific sandhi-adjusted expected tone ({@code 1..5}).
     *
     * @param m contour metrics
     * @param expectedTone expected spoken tone ({@code 1..5})
     * @param isFinalSyllable whether syllable is utterance-final
     * @param utteranceSpanSemitones utterance semitone span
     * @return tone accuracy score in {@code [0.0, 1.0]}
     */
    private double scoreAgainstExpectedTone(
            ContourMetrics m,
            int expectedTone,
            boolean isFinalSyllable,
            double utteranceSpanSemitones) {
        return switch (expectedTone) {
            case 1 -> {
                double flatness = 1.0 - Math.min(1.0, Math.abs(m.slope()) / 2.2);
                double height = utteranceSpanSemitones < 2.0
                        ? 1.0
                        : Math.clamp((m.mean() - 2.0) / 1.8, 0.0, 1.0);
                yield (0.60 * flatness) + (0.40 * height);
            }
            case 2 -> {
                double rise = Math.clamp((m.slope() + 0.2) / 1.6, 0.0, 1.0);
                double endHeight = Math.clamp((m.endMean() - 2.2) / 1.8, 0.0, 1.0);
                yield (0.70 * rise) + (0.30 * endHeight);
            }
            case 3 -> {
                // Accept full dipping 214, low-floor 21 realization, and non-final half-third
                double lowness = Math.clamp((3.4 - m.min()) / 1.7, 0.0, 1.0);
                double dipScore = Math.clamp(m.dip() / 0.65, 0.0, 1.0);
                double halfThirdBonus = (!isFinalSyllable && m.min() <= 2.55 && m.slope() <= 0.35) ? 0.90 : 0.0;
                double lowFloorBonus = (m.min() <= 1.55 && m.endMean() <= 2.25 && m.startMean() < 3.9) ? 0.85 : 0.0;
                double combined = Math.max(Math.max(halfThirdBonus, lowFloorBonus), (0.65 * lowness) + (0.35 * dipScore));
                yield Math.clamp(combined, 0.0, 1.0);
            }
            case 4 -> {
                double fall = Math.clamp((-m.slope() + 0.20) / 1.5, 0.0, 1.0);
                double startHeight = Math.clamp((m.startMean() - 2.3) / 1.7, 0.0, 1.0);
                yield (0.70 * fall) + (0.30 * startHeight);
            }
            default -> {
                // Tone 5 (neutral): lenient unless starkly high/rising
                double range = m.max() - m.min();
                yield range <= 2.5 ? 0.90 : 0.72;
            }
        };
    }

    /**
     * Generates concise learner-facing tone guidance when needed.
     *
     * @param expectedTone expected spoken tone
     * @param detectedTone detected tone
     * @param correct whether tone matched
     * @param isFinalSyllable whether syllable is final
     * @return feedback message
     */
    private String buildToneFeedback(
            int expectedTone,
            Integer detectedTone,
            boolean correct,
            boolean isFinalSyllable) {
        if (correct || (detectedTone != null && detectedTone == expectedTone)) {
            return "";
        }
        String targetDesc = switch (expectedTone) {
            case 1 -> "Tone 1 (high and level)";
            case 2 -> "Tone 2 (rising)";
            case 3 -> isFinalSyllable ? "Tone 3 (low dipping)" : "Tone 3 (low / half-third)";
            case 4 -> "Tone 4 (sharp falling)";
            default -> "neutral tone (light and short)";
        };
        if (detectedTone == null) {
            return "Aim for " + targetDesc + ".";
        }
        return "Tone sounded like Tone " + detectedTone + "; aim for " + targetDesc + ".";
    }

    /**
     * Resamples variable-length Chao pitch values to a fixed {@link #CONTOUR_POINTS} array.
     *
     * @param chao raw Chao samples
     * @return resampled Chao values rounded to 3 decimal places
     */
    private double[] resampleContourArray(List<Double> chao) {
        double[] points = new double[CONTOUR_POINTS];
        int n = chao.size();
        for (int i = 0; i < CONTOUR_POINTS; i++) {
            double frac = (double) i / (CONTOUR_POINTS - 1);
            double pos = frac * (n - 1);
            int idx0 = (int) Math.floor(pos);
            int idx1 = Math.min(n - 1, idx0 + 1);
            double alpha = pos - idx0;
            double val = chao.get(idx0) * (1.0 - alpha) + chao.get(idx1) * alpha;
            points[i] = round3(val);
        }
        return points;
    }

    /**
     * Computes arithmetic mean over a slice {@code [from, to)}.
     *
     * @param list value list
     * @param from inclusive start index
     * @param to exclusive end index
     * @return slice average
     */
    private double averageSlice(List<Double> list, int from, int to) {
        int safeTo = Math.max(from + 1, Math.min(list.size(), to));
        double sum = 0.0;
        for (int i = from; i < safeTo; i++) {
            sum += list.get(i);
        }
        return sum / (safeTo - from);
    }

    /**
     * Computes linear percentile from a sorted array.
     *
     * @param sorted ascending array
     * @param q quantile in {@code [0.0, 1.0]}
     * @return interpolated percentile
     */
    private double percentile(double[] sorted, double q) {
        if (sorted.length == 1) {
            return sorted[0];
        }
        double pos = q * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = Math.min(sorted.length - 1, lo + 1);
        double frac = pos - lo;
        return sorted[lo] * (1.0 - frac) + sorted[hi] * frac;
    }

    /**
     * Rounds a floating-point value to 3 decimal places.
     *
     * @param val input value
     * @return rounded value
     */
    private static double round3(double val) {
        return Math.round(val * 1000.0) / 1000.0;
    }

    /**
     * Utterance-wide voiced F0 contour and speaker normalization parameters.
     *
     * @param f0Hz framewise F0 values in Hertz ({@code 0.0} for unvoiced)
     * @param frameDurationSec hop interval in seconds
     * @param lowSemitone lower Chao reference in semitones
     * @param spanSemitones clamped Chao normalization span in semitones
     * @param rawSpanSemitones unclamped {@code p90 - p10} semitone range
     */
    public record UtterancePitch(
            double[] f0Hz,
            double frameDurationSec,
            double lowSemitone,
            double spanSemitones,
            double rawSpanSemitones) {
    }

    /**
     * Acoustic tone evaluation outcome for a single syllable.
     *
     * @param detectedTone classified Mandarin tone {@code 1..5}, or {@code null} if unvoiced
     * @param toneScore accuracy score in {@code [0.0, 1.0]}
     * @param toneCorrect {@code true} if {@code toneScore >= 0.65}
     * @param pitchContour resampled Chao 1–5 points
     * @param toneFeedback corrective tip if tone was off, else empty
     * @param referencePitchContour native reference Chao 1–5 points used for comparison, or empty
     * @param referenceSource calibration mode applied ({@code "none"}, {@code "phrase"}, or {@code "profile"})
     */
    public record SyllableToneResult(
            Integer detectedTone,
            double toneScore,
            boolean toneCorrect,
            List<PitchPointDto> pitchContour,
            String toneFeedback,
            List<PitchPointDto> referencePitchContour,
            String referenceSource) {

        /**
         * Convenience constructor for uncalibrated baseline tone evaluations.
         *
         * @param detectedTone classified Mandarin tone {@code 1..5}, or {@code null}
         * @param toneScore accuracy score in {@code [0.0, 1.0]}
         * @param toneCorrect whether tone matched
         * @param pitchContour resampled Chao 1–5 points
         * @param toneFeedback corrective tip
         */
        public SyllableToneResult(
                Integer detectedTone,
                double toneScore,
                boolean toneCorrect,
                List<PitchPointDto> pitchContour,
                String toneFeedback) {
            this(detectedTone, toneScore, toneCorrect, pitchContour, toneFeedback, List.of(), "none");
        }
    }

    /**
     * Extracted voiced Chao 1–5 pitch contour and shape metrics for one syllable inside a native
     * reference recording.
     *
     * @param voiced whether sufficient voiced F0 frames were captured
     * @param chaoPoints resampled 7-point Chao values (empty when unvoiced)
     * @param pitchContour resampled {@link PitchPointDto} coordinates for visualization
     * @param metrics summary pitch shape metrics
     */
    public record SyllableObservation(
            boolean voiced,
            double[] chaoPoints,
            List<PitchPointDto> pitchContour,
            ContourMetrics metrics) {

        /**
         * Sentinel observation returned for unvoiced or empty syllable intervals.
         */
        public static final SyllableObservation UNVOICED = new SyllableObservation(
                false,
                new double[0],
                List.of(),
                new ContourMetrics(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));

        /**
         * Defensively copies the Chao point array upon construction.
         *
         * @param voiced voiced flag
         * @param chaoPoints Chao array
         * @param pitchContour DTO contour
         * @param metrics summary metrics
         */
        public SyllableObservation {
            chaoPoints = chaoPoints == null ? new double[0] : Arrays.copyOf(chaoPoints, chaoPoints.length);
        }

        /**
         * Returns a defensive copy of the resampled Chao values.
         *
         * @return copy of {@code chaoPoints}
         */
        @Override
        public double[] chaoPoints() {
            return Arrays.copyOf(chaoPoints, chaoPoints.length);
        }
    }

    /**
     * Internal pitch shape descriptors for tone classification, scoring, and reference persistence.
     *
     * @param startMean mean Chao pitch over first third
     * @param endMean mean Chao pitch over final third
     * @param mean overall mean Chao pitch
     * @param min minimum Chao pitch
     * @param max maximum Chao pitch
     * @param slope {@code endMean - startMean}
     * @param dip {@code min(startMean, endMean) - min}
     * @param minPosFraction normalized index of minimum pitch
     */
    public record ContourMetrics(
            double startMean,
            double endMean,
            double mean,
            double min,
            double max,
            double slope,
            double dip,
            double minPosFraction) {
    }

    /**
     * Closest competing Mandarin tone match used by the discriminative guard.
     *
     * @param tone competing Mandarin tone ({@code 1..5})
     * @param distance contour distance to that competing tone
     */
    private record CompetingMatch(int tone, double distance) {
    }

    /**
     * Aggregated native exemplar match for one {@link ToneCategory}.
     *
     * @param distance top-2 average contour distance
     * @param closestContour closest single native reference contour
     */
    private record CategoryMatch(double distance, ReferenceContour closestContour) {
    }
}
