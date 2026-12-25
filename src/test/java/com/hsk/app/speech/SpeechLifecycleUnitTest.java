package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class SpeechLifecycleUnitTest {

    @Test
    void sherpaOnnxRecognizerRejectsRecognizeAfterDestroy() {
        SpeechProperties props = new SpeechProperties();
        props.setEnabled(false);
        SherpaOnnxSpeechRecognizer recognizer = new SherpaOnnxSpeechRecognizer(props);
        recognizer.destroy();

        assertFalse(recognizer.isAvailable());
        assertThrows(IllegalStateException.class,
                () -> recognizer.recognize(new float[] {0.0f, 0.1f}, 16000));
    }

    @Test
    void speechAndToneReferenceMethodsDoNotHoldClassOrMethodTransactionAcrossInference() throws Exception {
        assertNull(SpeechService.class.getAnnotation(Transactional.class));
        assertNull(ToneReferenceService.class.getAnnotation(Transactional.class));

        Method evaluateMethod = SpeechService.class.getMethod(
                "evaluate", byte[].class, String.class, Long.class, Long.class, String.class, String.class);
        assertNull(evaluateMethod.getAnnotation(Transactional.class));

        Method submitRefMethod = ToneReferenceService.class.getMethod(
                "submitReference", byte[].class, Long.class, String.class, String.class, String.class);
        assertNull(submitRefMethod.getAnnotation(Transactional.class));
    }
}
