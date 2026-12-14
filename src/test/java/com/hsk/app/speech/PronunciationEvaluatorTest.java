package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import com.hsk.app.speech.SpeechModels.SpeechEvaluateResponse;
import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.util.List;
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
