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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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
        "HSK_DB_PATH=/tmp/hsk-options-glue-test.db"
})
class OptionsIntegrationGlueTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-options-glue-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-options-glue-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-options-glue-test.db-shm"));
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

    private List<JsonNode> fetchHskEntries(int level, int count) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", String.valueOf(level))
                        .param("limit", String.valueOf(count)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString()).get("hskResults");
        List<JsonNode> entries = new ArrayList<>();
        for (JsonNode node : arr) {
            entries.add(node);
        }
        assertEquals(count, entries.size());
        return entries;
    }

    @Test
    void backupExportImportRoundTripCoversSettingsNotesWordListsAndSrsErgonomics() throws Exception {
        String sourcePid = String.valueOf(createProfile("BackupSource"));
        String targetPid = String.valueOf(createProfile("BackupTarget"));
        String untouchedPid = String.valueOf(createProfile("BackupUntouched"));

        List<JsonNode> level2Entries = fetchHskEntries(2, 3);
        List<JsonNode> level4Entries = fetchHskEntries(4, 2);
        long e0 = level2Entries.get(0).get("id").asLong();
        long e1 = level2Entries.get(1).get("id").asLong();
        long e2 = level2Entries.get(2).get("id").asLong();
        long e3 = level4Entries.get(0).get("id").asLong();
        String e0Simplified = level2Entries.get(0).get("simplified").asString();
        String e1Simplified = level2Entries.get(1).get("simplified").asString();

        // 1. Configure non-default FSRS user settings in source profile
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":22,\"dailyReviewLimit\":45,"
                                + "\"preferredScheduler\":\"fsrs\",\"leechThreshold\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredScheduler").value("fsrs"));

        // 2. Save personal study notes for two entries
        mockMvc.perform(put("/api/notes/entry/" + e0)
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "Mnemonic for " + e0Simplified))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true));

        mockMvc.perform(put("/api/notes/entry/" + e3)
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "Level 4 usage note"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true));

        // 3. Create two word lists (one populated across levels, one empty)
        MvcResult list1Res = mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Travel Core",
                                "description", "High-frequency travel vocabulary"))))
                .andExpect(status().isCreated())
                .andReturn();
        long list1Id = objectMapper.readTree(list1Res.getResponse().getContentAsString()).get("id").asLong();

        for (long eid : List.of(e0, e1, e3)) {
            mockMvc.perform(post("/api/wordlists/" + list1Id + "/items")
                            .with(csrf())
                            .header("X-Profile-Id", sourcePid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("entryId", eid))))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Empty Later",
                                "description", "Placeholder list"))))
                .andExpect(status().isCreated());

        // 4. Enroll 2 cards, review under FSRS to populate fsrsStability/fsrsDifficulty, then suspend one & bury one
        for (long eid : List.of(e0, e1)) {
            mockMvc.perform(post("/api/flashcards/enroll")
                            .with(csrf())
                            .header("X-Profile-Id", sourcePid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "entryId", eid,
                                    "cardType", "recognition"))))
                    .andExpect(status().isOk());
        }

        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", sourcePid)
                        .param("level", "0")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(2))
                .andReturn();
        JsonNode sessionCards = objectMapper.readTree(sessionRes.getResponse().getContentAsString()).get("cards");

        Map<String, Long> cardIdBySimplified = new HashMap<>();
        for (JsonNode c : sessionCards) {
            cardIdBySimplified.put(c.get("simplified").asString(), c.get("cardId").asLong());
        }
        long card0Id = cardIdBySimplified.get(e0Simplified);
        long card1Id = cardIdBySimplified.get(e1Simplified);

        MvcResult review0Res = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + card0Id + ",\"rating\":3,\"responseTimeMs\":900}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulerUsed").value("fsrs"))
                .andReturn();
        JsonNode review0 = objectMapper.readTree(review0Res.getResponse().getContentAsString());
        double expectedStability0 = review0.get("fsrsStability").asDouble();
        double expectedDifficulty0 = review0.get("fsrsDifficulty").asDouble();
        assertTrue(expectedStability0 > 0.0);
        assertTrue(expectedDifficulty0 >= 1.0);

        MvcResult review1Res = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + card1Id + ",\"rating\":4,\"responseTimeMs\":700}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulerUsed").value("fsrs"))
                .andReturn();
        JsonNode review1 = objectMapper.readTree(review1Res.getResponse().getContentAsString());
        double expectedStability1 = review1.get("fsrsStability").asDouble();
        double expectedDifficulty1 = review1.get("fsrsDifficulty").asDouble();

        mockMvc.perform(post("/api/flashcards/cards/" + card0Id + "/suspend")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suspended\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suspended").value(true));

        MvcResult buryRes = mockMvc.perform(post("/api/flashcards/cards/" + card1Id + "/bury")
                        .with(csrf())
                        .header("X-Profile-Id", sourcePid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buriedUntil").isNotEmpty())
                .andReturn();
        String expectedBuriedUntil = objectMapper.readTree(buryRes.getResponse().getContentAsString())
                .get("buriedUntil").asString();

        // 5. Export backup from source profile and inspect all new fields
        MvcResult exportRes = mockMvc.perform(get("/api/progress/export")
                        .header("X-Profile-Id", sourcePid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andExpect(jsonPath("$.userSettings.dailyNewLimit").value(22))
                .andExpect(jsonPath("$.userSettings.dailyReviewLimit").value(45))
                .andExpect(jsonPath("$.userSettings.preferredScheduler").value("fsrs"))
                .andExpect(jsonPath("$.userSettings.leechThreshold").value(8))
                .andExpect(jsonPath("$.entryNotes.length()").value(2))
                .andExpect(jsonPath("$.wordLists.length()").value(2))
                .andExpect(jsonPath("$.srsCards.length()").value(2))
                .andReturn();

        String exportedJson = exportRes.getResponse().getContentAsString();
        JsonNode exportedNode = objectMapper.readTree(exportedJson);
        Map<String, JsonNode> exportedCards = new HashMap<>();
        for (JsonNode c : exportedNode.get("srsCards")) {
            exportedCards.put(c.get("simplified").asString(), c);
        }
        assertTrue(exportedCards.get(e0Simplified).get("suspended").asBoolean());
        assertTrue(exportedCards.get(e0Simplified).get("buriedUntil").isNull());
        assertEquals(expectedStability0, exportedCards.get(e0Simplified).get("fsrsStability").asDouble(), 1e-6);
        assertEquals(expectedDifficulty0, exportedCards.get(e0Simplified).get("fsrsDifficulty").asDouble(), 1e-6);

        assertFalse(exportedCards.get(e1Simplified).get("suspended").asBoolean());
        assertEquals(expectedBuriedUntil, exportedCards.get(e1Simplified).get("buriedUntil").asString());
        assertEquals(expectedStability1, exportedCards.get(e1Simplified).get("fsrsStability").asDouble(), 1e-6);
        assertEquals(expectedDifficulty1, exportedCards.get(e1Simplified).get("fsrsDifficulty").asDouble(), 1e-6);

        // 6. Import backup into fresh target profile
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", targetPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportedJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(2))
                .andExpect(jsonPath("$.importedNotes").value(2))
                .andExpect(jsonPath("$.importedWordLists").value(2))
                .andExpect(jsonPath("$.restoredSettings").value(true));

        // 7. Verify restored state in target profile
        mockMvc.perform(get("/api/flashcards/settings").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyNewLimit").value(22))
                .andExpect(jsonPath("$.dailyReviewLimit").value(45))
                .andExpect(jsonPath("$.preferredScheduler").value("fsrs"))
                .andExpect(jsonPath("$.leechThreshold").value(8))
                .andExpect(jsonPath("$.suspendedCount").value(1))
                .andExpect(jsonPath("$.buriedCount").value(1));

        MvcResult targetCardsRes = mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", targetPid)
                        .param("filter", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andReturn();
        Map<String, JsonNode> targetCards = new HashMap<>();
        for (JsonNode c : objectMapper.readTree(targetCardsRes.getResponse().getContentAsString()).get("cards")) {
            targetCards.put(c.get("simplified").asString(), c);
        }
        assertTrue(targetCards.get(e0Simplified).get("suspended").asBoolean());
        assertTrue(targetCards.get(e0Simplified).get("buriedUntil").isNull());
        assertEquals(expectedStability0, targetCards.get(e0Simplified).get("fsrsStability").asDouble(), 1e-6);
        assertEquals(expectedDifficulty0, targetCards.get(e0Simplified).get("fsrsDifficulty").asDouble(), 1e-6);

        assertFalse(targetCards.get(e1Simplified).get("suspended").asBoolean());
        assertEquals(expectedBuriedUntil, targetCards.get(e1Simplified).get("buriedUntil").asString());
        assertEquals(expectedStability1, targetCards.get(e1Simplified).get("fsrsStability").asDouble(), 1e-6);
        assertEquals(expectedDifficulty1, targetCards.get(e1Simplified).get("fsrsDifficulty").asDouble(), 1e-6);

        mockMvc.perform(get("/api/notes").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        mockMvc.perform(get("/api/notes/entry/" + e0).header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.noteText").value("Mnemonic for " + e0Simplified));
        mockMvc.perform(get("/api/notes/entry/" + e3).header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.noteText").value("Level 4 usage note"));

        MvcResult targetListsRes = mockMvc.perform(get("/api/wordlists").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn();
        JsonNode targetLists = objectMapper.readTree(targetListsRes.getResponse().getContentAsString());
        Long restoredTravelId = null;
        for (JsonNode wl : targetLists) {
            if ("Travel Core".equals(wl.get("name").asString())) {
                assertEquals("High-frequency travel vocabulary", wl.get("description").asString());
                assertEquals(3, wl.get("itemCount").asLong());
                restoredTravelId = wl.get("id").asLong();
            } else if ("Empty Later".equals(wl.get("name").asString())) {
                assertEquals(0, wl.get("itemCount").asLong());
            }
        }
        assertNotNull(restoredTravelId);

        MvcResult restoredDetailRes = mockMvc.perform(get("/api/wordlists/" + restoredTravelId)
                        .header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andReturn();
        Set<Long> restoredItemIds = new HashSet<>();
        for (JsonNode item : objectMapper.readTree(restoredDetailRes.getResponse().getContentAsString()).get("items")) {
            restoredItemIds.add(item.get("entryId").asLong());
        }
        assertEquals(Set.of(e0, e1, e3), restoredItemIds);
        assertFalse(restoredItemIds.contains(e2));

        // 8. Re-importing is idempotent (no duplicate notes or word lists)
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", targetPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportedJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedWordLists").value(2));

        mockMvc.perform(get("/api/wordlists").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(get("/api/notes").header("X-Profile-Id", targetPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));

        // 9. Untouched profile remains strictly isolated
        mockMvc.perform(get("/api/flashcards/settings").header("X-Profile-Id", untouchedPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredScheduler").value("sm2"))
                .andExpect(jsonPath("$.dailyNewLimit").value(15))
                .andExpect(jsonPath("$.suspendedCount").value(0))
                .andExpect(jsonPath("$.buriedCount").value(0));
        mockMvc.perform(get("/api/notes").header("X-Profile-Id", untouchedPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        mockMvc.perform(get("/api/wordlists").header("X-Profile-Id", untouchedPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void legacyV1BackupImportWithoutNewFieldsSucceedsWithDefaults() throws Exception {
        String legacyPid = String.valueOf(createProfile("LegacyV1Target"));
        JsonNode entry = fetchHskEntries(2, 1).get(0);
        String simplified = entry.get("simplified").asString();
        int hskLevel = entry.get("hskLevel").asInt();

        String legacyPayload = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "exportedAt", "2026-01-15T10:00:00Z",
                "srsCards", List.of(Map.of(
                        "simplified", simplified,
                        "hskLevel", hskLevel,
                        "cardType", "recognition",
                        "state", "review",
                        "easeFactor", 2.5,
                        "intervalDays", 6,
                        "repetitions", 2,
                        "lapses", 1,
                        "dueAt", "2026-01-21T10:00:00Z")),
                "handwritingAttempts", List.of()));

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .header("X-Profile-Id", legacyPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(1))
                .andExpect(jsonPath("$.importedHandwritingAttempts").value(0))
                .andExpect(jsonPath("$.importedLessons").value(0))
                .andExpect(jsonPath("$.importedSpeechAttempts").value(0))
                .andExpect(jsonPath("$.importedToneReferences").value(0))
                .andExpect(jsonPath("$.importedNotes").value(0))
                .andExpect(jsonPath("$.importedWordLists").value(0))
                .andExpect(jsonPath("$.restoredSettings").value(false));

        mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", legacyPid)
                        .param("filter", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.cards[0].simplified").value(simplified))
                .andExpect(jsonPath("$.cards[0].suspended").value(false))
                .andExpect(jsonPath("$.cards[0].buriedUntil").doesNotExist())
                .andExpect(jsonPath("$.cards[0].fsrsStability").doesNotExist())
                .andExpect(jsonPath("$.cards[0].fsrsDifficulty").doesNotExist());

        mockMvc.perform(get("/api/flashcards/settings").header("X-Profile-Id", legacyPid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredScheduler").value("sm2"))
                .andExpect(jsonPath("$.dailyNewLimit").value(15))
                .andExpect(jsonPath("$.dailyReviewLimit").value(30))
                .andExpect(jsonPath("$.leechThreshold").value(6));
    }

    @Test
    void wordListScopedStandardQuizEnforcesMembershipProfileIsolationAndNonEmpty() throws Exception {
        String ownerPid = String.valueOf(createProfile("QuizListOwner"));
        String otherPid = String.valueOf(createProfile("QuizListOther"));

        List<JsonNode> l2 = fetchHskEntries(2, 2);
        List<JsonNode> l5 = fetchHskEntries(5, 2);
        Set<Long> taggedIds = Set.of(
                l2.get(0).get("id").asLong(),
                l2.get(1).get("id").asLong(),
                l5.get(0).get("id").asLong(),
                l5.get(1).get("id").asLong());

        // Create populated word list in owner profile
        MvcResult populatedRes = mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Mixed Quiz List\",\"description\":\"L2 and L5 words\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long populatedListId = objectMapper.readTree(populatedRes.getResponse().getContentAsString())
                .get("id").asLong();

        for (Long entryId : taggedIds) {
            mockMvc.perform(post("/api/wordlists/" + populatedListId + "/items")
                            .with(csrf())
                            .header("X-Profile-Id", ownerPid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("entryId", entryId))))
                    .andExpect(status().isOk());
        }

        // Create empty word list in owner profile
        MvcResult emptyRes = mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Empty Quiz List\",\"description\":\"\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long emptyListId = objectMapper.readTree(emptyRes.getResponse().getContentAsString())
                .get("id").asLong();

        // 1. Valid list-scoped quiz ignores level filter (level=1 passed, list has L2+L5 entries)
        MvcResult quizRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 1,
                                "mode", "hanzi_to_meaning",
                                "count", 10,
                                "focusWeak", false,
                                "listId", populatedListId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.levelFilter").value(0))
                .andExpect(jsonPath("$.questions.length()").value(4))
                .andReturn();

        JsonNode quizJson = objectMapper.readTree(quizRes.getResponse().getContentAsString());
        Set<Long> returnedIds = new HashSet<>();
        for (JsonNode q : quizJson.get("questions")) {
            long qEntryId = q.get("entryId").asLong();
            assertTrue(taggedIds.contains(qEntryId), "Question entryId must belong to the word list");
            assertEquals(4, q.get("options").size());
            returnedIds.add(qEntryId);
        }
        assertEquals(taggedIds, returnedIds);

        // Submit an answer to confirm session lifecycle works end-to-end
        JsonNode q0 = quizJson.get("questions").get(0);
        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", quizJson.get("sessionId").asLong(),
                                "answers", List.of(Map.of(
                                        "entryId", q0.get("entryId").asLong(),
                                        "questionType", q0.get("questionType").asString(),
                                        "promptText", q0.get("promptText").asString(),
                                        "submittedAnswer", q0.get("options").get(0).asString()))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(1));

        // 2. Valid list-scoped quiz with level omitted in JSON
        MvcResult omittedLevelRes = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"mixed\",\"count\":3,\"listId\":" + populatedListId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andReturn();
        for (JsonNode q : objectMapper.readTree(omittedLevelRes.getResponse().getContentAsString()).get("questions")) {
            assertTrue(taggedIds.contains(q.get("entryId").asLong()));
        }

        // 3. Cross-profile list returns 404 Not Found
        mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", otherPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"hanzi_to_meaning\",\"count\":5,\"listId\":" + populatedListId + "}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // 4. Non-existent list returns 404 Not Found
        mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"hanzi_to_meaning\",\"count\":5,\"listId\":999999}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // 5. Empty list returns 400 Bad Request
        mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"hanzi_to_meaning\",\"count\":5,\"listId\":" + emptyListId + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());

        // 6. Standard level-scoped quiz without listId remains backward-compatible
        mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .header("X-Profile-Id", ownerPid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"hanzi_to_meaning\",\"count\":2,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.levelFilter").value(2))
                .andExpect(jsonPath("$.questions.length()").value(2));
    }

    @Test
    void serviceWorkerServesWithEtagNoCacheAndStrictCsp() throws Exception {
        MvcResult swRes = mockMvc.perform(get("/sw.js"))
                .andExpect(status().isOk())
                .andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", containsString("no-cache")))
                .andExpect(header().doesNotExist("Last-Modified"))
                .andExpect(header().string("Content-Security-Policy", containsString("worker-src 'self'")))
                .andExpect(content().string(not(containsString("https://"))))
                .andReturn();

        String etag = swRes.getResponse().getHeader("ETag");
        assertFalse(etag == null || etag.isBlank());

        mockMvc.perform(get("/sw.js").header("If-None-Match", etag))
                .andExpect(status().isNotModified())
                .andExpect(header().string("ETag", etag));

        mockMvc.perform(get("/sw.js").header("If-None-Match", "\"stale-sw-etag\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", etag));
    }

    @Test
    void progressSummaryDueNowCountExcludesSuspendedAndBuriedCards() throws Exception {
        long profileId = createProfile("DueNowExclusions");
        String pid = String.valueOf(profileId);
        List<JsonNode> entries = fetchHskEntries(3, 3);
        List<Long> entryIds = entries.stream().map(e -> e.get("id").asLong()).toList();

        mockMvc.perform(post("/api/flashcards/enroll-batch")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryIds", entryIds,
                                "cardType", "recognition"))))
                .andExpect(status().isOk());

        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "3")
                        .param("cardType", "recognition")
                        .param("dueLimit", "10")
                        .param("newLimit", "10"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode cards = objectMapper.readTree(sessionRes.getResponse().getContentAsString()).get("cards");
        assertEquals(3, cards.size());
        List<Long> cardIds = new ArrayList<>();
        for (JsonNode card : cards) {
            long cardId = card.get("cardId").asLong();
            cardIds.add(cardId);
            mockMvc.perform(post("/api/flashcards/review")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "cardId", cardId,
                                    "rating", 3,
                                    "responseTimeMs", 800))))
                    .andExpect(status().isOk());
        }

        // Backdate due_at on all 3 reviewed cards so all 3 are due right now
        String pastDue = Instant.now().minusSeconds(3600).toString();
        jdbcTemplate.update(
                "UPDATE srs_cards SET due_at = ? WHERE profile_id = ?",
                pastDue,
                profileId);

        mockMvc.perform(get("/api/progress/summary").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueNowCount").value(3));

        // Suspend card 0 -> dueNowCount drops to 2
        mockMvc.perform(post("/api/flashcards/cards/" + cardIds.get(0) + "/suspend")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suspended\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suspended").value(true));

        mockMvc.perform(get("/api/progress/summary").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueNowCount").value(2));

        // Bury card 1 until tomorrow UTC -> dueNowCount drops to 1
        mockMvc.perform(post("/api/flashcards/cards/" + cardIds.get(1) + "/bury")
                        .with(csrf())
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buriedUntil").isNotEmpty());

        mockMvc.perform(get("/api/progress/summary").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueNowCount").value(1));

        // Unbury card 1 and unsuspend card 0 -> dueNowCount returns to 3
        mockMvc.perform(post("/api/flashcards/cards/" + cardIds.get(1) + "/unbury")
                        .with(csrf())
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/flashcards/cards/" + cardIds.get(0) + "/suspend")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suspended\":false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/progress/summary").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dueNowCount").value(3));
    }
}
