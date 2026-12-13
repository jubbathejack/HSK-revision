package com.hsk.app.dictionary;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.dictionary.DictionaryModels.CedictEntryDto;
import com.hsk.app.dictionary.DictionaryModels.CharacterSummary;
import com.hsk.app.dictionary.DictionaryModels.DictionarySearchResponse;
import com.hsk.app.dictionary.DictionaryModels.HskEntryDetail;
import com.hsk.app.dictionary.DictionaryModels.HskEntrySummary;
import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.PhraseSearchResponse;
import com.hsk.app.dictionary.DictionaryModels.WordLookupResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Business logic for searching the HSK 3.0 dictionary, secondary CC-CEDICT lookups,
 * phrase browsing, and safe FTS5 query sanitization.
 */
@Service
public class DictionaryService {

    /**
     * Pattern matching safe alphanumeric or CJK search tokens for FTS5 queries.
     */
    private static final Pattern SAFE_FTS_TOKEN = Pattern.compile("[\\p{IsHan}a-zA-Z0-9]+");

    /**
     * Repository backing dictionary and phrase queries.
     */
    private final DictionaryRepository repository;

    /**
     * Constructs the dictionary service.
     *
     * @param repository dictionary repository
     */
    public DictionaryService(DictionaryRepository repository) {
        this.repository = repository;
    }

    /**
     * Searches or browses the offline dictionary across HSK 1–3 entries and optional CC-CEDICT entries.
     *
     * @param rawQuery user search query (may be blank)
     * @param level HSK level filter ({@code 0} for all, or {@code 1..9})
     * @param type entry type filter ({@code "all"}, {@code "character"}, {@code "word"})
     * @param includeCedict whether to include secondary CC-CEDICT matches
     * @param limit page size
     * @param offset page offset
     * @return combined dictionary search response
     */
    public DictionarySearchResponse search(
            String rawQuery,
            int level,
            String type,
            boolean includeCedict,
            int limit,
            int offset) {
        String cleanQuery = rawQuery == null ? "" : rawQuery.trim();
        String safeType = normalizeType(type);
        int boundedLimit = Math.clamp(limit, 1, 100);
        int boundedOffset = Math.max(0, offset);

        if (cleanQuery.isEmpty()) {
            long total = repository.countBrowseHsk(level, safeType);
            List<HskEntrySummary> items = repository.browseHsk(level, safeType, boundedLimit, boundedOffset);
            return new DictionarySearchResponse("", total, items, List.of());
        }

        String plainPinyin = PinyinNormalizer.toPlainPinyin(cleanQuery);
        String ftsQuery = buildSafeFtsQuery(cleanQuery);

        long total = repository.countSearchHsk(cleanQuery, plainPinyin, ftsQuery, level, safeType);
        List<HskEntrySummary> hskResults = repository.searchHsk(
                cleanQuery, plainPinyin, ftsQuery, level, safeType, boundedLimit, boundedOffset);

        List<CedictEntryDto> cedictResults = (includeCedict && boundedOffset == 0)
                ? repository.searchCedict(cleanQuery, plainPinyin, ftsQuery, 15)
                : List.of();

        return new DictionarySearchResponse(cleanQuery, total, hskResults, cedictResults);
    }

    /**
     * Loads full details for a single HSK 3.0 entry including character breakdowns and example phrases.
     *
     * @param entryId HSK entry primary key
     * @return optional detailed entry view
     */
    public Optional<HskEntryDetail> getEntryDetail(long entryId) {
        return repository.findHskById(entryId).map(summary -> {
            List<CharacterSummary> chars = repository.findCharacterSummaries(summary.simplified());
            List<PhraseDto> phrases = repository.findPhrasesForEntry(entryId, 8);
            String primaryClipKey = summary.readings().stream()
                    .map(DictionaryModels.ReadingDto::audioClipKey)
                    .filter(k -> k != null && !k.isBlank())
                    .findFirst()
                    .orElse(null);
            String audioUrl = primaryClipKey != null ? "/api/audio/" + primaryClipKey : null;
            return new HskEntryDetail(
                    summary.id(),
                    summary.simplified(),
                    summary.hskLevel(),
                    summary.entryType(),
                    summary.readings(),
                    chars,
                    phrases,
                    summary.enrolledInSrs(),
                    audioUrl);
        });
    }

    /**
     * Looks up a specific Chinese word tapped inside a sentence or phrase across HSK 1–3 and CC-CEDICT.
     *
     * @param word Chinese word token
     * @return combined lookup response with character stroke summaries
     */
    public WordLookupResponse lookupWord(String word) {
        String cleanWord = word == null ? "" : word.trim();
        if (cleanWord.isEmpty()) {
            return new WordLookupResponse("", List.of(), List.of(), List.of());
        }
        List<HskEntrySummary> hskMatches = repository.findHskBySimplified(cleanWord);
        List<CedictEntryDto> cedictMatches = repository.findCedictBySimplified(cleanWord);
        List<CharacterSummary> characters = repository.findCharacterSummaries(cleanWord);
        return new WordLookupResponse(cleanWord, hskMatches, cedictMatches, characters);
    }

    /**
     * Searches or browses bundled example phrases.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param query optional search text
     * @param limit page size
     * @param offset page offset
     * @return paginated phrase response
     */
    public PhraseSearchResponse searchPhrases(int level, String query, int limit, int offset) {
        String cleanQuery = query == null ? "" : query.trim();
        int boundedLimit = Math.clamp(limit, 1, 50);
        int boundedOffset = Math.max(0, offset);
        long total = repository.countPhrases(level, cleanQuery);
        List<PhraseDto> phrases = repository.searchPhrases(level, cleanQuery, boundedLimit, boundedOffset);
        return new PhraseSearchResponse(total, phrases);
    }

    /**
     * Normalizes the entry type filter into one of {@code all}, {@code character}, or {@code word}.
     *
     * @param type raw type parameter
     * @return normalized filter token
     */
    private String normalizeType(String type) {
        if (type == null) {
            return "all";
        }
        String lower = type.trim().toLowerCase(Locale.ROOT);
        if ("character".equals(lower) || "word".equals(lower)) {
            return lower;
        }
        return "all";
    }

    /**
     * Converts arbitrary user text into a safe SQLite FTS5 prefix-AND query by extracting
     * only alphanumeric and CJK tokens, preventing FTS5 operator injection or syntax errors.
     *
     * @param query raw user query
     * @return safe FTS5 match expression, or empty string if no valid tokens exist
     */
    private String buildSafeFtsQuery(String query) {
        Matcher m = SAFE_FTS_TOKEN.matcher(query);
        List<String> terms = new ArrayList<>();
        while (m.find() && terms.size() < 6) {
            String token = m.group();
            if (token.codePointCount(0, token.length()) == 1
                    && Character.UnicodeScript.of(token.codePointAt(0)) == Character.UnicodeScript.HAN) {
                terms.add("\"" + token + "\"");
            } else {
                terms.add("\"" + token + "\"*");
            }
        }
        return String.join(" ", terms);
    }
}
