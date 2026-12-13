package com.hsk.app;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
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
        "HSK_DB_PATH=/tmp/hsk-integration-test.db"
})
class HskApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void cleanTestDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-integration-test.db-shm"));
    }

    @Test
    void healthAndStaticAssetsServeOfflineWithSecurityHeaders() throws Exception {
        mockMvc.perform(get("/api/health")
                        .header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("default-src 'self'")))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));
    }

    @Test
    void mutatingEndpointsEnforceCsrf() throws Exception {
        mockMvc.perform(post("/api/flashcards/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"cardType\":\"recognition\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void dictionaryCountsAndSearchMatchAllThreePdfs() throws Exception {
        mockMvc.perform(get("/api/dictionary/search").param("level", "1").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(300));

        mockMvc.perform(get("/api/dictionary/search").param("level", "2").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(200));

        mockMvc.perform(get("/api/dictionary/search").param("level", "3").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(500));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "fanguan")
                        .param("includeCedict", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].simplified").value("饭馆"))
                .andExpect(jsonPath("$.hskResults[0].readings[0].pinyinTone").value("fàn guǎn"));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "hello\"OR*")
                        .param("includeCedict", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults").isArray());
    }

    @Test
    void phrasesAndWordLookupWorkOffline() throws Exception {
        mockMvc.perform(get("/api/phrases").param("level", "1").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(100)))
                .andExpect(jsonPath("$.phrases.length()").value(5));

        mockMvc.perform(get("/api/dictionary/lookup").param("word", "你好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskMatches[0].simplified").value("你好"))
                .andExpect(jsonPath("$.characters.length()").value(2));
    }

    @Test
    void handwritingStrictOrderAndPersistenceWorkEndToEnd() throws Exception {
        MvcResult charRes = mockMvc.perform(get("/api/handwriting/character").param("char", "十"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strokeCount").value(2))
                .andReturn();

        JsonNode charJson = objectMapper.readTree(charRes.getResponse().getContentAsString());
        JsonNode medians = charJson.get("medians");

        // Build valid ordered submission directly from canonical medians
        String validBody = objectMapper.writeValueAsString(java.util.Map.of(
                "character", "十",
                "mode", "freehand",
                "strokes", medians));

        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(true))
                .andExpect(jsonPath("$.orderMatched").value(true));

        // Reverse stroke order: stroke 1 before stroke 0 -> must fail
        String reversedBody = objectMapper.writeValueAsString(java.util.Map.of(
                "character", "十",
                "mode", "freehand",
                "strokes", java.util.List.of(medians.get(1), medians.get(0))));

        mockMvc.perform(post("/api/handwriting/evaluate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reversedBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passed").value(false))
                .andExpect(jsonPath("$.orderMatched").value(false));
    }

    @Test
    void flashcardsPracticeAndProgressBackupWorkEndToEnd() throws Exception {
        MvcResult sessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "1")
                        .param("newLimit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(5))
                .andReturn();

        long cardId = objectMapper.readTree(sessionRes.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + cardId + ",\"rating\":3,\"responseTimeMs\":1200}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(1));

        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"mode\":\"hanzi_to_meaning\",\"count\":3,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andReturn();

        JsonNode quizJson = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        long quizSessionId = quizJson.get("sessionId").asLong();
        JsonNode q0 = quizJson.get("questions").get(0);

        String submitBody = objectMapper.writeValueAsString(java.util.Map.of(
                "sessionId", quizSessionId,
                "answers", java.util.List.of(java.util.Map.of(
                        "entryId", q0.get("entryId").asLong(),
                        "questionType", q0.get("questionType").asString(),
                        "promptText", q0.get("promptText").asString(),
                        "submittedAnswer", q0.get("options").get(0).asString()))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(1));

        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.levelMastery.length()").value(3))
                .andExpect(jsonPath("$.totalReviews").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        MvcResult backupRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schemaVersion").value(1))
                .andReturn();

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupRes.getResponse().getContentAsString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }
}
