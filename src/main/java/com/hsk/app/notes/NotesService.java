package com.hsk.app.notes;

import com.hsk.app.notes.NotesModels.NoteDto;
import com.hsk.app.notes.NotesModels.NoteListResponse;
import com.hsk.app.notes.NotesModels.NoteWithEntryDto;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Business service for retrieving, saving, deleting, and searching profile-scoped
 * personal study notes attached to HSK vocabulary entries.
 */
@Service
public class NotesService {

    /**
     * Maximum page size permitted when listing personal notes.
     */
    private static final int MAX_LIST_LIMIT = 200;

    /**
     * Repository backing {@code entry_notes} persistence.
     */
    private final NotesRepository notesRepository;

    /**
     * Constructs the study notes service.
     *
     * @param notesRepository study notes repository
     */
    public NotesService(NotesRepository notesRepository) {
        this.notesRepository = notesRepository;
    }

    /**
     * Retrieves the personal study note for an HSK entry in the active learner profile,
     * returning an empty non-existent {@link NoteDto} when no note has been saved.
     *
     * @param entryId HSK entry primary key
     * @return {@link NoteDto} representing either the saved note or an absent note placeholder
     */
    public NoteDto getNote(long entryId) {
        return notesRepository.findNote(entryId)
                .orElseGet(() -> new NoteDto(entryId, "", null, false));
    }

    /**
     * Saves or deletes a personal study note for an HSK entry in the active learner profile.
     * Trims the supplied text; blank input deletes any existing note and returns {@code exists=false}.
     * Throws HTTP 404 when {@code entryId} does not correspond to a known HSK entry.
     *
     * @param entryId HSK entry primary key
     * @param noteText raw note text to trim and persist
     * @return updated {@link NoteDto} reflecting the persisted or cleared state
     */
    @Transactional
    public NoteDto saveNote(long entryId, String noteText) {
        if (!notesRepository.entryExists(entryId)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "HSK entry not found: " + entryId);
        }
        String trimmed = noteText == null ? "" : noteText.trim();
        if (trimmed.isEmpty()) {
            notesRepository.deleteNote(entryId);
            return new NoteDto(entryId, "", null, false);
        }
        String now = Instant.now().toString();
        notesRepository.upsertNote(entryId, trimmed, now);
        return new NoteDto(entryId, trimmed, now, true);
    }

    /**
     * Deletes the personal study note for an HSK entry in the active learner profile, if present.
     *
     * @param entryId HSK entry primary key
     */
    @Transactional
    public void deleteNote(long entryId) {
        notesRepository.deleteNote(entryId);
    }

    /**
     * Lists and searches personal study notes for the active learner profile with pagination.
     *
     * @param query optional search query matching note text, Hanzi, pinyin, or definition
     * @param limit requested page size (clamped to {@code 1..200})
     * @param offset requested pagination offset (clamped to {@code >= 0})
     * @return paginated {@link NoteListResponse}
     */
    public NoteListResponse listNotes(String query, int limit, int offset) {
        String cleanQuery = query == null ? "" : query.trim();
        int safeLimit = Math.clamp(limit, 1, MAX_LIST_LIMIT);
        int safeOffset = Math.max(0, offset);

        long total = notesRepository.countNotes(cleanQuery);
        List<NoteWithEntryDto> notes = notesRepository.listNotes(cleanQuery, safeLimit, safeOffset);
        return new NoteListResponse(total, notes);
    }
}
