package com.hsk.app.audio;

import java.util.List;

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
     * @param filePath relative path under the audio root directory for normal-speed audio
     * @param mimeType media MIME type (e.g. {@code audio/mpeg})
     * @param durationMs normal-speed clip duration in milliseconds
     * @param source audio origin ({@code tts} or {@code human})
     * @param sha256 lowercase hexadecimal SHA-256 hash of the normal-speed audio file
     * @param slowFilePath optional relative path under the audio root directory for native slow audio
     * @param slowDurationMs optional native slow clip duration in milliseconds
     * @param slowSha256 optional lowercase hexadecimal SHA-256 hash of the native slow audio file
     * @param sampleRateHz optional audio sample rate in Hz (e.g. {@code 48000})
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
            String sha256,
            String slowFilePath,
            Integer slowDurationMs,
            String slowSha256,
            Integer sampleRateHz) {
    }

    /**
     * Per-HSK-level offline audio coverage counts across vocabulary readings and example phrases.
     *
     * @param hskLevel HSK level ({@code 1..7}, where {@code 7} represents HSK 7–9)
     * @param totalReadings total vocabulary reading rows in the level
     * @param coveredReadings vocabulary reading rows linked to an indexed audio clip
     * @param slowReadings vocabulary reading rows whose linked clip includes native slow audio
     * @param totalPhrases total example phrases in the level
     * @param coveredPhrases example phrases linked to an indexed audio clip
     * @param slowPhrases example phrases whose linked clip includes native slow audio
     */
    public record AudioLevelCoverage(
            int hskLevel,
            long totalReadings,
            long coveredReadings,
            long slowReadings,
            long totalPhrases,
            long coveredPhrases,
            long slowPhrases) {
    }

    /**
     * Summary status payload returned by {@code GET /api/audio/status}.
     *
     * @param enabled whether audio clip serving is enabled
     * @param totalClips total indexed audio clips
     * @param readingClips vocabulary reading clip count
     * @param phraseClips example phrase clip count
     * @param grammarClips lesson grammar example clip count
     * @param slowClips number of indexed clips with a dedicated native slow audio file
     * @param sampleRateHz configured/detected audio sample rate in Hz, or {@code null} if unknown
     * @param coverageByLevel per-HSK-level reading and phrase audio coverage breakdown
     */
    public record AudioStatusResponse(
            boolean enabled,
            long totalClips,
            long readingClips,
            long phraseClips,
            long grammarClips,
            long slowClips,
            Integer sampleRateHz,
            List<AudioLevelCoverage> coverageByLevel) {
    }
}
