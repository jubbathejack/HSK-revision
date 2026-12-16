package com.hsk.app.audio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AudioStreamingIntegrationTest {

    private static Path fixtureAudioDir;
    private static String niHaoClipKey;
    private static String baClipKey;
    private static byte[] fakeNormalMp3;
    private static byte[] fakeSlowMp3;
    private static String normalSha256;
    private static String slowSha256;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AudioSeeder audioSeeder;

    @BeforeAll
    static void setupAudioFixture() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-audio-fixture-test.db-shm"));

        fixtureAudioDir = Files.createTempDirectory("hsk-audio-fixture");
        niHaoClipKey = AudioKeyGenerator.forReading("你好", "ni3 hao3");
        baClipKey = AudioKeyGenerator.forReading("八", "ba1");

        fakeNormalMp3 = new byte[1024];
        fakeNormalMp3[0] = 'I';
        fakeNormalMp3[1] = 'D';
        fakeNormalMp3[2] = '3';
        for (int i = 3; i < fakeNormalMp3.length; i++) {
            fakeNormalMp3[i] = (byte) (i & 0xFF);
        }

        fakeSlowMp3 = new byte[1536];
        fakeSlowMp3[0] = 'I';
        fakeSlowMp3[1] = 'D';
        fakeSlowMp3[2] = '3';
        for (int i = 3; i < fakeSlowMp3.length; i++) {
            fakeSlowMp3[i] = (byte) ((i * 3) & 0xFF);
        }

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        normalSha256 = HexFormat.of().formatHex(digest.digest(fakeNormalMp3));
        digest.reset();
        slowSha256 = HexFormat.of().formatHex(digest.digest(fakeSlowMp3));

        Path rdDir = fixtureAudioDir.resolve("clips/rd");
        Files.createDirectories(rdDir);
        Files.write(rdDir.resolve(niHaoClipKey + ".mp3"), fakeNormalMp3);
        Files.write(rdDir.resolve(niHaoClipKey + "_slow.mp3"), fakeSlowMp3);
        Files.write(rdDir.resolve(baClipKey + ".mp3"), fakeNormalMp3);

        Map<String, Object> niHaoEntry = new LinkedHashMap<>();
        niHaoEntry.put("clipKey", niHaoClipKey);
        niHaoEntry.put("targetType", "reading");
        niHaoEntry.put("chineseText", "你好");
        niHaoEntry.put("pinyinNumbered", "ni3 hao3");
        niHaoEntry.put("filePath", "clips/rd/" + niHaoClipKey + ".mp3");
        niHaoEntry.put("mimeType", "audio/mpeg");
        niHaoEntry.put("durationMs", 420);
        niHaoEntry.put("source", "tts");
        niHaoEntry.put("sha256", normalSha256);
        niHaoEntry.put("slowFilePath", "clips/rd/" + niHaoClipKey + "_slow.mp3");
        niHaoEntry.put("slowDurationMs", 560);
        niHaoEntry.put("slowSha256", slowSha256);

        Map<String, Object> baEntry = new LinkedHashMap<>();
        baEntry.put("clipKey", baClipKey);
        baEntry.put("targetType", "reading");
        baEntry.put("chineseText", "八");
        baEntry.put("pinyinNumbered", "ba1");
        baEntry.put("filePath", "clips/rd/" + baClipKey + ".mp3");
        baEntry.put("mimeType", "audio/mpeg");
        baEntry.put("durationMs", 310);
        baEntry.put("source", "tts");
        baEntry.put("sha256", normalSha256);

        ObjectMapper mapper = new ObjectMapper();
        String manifestJson = mapper.writeValueAsString(Map.of(
                "version", 2,
                "engine", "test-fixture",
                "format", "audio/mpeg",
                "sampleRateHz", 48000,
                "bitrate", "128k",
                "slowSpeed", 0.75,
                "clips", List.of(niHaoEntry, baEntry)));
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
    @Order(1)
    void streamsNormalAndSlowAudioWithRangeSupportAndCoverageStatus() throws Exception {
        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.totalClips").value(2))
                .andExpect(jsonPath("$.readingClips").value(2))
                .andExpect(jsonPath("$.slowClips").value(1))
                .andExpect(jsonPath("$.sampleRateHz").value(48000))
                .andExpect(jsonPath("$.coverageByLevel.length()").value(7))
                .andExpect(jsonPath("$.coverageByLevel[0].hskLevel").value(1))
                .andExpect(jsonPath("$.coverageByLevel[0].totalReadings").value(org.hamcrest.Matchers.greaterThanOrEqualTo(300)))
                .andExpect(jsonPath("$.coverageByLevel[0].coveredReadings").value(2))
                .andExpect(jsonPath("$.coverageByLevel[0].slowReadings").value(1))
                .andExpect(jsonPath("$.coverageByLevel[1].hskLevel").value(2))
                .andExpect(jsonPath("$.coverageByLevel[1].coveredReadings").value(0));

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
                .andExpect(header().string("X-Audio-Speed", "normal"))
                .andExpect(header().string("ETag", "\"" + normalSha256 + "\""))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));

        mockMvc.perform(get("/api/audio/" + niHaoClipKey).param("speed", "normal"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Audio-Speed", "normal"));

        byte[] slowBytes = mockMvc.perform(get("/api/audio/" + niHaoClipKey).param("speed", "slow"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "audio/mpeg"))
                .andExpect(header().string("X-Audio-Speed", "slow"))
                .andExpect(header().string("ETag", "\"" + slowSha256 + "\""))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("immutable")))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertArrayEquals(fakeSlowMp3, slowBytes);

        byte[] rangeBytes = mockMvc.perform(get("/api/audio/" + niHaoClipKey)
                        .header("Range", "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 0-511/1024"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertEquals(512, rangeBytes.length);

        byte[] slowRangeBytes = mockMvc.perform(get("/api/audio/" + niHaoClipKey)
                        .param("speed", "slow")
                        .header("Range", "bytes=0-511"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 0-511/1536"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertEquals(512, slowRangeBytes.length);

        mockMvc.perform(get("/api/audio/" + baClipKey).param("speed", "slow"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/audio/" + niHaoClipKey).param("speed", "fast"))
                .andExpect(status().isBadRequest());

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

    @Test
    @Order(2)
    void seederDetectsUpgradedSlowClipWhenClipCountIsUnchanged() throws Exception {
        Path rdDir = fixtureAudioDir.resolve("clips/rd");
        Files.write(rdDir.resolve(baClipKey + "_slow.mp3"), fakeSlowMp3);

        Map<String, Object> niHaoEntry = new LinkedHashMap<>();
        niHaoEntry.put("clipKey", niHaoClipKey);
        niHaoEntry.put("targetType", "reading");
        niHaoEntry.put("chineseText", "你好");
        niHaoEntry.put("pinyinNumbered", "ni3 hao3");
        niHaoEntry.put("filePath", "clips/rd/" + niHaoClipKey + ".mp3");
        niHaoEntry.put("mimeType", "audio/mpeg");
        niHaoEntry.put("durationMs", 420);
        niHaoEntry.put("source", "tts");
        niHaoEntry.put("sha256", normalSha256);
        niHaoEntry.put("slowFilePath", "clips/rd/" + niHaoClipKey + "_slow.mp3");
        niHaoEntry.put("slowDurationMs", 560);
        niHaoEntry.put("slowSha256", slowSha256);

        Map<String, Object> baUpgraded = new LinkedHashMap<>();
        baUpgraded.put("clipKey", baClipKey);
        baUpgraded.put("targetType", "reading");
        baUpgraded.put("chineseText", "八");
        baUpgraded.put("pinyinNumbered", "ba1");
        baUpgraded.put("filePath", "clips/rd/" + baClipKey + ".mp3");
        baUpgraded.put("mimeType", "audio/mpeg");
        baUpgraded.put("durationMs", 310);
        baUpgraded.put("source", "tts");
        baUpgraded.put("sha256", normalSha256);
        baUpgraded.put("slowFilePath", "clips/rd/" + baClipKey + "_slow.mp3");
        baUpgraded.put("slowDurationMs", 430);
        baUpgraded.put("slowSha256", slowSha256);

        String updatedManifest = objectMapper.writeValueAsString(Map.of(
                "version", 2,
                "engine", "test-fixture",
                "format", "audio/mpeg",
                "sampleRateHz", 48000,
                "bitrate", "128k",
                "slowSpeed", 0.75,
                "clips", List.of(niHaoEntry, baUpgraded)));
        Files.writeString(fixtureAudioDir.resolve("audio-manifest.json"), updatedManifest, StandardCharsets.UTF_8);

        audioSeeder.run(null);

        mockMvc.perform(get("/api/audio/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClips").value(2))
                .andExpect(jsonPath("$.slowClips").value(2))
                .andExpect(jsonPath("$.coverageByLevel[0].slowReadings").value(2));

        mockMvc.perform(get("/api/audio/" + baClipKey).param("speed", "slow"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Audio-Speed", "slow"))
                .andExpect(header().string("ETag", "\"" + slowSha256 + "\""));
    }
}
