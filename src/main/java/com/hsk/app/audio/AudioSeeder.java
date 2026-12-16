package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Seeds {@code audio_clips} from {@code audio-manifest.json} and links HSK vocabulary readings
 * and example phrases after core datasets and lessons have been populated.
 */
@Component
@Order(3)
public class AudioSeeder implements ApplicationRunner {

    /**
     * Logger for offline audio pack seeding.
     */
    private static final Logger LOG = LoggerFactory.getLogger(AudioSeeder.class);

    /**
     * Filename of the offline audio manifest inside the configured audio directory.
     */
    private static final String MANIFEST_FILENAME = "audio-manifest.json";

    /**
     * Allowed clip key pattern matching {@link AudioService}.
     */
    private static final Pattern SAFE_KEY_PATTERN = Pattern.compile("^[a-z0-9_-]{8,64}$");

    /**
     * Audio configuration properties.
     */
    private final AudioProperties properties;

    /**
     * Audio repository managing clip metadata and links.
     */
    private final AudioRepository repository;

    /**
     * Jackson object mapper used to parse {@code audio-manifest.json}.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the audio seeder.
     *
     * @param properties audio properties
     * @param repository audio repository
     * @param objectMapper Jackson JSON mapper
     */
    public AudioSeeder(AudioProperties properties, AudioRepository repository, ObjectMapper objectMapper) {
        this.properties = properties;
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /**
     * Indexes the offline audio manifest if present, incrementally updating changed or new clips,
     * and links any unlinked readings and phrases.
     *
     * @param args Spring Boot application arguments
     * @throws IOException if an existing manifest file cannot be parsed
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        if (!properties.isEnabled()) {
            LOG.info("Offline audio clip seeding skipped because hsk.audio.enabled=false.");
            return;
        }

        JsonNode manifest = loadManifest();
        if (manifest == null) {
            LOG.info("No offline audio manifest found in '{}' or classpath; audio playback remains inactive.",
                    properties.getDirectory());
            return;
        }

        long startMs = System.currentTimeMillis();
        Integer manifestSampleRate = parsePositiveInt(manifest.get("sampleRateHz"));
        List<AudioClipRecord> clips = parseManifestClips(manifest, manifestSampleRate);

        Map<String, String> existingFingerprints = repository.findClipFingerprints();
        List<AudioClipRecord> toUpsert = new ArrayList<>();
        for (AudioClipRecord clip : clips) {
            String currentFp = existingFingerprints.get(clip.clipKey());
            if (!Objects.equals(currentFp, AudioRepository.fingerprint(clip))) {
                toUpsert.add(clip);
            }
        }

        if (!toUpsert.isEmpty()) {
            repository.upsertClipsBatch(toUpsert);
            LOG.info("Indexed {} new/updated offline audio clips from manifest (total manifest clips: {}, sampleRateHz: {}).",
                    toUpsert.size(), clips.size(), manifestSampleRate);
        }

        int linkedReadings = repository.linkReadingsToAudio();
        int linkedPhrases = repository.linkPhrasesToAudio();
        if (linkedReadings > 0 || linkedPhrases > 0 || !toUpsert.isEmpty()) {
            LOG.info("Linked {} readings and {} phrases to offline audio clips in {} ms.",
                    linkedReadings, linkedPhrases, System.currentTimeMillis() - startMs);
        }
    }

    /**
     * Loads {@code audio-manifest.json} from the configured directory, falling back to classpath if absent.
     *
     * @return parsed manifest JSON root node, or {@code null} if unavailable
     * @throws IOException if the manifest exists but cannot be read
     */
    private JsonNode loadManifest() throws IOException {
        Path fsManifest = Path.of(properties.getDirectory()).toAbsolutePath().normalize().resolve(MANIFEST_FILENAME);
        if (Files.isRegularFile(fsManifest)) {
            try (InputStream in = Files.newInputStream(fsManifest)) {
                return objectMapper.readTree(in);
            }
        }
        ClassPathResource cpManifest = new ClassPathResource("data/audio/" + MANIFEST_FILENAME);
        if (cpManifest.exists()) {
            try (InputStream in = cpManifest.getInputStream()) {
                return objectMapper.readTree(in);
            }
        }
        return null;
    }

    /**
     * Parses and validates clip records from the manifest JSON tree, rejecting unsafe relative paths.
     *
     * @param manifest root JSON object of {@code audio-manifest.json}
     * @param manifestSampleRate top-level sample rate in Hz, if specified
     * @return validated list of {@link AudioClipRecord}
     */
    private List<AudioClipRecord> parseManifestClips(JsonNode manifest, Integer manifestSampleRate) {
        JsonNode clipsNode = manifest.get("clips");
        if (clipsNode == null || !clipsNode.isArray()) {
            return List.of();
        }
        List<AudioClipRecord> result = new ArrayList<>(clipsNode.size());
        for (JsonNode node : clipsNode) {
            String clipKey = node.path("clipKey").asString("");
            String filePath = node.path("filePath").asString("");
            if (!SAFE_KEY_PATTERN.matcher(clipKey).matches() || !isSafeRelativePath(filePath)) {
                continue;
            }
            String rawSlowPath = nullableText(node.get("slowFilePath"));
            String slowFilePath = (rawSlowPath != null && isSafeRelativePath(rawSlowPath)) ? rawSlowPath : null;
            Integer slowDurationMs = slowFilePath != null ? parsePositiveInt(node.get("slowDurationMs")) : null;
            String slowSha256 = slowFilePath != null ? nullableText(node.get("slowSha256")) : null;
            Integer clipSampleRate = parsePositiveInt(node.get("sampleRateHz"));
            if (clipSampleRate == null) {
                clipSampleRate = manifestSampleRate;
            }

            result.add(new AudioClipRecord(
                    clipKey,
                    node.path("targetType").asString("reading"),
                    node.path("chineseText").asString(""),
                    node.path("pinyinNumbered").asString(""),
                    filePath,
                    node.path("mimeType").asString("audio/mpeg"),
                    node.path("durationMs").asInt(0),
                    node.path("source").asString("tts"),
                    node.path("sha256").asString(""),
                    slowFilePath,
                    slowDurationMs,
                    slowSha256,
                    clipSampleRate));
        }
        return result;
    }

    /**
     * Extracts a positive integer from a JSON node, returning {@code null} when missing or non-positive.
     *
     * @param node JSON field node
     * @return positive integer or {@code null}
     */
    private Integer parsePositiveInt(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        int val = node.asInt(0);
        return val > 0 ? val : null;
    }

    /**
     * Extracts a non-blank text value from a JSON node, returning {@code null} when missing or blank.
     *
     * @param node JSON field node
     * @return trimmed non-empty string or {@code null}
     */
    private String nullableText(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        String text = node.asString("");
        return text.isBlank() ? null : text;
    }

    /**
     * Verifies a manifest relative path stays strictly inside the audio root directory.
     *
     * @param relativePath relative file path from the manifest
     * @return {@code true} if safe and normalized
     */
    private boolean isSafeRelativePath(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        Path p = Path.of(relativePath);
        if (p.isAbsolute()) {
            return false;
        }
        Path normalized = p.normalize();
        return !normalized.startsWith("..") && !normalized.toString().isEmpty();
    }
}
