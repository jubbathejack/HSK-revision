package com.hsk.app.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class AudioStreamingIntegrationTest {

    private static Path fixtureAudioDir;
    private static String niHaoClipKey;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void setupAudioFixture() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db-shm"));

        fixtureAudioDir = Files.createTempDirectory("hsk-audio-fixture");
        niHaoClipKey = AudioKeyGenerator.forReading("你好", "ni3 hao3");
        String baClipKey = AudioKeyGenerator.forReading("八", "ba1");

        byte[] fakeMp3 = new byte[1024];
        fakeMp3[0] = 'I';
        fakeMp3[1] = 'D';
        fakeMp3[2] = '3';
        for (int i = 3; i < fakeMp3.length; i++) {
            fakeMp3[i] = (byte) (i & 0xFF);
        }
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(fakeMp3));

        Path rdDir = fixtureAudioDir.resolve("clips/rd");
        Files.createDirectories(rdDir);
        Files.write(rdDir.resolve(niHaoClipKey + ".mp3"), fakeMp3);
        Files.write(rdDir.resolve(baClipKey + ".mp3"), fakeMp3);

        ObjectMapper mapper = new ObjectMapper();
        String manifestJson = mapper.writeValueAsString(Map.of(
                "version", 1,
                "engine", "test-fixture",
                "format", "audio/mpeg",
                "sampleRateHz", 24000,
                "clips", List.of(
                        Map.of(
                                "clipKey", niHaoClipKey,
                                "targetType", "reading",
                                "chineseText", "你好",
                                "pinyinNumbered", "ni3 hao3",
                                "filePath", "clips/rd/" + niHaoClipKey + ".mp3",
                                "mimeType", "audio/mpeg",
                                "durationMs", 420,
                                "source", "tts",
                                "sha256", sha256),
                        Map.of(
                                "clipKey", baClipKey,
                                "targetType", "reading",
                                "chineseText", "八",
                                "pinyinNumbered", "ba1",
                                "filePath", "clips/rd/" + baClipKey + ".mp3",
                                "mimeType", "audio/mpeg",
                                "durationMs", 310,
                                "source", "tts",
                                "sha256", sha256))));
        Files.writeString(fixtureAudioDir.resolve("audio-manifest.json"), manifestJson, StandardCharsets.UTF_8);
    }

    @AfterAll
    static void cleanupAudioFixture() throws Exception {
        if (fixtureAudioDir != null && Files.exists(fixtureAudioDir)) {
            try (var walk = Files.walk(fixtureAudioDir)) {
                for (Path p : walk.sorted((a, b) -> b.compareTo(a)).toList()) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("HSK_DB_PATH", () -> "/tmp/hsk-audio-fixture-test.db");
        registry.add("HSK_AUDIO_DIR", () -> fixtureAudioDir.toString());
    }

    @Test
    void streamsAudioWithRangeSupportAndLinksReadings() throws Exception {
        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.totalClips").value(2))
                .andExpect(jsonPath("$.readingClips").value(2));

        MvcResult searchRes = mockMvc.perform(get("/api/dictionary/search").param("q", "你好"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hskResults[0].readings[0].audioClipKey").value(niHaoClipKey))
                .andReturn();
        long entryId = objectMapper.readTree(searchRes.getResponse().getContentAsString())
                .get("hskResults").get(0).get("id").asLong();

        mockMvc.perform(get("/api/dictionary/entries/" + entryId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audioUrl").value("/api/audio/" + niHaoClipKey));

        mockMvc.perform(get("/api/audio/" + niHaoClipKey))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "audio/mpeg"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        byte[] rangeBytes = mockMvc.perform(get("/api/audio/" + niHaoClipKey)
                        .header("Range", "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 0-511/1024"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertEquals(512, rangeBytes.length);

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

        MvcResult quizStart = mockMvc.perform(post("/api/practice/start")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":1,\"mode\":\"listening\",\"count\":2,\"focusWeak\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andReturn();
        JsonNode q0 = objectMapper.readTree(quizStart.getResponse().getContentAsString())
                .get("questions").get(0);
        assertEquals("listening", q0.get("questionType").asString());
        assertEquals(true, q0.get("audioClipKey").asString().startsWith("rd_"));
    }
}
