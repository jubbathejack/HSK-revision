package com.hsk.app.speech;

import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import com.k2fsa.sherpa.onnx.LibraryLoader;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * In-process offline Mandarin ASR backed by {@code sherpa-onnx} JNI and the quantized SenseVoice
 * model, loading pre-extracted {@code .so} libraries directly from disk for read-only container
 * compatibility.
 */
@Component
public class SherpaOnnxSpeechRecognizer implements SpeechRecognizer {

    /**
     * Logger for native library loading and ASR lifecycle events.
     */
    private static final Logger LOG = LoggerFactory.getLogger(SherpaOnnxSpeechRecognizer.class);

    /**
     * Pattern matching SenseVoice control tags such as {@code <|zh|>} or {@code <|NEUTRAL|>}.
     */
    private static final Pattern CONTROL_TAG_PATTERN = Pattern.compile("<\\|[^|]+\\|>");

    /**
     * Tracks successful one-time loading of native ONNX Runtime and sherpa-onnx JNI libraries per JVM.
     */
    private static boolean nativeLoaded = false;

    /**
     * Maximum time in seconds a request waits for an inference permit.
     */
    private static final long PERMIT_TIMEOUT_SECONDS = 15L;

    /**
     * Speech configuration properties.
     */
    private final SpeechProperties properties;

    /**
     * Semaphore bounding concurrent native ONNX inference memory usage.
     */
    private final Semaphore inferenceSemaphore;

    /**
     * Read/write lock preventing native recognizer release while JNI inference calls are in flight.
     */
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();

    /**
     * Flag set during shutdown so new inference calls abort cleanly before acquiring the read lock.
     */
    private volatile boolean shuttingDown = false;

    /**
     * Initialized sherpa-onnx recognizer instance, or {@code null} when unavailable.
     */
    private volatile OfflineRecognizer recognizer;

    /**
     * Resolved model label reported by capabilities endpoint.
     */
    private volatile String modelName = "sense-voice-int8 (unavailable)";

    /**
     * Constructs the sherpa-onnx speech recognizer bean.
     *
     * @param properties speech configuration properties
     */
    public SherpaOnnxSpeechRecognizer(SpeechProperties properties) {
        this.properties = properties;
        this.inferenceSemaphore = new Semaphore(Math.max(1, properties.getMaxConcurrentEvaluations()));
    }

    /**
     * Loads native JNI shared libraries and initializes {@link OfflineRecognizer} when both the
     * native directory and ASR model directory are present.
     */
    @PostConstruct
    public void init() {
        if (!properties.isEnabled()) {
            LOG.info("Offline speech recognition disabled via hsk.speech.enabled=false.");
            return;
        }

        Path modelDir = Path.of(properties.getModelDir()).toAbsolutePath().normalize();
        Path nativeDir = Path.of(properties.getNativeDir()).toAbsolutePath().normalize();
        Path modelFile = resolveModelFile(modelDir);
        Path tokensFile = modelDir.resolve("tokens.txt");
        Path onnxSo = nativeDir.resolve("libonnxruntime.so");
        Path jniSo = nativeDir.resolve("libsherpa-onnx-jni.so");

        if (modelFile == null || !Files.isRegularFile(tokensFile)) {
            LOG.info("Offline ASR model not found under '{}'; speech evaluation remains inactive.", modelDir);
            return;
        }
        if (!Files.isRegularFile(onnxSo) || !Files.isRegularFile(jniSo)) {
            LOG.info("Native sherpa-onnx libraries not found under '{}'; speech evaluation remains inactive.", nativeDir);
            return;
        }

        try {
            loadNativeLibrariesOnce(onnxSo, jniSo);
            OfflineSenseVoiceModelConfig senseVoice = OfflineSenseVoiceModelConfig.builder()
                    .setModel(modelFile.toString())
                    .setLanguage("zh")
                    .setInverseTextNormalization(false)
                    .build();
            OfflineModelConfig modelConfig = OfflineModelConfig.builder()
                    .setSenseVoice(senseVoice)
                    .setTokens(tokensFile.toString())
                    .setNumThreads(Math.max(1, properties.getThreads()))
                    .setProvider("cpu")
                    .setDebug(false)
                    .build();
            OfflineRecognizerConfig config = OfflineRecognizerConfig.builder()
                    .setOfflineModelConfig(modelConfig)
                    .setDecodingMethod("greedy_search")
                    .build();
            this.recognizer = new OfflineRecognizer(config);
            this.shuttingDown = false;
            this.modelName = "sherpa-onnx/sense-voice-zh-int8";
            LOG.info("Initialized offline SenseVoice Mandarin ASR ({}, threads={}).",
                    modelFile.getFileName(), properties.getThreads());
        } catch (Throwable ex) {
            LOG.error("Failed to initialize sherpa-onnx offline ASR: {}", ex.getMessage(), ex);
            this.recognizer = null;
        }
    }

