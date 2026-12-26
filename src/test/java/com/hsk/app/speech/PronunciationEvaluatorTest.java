package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.speech.PronunciationEvaluator.AnalyzedReference;
import com.hsk.app.speech.PronunciationEvaluator.ExtractedReferenceSyllable;
import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import com.hsk.app.speech.SpeechModels.SpeechEvaluateResponse;
import com.hsk.app.speech.ToneReferenceProfile.PhraseReference;
import com.hsk.app.speech.ToneReferenceProfile.ReferenceContour;
import com.hsk.app.speech.ToneReferenceProfile.ToneCategory;
import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PronunciationEvaluatorTest {

    private SpeechRepository repository;
    private PronunciationEvaluator evaluator;

    @BeforeEach
    void setUp() {
        repository = mock(SpeechRepository.class);
        SpeechProperties props = new SpeechProperties();
        props.setPassThreshold(0.75);
        evaluator = new PronunciationEvaluator(repository, new ToneAnalyzer(), props);
    }

    @Test
    void passesExactMatchWithToneSandhi() {
        when(repository.findWordPinyinNumbered("你好")).thenReturn(Optional.of("ni3 hao3"));

        float[] samples = buildTwoSyllableAudio(t -> 165.0 + 95.0 * t, t -> 165.0 - 55.0 * t + 40.0 * t * t);
        ValidatedAudio audio = new ValidatedAudio(samples, 16_000, 1.0, 0.25, false, List.of());
        RecognitionResult rec = new RecognitionResult("你好", List.of(
                new RecognitionToken("你", 0.0f, 0.5f),
                new RecognitionToken("好", 0.5f, 0.5f)));

        SpeechEvaluateResponse res = evaluator.evaluate("entry", 1L, null, "你好", "nǐ hǎo", audio, rec);
        assertTrue(res.passed(), "Expected pass, summary=" + res.feedbackSummary());
        assertEquals("ní hǎo", res.spokenExpectedPinyin());
        assertEquals(1.0, res.segmentalScore());
        assertEquals(1.0, res.completenessScore());
        assertEquals(2, res.syllables().get(0).spokenExpectedTone());
    }

    @Test
    void flagsRetroflexConfusionAndOmittedSyllables() {
        when(repository.findWordPinyinNumbered("四")).thenReturn(Optional.of("si4"));
        when(repository.findWordPinyinNumbered("你")).thenReturn(Optional.of("ni3"));

        float[] samples = buildSingleTone(16_000, t -> 260.0 - 130.0 * t);
        ValidatedAudio audio = new ValidatedAudio(samples, 16_000, 1.0, 0.25, false, List.of());

        SpeechEvaluateResponse retroflexConfusion = evaluator.evaluate(
                "entry", 2L, null, "十", "shí", audio,
                new RecognitionResult("四", List.of(new RecognitionToken("四", 0.0f, 0.5f))));
        assertFalse(retroflexConfusion.passed());
        assertTrue(retroflexConfusion.syllables().get(0).feedbackNote().contains("sh"));

        SpeechEvaluateResponse omitted = evaluator.evaluate(
                "entry", 1L, null, "你好", "nǐ hǎo", audio,
                new RecognitionResult("你", List.of(new RecognitionToken("你", 0.0f, 0.5f))));
        assertFalse(omitted.passed());
        assertEquals(0.5, omitted.completenessScore());
    }

    @Test
    void acceptsEitherAlternativeInSlashSeparatedPhraseAndWordOptions() {
        when(repository.findWordPinyinNumbered("他是")).thenReturn(Optional.empty());
        when(repository.findWordPinyinNumbered("他")).thenReturn(Optional.of("ta1"));
        when(repository.findWordPinyinNumbered("是")).thenReturn(Optional.of("shi4"));
        when(repository.findWordPinyinNumbered("谁")).thenReturn(Optional.of("shei2 shui2"));
        when(repository.findWordPinyinNumbered("水")).thenReturn(Optional.of("shui3"));
        when(repository.findWordPinyinNumbered("她")).thenReturn(Optional.of("ta1"));

        float[] phraseSamples = buildThreeSyllableAudio(
                t -> 230.0,
                t -> 260.0 - 130.0 * t,
                t -> 155.0 + 95.0 * t);
        ValidatedAudio phraseAudio = new ValidatedAudio(phraseSamples, 16_000, 1.5, 0.25, false, List.of());

        // Speaking "shéi" passes with 3 syllables (not 4)
        RecognitionResult sheiRec = new RecognitionResult("他是谁", List.of(
                new RecognitionToken("他", 0.0f, 0.5f),
                new RecognitionToken("是", 0.5f, 0.5f),
                new RecognitionToken("谁", 1.0f, 0.5f)));
        SpeechEvaluateResponse sheiRes = evaluator.evaluate(
                "phrase", null, 10L, "他是谁？", "tā shì shéi/shuí？", phraseAudio, sheiRec);
        assertTrue(sheiRes.passed(), "Expected pass for shéi, summary=" + sheiRes.feedbackSummary());
        assertEquals(3, sheiRes.syllables().size());
        assertEquals("tā shì shéi", sheiRes.expectedPinyin());
        assertEquals(1.0, sheiRes.segmentalScore());
        assertEquals(1.0, sheiRes.completenessScore());

        // Speaking "shuí" (homophone 水 + rising T2) also matches the 2nd option cleanly
        RecognitionResult shuiRec = new RecognitionResult("他是水", List.of(
                new RecognitionToken("他", 0.0f, 0.5f),
                new RecognitionToken("是", 0.5f, 0.5f),
                new RecognitionToken("水", 1.0f, 0.5f)));
        SpeechEvaluateResponse shuiRes = evaluator.evaluate(
                "phrase", null, 10L, "他是谁？", "tā shì shéi/shuí？", phraseAudio, shuiRec);
        assertTrue(shuiRes.passed(), "Expected pass for shuí, summary=" + shuiRes.feedbackSummary());
        assertEquals(3, shuiRes.syllables().size());
        assertEquals("tā shì shuí", shuiRes.expectedPinyin());
        assertEquals(1.0, shuiRes.segmentalScore());
        assertEquals(1.0, shuiRes.completenessScore());

        // Spaced slash + standalone question mark + Hanzi alternative
        SpeechEvaluateResponse hanziOptRes = evaluator.evaluate(
                "phrase", null, 11L, "他/她是谁", "tā / tā shì shéi / shuí ?", phraseAudio, shuiRec);
        assertTrue(hanziOptRes.passed());
        assertEquals(3, hanziOptRes.syllables().size());
        assertEquals("tā shì shuí", hanziOptRes.expectedPinyin());

        // Single-entry word "谁" with "shéi/shuí" yields 1 syllable for either pronunciation
        float[] singleRising = buildSingleTone(16_000, t -> 155.0 + 95.0 * t);
        ValidatedAudio singleAudio = new ValidatedAudio(singleRising, 16_000, 1.0, 0.25, false, List.of());
        SpeechEvaluateResponse wordRes = evaluator.evaluate(
                "entry", 99L, null, "谁", "shéi/shuí", singleAudio,
                new RecognitionResult("水", List.of(new RecognitionToken("水", 0.0f, 0.5f))));
        assertTrue(wordRes.passed());
        assertEquals(1, wordRes.syllables().size());
        assertEquals("shuí", wordRes.expectedPinyin());
    }

    @Test
    void handlesAdversarialWhitespaceAndPunctuationInExpectedPinyin() {
        when(repository.findWordPinyinNumbered("谁")).thenReturn(Optional.of("shei2 shui2"));
        when(repository.findWordPinyinNumbered("水")).thenReturn(Optional.of("shui3"));

        float[] singleRising = buildSingleTone(16_000, t -> 155.0 + 95.0 * t);
        ValidatedAudio singleAudio = new ValidatedAudio(singleRising, 16_000, 1.0, 0.25, false, List.of());
        RecognitionResult shuiRec = new RecognitionResult("水", List.of(new RecognitionToken("水", 0.0f, 0.5f)));

        String adversarialSlashes = " ".repeat(20_000) + "shéi" + " / ".repeat(100) + "shuí" + "？".repeat(20_000);
        long startNanos = System.nanoTime();
        SpeechEvaluateResponse slashRes = evaluator.evaluate(
                "entry", 99L, null, "谁", adversarialSlashes, singleAudio, shuiRec);
        long slashElapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(slashRes.passed(), "Expected pass for adversarial slash input");
        assertEquals("shuí", slashRes.expectedPinyin());
        assertTrue(slashElapsedMs < 2_000L, "Slash normalization should run in linear time, took "
                + slashElapsedMs + " ms");

        String adversarialPunct = "！".repeat(20_000) + "shéi" + "？".repeat(20_000);
        RecognitionResult sheiRec = new RecognitionResult("谁", List.of(new RecognitionToken("谁", 0.0f, 0.5f)));
        startNanos = System.nanoTime();
        SpeechEvaluateResponse punctRes = evaluator.evaluate(
                "entry", 99L, null, "谁", adversarialPunct, singleAudio, sheiRec);
        long punctElapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(punctRes.passed(), "Expected pass for adversarial punctuation input");
        assertEquals("shéi", punctRes.expectedPinyin());
        assertTrue(punctElapsedMs < 2_000L, "Edge punctuation stripping should run in linear time, took "
                + punctElapsedMs + " ms");
    }

    @Test
    void appliesPhraseAndProfileCalibrationFromExtractedNativeReference() {
        when(repository.findWordPinyinNumbered("你好")).thenReturn(Optional.of("ni3 hao3"));
        when(repository.findWordPinyinNumbered("没有")).thenReturn(Optional.of("mei2 you3"));

        // Connected-speech T2 (gentle rise after slight onset dip) + full dipping T3 (255->140->255 Hz)
        float[] samples = buildTwoSyllableAudio(
                t -> t < 0.30 ? 160.0 - 16.0 * (t / 0.30) : 144.0 + 34.0 * ((t - 0.30) / 0.70),
                t -> 140.0 + 115.0 * Math.abs((2.0 * t) - 1.0));
        ValidatedAudio audio = new ValidatedAudio(samples, 16_000, 1.0, 0.25, false, List.of());

        RecognitionResult niHaoRec = new RecognitionResult("你好", List.of(
                new RecognitionToken("你", 0.0f, 0.5f),
                new RecognitionToken("好", 0.5f, 0.5f)));

        SpeechEvaluateResponse baseline = evaluator.evaluate(
                "phrase", null, 50L, "你好", "nǐ hǎo", audio, niHaoRec);
        assertFalse(baseline.referenceCalibrationUsed());
        assertEquals("none", baseline.referenceCalibrationMode());
        assertFalse(baseline.syllables().get(0).toneCorrect(),
                "Expected uncalibrated connected T2 to fail baseline");

        AnalyzedReference extracted = evaluator.analyzeReference("你好", "nǐ hǎo", audio, niHaoRec);
        assertEquals(2, extracted.syllables().size());
        ExtractedReferenceSyllable s0 = extracted.syllables().get(0);
        ExtractedReferenceSyllable s1 = extracted.syllables().get(1);
        assertTrue(s0.voiced());
        assertTrue(s1.voiced());

        ReferenceContour rc0 = toRefContour(s0);
        ReferenceContour rc1 = toRefContour(s1);
        PhraseReference phraseRef = new PhraseReference(1L, "Partner", 2, List.of(rc0, rc1));
        ToneReferenceProfile profile = new ToneReferenceProfile(
                1,
                Map.of(50L, List.of(phraseRef)),
                Map.of("你好", List.of(phraseRef)),
                Map.of(
                        ToneCategory.TONE_2, List.of(rc0),
                        ToneCategory.TONE_3_FINAL, List.of(rc1)));

        SpeechEvaluateResponse phraseCalibrated = evaluator.evaluate(
                "phrase", null, 50L, "你好", "nǐ hǎo", audio, niHaoRec, profile);
        assertTrue(phraseCalibrated.referenceCalibrationUsed());
        assertEquals("phrase", phraseCalibrated.referenceCalibrationMode());
        assertTrue(phraseCalibrated.syllables().get(0).toneCorrect());
        assertEquals(7, phraseCalibrated.syllables().get(0).referencePitchContour().size());
        assertTrue(phraseCalibrated.passed());

        // A different phrase ("没有", T2 + T3) uses the global Tone 2 & Tone 3 profile exemplars
        RecognitionResult meiYouRec = new RecognitionResult("没有", List.of(
                new RecognitionToken("没", 0.0f, 0.5f),
                new RecognitionToken("有", 0.5f, 0.5f)));
        SpeechEvaluateResponse profileCalibrated = evaluator.evaluate(
                "phrase", null, 99L, "没有", "méi yǒu", audio, meiYouRec, profile);
        assertTrue(profileCalibrated.referenceCalibrationUsed());
        assertEquals("profile", profileCalibrated.referenceCalibrationMode());
        assertTrue(profileCalibrated.syllables().get(0).toneCorrect());
        assertEquals("profile", profileCalibrated.syllables().get(0).toneReferenceSource());
    }

    private static ReferenceContour toRefContour(ExtractedReferenceSyllable s) {
        return new ReferenceContour(
                s.chaoPoints(),
                s.metrics().startMean(),
                s.metrics().endMean(),
                s.metrics().mean(),
                s.metrics().min(),
                s.metrics().max(),
                s.metrics().slope(),
                s.metrics().dip(),
                s.metrics().minPosFraction(),
                s.spokenTone(),
                s.finalSyllable(),
                "Partner");
    }

    private static float[] buildThreeSyllableAudio(
            java.util.function.DoubleUnaryOperator f1,
            java.util.function.DoubleUnaryOperator f2,
            java.util.function.DoubleUnaryOperator f3) {
        float[] out = new float[24_000];
        float[] a = buildSingleTone(8000, f1);
        float[] b = buildSingleTone(8000, f2);
        float[] c = buildSingleTone(8000, f3);
        System.arraycopy(a, 0, out, 0, 8000);
        System.arraycopy(b, 0, out, 8000, 8000);
        System.arraycopy(c, 0, out, 16_000, 8000);
        return out;
    }

    private static float[] buildTwoSyllableAudio(java.util.function.DoubleUnaryOperator f1, java.util.function.DoubleUnaryOperator f2) {
        float[] out = new float[16_000];
        float[] a = buildSingleTone(8000, f1);
        float[] b = buildSingleTone(8000, f2);
        System.arraycopy(a, 0, out, 0, 8000);
        System.arraycopy(b, 0, out, 8000, 8000);
        return out;
    }

    private static float[] buildSingleTone(int len, java.util.function.DoubleUnaryOperator f0Fn) {
        float[] buf = new float[len];
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            double f0 = f0Fn.applyAsDouble((double) i / Math.max(1, len - 1));
            phase += 2.0 * Math.PI * f0 / 16_000.0;
            buf[i] = (float) (0.35 * (0.6 * Math.sin(phase) + 0.3 * Math.sin(2.0 * phase)));
        }
        return buf;
    }
}
