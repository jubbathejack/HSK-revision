package com.hsk.app.wordlist;

import com.hsk.app.srs.SrsModels.EnrollResponse;
import com.hsk.app.srs.SrsRepository;
import com.hsk.app.wordlist.WordListModels.CreateWordListRequest;
import com.hsk.app.wordlist.WordListModels.EnrollListRequest;
import com.hsk.app.wordlist.WordListModels.UpdateWordListRequest;
import com.hsk.app.wordlist.WordListModels.WordListDetailDto;
import com.hsk.app.wordlist.WordListModels.WordListEntryDto;
import com.hsk.app.wordlist.WordListModels.WordListSummaryDto;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Business service coordinating per-profile custom word lists, vocabulary tagging,
 * and bulk SRS enrollment of saved lists.
 */
@Service
public class WordListService {

    /**
     * Allowed SRS card types when enrolling a custom word list.
     */
    private static final Set<String> VALID_CARD_TYPES = Set.of(
            "recognition", "recall", "handwriting", "dictation", "listening", "speaking");

    /**
     * Repository managing custom word lists and item links.
     */
    private final WordListRepository wordListRepository;

    /**
     * SRS repository used for enrolling custom word list entries into flashcards.
     */
    private final SrsRepository srsRepository;

    /**
     * Constructs the custom word list service.
     *
     * @param wordListRepository word list repository
     * @param srsRepository SRS repository
     */
    public WordListService(WordListRepository wordListRepository, SrsRepository srsRepository) {
        this.wordListRepository = wordListRepository;
        this.srsRepository = srsRepository;
    }

    /**
     * Lists all custom word lists for the active profile.
     *
     * @return ordered list of word list summaries
     */
    public List<WordListSummaryDto> listWordLists() {
        return wordListRepository.findAllSummaries();
    }

    /**
     * Creates a new custom word list for the active profile, rejecting duplicate names with a conflict error.
     *
     * @param request creation payload
     * @return created {@link WordListSummaryDto}
     */
    @Transactional
    public WordListSummaryDto createWordList(CreateWordListRequest request) {
        String name = normalizeName(request.name());
        String description = normalizeDescription(request.description());
        if (wordListRepository.existsByNameIgnoreCase(name, null)) {
            throw new WordListConflictException("A word list named '" + name + "' already exists");
        }
        Instant now = Instant.now();
        long id;
        try {
            id = wordListRepository.createWordList(name, description, now);
        } catch (DataIntegrityViolationException ex) {
            throw new WordListConflictException("A word list named '" + name + "' already exists");
        }
        return wordListRepository.findSummaryById(id)
                .orElseThrow(() -> new IllegalStateException("Created word list not found: " + id));
    }

    /**
     * Renames or updates the description of an existing custom word list owned by the active profile.
     *
     * @param listId word list primary key
     * @param request update payload
     * @return optional updated {@link WordListSummaryDto}, empty if list not found in active profile
     */
    @Transactional
    public Optional<WordListSummaryDto> updateWordList(long listId, UpdateWordListRequest request) {
        if (wordListRepository.findSummaryById(listId).isEmpty()) {
            return Optional.empty();
        }
        String name = normalizeName(request.name());
        String description = normalizeDescription(request.description());
        if (wordListRepository.existsByNameIgnoreCase(name, listId)) {
            throw new WordListConflictException("A word list named '" + name + "' already exists");
        }
        try {
            int updated = wordListRepository.updateWordList(listId, name, description, Instant.now());
            if (updated == 0) {
                return Optional.empty();
            }
        } catch (DataIntegrityViolationException ex) {
            throw new WordListConflictException("A word list named '" + name + "' already exists");
        }
        return wordListRepository.findSummaryById(listId);
    }

    /**
     * Deletes a custom word list owned by the active profile.
     *
     * @param listId word list primary key
     * @return {@code true} if deleted, {@code false} if not found
     */
    @Transactional
    public boolean deleteWordList(long listId) {
        return wordListRepository.deleteWordList(listId) > 0;
    }

    /**
     * Fetches a word list's metadata and all tagged vocabulary entries for the active profile.
     *
     * @param listId word list primary key
     * @return optional {@link WordListDetailDto}
     */
    public Optional<WordListDetailDto> getWordListDetail(long listId) {
        Optional<WordListSummaryDto> summaryOpt = wordListRepository.findSummaryById(listId);
        if (summaryOpt.isEmpty()) {
            return Optional.empty();
        }
        WordListSummaryDto summary = summaryOpt.get();
        List<WordListEntryDto> items = wordListRepository.findEntriesForList(listId);
        return Optional.of(new WordListDetailDto(
                summary.id(),
                summary.name(),
                summary.description(),
                items.size(),
                summary.createdAt(),
                summary.updatedAt(),
                items));
    }

