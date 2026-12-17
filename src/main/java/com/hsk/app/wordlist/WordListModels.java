package com.hsk.app.wordlist;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and request payloads for per-profile custom vocabulary word lists.
 */
public final class WordListModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private WordListModels() {
        // Container class.
    }

    /**
     * Summary metadata for a learner-defined custom word list.
     *
     * @param id word list primary key
     * @param name list display name (unique per profile)
     * @param description optional short description
     * @param itemCount total number of HSK entries tagged in the list
     * @param createdAt ISO-8601 UTC creation timestamp
     * @param updatedAt ISO-8601 UTC last-modified timestamp
     */
    public record WordListSummaryDto(
            long id,
            String name,
            String description,
            long itemCount,
            String createdAt,
            String updatedAt) {
    }

    /**
     * Hydrated HSK vocabulary entry belonging to a custom word list.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese word
     * @param hskLevel HSK 3.0 level ({@code 1..7})
     * @param primaryPinyin primary tone-marked pinyin
     * @param primaryDefinition primary concise English definition
     * @param audioClipKey optional offline audio clip key for primary reading
     * @param addedAt ISO-8601 UTC timestamp when the entry was added to the list
     */
    public record WordListEntryDto(
            long entryId,
            String simplified,
            int hskLevel,
            String primaryPinyin,
            String primaryDefinition,
            String audioClipKey,
            String addedAt) {
    }

    /**
     * Full custom word list payload including all tagged vocabulary entries.
     *
     * @param id word list primary key
     * @param name list display name
     * @param description list description
     * @param itemCount total item count
     * @param createdAt ISO-8601 UTC creation timestamp
     * @param updatedAt ISO-8601 UTC last-modified timestamp
     * @param items ordered list of entries in this word list
     */
    public record WordListDetailDto(
            long id,
            String name,
            String description,
            long itemCount,
            String createdAt,
            String updatedAt,
            List<WordListEntryDto> items) {
    }

    /**
     * Request creating a new custom word list for the active profile.
     *
     * @param name list display name (1–60 characters)
     * @param description optional list description (up to 300 characters)
     */
    public record CreateWordListRequest(
            @NotBlank @Size(max = 60) String name,
            @Size(max = 300) String description) {
    }

    /**
     * Request renaming or updating the description of an existing custom word list.
     *
     * @param name updated list display name (1–60 characters)
     * @param description updated list description (up to 300 characters)
     */
    public record UpdateWordListRequest(
            @NotBlank @Size(max = 60) String name,
            @Size(max = 300) String description) {
    }

    /**
     * Request adding a single HSK vocabulary entry to a custom word list.
     *
     * @param entryId HSK entry primary key
     */
    public record AddWordListItemRequest(@Min(1) long entryId) {
    }

    /**
     * Request enrolling all entries in a custom word list into one or more SRS flashcard modes.
     *
     * @param cardTypes optional list of card modes (defaults to {@code ["recognition"]} when null or empty)
     */
    public record EnrollListRequest(
            @Size(max = 6) List<@Pattern(
                    regexp = "recognition|recall|handwriting|dictation|listening|speaking") String> cardTypes) {
    }
}
