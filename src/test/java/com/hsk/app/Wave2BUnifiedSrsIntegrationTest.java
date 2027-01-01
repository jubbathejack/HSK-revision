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
        "HSK_DB_PATH=/tmp/hsk-wave2b-test.db"
})
class Wave2BUnifiedSrsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2b-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2b-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2b-test.db-shm"));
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
    void unifiedWordEnrollmentFacetToggleDefaultFacetsAndDesiredRetentionWork() throws Exception {
        String pid = String.valueOf(createProfile("Wave2B Settings & Facets"));
        long entryId = fetchHskEntry(1, 0).get("id").asLong();

        // Unseen word status before enrollment
        mockMvc.perform(get("/api/flashcards/words/" + entryId).header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(false))
                .andExpect(jsonPath("$.masteryTier").value("unseen"))
                .andExpect(jsonPath("$.markedKnown").value(false));

        // Save defaultFacets + FSRS desiredRetention = 0.85
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 20,
                                "dailyReviewLimit", 40,
                                "preferredScheduler", "fsrs",
                                "leechThreshold", 6,
                                "burySiblings", true,
                                "defaultFacets", List.of("recognition", "listening"),
                                "desiredRetention", 0.85))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desiredRetention").value(0.85))
                .andExpect(jsonPath("$.defaultFacets.length()").value(2));

        // Enroll without explicit facets -> uses defaultFacets
        MvcResult enrollDefaultRes = mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("entryId", entryId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(true))
                .andExpect(jsonPath("$.masteryTier").value("seen"))
                .andReturn();
        JsonNode defaultFacets = objectMapper.readTree(enrollDefaultRes.getResponse().getContentAsString())
                .get("enabledFacets");
        assertEquals(2, defaultFacets.size());

        // Compare FSRS Good (3) preview at 0.85 vs 0.95 desiredRetention
        MvcResult lowRetSession = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andReturn();
        String lowRetGood = objectMapper.readTree(lowRetSession.getResponse().getContentAsString())
                .get("cards").get(0).get("intervalPreviews").get("3").asText();

        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 20,
                                "dailyReviewLimit", 40,
                                "preferredScheduler", "fsrs",
                                "leechThreshold", 6,
                                "burySiblings", true,
                                "defaultFacets", List.of("recognition"),
                                "desiredRetention", 0.95))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desiredRetention").value(0.95));

        MvcResult highRetSession = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andReturn();
        String highRetGood = objectMapper.readTree(highRetSession.getResponse().getContentAsString())
                .get("cards").get(0).get("intervalPreviews").get("3").asText();
        int lowDays = Integer.parseInt(lowRetGood.replaceAll("[^0-9]", ""));
        int highDays = Integer.parseInt(highRetGood.replaceAll("[^0-9]", ""));
        assertTrue(lowDays > highDays,
                "Expected lower desiredRetention (0.85=" + lowRetGood + ") to schedule longer interval than 0.95=" + highRetGood);

        // replaceFacets suspends listening and keeps only recognition + cloze
        MvcResult replaceRes = mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition", "cloze"),
                                "replaceFacets", true))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode replacedJson = objectMapper.readTree(replaceRes.getResponse().getContentAsString());
        assertEquals(2, replacedJson.get("enabledFacets").size());
        boolean listeningSuspended = false;
        for (JsonNode f : replacedJson.get("facets")) {
            if ("listening".equals(f.get("cardType").asText())) {
                listeningSuspended = f.get("suspended").asBoolean();
            }
        }
        assertTrue(listeningSuspended, "Expected listening facet to be suspended when omitted from replaceFacets");

        // replaceFacets with empty list pauses all facets without re-adding suspended ones
        MvcResult pauseAllRes = mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of(),
                                "replaceFacets", true))))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals(0, objectMapper.readTree(pauseAllRes.getResponse().getContentAsString())
                .get("enabledFacets").size());
    }

    @Test
    void oneTMinedSentenceContextRoundTripsOnClozeAndRecognitionSessions() throws Exception {
        String pid = String.valueOf(createProfile("Wave2B 1T Cloze"));
        JsonNode entry = fetchHskEntry(1, 0);
        long entryId = entry.get("id").asLong();
        String simplified = entry.get("simplified").asText();
        String minedZh = "今天我学习了" + simplified + "这个词。";

        mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition", "cloze"),
                                "minedContext", Map.of(
                                        "sentenceZh", minedZh,
                                        "sentencePinyin", "jīntiān wǒ xuéxí le zhège cí.",
                                        "sentenceEn", "Today I studied this word.",
                                        "sourceTitle", "Offline Reader")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(true));

        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("cardType", "cloze"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].cardType").value("cloze"))
                .andExpect(jsonPath("$.cards[0].wordMasteryTier").value("seen"))
                .andExpect(jsonPath("$.cards[0].minedContext.sentenceZh").value(minedZh))
                .andExpect(jsonPath("$.cards[0].minedContext.sourceTitle").value("Offline Reader"))
                .andExpect(jsonPath("$.cards[0].minedContext.sentenceEn").value("Today I studied this word."));
    }

    @Test
    void markKnownSuspendsFacetsUpdatesReaderAndMasteryAndUnmarksCleanly() throws Exception {
        String pid = String.valueOf(createProfile("Wave2B Mark Known"));
        JsonNode entry = fetchHskEntry(1, 1);
        long entryId = entry.get("id").asLong();
        String simplified = entry.get("simplified").asText();

        mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition")))))
                .andExpect(status().isOk());

        // Mark word as known -> tier becomes mastered, card suspended
        mockMvc.perform(post("/api/flashcards/words/" + entryId + "/known")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"known\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedKnown").value(true))
                .andExpect(jsonPath("$.masteryTier").value("mastered"))
                .andExpect(jsonPath("$.facets[0].suspended").value(true));

        // Active flashcard queue should exclude suspended marked-known card
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "1")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(0));

        // Reader should report token as mastered
        MvcResult readerRes = mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", simplified))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode readerTokens = objectMapper.readTree(readerRes.getResponse().getContentAsString()).get("tokens");
        boolean foundMastered = false;
        for (JsonNode tok : readerTokens) {
            if (simplified.equals(tok.get("text").asText()) && "mastered".equals(tok.get("srsStatus").asText())) {
                foundMastered = true;
            }
        }
        assertTrue(foundMastered, "Expected marked-known word to report srsStatus=mastered in Reader");

        // Progress summary counts marked-known word in level 1 masteredEntries
        MvcResult progRes = mockMvc.perform(get("/api/progress/summary").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode level1 = objectMapper.readTree(progRes.getResponse().getContentAsString())
                .get("levelMastery").get(0);
        assertTrue(level1.get("masteredEntries").asLong() >= 1);

        // Unmark known -> restores facet and drops tier back to seen
        mockMvc.perform(post("/api/flashcards/words/" + entryId + "/known")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"known\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedKnown").value(false))
                .andExpect(jsonPath("$.masteryTier").value("seen"))
                .andExpect(jsonPath("$.facets[0].suspended").value(false));
    }

    @Test
    void asymmetricSiblingBuryingAndCrossSkillNudgeWork() throws Exception {
        String pid = String.valueOf(createProfile("Wave2B Bury & Nudge"));
        long profileId = Long.parseLong(pid);
        long entryId = fetchHskEntry(1, 2).get("id").asLong();

        mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition", "recall", "handwriting", "speaking")))))
                .andExpect(status().isOk());

        long recCardId = findCardId(profileId, entryId, "recognition");
        long recallCardId = findCardId(profileId, entryId, "recall");
        long hwCardId = findCardId(profileId, entryId, "handwriting");
        long spkCardId = findCardId(profileId, entryId, "speaking");

        // Reviewing recognition buries recall, but NOT handwriting or speaking
        MvcResult recReview = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + recCardId + ",\"rating\":3,\"responseTimeMs\":700}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wordMasteryTier").value("learning"))
                .andReturn();
        JsonNode recJson = objectMapper.readTree(recReview.getResponse().getContentAsString());
        assertEquals(1, recJson.get("siblingsBuried").asInt());
        assertEquals(recallCardId, recJson.get("buriedCardIds").get(0).asLong());

        String hwBuried = jdbcTemplate.queryForObject(
                "SELECT buried_until FROM srs_cards WHERE id = ?", String.class, hwCardId);
        String spkBuried = jdbcTemplate.queryForObject(
                "SELECT buried_until FROM srs_cards WHERE id = ?", String.class, spkCardId);
        assertTrue(hwBuried == null, "Expected handwriting NOT to be buried by recognition review");
        assertTrue(spkBuried == null, "Expected speaking NOT to be buried by recognition review");

        // Stage recognition card as a future-due review card (interval=10d) to verify cross-skill nudge
        String futureDue = Instant.now().plus(10, ChronoUnit.DAYS).toString();
        jdbcTemplate.update(
                "UPDATE srs_cards SET state = 'review', interval_days = 10, repetitions = 2, "
                        + "due_at = ?, buried_until = NULL WHERE id = ?",
                futureDue, recCardId);

        // Passing handwriting buries recognition AND nudges recognition forward (+2d -> 12d)
        MvcResult hwReview = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + hwCardId + ",\"rating\":3,\"responseTimeMs\":1200}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.crossSkillNudged").value(1))
                .andReturn();
        assertTrue(objectMapper.readTree(hwReview.getResponse().getContentAsString())
                .get("siblingsBuried").asInt() >= 1);

        int nudgedInterval = jdbcTemplate.queryForObject(
                "SELECT interval_days FROM srs_cards WHERE id = ?", Integer.class, recCardId);
        assertEquals(12, nudgedInterval);
        String recBuriedAfterHw = jdbcTemplate.queryForObject(
                "SELECT buried_until FROM srs_cards WHERE id = ?", String.class, recCardId);
        assertNotNull(recBuriedAfterHw, "Expected recognition to be buried by handwriting review");
    }

    @Test
    void backupRoundTripIncludesUnifiedWordsMinedContextSettingsAndSupportsLegacyV1() throws Exception {
        String sourcePid = String.valueOf(createProfile("Wave2B Backup Src"));
        JsonNode entry = fetchHskEntry(1, 0);
        long entryId = entry.get("id").asLong();
        String simplified = entry.get("simplified").asText();
        int hskLevel = entry.get("hskLevel").asInt();

        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 18,
                                "dailyReviewLimit", 36,
                                "preferredScheduler", "fsrs",
                                "leechThreshold", 5,
                                "burySiblings", true,
                                "defaultFacets", List.of("recognition", "cloze"),
                                "desiredRetention", 0.87))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/flashcards/words/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryId", entryId,
                                "facets", List.of("recognition", "cloze"),
                                "minedContext", Map.of(
                                        "sentenceZh", "这是备份测试：" + simplified + "。",
                                        "sentenceEn", "This is a backup test.",
                                        "sourceTitle", "Backup Suite")))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/flashcards/words/" + entryId + "/known")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"known\":true}"))
                .andExpect(status().isOk());

        MvcResult exportRes = mockMvc.perform(get("/api/progress/export").header("X-Profile-Id", sourcePid))
                .andExpect(status().isOk())
                .andReturn();
        String backupJson = exportRes.getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(backupJson);
        assertTrue(root.get("srsWords").size() >= 1);
        assertEquals(0.87, root.get("userSettings").get("desiredRetention").asDouble(), 0.001);

        // Import into fresh target profile
        String targetPid = String.valueOf(createProfile("Wave2B Backup Dst"));
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", targetPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedSrsWords").value(1));

        mockMvc.perform(get("/api/flashcards/words/" + entryId).header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedKnown").value(true))
                .andExpect(jsonPath("$.masteryTier").value("mastered"));

        mockMvc.perform(get("/api/flashcards/settings").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desiredRetention").value(0.87))
                .andExpect(jsonPath("$.defaultFacets[1]").value("cloze"));

        // Legacy v1 backup without srsWords, minedContext, defaultFacets, desiredRetention imports cleanly
        String legacyPid = String.valueOf(createProfile("Wave2B Legacy V1"));
        String legacyJson = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "exportedAt", Instant.now().toString(),
                "srsCards", List.of(Map.of(
                        "simplified", simplified,
                        "hskLevel", hskLevel,
                        "cardType", "recognition",
                        "state", "review",
                        "easeFactor", 2.5,
                        "intervalDays", 14,
                        "repetitions", 3,
                        "lapses", 0,
                        "dueAt", Instant.now().plus(14, ChronoUnit.DAYS).toString())),
                "handwritingAttempts", List.of()));
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", legacyPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(1));

        mockMvc.perform(get("/api/flashcards/words/" + entryId).header("X-Profile-Id", legacyPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolled").value(true))
                .andExpect(jsonPath("$.masteryTier").value("mastered"));
    }

    @Test
    void unifiedEndpointsEnforceCsrfAndAssetsStayOfflineAndCspClean() throws Exception {
        mockMvc.perform(post("/api/flashcards/words/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryId\":1}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/flashcards/words/1/known")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"known\":true}"))
                .andExpect(status().isForbidden());

        for (String asset : List.of(
                "/js/lookup-sheet.js",
                "/js/reader.js",
                "/js/srs-controls.js",
                "/js/app.js",
                "/css/components.css",
                "/css/studio.css",
                "/css/responsive.css")) {
            MvcResult res = mockMvc.perform(get(asset))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString(".innerHTML"))))
                    .andExpect(content().string(not(containsString("style="))))
                    .andReturn();
            assertFalse(res.getResponse().getContentAsString().isBlank());
        }
    }

    private long findCardId(long profileId, long entryId, String cardType) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_cards WHERE profile_id = ? AND entry_id = ? AND card_type = ?",
                Long.class,
                profileId,
                entryId,
                cardType);
        assertNotNull(id, "Expected card for " + cardType);
        return id;
    }
}
