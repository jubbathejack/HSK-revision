package com.hsk.app.speech;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties controlling offline Mandarin speech recognition and pronunciation scoring.
 */
@Component
@ConfigurationProperties(prefix = "hsk.speech")
public class SpeechProperties {

    /**
     * Whether offline speech evaluation is enabled.
     */
    private boolean enabled = true;

    /**
     * Filesystem directory containing the quantized SenseVoice ONNX model and {@code tokens.txt}.
     */
    private String modelDir = "data/models/asr";

    /**
     * Filesystem directory containing {@code libonnxruntime.so} and {@code libsherpa-onnx-jni.so}.
     */
    private String nativeDir = "data/native";

    /**
     * CPU inference thread count for ONNX Runtime.
     */
    private int threads = 2;

    /**
     * Maximum concurrent ASR inference permits bounded by a semaphore.
     */
    private int maxConcurrentEvaluations = 2;

    /**
     * Maximum accepted uploaded WAV size in bytes.
     */
    private long maxAudioBytes = 1_572_864L;

    /**
     * Maximum accepted audio duration in seconds.
     */
    private int maxDurationSeconds = 15;

    /**
     * Minimum overall pronunciation score in {@code [0.0, 1.0]} required to pass.
     */
    private double passThreshold = 0.75;

    /**
     * Constructs speech properties with default values.
     */
    public SpeechProperties() {
        // Default constructor for Spring Boot configuration binding.
    }

    /**
     * Returns whether speech evaluation is enabled.
     *
     * @return {@code true} when enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets whether speech evaluation is enabled.
     *
     * @param enabled enablement flag
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the directory containing the offline ASR model files.
     *
     * @return model directory path
     */
    public String getModelDir() {
        return modelDir;
    }

    /**
     * Sets the directory containing the offline ASR model files.
     *
     * @param modelDir model directory path
     */
    public void setModelDir(String modelDir) {
        this.modelDir = modelDir;
    }

    /**
     * Returns the directory containing extracted native JNI shared libraries.
     *
     * @return native library directory path
     */
    public String getNativeDir() {
        return nativeDir;
    }

    /**
     * Sets the directory containing extracted native JNI shared libraries.
     *
     * @param nativeDir native library directory path
     */
    public void setNativeDir(String nativeDir) {
        this.nativeDir = nativeDir;
    }

    /**
     * Returns the number of CPU threads allocated to ONNX inference.
     *
     * @return thread count
     */
    public int getThreads() {
        return threads;
    }

    /**
     * Sets the number of CPU threads allocated to ONNX inference.
     *
     * @param threads thread count
     */
    public void setThreads(int threads) {
        this.threads = threads;
    }

    /**
     * Returns the maximum concurrent ASR evaluations permitted.
     *
     * @return semaphore permit count
     */
    public int getMaxConcurrentEvaluations() {
        return maxConcurrentEvaluations;
    }

    /**
     * Sets the maximum concurrent ASR evaluations permitted.
     *
     * @param maxConcurrentEvaluations semaphore permit count
     */
    public void setMaxConcurrentEvaluations(int maxConcurrentEvaluations) {
        this.maxConcurrentEvaluations = maxConcurrentEvaluations;
    }

    /**
     * Returns the maximum permitted uploaded WAV size in bytes.
     *
     * @return max WAV byte size
     */
    public long getMaxAudioBytes() {
        return maxAudioBytes;
    }

    /**
     * Sets the maximum permitted uploaded WAV size in bytes.
     *
     * @param maxAudioBytes max WAV byte size
     */
    public void setMaxAudioBytes(long maxAudioBytes) {
        this.maxAudioBytes = maxAudioBytes;
    }

    /**
     * Returns the maximum permitted utterance duration in seconds.
     *
     * @return max duration in seconds
     */
    public int getMaxDurationSeconds() {
        return maxDurationSeconds;
    }

    /**
     * Sets the maximum permitted utterance duration in seconds.
     *
     * @param maxDurationSeconds max duration in seconds
     */
    public void setMaxDurationSeconds(int maxDurationSeconds) {
        this.maxDurationSeconds = maxDurationSeconds;
    }

    /**
     * Returns the minimum overall score required for a passing attempt.
     *
     * @return pass threshold in {@code [0.0, 1.0]}
     */
    public double getPassThreshold() {
        return passThreshold;
    }

    /**
     * Sets the minimum overall score required for a passing attempt.
     *
     * @param passThreshold pass threshold in {@code [0.0, 1.0]}
     */
    public void setPassThreshold(double passThreshold) {
        this.passThreshold = passThreshold;
    }
}
