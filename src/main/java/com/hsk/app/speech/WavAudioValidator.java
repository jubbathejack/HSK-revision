package com.hsk.app.speech;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Validates uploaded RIFF/WAVE audio payloads strictly as 16 kHz, mono, 16-bit signed PCM,
 * enforces duration and byte bounds, and computes signal quality diagnostics.
 */
@Component
public class WavAudioValidator {

    /**
     * Required input sample rate in Hertz.
     */
    public static final int REQUIRED_SAMPLE_RATE = 16_000;

    /**
     * Required channel count (mono).
     */
    private static final int REQUIRED_CHANNELS = 1;

    /**
     * Required PCM sample bit depth.
     */
    private static final int REQUIRED_BITS_PER_SAMPLE = 16;

    /**
     * Minimum accepted utterance duration in seconds.
     */
    private static final double MIN_DURATION_SECONDS = 0.15;

    /**
     * Minimum RIFF/WAVE header size in bytes.
     */
    private static final int MIN_HEADER_BYTES = 44;

    /**
     * RMS energy threshold below which audio is considered silent.
     */
    private static final double SILENT_RMS_THRESHOLD = 0.004;

    /**
     * RMS energy threshold below which a quiet-microphone warning is emitted.
     */
    private static final double QUIET_RMS_THRESHOLD = 0.015;

    /**
     * Fraction of near-full-scale samples above which a clipping warning is emitted.
     */
    private static final double CLIPPING_RATIO_THRESHOLD = 0.02;

    /**
     * Speech configuration properties defining byte and duration limits.
     */
    private final SpeechProperties properties;

    /**
     * Constructs the WAV validator.
     *
     * @param properties speech properties
     */
    public WavAudioValidator(SpeechProperties properties) {
        this.properties = properties;
    }

    /**
     * Parses, validates, and converts a raw RIFF/WAVE byte array into normalized float samples.
     *
     * @param wavBytes raw uploaded WAV bytes
     * @return validated normalized audio samples and signal diagnostics
     * @throws InvalidAudioException if header, format, size, or duration constraints fail
     */
    public ValidatedAudio validateAndDecode(byte[] wavBytes) {
        if (wavBytes == null || wavBytes.length < MIN_HEADER_BYTES) {
            throw new InvalidAudioException("Audio payload is empty or too short to be a valid WAV file.");
        }
        if (wavBytes.length > properties.getMaxAudioBytes()) {
            throw new InvalidAudioException("Audio payload exceeds maximum allowed size.");
        }
        if (!"RIFF".equals(ascii(wavBytes, 0, 4)) || !"WAVE".equals(ascii(wavBytes, 8, 4))) {
            throw new InvalidAudioException("Audio must be an uncompressed RIFF/WAVE file.");
        }

        ByteBuffer buf = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN);
        boolean foundFmt = false;
        boolean foundData = false;
        int audioFormat = 0;
        int channels = 0;
        int sampleRate = 0;
        int bitsPerSample = 0;
        int dataOffset = 0;
        int dataSize = 0;

        int pos = 12;
        while (pos + 8 <= wavBytes.length) {
            String chunkId = ascii(wavBytes, pos, 4);
            long chunkSizeLong = Integer.toUnsignedLong(buf.getInt(pos + 4));
            int chunkBodyStart = pos + 8;
            if (chunkSizeLong > wavBytes.length - chunkBodyStart) {
                throw new InvalidAudioException("Malformed WAV chunk length.");
            }
            int chunkSize = (int) chunkSizeLong;

            if ("fmt ".equals(chunkId)) {
                if (chunkSize < 16) {
                    throw new InvalidAudioException("Invalid WAV fmt chunk.");
                }
                audioFormat = Short.toUnsignedInt(buf.getShort(chunkBodyStart));
                channels = Short.toUnsignedInt(buf.getShort(chunkBodyStart + 2));
                sampleRate = buf.getInt(chunkBodyStart + 4);
                bitsPerSample = Short.toUnsignedInt(buf.getShort(chunkBodyStart + 14));
                foundFmt = true;
            } else if ("data".equals(chunkId)) {
                dataOffset = chunkBodyStart;
                dataSize = chunkSize;
                foundData = true;
                break;
            }

            int paddedSize = chunkSize + (chunkSize % 2);
            pos = chunkBodyStart + paddedSize;
        }

