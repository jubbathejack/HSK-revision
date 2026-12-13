package com.hsk.app.audio;

/**
 * Immutable DTOs and records for offline pronunciation audio clip metadata and status.
 */
public final class AudioModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private AudioModels() {
        // Container class.
    }

    /**
     * Metadata describing one offline audio clip stored in {@code audio_clips}.
     *
     * @param clipKey deterministic clip identifier
     * @param targetType target category ({@code reading}, {@code phrase}, or {@code grammar_example})
     * @param chineseText Simplified Chinese word or sentence
     * @param pinyinNumbered tone-numbered pinyin
     * @param filePath relative path under the audio root directory
     * @param mimeType media MIME type (e.g. {@code audio/mpeg})
     * @param durationMs clip duration in milliseconds
     * @param source audio origin ({@code tts} or {@code human})
     * @param sha256 lowercase hexadecimal SHA-256 hash of the audio file
     */
    public record AudioClipRecord(
            String clipKey,
            String targetType,
            String chineseText,
            String pinyinNumbered,
            String filePath,
            String mimeType,
            int durationMs,
            String source,
            String sha256) {
    }

    /**
     * Summary status payload returned by {@code GET /api/audio/status}.
     *
     * @param enabled whether audio clip serving is enabled
     * @param totalClips total indexed audio clips
     * @param readingClips vocabulary reading clip count
     * @param phraseClips example phrase clip count
     * @param grammarClips lesson grammar example clip count
     */
    public record AudioStatusResponse(
            boolean enabled,
            long totalClips,
            long readingClips,
            long phraseClips,
            long grammarClips) {
    }
}
