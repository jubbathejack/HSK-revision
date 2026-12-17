package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.SandhiStatDto;
import com.hsk.app.speech.SpeechModels.SyllableEvaluationDto;
import com.hsk.app.speech.SpeechModels.TonePairCellDto;
import com.hsk.app.speech.SpeechModels.TonePairMatrixResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Service aggregating historical {@code speech_attempts} syllable diagnostics into a 4×4
 * Mandarin tone-pair mastery matrix and sandhi rule accuracy breakdown.
 */
@Service
public class TonePairService {

    /**
     * Maximum historical speech attempts inspected per matrix request.
     */
    private static final int MAX_ATTEMPTS_TO_ANALYZE = 2000;

    /**
     * Repository loading persisted {@code speech_attempts} syllable JSON breakdowns.
     */
    private final SpeechRepository speechRepository;

    /**
     * Jackson JSON mapper decoding persisted syllable arrays.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the tone-pair aggregation service.
     *
     * @param speechRepository speech repository
     * @param objectMapper Jackson JSON mapper
     */
    public TonePairService(SpeechRepository speechRepository, ObjectMapper objectMapper) {
        this.speechRepository = speechRepository;
        this.objectMapper = objectMapper;
    }

    /**
     * Aggregates adjacent canonical tone pairs {@code (1..4) × (1..4)} and standard Mandarin sandhi
     * transitions across recorded speech attempts.
     *
     * @return 4×4 tone-pair mastery matrix and sandhi statistics
     */
    public TonePairMatrixResponse getTonePairMatrix() {
        List<String> rawPayloads = speechRepository.findAllSyllableDetailsJson(MAX_ATTEMPTS_TO_ANALYZE);
        int[][] samples = new int[5][5];
        int[][] passes = new int[5][5];

        int thirdSamples = 0;
        int thirdPasses = 0;
        int buSamples = 0;
        int buPasses = 0;
        int yiT2Samples = 0;
        int yiT2Passes = 0;
        int yiT4Samples = 0;
        int yiT4Passes = 0;

        int analyzedCount = 0;
        int totalPairSamples = 0;

        for (String json : rawPayloads) {
            List<SyllableEvaluationDto> syllables = parseSyllables(json);
            if (syllables == null) {
                continue;
            }
            analyzedCount++;
            for (int i = 0; i < syllables.size() - 1; i++) {
                SyllableEvaluationDto cur = syllables.get(i);
                SyllableEvaluationDto next = syllables.get(i + 1);
                int t1 = cur.expectedTone();
                int t2 = next.expectedTone();

                if (t1 >= 1 && t1 <= 4 && t2 >= 1 && t2 <= 4) {
                    samples[t1][t2]++;
                    totalPairSamples++;
                    if (cur.toneCorrect() && next.toneCorrect()) {
                        passes[t1][t2]++;
                    }
                }

                if (t1 == 3 && t2 == 3) {
                    thirdSamples++;
                    if (cur.toneCorrect() && next.toneCorrect()) {
                        thirdPasses++;
                    }
                }

                if ("不".equals(cur.character())
                        && t2 == 4
                        && (cur.expectedTone() == 4 || cur.spokenExpectedTone() == 2)) {
                    buSamples++;
                    if (cur.toneCorrect()) {
                        buPasses++;
                    }
                }

                boolean afterOrdinalPrefix = i > 0 && "第".equals(syllables.get(i - 1).character());
                if ("一".equals(cur.character()) && !afterOrdinalPrefix) {
                    if (t2 == 4 && (cur.expectedTone() == 1 || cur.spokenExpectedTone() == 2)) {
                        yiT2Samples++;
                        if (cur.toneCorrect()) {
                            yiT2Passes++;
                        }
                    } else if (t2 >= 1 && t2 <= 3 && (cur.expectedTone() == 1 || cur.spokenExpectedTone() == 4)) {
                        yiT4Samples++;
                        if (cur.toneCorrect()) {
                            yiT4Passes++;
                        }
                    }
                }
            }
        }

        List<TonePairCellDto> cells = new ArrayList<>(16);
        String weakestPairCode = null;
        double weakestRate = Double.MAX_VALUE;
        int weakestSamples = -1;

        for (int t1 = 1; t1 <= 4; t1++) {
            for (int t2 = 1; t2 <= 4; t2++) {
                int count = samples[t1][t2];
                int passed = passes[t1][t2];
                Double rate = count == 0 ? null : roundThreeDecimals((double) passed / count);
                String status = classifyStatus(count, rate);
                String pairCode = t1 + "+" + t2;
                boolean isSandhi = t1 == 3 && t2 == 3;
                String spokenPairCode = isSandhi ? "2+3" : pairCode;

                cells.add(new TonePairCellDto(
                        t1, t2, pairCode, spokenPairCode, isSandhi, count, passed, rate, status));

                if (count > 0 && rate != null) {
                    if (rate < weakestRate || (Double.compare(rate, weakestRate) == 0 && count > weakestSamples)) {
                        weakestRate = rate;
                        weakestSamples = count;
                        weakestPairCode = pairCode;
                    }
                }
            }
        }

        List<SandhiStatDto> sandhiStats = List.of(
                buildSandhiStat(
                        "third_tone_sandhi",
                        "3 + 3 → 2 + 3",
                        "First 3rd tone rises to 2nd tone before another 3rd tone (e.g. 你好 ní hǎo).",
                        thirdSamples,
                        thirdPasses),
                buildSandhiStat(
                        "bu_sandhi",
                        "不 (bù → bú + T4)",
                        "不 shifts to 2nd tone before a 4th tone syllable (e.g. 不要 bú yào).",
                        buSamples,
                        buPasses),
                buildSandhiStat(
                        "yi_to_t2",
                        "一 (yī → yí + T4)",
                        "一 shifts to 2nd tone before a 4th tone syllable (e.g. 一定 yí dìng).",
                        yiT2Samples,
                        yiT2Passes),
                buildSandhiStat(
                        "yi_to_t4",
                        "一 (yī → yì + T1/2/3)",
                        "一 shifts to 4th tone before 1st, 2nd, or 3rd tone syllables (e.g. 一起 yì qǐ).",
                        yiT4Samples,
                        yiT4Passes));

        return new TonePairMatrixResponse(
                analyzedCount,
                totalPairSamples,
                List.copyOf(cells),
                sandhiStats,
                weakestPairCode);
    }

