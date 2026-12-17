package com.hsk.app.profile;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hsk.app.speech.SpeechModels.RecognitionResult;
import com.hsk.app.speech.SpeechModels.RecognitionToken;
import com.hsk.app.speech.SpeechRecognizer;
import jakarta.servlet.http.Cookie;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-profile-integration-test.db"
})
class ProfileIsolationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private SpeechRecognizer speechRecognizer;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-profile-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-profile-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-profile-integration-test.db-shm"));
    }

    @Test
    void profilesCrudSelectionPriorityAndExternalUserAutoCreationWorkWithoutAuth() throws Exception {
        // Default profile exists initially; deleting last remaining profile fails with 400
        mockMvc.perform(get("/api/profiles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProfileId").value(1))
                .andExpect(jsonPath("$.currentProfileId").value(1))
                .andExpect(jsonPath("$.resolutionSource").value("default"))
                .andExpect(jsonPath("$.fromHeader").value(false))
                .andExpect(jsonPath("$.profiles[0].name").value("Default"));

        mockMvc.perform(delete("/api/profiles/1").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        // Create a second profile without any auth
        MvcResult createRes = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Ming",
                                "avatarColor", "#2d6a4f"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Ming"))
                .andExpect(jsonPath("$.avatarColor").value("#2d6a4f"))
                .andReturn();
        long mingId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // Duplicate name rejected with 409
        mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "ming"))))
                .andExpect(status().isConflict());

        // Update name and color
        mockMvc.perform(put("/api/profiles/" + mingId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Xiao Ming",
                                "avatarColor", "#1d5f8a"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Xiao Ming"))
                .andExpect(jsonPath("$.avatarColor").value("#1d5f8a"));

        // Select profile sets persistent cookie
        mockMvc.perform(post("/api/profiles/" + mingId + "/select").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("hsk_profile_id=" + mingId)))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Path=/")));

        // Resolution priority: cookie works
        mockMvc.perform(get("/api/profiles")
                        .cookie(new Cookie("hsk_profile_id", Long.toString(mingId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProfileId").value(mingId))
                .andExpect(jsonPath("$.resolutionSource").value("cookie"))
                .andExpect(jsonPath("$.fromHeader").value(false));

        // Resolution priority: X-Profile-Id overrides cookie and external user
        mockMvc.perform(get("/api/profiles")
                        .header("X-Profile-Id", "1")
                        .cookie(new Cookie("hsk_profile_id", Long.toString(mingId)))
                        .header("X-Forwarded-User", "proxy_alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProfileId").value(1))
                .andExpect(jsonPath("$.resolutionSource").value("header"))
                .andExpect(jsonPath("$.fromHeader").value(true));

        // External user auto-creation via X-Forwarded-User and stability across calls
        MvcResult extRes1 = mockMvc.perform(get("/api/profiles")
                        .header("X-Forwarded-User", "proxy_alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolutionSource").value("external_user"))
                .andExpect(jsonPath("$.fromHeader").value(true))
                .andReturn();
        long extId1 = objectMapper.readTree(extRes1.getResponse().getContentAsString())
                .get("activeProfileId").asLong();
        assertTrue(extId1 > mingId);

        // Same external user via Remote-User resolves to exact same profile ID
        mockMvc.perform(get("/api/profiles")
                        .header("Remote-User", "proxy_alice"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProfileId").value(extId1));

        // Clean up extra profiles created in this test
        mockMvc.perform(delete("/api/profiles/" + extId1).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(delete("/api/profiles/" + mingId).with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    void twoProfilesHaveCompletelyIsolatedLearnerDataAndBackups() throws Exception {
        when(speechRecognizer.isAvailable()).thenReturn(true);
        when(speechRecognizer.getModelName()).thenReturn("stub/sense-voice-zh-int8");
        when(speechRecognizer.recognize(any(), anyInt())).thenReturn(new RecognitionResult(
                "你好",
                List.of(
                        new RecognitionToken("你", 0.0f, 0.5f),
                        new RecognitionToken("好", 0.5f, 0.5f))));

        long profileA = createProfile("Learner A", "#b53a2d");
        long profileB = createProfile("Learner B", "#2d6a4f");
        try {
        // 1. Dictionary lookup for an HSK 1 word ("你好")
        MvcResult dictRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "你好")
                        .param("level", "1")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode entryNode = objectMapper.readTree(dictRes.getResponse().getContentAsString())
                .get("hskResults").get(0);
        long entryId = entryNode.get("id").asLong();
        assertFalse(entryNode.get("enrolledInSrs").asBoolean());

        // 2. Profile A enrolls entry and reviews it
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "cardType", "recognition"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(1));

        MvcResult sessionA = mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "1")
                        .param("cardType", "recognition")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEnrolledCount").value(1))
                .andReturn();
        long cardIdA = objectMapper.readTree(sessionA.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", cardIdA,
                                "rating", 4,
                                "responseTimeMs", 1200))))
                .andExpect(status().isOk());

        // Profile B cannot review Profile A's card ID
        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", cardIdA,
                                "rating", 4,
                                "responseTimeMs", 1000))))
                .andExpect(status().isNotFound());

        // Dictionary enrolledInSrs and Reader srsStatus reflect profile-specific SRS state
        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "你好")
                        .param("level", "1")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].enrolledInSrs").value(true));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "你好")
                        .param("level", "1")
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].enrolledInSrs").value(false));

        mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "你好"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokens[0].srsStatus").value("learning"));

        mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "你好"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokens[0].srsStatus").value("unseen"));

        // 3. Handwriting attempt for Profile A
        MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                        .param("char", "一")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode medians = objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians");
        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "character", "一",
                                "mode", "freehand",
                                "strokes", objectMapper.treeToValue(medians, List.class)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true));

        // 4. Lesson progress for Profile A
        MvcResult lessonsRes = mockMvc.perform(get("/api/lessons")
                        .param("level", "2")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andReturn();
        long lessonId = objectMapper.readTree(lessonsRes.getResponse().getContentAsString())
                .get("lessons").get(0).get("id").asLong();

        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentStep", 2,
                                "vocabReviewed", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"));

        // Profile B still sees not_started for that lesson
        mockMvc.perform(get("/api/lessons/" + lessonId)
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.status").value("not_started"));

        // 5. Quiz session for Profile A; Profile B cannot submit Profile A's session
        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 2,
                                "mode", "hanzi_to_meaning",
                                "count", 1,
                                "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode quizNode = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        long sessionIdA = quizNode.get("sessionId").asLong();
        JsonNode q0 = quizNode.get("questions").get(0);
        String submitPayload = objectMapper.writeValueAsString(Map.of(
                "sessionId", sessionIdA,
                "answers", List.of(Map.of(
                        "entryId", q0.get("entryId").asLong(),
                        "questionType", q0.get("questionType").asString(),
                        "promptText", q0.get("promptText").asString(),
                        "submittedAnswer", q0.get("options").get(0).asString()))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitPayload))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitPayload))
                .andExpect(status().isOk());

        // 6. Speech attempt and tone reference for Profile A
        MockMultipartFile wavFile = new MockMultipartFile(
                "audio", "utterance.wav", "audio/wav", buildTwoToneWav());
        mockMvc.perform(multipart("/api/speech/evaluate")
                        .file(wavFile)
                        .param("targetType", "entry")
                        .param("entryId", Long.toString(entryId))
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .header("X-Profile-Id", Long.toString(profileA))
                        .with(csrf()))
                .andExpect(status().isOk());

        MvcResult refRes = mockMvc.perform(multipart("/api/speech/references")
                        .file(wavFile)
                        .param("expectedText", "你好")
                        .param("expectedPinyin", "nǐ hǎo")
                        .param("speakerLabel", "Teacher A")
                        .header("X-Profile-Id", Long.toString(profileA))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andReturn();
        long refIdA = objectMapper.readTree(refRes.getResponse().getContentAsString()).get("id").asLong();

        // Profile B sees zero speech attempts, empty tone-pair matrix, and zero tone references
        mockMvc.perform(get("/api/speech/references")
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReferences").value(0));

        mockMvc.perform(delete("/api/speech/references/" + refIdA)
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/speech/tone-pairs/matrix")
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAttemptsAnalyzed").value(0));

        mockMvc.perform(get("/api/speech/tone-pairs/matrix")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAttemptsAnalyzed").value(1));

        // 7. Progress summaries are completely isolated
        mockMvc.perform(get("/api/progress/summary")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReviews").value(1))
                .andExpect(jsonPath("$.handwritingAttempts").value(1))
                .andExpect(jsonPath("$.completedQuizzes").value(1))
                .andExpect(jsonPath("$.inProgressLessons").value(1))
                .andExpect(jsonPath("$.speechAttempts").value(1));

        mockMvc.perform(get("/api/progress/summary")
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReviews").value(0))
                .andExpect(jsonPath("$.handwritingAttempts").value(0))
                .andExpect(jsonPath("$.completedQuizzes").value(0))
                .andExpect(jsonPath("$.inProgressLessons").value(0))
                .andExpect(jsonPath("$.speechAttempts").value(0));

        // 8. Export from Profile A and import into Profile B
        MvcResult exportA = mockMvc.perform(get("/api/progress/export")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andReturn();
        String backupAJson = exportA.getResponse().getContentAsString();
        JsonNode backupANode = objectMapper.readTree(backupAJson);
        assertEquals(1, backupANode.get("srsCards").size());
        assertEquals(1, backupANode.get("handwritingAttempts").size());
        assertEquals(1, backupANode.get("lessonProgress").size());
        assertEquals(1, backupANode.get("speechAttempts").size());
        assertEquals(1, backupANode.get("toneReferences").size());

        MvcResult exportB = mockMvc.perform(get("/api/progress/export")
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode backupBNode = objectMapper.readTree(exportB.getResponse().getContentAsString());
        assertEquals(0, backupBNode.get("srsCards").size());
        assertEquals(0, backupBNode.get("handwritingAttempts").size());
        assertEquals(0, backupBNode.get("lessonProgress").size());
        assertEquals(0, backupBNode.get("speechAttempts").size());
        assertEquals(0, backupBNode.get("toneReferences").size());

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupAJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(1))
                .andExpect(jsonPath("$.importedHandwritingAttempts").value(1))
                .andExpect(jsonPath("$.importedLessons").value(1))
                .andExpect(jsonPath("$.importedSpeechAttempts").value(1))
                .andExpect(jsonPath("$.importedToneReferences").value(1));

        // 9. Delete Profile B and verify Profile A's data remains untouched
        mockMvc.perform(delete("/api/profiles/" + profileB)
                        .with(csrf())
                        .header("X-Profile-Id", Long.toString(profileB)))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("hsk_profile_id=1")));

        mockMvc.perform(get("/api/progress/summary")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReviews").value(1))
                .andExpect(jsonPath("$.handwritingAttempts").value(1))
                .andExpect(jsonPath("$.completedQuizzes").value(1))
                .andExpect(jsonPath("$.inProgressLessons").value(1))
                .andExpect(jsonPath("$.speechAttempts").value(1));

        mockMvc.perform(get("/api/speech/references")
                        .header("X-Profile-Id", Long.toString(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReferences").value(1));

        assertNotNull(backupAJson);
        } finally {
            mockMvc.perform(delete("/api/profiles/" + profileB).with(csrf()));
            mockMvc.perform(delete("/api/profiles/" + profileA).with(csrf()));
        }
    }

    private long createProfile(String name, String color) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name,
                                "avatarColor", color))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private byte[] buildTwoToneWav() {
        int sampleRate = 16000;
        int totalSamples = sampleRate;
        short[] pcm = new short[totalSamples];
        double phase = 0.0;
        for (int i = 0; i < totalSamples; i++) {
            double t = (double) i / totalSamples;
            double freq;
            if (t < 0.5) {
                double local = t / 0.5;
                freq = 160.0 + 70.0 * local;
            } else {
                double local = (t - 0.5) / 0.5;
                freq = 175.0 - 50.0 * Math.sin(Math.PI * local);
            }
            phase += 2.0 * Math.PI * freq / sampleRate;
            pcm[i] = (short) (Math.sin(phase) * 12000.0);
        }
        int dataBytes = pcm.length * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) 1);
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * 2);
        buf.putShort((short) 2);
        buf.putShort((short) 16);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);
        for (short s : pcm) {
            buf.putShort(s);
        }
        return buf.array();
    }
}
