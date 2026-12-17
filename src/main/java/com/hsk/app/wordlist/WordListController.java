package com.hsk.app.wordlist;

import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.wordlist.WordListModels.AddWordListItemRequest;
import com.hsk.app.wordlist.WordListModels.CreateWordListRequest;
import com.hsk.app.wordlist.WordListModels.EnrollListRequest;
import com.hsk.app.wordlist.WordListModels.UpdateWordListRequest;
import com.hsk.app.wordlist.WordListModels.WordListDetailDto;
import com.hsk.app.wordlist.WordListModels.WordListSummaryDto;
import com.hsk.app.wordlist.WordListService.WordListConflictException;
import com.hsk.app.wordlist.WordListService.WordListNotFoundException;
import com.hsk.app.wordlist.WordListService.WordListValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing per-profile custom vocabulary word lists, tagging entries,
 * and enrolling saved lists into spaced-repetition flashcards.
 */
@RestController
@RequestMapping("/api/wordlists")
@Validated
public class WordListController {

    /**
     * Business service handling custom word list operations.
     */
    private final WordListService wordListService;

    /**
     * Constructs the custom word list controller.
     *
     * @param wordListService word list service bean
     */
    public WordListController(WordListService wordListService) {
        this.wordListService = wordListService;
    }

    /**
     * Lists all custom word lists owned by the active learner profile.
     *
     * @return list of word list summaries
     */
    @GetMapping
    public List<WordListSummaryDto> listWordLists() {
        return wordListService.listWordLists();
    }

    /**
     * Creates a new custom word list for the active learner profile.
     *
     * @param request creation payload
     * @return HTTP 201 Created with the created {@link WordListSummaryDto}
     */
    @PostMapping
    public ResponseEntity<WordListSummaryDto> createWordList(@Valid @RequestBody CreateWordListRequest request) {
        WordListSummaryDto created = wordListService.createWordList(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Updates the name and description of an existing custom word list owned by the active profile.
     *
     * @param id word list primary key
     * @param request update payload
     * @return HTTP 200 OK with updated {@link WordListSummaryDto}, or HTTP 404 if not found
     */
    @PutMapping("/{id}")
    public ResponseEntity<WordListSummaryDto> updateWordList(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody UpdateWordListRequest request) {
        return wordListService.updateWordList(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Deletes a custom word list owned by the active profile.
     *
     * @param id word list primary key
     * @return HTTP 204 No Content if deleted, or HTTP 404 if not found
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteWordList(@PathVariable @Min(1) long id) {
        if (!wordListService.deleteWordList(id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Retrieves a custom word list and all of its tagged HSK vocabulary entries.
     *
     * @param id word list primary key
     * @return HTTP 200 OK with {@link WordListDetailDto}, or HTTP 404 if not found
     */
    @GetMapping("/{id}")
    public ResponseEntity<WordListDetailDto> getWordList(@PathVariable @Min(1) long id) {
        return wordListService.getWordListDetail(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Adds an HSK vocabulary entry to a custom word list owned by the active profile.
     *
     * @param id word list primary key
     * @param request entry payload
     * @return updated {@link WordListSummaryDto}
     */
    @PostMapping("/{id}/items")
    public WordListSummaryDto addItem(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody AddWordListItemRequest request) {
        return wordListService.addItem(id, request.entryId());
    }

    /**
     * Removes an HSK vocabulary entry from a custom word list owned by the active profile.
     *
     * @param id word list primary key
     * @param entryId HSK entry primary key
     * @return HTTP 204 No Content
     */
    @DeleteMapping("/{id}/items/{entryId}")
    public ResponseEntity<Void> removeItem(
            @PathVariable @Min(1) long id,
            @PathVariable @Min(1) long entryId) {
        wordListService.removeItem(id, entryId);
        return ResponseEntity.noContent().build();
    }

    /**
     * Returns the IDs of all word lists owned by the active profile containing the given HSK entry.
     *
     * @param entryId HSK entry primary key
     * @return ordered list of word list IDs
     */
    @GetMapping("/by-entry/{entryId}")
    public List<Long> getListsByEntry(@PathVariable @Min(1) long entryId) {
        return wordListService.findListIdsByEntry(entryId);
    }

    /**
     * Enrolls all entries in a custom word list into spaced-repetition flashcards.
     *
     * @param id word list primary key
     * @param request optional card mode selection payload
     * @return enrollment count summary
     */
    @PostMapping("/{id}/enroll-srs")
    public EnrollResponse enrollListIntoSrs(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody(required = false) EnrollListRequest request) {
        return wordListService.enrollListIntoSrs(id, request);
    }

    /**
     * Maps duplicate word list name errors to HTTP 409 Conflict JSON responses.
     *
     * @param ex conflict exception
     * @return HTTP 409 error payload
     */
    @ExceptionHandler(WordListConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(WordListConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps invalid word list payloads to HTTP 400 Bad Request JSON responses.
     *
     * @param ex validation exception
     * @return HTTP 400 error payload
     */
    @ExceptionHandler(WordListValidationException.class)
    public ResponseEntity<Map<String, String>> handleValidation(WordListValidationException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps missing word lists or vocabulary entries to HTTP 404 Not Found JSON responses.
     *
     * @param ex not-found exception
     * @return HTTP 404 error payload
     */
    @ExceptionHandler(WordListNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(WordListNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
    }
}
