package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests verifying fixes for CodeRabbit Deep Scan security findings:
 * read-only GET flashcard sessions (CSRF), indexed conflict-safe backup deduplication,
 * and pre-aggregated weak-item analytics.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SecurityHardeningIntegrationTest {

    private static final Path TEST_DB = Path.of("/tmp/hsk-security-hardening-test.db");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(TEST_DB);
        Files.deleteIfExists(Path.of(TEST_DB + "-wal"));
        Files.deleteIfExists(Path.of(TEST_DB + "-shm"));
    }

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + TEST_DB + "?foreign_keys=on");
        registry.add("hsk.speech.enabled", () -> "false");
    }

    private long createProfile(String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", name,
                                "avatarColor", "#2d6a4f"))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void getFlashcardSessionIsReadOnlyAndEnrollmentRequiresCsrfPost() throws Exception {
        String pid = String.valueOf(createProfile("CsrfReadOnlyCheck"));

        // GET /api/flashcards/session must never persist cards on an empty scope
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "recall")
                        .param("newLimit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEnrolledCount").value(0))
                .andExpect(jsonPath("$.cards.length()").value(0));

        Long persistedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ?",
                Long.class,
                Long.parseLong(pid));
        assertEquals(0L, persistedCount);

        // POST /api/flashcards/enroll without CSRF token must be rejected
        mockMvc.perform(post("/api/flashcards/enroll")
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"recall\"}"))
                .andExpect(status().isForbidden());

        // POST /api/flashcards/enroll with CSRF token succeeds and populates subsequent GET session
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"recall\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(200));

        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "recall")
                        .param("newLimit", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEnrolledCount").value(200))
                .andExpect(jsonPath("$.cards.length()").value(4));
    }

    @Test
    void backupDeduplicationUsesCompositeUniqueIndexesAndIsIdempotent() throws Exception {
        // Verify V13 indexes exist in sqlite_master
        List<String> expectedIndexes = List.of(
                "idx_speech_attempts_profile_dedup",
                "idx_quiz_sessions_profile_mode_started",
                "idx_hw_profile_failed_char",
                "idx_quiz_answers_incorrect_session_entry",
                "idx_speech_attempts_profile_failed_entry",
                "idx_srs_cards_profile_lapses");
        for (String idx : expectedIndexes) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = ?",
                    Integer.class,
                    idx);
            assertEquals(1, count, "Expected index missing: " + idx);
        }

        // Verify query plans use the composite unique indexes rather than full table scans
        List<String> speechPlan = jdbcTemplate.query(
                "EXPLAIN QUERY PLAN SELECT 1 FROM speech_attempts "
                        + "WHERE profile_id = 1 AND target_type = 'entry' AND expected_text = '你好' "
                        + "AND attempted_at = '2026-12-26T00:00:00Z'",
                (rs, n) -> rs.getString("detail"));
        assertTrue(speechPlan.stream().anyMatch(p -> p.contains("idx_speech_attempts_profile_dedup")),
                "Speech dedup lookup should use idx_speech_attempts_profile_dedup, got: " + speechPlan);

        List<String> quizPlan = jdbcTemplate.query(
                "EXPLAIN QUERY PLAN SELECT 1 FROM quiz_sessions "
                        + "WHERE profile_id = 1 AND quiz_mode = 'mixed' AND started_at = '2026-12-26T00:00:00Z'",
                (rs, n) -> rs.getString("detail"));
        assertTrue(quizPlan.stream().anyMatch(p -> p.contains("idx_quiz_sessions_profile_mode_started")),
                "Quiz dedup lookup should use idx_quiz_sessions_profile_mode_started, got: " + quizPlan);

        // Import speech attempts & quiz sessions twice and verify conflict-safe idempotency
        String pid = String.valueOf(createProfile("DedupIdempotencyCheck"));
        String sharedTs = "2026-12-26T10:00:00Z";
        List<Map<String, Object>> speechAttempts = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Map<String, Object> attempt = new LinkedHashMap<>();
            attempt.put("targetType", "entry");
            attempt.put("simplified", "你好");
            attempt.put("hskLevel", 1);
            attempt.put("expectedText", "你好-" + i);
            attempt.put("expectedPinyin", "ni3 hao3");
            attempt.put("recognizedText", "你好");
            attempt.put("recognizedPinyin", "ni3 hao3");
            attempt.put("overallScore", 0.85);
            attempt.put("segmentalScore", 0.9);
            attempt.put("toneScore", 0.8);
            attempt.put("passed", true);
            attempt.put("syllableDetailsJson", "[]");
            attempt.put("attemptedAt", sharedTs);
            speechAttempts.add(attempt);
        }

        List<Map<String, Object>> quizSessions = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            String startedAt = Instant.parse("2026-12-26T11:00:00Z").plusSeconds(i).toString();
            Map<String, Object> answer = Map.of(
                    "simplified", "你好",
                    "hskLevel", 1,
                    "questionType", "hanzi_to_meaning",
                    "promptText", "你好",
                    "expectedAnswer", "hello",
                    "submittedAnswer", "goodbye",
                    "correct", false,
                    "answeredAt", startedAt);
            Map<String, Object> session = new LinkedHashMap<>();
            session.put("hskLevelFilter", 1);
            session.put("quizMode", "mixed");
            session.put("totalQuestions", 1);
            session.put("correctCount", 0);
            session.put("startedAt", startedAt);
            session.put("completedAt", startedAt);
            session.put("answers", List.of(answer));
            quizSessions.add(session);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", 1);
        payload.put("exportedAt", "2026-12-26T12:00:00Z");
        payload.put("srsCards", List.of());
        payload.put("handwritingAttempts", List.of());
        payload.put("speechAttempts", speechAttempts);
        payload.put("quizSessions", quizSessions);

        String body = objectMapper.writeValueAsString(payload);
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSpeechAttempts").value(25))
                .andExpect(jsonPath("$.importedQuizSessions").value(15));

        // Second import of identical backup must skip all duplicates and not duplicate child quiz_answers
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSpeechAttempts").value(0))
                .andExpect(jsonPath("$.importedQuizSessions").value(0));

        Long answerRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM quiz_answers qa "
                        + "INNER JOIN quiz_sessions qs ON qs.id = qa.session_id "
                        + "WHERE qs.profile_id = ?",
                Long.class,
                Long.parseLong(pid));
        assertEquals(15L, answerRows);
    }

    @Test
    void preAggregatedWeakItemsHandlesLargeHandwritingHistoryAndRepeatedCharacters() throws Exception {
        String pid = String.valueOf(createProfile("WeakItemsPreAggCheck"));
        List<Map<String, Object>> hwAttempts = new ArrayList<>();
        Instant base = Instant.parse("2026-12-26T08:00:00Z");
        // Import 150 failed handwriting attempts for '妈' (repeated in '妈妈')
        for (int i = 0; i < 150; i++) {
            Map<String, Object> hw = new LinkedHashMap<>();
            hw.put("charUtf8", "妈");
            hw.put("mode", "freehand");
            hw.put("strokeCountExpected", 6);
            hw.put("strokeCountActual", 5);
            hw.put("orderMatched", false);
            hw.put("score", 0.35);
            hw.put("passed", false);
            hw.put("attemptedAt", base.plusSeconds(i).toString());
            hwAttempts.add(hw);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", 1);
        payload.put("exportedAt", "2026-12-26T12:00:00Z");
        payload.put("srsCards", List.of());
        payload.put("handwritingAttempts", hwAttempts);

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedHandwritingAttempts").value(150));

        MvcResult summaryRes = mockMvc.perform(get("/api/progress/summary")
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode weakItems = objectMapper.readTree(summaryRes.getResponse().getContentAsString()).get("weakItems");
        assertNotNull(weakItems);
        assertTrue(weakItems.size() > 0);

        JsonNode mamaItem = null;
        for (JsonNode item : weakItems) {
            if ("妈妈".equals(item.get("simplified").asString())) {
                mamaItem = item;
                break;
            }
        }
        assertNotNull(mamaItem, "Expected '妈妈' to appear in weakItems");
        // Repeated character '妈' in '妈妈' must count failures once (150), not doubled (300)
        assertEquals(150L, mamaItem.get("handwritingFails").asLong());
    }
}