    /**
     * Releases native ONNX Runtime recognizer resources on application shutdown after waiting for
     * any in-flight JNI inference calls to finish.
     */
    @PreDestroy
    public void destroy() {
        shuttingDown = true;
        lifecycleLock.writeLock().lock();
        try {
            OfflineRecognizer current = recognizer;
            recognizer = null;
            if (current != null) {
                try {
                    current.release();
                } catch (Exception ex) {
                    LOG.warn("Error releasing OfflineRecognizer: {}", ex.getMessage());
                }
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean isAvailable() {
        return properties.isEnabled() && !shuttingDown && recognizer != null;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getModelName() {
        return modelName;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public RecognitionResult recognize(float[] samples, int sampleRateHz) {
        if (!isAvailable()) {
            throw new IllegalStateException("Offline speech recognition model is not loaded.");
        }
        boolean acquired = false;
        try {
            acquired = inferenceSemaphore.tryAcquire(PERMIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new IllegalStateException("Speech recognizer is busy; please retry shortly.");
            }
            lifecycleLock.readLock().lock();
            try {
                OfflineRecognizer current = recognizer;
                if (shuttingDown || current == null) {
                    throw new IllegalStateException("Offline speech recognition model is shutting down.");
                }
                OfflineStream stream = current.createStream();
                try {
                    stream.acceptWaveform(samples, sampleRateHz);
                    current.decode(stream);
                    OfflineRecognizerResult raw = current.getResult(stream);
                    return parseResult(raw, (float) samples.length / sampleRateHz);
                } finally {
                    stream.release();
                }
            } finally {
                lifecycleLock.readLock().unlock();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Speech recognition interrupted.", ex);
        } finally {
            if (acquired) {
                inferenceSemaphore.release();
            }
        }
    }

    /**
     * Loads the pre-extracted ONNX Runtime and sherpa-onnx JNI shared libraries once without
     * unpacking temporary JAR libraries into {@code /tmp}.
     *
     * @param onnxSo path to {@code libonnxruntime.so}
     * @param jniSo path to {@code libsherpa-onnx-jni.so}
     */
    private static synchronized void loadNativeLibrariesOnce(Path onnxSo, Path jniSo) {
        if (nativeLoaded) {
            return;
        }
        LibraryLoader.setAutoLoadEnabled(false);
        System.load(onnxSo.toString());
        System.load(jniSo.toString());
        nativeLoaded = true;
    }

    /**
     * Selects the quantized {@code model.int8.onnx} file if present, falling back to {@code model.onnx}.
     *
     * @param modelDir ASR model directory
     * @return resolved ONNX model file path, or {@code null} if neither exists
     */
    private Path resolveModelFile(Path modelDir) {
        Path int8 = modelDir.resolve("model.int8.onnx");
        if (Files.isRegularFile(int8)) {
            return int8;
        }
        Path fp32 = modelDir.resolve("model.onnx");
        if (Files.isRegularFile(fp32)) {
            return fp32;
        }
        return null;
    }

    /**
     * Converts raw {@link OfflineRecognizerResult} fields into clean text and timestamped tokens.
     *
     * @param raw native recognizer output
     * @param totalDurationSec total audio duration in seconds
     * @return cleaned {@link RecognitionResult}
     */
    private RecognitionResult parseResult(OfflineRecognizerResult raw, float totalDurationSec) {
        String text = raw.getText() == null ? "" : CONTROL_TAG_PATTERN.matcher(raw.getText()).replaceAll("").trim();
        String[] rawTokens = raw.getTokens();
        float[] timestamps = raw.getTimestamps();
        float[] durations = raw.getDurations();

        List<RecognitionToken> tokens = new ArrayList<>();
        if (rawTokens != null) {
            for (int i = 0; i < rawTokens.length; i++) {
                String tok = rawTokens[i] == null ? "" : CONTROL_TAG_PATTERN.matcher(rawTokens[i]).replaceAll("").trim();
                if (tok.isEmpty()) {
                    continue;
                }
                float start = (timestamps != null && i < timestamps.length) ? Math.max(0.0f, timestamps[i]) : 0.0f;
                float dur = 0.0f;
                if (durations != null && i < durations.length && durations[i] > 0.0f) {
                    dur = durations[i];
                } else if (timestamps != null && i + 1 < timestamps.length) {
                    dur = Math.max(0.05f, timestamps[i + 1] - start);
                } else if (totalDurationSec > start) {
                    dur = Math.max(0.05f, totalDurationSec - start);
                }
                tokens.add(new RecognitionToken(tok, start, dur));
            }
        }
        return new RecognitionResult(text, List.copyOf(tokens));
    }
}
