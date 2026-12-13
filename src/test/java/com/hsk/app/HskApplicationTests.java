package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-integration-test.db"
})
class HskApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void cleanTestDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db-shm"));
    }

    @Test
    void healthAndStaticAssetsServeOfflineWithSecurityHeaders() throws Exception {
        mockMvc.perform(get("/api/health")
                        .header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("media-src 'self' blob:")))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("worker-src 'self'")))
                .andExpect(header().string("Permissions-Policy", "microphone=(self)"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/lessons.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/audio.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/speech.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/pcm-worklet.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/styles.css"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("LXGW WenKai GB")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Noto Sans CJK SC")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        byte[] woff2Bytes = mockMvc.perform(get("/fonts/LXGWWenKaiGB-Regular.woff2"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertArrayEquals(new byte[]{'w', 'O', 'F', '2'}, Arrays.copyOf(woff2Bytes, 4));
    }

    @Test
    void mutatingEndpointsEnforceCsrf() throws Exception {
        mockMvc.perform(post("/api/flashcards/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"cardType\":\"recognition\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/lessons/1/progress")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentStep\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void dictionaryCountsAndSearchMatchAllThreePdfs() throws Exception {
        mockMvc.perform(get("/api/dictionary/search").param("level", "1").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(300));

        mockMvc.perform(get("/api/dictionary/search").param("level", "2").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(200));

        mockMvc.perform(get("/api/dictionary/search").param("level", "3").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(500));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "fanguan")
                        .param("includeCedict", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].simplified").value("饭馆"))
                .andExpect(jsonPath("$.hskResults[0].readings[0].pinyinTone").value("fàn guǎn"));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "hello\"OR*")
                        .param("includeCedict", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults").isArray());
    }

    @Test
    void phrasesAndWordLookupWorkOffline() throws Exception {
        mockMvc.perform(get("/api/phrases").param("level", "1").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(100)))
                .andExpect(jsonPath("$.phrases.length()").value(5));

        mockMvc.perform(get("/api/dictionary/lookup").param("word", "你好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskMatches[0].simplified").value("你好"))
                .andExpect(jsonPath("$.characters.length()").value(2));
    }

    @Test
    void handwritingStrictOrderAndPersistenceWorkEndToEnd() throws Exception {
        MvcResult charRes = mockMvc.perform(get("/api/handwriting/character").param("char", "十"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strokeCount").value(2))
                .andReturn();

        JsonNode charJson = objectMapper.readTree(charRes.getResponse().getContentAsString());
        JsonNode medians = charJson.get("medians");

        // Build valid ordered submission directly from canonical medians
        String validBody = objectMapper.writeValueAsString(java.util.Map.of(
                "character", "十",
                "mode", "freehand",
                "strokes", medians));

        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.orderMatched").value(true));

        // Reverse stroke order: stroke 1 before stroke 0 -> must fail
        String reversedBody = objectMapper.writeValueAsString(java.util.Map.of(
                "character", "十",
                "mode", "freehand",
                "strokes", java.util.List.of(medians.get(1), medians.get(0))));

        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reversedBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.orderMatched").value(false));
    }

    @Test
    void flashcardsPracticeAndProgressBackupWorkEndToEnd() throws Exception {
        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "1")
                        .param("newLimit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(5))
                .andReturn();

        long cardId = objectMapper.readTree(sessionRes.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + cardId + ",\"rating\":3,\"responseTimeMs\":1200}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(1));

        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"mode\":\"hanzi_to_meaning\",\"count\":3,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andReturn();

        JsonNode quizJson = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        long quizSessionId = quizJson.get("sessionId").asLong();
        JsonNode q0 = quizJson.get("questions").get(0);

        String submitBody = objectMapper.writeValueAsString(java.util.Map.of(
                "sessionId", quizSessionId,
                "answers", java.util.List.of(java.util.Map.of(
                        "entryId", q0.get("entryId").asLong(),
                        "questionType", q0.get("questionType").asString(),
                        "promptText", q0.get("promptText").asString(),
                        "submittedAnswer", q0.get("options").get(0).asString()))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(1));

        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.levelMastery.length()").value(3))
                .andExpect(jsonPath("$.totalReviews").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        MvcResult backupRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andReturn();

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupRes.getResponse().getContentAsString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    void lessonsEndToEndFlow() throws Exception {
        mockMvc.perform(get("/api/lessons"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(50))
                .andExpect(jsonPath("$.completedLessons").value(0))
                .andExpect(jsonPath("$.nextRecommendedLessonId").isNumber());

        mockMvc.perform(get("/api/lessons").param("level", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(15));

        MvcResult l2Res = mockMvc.perform(get("/api/lessons").param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(10))
                .andReturn();

        mockMvc.perform(get("/api/lessons").param("level", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(25));

        mockMvc.perform(get("/api/lessons/99999"))
                .andExpect(status().isNotFound());

        JsonNode l2Json = objectMapper.readTree(l2Res.getResponse().getContentAsString());
        long lessonId = l2Json.get("lessons").get(0).get("id").asLong();
        String lessonSlug = l2Json.get("lessons").get(0).get("slug").asString();
        long otherLessonId = l2Json.get("lessons").get(1).get("id").asLong();

        MvcResult detailRes = mockMvc.perform(get("/api/lessons/" + lessonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectives.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.grammarNotes.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.entries.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.characters.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.phrases.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.progress.status").value("not_started"))
                .andReturn();

        JsonNode detailJson = objectMapper.readTree(detailRes.getResponse().getContentAsString());
        String firstChar = detailJson.get("characters").get(0).get("character").asString();

        Map<Long, JsonNode> entryById = new HashMap<>();
        for (JsonNode entry : detailJson.get("entries")) {
            entryById.put(entry.get("id").asLong(), entry);
        }

        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentStep", 2,
                                "vocabReviewed", true,
                                "grammarReviewed", true,
                                "passedHandwritingChar", firstChar))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"))
                .andExpect(jsonPath("$.currentStep").value(2))
                .andExpect(jsonPath("$.vocabReviewed").value(true))
                .andExpect(jsonPath("$.grammarReviewed").value(true))
                .andExpect(jsonPath("$.handwritingPassedChars[0]").value(firstChar));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "passedHandwritingChar", "龙"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handwritingPassedChars.length()").value(1));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/enroll-srs")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"recall\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(org.hamcrest.Matchers.greaterThan(0)));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/enroll-srs")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"recall\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(0));

        MvcResult failQuizStart = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("lesson_checkpoint"))
                .andExpect(jsonPath("$.questions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andReturn();

        JsonNode failQuizJson = objectMapper.readTree(failQuizStart.getResponse().getContentAsString());
        long failSessionId = failQuizJson.get("sessionId").asLong();
        for (JsonNode q : failQuizJson.get("questions")) {
            assertTrue(entryById.containsKey(q.get("entryId").asLong()));
        }

        JsonNode fq0 = failQuizJson.get("questions").get(0);
        String wrongSubmit = objectMapper.writeValueAsString(Map.of(
                "sessionId", failSessionId,
                "answers", List.of(Map.of(
                        "entryId", fq0.get("entryId").asLong(),
                        "questionType", fq0.get("questionType").asString(),
                        "promptText", fq0.get("promptText").asString(),
                        "submittedAnswer", "__wrong_answer__"))));

        mockMvc.perform(post("/api/lessons/" + otherLessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongSubmit))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongSubmit))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passedCheckpoint").value(false))
                .andExpect(jsonPath("$.updatedProgress.status").value("in_progress"))
                .andExpect(jsonPath("$.updatedProgress.attemptsCount").value(1));

        MvcResult passQuizStart = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode passQuizJson = objectMapper.readTree(passQuizStart.getResponse().getContentAsString());
        long passSessionId = passQuizJson.get("sessionId").asLong();

        List<Map<String, Object>> correctAnswers = new ArrayList<>();
        for (JsonNode q : passQuizJson.get("questions")) {
            long eid = q.get("entryId").asLong();
            String qType = q.get("questionType").asString();
            JsonNode entry = entryById.get(eid);
            JsonNode primary = entry.get("readings").get(0);

            Map<String, Object> ans = new HashMap<>();
            ans.put("entryId", eid);
            ans.put("questionType", qType);
            ans.put("promptText", q.get("promptText").asString());

            if ("handwriting".equals(qType)) {
                String targetChar = q.get("targetCharacter").asString();
                MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                                .param("char", targetChar))
                        .andExpect(status().isOk())
                        .andReturn();
                JsonNode medians = objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians");
                ans.put("submittedAnswer", "handwriting");
                ans.put("targetCharacter", targetChar);
                ans.put("strokes", medians);
            } else {
                String expected = switch (qType) {
                    case "meaning_to_hanzi", "cloze" -> entry.get("simplified").asString();
                    case "tone" -> primary.get("pinyinTone").asString();
                    default -> primary.get("definition").asString();
                };
                ans.put("submittedAnswer", expected);
            }
            correctAnswers.add(ans);
        }

        mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", passSessionId,
                                "answers", correctAnswers))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passedCheckpoint").value(true))
                .andExpect(jsonPath("$.quizResult.score").value(1.0))
                .andExpect(jsonPath("$.updatedProgress.status").value("completed"))
                .andExpect(jsonPath("$.updatedProgress.completedAt").isNotEmpty());

        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(50))
                .andExpect(jsonPath("$.completedLessons").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.lessonProgressByLevel.length()").value(3));

        MvcResult exportRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessonProgress.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andReturn();
        JsonNode exportJson = objectMapper.readTree(exportRes.getResponse().getContentAsString());
        boolean foundLessonSlug = false;
        for (JsonNode lp : exportJson.get("lessonProgress")) {
            if (lessonSlug.equals(lp.get("slug").asString())) {
                assertEquals("completed", lp.get("status").asString());
                foundLessonSlug = true;
            }
        }
        assertTrue(foundLessonSlug);
        assertFalse(exportJson.get("exportedAt").asString().isBlank());

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportRes.getResponse().getContentAsString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedLessons").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        String legacyV1Backup = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "exportedAt", "2026-12-13T10:00:00Z",
                "srsCards", List.of(),
                "handwritingAttempts", List.of()));
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyV1Backup))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedLessons").value(0));
    }

    @Test
    void audioClipsAndListeningModeWorkEndToEnd() throws Exception {
        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        mockMvc.perform(get("/api/audio/invalid!key"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/audio/rd_0000000000000000"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"listening\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(200));

        if (!Files.isRegularFile(Path.of("data/audio/audio-manifest.json"))) {
            return;
        }

        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClips").value(2841))
                .andExpect(jsonPath("$.readingClips").value(1009))
                .andExpect(jsonPath("$.phraseClips").value(1768))
                .andExpect(jsonPath("$.grammarClips").value(64));

        MvcResult searchRes = mockMvc.perform(get("/api/dictionary/search").param("q", "你好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].readings[0].audioClipKey").isNotEmpty())
                .andReturn();
        JsonNode entry0 = objectMapper.readTree(searchRes.getResponse().getContentAsString())
                .get("hskResults").get(0);
        String clipKey = entry0.get("readings").get(0).get("audioClipKey").asString();

        mockMvc.perform(get("/api/dictionary/entries/" + entry0.get("id").asLong()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioUrl").value("/api/audio/" + clipKey));

        mockMvc.perform(get("/api/audio/" + clipKey))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "audio/mpeg"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")));

        byte[] rangeBytes = mockMvc.perform(get("/api/audio/" + clipKey)
                        .header("Range", "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().exists("Content-Range"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertEquals(512, rangeBytes.length);

        mockMvc.perform(get("/api/phrases").param("level", "1").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phrases[0].audioClipKey").isNotEmpty());

        mockMvc.perform(get("/api/lessons/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].readings[0].audioClipKey").isNotEmpty())
                .andExpect(jsonPath("$.phrases[0].audioClipKey").isNotEmpty())
                .andExpect(jsonPath("$.grammarNotes[0].examples[0].audioClipKey").isNotEmpty());

        mockMvc.perform(get("/api/handwriting/character").param("char", "十"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioClipKey").isNotEmpty());

        mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "2")
                        .param("cardType", "listening")
                        .param("newLimit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andExpect(jsonPath("$.cards[0].readings[0].audioClipKey").isNotEmpty());

        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"listening\",\"count\":3,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andExpect(jsonPath("$.questions[0].questionType").value("listening"))
                .andExpect(jsonPath("$.questions[0].audioClipKey").isNotEmpty())
                .andReturn();

        JsonNode quizJson = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        JsonNode q0 = quizJson.get("questions").get(0);
        String submitBody = objectMapper.writeValueAsString(Map.of(
                "sessionId", quizJson.get("sessionId").asLong(),
                "answers", List.of(Map.of(
                        "entryId", q0.get("entryId").asLong(),
                        "questionType", "listening",
                        "promptText", q0.get("promptText").asString(),
                        "submittedAnswer", q0.get("options").get(0).asString()))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(1));
    }
}