    /**
     * Tags an HSK vocabulary entry into a custom word list owned by the active profile.
     *
     * @param listId word list primary key
     * @param entryId HSK entry primary key
     * @return updated {@link WordListSummaryDto}
     */
    @Transactional
    public WordListSummaryDto addItem(long listId, long entryId) {
        if (wordListRepository.findSummaryById(listId).isEmpty()) {
            throw new WordListNotFoundException("Word list not found: " + listId);
        }
        if (!wordListRepository.entryExists(entryId)) {
            throw new WordListNotFoundException("HSK entry not found: " + entryId);
        }
        wordListRepository.addItem(listId, entryId, Instant.now());
        return wordListRepository.findSummaryById(listId)
                .orElseThrow(() -> new WordListNotFoundException("Word list not found: " + listId));
    }

    /**
     * Removes an HSK vocabulary entry from a custom word list owned by the active profile.
     *
     * @param listId word list primary key
     * @param entryId HSK entry primary key
     */
    @Transactional
    public void removeItem(long listId, long entryId) {
        if (wordListRepository.findSummaryById(listId).isEmpty()) {
            throw new WordListNotFoundException("Word list not found: " + listId);
        }
        wordListRepository.removeItem(listId, entryId, Instant.now());
    }

    /**
     * Lists all word list IDs owned by the active profile containing the requested HSK entry.
     *
     * @param entryId HSK entry primary key
     * @return ordered list of matching word list IDs
     */
    public List<Long> findListIdsByEntry(long entryId) {
        return wordListRepository.findListIdsByEntry(entryId);
    }

    /**
     * Enrolls all entries in a custom word list into the requested SRS flashcard modes
     * (defaulting to {@code recognition} when none are specified).
     *
     * @param listId word list primary key
     * @param request optional list of card modes
     * @return aggregated enrollment counts across the requested card modes
     */
    @Transactional
    public EnrollResponse enrollListIntoSrs(long listId, EnrollListRequest request) {
        if (wordListRepository.findSummaryById(listId).isEmpty()) {
            throw new WordListNotFoundException("Word list not found: " + listId);
        }
        Set<String> cardTypes = new LinkedHashSet<>();
        if (request != null && request.cardTypes() != null) {
            for (String rawType : request.cardTypes()) {
                if (rawType != null && VALID_CARD_TYPES.contains(rawType)) {
                    cardTypes.add(rawType);
                }
            }
        }
        if (cardTypes.isEmpty()) {
            cardTypes.add("recognition");
        }

        Instant now = Instant.now();
        int inserted = 0;
        long total = 0L;
        for (String cardType : cardTypes) {
            inserted += srsRepository.enrollWordList(listId, cardType, now);
            total += srsRepository.countEnrolled(0, cardType, listId);
        }
        return new EnrollResponse(inserted, total);
    }

    /**
     * Trims and validates a candidate word list name.
     *
     * @param rawName raw name string
     * @return trimmed valid name
     */
    private String normalizeName(String rawName) {
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty() || trimmed.length() > 60) {
            throw new WordListValidationException("Word list name must be between 1 and 60 characters");
        }
        return trimmed;
    }

    /**
     * Trims and normalizes an optional word list description.
     *
     * @param rawDescription nullable description string
     * @return trimmed description (never null)
     */
    private String normalizeDescription(String rawDescription) {
        if (rawDescription == null) {
            return "";
        }
        String trimmed = rawDescription.trim();
        if (trimmed.length() > 300) {
            throw new WordListValidationException("Word list description must be 300 characters or fewer");
        }
        return trimmed;
    }

    /**
     * Exception thrown when a word list name conflicts with an existing list in the active profile.
     */
    public static class WordListConflictException extends RuntimeException {

        /**
         * Constructs a conflict exception with an explanatory message.
         *
         * @param message error detail
         */
        public WordListConflictException(String message) {
            super(message);
        }
    }

    /**
     * Exception thrown when word list input fails domain validation.
     */
    public static class WordListValidationException extends RuntimeException {

        /**
         * Constructs a validation exception with an explanatory message.
         *
         * @param message error detail
         */
        public WordListValidationException(String message) {
            super(message);
        }
    }

    /**
     * Exception thrown when a referenced word list or vocabulary entry does not exist.
     */
    public static class WordListNotFoundException extends RuntimeException {

        /**
         * Constructs a not-found exception with an explanatory message.
         *
         * @param message error detail
         */
        public WordListNotFoundException(String message) {
            super(message);
        }
    }
}
