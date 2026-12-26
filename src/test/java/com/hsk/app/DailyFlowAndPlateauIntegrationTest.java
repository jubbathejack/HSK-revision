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

import com.hsk.app.lesson.LessonSeeder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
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
 * End-to-end integration tests covering Today's Study Plan, Measure-Word/Collocation drills,
 * Polyphone reading drills, and authored HSK 4–9 grammar notes with LessonSeeder refresh.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-daily-flow-test.db",
        "HSK_AUDIO_DIR=/tmp/hsk-daily-flow-audio"
})
class DailyFlowAndPlateauIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LessonSeeder lessonSeeder;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-daily-flow-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-daily-flow-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-daily-flow-test.db-shm"));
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

    @Test
    void dailyPlanReflectsActivityAndIsolatesProfiles() throws Exception {
        String profileA = createProfile("DailyPlanA");
        String profileB = createProfile("DailyPlanB");

        MvcResult initialRes = mockMvc.perform(get("/api/progress/daily-plan")
                        .header("X-Profile-Id", profileA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalSteps").value(4))
                .andExpect(jsonPath("$.completedSteps").value(0))
                .andExpect(jsonPath("$.recommendedLevel").value(1))
                .andReturn();
        JsonNode initialPlan = objectMapper.readTree(initialRes.getResponse().getContentAsString());
        Set<String> stepIds = new HashSet<>();
        for (JsonNode step : initialPlan.get("steps")) {
            stepIds.add(step.get("id").asString());
        }
        assertEquals(Set.of("srs_review", "next_lesson", "plateau_drill", "handwriting_practice"), stepIds);

        // Complete a measure_word quiz and advance a lesson on Profile A.
        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 4,
                                "mode", "measure_word",
                                "count", 2,
                                "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode session = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        long sessionId = session.get("sessionId").asLong();
        List<Map<String, Object>> answers = new ArrayList<>();
        for (JsonNode q : session.get("questions")) {
            answers.add(Map.of(
                    "entryId", q.get("entryId").asLong(),
                    "questionType", q.get("questionType").asString(),
                    "promptText", q.get("promptText").asString(),
                    "submittedAnswer", q.get("options").get(0).asString()));
        }
        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", sessionId,
                                "answers", answers))))
                .andExpect(status().isOk());

        long lessonId = initialPlan.get("steps").get(1).get("lessonId").asLong();
        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .header("X-Profile-Id", profileA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("currentStep", 1))))
                .andExpect(status().isOk());

        MvcResult updatedRes = mockMvc.perform(get("/api/progress/daily-plan")
                        .header("X-Profile-Id", profileA))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode updatedPlan = objectMapper.readTree(updatedRes.getResponse().getContentAsString());
        assertTrue(updatedPlan.get("completedSteps").asInt() >= 2);
        for (JsonNode step : updatedPlan.get("steps")) {
            String id = step.get("id").asString();
            if ("plateau_drill".equals(id) || "next_lesson".equals(id)) {
                assertTrue(step.get("completed").asBoolean(), id + " should be completed on Profile A");
            }
        }

        // Profile B must remain completely isolated.
        mockMvc.perform(get("/api/progress/daily-plan")
                        .header("X-Profile-Id", profileB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedSteps").value(0));
    }

    @Test
    void measureWordDrillGeneratesUnambiguousQuestionsAndGradesAuthoritatively() throws Exception {
        String pid = createProfile("MeasureWordLearner");
        MvcResult startRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 4,
                                "mode", "measure_word",
                                "count", 6,
                                "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode session = objectMapper.readTree(startRes.getResponse().getContentAsString());
        long sessionId = session.get("sessionId").asLong();
        JsonNode questions = session.get("questions");
        assertEquals(6, questions.size());

        List<Map<String, Object>> answers = new ArrayList<>();
        for (JsonNode q : questions) {
            assertEquals("measure_word", q.get("questionType").asString());
            assertTrue(q.get("promptText").asString().startsWith("一 ___ "));
            JsonNode opts = q.get("options");
            assertEquals(4, opts.size());
            Set<String> uniqueOpts = new HashSet<>();
            for (JsonNode opt : opts) {
                uniqueOpts.add(opt.asString());
            }
            assertEquals(4, uniqueOpts.size());
            answers.add(Map.of(
                    "entryId", q.get("entryId").asLong(),
                    "questionType", "measure_word",
                    "promptText", q.get("promptText").asString(),
                    "submittedAnswer", opts.get(0).asString()));
        }

        MvcResult submitRes = mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", sessionId,
                                "answers", answers))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode graded = objectMapper.readTree(submitRes.getResponse().getContentAsString());
        assertEquals(6, graded.get("totalQuestions").asInt());
        for (JsonNode r : graded.get("results")) {
            assertFalse(r.get("expectedAnswer").asString().isBlank());
            assertTrue(r.get("explanation").asString().contains("Valid CL:"),
                    "Expected Valid CL explanation: " + r.get("explanation").asString());
        }
    }

    @Test
    void polyphoneDrillGeneratesContrastReadingsWithoutLeakingPinyin() throws Exception {
        String pid = createProfile("PolyphoneLearner");
        MvcResult startRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 4,
                                "mode", "polyphone",
                                "count", 6,
                                "focusWeak", false))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode session = objectMapper.readTree(startRes.getResponse().getContentAsString());
        long sessionId = session.get("sessionId").asLong();
        JsonNode questions = session.get("questions");
        assertEquals(6, questions.size());

        List<Map<String, Object>> answers = new ArrayList<>();
        for (JsonNode q : questions) {
            assertEquals("polyphone", q.get("questionType").asString());
            assertTrue(q.get("promptText").asString().contains("Reading of 【"));
            assertTrue(q.get("audioClipKey").isNull(), "Polyphone drill must not expose pre-submit audio");
            JsonNode opts = q.get("options");
            assertTrue(opts.size() >= 2 && opts.size() <= 4);

            long entryId = q.get("entryId").asLong();
            String pinyinTone = jdbcTemplate.queryForObject(
                    "SELECT pinyin_tone FROM hsk_entry_readings WHERE entry_id = ? AND is_primary = 1",
                    String.class,
                    entryId);
            assertNotNull(pinyinTone);
            assertFalse(q.get("hintText").asString().contains(pinyinTone),
                    "Hint must not leak target pinyin: " + q.get("hintText").asString());

            answers.add(Map.of(
                    "entryId", entryId,
                    "questionType", "polyphone",
                    "promptText", q.get("promptText").asString(),
                    "submittedAnswer", opts.get(0).asString()));
        }

        MvcResult submitRes = mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", sessionId,
                                "answers", answers))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode graded = objectMapper.readTree(submitRes.getResponse().getContentAsString());
        assertEquals(6, graded.get("totalQuestions").asInt());
        for (JsonNode r : graded.get("results")) {
            assertTrue(r.get("explanation").asString().contains("Contrast:"),
                    "Expected Contrast reading example: " + r.get("explanation").asString());
        }
    }

    @Test
    void upperLevelLessonsHaveAuthoredGrammarNotesAndSeederRefreshesExistingDb() throws Exception {
        String pid = createProfile("GrammarRefreshLearner");
        for (int level : List.of(4, 5, 6, 7)) {
            MvcResult dirRes = mockMvc.perform(get("/api/lessons")
                            .param("level", String.valueOf(level))
                            .header("X-Profile-Id", pid))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode dir = objectMapper.readTree(dirRes.getResponse().getContentAsString());
            long firstLessonId = dir.get("lessons").get(0).get("id").asLong();

            MvcResult detailRes = mockMvc.perform(get("/api/lessons/" + firstLessonId)
                            .header("X-Profile-Id", pid))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode detail = objectMapper.readTree(detailRes.getResponse().getContentAsString());
            JsonNode notes = detail.get("grammarNotes");
            assertTrue(notes.size() >= 2, "Level " + level + " lesson should have >= 2 grammar notes");
            for (JsonNode n : notes) {
                String title = n.get("title").asString();
                assertFalse(title.contains("Collocation & Register"), "Unexpected boilerplate title: " + title);
                assertFalse(title.contains("Contextual Sentence Synthesis"),
                        "Unexpected boilerplate title: " + title);
            }
        }

        // Verify LessonSeeder refreshes stale boilerplate grammar notes while keeping lesson_progress.
        Long hsk4LessonId = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 4 ORDER BY lesson_number ASC LIMIT 1",
                Long.class);
        assertNotNull(hsk4LessonId);
        mockMvc.perform(post("/api/lessons/" + hsk4LessonId + "/progress")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("currentStep", 2, "vocabReviewed", true))))
                .andExpect(status().isOk());

        jdbcTemplate.update(
                "UPDATE lessons SET grammar_notes_json = ? WHERE id = ?",
                "[{\"title\":\"Legacy: Collocation & Register\",\"pattern\":\"p\",\"explanation\":\"e\",\"examples\":[]}]",
                hsk4LessonId);

        lessonSeeder.run(new DefaultApplicationArguments());

        String refreshedJson = jdbcTemplate.queryForObject(
                "SELECT grammar_notes_json FROM lessons WHERE id = ?",
                String.class,
                hsk4LessonId);
        assertNotNull(refreshedJson);
        assertFalse(refreshedJson.contains("Collocation & Register"));
        JsonNode refreshedNotes = objectMapper.readTree(refreshedJson);
        assertTrue(refreshedNotes.size() >= 2);

        MvcResult progressCheck = mockMvc.perform(get("/api/lessons/" + hsk4LessonId)
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode progNode = objectMapper.readTree(progressCheck.getResponse().getContentAsString()).get("progress");
        assertEquals(2, progNode.get("currentStep").asInt());
        assertTrue(progNode.get("vocabReviewed").asBoolean());
    }
}
