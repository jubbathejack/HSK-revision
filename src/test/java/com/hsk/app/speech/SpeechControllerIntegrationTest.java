package com.hsk.app.speech;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
        "HSK_DB_PATH=/tmp/hsk-speech-integration-test.db"
})
class SpeechControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private SpeechRecognizer speechRecognizer;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-speech-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-speech-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-speech-integration-test.db-shm"));
    }

    @Test
    void speechCapabilitiesAndEvaluateEndpointWorkWithCsrfAndValidation() throws Exception {
        when(speechRecognizer.isAvailable()).thenReturn(true);
        when(speechRecognizer.getModelName()).thenReturn("stub/sense-voice-zh-int8");
        when(speechRecognizer.recognize(any(), anyInt())).thenReturn(new RecognitionResult(
                "你好",
                List.of(
                        new RecognitionToken("你", 0.0f, 0.5f),
                        new RecognitionToken("好", 0.5f, 0.5f))));

        mockMvc.perform(get("/api/speech/capabilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.modelLoaded").value(true))
                .andExpect(jsonPath("$.sampleRateHz").value(16000));

        MockMultipartFile validWav = new MockMultipartFile(
                "audio", "utterance.wav", "audio/wav", buildTwoToneWav());

        // Missing CSRF must be rejected
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(validWav)
                        .param("targetType", "entry")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo"))
                .andExpect(status().isForbidden());

        // Invalid WAV header must return 400 Bad Request
        MockMultipartFile invalidWav = new MockMultipartFile(
                "audio", "bad.wav", "audio/wav", new byte[]{1, 2, 3, 4});
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(invalidWav)
                        .param("targetType", "entry")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // Valid upload persists attempt and returns per-syllable tone & segmental evaluation
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(validWav)
                        .param("targetType", "entry")
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptId").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.recognizedText").value("你好"))
                .andExpect(jsonPath("$.recognizedPinyin").value("nǐ hǎo"))
                .andExpect(jsonPath("$.spokenExpectedPinyin").value("ní hǎo"))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.syllables.length()").value(2))
                .andExpect(jsonPath("$.syllables[0].pitchContour.length()").value(7));

        mockMvc.perform(get("/api/speech/tone-pairs/matrix"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cells.length()").value(16))
                .andExpect(jsonPath("$.totalPairSamples").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.cells[?(@.pairCode == '3+3')].sandhiPair")
                        .value(org.hamcrest.Matchers.hasItem(true)))
                .andExpect(jsonPath("$.cells[?(@.pairCode == '3+3')].sampleCount")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.greaterThanOrEqualTo(1))))
                .andExpect(jsonPath("$.sandhiStats[?(@.ruleKey == 'third_tone_sandhi')].sampleCount")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.greaterThanOrEqualTo(1))));
    }

    @Test
    void speakingSrsQuizProgressAndBackupWorkEndToEnd() throws Exception {
        when(speechRecognizer.isAvailable()).thenReturn(true);
        when(speechRecognizer.getModelName()).thenReturn("stub/sense-voice-zh-int8");

        // 1. Enroll HSK Level 2 speaking deck and fetch a speaking flashcard session
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"level":2,"cardType":"speaking"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(org.hamcrest.Matchers.greaterThan(0)));

        mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "2")
                        .param("cardType", "speaking")
                        .param("dueLimit", "10")
                        .param("newLimit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards[0].cardType").value("speaking"));

        // 2. Start a speaking practice quiz on HSK Level 2
        String startJson = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"level":2,"mode":"speaking","count":2,"focusWeak":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("speaking"))
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andExpect(jsonPath("$.questions[0].questionType").value("speaking"))
                .andReturn().getResponse().getContentAsString();

        JsonNode startNode = objectMapper.readTree(startJson);
        long sessionId = startNode.get("sessionId").asLong();
        JsonNode q1 = startNode.get("questions").get(0);
        JsonNode q2 = startNode.get("questions").get(1);
        long q1EntryId = q1.get("entryId").asLong();
        String q1Prompt = q1.get("promptText").asText();
        long q2EntryId = q2.get("entryId").asLong();
        String q2Prompt = q2.get("promptText").asText();

        // 3. Evaluate pronunciation for question 1 (passing mock) and record a failing attempt for question 2
        String q1ExpectedPinyin = q1.get("hintText").asText().split(" — ")[0];
        when(speechRecognizer.recognize(any(), anyInt())).thenReturn(new RecognitionResult(q1Prompt, List.of()));
        String eval1Json = mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(new MockMultipartFile("audio", "q1.wav", "audio/wav", buildTwoToneWav()))
                        .param("targetType", "quiz")
                        .param("entryId", String.valueOf(q1EntryId))
                        .param("expectedText", q1Prompt)
                        .param("expectedPinyin", q1ExpectedPinyin)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attemptId").value(org.hamcrest.Matchers.greaterThan(0)))
                .andReturn().getResponse().getContentAsString();
        JsonNode eval1 = objectMapper.readTree(eval1Json);
        long q1AttemptId = eval1.get("attemptId").asLong();
        boolean q1Passed = eval1.get("passed").asBoolean();

        String q2ExpectedPinyin = q2.get("hintText").asText().split(" — ")[0];
        when(speechRecognizer.recognize(any(), anyInt())).thenReturn(new RecognitionResult("", List.of()));
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(new MockMultipartFile("audio", "q2.wav", "audio/wav", buildTwoToneWav()))
                        .param("targetType", "quiz")
                        .param("entryId", String.valueOf(q2EntryId))
                        .param("expectedText", q2Prompt)
                        .param("expectedPinyin", q2ExpectedPinyin)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false));

        // 4. Submit speaking quiz answers (q1 uses persisted attemptId; q2 tests mismatched attemptId rejection)
        String submitPayload = objectMapper.writeValueAsString(objectMapper.createObjectNode()
                .put("sessionId", sessionId)
                .set("answers", objectMapper.createArrayNode()
                        .add(objectMapper.createObjectNode()
                                .put("entryId", q1EntryId)
                                .put("questionType", "speaking")
                                .put("promptText", q1Prompt)
                                .put("submittedAnswer", "speaking")
                                .put("speechAttemptId", q1AttemptId))
                        .add(objectMapper.createObjectNode()
                                .put("entryId", q2EntryId)
                                .put("questionType", "speaking")
                                .put("promptText", q2Prompt)
                                .put("submittedAnswer", "speaking")
                                .put("speechAttemptId", q1AttemptId))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(2))
                .andExpect(jsonPath("$.results[0].correct").value(q1Passed))
                .andExpect(jsonPath("$.results[1].correct").value(false))
                .andExpect(jsonPath("$.results[1].submittedAnswer").value("(speech attempt already used)"));

        // 5. Verify Progress summary reflects speech attempts, streak, and weak item speechFails
        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.speechAttempts").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)))
                .andExpect(jsonPath("$.currentStreakDays").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.weakItems[?(@.entryId == " + q2EntryId + ")].speechFails")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.greaterThanOrEqualTo(1))));

        // 6. Export backup, verify speechAttempts present, test idempotent re-import, synthetic restore & v1 compat
        String backupJson = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andExpect(jsonPath("$.speechAttempts.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)))
                .andReturn().getResponse().getContentAsString();

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSpeechAttempts").value(0));

        ObjectNode backupNode = (ObjectNode) objectMapper.readTree(backupJson);
        ObjectNode clonedSpeech = ((ObjectNode) backupNode.get("speechAttempts").get(0)).deepCopy();
        clonedSpeech.put("attemptedAt", "2026-12-01T12:34:56Z");
        backupNode.withArrayProperty("speechAttempts").removeAll().add(clonedSpeech);
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(backupNode)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSpeechAttempts").value(1));

        // Legacy v1 backup without speechAttempts field must remain accepted
        ObjectNode legacyPayload = (ObjectNode) objectMapper.readTree(backupJson);
        legacyPayload.remove("speechAttempts");
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(legacyPayload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSpeechAttempts").value(0));
    }

    private static byte[] buildTwoToneWav() {
        int sampleCount = 16_000;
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
            double f0;
            if (i < 8000) {
                double t = i / 7999.0;
                f0 = 165.0 + 95.0 * t; // rising T2 sandhi
            } else {
                double t = (i - 8000) / 7999.0;
                double d = (t - 0.55) / 0.55;
                f0 = 110.0 + 55.0 * d * d; // dipping T3
            }
            phase += 2.0 * Math.PI * f0 / 16_000.0;
            double sig = 0.35 * (0.6 * Math.sin(phase) + 0.3 * Math.sin(2.0 * phase));
            buf.putShort((short) (sig * 32767.0));
        }
        return buf.array();
    }
}
