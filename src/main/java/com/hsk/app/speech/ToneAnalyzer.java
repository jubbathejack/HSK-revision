package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.PitchPointDto;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
     * Constructs the tone analyzer component.
     */
    public ToneAnalyzer() {
        // Stateless DSP component.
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
     * expected spoken Mandarin tone ({@code 1..5}).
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
        if (pitch.f0Hz().length == 0 || endSec <= startSec) {
            return new SyllableToneResult(null, expectedSpokenTone == 5 ? 0.80 : 0.45, false, List.of(),
                    "No voiced pitch contour captured.");
        }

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

        if (chaoSamples.size() < 2) {
            if (expectedSpokenTone == 5) {
                return new SyllableToneResult(5, 0.85, true, List.of(), "Neutral tone.");
            }
            return new SyllableToneResult(null, 0.40, false, List.of(),
                    "Pitch was too brief or unvoiced to score tone clearly.");
        }

        List<PitchPointDto> contour = resampleContour(chaoSamples);
        ContourMetrics metrics = computeMetrics(chaoSamples);
        Integer detectedTone = classifyTone(metrics, pitch.rawSpanSemitones());
        double score = scoreAgainstExpectedTone(metrics, expectedSpokenTone, isFinalSyllable, pitch.rawSpanSemitones());
        boolean correct = score >= 0.65;
        String feedback = buildToneFeedback(expectedSpokenTone, detectedTone, correct, isFinalSyllable);
        return new SyllableToneResult(detectedTone, round3(score), correct, contour, feedback);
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
     * Resamples variable-length Chao pitch values to {@link #CONTOUR_POINTS} normalized coordinates.
     *
     * @param chao raw Chao samples
     * @return resampled pitch contour DTO list
     */
    private List<PitchPointDto> resampleContour(List<Double> chao) {
        List<PitchPointDto> points = new ArrayList<>(CONTOUR_POINTS);
        int n = chao.size();
        for (int i = 0; i < CONTOUR_POINTS; i++) {
            double frac = (double) i / (CONTOUR_POINTS - 1);
            double pos = frac * (n - 1);
            int idx0 = (int) Math.floor(pos);
            int idx1 = Math.min(n - 1, idx0 + 1);
            double alpha = pos - idx0;
            double val = chao.get(idx0) * (1.0 - alpha) + chao.get(idx1) * alpha;
            points.add(new PitchPointDto(round3(frac), round3(val)));
        }
        return List.copyOf(points);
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
     */
    public record SyllableToneResult(
            Integer detectedTone,
            double toneScore,
            boolean toneCorrect,
            List<PitchPointDto> pitchContour,
            String toneFeedback) {
    }

    /**
     * Internal pitch shape descriptors for tone classification and scoring.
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
    private record ContourMetrics(
            double startMean,
            double endMean,
            double mean,
            double min,
            double max,
            double slope,
            double dip,
            double minPosFraction) {
    }
}
