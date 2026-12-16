package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioStatusResponse;
import com.hsk.app.audio.AudioService.AudioSpeed;
import com.hsk.app.audio.AudioService.ResolvedAudioClip;
import java.time.Duration;
import java.util.Optional;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints serving offline pronunciation MP3 clips (with HTTP Range support via Spring's
 * {@link Resource} handling) and audio pack status.
 */
@RestController
@RequestMapping("/api/audio")
public class AudioController {

    /**
     * Immutable cache duration applied to content-addressed audio clips.
     */
    private static final Duration CLIP_CACHE_DURATION = Duration.ofDays(365);

    /**
     * Service resolving audio clips and aggregate status.
     */
    private final AudioService audioService;

    /**
     * Constructs the audio REST controller.
     *
     * @param audioService audio service bean
     */
    public AudioController(AudioService audioService) {
        this.audioService = audioService;
    }

    /**
     * Returns whether offline audio playback is enabled, counts of indexed clips, and per-level coverage.
     *
     * @return audio status summary
     */
    @GetMapping("/status")
    public AudioStatusResponse getStatus() {
        return audioService.getStatus();
    }

    /**
     * Streams a pre-generated pronunciation clip by its deterministic clip key and optional speed variant.
     * Returning {@link Resource} allows Spring MVC to automatically honor HTTP {@code Range} headers
     * ({@code 206 Partial Content}), required for reliable audio playback on iOS/iPadOS Safari.
     *
     * @param clipKey deterministic clip identifier
     * @param speed optional speed parameter ({@code normal} or {@code slow}; defaults to {@code normal})
     * @return audio stream response, HTTP 400 if key or speed is invalid, or HTTP 404 if not found
     */
    @GetMapping("/{clipKey}")
    public ResponseEntity<Resource> getClip(
            @PathVariable String clipKey,
            @RequestParam(name = "speed", required = false) String speed) {
        Optional<AudioSpeed> parsedSpeed = audioService.parseSpeed(speed);
        if (!audioService.isValidClipKey(clipKey) || parsedSpeed.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        return audioService.resolveClip(clipKey, parsedSpeed.get())
                .map(this::buildClipResponse)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Builds the cacheable HTTP response for a resolved audio clip.
     *
     * @param clip resolved audio clip resource and metadata
     * @return configured {@link ResponseEntity}
     */
    private ResponseEntity<Resource> buildClipResponse(ResolvedAudioClip clip) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(clip.mediaType())
                .cacheControl(CacheControl.maxAge(CLIP_CACHE_DURATION).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Audio-Speed", clip.speed().headerValue());
        if (clip.sha256() != null && !clip.sha256().isBlank()) {
            builder.eTag("\"" + clip.sha256() + "\"");
        }
        return builder.body(clip.resource());
    }
}
