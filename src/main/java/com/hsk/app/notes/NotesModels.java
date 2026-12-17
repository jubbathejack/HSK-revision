package com.hsk.app.notes;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable request and response DTO records for personal vocabulary study notes,
 * mnemonics, and synonym comparisons.
 */
public final class NotesModels {

    /**
     * Prevents instantiation of this DTO container class.
     */
    private NotesModels() {
        // DTO container.
    }

    /**
     * Personal study note attached to a single HSK vocabulary entry for the active profile.
     *
     * @param entryId HSK entry primary key
     * @param noteText saved personal note text, or an empty string when no note exists
     * @param updatedAt UTC ISO-8601 timestamp of the last save, or {@code null} when no note exists
     * @param exists {@code true} if a saved note exists for this entry in the active profile
     */
    public record NoteDto(
            long entryId,
            String noteText,
            String updatedAt,
            boolean exists) {
    }

    /**
     * Request payload for creating, updating, or clearing a personal study note.
     *
     * @param noteText note content up to 2,000 characters; blank text deletes any existing note
     */
    public record SaveNoteRequest(
            @NotNull @Size(max = 2000) String noteText) {
    }

    /**
     * Personal study note enriched with its associated HSK entry summary fields for search and browsing.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese word or character
     * @param hskLevel HSK 3.0 level ({@code 1..6}, or {@code 7} representing HSK 7–9)
     * @param primaryPinyin primary tone-marked pinyin reading
     * @param primaryDefinition primary English definition
     * @param noteText saved personal note text
     * @param updatedAt UTC ISO-8601 timestamp of the last save
     */
    public record NoteWithEntryDto(
            long entryId,
            String simplified,
            int hskLevel,
            String primaryPinyin,
            String primaryDefinition,
            String noteText,
            String updatedAt) {
    }

    /**
     * Paginated list response containing matching personal study notes for the active profile.
     *
     * @param total total number of notes matching the active search filter
     * @param notes current page of personal notes ordered by most recently updated first
     */
    public record NoteListResponse(
            long total,
            List<NoteWithEntryDto> notes) {
    }
}
