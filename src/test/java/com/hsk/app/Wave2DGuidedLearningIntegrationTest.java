package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-wave2d-test.db"
})
class Wave2DGuidedLearningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2d-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2d-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2d-test.db-shm"));
    }

    private long createProfile(String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void preferencesDailyPlanAndBackupRoundTripPreservePhase2DFields() throws Exception {
        String srcPid = String.valueOf(createProfile("Wave2D Prefs Src"));
        String dstPid = String.valueOf(createProfile("Wave2D Prefs Dst"));

        // Default preferences
        mockMvc.perform(get("/api/progress/preferences")
                        .header("X-Profile-Id", srcPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(false))
                .andExpect(jsonPath("$.targetHskLevel").value(1))
                .andExpect(jsonPath("$.dailyMinutesGoal").value(15))
                .andExpect(jsonPath("$.streakFreezesAvailable").value(1));

        // Update preferences
        mockMvc.perform(put("/api/progress/preferences")
                        .with(csrf())
                        .header("X-Profile-Id", srcPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "onboardingCompleted", true,
                                "targetHskLevel", 4,
                                "targetExamDate", "2027-06-15",
                                "dailyMinutesGoal", 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.targetHskLevel").value(4))
                .andExpect(jsonPath("$.targetExamDate").value("2027-06-15"))
                .andExpect(jsonPath("$.dailyMinutesGoal").value(30));

        // Daily plan reflects Phase 2D preferences and streak freeze availability
        mockMvc.perform(get("/api/progress/daily-plan")
                        .header("X-Profile-Id", srcPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.targetHskLevel").value(4))
                .andExpect(jsonPath("$.targetExamDate").value("2027-06-15"))
                .andExpect(jsonPath("$.dailyMinutesGoal").value(30))
                .andExpect(jsonPath("$.streakFreezesAvailable").value(1));

        // Export v1 backup and import into fresh profile
        MvcResult exportRes = mockMvc.perform(get("/api/progress/export")
                        .header("X-Profile-Id", srcPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andExpect(jsonPath("$.userSettings.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.userSettings.targetHskLevel").value(4))
                .andExpect(jsonPath("$.userSettings.targetExamDate").value("2027-06-15"))
                .andExpect(jsonPath("$.userSettings.dailyMinutesGoal").value(30))
                .andExpect(jsonPath("$.userSettings.streakFreezesAvailable").value(1))
                .andReturn();

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", dstPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportRes.getResponse().getContentAsString()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/progress/preferences")
                        .header("X-Profile-Id", dstPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.targetHskLevel").value(4))
                .andExpect(jsonPath("$.targetExamDate").value("2027-06-15"))
                .andExpect(jsonPath("$.dailyMinutesGoal").value(30))
                .andExpect(jsonPath("$.streakFreezesAvailable").value(1));
    }

    @Test
    void streakFreezeBridgesSingleDayGap() throws Exception {
        long pidNum = createProfile("Wave2D Streak Freeze");
        String pid = String.valueOf(pidNum);

        // Enroll one card so review_logs foreign key is satisfied
        MvcResult searchRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", "1")
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andReturn();
        long entryId = objectMapper.readTree(searchRes.getResponse().getContentAsString())
                .get("hskResults").get(0).get("id").asLong();

        MvcResult enrollRes = mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition")))))
                .andExpect(status().isOk())
                .andReturn();
        long cardId = objectMapper.readTree(enrollRes.getResponse().getContentAsString())
                .get("facets").get(0).get("cardId").asLong();

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant todayTs = today.atStartOfDay(ZoneOffset.UTC).plusHours(2).toInstant();
        Instant twoDaysAgoTs = today.minusDays(2).atStartOfDay(ZoneOffset.UTC).plusHours(2).toInstant();

        jdbcTemplate.update(
                "INSERT INTO review_logs (card_id, profile_id, rating, response_time_ms, reviewed_at) VALUES (?, ?, 3, 1200, ?)",
                cardId, pidNum, todayTs.toString());
        jdbcTemplate.update(
                "INSERT INTO review_logs (card_id, profile_id, rating, response_time_ms, reviewed_at) VALUES (?, ?, 3, 1200, ?)",
                cardId, pidNum, twoDaysAgoTs.toString());

        MvcResult planRes = mockMvc.perform(get("/api/progress/daily-plan")
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode plan = objectMapper.readTree(planRes.getResponse().getContentAsString());
        assertTrue(plan.get("streakDays").asInt() >= 2,
                "Expected freeze-bridged streak >= 2, got " + plan.get("streakDays").asInt());
        assertTrue(plan.get("streakProtectedByFreeze").asBoolean(),
                "Expected streakProtectedByFreeze=true for single-day gap");
    }

    @Test
    void adaptivePlacementFlowCompletesAndAppliesRecommendedLevel() throws Exception {
        String pid = String.valueOf(createProfile("Wave2D Placement"));

        MvcResult startRes = mockMvc.perform(post("/api/placement/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode startNode = objectMapper.readTree(startRes.getResponse().getContentAsString());
        String sessionId = startNode.get("sessionId").asString();
        JsonNode question = startNode.get("question");
        assertNotNull(sessionId);
        assertNotNull(question);

        JsonNode resultNode = null;
        for (int step = 0; step < 12; step++) {
            String firstOption = question.get("options").get(0).get("value").asString();
            MvcResult ansRes = mockMvc.perform(post("/api/placement/answer")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "sessionId", sessionId,
                                    "selectedOption", firstOption))))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode ansNode = objectMapper.readTree(ansRes.getResponse().getContentAsString());
            if (ansNode.get("done").asBoolean()) {
                resultNode = ansNode.get("result");
                break;
            }
            question = ansNode.get("nextQuestion");
            assertNotNull(question);
        }

        assertNotNull(resultNode, "Expected placement test to finish within 12 answers");
        int recLevel = resultNode.get("recommendedLevel").asInt();
        assertTrue(recLevel >= 1 && recLevel <= 7);

        mockMvc.perform(post("/api/placement/apply")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "recommendedLevel", recLevel,
                                "dailyMinutesGoal", 20))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.targetHskLevel").value(recLevel))
                .andExpect(jsonPath("$.dailyMinutesGoal").value(20));

        mockMvc.perform(get("/api/progress/preferences")
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true))
                .andExpect(jsonPath("$.targetHskLevel").value(recLevel));
    }

    @Test
    void lessonMissedItemRetryAndExtendedFacetsEnrollmentWork() throws Exception {
        String pid = String.valueOf(createProfile("Wave2D Lesson Retry"));

        MvcResult listRes = mockMvc.perform(get("/api/lessons")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andReturn();
        long lessonId = objectMapper.readTree(listRes.getResponse().getContentAsString())
                .get("lessons").get(0).get("id").asLong();

        // Fetch lesson detail to grab two real vocabulary entry IDs
        MvcResult detailRes = mockMvc.perform(get("/api/lessons/" + lessonId)
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode vocab = objectMapper.readTree(detailRes.getResponse().getContentAsString()).get("entries");
        assertTrue(vocab != null && vocab.size() >= 2);
        long entryA = vocab.get(0).get("id").asLong();
        long entryB = vocab.get(1).get("id").asLong();

        // Start retry checkpoint quiz scoped to missed entries
        MvcResult quizRes = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "retryEntryIds", List.of(entryA, entryB)))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode quizNode = objectMapper.readTree(quizRes.getResponse().getContentAsString());
        assertTrue(quizNode.get("questions").size() >= 1);
        assertTrue(quizNode.get("questions").size() <= 4);

        // Enroll lesson vocabulary across recognition, cloze, and tone_draw
        mockMvc.perform(post("/api/lessons/" + lessonId + "/enroll-srs")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardTypes", List.of("recognition", "cloze", "tone_draw")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").isNumber());
    }

    @Test
    void readerInlineGrammarSpotterDetectsBundledPatterns() throws Exception {
        String passage = "虽然今天下雨了，但是我还是想去学校。因为我觉得中文越来越有意思。";
        MvcResult res = mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", passage))))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
        JsonNode grammar = body.get("spottedGrammar");
        assertNotNull(grammar);
        assertTrue(grammar.isArray() && grammar.size() > 0,
                "Expected spottedGrammar to detect correlative patterns in sample passage");
        JsonNode first = grammar.get(0);
        assertTrue(first.get("lessonId").asLong() > 0);
        assertTrue(first.get("hskLevel").asInt() >= 1 && first.get("hskLevel").asInt() <= 7);
        assertFalse(first.get("title").asString().isBlank());
        assertFalse(first.get("matchedCue").asString().isBlank());
        java.util.Set<String> seenTitles = new java.util.HashSet<>();
        for (JsonNode hit : grammar) {
            String key = hit.get("title").asString().trim().toLowerCase(java.util.Locale.ROOT);
            assertTrue(seenTitles.add(key), "Expected unique spotted grammar title, got duplicate: " + key);
        }
    }

    @Test
    void phase2DStaticAssetsRemainOfflineAndCspSafe() throws Exception {
        Path staticRoot = Path.of("src/main/resources/static");
        List<String> jsFiles = List.of(
                "js/onboarding.js",
                "js/placement.js",
                "js/session-summary.js",
                "js/today.js",
                "js/lessons.js",
                "js/reader.js");
        for (String rel : jsFiles) {
            String content = Files.readString(staticRoot.resolve(rel), StandardCharsets.UTF_8);
            assertFalse(content.contains(".innerHTML"), rel + " must not use .innerHTML");
            assertFalse(content.contains("https://"), rel + " must not reference external https:// URLs");
            assertFalse(content.contains("style="), rel + " must not emit inline style= attributes");
        }

        String swContent = Files.readString(staticRoot.resolve("sw.js"), StandardCharsets.UTF_8);
        assertTrue(swContent.matches("(?s).*const CACHE_VERSION = 'hsk-pwa-v(2[1-9]|[3-9][0-9])'.*"),
                "sw.js must be hsk-pwa-v21 or newer");
        assertTrue(swContent.contains("'/js/onboarding.js'"));
        assertTrue(swContent.contains("'/js/placement.js'"));
        assertTrue(swContent.contains("'/js/session-summary.js'"));
        assertFalse(swContent.contains("https://"));
    }
}
