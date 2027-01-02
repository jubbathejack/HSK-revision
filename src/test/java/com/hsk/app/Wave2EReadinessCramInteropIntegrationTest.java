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
        "HSK_DB_PATH=/tmp/hsk-wave2e-test.db"
})
class Wave2EReadinessCramInteropIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2e-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2e-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2e-test.db-shm"));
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
    void examReadinessVelocityAndFiveAxisRadarWork() throws Exception {
        String pid = String.valueOf(createProfile("Wave2E Readiness"));
        String futureExam = LocalDate.now(ZoneOffset.UTC).plusDays(90).toString();

        mockMvc.perform(put("/api/progress/preferences")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "onboardingCompleted", true,
                                "targetHskLevel", 2,
                                "targetExamDate", futureExam,
                                "dailyMinutesGoal", 20))))
                .andExpect(status().isOk());

        // Enroll and review one HSK 2 word so velocity metrics are exercised
        MvcResult searchRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", "2")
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

        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", cardId,
                                "rating", 3,
                                "responseTimeMs", 1500))))
                .andExpect(status().isOk());

        MvcResult readinessRes = mockMvc.perform(get("/api/progress/readiness")
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetHskLevel").value(2))
                .andExpect(jsonPath("$.targetExamDate").value(futureExam))
                .andExpect(jsonPath("$.skillRadar.length()").value(5))
                .andReturn();

        JsonNode readiness = objectMapper.readTree(readinessRes.getResponse().getContentAsString());
        assertTrue(readiness.get("requiredNewPerDayForTarget").asInt() > 0);
        assertEquals("recognition", readiness.get("skillRadar").get(0).get("key").asString());
        assertEquals("listening", readiness.get("skillRadar").get(1).get("key").asString());
        assertEquals("writing", readiness.get("skillRadar").get(2).get("key").asString());
        assertEquals("speaking", readiness.get("skillRadar").get(3).get("key").asString());
        assertEquals("lessons", readiness.get("skillRadar").get(4).get("key").asString());

        // Embedded inside /api/progress/analytics as well
        mockMvc.perform(get("/api/progress/analytics")
                        .header("X-Profile-Id", pid)
                        .param("days", "90"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.examReadiness.targetHskLevel").value(2))
                .andExpect(jsonPath("$.examReadiness.skillRadar.length()").value(5));
    }

    @Test
    void cramModeReturnsHydratedCardsWithoutMutatingSrsState() throws Exception {
        long pidNum = createProfile("Wave2E Cram");
        String pid = String.valueOf(pidNum);

        Long beforeCards = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ?", Long.class, pidNum);
        Long beforeLogs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ?", Long.class, pidNum);
        assertEquals(0L, beforeCards);
        assertEquals(0L, beforeLogs);

        MvcResult levelCram = mockMvc.perform(get("/api/flashcards/cram")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceLabel").value("HSK 1"))
                .andExpect(jsonPath("$.totalReturned").value(5))
                .andReturn();
        JsonNode levelCards = objectMapper.readTree(levelCram.getResponse().getContentAsString()).get("cards");
        assertEquals(5, levelCards.size());
        assertTrue(levelCards.get(0).get("readings").size() > 0);
        assertTrue(levelCards.get(0).get("cardId").asLong() < 0, "Unenrolled cram cards use negative synthetic IDs");

        Long lessonId = jdbcTemplate.queryForObject(
                "SELECT id FROM lessons WHERE hsk_level = 1 ORDER BY lesson_number ASC LIMIT 1",
                Long.class);
        assertNotNull(lessonId);
        mockMvc.perform(get("/api/flashcards/cram")
                        .header("X-Profile-Id", pid)
                        .param("lessonId", String.valueOf(lessonId))
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards").isArray());

        Long afterCards = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ?", Long.class, pidNum);
        Long afterLogs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs WHERE profile_id = ?", Long.class, pidNum);
        assertEquals(0L, afterCards, "Cram Mode must not enroll SRS cards");
        assertEquals(0L, afterLogs, "Cram Mode must not write review logs");
    }

    @Test
    void interopExportAndImportSupportsPlecoSkritterAnkiAndBlocksXxe() throws Exception {
        long pidNum = createProfile("Wave2E Interop");
        String pid = String.valueOf(pidNum);

        // Exports for all 4 formats
        MvcResult txtExp = mockMvc.perform(get("/api/interop/export")
                        .header("X-Profile-Id", pid)
                        .param("format", "pleco_txt")
                        .param("scope", "level")
                        .param("level", "1"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(txtExp.getResponse().getContentAsString().startsWith("//HSK 3.0 - HSK 1"));

        MvcResult xmlExp = mockMvc.perform(get("/api/interop/export")
                        .header("X-Profile-Id", pid)
                        .param("format", "pleco_xml")
                        .param("scope", "level")
                        .param("level", "1"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(xmlExp.getResponse().getContentAsString().contains("<plecoflash"));

        MvcResult csvExp = mockMvc.perform(get("/api/interop/export")
                        .header("X-Profile-Id", pid)
                        .param("format", "skritter_csv")
                        .param("scope", "level")
                        .param("level", "1"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(csvExp.getResponse().getContentAsString().startsWith("Simplified,Traditional,Pinyin,Definition,HSK_Level"));

        MvcResult tsvExp = mockMvc.perform(get("/api/interop/export")
                        .header("X-Profile-Id", pid)
                        .param("format", "anki_tsv")
                        .param("scope", "level")
                        .param("level", "1"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(tsvExp.getResponse().getContentAsString().startsWith("#separator:tab"));

        // Dry-run Pleco .txt import (zero DB writes)
        String plecoTxt = "//Imported Unit\n你好\tnǐ hǎo\thello\n学习\txuéxí\tto study\n不存在词\tx\tmissing\n";
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", plecoTxt,
                                "format", "auto",
                                "listName", "Dry Run List",
                                "enrollSrs", true,
                                "dryRun", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detectedFormat").value("pleco_txt"))
                .andExpect(jsonPath("$.dryRun").value(true))
                .andExpect(jsonPath("$.matchedCount").value(2))
                .andExpect(jsonPath("$.unmatchedCount").value(1))
                .andExpect(jsonPath("$.addedToListCount").value(0));

        assertEquals(0L, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM word_lists WHERE profile_id = ?", Long.class, pidNum));

        // Commit Pleco .txt import into list + SRS
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", plecoTxt,
                                "format", "auto",
                                "listName", "Pleco Imports",
                                "enrollSrs", true,
                                "dryRun", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedCount").value(2))
                .andExpect(jsonPath("$.addedToListCount").value(2))
                .andExpect(jsonPath("$.enrolledCardsCount").value(2))
                .andExpect(jsonPath("$.targetListName").value("Pleco Imports"));

        // Traditional Pleco XML maps 學習 -> 学习
        String tradXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><plecoflash><cards>"
                + "<card><entry><headword charset=\"tc\">學習</headword></entry></card>"
                + "</cards></plecoflash>";
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", tradXml,
                                "format", "pleco_xml",
                                "dryRun", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedCount").value(1))
                .andExpect(jsonPath("$.sampleMatched[0].simplified").value("学习"));

        // Skritter CSV & Anki TSV import
        String csvText = "Simplified,Traditional,Pinyin,Definition,HSK_Level\n谢谢,謝謝,xièxie,thanks,1\n";
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", csvText,
                                "format", "skritter_csv",
                                "dryRun", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedCount").value(1));

        String tsvText = "#separator:tab\n#html:false\n<b>你好</b>\tnǐ hǎo\thello\t你好！\tHSK_1\n";
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", tsvText,
                                "format", "anki_tsv",
                                "dryRun", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchedCount").value(1));

        // XXE attack payload must be rejected with HTTP 400
        String xxePayload = "<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                + "<plecoflash><cards><card><entry><headword>&xxe;</headword></entry></card></cards></plecoflash>";
        mockMvc.perform(post("/api/interop/import")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "content", xxePayload,
                                "format", "pleco_xml",
                                "dryRun", true))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void phase2EStaticAssetsRemainOfflineAndCspSafe() throws Exception {
        Path staticRoot = Path.of("src/main/resources/static");
        List<String> jsFiles = List.of(
                "js/audio.js",
                "js/mini-player.js",
                "js/interop.js",
                "js/analytics.js");
        for (String rel : jsFiles) {
            String content = Files.readString(staticRoot.resolve(rel), StandardCharsets.UTF_8);
            assertFalse(content.contains(".innerHTML"), rel + " must not use .innerHTML");
            assertFalse(content.contains("https://"), rel + " must not reference external https:// URLs");
            assertFalse(content.contains("style="), rel + " must not emit inline style= attributes");
        }

        String swContent = Files.readString(staticRoot.resolve("sw.js"), StandardCharsets.UTF_8);
        assertTrue(swContent.contains("hsk-pwa-v22"), "sw.js must be bumped to hsk-pwa-v22");
        assertTrue(swContent.contains("'/js/interop.js'"));
        assertTrue(swContent.contains("'/js/mini-player.js'"));
        assertFalse(swContent.contains("https://"));
    }
}
