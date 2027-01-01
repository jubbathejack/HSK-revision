package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.speech.ToneAnalyzer.SyllableObservation;
import com.hsk.app.speech.ToneAnalyzer.SyllableToneResult;
import com.hsk.app.speech.ToneAnalyzer.UtterancePitch;
import com.hsk.app.speech.ToneReferenceProfile.ReferenceContour;
import com.hsk.app.speech.ToneReferenceProfile.ToneCategory;
import com.hsk.app.speech.ToneReferenceProfile.ToneReferenceContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ToneAnalyzerTest {

    private static final int SR = 16_000;
    private final ToneAnalyzer analyzer = new ToneAnalyzer();

    @Test
    void classifiesAllFourMandarinTonesIncludingHalfThird() {
        // Multi-syllable synthetic phrase combining T1 (flat 250Hz) -> T2 (160->255Hz) -> Half-T3 (155->115Hz) -> T4 (270->125Hz)
        float[] samples = new float[SR * 2]; // 4 slots x 0.50s each
        synthesizeContour(samples, 0, 8000, t -> 250.0);
        synthesizeContour(samples, 8000, 8000, t -> 160.0 + (95.0 * t));
        synthesizeContour(samples, 16000, 8000, t -> 155.0 - (40.0 * t));
        synthesizeContour(samples, 24000, 8000, t -> 270.0 - (145.0 * t));

        UtterancePitch pitch = analyzer.analyzeUtterance(samples, SR);

        SyllableToneResult t1 = analyzer.evaluateSyllable(pitch, 0.0, 0.5, 1, false);
        assertEquals(1, t1.detectedTone());
        assertTrue(t1.toneCorrect(), "Expected T1 match, got score " + t1.toneScore());
        assertEquals(7, t1.pitchContour().size());

        SyllableToneResult t2 = analyzer.evaluateSyllable(pitch, 0.5, 1.0, 2, false);
        assertEquals(2, t2.detectedTone());
        assertTrue(t2.toneCorrect(), "Expected T2 match, got score " + t2.toneScore());

        SyllableToneResult t3Half = analyzer.evaluateSyllable(pitch, 1.0, 1.5, 3, false);
        assertTrue(t3Half.toneCorrect(), "Expected non-final half-third match, got score " + t3Half.toneScore());

        SyllableToneResult t4 = analyzer.evaluateSyllable(pitch, 1.5, 2.0, 4, true);
        assertEquals(4, t4.detectedTone());
        assertTrue(t4.toneCorrect(), "Expected T4 match, got score " + t4.toneScore());
    }

    @Test
    void scoresFullDippingFinalThirdToneAndIsolatedToneOne() {
        float[] dip = new float[8000];
        synthesizeContour(dip, 0, 8000, t -> {
            // Dip from 165Hz down to 105Hz around t=0.55 and rise back to 155Hz
            double d = (t - 0.55) / 0.55;
            return 105.0 + 55.0 * (d * d);
        });
        UtterancePitch dipPitch = analyzer.analyzeUtterance(dip, SR);
        SyllableToneResult t3Full = analyzer.evaluateSyllable(dipPitch, 0.0, 0.5, 3, true);
        assertEquals(3, t3Full.detectedTone());
        assertTrue(t3Full.toneCorrect());

        float[] flat = new float[8000];
        synthesizeContour(flat, 0, 8000, t -> 235.0);
        UtterancePitch flatPitch = analyzer.analyzeUtterance(flat, SR);
        SyllableToneResult isolatedT1 = analyzer.evaluateSyllable(flatPitch, 0.0, 0.5, 1, true);
        assertEquals(1, isolatedT1.detectedTone());
        assertTrue(isolatedT1.toneCorrect());
    }

    @Test
    void calibratesConnectedSpeechToneUsingPhraseAndGlobalReferencesWhileRejectingWrongTone() {
        // Coarticulated non-final Tone 2 (brief onset dip 160->144 Hz then moderate rise 144->182 Hz)
        // followed by a high Tone 1 (255 Hz). Baseline scoring under-scores this connected T2 (< 0.65).
        float[] nativePhrase = new float[SR];
        synthesizeContour(nativePhrase, 0, 8000, t -> t < 0.30
                ? 160.0 - 16.0 * (t / 0.30)
                : 144.0 + 38.0 * ((t - 0.30) / 0.70));
        synthesizeContour(nativePhrase, 8000, 8000, t -> 255.0);

        UtterancePitch refPitch = analyzer.analyzeUtterance(nativePhrase, SR);
        SyllableToneResult uncalibrated = analyzer.evaluateSyllable(refPitch, 0.0, 0.5, 2, false);
        assertTrue(uncalibrated.toneScore() < 0.65,
                "Expected uncalibrated baseline to miss connected T2, got " + uncalibrated.toneScore());
        assertEquals("canonical", uncalibrated.referenceSource());
        assertEquals(7, uncalibrated.referencePitchContour().size());

        SyllableObservation obs = analyzer.extractSyllableObservation(refPitch, 0.0, 0.5);
        assertTrue(obs.voiced());
        assertEquals(7, obs.chaoPoints().length);

        ReferenceContour nativeT2Ref = new ReferenceContour(
                obs.chaoPoints(),
                obs.metrics().startMean(),
                obs.metrics().endMean(),
                obs.metrics().mean(),
                obs.metrics().min(),
                obs.metrics().max(),
                obs.metrics().slope(),
                obs.metrics().dip(),
                obs.metrics().minPosFraction(),
                2,
                false,
                "Partner");

        // 1. Exact phrase reference rescues the connected-speech Tone 2
        ToneReferenceContext phraseCtx = new ToneReferenceContext(List.of(nativeT2Ref), Map.of());
        SyllableToneResult phraseCalibrated = analyzer.evaluateSyllable(refPitch, 0.0, 0.5, 2, false, phraseCtx);
        assertTrue(phraseCalibrated.toneCorrect(),
                "Expected phrase-calibrated T2 pass, got score " + phraseCalibrated.toneScore());
        assertEquals(2, phraseCalibrated.detectedTone());
        assertEquals("phrase", phraseCalibrated.referenceSource());
        assertEquals(7, phraseCalibrated.referencePitchContour().size());

        // 2. Global Tone 2 profile exemplar also rescues a different utterance with the same contour
        ToneReferenceContext profileCtx = new ToneReferenceContext(
                List.of(),
                Map.of(ToneCategory.TONE_2, List.of(nativeT2Ref)));
        SyllableToneResult profileCalibrated = analyzer.evaluateSyllable(refPitch, 0.0, 0.5, 2, false, profileCtx);
        assertTrue(profileCalibrated.toneCorrect(),
                "Expected profile-calibrated T2 pass, got score " + profileCalibrated.toneScore());
        assertEquals(2, profileCalibrated.detectedTone());
        assertEquals("profile", profileCalibrated.referenceSource());
        assertEquals(7, profileCalibrated.referencePitchContour().size());

        // 3. Discriminative guard: a steep falling Tone 4 contour still fails when Tone 2 is expected
        float[] wrongToneUtterance = new float[SR];
        synthesizeContour(wrongToneUtterance, 0, 8000, t -> 265.0 - 135.0 * t);
        synthesizeContour(wrongToneUtterance, 8000, 8000, t -> 255.0);
        UtterancePitch wrongPitch = analyzer.analyzeUtterance(wrongToneUtterance, SR);

        SyllableToneResult wrongWithPhraseRef = analyzer.evaluateSyllable(
                wrongPitch, 0.0, 0.5, 2, false, phraseCtx);
        assertTrue(!wrongWithPhraseRef.toneCorrect(),
                "Wrong Tone 4 must still fail when Tone 2 expected, got " + wrongWithPhraseRef.toneScore());
        assertEquals(4, wrongWithPhraseRef.detectedTone());
    }

    private interface F0Fn {
        double hzAt(double tNorm);
    }

    private static void synthesizeContour(float[] buf, int offset, int len, F0Fn f0Fn) {
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            double tNorm = (double) i / Math.max(1, len - 1);
            double f0 = f0Fn.hzAt(tNorm);
            phase += 2.0 * Math.PI * f0 / SR;
            // Sum first 3 harmonics like a natural glottal wave
            double sig = 0.55 * Math.sin(phase) + 0.25 * Math.sin(2.0 * phase) + 0.12 * Math.sin(3.0 * phase);
            buf[offset + i] = (float) (0.40 * sig);
        }
    }
}
