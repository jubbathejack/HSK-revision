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
     * @param knownCount count of known CJK tokens ({@code mastered + learning})
     * @param knownPercent rounded percentage of known CJK tokens ({@code 0..100})
     * @param difficultyLabel human-readable difficulty verdict ({@code Comfortable}, {@code i+1 Sweet Spot}, or {@code Challenging})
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
            int unseenCount,
            int knownCount,
            int knownPercent,
            String difficultyLabel) {

        /**
         * Backward-compatible constructor computing known counts and difficulty label from SRS totals.
         *
         * @param hsk1To3Count count of tokens in HSK Levels 1–3
         * @param hsk4To6Count count of tokens in HSK Levels 4–6
         * @param hsk7To9Count count of tokens in HSK Levels 7–9
         * @param nonHskCount count of CJK tokens outside HSK 1–9
         * @param hsk1To3Pct percentage for HSK Levels 1–3
         * @param hsk4To6Pct percentage for HSK Levels 4–6
         * @param hsk7To9Pct percentage for HSK Levels 7–9
         * @param nonHskPct percentage for non-HSK tokens
         * @param countsByLevel per-level token counts
         * @param masteredCount count of mastered tokens
         * @param learningCount count of learning tokens
         * @param unseenCount count of unseen tokens
         */
        public ReadabilitySummary(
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
            this(
                    hsk1To3Count,
                    hsk4To6Count,
                    hsk7To9Count,
                    nonHskCount,
                    hsk1To3Pct,
                    hsk4To6Pct,
                    hsk7To9Pct,
                    nonHskPct,
                    countsByLevel,
                    masteredCount,
                    learningCount,
                    unseenCount,
                    masteredCount + learningCount,
                    (masteredCount + learningCount + unseenCount) <= 0
                            ? 0
                            : (int) Math.round(((masteredCount + learningCount) * 100.0)
                                    / (masteredCount + learningCount + unseenCount)),
                    (masteredCount + learningCount + unseenCount) <= 0
                            ? "Empty"
                            : ((masteredCount + learningCount) * 100.0
                                    / (masteredCount + learningCount + unseenCount)) >= 95.0
                                    ? "Comfortable"
                                    : ((masteredCount + learningCount) * 100.0
                                            / (masteredCount + learningCount + unseenCount)) >= 85.0
                                            ? "i+1 Sweet Spot"
                                            : "Challenging");
        }
    }

    /**
     * Ranked unseen HSK vocabulary candidate suitable for flashcard mining or word-list curation.
     *
     * @param entryId {@code hsk_entries.id} primary key
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level ({@code 1..7})
     * @param pinyin tone-marked pinyin
     * @param definition concise English definition
     * @param frequency occurrence count in the analyzed passage
     * @param inIPlusOne whether this word appears as the sole unknown word in an {@code i+1} sentence
     */
    public record MiningCandidateDto(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyin,
            String definition,
            int frequency,
            boolean inIPlusOne) {
    }

    /**
     * Sentence containing exactly one unseen HSK vocabulary word (or {@code i+2} in fallback feed items).
     *
     * @param sentenceText full Chinese sentence text
     * @param englishTranslation optional English translation (populated for corpus feed items)
     * @param targetWord surface form of the unknown target word
     * @param targetEntryId {@code hsk_entries.id} of the target word
     * @param targetHskLevel HSK 3.0 level of the target word ({@code 1..7})
     * @param targetPinyin primary tone-marked pinyin of the target word
     * @param targetDefinition primary English definition of the target word
     * @param audioClipKey optional offline phrase audio clip key
     * @param unknownCount number of unseen HSK words in this sentence (typically {@code 1})
     */
    public record IPlusOneSentenceDto(
            String sentenceText,
            String englishTranslation,
            String targetWord,
            long targetEntryId,
            int targetHskLevel,
            String targetPinyin,
            String targetDefinition,
            String audioClipKey,
            int unknownCount) {
    }

    /**
     * Response payload returned by {@code GET /api/reader/i-plus-one}.
     *
     * @param level HSK level filter ({@code 0} for all levels)
     * @param totalReturned number of feed sentences returned
     * @param sentences ordered {@code i+1} (and optional {@code i+2} fallback) reading sentences
     */
    public record IPlusOneFeedResponse(
            int level,
            int totalReturned,
            List<IPlusOneSentenceDto> sentences) {
    }

    /**
     * Grammar note spotted offline inside an analyzed reading passage by matching bundled HSK 1–9
     * lesson grammar patterns without requiring an LLM.
     *
     * @param lessonId owning lesson primary key
     * @param hskLevel HSK level ({@code 1..7})
     * @param lessonTitle owning lesson title
     * @param title grammar topic title
     * @param pattern structural formula
     * @param explanation learner-facing explanation
     * @param matchedCue exact cue text matched inside the passage
     */
    public record SpottedGrammarDto(
            long lessonId,
            int hskLevel,
            String lessonTitle,
            String title,
            String pattern,
            String explanation,
            String matchedCue) {
    }

    /**
     * Full segmentation and readability analysis response returned by {@code POST /api/reader/analyze}.
     *
     * @param characterCount total number of CJK Han code points in the input passage
     * @param totalWordTokens total number of segmented CJK word tokens
     * @param uniqueWords count of distinct CJK word tokens
     * @param tokens ordered list of segmented tokens preserving whitespace and newlines
     * @param readability level and SRS familiarity breakdown
     * @param iPlusOneSentences sentences containing exactly one unseen HSK word
     * @param miningCandidates ranked unseen HSK vocabulary candidates for flashcard mining
     * @param spottedGrammar bundled HSK 1–9 grammar notes matched inside the passage
     */
    public record AnalyzeTextResponse(
            int characterCount,
            int totalWordTokens,
            int uniqueWords,
            List<ReaderTokenDto> tokens,
            ReadabilitySummary readability,
            List<IPlusOneSentenceDto> iPlusOneSentences,
            List<MiningCandidateDto> miningCandidates,
            List<SpottedGrammarDto> spottedGrammar) {

        /**
         * Compact constructor normalizing optional grammar hits list.
         *
         * @param characterCount total CJK Han code points
         * @param totalWordTokens total segmented CJK word tokens
         * @param uniqueWords count of distinct CJK word tokens
         * @param tokens ordered segmented tokens
         * @param readability readability breakdown
         * @param iPlusOneSentences {@code i+1} sentences
         * @param miningCandidates mining candidates
         * @param spottedGrammar spotted grammar hits
         */
        public AnalyzeTextResponse {
            spottedGrammar = spottedGrammar == null ? List.of() : List.copyOf(spottedGrammar);
        }

        /**
         * Backward-compatible constructor omitting {@code i+1} mining collections and grammar hits.
         *
         * @param characterCount total CJK Han code points
         * @param totalWordTokens total segmented CJK word tokens
         * @param uniqueWords count of distinct CJK word tokens
         * @param tokens ordered segmented tokens
         * @param readability readability breakdown
         */
        public AnalyzeTextResponse(
                int characterCount,
                int totalWordTokens,
                int uniqueWords,
                List<ReaderTokenDto> tokens,
                ReadabilitySummary readability) {
            this(characterCount, totalWordTokens, uniqueWords, tokens, readability,
                    List.of(), List.of(), List.of());
        }

        /**
         * Backward-compatible constructor omitting grammar spotter hits.
         *
         * @param characterCount total CJK Han code points
         * @param totalWordTokens total segmented CJK word tokens
         * @param uniqueWords count of distinct CJK word tokens
         * @param tokens ordered segmented tokens
         * @param readability readability breakdown
         * @param iPlusOneSentences {@code i+1} sentences
         * @param miningCandidates mining candidates
         */
        public AnalyzeTextResponse(
                int characterCount,
                int totalWordTokens,
                int uniqueWords,
                List<ReaderTokenDto> tokens,
                ReadabilitySummary readability,
                List<IPlusOneSentenceDto> iPlusOneSentences,
                List<MiningCandidateDto> miningCandidates) {
            this(characterCount, totalWordTokens, uniqueWords, tokens, readability,
                    iPlusOneSentences, miningCandidates, List.of());
        }
    }
}
