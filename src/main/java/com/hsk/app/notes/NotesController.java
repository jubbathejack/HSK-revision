package com.hsk.app.notes;

import com.hsk.app.notes.NotesModels.NoteDto;
import com.hsk.app.notes.NotesModels.NoteListResponse;
import com.hsk.app.notes.NotesModels.SaveNoteRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing profile-scoped personal study notes, mnemonics,
 * and synonym comparisons attached to HSK vocabulary entries.
 */
@RestController
@RequestMapping("/api/notes")
@Validated
public class NotesController {

    /**
     * Business service managing personal study notes.
     */
    private final NotesService notesService;

    /**
     * Constructs the study notes controller.
     *
     * @param notesService study notes service
     */
    public NotesController(NotesService notesService) {
        this.notesService = notesService;
    }

    /**
     * Retrieves the personal study note for a single HSK entry in the active profile.
     *
     * @param entryId HSK entry primary key
     * @return HTTP 200 OK with {@link NoteDto} ({@code exists=false} when absent)
     */
    @GetMapping("/entry/{entryId}")
    public NoteDto getNote(@PathVariable @Min(1) long entryId) {
        return notesService.getNote(entryId);
    }

    /**
     * Creates, updates, or clears (when blank) the personal study note for an HSK entry.
     *
     * @param entryId HSK entry primary key
     * @param request validated note text payload
     * @return HTTP 200 OK with the resulting {@link NoteDto}, or HTTP 404 if the entry does not exist
     */
    @PutMapping("/entry/{entryId}")
    public NoteDto saveNote(
            @PathVariable @Min(1) long entryId,
            @Valid @RequestBody SaveNoteRequest request) {
        return notesService.saveNote(entryId, request.noteText());
    }

    /**
     * Deletes the personal study note for an HSK entry in the active profile.
     *
     * @param entryId HSK entry primary key
     * @return HTTP 204 No Content
     */
    @DeleteMapping("/entry/{entryId}")
    public ResponseEntity<Void> deleteNote(@PathVariable @Min(1) long entryId) {
        notesService.deleteNote(entryId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Searches and lists personal study notes for the active learner profile with pagination.
     *
     * @param q optional search query matching note text, simplified Hanzi, pinyin, or English definition
     * @param limit maximum number of notes to return (default {@code 50}, range {@code 1..200})
     * @param offset zero-based pagination offset (default {@code 0})
     * @return paginated {@link NoteListResponse}
     */
    @GetMapping
    public NoteListResponse listNotes(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit,
            @RequestParam(defaultValue = "0") @Min(0) int offset) {
        return notesService.listNotes(q, limit, offset);
    }
}
