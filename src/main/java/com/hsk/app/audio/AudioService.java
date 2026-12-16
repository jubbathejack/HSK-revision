package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import com.hsk.app.audio.AudioModels.AudioStatusResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

/**
 * Service validating audio clip keys, enforcing path-containment inside the offline audio directory,
 * and resolving streamable {@link Resource} handles for normal and slow pronunciation variants.
 */
@Service
public class AudioService {

    /**
     * Strict regex whitelist for valid clip keys.
     */
    private static final Pattern VALID_CLIP_KEY = Pattern.compile("^[a-z0-9_-]{8,64}$");

    /**
     * Audio configuration properties.
     */
    private final AudioProperties properties;

    /**
     * Audio repository for clip metadata and status queries.
     */
    private final AudioRepository repository;

    /**
     * Constructs the audio service.
     *
     * @param properties audio configuration properties
     * @param repository audio repository
     */
    public AudioService(AudioProperties properties, AudioRepository repository) {
        this.properties = properties;
        this.repository = repository;
    }

    /**
     * Checks whether a candidate clip key conforms to the strict identifier whitelist.
     *
     * @param clipKey candidate clip key
     * @return {@code true} if syntactically valid
     */
    public boolean isValidClipKey(String clipKey) {
        return clipKey != null && VALID_CLIP_KEY.matcher(clipKey).matches();
    }

    /**
     * Parses an optional {@code speed} query parameter into an {@link AudioSpeed}.
     *
     * @param rawSpeed query parameter value ({@code null}, blank, {@code normal}, or {@code slow})
     * @return parsed {@link AudioSpeed}, or {@link Optional#empty()} if unrecognized
     */
    public Optional<AudioSpeed> parseSpeed(String rawSpeed) {
        if (rawSpeed == null || rawSpeed.isBlank()) {
            return Optional.of(AudioSpeed.NORMAL);
        }
        String normalized = rawSpeed.trim().toLowerCase(Locale.ROOT);
        if ("normal".equals(normalized)) {
            return Optional.of(AudioSpeed.NORMAL);
        }
        if ("slow".equals(normalized)) {
            return Optional.of(AudioSpeed.SLOW);
        }
        return Optional.empty();
    }

    /**
     * Resolves a normal-speed audio clip key to an existing regular file under the configured audio root.
     *
     * @param clipKey validated clip key
     * @return optional resolved clip resource and metadata
     */
    public Optional<ResolvedAudioClip> resolveClip(String clipKey) {
        return resolveClip(clipKey, AudioSpeed.NORMAL);
    }

    /**
     * Resolves an audio clip key and requested speed variant to an existing regular file under
     * the configured audio root.
     *
     * @param clipKey validated clip key
     * @param speed requested playback speed variant
     * @return optional resolved clip resource and metadata
     */
    public Optional<ResolvedAudioClip> resolveClip(String clipKey, AudioSpeed speed) {
        if (!properties.isEnabled() || !isValidClipKey(clipKey) || speed == null) {
            return Optional.empty();
        }
        Optional<AudioClipRecord> maybeRecord = repository.findByClipKey(clipKey);
        if (maybeRecord.isEmpty()) {
            return Optional.empty();
        }
        AudioClipRecord record = maybeRecord.get();

        String relativePath = speed == AudioSpeed.SLOW ? record.slowFilePath() : record.filePath();
        if (relativePath == null || relativePath.isBlank()) {
            return Optional.empty();
        }
        Path root = Path.of(properties.getDirectory()).toAbsolutePath().normalize();
        Path candidate = root.resolve(relativePath).normalize();
        if (!candidate.startsWith(root) || !Files.isRegularFile(candidate)) {
            return Optional.empty();
        }
        String sha256 = speed == AudioSpeed.SLOW ? record.slowSha256() : record.sha256();
        int durationMs = speed == AudioSpeed.SLOW && record.slowDurationMs() != null
                ? record.slowDurationMs()
                : record.durationMs();
        MediaType mediaType = parseMediaType(record.mimeType());
        return Optional.of(new ResolvedAudioClip(
                new FileSystemResource(candidate),
                mediaType,
                sha256,
                durationMs,
                speed));
    }

    /**
     * Returns aggregate audio pack status counts and per-level coverage.
     *
     * @return audio status response
     */
    public AudioStatusResponse getStatus() {
        return repository.loadStatus(properties.isEnabled());
    }

    /**
     * Parses a stored MIME type string safely with {@code audio/mpeg} fallback.
     *
     * @param rawMime raw MIME type string
     * @return parsed {@link MediaType}
     */
    private MediaType parseMediaType(String rawMime) {
        if (rawMime == null || rawMime.isBlank()) {
            return MediaType.valueOf("audio/mpeg");
        }
        try {
            return MediaType.parseMediaType(rawMime);
        } catch (IllegalArgumentException ex) {
            return MediaType.valueOf("audio/mpeg");
        }
    }

    /**
     * Supported playback speed variants for offline audio clips.
     */
    public enum AudioSpeed {

        /**
         * Standard {@code 1.0x} pronunciation clip.
         */
        NORMAL("normal"),

        /**
         * Dedicated native slow ({@code 0.75x}) pronunciation clip.
         */
        SLOW("slow");

        /**
         * Lowercase HTTP header value representing this speed variant.
         */
        private final String headerValue;

        /**
         * Constructs an {@link AudioSpeed} variant.
         *
         * @param headerValue lowercase header representation
         */
        AudioSpeed(String headerValue) {
            this.headerValue = headerValue;
        }

        /**
         * Returns the lowercase string value used in the {@code X-Audio-Speed} response header.
         *
         * @return {@code "normal"} or {@code "slow"}
         */
        public String headerValue() {
            return headerValue;
        }
    }

    /**
     * Streamable audio file resource paired with content metadata for HTTP caching.
     *
     * @param resource readable filesystem resource
     * @param mediaType audio media type
     * @param sha256 SHA-256 hex digest used as ETag
     * @param durationMs duration in milliseconds
     * @param speed resolved playback speed variant
     */
    public record ResolvedAudioClip(
            Resource resource,
            MediaType mediaType,
            String sha256,
            int durationMs,
            AudioSpeed speed) {
    }
}
