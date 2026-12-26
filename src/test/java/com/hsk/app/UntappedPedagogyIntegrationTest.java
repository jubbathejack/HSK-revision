package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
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

/**
 * End-to-end integration tests covering etymology & component strokes, SRS learn-ahead relearning
 * & sibling burying, Mock Exam level-specific validity & timer integrity, sentence reordering,
 * and Reader i+1 mining & corpus feed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-untapped-pedagogy-test.db"
})
class UntappedPedagogyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-untapped-pedagogy-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-untapped-pedagogy-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-untapped-pedagogy-test.db-shm"));
    }

    private String createProfile(String name) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name))))
                .andExpect(status().isCreated())
                .andReturn();
        return String.valueOf(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong());
    }

    private long firstEntryIdAtLevel(int level) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = ? ORDER BY source_order ASC LIMIT 1",
                Long.class,
                level);
        assertNotNull(id);
        return id;
    }

    @Test
    void handwritingCharacterExposesEtymologyAndStrokeComponents() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/handwriting/character").param("char", "妈"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.character").value("妈"))
                .andExpect(jsonPath("$.etymology.type").value("pictophonetic"))
                .andExpect(jsonPath("$.etymology.phonetic").value("马"))
                .andExpect(jsonPath("$.etymology.semantic").value("女"))
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        assertFalse(json.get("etymology").get("hint").asString().isBlank());
        assertEquals(json.get("strokeCount").asInt(), json.get("strokeComponents").size());
        Set<Integer> comps = new HashSet<>();
        for (JsonNode c : json.get("strokeComponents")) {
            comps.add(c.asInt());
        }
        assertTrue(comps.size() >= 2, "妈 should map strokes to at least 2 distinct components");
    }

    @Test
    void srsSiblingBuryingAndLearnAheadRelearningWork() throws Exception {
        String pid = createProfile("PedagogySrsLearner");
        long entryId = firstEntryIdAtLevel(2);

        // Enroll same HSK 2 entry in both recognition and recall
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId, "cardType", "recognition"))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId, "cardType", "recall"))))
                .andExpect(status().isOk());

        // Set daily review limit = 1 so learn-ahead relearning fallback is exercised right after rating Again
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 10,
                                "dailyReviewLimit", 1,
                                "preferredScheduler", "sm2",
                                "leechThreshold", 6,
                                "burySiblings", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.burySiblings").value(true));

        // Sibling dedupe: cardType=all returns at most 1 card for entryId
        MvcResult s1 = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andReturn();
        long firstCardId = objectMapper.readTree(s1.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        // Rating Again (1) buries the sibling card until tomorrow AND places firstCard in relearning
        MvcResult revRes = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", firstCardId,
                                "rating", 1,
                                "responseTimeMs", 500))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.siblingsBuried").value(1))
                .andReturn();
        assertEquals(1, objectMapper.readTree(revRes.getResponse().getContentAsString()).get("siblingsBuried").asInt());

        // Next session must still serve the learn-ahead relearning card even though dailyReviewLimit=1 is reached
        MvcResult s2 = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buriedCount").value(1))
                .andReturn();
        JsonNode s2Cards = objectMapper.readTree(s2.getResponse().getContentAsString()).get("cards");
        boolean foundRelearning = false;
        for (JsonNode c : s2Cards) {
            if (c.get("cardId").asLong() == firstCardId) {
                foundRelearning = true;
            }
        }
        assertTrue(foundRelearning, "Missed card should immediately reappear via learn-ahead window");

        // Disabling burySiblings prevents burying on future reviews
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 10,
                                "dailyReviewLimit", 10,
                                "preferredScheduler", "sm2",
                                "leechThreshold", 6,
                                "burySiblings", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.burySiblings").value(false));

        long entryId2 = jdbcTemplate.queryForObject(
                "SELECT id FROM hsk_entries WHERE hsk_level = 2 ORDER BY source_order ASC LIMIT 1 OFFSET 1",
                Long.class);
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId2, "cardType", "recognition"))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId2, "cardType", "recall"))))
                .andExpect(status().isOk());
        Long recCard2 = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = 'recognition'",
                Long.class, Long.parseLong(pid), entryId2);
        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", recCard2, "rating", 3, "responseTimeMs", 600))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.siblingsBuried").value(0));
    }

    @Test
    void mockExamEnforcesLevelSpecificValidityAndTimedOutFlag() throws Exception {
        String pid = createProfile("MockValidityLearner");

        // HSK 1: Reading keeps pinyin hints and strips audio; Writing shows targetCharacters
        MvcResult l1Res = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 1, "questionCount", 12, "timeLimitSeconds", 120))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode l1Json = objectMapper.readTree(l1Res.getResponse().getContentAsString());
        for (JsonNode q : l1Json.get("questions")) {
            String sec = q.get("section").asString();
            if ("reading".equals(sec)) {
                assertFalse(q.get("hintText").asString().isBlank(), "HSK 1 reading should keep pinyin hints");
                assertTrue(q.get("audioClipKey") == null || q.get("audioClipKey").isNull());
            } else if ("writing".equals(sec)) {
                assertFalse(q.get("targetCharacters").isEmpty(), "HSK 1 writing should show characters");
            }
        }

        // HSK 4: Reading hides pinyin & audio; Writing hides target chars; Cloze masks all occurrences
        MvcResult l4Res = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 4, "questionCount", 15, "timeLimitSeconds", 60))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode l4Json = objectMapper.readTree(l4Res.getResponse().getContentAsString());
        long l4SessionId = l4Json.get("sessionId").asLong();
        Map<Integer, String> expectedByIdx = new HashMap<>();
        jdbcTemplate.query(
                "SELECT question_index, expected_answer FROM mock_exam_questions WHERE session_id = ?",
                rs -> {
                    expectedByIdx.put(rs.getInt("question_index"), rs.getString("expected_answer"));
                },
                l4SessionId);

        for (JsonNode q : l4Json.get("questions")) {
            String sec = q.get("section").asString();
            int idx = q.get("questionIndex").asInt();
            if ("reading".equals(sec)) {
                assertEquals("", q.get("hintText").asString(), "HSK 4 reading must hide pinyin");
                assertTrue(q.get("audioClipKey") == null || q.get("audioClipKey").isNull());
            } else if ("writing".equals(sec)) {
                assertTrue(q.get("targetChar") == null || q.get("targetChar").isNull());
                assertTrue(q.get("targetWord") == null || q.get("targetWord").isNull());
                assertTrue(q.get("targetCharacters").isEmpty());
                assertTrue(q.get("targetCharacterCount").asInt() >= 1);
            } else if ("cloze".equals(sec)) {
                String expectedWord = expectedByIdx.get(idx);
                assertFalse(q.get("promptText").asString().contains(expectedWord),
                        "Cloze prompt must mask all occurrences of target word");
            }
        }

        // Submitting with elapsedSeconds > timeLimitSeconds + 15 flags timedOut=true
        mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l4SessionId,
                                "elapsedSeconds", 90,
                                "answers", List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timedOut").value(true));
    }

    @Test
    void sentenceReorderWorksInDedicatedAndMixedModesAndExcludedFromLessonCheckpoints() throws Exception {
        String pid = createProfile("ReorderLearner");

        MvcResult startRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 2, "mode", "sentence_reorder", "count", 3, "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode startJson = objectMapper.readTree(startRes.getResponse().getContentAsString());
        long sessionId = startJson.get("sessionId").asLong();
        JsonNode questions = startJson.get("questions");
        assertTrue(questions.size() >= 1, "Expected at least 1 HSK 2 sentence_reorder question");

        String expectedSentence = jdbcTemplate.queryForObject(
                "SELECT expected_answer FROM quiz_session_questions WHERE session_id = ? AND question_index = 0",
                String.class, sessionId);
        JsonNode q0 = questions.get(0);
        int optCount = q0.get("options").size();
        assertTrue(optCount >= 4 && optCount <= 8);
        StringBuilder shuffledJoined = new StringBuilder();
        for (JsonNode tok : q0.get("options")) {
            shuffledJoined.append(tok.asString());
        }
        assertNotEquals(expectedSentence, shuffledJoined.toString(), "Shuffled tiles must differ from canonical order");

        // Submit exact canonical sentence with added Chinese punctuation -> must grade correct
        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", sessionId,
                                "answers", List.of(Map.of(
                                        "entryId", q0.get("entryId").asLong(),
                                        "questionType", "sentence_reorder",
                                        "promptText", q0.get("promptText").asString(),
                                        "submittedAnswer", expectedSentence + "。"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].correct").value(true));

        // Submit wrong order -> must grade incorrect
        MvcResult start2 = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 2, "mode", "sentence_reorder", "count", 1, "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode s2Json = objectMapper.readTree(start2.getResponse().getContentAsString());
        JsonNode q20 = s2Json.get("questions").get(0);
        StringBuilder wrongOrder = new StringBuilder();
        for (JsonNode tok : q20.get("options")) {
            wrongOrder.append(tok.asString());
        }
        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", s2Json.get("sessionId").asLong(),
                                "answers", List.of(Map.of(
                                        "entryId", q20.get("entryId").asLong(),
                                        "questionType", "sentence_reorder",
                                        "promptText", q20.get("promptText").asString(),
                                        "submittedAnswer", wrongOrder.toString()))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results[0].correct").value(false));

        // Mixed mode (12 questions) includes sentence_reorder
        MvcResult mixedRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 2, "mode", "mixed", "count", 12, "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        boolean mixedHasReorder = false;
        for (JsonNode q : objectMapper.readTree(mixedRes.getResponse().getContentAsString()).get("questions")) {
            if ("sentence_reorder".equals(q.get("questionType").asString())) {
                mixedHasReorder = true;
            }
        }
        assertTrue(mixedHasReorder, "Mixed mode should include sentence_reorder");

        // Lesson checkpoint quiz (HSK 2) must NOT include sentence_reorder
        Long lessonId = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 2 ORDER BY lesson_number ASC LIMIT 1",
                Long.class);
        assertNotNull(lessonId);
        MvcResult cpRes = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .param("count", "10"))
                .andExpect(status().isOk())
                .andReturn();
        for (JsonNode q : objectMapper.readTree(cpRes.getResponse().getContentAsString()).get("questions")) {
            assertNotEquals("sentence_reorder", q.get("questionType").asString(),
                    "Lesson checkpoint quizzes must not include sentence_reorder");
        }
    }

    @Test
    void readerAnalyzeReturnsIPlusOneAndCorpusFeedResponds() throws Exception {
        String pid = createProfile("ReaderI1Learner");
        // Mark 我, 今天, 去 as reviewed so a sentence like "我今天去超市。" has exactly 1 unseen word ("超市")
        for (String word : List.of("我", "今天", "去")) {
            Long id = jdbcTemplate.queryForObject(
                    "SELECT id FROM hsk_entries WHERE simplified = ? ORDER BY hsk_level ASC LIMIT 1",
                    Long.class, word);
            if (id == null) {
                continue;
            }
            mockMvc.perform(post("/api/flashcards/enroll")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "entryId", id, "cardType", "recognition"))))
                    .andExpect(status().isOk());
            Long cardId = jdbcTemplate.queryForObject(
                    "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = 'recognition'",
                    Long.class, Long.parseLong(pid), id);
            mockMvc.perform(post("/api/flashcards/review")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "cardId", cardId, "rating", 4, "responseTimeMs", 400))))
                    .andExpect(status().isOk());
        }

        MvcResult analyzeRes = mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "我今天去超市。"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode analyzed = objectMapper.readTree(analyzeRes.getResponse().getContentAsString());
        assertEquals(1, analyzed.get("iPlusOneSentences").size());
        assertEquals("超市", analyzed.get("iPlusOneSentences").get(0).get("targetWord").asString());
        assertTrue(analyzed.get("miningCandidates").size() >= 1);
        assertTrue(analyzed.get("miningCandidates").get(0).get("inIPlusOne").asBoolean());

        mockMvc.perform(get("/api/reader/i-plus-one")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value(1))
                .andExpect(jsonPath("$.sentences").isArray());
    }
}
