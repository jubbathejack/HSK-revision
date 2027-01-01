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
     * Searches or browses the offline dictionary across HSK 1–9 entries and optional CC-CEDICT entries.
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

        if (hasWildcardSyntax(cleanQuery)) {
            String likePattern = toSqlLikePattern(cleanQuery);
            long total = repository.countSearchHskWildcard(likePattern, level, safeType);
            List<HskEntrySummary> hskResults = repository.searchHskWildcard(
                    likePattern, level, safeType, boundedLimit, boundedOffset);
            return new DictionarySearchResponse(cleanQuery, total, hskResults, List.of());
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
     * Looks up a specific Chinese word tapped inside a sentence or phrase across HSK 1–9 and CC-CEDICT.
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
     * Finds multi-character HSK compound words containing a target character grouped by position
     * ({@code startsWith}, interior {@code contains}, and {@code endsWith}).
     *
     * @param rawChar target Chinese character
     * @param limit maximum compounds per bucket
     * @return grouped compound word response
     */
    public DictionaryModels.CompoundWordsResponse findCompounds(String rawChar, int limit) {
        String clean = rawChar == null ? "" : rawChar.trim();
        if (clean.isEmpty()) {
            return new DictionaryModels.CompoundWordsResponse("", List.of(), List.of(), List.of());
        }
        int safeLimit = Math.clamp(limit, 1, 50);
        String escaped = DictionaryRepository.escapeLike(clean);
        List<HskEntrySummary> startsWith = repository.findCompoundRows(clean, escaped + "%", false, safeLimit);
        List<HskEntrySummary> contains = repository.findCompoundRows(clean, "%" + escaped + "%", true, safeLimit);
        List<HskEntrySummary> endsWith = repository.findCompoundRows(clean, "%" + escaped, false, safeLimit);
        return new DictionaryModels.CompoundWordsResponse(clean, startsWith, contains, endsWith);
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
     * Checks whether a user query contains supported wildcard or anchor syntax ({@code *}, {@code ?},
     * leading {@code ^}, or trailing {@code $}).
     *
     * @param query trimmed user query
     * @return {@code true} if wildcard matching should be used
     */
    private boolean hasWildcardSyntax(String query) {
        return query.indexOf('*') >= 0
                || query.indexOf('?') >= 0
                || query.startsWith("^")
                || query.endsWith("$");
    }

    /**
     * Safely translates user wildcard syntax ({@code *}, {@code ?}, {@code ^}, {@code $}) into a
     * backslash-escaped SQL {@code LIKE} pattern.
     *
     * @param query trimmed wildcard query
     * @return escaped SQL {@code LIKE} pattern
     */
    private String toSqlLikePattern(String query) {
        boolean anchorStart = query.startsWith("^");
        boolean anchorEnd = query.endsWith("$") && query.length() > 1;
        String core = query;
        if (anchorStart) {
            core = core.substring(1);
        }
        if (anchorEnd) {
            core = core.substring(0, core.length() - 1);
        }
        StringBuilder sb = new StringBuilder();
        if (!anchorStart) {
            sb.append('%');
        }
        for (int i = 0; i < core.length(); i++) {
            char ch = core.charAt(i);
            if (ch == '*') {
                sb.append('%');
            } else if (ch == '?') {
                sb.append('_');
            } else if (ch == '\\' || ch == '%' || ch == '_') {
                sb.append('\\').append(ch);
            } else {
                sb.append(ch);
            }
        }
        if (!anchorEnd) {
            sb.append('%');
        }
        // Collapse redundant leading/trailing % when user already typed *.
        return sb.toString().replaceAll("%{2,}", "%");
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
