package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hsk.app.dictionary.OfflineDataSeeder;
import com.hsk.app.lesson.LessonSeeder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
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
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("media-src 'self' blob:")))
                .andExpect(header().string("Content-Security-Policy",
                        org.hamcrest.Matchers.containsString("worker-src 'self'")))
                .andExpect(header().string("Permissions-Policy", "microphone=(self)"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/lessons.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/multi-char-writer.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/audio.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/speech.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/pcm-worklet.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/reader.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/components.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/tone-pairs.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/styles.css"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("LXGW WenKai GB")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Noto Sans CJK SC")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/canvas.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/js/canvas-settings.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("https://"))));

        mockMvc.perform(get("/api/handwriting/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strokeAnimationMode").value("smooth"))
                .andExpect(jsonPath("$.smoothStrokeAnimation").value(true))
                .andExpect(jsonPath("$.snapStrokes").value(true))
                .andExpect(jsonPath("$.showOrderNumbers").value(true))
                .andExpect(jsonPath("$.thinStylusInk").value(false));

        byte[] woff2Bytes = mockMvc.perform(get("/fonts/LXGWWenKaiGB-Regular.woff2"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertArrayEquals(new byte[]{'w', 'O', 'F', '2'}, Arrays.copyOf(woff2Bytes, 4));
    }

    @Test
    void staticAssetsUseContentEtagsAndIgnoreStaleLastModified() throws Exception {
        MvcResult appJsRes = mockMvc.perform(get("/js/app.js"))
                .andExpect(status().isOk())
                .andExpect(header().exists("ETag"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
                .andExpect(header().doesNotExist("Last-Modified"))
                .andReturn();

        String appJsEtag = appJsRes.getResponse().getHeader("ETag");
        assertFalse(appJsEtag == null || appJsEtag.isBlank());

        mockMvc.perform(get("/js/app.js")
                        .header("If-Modified-Since", "Fri, 01 Feb 1980 00:00:00 GMT"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", appJsEtag));

        mockMvc.perform(get("/js/app.js")
                        .header("If-None-Match", appJsEtag))
                .andExpect(status().isNotModified())
                .andExpect(header().string("ETag", appJsEtag));

        mockMvc.perform(get("/js/app.js")
                        .header("If-None-Match", "\"stale-etag\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", appJsEtag));

        for (String path : List.of(
                "/styles.css",
                "/index.html",
                "/sw.js",
                "/manifest.webmanifest",
                "/apple-touch-icon.png",
                "/icon-192.png",
                "/icon-512.png")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(header().exists("ETag"))
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-cache")))
                    .andExpect(header().doesNotExist("Last-Modified"));
        }

        byte[] pngMagic = new byte[]{(byte) 0x89, 'P', 'N', 'G'};
        for (String iconPath : List.of("/apple-touch-icon.png", "/icon-192.png", "/icon-512.png")) {
            byte[] pngBytes = mockMvc.perform(get(iconPath))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("image/png")))
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            assertArrayEquals(pngMagic, Arrays.copyOf(pngBytes, 4));
        }

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("rel=\"apple-touch-icon\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/apple-touch-icon.png")));

        mockMvc.perform(get("/manifest.webmanifest"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/icon-192.png")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("/icon-512.png")));
    }

    @Test
    void mutatingEndpointsEnforceCsrf() throws Exception {
        mockMvc.perform(post("/api/flashcards/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"cardType\":\"recognition\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/lessons/1/progress")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentStep\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void dictionaryCountsAndSearchMatchAllHskLevels() throws Exception {
        mockMvc.perform(get("/api/dictionary/search").param("level", "0").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(11000));

        mockMvc.perform(get("/api/dictionary/search").param("level", "1").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(300));

        mockMvc.perform(get("/api/dictionary/search").param("level", "2").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(200));

        mockMvc.perform(get("/api/dictionary/search").param("level", "3").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(500));

        mockMvc.perform(get("/api/dictionary/search").param("level", "4").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(1000));

        mockMvc.perform(get("/api/dictionary/search").param("level", "5").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(1600));

        mockMvc.perform(get("/api/dictionary/search").param("level", "6").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(1800));

        mockMvc.perform(get("/api/dictionary/search").param("level", "7").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalHsk").value(5600));

        mockMvc.perform(get("/api/dictionary/search")
                        .param("q", "fanguan")
                        .param("includeCedict", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].simplified").value("饭馆"))
                .andExpect(jsonPath("$.hskResults[0].readings[0].pinyinTone").value("fàn guǎn"));

        mockMvc.perform(get("/api/dictionary/search").param("q", "啰唆").param("level", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].simplified").value("啰唆"))
                .andExpect(jsonPath("$.hskResults[0].entryType").value("word"));

        mockMvc.perform(get("/api/dictionary/search").param("q", "高龄").param("level", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].readings[0].pinyinTone").value("gāo líng"));

        mockMvc.perform(get("/api/dictionary/search").param("q", "嗯").param("level", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].readings[0].pinyinTone").value("ǹg"));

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
        mockMvc.perform(get("/api/handwriting/character").param("char", "微"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstHskLevel").value(4))
                .andExpect(jsonPath("$.strokeCount").value(org.hamcrest.Matchers.greaterThan(5)));

        mockMvc.perform(get("/api/handwriting/character").param("char", "德"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strokeCount").value(org.hamcrest.Matchers.greaterThan(5)));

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
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"cardType\":\"recognition\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCardsForScope").value(300));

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
                .andExpect(jsonPath("$.totalQuestions").value(3));

        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.levelMastery.length()").value(7))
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

    @Test
    void lessonsEndToEndFlow() throws Exception {
        mockMvc.perform(get("/api/lessons"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(386))
                .andExpect(jsonPath("$.completedLessons").value(0))
                .andExpect(jsonPath("$.nextRecommendedLessonId").isNumber());

        mockMvc.perform(get("/api/lessons").param("level", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(15));

        MvcResult l2Res = mockMvc.perform(get("/api/lessons").param("level", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(10))
                .andReturn();

        mockMvc.perform(get("/api/lessons").param("level", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(25));

        MvcResult l4Res = mockMvc.perform(get("/api/lessons").param("level", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(40))
                .andReturn();

        mockMvc.perform(get("/api/lessons").param("level", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(64));

        mockMvc.perform(get("/api/lessons").param("level", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(72));

        MvcResult l7Res = mockMvc.perform(get("/api/lessons").param("level", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(160))
                .andReturn();

        long l4LessonId = objectMapper.readTree(l4Res.getResponse().getContentAsString())
                .get("lessons").get(0).get("id").asLong();
        mockMvc.perform(get("/api/lessons/" + l4LessonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskLevel").value(4))
                .andExpect(jsonPath("$.entries.length()").value(25))
                .andExpect(jsonPath("$.grammarNotes.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.characters.length()").value(org.hamcrest.Matchers.greaterThan(0)));

        long l7LessonId = objectMapper.readTree(l7Res.getResponse().getContentAsString())
                .get("lessons").get(0).get("id").asLong();
        mockMvc.perform(get("/api/lessons/" + l7LessonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskLevel").value(7))
                .andExpect(jsonPath("$.entries.length()").value(35))
                .andExpect(jsonPath("$.grammarNotes.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.characters.length()").value(org.hamcrest.Matchers.greaterThan(0)));

        mockMvc.perform(get("/api/lessons/99999"))
                .andExpect(status().isNotFound());

        JsonNode l2Json = objectMapper.readTree(l2Res.getResponse().getContentAsString());
        long lessonId = l2Json.get("lessons").get(0).get("id").asLong();
        String lessonSlug = l2Json.get("lessons").get(0).get("slug").asString();
        long otherLessonId = l2Json.get("lessons").get(1).get("id").asLong();

        MvcResult detailRes = mockMvc.perform(get("/api/lessons/" + lessonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.objectives.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.grammarNotes.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.entries.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.characters.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.phrases.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.progress.status").value("not_started"))
                .andReturn();

        JsonNode detailJson = objectMapper.readTree(detailRes.getResponse().getContentAsString());
        String firstChar = detailJson.get("characters").get(0).get("character").asString();

        Map<Long, JsonNode> entryById = new HashMap<>();
        for (JsonNode entry : detailJson.get("entries")) {
            entryById.put(entry.get("id").asLong(), entry);
        }

        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentStep", 2,
                                "vocabReviewed", true,
                                "grammarReviewed", true,
                                "passedHandwritingChar", firstChar))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("in_progress"))
                .andExpect(jsonPath("$.currentStep").value(2))
                .andExpect(jsonPath("$.vocabReviewed").value(true))
                .andExpect(jsonPath("$.grammarReviewed").value(true))
                .andExpect(jsonPath("$.handwritingPassedChars[0]").value(firstChar));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/progress")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "passedHandwritingChar", "龙"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handwritingPassedChars.length()").value(1));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/enroll-srs")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"recall\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(org.hamcrest.Matchers.greaterThan(0)));

        mockMvc.perform(post("/api/lessons/" + lessonId + "/enroll-srs")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"recall\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(0));

        MvcResult failQuizStart = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("lesson_checkpoint"))
                .andExpect(jsonPath("$.questions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andReturn();

        JsonNode failQuizJson = objectMapper.readTree(failQuizStart.getResponse().getContentAsString());
        long failSessionId = failQuizJson.get("sessionId").asLong();
        for (JsonNode q : failQuizJson.get("questions")) {
            assertTrue(entryById.containsKey(q.get("entryId").asLong()));
        }

        JsonNode fq0 = failQuizJson.get("questions").get(0);
        String wrongSubmit = objectMapper.writeValueAsString(Map.of(
                "sessionId", failSessionId,
                "answers", List.of(Map.of(
                        "entryId", fq0.get("entryId").asLong(),
                        "questionType", fq0.get("questionType").asString(),
                        "promptText", fq0.get("promptText").asString(),
                        "submittedAnswer", "__wrong_answer__"))));

        mockMvc.perform(post("/api/lessons/" + otherLessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongSubmit))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongSubmit))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passedCheckpoint").value(false))
                .andExpect(jsonPath("$.updatedProgress.status").value("in_progress"))
                .andExpect(jsonPath("$.updatedProgress.attemptsCount").value(1));

        MvcResult passQuizStart = mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/start")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode passQuizJson = objectMapper.readTree(passQuizStart.getResponse().getContentAsString());
        long passSessionId = passQuizJson.get("sessionId").asLong();

        List<Map<String, Object>> correctAnswers = new ArrayList<>();
        for (JsonNode q : passQuizJson.get("questions")) {
            long eid = q.get("entryId").asLong();
            String qType = q.get("questionType").asString();
            JsonNode entry = entryById.get(eid);
            JsonNode primary = entry.get("readings").get(0);

            Map<String, Object> ans = new HashMap<>();
            ans.put("entryId", eid);
            ans.put("questionType", qType);
            ans.put("promptText", q.get("promptText").asString());

            if ("handwriting".equals(qType)) {
                List<JsonNode> charStrokes = new ArrayList<>();
                JsonNode targetCharsNode = q.get("targetCharacters");
                if (targetCharsNode != null && targetCharsNode.isArray() && !targetCharsNode.isEmpty()) {
                    for (JsonNode chNode : targetCharsNode) {
                        MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                                        .param("char", chNode.asString()))
                                .andExpect(status().isOk())
                                .andReturn();
                        charStrokes.add(objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians"));
                    }
                } else {
                    String targetChar = q.get("targetCharacter").asString();
                    MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                                    .param("char", targetChar))
                            .andExpect(status().isOk())
                            .andReturn();
                    charStrokes.add(objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians"));
                }
                ans.put("submittedAnswer", "handwriting");
                ans.put("targetCharacter", q.get("targetCharacter").asString());
                ans.put("characterStrokes", charStrokes);
            } else {
                String expected = switch (qType) {
                    case "meaning_to_hanzi", "cloze" -> entry.get("simplified").asString();
                    case "tone" -> primary.get("pinyinTone").asString();
                    default -> primary.get("definition").asString();
                };
                ans.put("submittedAnswer", expected);
            }
            correctAnswers.add(ans);
        }

        mockMvc.perform(post("/api/lessons/" + lessonId + "/quiz/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", passSessionId,
                                "answers", correctAnswers))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passedCheckpoint").value(true))
                .andExpect(jsonPath("$.quizResult.score").value(1.0))
                .andExpect(jsonPath("$.updatedProgress.status").value("completed"))
                .andExpect(jsonPath("$.updatedProgress.completedAt").isNotEmpty());

        mockMvc.perform(get("/api/progress/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalLessons").value(386))
                .andExpect(jsonPath("$.completedLessons").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.lessonProgressByLevel.length()").value(7));

        MvcResult exportRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lessonProgress.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andReturn();
        JsonNode exportJson = objectMapper.readTree(exportRes.getResponse().getContentAsString());
        boolean foundLessonSlug = false;
        for (JsonNode lp : exportJson.get("lessonProgress")) {
            if (lessonSlug.equals(lp.get("slug").asString())) {
                assertEquals("completed", lp.get("status").asString());
                foundLessonSlug = true;
            }
        }
        assertTrue(foundLessonSlug);
        assertFalse(exportJson.get("exportedAt").asString().isBlank());

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(exportRes.getResponse().getContentAsString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedLessons").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        String legacyV1Backup = objectMapper.writeValueAsString(Map.of(
                "schemaVersion", 1,
                "exportedAt", "2026-12-13T10:00:00Z",
                "srsCards", List.of(),
                "handwritingAttempts", List.of()));
        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(legacyV1Backup))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedLessons").value(0));
    }

    @Test
    void audioClipsAndListeningModeWorkEndToEnd() throws Exception {
        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        mockMvc.perform(get("/api/audio/invalid!key"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/audio/rd_0000000000000000"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"listening\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(200));

        if (!Files.isRegularFile(Path.of("data/audio/audio-manifest.json"))) {
            return;
        }

        MvcResult statusRes = mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClips").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2840)))
                .andExpect(jsonPath("$.readingClips").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1008)))
                .andExpect(jsonPath("$.phraseClips").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1768)))
                .andExpect(jsonPath("$.grammarClips").value(org.hamcrest.Matchers.greaterThanOrEqualTo(64)))
                .andExpect(jsonPath("$.coverageByLevel.length()").value(7))
                .andReturn();
        JsonNode statusJson = objectMapper.readTree(statusRes.getResponse().getContentAsString());

        MvcResult searchRes = mockMvc.perform(get("/api/dictionary/search").param("q", "你好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].readings[0].audioClipKey").isNotEmpty())
                .andReturn();
        JsonNode entry0 = objectMapper.readTree(searchRes.getResponse().getContentAsString())
                .get("hskResults").get(0);
        String clipKey = entry0.get("readings").get(0).get("audioClipKey").asString();

        mockMvc.perform(get("/api/dictionary/entries/" + entry0.get("id").asLong()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioUrl").value("/api/audio/" + clipKey));

        mockMvc.perform(get("/api/audio/" + clipKey))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "audio/mpeg"))
                .andExpect(header().string("X-Audio-Speed", "normal"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")));

        byte[] rangeBytes = mockMvc.perform(get("/api/audio/" + clipKey)
                        .header("Range", "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().exists("Content-Range"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertEquals(512, rangeBytes.length);

        if (statusJson.path("slowClips").asLong(0) > 0) {
            mockMvc.perform(get("/api/audio/" + clipKey).param("speed", "slow"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "audio/mpeg"))
                    .andExpect(header().string("X-Audio-Speed", "slow"))
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")));

            byte[] slowRangeBytes = mockMvc.perform(get("/api/audio/" + clipKey)
                            .param("speed", "slow")
                            .header("Range", "bytes=0-511"))
                    .andExpect(status().isPartialContent())
                    .andExpect(header().exists("Content-Range"))
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            assertEquals(512, slowRangeBytes.length);
        }

        mockMvc.perform(get("/api/phrases").param("level", "1").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phrases[0].audioClipKey").isNotEmpty());

        mockMvc.perform(get("/api/lessons/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].readings[0].audioClipKey").isNotEmpty())
                .andExpect(jsonPath("$.phrases[0].audioClipKey").isNotEmpty())
                .andExpect(jsonPath("$.grammarNotes[0].examples[0].audioClipKey").isNotEmpty());

        mockMvc.perform(get("/api/handwriting/character").param("char", "十"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioClipKey").isNotEmpty());

        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"listening\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCardsForScope").value(200));

        mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "2")
                        .param("cardType", "listening")
                        .param("newLimit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(3))
                .andExpect(jsonPath("$.cards[0].readings[0].audioClipKey").isNotEmpty());

        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"listening\",\"count\":3,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andExpect(jsonPath("$.questions[0].questionType").value("listening"))
                .andExpect(jsonPath("$.questions[0].audioClipKey").isNotEmpty())
                .andReturn();

        JsonNode quizJson = objectMapper.readTree(quizStart.getResponse().getContentAsString());
        JsonNode q0 = quizJson.get("questions").get(0);
        String submitBody = objectMapper.writeValueAsString(Map.of(
                "sessionId", quizJson.get("sessionId").asLong(),
                "answers", List.of(Map.of(
                        "entryId", q0.get("entryId").asLong(),
                        "questionType", "listening",
                        "promptText", q0.get("promptText").asString(),
                        "submittedAnswer", q0.get("options").get(0).asString()))));

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(submitBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(3));
    }

    @Test
    void incrementalUpgradeFromLevels1To3PreservesProgressAndAddsLevels4To9() throws Exception {
        Path tempDb = Path.of("/tmp/hsk-upgrade-test.db");
        Files.deleteIfExists(tempDb);
        Files.deleteIfExists(Path.of("/tmp/hsk-upgrade-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-upgrade-test.db-shm"));

        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:sqlite:" + tempDb + "?foreign_keys=on", true);
        try {
            Flyway.configure()
                    .dataSource(ds)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("PRAGMA journal_mode=WAL;");
            jdbc.execute("PRAGMA synchronous=NORMAL;");
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            OfflineDataSeeder dataSeeder = new OfflineDataSeeder(jdbc, objectMapper);
            LessonSeeder lessonSeeder = new LessonSeeder(jdbc, objectMapper);
            DefaultApplicationArguments args = new DefaultApplicationArguments();

            // Seed full DB then roll back L4–9 + user progress simulation to mimic an existing L1–3 DB
            tx.executeWithoutResult(status -> {
                try {
                    dataSeeder.run(args);
                    lessonSeeder.run(args);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });

            Long l1EntryId = jdbc.queryForObject(
                    "SELECT id FROM hsk_entries WHERE hsk_level = 1 AND source_order = 1",
                    Long.class);
            Long l1LessonId = jdbc.queryForObject(
                    "SELECT id FROM lessons WHERE hsk_level = 1 AND lesson_number = 1",
                    Long.class);

            jdbc.update("INSERT INTO srs_cards (entry_id, card_type, state, due_at) VALUES (?, 'recognition', 'review', '2026-12-20T00:00:00Z')",
                    l1EntryId);
            jdbc.update("INSERT INTO lesson_progress (lesson_id, status, current_step, updated_at) VALUES (?, 'completed', 4, '2026-12-14T00:00:00Z')",
                    l1LessonId);

            // Simulate pre-upgrade L1–3 state by deleting L4–7 rows
            jdbc.update("DELETE FROM lessons WHERE hsk_level >= 4");
            jdbc.update("DELETE FROM hsk_entries WHERE hsk_level >= 4");
            jdbc.update("DELETE FROM hanzi_characters WHERE first_hsk_level >= 4");
            jdbc.update("DELETE FROM example_phrases WHERE hsk_level >= 4");

            assertEquals(1000, jdbc.queryForObject("SELECT COUNT(*) FROM hsk_entries", Integer.class));
            assertEquals(50, jdbc.queryForObject("SELECT COUNT(*) FROM lessons", Integer.class));

            // Re-run seeders incrementally on the upgraded DB
            tx.executeWithoutResult(status -> {
                try {
                    dataSeeder.run(args);
                    lessonSeeder.run(args);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });

            assertEquals(11000, jdbc.queryForObject("SELECT COUNT(*) FROM hsk_entries", Integer.class));
            assertEquals(386, jdbc.queryForObject("SELECT COUNT(*) FROM lessons", Integer.class));
            assertEquals(l1EntryId, jdbc.queryForObject(
                    "SELECT entry_id FROM srs_cards WHERE card_type = 'recognition'", Long.class));
            assertEquals("completed", jdbc.queryForObject(
                    "SELECT status FROM lesson_progress WHERE lesson_id = ?", String.class, l1LessonId));
        } finally {
            ds.destroy();
            Files.deleteIfExists(tempDb);
            Files.deleteIfExists(Path.of("/tmp/hsk-upgrade-test.db-wal"));
            Files.deleteIfExists(Path.of("/tmp/hsk-upgrade-test.db-shm"));
        }
    }

    @Test
    void multiCharacterHandwritingAndDictationWorkEndToEnd() throws Exception {
        // 1. Enroll Level 2 into dictation SRS flashcards (never touches Level 1 recognition)
        mockMvc.perform(post("/api/flashcards/enroll")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"cardType\":\"dictation\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enrolledCount").value(200));

        MvcResult dictSessionRes = mockMvc.perform(get("/api/flashcards/session")
                        .param("level", "2")
                        .param("cardType", "dictation")
                        .param("newLimit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cards.length()").value(5))
                .andExpect(jsonPath("$.cards[0].cardType").value("dictation"))
                .andExpect(jsonPath("$.cards[0].characters.length()").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andReturn();

        long dictCardId = objectMapper.readTree(dictSessionRes.getResponse().getContentAsString())
                .get("cards").get(0).get("cardId").asLong();

        mockMvc.perform(post("/api/flashcards/review")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardId\":" + dictCardId + ",\"rating\":3,\"responseTimeMs\":2400}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(1));

        // Verify JSON export/import round-trips dictation cards cleanly
        MvcResult backupRes = mockMvc.perform(get("/api/progress/export"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(backupRes.getResponse().getContentAsString().contains("\"dictation\""));

        mockMvc.perform(post("/api/progress/import")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(backupRes.getResponse().getContentAsString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCards").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        // Verify Level 2 lesson enrollment supports dictation
        MvcResult l2LessonsRes = mockMvc.perform(get("/api/lessons").param("level", "2"))
                .andExpect(status().isOk())
                .andReturn();
        long l2LessonId = objectMapper.readTree(l2LessonsRes.getResponse().getContentAsString())
                .get("lessons").get(0).get("id").asLong();
        mockMvc.perform(post("/api/lessons/" + l2LessonId + "/enroll-srs")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardTypes\":[\"dictation\"]}"))
                .andExpect(status().isOk());

        // 2. Multi-character handwriting quiz (Level 7 includes multi-char words & idioms)
        MvcResult hwQuizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":7,\"mode\":\"handwriting\",\"count\":10,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andReturn();

        JsonNode hwQuizJson = objectMapper.readTree(hwQuizStart.getResponse().getContentAsString());
        long hwSessionId = hwQuizJson.get("sessionId").asLong();
        JsonNode multiCharQuestion = null;
        int multiCharIdx = -1;
        for (int i = 0; i < hwQuizJson.get("questions").size(); i++) {
            JsonNode q = hwQuizJson.get("questions").get(i);
            assertEquals("handwriting", q.get("questionType").asString());
            assertEquals(q.get("targetCharacters").size(), q.get("targetCharacterCount").asInt());
            if (q.get("targetCharacterCount").asInt() >= 2 && multiCharQuestion == null) {
                multiCharQuestion = q;
                multiCharIdx = i;
            }
        }
        assertTrue(multiCharQuestion != null, "Expected at least one multi-character Level 7 handwriting question");

        List<JsonNode> passCharStrokes = new ArrayList<>();
        for (JsonNode chNode : multiCharQuestion.get("targetCharacters")) {
            MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                            .param("char", chNode.asString()))
                    .andExpect(status().isOk())
                    .andReturn();
            passCharStrokes.add(objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians"));
        }

        Map<String, Object> hwPassAns = new HashMap<>();
        hwPassAns.put("entryId", multiCharQuestion.get("entryId").asLong());
        hwPassAns.put("questionType", "handwriting");
        hwPassAns.put("promptText", multiCharQuestion.get("promptText").asString());
        hwPassAns.put("submittedAnswer", "handwriting");
        hwPassAns.put("targetCharacter", multiCharQuestion.get("targetCharacter").asString());
        hwPassAns.put("characterStrokes", passCharStrokes);

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", hwSessionId,
                                "answers", List.of(hwPassAns)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(hwQuizJson.get("questions").size()))
                .andExpect(jsonPath("$.correctCount").value(1))
                .andExpect(jsonPath("$.results[" + multiCharIdx + "].correct").value(true))
                .andExpect(jsonPath("$.results[" + multiCharIdx + "].characterResults.length()")
                        .value(multiCharQuestion.get("targetCharacterCount").asInt()));

        // Separate session verifies failing character stroke breakdown
        MvcResult hwFailStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":7,\"mode\":\"handwriting\",\"count\":1,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode hwFailJson = objectMapper.readTree(hwFailStart.getResponse().getContentAsString());
        long hwFailSessionId = hwFailJson.get("sessionId").asLong();
        JsonNode hfq0 = hwFailJson.get("questions").get(0);
        List<Object> failCharStrokes = new ArrayList<>();
        for (int i = 0; i < hfq0.get("targetCharacterCount").asInt(); i++) {
            failCharStrokes.add(List.of());
        }
        Map<String, Object> hwFailAns = new HashMap<>();
        hwFailAns.put("entryId", hfq0.get("entryId").asLong());
        hwFailAns.put("questionType", "handwriting");
        hwFailAns.put("promptText", hfq0.get("promptText").asString());
        hwFailAns.put("submittedAnswer", "handwriting");
        hwFailAns.put("targetCharacter", hfq0.get("targetCharacter").asString());
        hwFailAns.put("characterStrokes", failCharStrokes);

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", hwFailSessionId,
                                "answers", List.of(hwFailAns)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(1))
                .andExpect(jsonPath("$.correctCount").value(0))
                .andExpect(jsonPath("$.results[0].correct").value(false))
                .andExpect(jsonPath("$.results[0].characterResults[0].passed").value(false));

        // 3. Dictation (听写) quiz hides Hanzi/pinyin and grades all characters
        boolean hasAudioManifest = Files.isRegularFile(Path.of("data/audio/audio-manifest.json"));
        MvcResult dictQuizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"dictation\",\"count\":3,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(3))
                .andReturn();

        JsonNode dictQuizJson = objectMapper.readTree(dictQuizStart.getResponse().getContentAsString());
        long dictQuizSessionId = dictQuizJson.get("sessionId").asLong();
        JsonNode dq0 = dictQuizJson.get("questions").get(0);
        assertEquals("dictation", dq0.get("questionType").asString());
        assertTrue(dq0.get("targetCharacter").isNull());
        assertEquals(0, dq0.get("targetCharacters").size());
        assertTrue(dq0.get("targetCharacterCount").asInt() >= 1);
        if (hasAudioManifest) {
            assertFalse(dq0.get("audioClipKey").isNull());
            assertFalse(dq0.get("audioClipKey").asString().isBlank());
        }

        // Fetch canonical entry characters for dq0 to confirm Hanzi & pinyin were hidden and grading passes
        MvcResult entryDetailRes = mockMvc.perform(get("/api/dictionary/entries/" + dq0.get("entryId").asLong()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode entryDetailJson = objectMapper.readTree(entryDetailRes.getResponse().getContentAsString());
        String simplified = entryDetailJson.get("simplified").asString();
        String primaryPinyin = entryDetailJson.get("readings").get(0).get("pinyinTone").asString();
        assertFalse(dq0.get("promptText").asString().contains(simplified));
        assertFalse(dq0.get("hintText").asString().contains(simplified));
        String hintText = dq0.get("hintText").asString();
        assertTrue(hintText.startsWith("听写 Dictation — "));
        assertFalse(Pattern.compile("(?<![\\p{L}])" + Pattern.quote(primaryPinyin) + "(?![\\p{L}])")
                .matcher(hintText).find());

        List<JsonNode> dictPassStrokes = new ArrayList<>();
        for (JsonNode chObj : entryDetailJson.get("characters")) {
            MvcResult charRes = mockMvc.perform(get("/api/handwriting/character")
                            .param("char", chObj.get("character").asString()))
                    .andExpect(status().isOk())
                    .andReturn();
            dictPassStrokes.add(objectMapper.readTree(charRes.getResponse().getContentAsString()).get("medians"));
        }

        Map<String, Object> dictPassAns = new HashMap<>();
        dictPassAns.put("entryId", dq0.get("entryId").asLong());
        dictPassAns.put("questionType", "dictation");
        dictPassAns.put("promptText", dq0.get("promptText").asString());
        dictPassAns.put("submittedAnswer", "dictation");
        dictPassAns.put("characterStrokes", dictPassStrokes);

        JsonNode dq1 = dictQuizJson.get("questions").get(1);
        List<Object> dictFailStrokes = new ArrayList<>();
        for (int i = 0; i < dq1.get("targetCharacterCount").asInt(); i++) {
            dictFailStrokes.add(List.of());
        }
        Map<String, Object> dictFailAns = new HashMap<>();
        dictFailAns.put("entryId", dq1.get("entryId").asLong());
        dictFailAns.put("questionType", "dictation");
        dictFailAns.put("promptText", dq1.get("promptText").asString());
        dictFailAns.put("submittedAnswer", "dictation");
        dictFailAns.put("characterStrokes", dictFailStrokes);

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", dictQuizSessionId,
                                "answers", List.of(dictPassAns, dictFailAns)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuestions").value(3))
                .andExpect(jsonPath("$.correctCount").value(1))
                .andExpect(jsonPath("$.results[0].correct").value(true))
                .andExpect(jsonPath("$.results[0].expectedAnswer").value(simplified))
                .andExpect(jsonPath("$.results[1].correct").value(false));
    }

    @Test
    void offlineReaderSegmentsChineseTextAndReportsReadabilityWithCsrf() throws Exception {
        mockMvc.perform(post("/api/reader/analyze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"今天天气很好。\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"   \"}"))
                .andExpect(status().isBadRequest());

        MvcResult res = mockMvc.perform(post("/api/reader/analyze")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"今天天气很好，人工智能和绿茶都很棒。\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.characterCount").value(org.hamcrest.Matchers.greaterThan(10)))
                .andExpect(jsonPath("$.totalWordTokens").value(org.hamcrest.Matchers.greaterThan(5)))
                .andExpect(jsonPath("$.tokens[?(@.text == '今天')].hskLevel").value(org.hamcrest.Matchers.hasItem(1)))
                .andExpect(jsonPath("$.tokens[?(@.text == '人工智能')].hskLevel").value(org.hamcrest.Matchers.hasItem(6)))
                .andExpect(jsonPath("$.readability.hsk1To3Count").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.readability.hsk4To6Count").value(org.hamcrest.Matchers.greaterThan(0)))
                .andReturn();

        JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
        JsonNode r = body.get("readability");
        int pctSum = r.get("hsk1To3Pct").asInt()
                + r.get("hsk4To6Pct").asInt()
                + r.get("hsk7To9Pct").asInt()
                + r.get("nonHskPct").asInt();
        assertEquals(100, pctSum);
    }

    @Test
    void componentRadicalAndConfusableExplorerEndpointsWorkOffline() throws Exception {
        mockMvc.perform(get("/api/handwriting/radicals").param("level", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThan(50)))
                .andExpect(jsonPath("$[0].radical").isNotEmpty());

        mockMvc.perform(get("/api/handwriting/characters")
                        .param("level", "0")
                        .param("radical", "氵")
                        .param("minStrokes", "6")
                        .param("maxStrokes", "12")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$[0].radical").value("氵"));

        mockMvc.perform(get("/api/handwriting/components/lookup").param("component", "青"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.component").value("青"))
                .andExpect(jsonPath("$.totalCharacters").value(org.hamcrest.Matchers.greaterThanOrEqualTo(6)))
                .andExpect(jsonPath("$.groups[*].characters[*].character")
                        .value(org.hamcrest.Matchers.hasItems("请", "清", "情", "晴", "精", "静")));

        mockMvc.perform(get("/api/handwriting/confusables").param("char", "已"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visuallySimilar[*].character")
                        .value(org.hamcrest.Matchers.hasItems("己", "巳")));

        mockMvc.perform(get("/api/handwriting/confusables").param("char", "做"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.homophones.length()").value(org.hamcrest.Matchers.greaterThan(0)));
    }

    @Test
    void confusableQuizzesAndTonePairDrillsWorkEndToEnd() throws Exception {
        // Confusable choice quiz on HSK Level 2 (preserves Level 1 SRS isolation)
        MvcResult choiceStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"confusable_choice\",\"count\":2,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andExpect(jsonPath("$.questions[0].questionType").value("confusable_choice"))
                .andExpect(jsonPath("$.questions[0].options.length()").value(4))
                .andReturn();

        JsonNode choiceJson = objectMapper.readTree(choiceStart.getResponse().getContentAsString());
        long choiceSessionId = choiceJson.get("sessionId").asLong();
        JsonNode cq0 = choiceJson.get("questions").get(0);
        MvcResult cqDetailRes = mockMvc.perform(get("/api/dictionary/entries/" + cq0.get("entryId").asLong()))
                .andExpect(status().isOk())
                .andReturn();
        String expectedSimplified = objectMapper.readTree(cqDetailRes.getResponse().getContentAsString())
                .get("simplified").asString();

        mockMvc.perform(post("/api/practice/submit")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sessionId", choiceSessionId,
                                "answers", List.of(Map.of(
                                        "entryId", cq0.get("entryId").asLong(),
                                        "questionType", "confusable_choice",
                                        "promptText", cq0.get("promptText").asString(),
                                        "submittedAnswer", expectedSimplified))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.correctCount").value(1));

        // Confusable handwriting drill on HSK Level 2
        MvcResult hwStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":2,\"mode\":\"confusable_handwriting\",\"count\":1,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(1))
                .andExpect(jsonPath("$.questions[0].questionType").value("confusable_handwriting"))
                .andReturn();
        JsonNode hq0 = objectMapper.readTree(hwStart.getResponse().getContentAsString()).get("questions").get(0);
        assertTrue(hq0.get("targetCharacterCount").asInt() >= 1);

        // Tone-pair drill CSRF enforcement + targeted generation
        mockMvc.perform(post("/api/practice/tone-pair/start")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":0,\"firstTone\":2,\"secondTone\":3,\"drillMode\":\"speaking\",\"count\":3}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/practice/tone-pair/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":0,\"firstTone\":2,\"secondTone\":3,\"drillMode\":\"speaking\",\"count\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("tone_pair_2_3"))
                .andExpect(jsonPath("$.questions.length()").value(5))
                .andExpect(jsonPath("$.questions[0].questionType").value("speaking"));

        mockMvc.perform(post("/api/practice/tone-pair/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":0,\"firstTone\":4,\"secondTone\":4,\"drillMode\":\"tone\",\"sandhiRule\":\"bu_sandhi\",\"count\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("tone_pair_bu_sandhi"))
                .andExpect(jsonPath("$.questions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.questions[0].promptText").value(org.hamcrest.Matchers.startsWith("不")));

        mockMvc.perform(post("/api/practice/tone-pair/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":0,\"firstTone\":1,\"secondTone\":4,\"drillMode\":\"tone\",\"sandhiRule\":\"yi_to_t2\",\"count\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quizMode").value("tone_pair_yi_to_t2"))
                .andExpect(jsonPath("$.questions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.questions[0].promptText").value(org.hamcrest.Matchers.startsWith("一")));
    }
}
