package com.hsk.app.dictionary;

import java.util.List;

/**
 * Immutable DTOs for dictionary entries, readings, character breakdowns, and example phrases.
 */
public final class DictionaryModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private DictionaryModels() {
        // Container class.
    }

    /**
     * Single reading/definition belonging to an HSK 3.0 vocabulary entry.
     *
     * @param id reading row ID
     * @param primary whether this is the main reading rather than an {@code also:} variant
     * @param pinyinTone tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param posTags part-of-speech tags
     * @param definition clean English gloss
     * @param fullDefinition full definition string including POS
     * @param audioClipKey deterministic offline audio clip key, or {@code null} if unavailable
     */
    public record ReadingDto(
            long id,
            boolean primary,
            String pinyinTone,
            String pinyinNumbered,
            String posTags,
            String definition,
            String fullDefinition,
            String audioClipKey) {
    }

    /**
     * Summary HSK 3.0 entry returned in dictionary search and list endpoints.
     *
     * @param id HSK entry ID
     * @param simplified simplified Chinese word or character
     * @param hskLevel HSK 3.0 level (1–9)
     * @param entryType {@code "character"} or {@code "word"}
     * @param readings primary and alternate readings
     * @param enrolledInSrs whether this entry already has at least one SRS flashcard
     * @param examplePhrase optional top example phrase for inline display, or {@code null}
     */
    public record HskEntrySummary(
            long id,
            String simplified,
            int hskLevel,
            String entryType,
            List<ReadingDto> readings,
            boolean enrolledInSrs,
            PhraseDto examplePhrase) {

        /**
         * Backward-compatible constructor omitting {@code examplePhrase}.
         *
         * @param id HSK entry ID
         * @param simplified simplified Chinese word or character
         * @param hskLevel HSK 3.0 level (1–9)
         * @param entryType {@code "character"} or {@code "word"}
         * @param readings primary and alternate readings
         * @param enrolledInSrs whether this entry already has at least one SRS flashcard
         */
        public HskEntrySummary(
                long id,
                String simplified,
                int hskLevel,
                String entryType,
                List<ReadingDto> readings,
                boolean enrolledInSrs) {
            this(id, simplified, hskLevel, entryType, readings, enrolledInSrs, null);
        }
    }

    /**
     * Character-level metadata linked from a vocabulary entry or phrase lookup.
     *
     * @param character single UTF-8 CJK character
     * @param firstHskLevel lowest HSK level containing this character, or {@code null}
     * @param strokeCount total strokes, or {@code 0} if stroke data is absent
     * @param radical Kangxi radical
     * @param decomposition IDS structural decomposition
     * @param hasStrokeData whether stroke vectors exist for handwriting practice
     */
    public record CharacterSummary(
            String character,
            Integer firstHskLevel,
            int strokeCount,
            String radical,
            String decomposition,
            boolean hasStrokeData) {
    }

    /**
     * Example phrase or sentence linked to HSK vocabulary.
     *
     * @param id phrase ID
     * @param hskLevel estimated HSK level (1–9)
     * @param chineseText Simplified Chinese sentence
     * @param pinyinTone tone-marked pinyin
     * @param englishTranslation English translation
     * @param tokens segmented tokens for tap-to-define UI
     * @param audioClipKey deterministic offline audio clip key, or {@code null} if unavailable
     */
    public record PhraseDto(
            long id,
            int hskLevel,
            String chineseText,
            String pinyinTone,
            String englishTranslation,
            List<String> tokens,
            String audioClipKey) {
    }

    /**
     * Detailed HSK 3.0 dictionary entry view including character breakdowns and example phrases.
     *
     * @param id HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level
     * @param entryType {@code "character"} or {@code "word"}
     * @param readings all readings and definitions
     * @param characters individual character breakdowns
     * @param phrases example phrases containing this word
     * @param enrolledInSrs whether the word is enrolled in SRS flashcards
     * @param audioUrl optional audio playback URL, or {@code null} if unavailable
     */
    public record HskEntryDetail(
            long id,
            String simplified,
            int hskLevel,
            String entryType,
            List<ReadingDto> readings,
            List<CharacterSummary> characters,
            List<PhraseDto> phrases,
            boolean enrolledInSrs,
            String audioUrl) {
    }

    /**
     * Secondary CC-CEDICT dictionary entry returned for non-HSK words and broader lookups.
     *
     * @param id CC-CEDICT row ID
     * @param simplified simplified Chinese
     * @param traditional traditional Chinese
     * @param pinyinTone tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param definitions semicolon-separated English definitions
     */
    public record CedictEntryDto(
            long id,
            String simplified,
            String traditional,
            String pinyinTone,
            String pinyinNumbered,
            String definitions) {
    }

    /**
     * Combined dictionary search response containing core HSK 1–9 matches and optional CC-CEDICT matches.
     *
     * @param query normalized search string
     * @param totalHsk total matching HSK entries
     * @param hskResults paginated HSK entry summaries
     * @param cedictResults matching secondary CC-CEDICT entries
     */
    public record DictionarySearchResponse(
            String query,
            long totalHsk,
            List<HskEntrySummary> hskResults,
            List<CedictEntryDto> cedictResults) {
    }

    /**
     * Tap-to-define word lookup response combining HSK, CC-CEDICT, and character stroke info.
     *
     * @param word queried Chinese word
     * @param hskMatches matching HSK 1–9 entries
     * @param cedictMatches matching CC-CEDICT entries
     * @param characters character stroke summaries
     */
    public record WordLookupResponse(
            String word,
            List<HskEntrySummary> hskMatches,
            List<CedictEntryDto> cedictMatches,
            List<CharacterSummary> characters) {
    }

    /**
     * Paginated phrase search/browse response.
     *
     * @param total total matching phrases
     * @param phrases paginated phrase items
     */
    public record PhraseSearchResponse(
            long total,
            List<PhraseDto> phrases) {
    }

    /**
     * Grouped compound HSK words containing a target character at the start, middle, or end.
     *
     * @param character searched Chinese character
     * @param startsWith multi-character HSK words starting with {@code character}
     * @param contains multi-character HSK words containing {@code character} in an interior position
     * @param endsWith multi-character HSK words ending with {@code character}
     */
    public record CompoundWordsResponse(
            String character,
            List<HskEntrySummary> startsWith,
            List<HskEntrySummary> contains,
            List<HskEntrySummary> endsWith) {
    }
}
