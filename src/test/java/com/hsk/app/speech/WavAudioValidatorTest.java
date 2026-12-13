package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.speech.WavAudioValidator.ValidatedAudio;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WavAudioValidatorTest {

    private WavAudioValidator validator;

    @BeforeEach
    void setUp() {
        SpeechProperties props = new SpeechProperties();
        props.setMaxAudioBytes(1_572_864L);
        props.setMaxDurationSeconds(15);
        validator = new WavAudioValidator(props);
    }

    @Test
    void decodesValid16kMonoPcmWithExtraRiffChunk() throws Exception {
        byte[] wav = buildWav(16_000, 1, 16, 1, 8000, (i) -> (short) (Math.sin(2.0 * Math.PI * 220.0 * i / 16_000.0) * 12000), true);
        ValidatedAudio decoded = validator.validateAndDecode(wav);
        assertEquals(16_000, decoded.sampleRateHz());
        assertEquals(8000, decoded.samples().length);
        assertFalse(decoded.silent());
        assertTrue(decoded.warnings().isEmpty());
    }

    @Test
    void detectsSilenceAndClippingWarnings() throws Exception {
        byte[] silentWav = buildWav(16_000, 1, 16, 1, 4000, i -> (short) 0, false);
        ValidatedAudio silent = validator.validateAndDecode(silentWav);
        assertTrue(silent.silent());
        assertFalse(silent.warnings().isEmpty());

        byte[] clippedWav = buildWav(16_000, 1, 16, 1, 4000, i -> (i % 2 == 0) ? Short.MAX_VALUE : Short.MIN_VALUE, false);
        ValidatedAudio clipped = validator.validateAndDecode(clippedWav);
        assertFalse(clipped.silent());
        assertTrue(clipped.warnings().stream().anyMatch(w -> w.toLowerCase().contains("clipping")));
    }

    @Test
    void rejectsInvalidHeadersSampleRatesChannelsAndLengths() throws Exception {
        assertThrows(InvalidAudioException.class, () -> validator.validateAndDecode(new byte[10]));
        assertThrows(InvalidAudioException.class, () -> validator.validateAndDecode(
                buildWav(44_100, 1, 16, 1, 16_000, i -> (short) 500, false)));
        assertThrows(InvalidAudioException.class, () -> validator.validateAndDecode(
                buildWav(16_000, 2, 16, 1, 8000, i -> (short) 500, false)));
        assertThrows(InvalidAudioException.class, () -> validator.validateAndDecode(
                buildWav(16_000, 1, 16, 3, 8000, i -> (short) 500, false)));
        assertThrows(InvalidAudioException.class, () -> validator.validateAndDecode(
                buildWav(16_000, 1, 16, 1, 800, i -> (short) 500, false))); // 0.05s too short

        SpeechProperties tiny = new SpeechProperties();
        tiny.setMaxAudioBytes(1024);
        WavAudioValidator strictSize = new WavAudioValidator(tiny);
        assertThrows(InvalidAudioException.class, () -> strictSize.validateAndDecode(
                buildWav(16_000, 1, 16, 1, 4000, i -> (short) 500, false)));
    }

    private interface SampleGen {
        short at(int index);
    }

    private static byte[] buildWav(
            int sampleRate,
            int channels,
            int bitsPerSample,
            int audioFormat,
            int sampleCount,
            SampleGen gen,
            boolean includeExtraChunk) throws Exception {
        int dataBytes = sampleCount * channels * (bitsPerSample / 8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        hdr.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        int extraLen = includeExtraChunk ? 12 : 0;
        hdr.putInt(4 + 24 + extraLen + 8 + dataBytes);
        hdr.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        out.write(hdr.array());

        if (includeExtraChunk) {
            ByteBuffer junk = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
            junk.put("JUNK".getBytes(StandardCharsets.US_ASCII));
            junk.putInt(4);
            junk.putInt(0);
            out.write(junk.array());
        }

        ByteBuffer fmt = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        fmt.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        fmt.putInt(16);
        fmt.putShort((short) audioFormat);
        fmt.putShort((short) channels);
        fmt.putInt(sampleRate);
        fmt.putInt(sampleRate * channels * (bitsPerSample / 8));
        fmt.putShort((short) (channels * (bitsPerSample / 8)));
        fmt.putShort((short) bitsPerSample);
        out.write(fmt.array());

        ByteBuffer dataHdr = ByteBuffer.allocate(8 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        dataHdr.put("data".getBytes(StandardCharsets.US_ASCII));
        dataHdr.putInt(dataBytes);
        for (int i = 0; i < sampleCount * channels; i++) {
            dataHdr.putShort(gen.at(i));
        }
        out.write(dataHdr.array());
        return out.toByteArray();
    }
}
