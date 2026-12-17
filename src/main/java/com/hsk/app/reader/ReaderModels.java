package com.hsk.app.reader;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Immutable DTOs and validated request payloads for the offline Chinese "Paste &amp; Read"
 * text segmentation and readability analyzer.
 */
public final class ReaderModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private ReaderModels() {
        // Container class.
    }

    /**
     * Request payload submitting pasted Chinese text for offline lexical segmentation.
     *
     * @param text raw pasted text (1 to 5,000 characters)
     */
    public record AnalyzeTextRequest(
            @NotBlank @Size(max = 5000) String text) {
    }

    /**
     * Single segmented token returned by the offline reader analyzer.
     *
     * @param text surface text of the token (Chinese word, single character, punctuation, or newline)
     * @param cjk whether the token consists of CJK Han characters
     * @param hskLevel lowest HSK 3.0 level ({@code 1..7}, where {@code 7} represents HSK 7–9), or {@code null} if non-HSK
     * @param primaryPinyin primary tone-marked pinyin, or empty string if unavailable
     * @param primaryDefinition primary English definition, or empty string if unavailable
     * @param entryId matching {@code hsk_entries.id} primary key, or {@code null} if non-HSK
     * @param srsStatus learner SRS status ({@code "mastered"}, {@code "learning"}, or {@code "unseen"})
     */
    public record ReaderTokenDto(
            String text,
            boolean cjk,
            Integer hskLevel,
            String primaryPinyin,
            String primaryDefinition,
            Long entryId,
            String srsStatus) {
    }

    /**
     * Aggregate HSK level and SRS familiarity breakdown across all segmented CJK word tokens.
     *
     * @param hsk1To3Count count of tokens in HSK Levels 1–3
     * @param hsk4To6Count count of tokens in HSK Levels 4–6
     * @param hsk7To9Count count of tokens in HSK Levels 7–9
     * @param nonHskCount count of CJK tokens outside HSK 1–9
     * @param hsk1To3Pct integer percentage (0–100) for HSK Levels 1–3
     * @param hsk4To6Pct integer percentage (0–100) for HSK Levels 4–6
     * @param hsk7To9Pct integer percentage (0–100) for HSK Levels 7–9
     * @param nonHskPct integer percentage (0–100) for non-HSK tokens
     * @param countsByLevel per-level token counts keyed by HSK level {@code 1..7}
     * @param masteredCount count of CJK tokens mapped to mastered SRS cards
     * @param learningCount count of CJK tokens mapped to learning SRS cards
     * @param unseenCount count of CJK tokens not yet seen in SRS
     */
    public record ReadabilitySummary(
            int hsk1To3Count,
            int hsk4To6Count,
            int hsk7To9Count,
            int nonHskCount,
            int hsk1To3Pct,
            int hsk4To6Pct,
            int hsk7To9Pct,
            int nonHskPct,
            Map<Integer, Integer> countsByLevel,
            int masteredCount,
            int learningCount,
            int unseenCount) {
    }

    /**
     * Full segmentation and readability analysis response returned by {@code POST /api/reader/analyze}.
     *
     * @param characterCount total number of CJK Han code points in the input passage
     * @param totalWordTokens total number of segmented CJK word tokens
     * @param uniqueWords count of distinct CJK word tokens
     * @param tokens ordered list of segmented tokens preserving whitespace and newlines
     * @param readability level and SRS familiarity breakdown
     */
    public record AnalyzeTextResponse(
            int characterCount,
            int totalWordTokens,
            int uniqueWords,
            List<ReaderTokenDto> tokens,
            ReadabilitySummary readability) {
    }
}
