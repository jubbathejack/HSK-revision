package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.speech.ToneAnalyzer.SyllableToneResult;
import com.hsk.app.speech.ToneAnalyzer.UtterancePitch;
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