        if (!foundFmt || !foundData) {
            throw new InvalidAudioException("WAV file is missing required fmt or data chunks.");
        }
        if (audioFormat != 1) {
            throw new InvalidAudioException("WAV audio must use uncompressed PCM format (format code 1).");
        }
        if (channels != REQUIRED_CHANNELS) {
            throw new InvalidAudioException("WAV audio must be mono (1 channel).");
        }
        if (sampleRate != REQUIRED_SAMPLE_RATE) {
            throw new InvalidAudioException("WAV sample rate must be 16000 Hz.");
        }
        if (bitsPerSample != REQUIRED_BITS_PER_SAMPLE) {
            throw new InvalidAudioException("WAV audio must be 16-bit PCM.");
        }
        if (dataSize < 2 || (dataSize % 2) != 0) {
            throw new InvalidAudioException("WAV PCM data length is invalid.");
        }

        int sampleCount = dataSize / 2;
        double durationSeconds = (double) sampleCount / REQUIRED_SAMPLE_RATE;
        if (durationSeconds < MIN_DURATION_SECONDS) {
            throw new InvalidAudioException("Recording is too short (minimum 0.15 seconds).");
        }
        if (durationSeconds > properties.getMaxDurationSeconds()) {
            throw new InvalidAudioException("Recording exceeds maximum allowed duration of "
                    + properties.getMaxDurationSeconds() + " seconds.");
        }

        float[] samples = new float[sampleCount];
        double sumSquares = 0.0;
        int clippedSamples = 0;
        for (int i = 0; i < sampleCount; i++) {
            short pcm = buf.getShort(dataOffset + (i * 2));
            if (pcm == Short.MAX_VALUE || pcm == Short.MIN_VALUE) {
                clippedSamples++;
            }
            float norm = pcm / 32768.0f;
            samples[i] = norm;
            sumSquares += norm * norm;
        }

        double rms = Math.sqrt(sumSquares / sampleCount);
        double clippingRatio = (double) clippedSamples / sampleCount;
        boolean silent = rms < SILENT_RMS_THRESHOLD;

        List<String> warnings = new ArrayList<>();
        if (silent) {
            warnings.add("No speech detected (recording appears silent). Check your microphone.");
        } else if (rms < QUIET_RMS_THRESHOLD) {
            warnings.add("Input volume is quite low; speak closer to the microphone for better tone tracking.");
        }
        if (clippingRatio > CLIPPING_RATIO_THRESHOLD) {
            warnings.add("Audio is clipping; hold the device slightly farther away.");
        }

        return new ValidatedAudio(samples, sampleRate, durationSeconds, rms, silent, List.copyOf(warnings));
    }

    /**
     * Reads a fixed-length US-ASCII tag from a byte slice.
     *
     * @param bytes source buffer
     * @param offset starting byte index
     * @param len byte count
     * @return decoded ASCII string
     */
    private static String ascii(byte[] bytes, int offset, int len) {
        return new String(bytes, offset, len, StandardCharsets.US_ASCII);
    }

    /**
     * Decoded mono 16 kHz PCM samples paired with signal quality metrics.
     *
     * @param samples normalized PCM samples in {@code [-1.0, 1.0]}
     * @param sampleRateHz validated sample rate (16000)
     * @param durationSeconds utterance duration in seconds
     * @param rms root-mean-square signal amplitude
     * @param silent whether the signal falls below the silence gate
     * @param warnings human-readable audio quality warnings
     */
    public record ValidatedAudio(
            float[] samples,
            int sampleRateHz,
            double durationSeconds,
            double rms,
            boolean silent,
            List<String> warnings) {
    }
}
