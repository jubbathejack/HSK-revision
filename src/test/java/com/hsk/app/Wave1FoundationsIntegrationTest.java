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
        "HSK_DB_PATH=/tmp/hsk-wave1-test.db"
})
class Wave1FoundationsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave1-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave1-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave1-test.db-shm"));
    }

    private long createAndSelectProfile(String name) throws Exception {
        MvcResult createRes = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name))))
                .andExpect(status().isCreated())
                .andReturn();
        long profileId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();
        mockMvc.perform(post("/api/profiles/" + profileId + "/select")
                        .with(csrf()))
                .andExpect(status().isOk());
        return profileId;
    }

    private JsonNode fetchFirstHskEntry(int level) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", String.valueOf(level))
                        .param("limit", "1"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode results = objectMapper.readTree(res.getResponse().getContentAsString()).get("hskResults");
        assertTrue(results.size() > 0, "Expected at least one HSK entry at level " + level);
        return results.get(0);
    }

    @Test
    void srsIntervalPreviewsUndoAndSiblingUnburyWorkEndToEnd() throws Exception {
        createAndSelectProfile("Wave1 Undo Test");
        long entryId = fetchFirstHskEntry(1).get("id").asLong();

        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("entryId", entryId, "cardType", "recognition"))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("entryId", entryId, "cardType", "recall"))))
                .andExpect(status().isOk());

        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "1")
                        .param("cardType", "all"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode cards = objectMapper.readTree(sessionRes.getResponse().getContentAsString()).get("cards");
        assertTrue(cards.size() >= 1);
        JsonNode firstCard = cards.get(0);
        long cardId = firstCard.get("cardId").asLong();
        String initialState = firstCard.get("state").asText();

        JsonNode previews = firstCard.get("intervalPreviews");
        assertNotNull(previews, "Expected intervalPreviews on FlashcardItem");
        for (String rating : List.of("1", "2", "3", "4")) {
            assertTrue(previews.has(rating) && !previews.get(rating).asText().isBlank(),
                    "Expected interval preview for rating " + rating);
        }

        // Review the card (buries the sibling card)
        MvcResult reviewRes = mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cardId", cardId,
                                "rating", 3,
                                "responseTimeMs", 1500))))
                .andExpect(status().isOk())
                .andReturn();
        int buried = objectMapper.readTree(reviewRes.getResponse().getContentAsString()).get("siblingsBuried").asInt();
        assertTrue(buried >= 1, "Expected sibling card to be buried after review");

        // Undo the review
        MvcResult undoRes = mockMvc.perform(post("/api/flashcards/review/undo")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode undoJson = objectMapper.readTree(undoRes.getResponse().getContentAsString());
        assertEquals(cardId, undoJson.get("cardId").asLong());
        assertEquals(initialState, undoJson.get("state").asText());
        assertTrue(undoJson.get("siblingsUnburied").asInt() >= 1,
                "Expected buried sibling to be unburied on undo");

        // Second undo has no snapshot left -> 404
        mockMvc.perform(post("/api/flashcards/review/undo")
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void srsRolloverSettingsBackupRoundTripAndManageSearchSortWork() throws Exception {
        createAndSelectProfile("Wave1 Settings Source");
        JsonNode entry = fetchFirstHskEntry(1);
        long entryId = entry.get("id").asLong();
        String simplified = entry.get("simplified").asText();

        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("entryId", entryId, "cardType", "recognition"))))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/flashcards/settings")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "dailyNewLimit", 20,
                                "dailyReviewLimit", 45,
                                "preferredScheduler", "fsrs",
                                "leechThreshold", 5,
                                "burySiblings", true,
                                "rolloverHour", 4,
                                "timezoneOffsetMinutes", -300))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rolloverHour").value(4))
                .andExpect(jsonPath("$.timezoneOffsetMinutes").value(-300));

        // Manage cards with q and all supported sort modes
        for (String sort : List.of("lapses", "difficulty", "due", "alpha")) {
            mockMvc.perform(get("/api/flashcards/manage")
                            .param("filter", "all")
                            .param("q", simplified)
                            .param("sort", sort))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.cards[0].simplified").value(simplified));
        }

        // Export backup and verify rollover settings included
        MvcResult exportRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andReturn();
        String backupJson = exportRes.getResponse().getContentAsString();
        JsonNode backupNode = objectMapper.readTree(backupJson);
        assertEquals(4, backupNode.get("userSettings").get("rolloverHour").asInt());
        assertEquals(-300, backupNode.get("userSettings").get("timezoneOffsetMinutes").asInt());

        // Import into a brand new profile and confirm rollover settings round-tripped
        createAndSelectProfile("Wave1 Settings Target");
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupJson))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/flashcards/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rolloverHour").value(4))
                .andExpect(jsonPath("$.timezoneOffsetMinutes").value(-300));
    }

    @Test
    void dictionaryWildcardsCompoundsAndInlineExamplePhraseWork() throws Exception {
        // Wildcard searches
        MvcResult containsRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "*学*")
                        .param("includeCedict", "false")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode containsHits = objectMapper.readTree(containsRes.getResponse().getContentAsString()).get("hskResults");
        assertTrue(containsHits.size() > 0, "Expected wildcard *学* matches");
        for (JsonNode hit : containsHits) {
            assertTrue(hit.get("simplified").asText().contains("学"));
        }

        MvcResult prefixRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "^好")
                        .param("includeCedict", "false")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode prefixHits = objectMapper.readTree(prefixRes.getResponse().getContentAsString()).get("hskResults");
        assertTrue(prefixHits.size() > 0, "Expected wildcard ^好 matches");
        for (JsonNode hit : prefixHits) {
            assertTrue(hit.get("simplified").asText().startsWith("好"));
        }

        MvcResult singleWildcardRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "^?好$")
                        .param("includeCedict", "false")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode singleHits = objectMapper.readTree(singleWildcardRes.getResponse().getContentAsString()).get("hskResults");
        assertTrue(singleHits.size() > 0, "Expected wildcard ^?好$ matches");
        for (JsonNode hit : singleHits) {
            String s = hit.get("simplified").asText();
            assertTrue(s.length() == 2 && s.endsWith("好"), "Expected 2-char word ending in 好, got " + s);
        }

        MvcResult suffixRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "好$")
                        .param("includeCedict", "false")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode suffixHits = objectMapper.readTree(suffixRes.getResponse().getContentAsString()).get("hskResults");
        assertTrue(suffixHits.size() > 0, "Expected wildcard 好$ matches");
        for (JsonNode hit : suffixHits) {
            assertTrue(hit.get("simplified").asText().endsWith("好"));
        }

        // Verify at least one common HSK 1 word carries inline examplePhrase
        MvcResult sampleRes = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", "1")
                        .param("includeCedict", "false")
                        .param("limit", "25"))
                .andExpect(status().isOk())
                .andReturn();
        boolean sawExamplePhrase = false;
        for (JsonNode hit : objectMapper.readTree(sampleRes.getResponse().getContentAsString()).get("hskResults")) {
            if (hit.hasNonNull("examplePhrase") && hit.get("examplePhrase").hasNonNull("chineseText")) {
                sawExamplePhrase = true;
                break;
            }
        }
        assertTrue(sawExamplePhrase, "Expected inline examplePhrase on HSK 1 dictionary entries");

        // Compounds explorer endpoint
        MvcResult compRes = mockMvc.perform(get("/api/dictionary/compounds")
                        .param("ch", "学")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.character").value("学"))
                .andReturn();
        JsonNode compJson = objectMapper.readTree(compRes.getResponse().getContentAsString());
        int totalCompounds = compJson.get("startsWith").size()
                + compJson.get("contains").size()
                + compJson.get("endsWith").size();
        assertTrue(totalCompounds > 0, "Expected compound words containing 学");
        for (String bucket : List.of("startsWith", "contains", "endsWith")) {
            for (JsonNode item : compJson.get(bucket)) {
                String s = item.get("simplified").asText();
                assertTrue(s.length() >= 2 && s.contains("学"),
                        "Expected compound word >= 2 chars containing 学, got " + s);
            }
        }
    }

    @Test
    void mockExamHsk1OmitsWritingUsesScaledScoresAndGradesByQuestionIndex() throws Exception {
        createAndSelectProfile("Wave1 Mock Exam");

        // HSK 1 has no Writing section in live HSK 3.0
        MvcResult l1Start = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 1,
                                "questionCount", 20,
                                "timeLimitSeconds", 900))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode l1Session = objectMapper.readTree(l1Start.getResponse().getContentAsString());
        long l1SessionId = l1Session.get("sessionId").asLong();
        List<Map<String, Object>> l1Answers = new ArrayList<>();
        for (JsonNode q : l1Session.get("questions")) {
            assertFalse("handwriting".equals(q.get("questionType").asText()),
                    "HSK 1 mock exam must not include handwriting questions");
            String chosen = q.has("options") && q.get("options").size() > 0
                    ? q.get("options").get(0).asText()
                    : "";
            l1Answers.add(Map.of(
                    "questionIndex", q.get("questionIndex").asInt(),
                    "entryId", q.get("entryId").asLong(),
                    "questionType", q.get("questionType").asText(),
                    "promptText", q.get("promptText").asText(),
                    "submittedAnswer", chosen));
        }

        MvcResult l1Submit = mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l1SessionId,
                                "elapsedSeconds", 120,
                                "answers", l1Answers))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode l1Result = objectMapper.readTree(l1Submit.getResponse().getContentAsString());
        assertEquals(200, l1Result.get("maxScaledScore").asInt());
        int l1Scaled = l1Result.get("scaledScore").asInt();
        assertTrue(l1Scaled >= 0 && l1Scaled <= 200);

        // HSK 3 uses 300-point scale
        MvcResult l3Start = mockMvc.perform(post("/api/practice/mock-exam/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "level", 3,
                                "questionCount", 10,
                                "timeLimitSeconds", 600))))
                .andExpect(status().isOk())
                .andReturn();
        long l3SessionId = objectMapper.readTree(l3Start.getResponse().getContentAsString()).get("sessionId").asLong();
        mockMvc.perform(post("/api/practice/mock-exam/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", l3SessionId,
                                "elapsedSeconds", 60,
                                "answers", List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxScaledScore").value(300));
    }

    @Test
    void readerSummaryIncludesReadabilityAndExcludesNonHskUnknownFromIPlusOne() throws Exception {
        createAndSelectProfile("Wave1 Reader");

        // Sentence mixes HSK words with an obscure non-HSK CJK character (龘)
        String passage = "你好，我今天学习龘。";
        MvcResult res = mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", passage))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        JsonNode summary = json.get("readability");
        assertNotNull(summary);
        assertTrue(summary.has("knownCount"));
        assertTrue(summary.has("knownPercent"));
        String label = summary.get("difficultyLabel").asText();
        assertTrue(List.of("Comfortable", "i+1 Sweet Spot", "Challenging").contains(label),
                "Unexpected difficultyLabel: " + label);
        assertEquals(0, json.get("iPlusOneSentences").size(),
                "Sentence containing non-HSK unknown character 龘 must be excluded from i+1 sentences");
    }

    @Test
    void wave1StaticAssetsPassOfflineAndStrictCspChecks() throws Exception {
        for (String path : List.of(
                "/js/sfx.js",
                "/js/tone-colors.js",
                "/js/lookup-sheet.js",
                "/js/canvas.js",
                "/js/reader.js",
                "/sw.js")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString("innerHTML"))))
                    .andExpect(content().string(not(containsString("style="))));
        }

        mockMvc.perform(get("/js/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("https://"))))
                .andExpect(content().string(not(containsString(".innerHTML"))))
                .andExpect(content().string(not(containsString("style="))));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("lookup-sheet")))
                .andExpect(content().string(containsString("<kbd>Z</kbd>")));
    }
}
