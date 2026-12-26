package com.hsk.app;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-srs-ergonomics-test.db"
})
class SrsErgonomicsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-srs-ergonomics-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-srs-ergonomics-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-srs-ergonomics-test.db-shm"));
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

    private List<Long> fetchHskEntryIds(int level, int count) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", String.valueOf(level))
                        .param("limit", String.valueOf(count)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString()).get("hskResults");
        List<Long> ids = new ArrayList<>();
        for (JsonNode node : arr) {
            ids.add(node.get("id").asLong());
        }
        assertEquals(count, ids.size());
        return ids;
    }

    @Test
    void settingsPersistenceValidationAndDailyCapsWork() throws Exception {
        long profileId = createProfile("CapsTester");
        String pid = String.valueOf(profileId);
        List<Long> entryIds = fetchHskEntryIds(2, 5);

        // Default settings for fresh profile
        mockMvc.perform(get("/api/flashcards/settings").header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyNewLimit").value(15))
                .andExpect(jsonPath("$.dailyReviewLimit").value(30))
                .andExpect(jsonPath("$.preferredScheduler").value("sm2"))
                .andExpect(jsonPath("$.leechThreshold").value(6))
                .andExpect(jsonPath("$.reviewsDoneToday").value(0))
                .andExpect(jsonPath("$.newStudiedToday").value(0));

        // Validation rejects out-of-range values
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":250,\"dailyReviewLimit\":30,\"preferredScheduler\":\"sm2\",\"leechThreshold\":6}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":10,\"dailyReviewLimit\":30,\"preferredScheduler\":\"unknown\",\"leechThreshold\":6}"))
                .andExpect(status().isBadRequest());

        // Update daily caps to 2 new / 3 reviews
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":2,\"dailyReviewLimit\":3,\"preferredScheduler\":\"sm2\",\"leechThreshold\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyNewLimit").value(2))
                .andExpect(jsonPath("$.dailyReviewLimit").value(3))
                .andExpect(jsonPath("$.leechThreshold").value(5));

        // Batch enroll 5 Level 2 entries
        mockMvc.perform(post("/api/flashcards/enroll-batch")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryIds", entryIds,
                                "cardType", "recognition"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(5))
                .andExpect(jsonPath("$.totalCardsForScope").value(5));

        // Session with omitted limits applies dailyNewLimit = 2
        MvcResult session1 = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(2))
                .andExpect(jsonPath("$.dailyNewLimit").value(2))
                .andExpect(jsonPath("$.dailyReviewLimit").value(3))
                .andExpect(jsonPath("$.activeScheduler").value("sm2"))
                .andExpect(jsonPath("$.reviewsDoneToday").value(0))
                .andExpect(jsonPath("$.newStudiedToday").value(0))
                .andReturn();

        JsonNode cards1 = objectMapper.readTree(session1.getResponse().getContentAsString()).get("cards");
        for (JsonNode card : cards1) {
            mockMvc.perform(post("/api/flashcards/review")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"cardId\":" + card.get("cardId").asLong() + ",\"rating\":3,\"responseTimeMs\":800}"))
                    .andExpect(status().isOk());
        }

        // Daily new cap is now exhausted: omitted limits return 0 cards
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "recognition"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(0))
                .andExpect(jsonPath("$.reviewsDoneToday").value(2))
                .andExpect(jsonPath("$.newStudiedToday").value(2));

        // Explicit newLimit overrides remaining budget (backwards compatibility)
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("cardType", "recognition")
                        .param("newLimit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3));
    }

    @Test
    void fsrsAndSm2SchedulersDifferAndPersistFsrsMemoryState() throws Exception {
        long sm2Profile = createProfile("Sm2Learner");
        long fsrsProfile = createProfile("FsrsLearner");
        List<Long> entries = fetchHskEntryIds(2, 2);
        long entryId = entries.get(0);

        // Configure second profile to use FSRS
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(fsrsProfile))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":15,\"dailyReviewLimit\":30,\"preferredScheduler\":\"fsrs\",\"leechThreshold\":6}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredScheduler").value("fsrs"));

        // Enroll same entry in both profiles
        for (long pid : List.of(sm2Profile, fsrsProfile)) {
            mockMvc.perform(post("/api/flashcards/enroll")
                            .with(csrf())
                            .header("X-Profile-Id", String.valueOf(pid))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"entryId\":" + entryId + ",\"cardType\":\"recognition\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.enrolledCount").value(1));
        }

        // Fetch card IDs
        MvcResult sm2Session = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", String.valueOf(sm2Profile))
                        .param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeScheduler").value("sm2"))
                .andReturn();
        long sm2CardId = objectMapper.readTree(sm2Session.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        MvcResult fsrsSession = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", String.valueOf(fsrsProfile))
                        .param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeScheduler").value("fsrs"))
                .andReturn();
        long fsrsCardId = objectMapper.readTree(fsrsSession.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        // Grade Good (3) under SM-2 -> intervalDays == 1, null FSRS columns
        MvcResult sm2ReviewRes = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(sm2Profile))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + sm2CardId + ",\"rating\":3,\"responseTimeMs\":900}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(1))
                .andExpect(jsonPath("$.schedulerUsed").value("sm2"))
                .andReturn();
        JsonNode sm2ReviewJson = objectMapper.readTree(sm2ReviewRes.getResponse().getContentAsString());
        assertTrue(sm2ReviewJson.get("fsrsStability").isNull());
        assertTrue(sm2ReviewJson.get("fsrsDifficulty").isNull());

        // Grade Good (3) under FSRS -> intervalDays == 3, state == review, non-null stability & difficulty
        MvcResult fsrsReviewRes = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(fsrsProfile))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + fsrsCardId + ",\"rating\":3,\"responseTimeMs\":900}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(3))
                .andExpect(jsonPath("$.state").value("review"))
                .andExpect(jsonPath("$.schedulerUsed").value("fsrs"))
                .andReturn();
        JsonNode fsrsReviewJson = objectMapper.readTree(fsrsReviewRes.getResponse().getContentAsString());
        double stability1 = fsrsReviewJson.get("fsrsStability").asDouble();
        double difficulty1 = fsrsReviewJson.get("fsrsDifficulty").asDouble();
        assertTrue(stability1 > 3.0);
        assertTrue(difficulty1 >= 1.0 && difficulty1 <= 10.0);

        // Verify persisted FSRS fields appear in card manager
        MvcResult manageRes = mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", String.valueOf(fsrsProfile))
                        .param("filter", "all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        JsonNode managedCard = objectMapper.readTree(manageRes.getResponse().getContentAsString())
                .get("cards").get(0);
        assertEquals(stability1, managedCard.get("fsrsStability").asDouble(), 0.0001);
        assertEquals(difficulty1, managedCard.get("fsrsDifficulty").asDouble(), 0.0001);
    }

    @Test
    void leechesBurySuspendAndManageFiltersWorkEndToEnd() throws Exception {
        long profileId = createProfile("ErgonomicsTester");
        String pid = String.valueOf(profileId);
        List<Long> entries = fetchHskEntryIds(2, 3);

        // Lower leech threshold to 3
        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":15,\"dailyReviewLimit\":30,\"preferredScheduler\":\"sm2\",\"leechThreshold\":3}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/flashcards/enroll-batch")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entryIds", entries,
                                "cardType", "recognition"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(3));

        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andReturn();
        JsonNode cards = objectMapper.readTree(sessionRes.getResponse().getContentAsString()).get("cards");
        long card1 = cards.get(0).get("cardId").asLong();
        long card2 = cards.get(1).get("cardId").asLong();
        long card3 = cards.get(2).get("cardId").asLong();

        // Trigger 3 lapses on card1 -> becomes a leech
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/flashcards/review")
                            .with(csrf())
                            .header("X-Profile-Id", pid)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"cardId\":" + card1 + ",\"rating\":1,\"responseTimeMs\":500}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.lapses").value(i + 1))
                    .andExpect(jsonPath("$.leech").value(i + 1 >= 3));
        }

        // Bury card2 until tomorrow UTC
        String tomorrowUtc = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString();
        mockMvc.perform(post("/api/flashcards/cards/" + card2 + "/bury")
                        .with(csrf())
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cardId").value(card2))
                .andExpect(jsonPath("$.suspended").value(false))
                .andExpect(jsonPath("$.buriedUntil").value(tomorrowUtc));

        // Suspend card3
        mockMvc.perform(post("/api/flashcards/cards/" + card3 + "/suspend")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suspended\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cardId").value(card3))
                .andExpect(jsonPath("$.suspended").value(true));

        // Normal session excludes buried card2 and suspended card3, while surfacing card1 via 20m learn-ahead
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].cardId").value(card1))
                .andExpect(jsonPath("$.leechCount").value(1))
                .andExpect(jsonPath("$.buriedCount").value(1))
                .andExpect(jsonPath("$.suspendedCount").value(1));

        // Leeches-only session surfaces card1 immediately
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2")
                        .param("leechesOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(1))
                .andExpect(jsonPath("$.cards[0].cardId").value(card1))
                .andExpect(jsonPath("$.cards[0].leech").value(true));

        // Manage filters return exact matching subsets
        mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", pid)
                        .param("filter", "leeches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.cards[0].cardId").value(card1));

        mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", pid)
                        .param("filter", "buried"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.cards[0].cardId").value(card2));

        mockMvc.perform(get("/api/flashcards/manage")
                        .header("X-Profile-Id", pid)
                        .param("filter", "suspended"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.cards[0].cardId").value(card3));

        // Unbury card2 and unsuspend card3 -> both return to active session
        MvcResult unburyRes = mockMvc.perform(post("/api/flashcards/cards/" + card2 + "/unbury")
                        .with(csrf())
                        .header("X-Profile-Id", pid))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(objectMapper.readTree(unburyRes.getResponse().getContentAsString()).get("buriedUntil").isNull());

        mockMvc.perform(post("/api/flashcards/cards/" + card3 + "/suspend")
                        .with(csrf())
                        .header("X-Profile-Id", pid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"suspended\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suspended").value(false));

        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pid)
                        .param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andExpect(jsonPath("$.buriedCount").value(0))
                .andExpect(jsonPath("$.suspendedCount").value(0));
    }

    @Test
    void customWordListsCrudTaggingListSessionAndProfileIsolationWork() throws Exception {
        long profileA = createProfile("ListOwnerA");
        long profileB = createProfile("ListOwnerB");
        String pidA = String.valueOf(profileA);
        String pidB = String.valueOf(profileB);
        List<Long> entries = fetchHskEntryIds(3, 4);

        // Create list for profile A
        MvcResult createRes = mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Business Chinese",
                                "description", "Formal meeting vocabulary"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Business Chinese"))
                .andExpect(jsonPath("$.itemCount").value(0))
                .andReturn();
        long listId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // Duplicate list name in same profile -> 409 Conflict
        mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "business chinese",
                                "description", "Duplicate"))))
                .andExpect(status().isConflict());

        // Rename list
        mockMvc.perform(put("/api/wordlists/" + listId)
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Weak Synonyms",
                                "description", "Tricky HSK 3 words"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Weak Synonyms"));

        // Add 3 entries (plus idempotent duplicate add)
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/wordlists/" + listId + "/items")
                            .with(csrf())
                            .header("X-Profile-Id", pidA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"entryId\":" + entries.get(i) + "}"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/wordlists/" + listId + "/items")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryId\":" + entries.get(0) + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3));

        // Inspect list detail and by-entry lookup
        mockMvc.perform(get("/api/wordlists/" + listId).header("X-Profile-Id", pidA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].simplified").isNotEmpty());

        mockMvc.perform(get("/api/wordlists/by-entry/" + entries.get(0)).header("X-Profile-Id", pidA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0]").value(listId));

        // Enroll list into SRS (recognition + recall)
        mockMvc.perform(post("/api/wordlists/" + listId + "/enroll-srs")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"recognition\",\"recall\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(6))
                .andExpect(jsonPath("$.totalCardsForScope").value(6));

        // Also enroll a 4th unrelated entry directly in profile A
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryId\":" + entries.get(3) + ",\"cardType\":\"recognition\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(1));

        // List-scoped flashcard session serves ONLY the 3 words in the custom list
        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pidA)
                        .param("listId", String.valueOf(listId))
                        .param("cardType", "recognition")
                        .param("newLimit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andExpect(jsonPath("$.totalEnrolledCount").value(3));

        // Enroll via /api/flashcards/enroll with listId works for another cardType
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .header("X-Profile-Id", pidA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listId\":" + listId + ",\"cardType\":\"listening\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(3))
                .andExpect(jsonPath("$.totalCardsForScope").value(3));

        // Profile B is completely isolated from Profile A's word list
        mockMvc.perform(get("/api/wordlists").header("X-Profile-Id", pidB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/wordlists/" + listId).header("X-Profile-Id", pidB))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/flashcards/session")
                        .header("X-Profile-Id", pidB)
                        .param("listId", String.valueOf(listId)))
                .andExpect(status().isNotFound());

        // Profile B can create a list with the same name as Profile A
        mockMvc.perform(post("/api/wordlists")
                        .with(csrf())
                        .header("X-Profile-Id", pidB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Weak Synonyms",
                                "description", "Profile B copy"))))
                .andExpect(status().isCreated());

        // Remove an item from Profile A's list
        mockMvc.perform(delete("/api/wordlists/" + listId + "/items/" + entries.get(0))
                        .with(csrf())
                        .header("X-Profile-Id", pidA))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/wordlists/by-entry/" + entries.get(0)).header("X-Profile-Id", pidA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Delete list
        mockMvc.perform(delete("/api/wordlists/" + listId)
                        .with(csrf())
                        .header("X-Profile-Id", pidA))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/wordlists/" + listId).header("X-Profile-Id", pidA))
                .andExpect(status().isNotFound());
    }

    @Test
    void mutatingSrsErgonomicsAndWordListEndpointsEnforceCsrfAndServeOfflineJs() throws Exception {
        mockMvc.perform(put("/api/flashcards/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dailyNewLimit\":10,\"dailyReviewLimit\":20,\"preferredScheduler\":\"sm2\",\"leechThreshold\":6}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/flashcards/enroll-batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryIds\":[1],\"cardType\":\"recognition\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/wordlists")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"NoCsrf\"}"))
                .andExpect(status().isForbidden());

        for (String asset : List.of("/js/wordlists.js", "/js/srs-controls.js")) {
            MvcResult res = mockMvc.perform(get(asset))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString("http://"))))
                    .andExpect(content().string(not(containsString("innerHTML"))))
                    .andExpect(content().string(not(containsString("style="))))
                    .andReturn();
            String body = res.getResponse().getContentAsString();
            assertNotNull(body);
            assertFalse(body.isBlank());
            assertNull(res.getResponse().getHeader("Last-Modified"));
        }
    }
}
