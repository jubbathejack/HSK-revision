package com.hsk.app.interop;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for Pleco ({@code .txt}/XML), Skritter CSV, and
 * Anki TSV vocabulary import and export interoperability.
 */
public final class InteropModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private InteropModels() {
        // Container class.
    }

    /**
     * Request payload importing external vocabulary text into custom word lists, SRS facets, or
     * known-word status.
     *
     * @param content raw text contents of the uploaded or pasted file
     * @param format explicit format key ({@code auto}, {@code pleco_txt}, {@code pleco_xml},
     *               {@code skritter_csv}, or {@code anki_tsv})
     * @param listName optional custom word list name to create or reuse for matched entries
     * @param enrollSrs whether to enroll matched entries into SRS flashcards when {@code dryRun} is false
     * @param markKnown whether to mark matched entries as already known when {@code dryRun} is false
     * @param facets optional list of SRS facets to enroll (defaults to profile {@code defaultFacets})
     * @param dryRun whether to preview matches without writing any database changes
     */
    public record InteropImportRequest(
            @NotBlank @Size(max = 500_000) String content,
            @Pattern(regexp = "auto|pleco_txt|pleco_xml|skritter_csv|anki_tsv") String format,
            @Size(max = 120) String listName,
            Boolean enrollSrs,
            Boolean markKnown,
            @Size(max = 8) List<String> facets,
            Boolean dryRun) {
    }

    /**
     * Summary row for a single external term matched to an HSK 3.0 dictionary entry.
     *
     * @param entryId matched {@code hsk_entries.id}
     * @param simplified simplified Chinese headword
     * @param hskLevel HSK 3.0 level ({@code 1..7})
     * @param pinyin primary tone-marked pinyin
     * @param definition primary English definition
     * @param sourceCategory optional category header from the imported file
     */
    public record InteropMatchedItemDto(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyin,
            String definition,
            String sourceCategory) {
    }

    /**
     * Summary response returned after previewing or applying an external vocabulary import.
     *
     * @param detectedFormat resolved import format key
     * @param dryRun {@code true} if no database changes were performed
     * @param totalParsed total non-empty term rows parsed
     * @param matchedCount distinct HSK 3.0 entries matched
     * @param unmatchedCount unique terms that did not match any HSK 3.0 entry
     * @param addedToListCount entries added to the target custom word list
     * @param enrolledCardsCount words enrolled into SRS facets
     * @param markedKnownCount words marked as already known
     * @param targetListId primary key of the created or reused word list, or {@code null}
     * @param targetListName name of the created or reused word list, or {@code null}
     * @param sampleMatched up to 25 matched preview items
     * @param sampleUnmatched up to 25 unmatched preview terms
     */
    public record InteropImportResponse(
            String detectedFormat,
            boolean dryRun,
            int totalParsed,
            int matchedCount,
            int unmatchedCount,
            int addedToListCount,
            int enrolledCardsCount,
            int markedKnownCount,
            Long targetListId,
            String targetListName,
            List<InteropMatchedItemDto> sampleMatched,
            List<String> sampleUnmatched) {
    }

    /**
     * Binary export response wrapper carrying download filename, MIME content type, and UTF-8 bytes.
     *
     * @param filename suggested attachment filename
     * @param contentType MIME content type header value
     * @param bytes UTF-8 encoded payload bytes
     */
    public record ExportPayload(String filename, String contentType, byte[] bytes) {
    }
}
