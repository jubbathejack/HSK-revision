package com.hsk.app.speech;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-tone-ref-integration-test.db"
})
class ToneReferenceIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private SpeechRecognizer speechRecognizer;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-tone-ref-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-tone-ref-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-tone-ref-integration-test.db-shm"));
    }

    @Test
    void nativeReferenceSubmissionCalibrationToggleBackupAndDeleteWorkEndToEnd() throws Exception {
        when(speechRecognizer.isAvailable()).thenReturn(true);
        when(speechRecognizer.getModelName()).thenReturn("stub/sense-voice-zh-int8");
        when(speechRecognizer.recognize(any(), anyInt())).thenReturn(new RecognitionResult(
                "你好",
                List.of(
                        new RecognitionToken("你", 0.0f, 0.5f),
                        new RecognitionToken("好", 0.5f, 0.5f))));

        // 1. Initial summary is empty and includes recommended calibration phrases
        mockMvc.perform(get("/api/speech/references"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReferences").value(0))
                .andExpect(jsonPath("$.enabledReferences").value(0))
                .andExpect(jsonPath("$.recommendedPhrases.length()").value(org.hamcrest.Matchers.greaterThan(0)));

        byte[] connectedWav = buildConnectedTone2AndTone3Wav();
        MockMultipartFile refFile = new MockMultipartFile("audio", "partner.wav", "audio/wav", connectedWav);

        // 2. CSRF protection must reject unauthenticated POST without CSRF token
        mockMvc.perform(multipart("/api/speech/references")
                        .file(refFile)
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo"))
                .andExpect(status().isForbidden());

        // 3. Silent WAV must be rejected with 400 Bad Request
        MockMultipartFile silentFile = new MockMultipartFile(
                "audio", "silent.wav", "audio/wav", buildSilentWav());
        mockMvc.perform(multipart("/api/speech/references")
                        .file(silentFile)
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // 4. Uncalibrated evaluation initially misses the connected-speech Tone 2
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(new MockMultipartFile("audio", "attempt.wav", "audio/wav", connectedWav))
                        .param("targetType", "phrase")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.referenceCalibrationUsed").value(false))
                .andExpect(jsonPath("$.syllables[0].toneCorrect").value(false));

        // 5. Submit native speaker reference recording
        String createdJson = mockMvc.perform(multipart("/api/speech/references")
                        .file(refFile)
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .param("speakerLabel", "Partner")
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.speakerLabel").value("Partner"))
                .andExpect(jsonPath("$.expectedText").value("你好"))
                .andExpect(jsonPath("$.spokenExpectedPinyin").value("ní hǎo"))
                .andExpect(jsonPath("$.voicedSyllableCount").value(2))
                .andExpect(jsonPath("$.baselineMissedTones").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.hasAudio").value(true))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.syllables.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        long refId = objectMapper.readTree(createdJson).get("id").asLong();

        // 6. Capabilities reports activeReferenceCount == 1 and stored audio streams cleanly
        mockMvc.perform(get("/api/speech/capabilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeReferenceCount").value(1));

        mockMvc.perform(get("/api/speech/references/" + refId + "/audio"))
                .andExpect(status().isOk())
                .andExpect(content().contentType("audio/wav"))
                .andExpect(content().bytes(connectedWav));

        byte[] first16 = java.util.Arrays.copyOfRange(connectedWav, 0, 16);
        mockMvc.perform(get("/api/speech/references/" + refId + "/audio")
                        .header("Range", "bytes=0-15"))
                .andExpect(status().isPartialContent())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Range", "bytes 0-15/" + connectedWav.length))
                .andExpect(content().bytes(first16));

        // 7. Re-evaluating the same phrase now uses phrase calibration and passes
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(new MockMultipartFile("audio", "attempt2.wav", "audio/wav", connectedWav))
                        .param("targetType", "phrase")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.referenceCalibrationUsed").value(true))
                .andExpect(jsonPath("$.referenceCalibrationMode").value("phrase"))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.syllables[0].toneCorrect").value(true))
                .andExpect(jsonPath("$.syllables[0].toneReferenceSource").value("phrase"))
                .andExpect(jsonPath("$.syllables[0].referencePitchContour.length()").value(7));

        // 8. Pausing the reference disables calibration immediately
        mockMvc.perform(patch("/api/speech/references/" + refId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        mockMvc.perform(get("/api/speech/capabilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeReferenceCount").value(0));

        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(new MockMultipartFile("audio", "attempt3.wav", "audio/wav", connectedWav))
                        .param("targetType", "phrase")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.referenceCalibrationUsed").value(false));

        // 9. Re-enable and verify portable backup export/import (idempotent, new timestamp, legacy compat)
        mockMvc.perform(patch("/api/speech/references/" + refId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        String backupJson = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.toneReferences.length()").value(1))
                .andExpect(jsonPath("$.toneReferences[0].syllables.length()").value(2))
                .andReturn().getResponse().getContentAsString();

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedToneReferences").value(0));

        ObjectNode backupNode = (ObjectNode) objectMapper.readTree(backupJson);
        ObjectNode clonedRef = ((ObjectNode) backupNode.get("toneReferences").get(0)).deepCopy();
        clonedRef.put("createdAt", "2026-12-02T09:15:00Z");
        backupNode.withArrayProperty("toneReferences").removeAll().add(clonedRef);
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(backupNode)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedToneReferences").value(1));

        ObjectNode legacyBackup = (ObjectNode) objectMapper.readTree(backupJson);
        legacyBackup.remove("toneReferences");
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(legacyBackup)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedToneReferences").value(0));

        // 10. Delete original reference cleanly
        mockMvc.perform(delete("/api/speech/references/" + refId)
                        .with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/speech/references/" + refId + "/audio"))
                .andExpect(status().isNotFound());
    }

    private static byte[] buildConnectedTone2AndTone3Wav() {
        return buildPcmWav(16_000, i -> {
            if (i < 8000) {
                double t = i / 7999.0;
                return t < 0.30
                        ? 160.0 - 16.0 * (t / 0.30)
                        : 144.0 + 34.0 * ((t - 0.30) / 0.70);
            }
            double t = (i - 8000) / 7999.0;
            return 140.0 + 115.0 * Math.abs((2.0 * t) - 1.0);
        });
    }

    private static byte[] buildSilentWav() {
        return buildPcmWav(16_000, null);
    }

    private static byte[] buildPcmWav(int sampleCount, java.util.function.IntToDoubleFunction f0BySample) {
        int dataBytes = sampleCount * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) 1);
        buf.putInt(16_000);
        buf.putInt(32_000);
        buf.putShort((short) 2);
        buf.putShort((short) 16);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);

        double phase = 0.0;
        for (int i = 0; i < sampleCount; i++) {
            if (f0BySample == null) {
                buf.putShort((short) 0);
            } else {
                double f0 = f0BySample.applyAsDouble(i);
                phase += 2.0 * Math.PI * f0 / 16_000.0;
                double sig = 0.35 * (0.6 * Math.sin(phase) + 0.3 * Math.sin(2.0 * phase));
                buf.putShort((short) (sig * 32767.0));
            }
        }
        return buf.array();
    }
}