    /**
     * Parses a persisted JSON array of {@link SyllableEvaluationDto} items defensively.
     *
     * @param json serialized JSON string from {@code speech_attempts.syllable_details_json}
     * @return decoded list, or {@code null} if blank or malformed
     */
    private List<SyllableEvaluationDto> parseSyllables(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Builds an immutable {@link SandhiStatDto} with computed pass rate and mastery status tier.
     *
     * @param ruleKey machine-readable sandhi identifier
     * @param label short display label
     * @param description explanatory sandhi rule note
     * @param sampleCount total evaluated samples
     * @param passCount total passed samples
     * @return constructed {@link SandhiStatDto}
     */
    private SandhiStatDto buildSandhiStat(
            String ruleKey,
            String label,
            String description,
            int sampleCount,
            int passCount) {
        Double rate = sampleCount == 0 ? null : roundThreeDecimals((double) passCount / sampleCount);
        return new SandhiStatDto(
                ruleKey,
                label,
                description,
                sampleCount,
                passCount,
                rate,
                classifyStatus(sampleCount, rate));
    }

    /**
     * Classifies a tone-pair cell or sandhi stat into {@code untested}, {@code strong},
     * {@code developing}, or {@code weak}.
     *
     * @param sampleCount number of evaluated samples
     * @param rate pass rate in {@code [0.0, 1.0]}, or {@code null}
     * @return mastery tier string
     */
    private String classifyStatus(int sampleCount, Double rate) {
        if (sampleCount == 0 || rate == null) {
            return "untested";
        }
        if (rate >= 0.80) {
            return "strong";
        }
        if (rate >= 0.60) {
            return "developing";
        }
        return "weak";
    }

    /**
     * Rounds a floating-point fraction to three decimal places.
     *
     * @param value input fraction
     * @return rounded fraction
     */
    private double roundThreeDecimals(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
