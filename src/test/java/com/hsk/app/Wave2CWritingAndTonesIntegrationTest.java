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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
        "HSK_DB_PATH=/tmp/hsk-wave2c-test.db"
})
class Wave2CWritingAndTonesIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2c-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2c-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2c-test.db-shm"));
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

    private JsonNode fetchHskEntry(int level, int index) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", String.valueOf(level))
                        .param("limit", String.valueOf(index + 1)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode results = objectMapper.readTree(res.getResponse().getContentAsString()).get("hskResults");
        assertTrue(results.size() > index);
        return results.get(index);
    }

    @Test
    void toneDrawFacetEnrollmentBuryingNudgeAndBackupRoundTripWork() throws Exception {
        String pid = String.valueOf(createProfile("Wave2C ToneDraw"));
        String importPid = String.valueOf(createProfile("Wave2C ToneDraw Import"));
        long entryId = fetchHskEntry(1, 0).get("id").asLong();

        // Save tone_draw inside defaultFacets
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 20,
                                "dailyReviewLimit", 40,
                                "preferredScheduler", "sm2",
                                "leechThreshold", 6,
                                "burySiblings", true,
                                "defaultFacets", List.of("recognition", "tone_draw"),
                                "desiredRetention", 0.90))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultFacets[1]").value("tone_draw"));

        // Enroll recognition, tone_draw, speaking, listening
        MvcResult enrollRes = mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition", "tone_draw", "speaking", "listening")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(true))
                .andReturn();

        JsonNode facets = objectMapper.readTree(enrollRes.getResponse().getContentAsString()).get("facets");
        long recognitionId = -1;
        long toneDrawId = -1;
        long speakingId = -1;
        long listeningId = -1;
        for (JsonNode f : facets) {
            switch (f.get("cardType").asString()) {
                case "recognition" -> recognitionId = f.get("cardId").asLong();
                case "tone_draw" -> toneDrawId = f.get("cardId").asLong();
                case "speaking" -> speakingId = f.get("cardId").asLong();
                case "listening" -> listeningId = f.get("cardId").asLong();
                default -> { }
            }
        }
        assertTrue(recognitionId > 0 && toneDrawId > 0 && speakingId > 0 && listeningId > 0);

        // Session query specifically for tone_draw returns the card
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("cardType", "tone_draw"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].cardType").value("tone_draw"));

        // Reviewing passive recognition must NOT bury tone_draw
        MvcResult recReview = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", recognitionId,
                                "rating", 3,
                                "responseTimeMs", 900))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode recBuried = objectMapper.readTree(recReview.getResponse().getContentAsString()).get("buriedCardIds");
        boolean toneDrawBuriedByRec = false;
        for (JsonNode id : recBuried) {
            if (id.asLong() == toneDrawId) {
                toneDrawBuriedByRec = true;
            }
        }
        assertFalse(toneDrawBuriedByRec, "Passive recognition must not bury tone_draw");

        // Make listening eligible for cross-skill nudge (review state due within 2 days)
        String soonDue = Instant.now().plus(1, ChronoUnit.DAYS).toString();
        jdbcTemplate.update(
                "UPDATE srs_cards SET state = 'review', interval_days = 4, due_at = ? WHERE id = ?",
                soonDue, listeningId);

        // Passing tone_draw nudges listening and buries speaking/listening
        MvcResult toneReview = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", toneDrawId,
                                "rating", 3,
                                "responseTimeMs", 1200))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode toneBody = objectMapper.readTree(toneReview.getResponse().getContentAsString());
        assertTrue(toneBody.get("crossSkillNudged").asBoolean(), "Passing tone_draw should trigger cross-skill nudge");

        // Speaking buries tone_draw
        jdbcTemplate.update("UPDATE srs_cards SET buried_until = NULL WHERE id = ?", toneDrawId);
        jdbcTemplate.update("UPDATE srs_cards SET buried_until = NULL WHERE id = ?", speakingId);
        MvcResult spkReview = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", speakingId,
                                "rating", 3,
                                "responseTimeMs", 1100))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode spkBuried = objectMapper.readTree(spkReview.getResponse().getContentAsString()).get("buriedCardIds");
        boolean toneDrawBuriedBySpk = false;
        for (JsonNode id : spkBuried) {
            if (id.asLong() == toneDrawId) {
                toneDrawBuriedBySpk = true;
            }
        }
        assertTrue(toneDrawBuriedBySpk, "Speaking review should bury tone_draw");

        // JSON backup export/import round-trip preserves tone_draw card and defaultFacets
        MvcResult exportRes = mockMvc.perform(get("/api/progress/export")
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        String backupJson = exportRes.getResponse().getContentAsString();
        assertTrue(backupJson.contains("\"tone_draw\""));

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", importPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupJson))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/flashcards/words/" + entryId)
                        .header("X-Profile-Id", importPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultFacets[1]").value("tone_draw"));
        Integer importedToneDrawCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ? AND card_type = 'tone_draw'",
                Integer.class, Long.parseLong(importPid));
        assertNotNull(importedToneDrawCount);
        assertEquals(1, importedToneDrawCount);
    }

    @Test
    void handwritingEvaluatePersistsFailedStrokeIndicesAndIsolatesProfiles() throws Exception {
        String pidA = String.valueOf(createProfile("Wave2C Writer A"));
        String pidB = String.valueOf(createProfile("Wave2C Writer B"));

        // Fetch canonical medians for 好
        MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                        .header("X-Profile-Id", pidA)
                        .param("char", "好"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode charNode = objectMapper.readTree(charRes.getResponse().getContentAsString());
        JsonNode medians = charNode.get("medians");
        assertTrue(medians.size() >= 3);

        List<List<Map<String, Double>>> strokes = new java.util.ArrayList<>();
        for (JsonNode m : medians) {
            List<Map<String, Double>> pts = new java.util.ArrayList<>();
            for (JsonNode pt : m) {
                pts.add(Map.of("x", pt.get("x").asDouble(), "y", pt.get("y").asDouble()));
            }
            strokes.add(pts);
        }

        // Submit twice with client-reported missedStrokeIndices: [0]
        String payload = objectMapper.writeValueAsString(Map.of(
                "character", "好",
                "mode", "guided",
                "strokes", strokes,
                "missedStrokeIndices", List.of(0)));

        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        // After 1 miss, stroke 0 should not yet be flagged (threshold >= 2)
        mockMvc.perform(get("/api/handwriting/character")
                        .header("X-Profile-Id", pidA)
                        .param("char", "好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weakStrokeIndices.length()").value(0));

        // Second attempt missing stroke 0 -> now flagged!
        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/handwriting/character")
                        .header("X-Profile-Id", pidA)
                        .param("char", "好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weakStrokeIndices[0]").value(0));

        // Profile B must remain completely isolated (empty weakStrokeIndices)
        mockMvc.perform(get("/api/handwriting/character")
                        .header("X-Profile-Id", pidB)
                        .param("char", "好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weakStrokeIndices.length()").value(0));
    }

    @Test
    void phase2cStaticAssetsAreOfflineAndStrictCspCompliant() throws Exception {
        for (String path : List.of(
                "/js/stroke-matcher.js",
                "/js/tone-canvas.js",
                "/js/worksheet.js",
                "/js/canvas.js",
                "/js/canvas-settings.js",
                "/js/multi-char-writer.js")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString(".innerHTML"))))
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString("style="))));
        }

        mockMvc.perform(get("/sw.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.matchesPattern("(?s).*const CACHE_VERSION = 'hsk-pwa-v(2[0-9]|[3-9][0-9])'.*")))
                .andExpect(content().string(containsString("/js/stroke-matcher.js")))
                .andExpect(content().string(containsString("/js/tone-canvas.js")))
                .andExpect(content().string(containsString("/js/worksheet.js")));
    }
}
