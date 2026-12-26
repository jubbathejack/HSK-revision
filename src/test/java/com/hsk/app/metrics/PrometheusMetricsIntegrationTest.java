package com.hsk.app.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
        "HSK_DB_PATH=/tmp/hsk-metrics-integration-test.db"
})
class PrometheusMetricsIntegrationTest {

    private static final Pattern HELP_LINE = Pattern.compile("^# HELP ([a-zA-Z_:][a-zA-Z0-9_:]*) .+$");
    private static final Pattern TYPE_LINE = Pattern.compile("^# TYPE ([a-zA-Z_:][a-zA-Z0-9_:]*) (gauge|counter)$");
    private static final Pattern SAMPLE_LINE = Pattern.compile(
            "^([a-zA-Z_:][a-zA-Z0-9_:]*)(\\{[a-zA-Z_][a-zA-Z0-9_]*=\"(?:[^\"\\\\\\n]|\\\\[\"\\\\n])*\""
                    + "(?:,[a-zA-Z_][a-zA-Z0-9_]*=\"(?:[^\"\\\\\\n]|\\\\[\"\\\\n])*\")*\\})?"
                    + " (-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)$");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanTestDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-metrics-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-metrics-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-metrics-integration-test.db-shm"));
    }

    @Test
    void exposesValidPrometheusEndpointsWithMultiProfileAccuracy() throws Exception {
        String specialProfileName = "Alice \"A\" \\ Test";
        long aliceId = createProfile(specialProfileName);
        String escapedAlice = "Alice \\\"A\\\" \\\\ Test";

        Long level1EntryA = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = 1 ORDER BY id ASC LIMIT 1",
                Long.class);
        Long level1EntryB = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = 1 ORDER BY id ASC LIMIT 1 OFFSET 1",
                Long.class);
        Long level1EntryC = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = 1 ORDER BY id ASC LIMIT 1 OFFSET 2",
                Long.class);
        Long level1LessonA = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 1 ORDER BY id ASC LIMIT 1",
                Long.class);
        Long level1LessonB = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 1 ORDER BY id ASC LIMIT 1 OFFSET 1",
                Long.class);
        String level1Char = jdbcTemplate.queryForObject(
                "SELECT char_utf8 FROM hanzi_characters WHERE first_hsk_level = 1 ORDER BY char_utf8 ASC LIMIT 1",
                String.class);

        assertNotNull(level1EntryA);
        assertNotNull(level1EntryB);
        assertNotNull(level1EntryC);
        assertNotNull(level1LessonA);
        assertNotNull(level1LessonB);
        assertNotNull(level1Char);

        Instant now = Instant.now();
        Instant past = now.minus(1, ChronoUnit.DAYS);
        Instant future = now.plus(7, ChronoUnit.DAYS);
        String tomorrowDate = LocalDate.ofInstant(now, ZoneOffset.UTC).plusDays(1).toString();
        String todayIso = now.toString();
        String yesterdayIso = past.toString();

        // Alice: 1 mastered due card, 1 learning suspended card, 1 buried new card
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, "
                        + "interval_days, repetitions, lapses, due_at, last_reviewed_at, suspended, buried_until) "
                        + "VALUES (?, ?, 'recognition', 'review', 2.5, 20, 4, 2, ?, ?, 0, NULL)",
                aliceId, level1EntryA, past.toString(), todayIso);
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, "
                        + "interval_days, repetitions, lapses, due_at, last_reviewed_at, suspended, buried_until) "
                        + "VALUES (?, ?, 'recognition', 'learning', 2.3, 2, 1, 1, ?, ?, 1, NULL)",
                aliceId, level1EntryB, past.toString(), yesterdayIso);
        jdbcTemplate.update(
                "INSERT INTO srs_cards (profile_id, entry_id, card_type, state, ease_factor, "
                        + "interval_days, repetitions, lapses, due_at, last_reviewed_at, suspended, buried_until) "
                        + "VALUES (?, ?, 'recall', 'new', 2.5, 0, 0, 0, ?, NULL, 0, ?)",
                aliceId, level1EntryC, future.toString(), tomorrowDate);

        Long aliceCardA = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = 'recognition'",
                Long.class, aliceId, level1EntryA);
        assertNotNull(aliceCardA);

        // Alice reviews: 2 today (rating 3, 4), 1 yesterday (rating 1) -> retention 2/3, streak 2
        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "VALUES (?, ?, 3, 1500, ?)",
                aliceId, aliceCardA, todayIso);
        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "VALUES (?, ?, 4, 2500, ?)",
                aliceId, aliceCardA, todayIso);
        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "VALUES (?, ?, 1, 1000, ?)",
                aliceId, aliceCardA, yesterdayIso);

        // Alice lessons: 1 completed, 1 in_progress in HSK 1
        jdbcTemplate.update(
                "INSERT INTO lesson_progress (profile_id, lesson_id, status, current_step, "
                        + "vocab_reviewed, grammar_reviewed, handwriting_passed_json, best_quiz_score, "
                        + "attempts_count, started_at, completed_at, updated_at) "
                        + "VALUES (?, ?, 'completed', 4, 1, 1, '[]', 1.0, 1, ?, ?, ?)",
                aliceId, level1LessonA, yesterdayIso, todayIso, todayIso);
        jdbcTemplate.update(
                "INSERT INTO lesson_progress (profile_id, lesson_id, status, current_step, "
                        + "vocab_reviewed, grammar_reviewed, handwriting_passed_json, best_quiz_score, "
                        + "attempts_count, started_at, completed_at, updated_at) "
                        + "VALUES (?, ?, 'in_progress', 2, 1, 0, '[]', 0.0, 0, ?, NULL, ?)",
                aliceId, level1LessonB, todayIso, todayIso);

        // Alice handwriting: 2 attempts on same HSK 1 char (1 pass+order matched, 1 fail)
        jdbcTemplate.update(
                "INSERT INTO handwriting_attempts (profile_id, char_utf8, mode, stroke_count_expected, "
                        + "stroke_count_actual, order_matched, score, passed, attempted_at) "
                        + "VALUES (?, ?, 'guided', 4, 4, 1, 0.95, 1, ?)",
                aliceId, level1Char, todayIso);
        jdbcTemplate.update(
                "INSERT INTO handwriting_attempts (profile_id, char_utf8, mode, stroke_count_expected, "
                        + "stroke_count_actual, order_matched, score, passed, attempted_at) "
                        + "VALUES (?, ?, 'recall', 4, 3, 0, 0.40, 0, ?)",
                aliceId, level1Char, todayIso);

        // Alice quizzes: 1 regular quiz (10/10) + 1 passed mock exam (8/10)
        jdbcTemplate.update(
                "INSERT INTO quiz_sessions (profile_id, hsk_level_filter, quiz_mode, total_questions, "
                        + "correct_count, started_at, completed_at) "
                        + "VALUES (?, 1, 'mixed', 10, 10, ?, ?)",
                aliceId, yesterdayIso, todayIso);
        Long regularQuizId = jdbcTemplate.queryForObject(
                "SELECT id FROM quiz_sessions WHERE profile_id = ? AND quiz_mode = 'mixed'",
                Long.class, aliceId);
        jdbcTemplate.update(
                "INSERT INTO quiz_sessions (profile_id, hsk_level_filter, quiz_mode, total_questions, "
                        + "correct_count, started_at, completed_at) "
                        + "VALUES (?, 1, 'mock_exam_hsk1', 10, 8, ?, ?)",
                aliceId, yesterdayIso, todayIso);
        jdbcTemplate.update(
                "INSERT INTO quiz_answers (session_id, entry_id, question_type, prompt_text, "
                        + "expected_answer, submitted_answer, is_correct, answered_at) "
                        + "VALUES (?, ?, 'hanzi_to_meaning', '你好', 'hello', 'hello', 1, ?)",
                regularQuizId, level1EntryA, todayIso);
        jdbcTemplate.update(
                "INSERT INTO quiz_answers (session_id, entry_id, question_type, prompt_text, "
                        + "expected_answer, submitted_answer, is_correct, answered_at) "
                        + "VALUES (?, ?, 'hanzi_to_meaning', '再见', 'goodbye', 'thanks', 0, ?)",
                regularQuizId, level1EntryB, todayIso);

        // Alice speech: 2 attempts (1 pass 0.9/0.8, 1 fail 0.5/0.4)
        jdbcTemplate.update(
                "INSERT INTO speech_attempts (profile_id, target_type, entry_id, expected_text, "
                        + "expected_pinyin, recognized_text, recognized_pinyin, overall_score, "
                        + "segmental_score, tone_score, passed, syllable_details_json, attempted_at) "
                        + "VALUES (?, 'entry', ?, '你好', 'ni3 hao3', '你好', 'ni3 hao3', 0.9, 1.0, 0.8, 1, '[]', ?)",
                aliceId, level1EntryA, todayIso);
        jdbcTemplate.update(
                "INSERT INTO speech_attempts (profile_id, target_type, entry_id, expected_text, "
                        + "expected_pinyin, recognized_text, recognized_pinyin, overall_score, "
                        + "segmental_score, tone_score, passed, syllable_details_json, attempted_at) "
                        + "VALUES (?, 'entry', ?, '你好 ', 'ni3 hao3', '泥好', 'ni2 hao3', 0.5, 0.6, 0.4, 0, '[]', ?)",
                aliceId, level1EntryA, todayIso);

        // Alice notes & word list
        jdbcTemplate.update(
                "INSERT INTO entry_notes (profile_id, entry_id, note_text, updated_at) "
                        + "VALUES (?, ?, 'Remember tone sandhi', ?)",
                aliceId, level1EntryA, todayIso);
        jdbcTemplate.update(
                "INSERT INTO word_lists (profile_id, name, description, created_at, updated_at) "
                        + "VALUES (?, 'Favorites', 'Daily words', ?, ?)",
                aliceId, todayIso, todayIso);
        Long listId = jdbcTemplate.queryForObject(
                "SELECT id FROM word_lists WHERE profile_id = ? AND name = 'Favorites'",
                Long.class, aliceId);
        jdbcTemplate.update(
                "INSERT INTO word_list_items (list_id, entry_id, added_at) VALUES (?, ?, ?)",
                listId, level1EntryA, todayIso);

        MvcResult metricsRes = mockMvc.perform(get("/metrics")
                        .header("Authorization", "Basic dXNlcjpwYXNz")
                        .header("Accept",
                                "application/openmetrics-text;version=1.0.0;q=0.5,"
                                        + "text/plain;version=0.0.4;q=0.1,*/*;q=0.1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", PrometheusTextFormatter.CONTENT_TYPE_004))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();

        String body = metricsRes.getResponse().getContentAsString();
        Map<String, String> samples = assertValidPrometheusFormatAndCollectSamples(body);

        // Curriculum totals
        assertEquals("300", samples.get("hsk_curriculum_vocabulary_entries{level=\"1\"}"));
        assertEquals("5600", samples.get("hsk_curriculum_vocabulary_entries{level=\"7-9\"}"));
        assertEquals("15", samples.get("hsk_curriculum_lessons{level=\"1\"}"));
        assertEquals("160", samples.get("hsk_curriculum_lessons{level=\"7-9\"}"));

        // Alice vocabulary & lessons
        String aliceLabels = "profile_id=\"" + aliceId + "\",profile=\"" + escapedAlice + "\"";
        assertEquals("3", samples.get("hsk_vocabulary_enrolled{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("1", samples.get("hsk_vocabulary_mastered{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("1", samples.get("hsk_vocabulary_learning{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("298", samples.get("hsk_vocabulary_unseen{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("1", samples.get("hsk_lessons_completed{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("1", samples.get("hsk_lessons_in_progress{" + aliceLabels + ",level=\"1\"}"));

        // Alice SRS & reviews
        assertEquals("1", samples.get("hsk_srs_cards_due{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_srs_cards_suspended{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_srs_cards_buried{" + aliceLabels + "}"));
        assertEquals("3", samples.get("hsk_srs_lapses_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_srs_cards{" + aliceLabels + ",card_type=\"recognition\",state=\"review\"}"));
        assertEquals("3", samples.get("hsk_srs_reviews_total{" + aliceLabels + "}"));
        assertEquals("2", samples.get("hsk_srs_reviews_today{" + aliceLabels + "}"));
        assertEquals("5", samples.get("hsk_srs_review_duration_seconds_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_srs_reviews_by_rating_total{" + aliceLabels + ",rating=\"1\"}"));
        assertEquals("0", samples.get("hsk_srs_reviews_by_rating_total{" + aliceLabels + ",rating=\"2\"}"));
        assertEquals("1", samples.get("hsk_srs_reviews_by_rating_total{" + aliceLabels + ",rating=\"3\"}"));
        assertEquals("1", samples.get("hsk_srs_reviews_by_rating_total{" + aliceLabels + ",rating=\"4\"}"));
        assertEquals("0.666667", samples.get("hsk_srs_retention_ratio{" + aliceLabels + "}"));

        // Alice streak & activity
        assertEquals("2", samples.get("hsk_study_streak_days{" + aliceLabels + "}"));
        assertEquals("2", samples.get("hsk_study_active_days_total{" + aliceLabels + "}"));

        // Alice handwriting
        assertEquals("2", samples.get("hsk_handwriting_attempts_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_handwriting_passed_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_handwriting_order_matched_total{" + aliceLabels + "}"));
        assertEquals("0.5", samples.get("hsk_handwriting_pass_ratio{" + aliceLabels + "}"));
        assertEquals("0.5", samples.get("hsk_handwriting_order_match_ratio{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_handwriting_characters_practiced{" + aliceLabels + ",level=\"1\"}"));
        assertEquals("1", samples.get("hsk_handwriting_characters_passed{" + aliceLabels + ",level=\"1\"}"));

        // Alice quizzes & mock exams
        assertEquals("2", samples.get("hsk_quizzes_completed_total{" + aliceLabels + "}"));
        assertEquals("0.9", samples.get("hsk_quiz_average_score_ratio{" + aliceLabels + "}"));
        assertEquals("2", samples.get("hsk_quiz_answers_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_quiz_answers_correct_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_mock_exams_completed_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_mock_exams_passed_total{" + aliceLabels + "}"));

        // Alice speech
        assertEquals("2", samples.get("hsk_speech_attempts_total{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_speech_passed_total{" + aliceLabels + "}"));
        assertEquals("0.5", samples.get("hsk_speech_pass_ratio{" + aliceLabels + "}"));
        assertEquals("0.7", samples.get("hsk_speech_average_score_ratio{" + aliceLabels + "}"));
        assertEquals("0.6", samples.get("hsk_speech_average_tone_score_ratio{" + aliceLabels + "}"));

        // Alice notes & word lists
        assertEquals("1", samples.get("hsk_study_notes{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_word_lists{" + aliceLabels + "}"));
        assertEquals("1", samples.get("hsk_word_list_items{" + aliceLabels + "}"));

        // Profile isolation: Default profile remains zeroed
        String defaultLabels = "profile_id=\"1\",profile=\"Default\"";
        assertEquals("0", samples.get("hsk_vocabulary_mastered{" + defaultLabels + ",level=\"1\"}"));
        assertEquals("0", samples.get("hsk_lessons_completed{" + defaultLabels + ",level=\"1\"}"));
        assertEquals("0", samples.get("hsk_srs_reviews_total{" + defaultLabels + "}"));
        assertEquals("2", samples.get("hsk_profiles"));
        assertTrue(Double.parseDouble(samples.get("hsk_database_size_bytes")) > 0.0);

        // Spring Boot convention endpoint returns the same metric format
        MvcResult actuatorRes = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", PrometheusTextFormatter.CONTENT_TYPE_004))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn();
        Map<String, String> actuatorSamples =
                assertValidPrometheusFormatAndCollectSamples(actuatorRes.getResponse().getContentAsString());
        assertEquals("300", actuatorSamples.get("hsk_curriculum_vocabulary_entries{level=\"1\"}"));
        assertEquals("2", actuatorSamples.get("hsk_profiles"));
    }

    private long createProfile(String name) throws Exception {
        String json = objectMapper.writeValueAsString(Map.of("name", name));
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
        return node.get("id").asLong();
    }

    private Map<String, String> assertValidPrometheusFormatAndCollectSamples(String body) {
        assertTrue(body.endsWith("\n"), "Prometheus payload must end with LF");
        Set<String> seenHelp = new HashSet<>();
        Set<String> seenType = new HashSet<>();
        Map<String, String> samples = new HashMap<>();

        String[] lines = body.split("\n", -1);
        for (int i = 0; i < lines.length - 1; i++) {
            String line = lines[i];
            assertFalse(line.isBlank(), "Unexpected blank line at index " + i);
            Matcher helpMatcher = HELP_LINE.matcher(line);
            if (helpMatcher.matches()) {
                assertTrue(seenHelp.add(helpMatcher.group(1)),
                        "Duplicate # HELP for " + helpMatcher.group(1));
                continue;
            }
            Matcher typeMatcher = TYPE_LINE.matcher(line);
            if (typeMatcher.matches()) {
                assertTrue(seenType.add(typeMatcher.group(1)),
                        "Duplicate # TYPE for " + typeMatcher.group(1));
                continue;
            }
            Matcher sampleMatcher = SAMPLE_LINE.matcher(line);
            assertTrue(sampleMatcher.matches(), "Invalid Prometheus line: " + line);
            String metricName = sampleMatcher.group(1);
            assertTrue(seenType.contains(metricName),
                    "Sample emitted before # TYPE for " + metricName);
            String labels = sampleMatcher.group(2) == null ? "" : sampleMatcher.group(2);
            String value = sampleMatcher.group(3);
            assertTrue(Double.isFinite(Double.parseDouble(value)),
                    "Non-finite value for " + metricName + ": " + value);
            samples.put(metricName + labels, value);
        }
        assertEquals(seenHelp, seenType, "Every metric family must declare both # HELP and # TYPE");
        return samples;
    }
}
