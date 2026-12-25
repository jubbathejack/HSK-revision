package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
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
        "HSK_DB_PATH=/tmp/hsk-p0-fixes-test.db",
        "HSK_SPEECH_ENABLED=false"
})
class P0FixesIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanBefore() throws Exception {
        deleteDb();
    }

    @AfterAll
    static void cleanAfter() throws Exception {
        deleteDb();
    }

    private static void deleteDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-p0-fixes-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-p0-fixes-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-p0-fixes-test.db-shm"));
    }

    private Cookie createProfile(String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name,
                                "avatarColor", "#3b82f6"))))
                .andExpect(status().isCreated())
                .andReturn();
        long profileId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
        return new Cookie("hsk_profile_id", String.valueOf(profileId));
    }

    @Test
    void fsrsFailedCardIsNotMasteredAndMultiCardMasteryIsDisjoint() throws Exception {
        Cookie profileCookie = createProfile("P0 Mastery");
        long profileId = Long.parseLong(profileCookie.getValue());

        // Pick two HSK Level 1 entries
        List<Map<String, Object>> entries = jdbcTemplate.queryForList(
                "SELECT id, simplified FROM hsk_entries WHERE hsk_level = 1 ORDER BY source_order ASC LIMIT 2");
        long failedEntryId = ((Number) entries.get(0).get("id")).longValue();
        String failedWord = (String) entries.get(0).get("simplified");
        long multiEntryId = ((Number) entries.get(1).get("id")).longValue();

        // Set preferred scheduler to FSRS
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/flashcards/settings")
                        .cookie(profileCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":20,\"dailyReviewLimit\":50,\"preferredScheduler\":\"fsrs\",\"leechThreshold\":6}"))
                .andExpect(status().isOk());

        // Enroll and fail entry #1 three times with Again (1) under FSRS
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, due_at) VALUES (?, ?, 'recognition', 'new', ?)",
                profileId, failedEntryId, Instant.now().minusSeconds(60).toString());
        Long failedCardId = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = 'recognition'",
                Long.class, profileId, failedEntryId);
        assertNotNull(failedCardId);

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/flashcards/review")
                            .cookie(profileCookie)
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"cardId\":" + failedCardId + ",\"rating\":1,\"responseTimeMs\":800}"))
                    .andExpect(status().isOk());
        }

        // Insert entry #2 with both a mastered recognition card and a learning recall card
        String pastDue = Instant.now().minusSeconds(3600).toString();
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, interval_days, "
                        + "repetitions, lapses, due_at, last_reviewed_at, fsrs_stability, fsrs_difficulty) "
                        + "VALUES (?, ?, 'recognition', 'review', 2.5, 20, 4, 0, ?, ?, 21.0, 5.0)",
                profileId, multiEntryId, pastDue, pastDue);
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, interval_days, "
                        + "repetitions, lapses, due_at, last_reviewed_at, fsrs_stability, fsrs_difficulty) "
                        + "VALUES (?, ?, 'recall', 'learning', 2.5, 0, 1, 0, ?, ?, 1.5, 5.0)",
                profileId, multiEntryId, pastDue, pastDue);

        // Progress summary must show mastered == 1 (only entry #2), learning == 1 (only entry #1), disjoint!
        MvcResult summaryRes = mockMvc.perform(get("/api/progress/summary").cookie(profileCookie))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode l1 = objectMapper.readTree(summaryRes.getResponse().getContentAsString())
                .get("levelMastery").get(0);
        assertEquals(1, l1.get("hskLevel").asInt());
        assertEquals(1, l1.get("masteredEntries").asInt());
        assertEquals(1, l1.get("learningEntries").asInt());
        assertEquals(l1.get("totalEntries").asLong(),
                l1.get("masteredEntries").asLong() + l1.get("learningEntries").asLong() + l1.get("unseenEntries").asLong());

        // Reader must NOT mark the 3x-failed FSRS card as mastered
        MvcResult readerRes = mockMvc.perform(post("/api/reader/analyze")
                        .cookie(profileCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", failedWord))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode readerJson = objectMapper.readTree(readerRes.getResponse().getContentAsString());
        assertEquals(0, readerJson.get("readability").get("masteredCount").asInt());
        assertEquals(1, readerJson.get("readability").get("learningCount").asInt());

        // Prometheus /metrics must also report mastered=1, learning=1 for this profile
        String metricsBody = mockMvc.perform(get("/metrics"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String labels = "profile_id=\"" + profileId + "\",profile=\"P0 Mastery\",level=\"1\"";
        assertTrue(metricsBody.contains("hsk_vocabulary_mastered{" + labels + "} 1"),
                "Expected mastered=1 in metrics");
        assertTrue(metricsBody.contains("hsk_vocabulary_learning{" + labels + "} 1"),
                "Expected learning=1 in metrics");
    }

    @Test
    void backupRejectsInvalidValuesRoundTripsNewSectionsAndDedupsHandwriting() throws Exception {
        Cookie sourceProfile = createProfile("P0 Backup Source");
        long sourceId = Long.parseLong(sourceProfile.getValue());

        // Malformed timestamp rejected with HTTP 400
        String badDateBackup = """
                {
                  "schemaVersion": 1,
                  "exportedAt": "2026-12-25T10:00:00Z",
                  "srsCards": [{
                    "simplified": "你好",
                    "hskLevel": 1,
                    "cardType": "recognition",
                    "state": "review",
                    "easeFactor": 2.5,
                    "intervalDays": 5,
                    "repetitions": 2,
                    "lapses": 0,
                    "dueAt": "not-a-date"
                  }],
                  "handwritingAttempts": []
                }
                """;
        mockMvc.perform(post("/api/progress/import")
                        .cookie(sourceProfile)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badDateBackup))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // Invalid cardType enum rejected with HTTP 400
        String badCardTypeBackup = """
                {
                  "schemaVersion": 1,
                  "exportedAt": "2026-12-25T10:00:00Z",
                  "srsCards": [{
                    "simplified": "你好",
                    "hskLevel": 1,
                    "cardType": "bogus_mode",
                    "state": "review",
                    "easeFactor": 2.5,
                    "intervalDays": 5,
                    "repetitions": 2,
                    "lapses": 0,
                    "dueAt": "2026-12-25T12:00:00Z"
                  }],
                  "handwritingAttempts": []
                }
                """;
        mockMvc.perform(post("/api/progress/import")
                        .cookie(sourceProfile)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badCardTypeBackup))
                .andExpect(status().isBadRequest());

        // Seed card, review log, handwriting attempt, and mock-exam quiz session on source profile
        Long entryId = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = 1 ORDER BY source_order ASC LIMIT 1", Long.class);
        assertNotNull(entryId);
        String ts = "2026-12-25T10:15:00Z";
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, interval_days, "
                        + "repetitions, lapses, due_at, last_reviewed_at) VALUES (?, ?, 'recognition', 'review', 2.5, 4, 2, 0, ?, ?)",
                sourceId, entryId, "2026-12-29T10:15:00Z", ts);
        Long cardId = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = 'recognition'",
                Long.class, sourceId, entryId);
        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) VALUES (?, ?, 3, 1200, ?)",
                sourceId, cardId, ts);
        jdbcTemplate.update(
                "INSERT INTO handwriting_attempts (profile_id, char_utf8, mode, stroke_count_expected, "
                        + "stroke_count_actual, order_matched, score, passed, attempted_at) "
                        + "VALUES (?, '一', 'guided', 1, 1, 1, 0.92, 1, ?)",
                sourceId, ts);
        jdbcTemplate.update(
                "INSERT INTO quiz_sessions (profile_id, hsk_level_filter, quiz_mode, total_questions, correct_count, "
                        + "started_at, completed_at, time_limit_seconds, elapsed_seconds, section_scores_json) "
                        + "VALUES (?, 1, 'mock_exam_hsk1', 10, 8, ?, ?, 600, 320, '{\"reading\":0.8}')",
                sourceId, ts, "2026-12-25T10:20:20Z");

        String exportJson = mockMvc.perform(get("/api/progress/export").cookie(sourceProfile))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reviewLogs.length()").value(1))
                .andExpect(jsonPath("$.quizSessions.length()").value(1))
                .andExpect(jsonPath("$.quizSessions[0].timeLimitSeconds").value(600))
                .andReturn().getResponse().getContentAsString();

        // Import twice into a fresh profile -> restores everything once with zero duplicate rows
        Cookie destProfile = createProfile("P0 Backup Dest");
        long destId = Long.parseLong(destProfile.getValue());

        mockMvc.perform(post("/api/progress/import")
                        .cookie(destProfile)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(1))
                .andExpect(jsonPath("$.importedHandwritingAttempts").value(1))
                .andExpect(jsonPath("$.importedReviewLogs").value(1))
                .andExpect(jsonPath("$.importedQuizSessions").value(1));

        mockMvc.perform(post("/api/progress/import")
                        .cookie(destProfile)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedHandwritingAttempts").value(0))
                .andExpect(jsonPath("$.importedReviewLogs").value(0))
                .andExpect(jsonPath("$.importedQuizSessions").value(0));

        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM handwriting_attempts WHERE profile_id = ?", Integer.class, destId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ?", Integer.class, destId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_sessions WHERE profile_id = ?", Integer.class, destId));
    }

    @Test
    void lessonCheckpointPartialSubmitFailsDuplicateReturns409AndMockExamRejectedOnPracticeSubmit() throws Exception {
        Cookie profileCookie = createProfile("P0 Quiz Integrity");

        // Start HSK Level 2 lesson checkpoint (10 questions)
        long lessonId = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 2 ORDER BY lesson_number ASC LIMIT 1", Long.class);
        MvcResult startRes = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .cookie(profileCookie)
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode startJson = objectMapper.readTree(startRes.getResponse().getContentAsString());
        long sessionId = startJson.get("sessionId").asLong();
        int totalQ = startJson.get("questions").size();
        assertTrue(totalQ >= 5);

        // Answer only 1 question correctly (must score 1 / totalQ, NOT 1.0!)
        JsonNode q0 = startJson.get("questions").get(0);
        long q0EntryId = q0.get("entryId").asLong();
        String q0Type = q0.get("questionType").asString();
        JsonNode detail = objectMapper.readTree(mockMvc.perform(
                        get("/api/dictionary/entries/" + q0EntryId).cookie(profileCookie))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        Map<String, Object> oneAnswer;
        if ("handwriting".equals(q0Type)) {
            List<JsonNode> strokes = new java.util.ArrayList<>();
            for (JsonNode ch : q0.get("targetCharacters")) {
                JsonNode chData = objectMapper.readTree(mockMvc.perform(
                                get("/api/handwriting/character").param("char", ch.asString()))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());
                strokes.add(chData.get("medians"));
            }
            oneAnswer = Map.of(
                    "entryId", q0EntryId,
                    "questionType", q0Type,
                    "promptText", q0.get("promptText").asString(),
                    "submittedAnswer", "handwriting",
                    "targetCharacter", q0.get("targetCharacter").asString(),
                    "characterStrokes", strokes);
        } else {
            String expected = switch (q0Type) {
                case "meaning_to_hanzi", "cloze" -> detail.get("simplified").asString();
                case "tone" -> detail.get("readings").get(0).get("pinyinTone").asString();
                default -> detail.get("readings").get(0).get("definition").asString();
            };
            oneAnswer = Map.of(
                    "entryId", q0EntryId,
                    "questionType", q0Type,
                    "promptText", q0.get("promptText").asString(),
                    "submittedAnswer", expected);
        }

        String submitBody = objectMapper.writeValueAsString(Map.of(
                "sessionId", sessionId,
                "answers", List.of(oneAnswer)));

        MvcResult submitRes = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .cookie(profileCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passedCheckpoint").value(false))
                .andExpect(jsonPath("$.quizResult.totalQuestions").value(totalQ))
                .andExpect(jsonPath("$.quizResult.correctCount").value(1))
                .andReturn();
        double score = objectMapper.readTree(submitRes.getResponse().getContentAsString())
                .get("quizResult").get("score").asDouble();
        assertTrue(score < 0.80, "Partial submission must not pass checkpoint; got " + score);

        // Resubmitting the same session must return HTTP 409 Conflict
        mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .cookie(profileCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isConflict());

        // Submitting a mock exam session ID to /api/practice/submit must return HTTP 404 Not Found
        long profileId = Long.parseLong(profileCookie.getValue());
        jdbcTemplate.update(
                "INSERT INTO quiz_sessions (profile_id, hsk_level_filter, quiz_mode, total_questions, started_at) "
                        + "VALUES (?, 2, 'mock_exam_hsk2', 10, ?)",
                profileId, Instant.now().toString());
        Long mockSessionId = jdbcTemplate.queryForObject(
                "SELECT id FROM quiz_sessions WHERE profile_id = ? AND quiz_mode = 'mock_exam_hsk2' ORDER BY id DESC LIMIT 1",
                Long.class, profileId);
        assertNotNull(mockSessionId);

        mockMvc.perform(post("/api/practice/submit")
                        .cookie(profileCookie)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", mockSessionId,
                                "answers", List.of(Map.of(
                                        "entryId", q0EntryId,
                                        "questionType", "hanzi_to_meaning",
                                        "promptText", "test",
                                        "submittedAnswer", "test"))))))
                .andExpect(status().isNotFound());
    }
}
