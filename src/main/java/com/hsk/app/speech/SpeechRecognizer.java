package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.RecognitionResult;

/**
 * Abstraction over offline Mandarin speech recognition so the REST and scoring layers can be
 * cleanly tested with deterministic stubs without loading native ONNX libraries.
 */
public interface SpeechRecognizer {

    /**
     * Returns whether the underlying speech recognizer is initialized and ready for inference.
     *
     * @return {@code true} when ready
     */
    boolean isAvailable();

    /**
     * Returns a concise display identifier for the active ASR model.
     *
     * @return model identifier string
     */
    String getModelName();

    /**
     * Runs offline Mandarin transcription on 16 kHz mono float samples in {@code [-1.0, 1.0]}.
     *
     * @param samples normalized mono PCM samples
     * @param sampleRateHz sample rate in Hertz (16000)
     * @return recognized text and token timestamps
     */
    RecognitionResult recognize(float[] samples, int sampleRateHz);
}
