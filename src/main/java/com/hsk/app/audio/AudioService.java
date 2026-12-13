package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import com.hsk.app.audio.AudioModels.AudioStatusResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

/**
 * Service validating audio clip keys, enforcing path-containment inside the offline audio directory,
 * and resolving streamable {@link Resource} handles.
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
     * Resolves an audio clip key to an existing regular file under the configured audio root.
     *
     * @param clipKey validated clip key
     * @return optional resolved clip resource and metadata
     */
    public Optional<ResolvedAudioClip> resolveClip(String clipKey) {
        if (!properties.isEnabled() || !isValidClipKey(clipKey)) {
            return Optional.empty();
        }
        Optional<AudioClipRecord> maybeRecord = repository.findByClipKey(clipKey);
        if (maybeRecord.isEmpty()) {
            return Optional.empty();
        }
        AudioClipRecord record = maybeRecord.get();
        Path root = Path.of(properties.getDirectory()).toAbsolutePath().normalize();
        Path candidate = root.resolve(record.filePath()).normalize();
        if (!candidate.startsWith(root) || !Files.isRegularFile(candidate)) {
            return Optional.empty();
        }
        MediaType mediaType = parseMediaType(record.mimeType());
        return Optional.of(new ResolvedAudioClip(
                new FileSystemResource(candidate),
                mediaType,
                record.sha256(),
                record.durationMs()));
    }

    /**
     * Returns aggregate audio pack status counts.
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
     * Streamable audio file resource paired with content metadata for HTTP caching.
     *
     * @param resource readable filesystem resource
     * @param mediaType audio media type
     * @param sha256 SHA-256 hex digest used as ETag
     * @param durationMs duration in milliseconds
     */
    public record ResolvedAudioClip(
            Resource resource,
            MediaType mediaType,
            String sha256,
            int durationMs) {
    }
}
