package com.hsk.app;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
        "HSK_DB_PATH=/tmp/hsk-analytics-exam-test.db"
})
class AnalyticsAndMockExamIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-analytics-exam-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-analytics-exam-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-analytics-exam-test.db-shm"));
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

    private List<List<Map<String, Object>>> loadCanonicalStrokesForChar(String ch) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/handwriting/character").param("char", ch))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        List<List<Map<String, Object>>> strokes = new ArrayList<>();
        for (JsonNode median : root.get("medians")) {
            List<Map<String, Object>> pts = new ArrayList<>();
            for (JsonNode pt : median) {
                pts.add(Map.of("x", pt.get("x").asDouble(), "y", pt.get("y").asDouble()));
            }
            if (pts.size() >= 2) {
                strokes.add(pts);
            }
        }
        return strokes;
    }

    @Test
    void staticAnalyticsAndMockExamModulesAreOfflineAndCspSafe() throws Exception {
        for (String path : List.of("/js/analytics.js", "/js/mock-exam.js")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString("innerHTML"))))
                    .andExpect(content().string(not(containsString("style="))));
        }
    }

    @Test
    void analyticsComputesHeatmapForecastToneMasteryAndHandwritingAcrossWindows() throws Exception {
        long profileId = createProfile("AnalyticsLearner");

        // Baseline check with 90 and 365 day windows + clamping bounds
        MvcResult base90 = mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileId)
                        .param("days", "90"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(90))
                .andExpect(jsonPath("$.heatmap.length()").value(90))
                .andExpect(jsonPath("$.dueForecast.length()").value(7))
                .andExpect(jsonPath("$.toneMastery.length()").value(5))
                .andExpect(jsonPath("$.handwritingMastery.byLevel.length()").value(7))
                .andReturn();

        JsonNode baseJson = objectMapper.readTree(base90.getResponse().getContentAsString());
        assertTrue(baseJson.get("handwritingMastery").get("totalHskCharacters").asLong() >= 3000);
        assertEquals(0, baseJson.get("handwritingMastery").get("distinctPassedChars").asLong());

        mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileId)
                        .param("days", "365"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(365))
                .andExpect(jsonPath("$.heatmap.length()").value(365));

        mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileId)
                        .param("days", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days").value(30))
                .andExpect(jsonPath("$.heatmap.length()").value(30));

        // 1. Record SRS cards & review logs for today + scheduled due cards (overdue, today, +2 days)
        List<Long> entryIds = jdbcTemplate.queryForList(
                "SELECT id FROM hsk_entries WHERE hsk_level = 2 ORDER BY id ASC LIMIT 3", Long.class);
        assertEquals(3, entryIds.size());
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Instant now = Instant.now();

        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, due_at, last_reviewed_at) "
                        + "VALUES (?, ?, 'recognition', 'review', ?, ?)",
                profileId, entryIds.get(0), today.minusDays(2) + "T08:00:00Z", now.toString());
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, due_at, last_reviewed_at) "
                        + "VALUES (?, ?, 'recognition', 'review', ?, ?)",
                profileId, entryIds.get(1), today + "T12:00:00Z", now.toString());
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, due_at, last_reviewed_at) "
                        + "VALUES (?, ?, 'recognition', 'review', ?, ?)",
                profileId, entryIds.get(2), today.plusDays(2) + "T12:00:00Z", now.toString());

        Long cardId = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ?",
                Long.class, profileId, entryIds.get(0));
        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "VALUES (?, ?, 4, 900, ?)",
                profileId, cardId, now.toString());

        // 2. Record handwriting evaluation passing an HSK 1 character
        List<List<Map<String, Object>>> yiStrokes = loadCanonicalStrokesForChar("一");
        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .header("X-Profile-Id", profileId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "character", "一",
                                "mode", "freehand",
                                "strokes", yiStrokes))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true));

        // 3. Record speech attempt with per-tone syllable JSON covering tones 1, 2, 3, 4, 5
        String syllableJson = objectMapper.writeValueAsString(List.of(
                Map.of("character", "妈", "expectedTone", 1, "spokenExpectedTone", 1, "toneCorrect", true),
                Map.of("character", "麻", "expectedTone", 2, "spokenExpectedTone", 2, "toneCorrect", false),
                Map.of("character", "马", "expectedTone", 3, "spokenExpectedTone", 3, "toneCorrect", true),
                Map.of("character", "骂", "expectedTone", 4, "spokenExpectedTone", 4, "toneCorrect", true),
                Map.of("character", "吗", "expectedTone", 5, "spokenExpectedTone", 5, "toneCorrect", false)
        ));
        jdbcTemplate.update(
                "INSERT INTO speech_attempts "
                        + "(profile_id, target_type, expected_text, expected_pinyin, recognized_text, "
                        + "recognized_pinyin, overall_score, segmental_score, tone_score, passed, "
                        + "syllable_details_json, attempted_at) "
                        + "VALUES (?, 'entry', '妈麻马骂吗', 'mā má mǎ mà ma', '妈麻马骂吗', 'mā má mǎ mà ma', "
                        + "0.8, 1.0, 0.6, 1, ?, ?)",
                profileId, syllableJson, now.toString());

        MvcResult updatedRes = mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileId)
                        .param("days", "90"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode updated = objectMapper.readTree(updatedRes.getResponse().getContentAsString());

        // Last heatmap cell corresponds to today UTC
        JsonNode heatmap = updated.get("heatmap");
        JsonNode todayCell = heatmap.get(heatmap.size() - 1);
        assertEquals(today.toString(), todayCell.get("date").asString());
        assertEquals(1, todayCell.get("reviews").asInt());
        assertEquals(1, todayCell.get("handwriting").asInt());
        assertEquals(1, todayCell.get("speech").asInt());
        assertEquals(3, todayCell.get("totalCount").asInt());
        assertEquals(1, todayCell.get("level").asInt());

        // Due forecast: Today has 2 (1 overdue + 1 today), day +2 has 1
        JsonNode forecast = updated.get("dueForecast");
        assertEquals("Today", forecast.get(0).get("label").asString());
        assertEquals(2L, forecast.get(0).get("dueCount").asLong());
        assertEquals(0L, forecast.get(1).get("dueCount").asLong());
        assertEquals(1L, forecast.get(2).get("dueCount").asLong());

        // Per-tone mastery
        JsonNode tones = updated.get("toneMastery");
        assertEquals(1.0, tones.get(0).get("accuracy").asDouble(), 0.001);
        assertEquals(0.0, tones.get(1).get("accuracy").asDouble(), 0.001);
        assertEquals(1.0, tones.get(2).get("accuracy").asDouble(), 0.001);
        assertEquals(1.0, tones.get(3).get("accuracy").asDouble(), 0.001);
        assertEquals(0.0, tones.get(4).get("accuracy").asDouble(), 0.001);

        // Distinct handwriting mastery
        assertEquals(1L, updated.get("handwritingMastery").get("distinctPassedChars").asLong());
        assertEquals(1L, updated.get("handwritingMastery").get("distinctPracticedChars").asLong());
    }

    @Test
    void mockExamHandlesDefaultsAudioFallbackPartialAndFullSubmissionAndProfileIsolation() throws Exception {
        long profileA = createProfile("ExamProfileA");
        long profileB = createProfile("ExamProfileB");

        // 1. Start HSK 1 exam with defaults (20q / 900s)
        MvcResult startL1 = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("level", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskLevel").value(1))
                .andExpect(jsonPath("$.timeLimitSeconds").value(900))
                .andExpect(jsonPath("$.questions.length()").value(20))
                .andReturn();
        JsonNode l1Session = objectMapper.readTree(startL1.getResponse().getContentAsString());
        long l1SessionId = l1Session.get("sessionId").asLong();

        // Profile B must NOT be able to submit Profile A's exam session
        mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .header("X-Profile-Id", profileB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l1SessionId,
                                "elapsedSeconds", 120,
                                "answers", List.of()))))
                .andExpect(status().isNotFound());

        // Partial submission on L1 exam: answer first 2 reading/non-writing questions correctly, leave rest unanswered
        Map<Integer, String> expectedByIdx = new HashMap<>();
        jdbcTemplate.query(
                "SELECT question_index, expected_answer FROM mock_exam_questions WHERE session_id = ?",
                rs -> {
                    expectedByIdx.put(rs.getInt("question_index"), rs.getString("expected_answer"));
                },
                l1SessionId);

        List<Map<String, Object>> partialAnswers = new ArrayList<>();
        for (JsonNode q : l1Session.get("questions")) {
            if (!"handwriting".equals(q.get("questionType").asString()) && partialAnswers.size() < 2) {
                int idx = q.get("questionIndex").asInt();
                partialAnswers.add(Map.of(
                        "entryId", q.get("entryId").asLong(),
                        "questionType", q.get("questionType").asString(),
                        "promptText", q.get("promptText").asString(),
                        "submittedAnswer", expectedByIdx.get(idx)));
            }
        }
        assertEquals(2, partialAnswers.size());

        MvcResult partialSubmitRes = mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l1SessionId,
                                "elapsedSeconds", 345,
                                "answers", partialAnswers))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value(l1SessionId))
                .andExpect(jsonPath("$.totalQuestions").value(20))
                .andExpect(jsonPath("$.correctCount").value(2))
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.elapsedSeconds").value(345))
                .andExpect(jsonPath("$.timeLimitSeconds").value(900))
                .andReturn();
        JsonNode partialResult = objectMapper.readTree(partialSubmitRes.getResponse().getContentAsString());

        // Missed entries must be deduplicated and non-empty
        Set<Long> missedIds = new HashSet<>();
        for (JsonNode missed : partialResult.get("missedEntries")) {
            assertTrue(missedIds.add(missed.get("entryId").asLong()));
        }
        assertTrue(missedIds.size() >= 18);

        // Duplicate submit on same session must be rejected with 409 Conflict
        mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l1SessionId,
                                "elapsedSeconds", 350,
                                "answers", partialAnswers))))
                .andExpect(status().isConflict());

        // 2. Start HSK 7-9 exam (tests default 30q/1500s + clean audio fallback when no audio clips exist)
        MvcResult startL7Default = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("level", 7))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskLevel").value(7))
                .andExpect(jsonPath("$.timeLimitSeconds").value(1500))
                .andExpect(jsonPath("$.questions.length()").value(30))
                .andReturn();
        JsonNode l7DefaultSession = objectMapper.readTree(startL7Default.getResponse().getContentAsString());
        assertTrue(l7DefaultSession.get("sections").size() >= 2);

        // 3. Start HSK 5 exam (12 questions, 600s) and submit ALL questions accurately (including Writing strokes!)
        MvcResult startL5 = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 5,
                                "questionCount", 12,
                                "timeLimitSeconds", 600))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskLevel").value(5))
                .andExpect(jsonPath("$.timeLimitSeconds").value(600))
                .andExpect(jsonPath("$.questions.length()").value(12))
                .andReturn();
        JsonNode l5Session = objectMapper.readTree(startL5.getResponse().getContentAsString());
        long l5SessionId = l5Session.get("sessionId").asLong();

        Map<Integer, String> l5Expected = new HashMap<>();
        jdbcTemplate.query(
                "SELECT question_index, expected_answer FROM mock_exam_questions WHERE session_id = ?",
                rs -> {
                    l5Expected.put(rs.getInt("question_index"), rs.getString("expected_answer"));
                },
                l5SessionId);

        List<Map<String, Object>> fullAnswers = new ArrayList<>();
        for (JsonNode q : l5Session.get("questions")) {
            int idx = q.get("questionIndex").asInt();
            String qType = q.get("questionType").asString();
            Map<String, Object> ans = new HashMap<>();
            ans.put("entryId", q.get("entryId").asLong());
            ans.put("questionType", qType);
            ans.put("promptText", q.get("promptText").asString());
            if ("reading".equals(q.get("section").asString())) {
                assertEquals("", q.get("hintText").asString());
                assertTrue(q.get("audioClipKey") == null || q.get("audioClipKey").isNull());
            }
            if ("handwriting".equals(qType)) {
                assertTrue(q.get("targetCharacters").isEmpty());
                assertTrue(q.get("targetWord") == null || q.get("targetWord").isNull());
                assertTrue(q.get("targetCharacterCount").asInt() >= 1);
                String expectedWord = l5Expected.get(idx);
                List<List<List<Map<String, Object>>>> charStrokes = new ArrayList<>();
                for (int ci = 0; ci < expectedWord.length(); ) {
                    int cp = expectedWord.codePointAt(ci);
                    if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                        charStrokes.add(loadCanonicalStrokesForChar(new String(Character.toChars(cp))));
                    }
                    ci += Character.charCount(cp);
                }
                ans.put("submittedAnswer", "handwriting");
                ans.put("characterStrokes", charStrokes);
            } else {
                ans.put("submittedAnswer", l5Expected.get(idx));
            }
            fullAnswers.add(ans);
        }

        MvcResult fullSubmitRes = mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l5SessionId,
                                "elapsedSeconds", 210,
                                "answers", fullAnswers))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(12))
                .andExpect(jsonPath("$.correctCount").value(12))
                .andExpect(jsonPath("$.score").value(1.0))
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.missedEntries.length()").value(0))
                .andReturn();
        JsonNode fullResult = objectMapper.readTree(fullSubmitRes.getResponse().getContentAsString());
        int sectionTotalSum = 0;
        int sectionCorrectSum = 0;
        for (JsonNode sec : fullResult.get("sectionScores")) {
            sectionTotalSum += sec.get("total").asInt();
            sectionCorrectSum += sec.get("correct").asInt();
        }
        assertEquals(12, sectionTotalSum);
        assertEquals(12, sectionCorrectSum);

        // 4. Verify analytics for Profile A shows both completed mock exams & section scores, while Profile B is empty
        MvcResult analyticsA = mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentMockExams.length()").value(2))
                .andReturn();
        JsonNode aJson = objectMapper.readTree(analyticsA.getResponse().getContentAsString());
        JsonNode mostRecent = aJson.get("recentMockExams").get(0);
        assertNotNull(mostRecent.get("sectionScores"));
        assertTrue(mostRecent.get("sectionScores").size() >= 2);
        assertEquals(5, mostRecent.get("hskLevel").asInt());
        assertTrue(mostRecent.get("passed").asBoolean());

        // Profile B must be completely isolated
        MvcResult analyticsB = mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", profileB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recentMockExams.length()").value(0))
                .andExpect(jsonPath("$.handwritingMastery.distinctPassedChars").value(0))
                .andReturn();
        JsonNode bJson = objectMapper.readTree(analyticsB.getResponse().getContentAsString());
        int bHeatmapSum = 0;
        for (JsonNode d : bJson.get("heatmap")) {
            bHeatmapSum += d.get("totalCount").asInt();
        }
        assertEquals(0, bHeatmapSum);
        assertFalse(bJson.get("dueForecast").get(0).get("dueCount").asLong() > 0);
    }
}
