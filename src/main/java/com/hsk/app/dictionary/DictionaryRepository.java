package com.hsk.app.dictionary;

import com.hsk.app.dictionary.DictionaryModels.CedictEntryDto;
import com.hsk.app.dictionary.DictionaryModels.CharacterSummary;
import com.hsk.app.dictionary.DictionaryModels.HskEntrySummary;
import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import com.hsk.app.profile.ProfileContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Parameterized JDBC repository for HSK 3.0 vocabulary, CC-CEDICT secondary lookups,
 * character summaries, and example phrases.
 */
@Repository
public class DictionaryRepository {

    /**
     * JDBC template executing parameterized SQLite queries.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper used to decode JSON token arrays on phrases.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the dictionary repository.
     *
     * @param jdbcTemplate JDBC template connected to SQLite
     * @param objectMapper Jackson JSON object mapper
     */
    public DictionaryRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Lists HSK entries filtered by level and entry type when no search text is provided.
     *
     * @param level HSK level filter ({@code 0} for all levels)
     * @param type entry type filter ({@code "all"}, {@code "character"}, or {@code "word"})
     * @param limit maximum rows to return
     * @param offset pagination offset
     * @return ordered list of HSK entry summaries
     */
    public List<HskEntrySummary> browseHsk(int level, String type, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, simplified, hsk_level, entry_type FROM hsk_entries WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, level, type);
        sql.append(" ORDER BY hsk_level ASC, source_order ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        List<HskRow> rows = jdbcTemplate.query(sql.toString(), this::mapHskRow, params.toArray());
        return hydrateEntries(rows);
    }

    /**
     * Counts HSK entries matching browse filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param type entry type filter
     * @return total matching entries
     */
    public long countBrowseHsk(int level, String type) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM hsk_entries WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, level, type);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Searches HSK entries by Chinese text, numbered/plain pinyin, or English FTS5 keywords.
     *
     * @param rawQuery sanitized raw user query
     * @param plainPinyin plain toneless query string
     * @param ftsQuery safe FTS5 match expression (may be empty)
     * @param level HSK level filter ({@code 0} for all)
     * @param type entry type filter
     * @param limit maximum results
     * @param offset pagination offset
     * @return ranked list of matching HSK entry summaries
     */
    public List<HskEntrySummary> searchHsk(
            String rawQuery,
            String plainPinyin,
            String ftsQuery,
            int level,
            String type,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT e.id, e.simplified, e.hsk_level, e.entry_type, "
                        + "CASE WHEN e.simplified = ? THEN 0 "
                        + "WHEN EXISTS (SELECT 1 FROM hsk_entry_readings r WHERE r.entry_id = e.id AND r.pinyin_plain = ?) THEN 1 "
                        + "WHEN e.simplified LIKE ? THEN 2 ELSE 3 END AS rank_score "
                        + "FROM hsk_entries e "
                        + "LEFT JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE (e.simplified LIKE ? OR r.pinyin_plain LIKE ? OR r.pinyin_numbered LIKE ?");
        List<Object> params = new ArrayList<>();
        params.add(rawQuery);
        params.add(plainPinyin);
        params.add(rawQuery + "%");
        params.add("%" + rawQuery + "%");
        params.add(plainPinyin.isEmpty() ? "__NONE__" : plainPinyin + "%");
        params.add(rawQuery.toLowerCase() + "%");

        if (!ftsQuery.isEmpty()) {
            sql.append(" OR e.id IN (SELECT entry_id FROM hsk_fts WHERE hsk_fts MATCH ?)");
            params.add(ftsQuery);
        }
        sql.append(')');

        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("character".equals(type) || "word".equals(type)) {
            sql.append(" AND e.entry_type = ?");
            params.add(type);
        }
        sql.append(" ORDER BY rank_score ASC, e.hsk_level ASC, e.source_order ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        List<HskRow> rows = jdbcTemplate.query(sql.toString(), this::mapHskRow, params.toArray());
        return hydrateEntries(rows);
    }

    /**
     * Counts total HSK matches for a search query.
     *
     * @param rawQuery raw query text
     * @param plainPinyin plain pinyin query text
     * @param ftsQuery safe FTS5 match expression
     * @param level HSK level filter
     * @param type entry type filter
     * @return total matching entry count
     */
    public long countSearchHsk(
            String rawQuery,
            String plainPinyin,
            String ftsQuery,
            int level,
            String type) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(DISTINCT e.id) FROM hsk_entries e "
                        + "LEFT JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE (e.simplified LIKE ? OR r.pinyin_plain LIKE ? OR r.pinyin_numbered LIKE ?");
        List<Object> params = new ArrayList<>();
        params.add("%" + rawQuery + "%");
        params.add(plainPinyin.isEmpty() ? "__NONE__" : plainPinyin + "%");
        params.add(rawQuery.toLowerCase() + "%");
        if (!ftsQuery.isEmpty()) {
            sql.append(" OR e.id IN (SELECT entry_id FROM hsk_fts WHERE hsk_fts MATCH ?)");
            params.add(ftsQuery);
        }
        sql.append(')');
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("character".equals(type) || "word".equals(type)) {
            sql.append(" AND e.entry_type = ?");
            params.add(type);
        }
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Searches HSK entries using a pre-translated SQL {@code LIKE} wildcard pattern (with backslash
     * escaping) against simplified Hanzi, plain pinyin, and tone-marked pinyin.
     *
     * @param likePattern SQL LIKE pattern using {@code %}, {@code _}, and {@code \} escaping
     * @param level HSK level filter ({@code 0} for all)
     * @param type entry type filter
     * @param limit maximum results
     * @param offset pagination offset
     * @return matching HSK entry summaries
     */
    public List<HskEntrySummary> searchHskWildcard(
            String likePattern,
            int level,
            String type,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT e.id, e.simplified, e.hsk_level, e.entry_type, e.source_order "
                        + "FROM hsk_entries e "
                        + "LEFT JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE (e.simplified LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_plain) LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_numbered) LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_tone) LIKE ? ESCAPE '\\')");
        List<Object> params = new ArrayList<>();
        String lower = likePattern.toLowerCase(java.util.Locale.ROOT);
        params.add(likePattern);
        params.add(lower);
        params.add(lower);
        params.add(lower);
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("character".equals(type) || "word".equals(type)) {
            sql.append(" AND e.entry_type = ?");
            params.add(type);
        }
        sql.append(" ORDER BY e.hsk_level ASC, LENGTH(e.simplified) ASC, e.source_order ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        List<HskRow> rows = jdbcTemplate.query(sql.toString(), this::mapHskRow, params.toArray());
        return hydrateEntries(rows);
    }

    /**
     * Counts HSK entries matching a SQL {@code LIKE} wildcard pattern.
     *
     * @param likePattern SQL LIKE pattern using {@code %}, {@code _}, and {@code \} escaping
     * @param level HSK level filter ({@code 0} for all)
     * @param type entry type filter
     * @return total matching entry count
     */
    public long countSearchHskWildcard(String likePattern, int level, String type) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(DISTINCT e.id) FROM hsk_entries e "
                        + "LEFT JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE (e.simplified LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_plain) LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_numbered) LIKE ? ESCAPE '\\' "
                        + "OR LOWER(r.pinyin_tone) LIKE ? ESCAPE '\\')");
        List<Object> params = new ArrayList<>();
        String lower = likePattern.toLowerCase(java.util.Locale.ROOT);
        params.add(likePattern);
        params.add(lower);
        params.add(lower);
        params.add(lower);
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("character".equals(type) || "word".equals(type)) {
            sql.append(" AND e.entry_type = ?");
            params.add(type);
        }
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Finds multi-character HSK words containing a given character, ordered by HSK level and length.
     *
     * @param ch target Chinese character
     * @param pattern SQL LIKE pattern (for example {@code 学%}, {@code %学%}, or {@code %学})
     * @param interiorOnly {@code true} to exclude words starting or ending with {@code ch}
     * @param limit maximum entries to return
     * @return hydrated matching HSK entry summaries
     */
    public List<HskEntrySummary> findCompoundRows(
            String ch,
            String pattern,
            boolean interiorOnly,
            int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, simplified, hsk_level, entry_type FROM hsk_entries "
                        + "WHERE LENGTH(simplified) > 1 AND simplified LIKE ? ESCAPE '\\'");
        List<Object> params = new ArrayList<>();
        params.add(pattern);
        if (interiorOnly) {
            String escaped = escapeLike(ch);
            sql.append(" AND simplified NOT LIKE ? ESCAPE '\\' AND simplified NOT LIKE ? ESCAPE '\\'");
            params.add(escaped + "%");
            params.add("%" + escaped);
        }
        sql.append(" ORDER BY hsk_level ASC, LENGTH(simplified) ASC, source_order ASC LIMIT ?");
        params.add(limit);
        List<HskRow> rows = jdbcTemplate.query(sql.toString(), this::mapHskRow, params.toArray());
        return hydrateEntries(rows);
    }

    /**
     * Escapes SQL {@code LIKE} metacharacters using backslash.
     *
     * @param raw raw literal text
     * @return escaped literal safe for {@code LIKE ... ESCAPE '\'}
     */
    public static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * Searches secondary CC-CEDICT entries by exact Chinese, pinyin prefix, or FTS5 English keywords.
     *
     * @param rawQuery raw search query
     * @param plainPinyin plain toneless query
     * @param ftsQuery safe FTS5 match expression
     * @param limit maximum rows to return
     * @return list of matching CC-CEDICT entries
     */
    public List<CedictEntryDto> searchCedict(
            String rawQuery,
            String plainPinyin,
            String ftsQuery,
            int limit) {
        if (rawQuery.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT id, simplified, traditional, pinyin_tone, pinyin_numbered, definitions, "
                        + "CASE WHEN simplified = ? THEN 0 WHEN pinyin_plain = ? THEN 1 "
                        + "WHEN simplified LIKE ? THEN 2 ELSE 3 END AS rank_score "
                        + "FROM cedict_entries "
                        + "WHERE simplified = ? OR simplified LIKE ? OR pinyin_plain = ?");
        List<Object> params = new ArrayList<>();
        params.add(rawQuery);
        params.add(plainPinyin);
        params.add(rawQuery + "%");
        params.add(rawQuery);
        params.add(rawQuery + "%");
        params.add(plainPinyin.isEmpty() ? "__NONE__" : plainPinyin);

        if (!ftsQuery.isEmpty()) {
            sql.append(" OR id IN (SELECT cedict_id FROM cedict_fts WHERE cedict_fts MATCH ? LIMIT 60)");
            params.add(ftsQuery);
        }
        sql.append(" ORDER BY rank_score ASC, LENGTH(simplified) ASC LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new CedictEntryDto(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getString("traditional"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definitions")),
                params.toArray());
    }

    /**
     * Finds an HSK entry by ID.
     *
     * @param id entry primary key
     * @return optional hydrated summary
     */
    public Optional<HskEntrySummary> findHskById(long id) {
        List<HskRow> rows = jdbcTemplate.query(
                "SELECT id, simplified, hsk_level, entry_type FROM hsk_entries WHERE id = ?",
                this::mapHskRow,
                id);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(hydrateEntries(rows).get(0));
    }

    /**
     * Finds and hydrates multiple HSK entries preserving the caller's requested ID order.
     *
     * @param ids ordered list of entry primary keys
     * @return hydrated HSK entry summaries in requested order
     */
    public List<HskEntrySummary> findHskByIdsOrdered(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<HskRow> rows = jdbcTemplate.query(
                "SELECT id, simplified, hsk_level, entry_type FROM hsk_entries WHERE id IN (" + placeholders + ")",
                this::mapHskRow,
                ids.toArray());
        Map<Long, HskEntrySummary> byId = new LinkedHashMap<>();
        for (HskEntrySummary summary : hydrateEntries(rows)) {
            byId.put(summary.id(), summary);
        }
        List<HskEntrySummary> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            HskEntrySummary match = byId.get(id);
            if (match != null) {
                ordered.add(match);
            }
        }
        return ordered;
    }

    /**
     * Finds all HSK entries matching an exact simplified Chinese word.
     *
     * @param simplified exact simplified Chinese word
     * @return list of matching HSK summaries
     */
    public List<HskEntrySummary> findHskBySimplified(String simplified) {
        List<HskRow> rows = jdbcTemplate.query(
                "SELECT id, simplified, hsk_level, entry_type FROM hsk_entries WHERE simplified = ? "
                        + "ORDER BY hsk_level ASC, source_order ASC",
                this::mapHskRow,
                simplified);
        return hydrateEntries(rows);
    }

    /**
     * Finds exact CC-CEDICT matches for a simplified Chinese word.
     *
     * @param simplified exact simplified Chinese word
     * @return matching CC-CEDICT entries
     */
    public List<CedictEntryDto> findCedictBySimplified(String simplified) {
        return jdbcTemplate.query(
                "SELECT id, simplified, traditional, pinyin_tone, pinyin_numbered, definitions "
                        + "FROM cedict_entries WHERE simplified = ? LIMIT 10",
                (rs, rowNum) -> new CedictEntryDto(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getString("traditional"),
                        rs.getString("pinyin_tone"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("definitions")),
                simplified);
    }

    /**
     * Looks up character stroke summaries for each CJK character in a word.
     *
     * @param word Chinese string
     * @return ordered list of character summaries
     */
    public List<CharacterSummary> findCharacterSummaries(String word) {
        List<String> chars = new ArrayList<>();
        word.codePoints().forEach(cp -> {
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                chars.add(new String(Character.toChars(cp)));
            }
        });
        if (chars.isEmpty()) {
            return List.of();
        }

        String placeholders = String.join(",", Collections.nCopies(chars.size(), "?"));
        Map<String, CharacterSummary> found = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT char_utf8, first_hsk_level, stroke_count, radical, decomposition "
                        + "FROM hanzi_characters WHERE char_utf8 IN (" + placeholders + ")",
                rs -> {
                    String ch = rs.getString("char_utf8");
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    found.put(ch, new CharacterSummary(
                            ch,
                            firstLevel,
                            rs.getInt("stroke_count"),
                            rs.getString("radical"),
                            rs.getString("decomposition"),
                            true));
                },
                chars.toArray());

        List<CharacterSummary> ordered = new ArrayList<>(chars.size());
        for (String ch : chars) {
            ordered.add(found.getOrDefault(ch, new CharacterSummary(ch, null, 0, "", "", false)));
        }
        return ordered;
    }

    /**
     * Finds example phrases linked to a specific HSK entry ID.
     *
     * @param entryId HSK entry primary key
     * @param limit maximum phrases to return
     * @return list of example phrases
     */
    public List<PhraseDto> findPhrasesForEntry(long entryId, int limit) {
        return jdbcTemplate.query(
                "SELECT p.id, p.hsk_level, p.chinese_text, p.pinyin_tone, p.english_translation, "
                        + "p.tokens_json, p.audio_clip_key "
                        + "FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "WHERE ep.entry_id = ? "
                        + "ORDER BY p.hsk_level ASC, LENGTH(p.chinese_text) ASC LIMIT ?",
                this::mapPhraseRow,
                entryId,
                limit);
    }

    /**
     * Searches or browses example phrases filtered by HSK level and optional query substring.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param query optional text filter matching Chinese, pinyin, or English
     * @param limit maximum rows
     * @param offset pagination offset
     * @return list of matching phrases
     */
    public List<PhraseDto> searchPhrases(int level, String query, int limit, int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, hsk_level, chinese_text, pinyin_tone, english_translation, tokens_json, audio_clip_key "
                        + "FROM example_phrases WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendPhraseFilters(sql, params, level, query);
        sql.append(" ORDER BY hsk_level ASC, id ASC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbcTemplate.query(sql.toString(), this::mapPhraseRow, params.toArray());
    }

    /**
     * Counts example phrases matching level and query filters.
     *
     * @param level HSK level filter
     * @param query optional text filter
     * @return total matching phrases
     */
    public long countPhrases(int level, String query) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM example_phrases WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendPhraseFilters(sql, params, level, query);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Appends HSK level and entry type predicates to a parameterized SQL builder.
     *
     * @param sql SQL string builder
     * @param params parameter accumulator
     * @param level HSK level filter ({@code 0} for all)
     * @param type entry type filter
     */
    private void appendFilters(StringBuilder sql, List<Object> params, int level, String type) {
        if (level > 0) {
            sql.append(" AND hsk_level = ?");
            params.add(level);
        }
        if ("character".equals(type) || "word".equals(type)) {
            sql.append(" AND entry_type = ?");
            params.add(type);
        }
    }

    /**
     * Appends phrase level and substring predicates to a parameterized SQL builder.
     *
     * @param sql SQL string builder
     * @param params parameter accumulator
     * @param level HSK level filter
     * @param query optional substring filter
     */
    private void appendPhraseFilters(StringBuilder sql, List<Object> params, int level, String query) {
        if (level > 0) {
            sql.append(" AND hsk_level = ?");
            params.add(level);
        }
        if (!query.isEmpty()) {
            sql.append(" AND (chinese_text LIKE ? OR pinyin_tone LIKE ? OR english_translation LIKE ?)");
            String like = "%" + query + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
    }

    /**
     * Hydrates raw HSK entry rows with their readings and SRS enrollment flag in bulk queries.
     *
     * @param rows base HSK entry rows
     * @return ordered list of hydrated {@link HskEntrySummary} objects
     */
    private List<HskEntrySummary> hydrateEntries(List<HskRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(HskRow::id).toList();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));

        Map<Long, List<ReadingDto>> readingsByEntry = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT id, entry_id, is_primary, pinyin_tone, pinyin_numbered, pos_tags, "
                        + "definition, full_definition, audio_clip_key "
                        + "FROM hsk_entry_readings WHERE entry_id IN (" + placeholders + ") "
                        + "ORDER BY is_primary DESC, id ASC",
                rs -> {
                    long entryId = rs.getLong("entry_id");
                    readingsByEntry.computeIfAbsent(entryId, k -> new ArrayList<>())
                            .add(new ReadingDto(
                                    rs.getLong("id"),
                                    rs.getInt("is_primary") == 1,
                                    rs.getString("pinyin_tone"),
                                    rs.getString("pinyin_numbered"),
                                    rs.getString("pos_tags"),
                                    rs.getString("definition"),
                                    rs.getString("full_definition"),
                                    rs.getString("audio_clip_key")));
                },
                ids.toArray());

        Map<Long, Boolean> srsEnrolled = new LinkedHashMap<>();
        List<Object> srsParams = new ArrayList<>(ids.size() + 1);
        srsParams.add(ProfileContext.currentProfileId());
        srsParams.addAll(ids);
        jdbcTemplate.query(
                "SELECT DISTINCT entry_id FROM srs_cards WHERE profile_id = ? AND entry_id IN ("
                        + placeholders + ")",
                rs -> {
                    srsEnrolled.put(rs.getLong("entry_id"), Boolean.TRUE);
                },
                srsParams.toArray());

        Map<Long, PhraseDto> exampleByEntry = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT ep.entry_id, p.id, p.hsk_level, p.chinese_text, p.pinyin_tone, "
                        + "p.english_translation, p.tokens_json, p.audio_clip_key "
                        + "FROM entry_phrases ep "
                        + "INNER JOIN example_phrases p ON p.id = ep.phrase_id "
                        + "WHERE ep.entry_id IN (" + placeholders + ") "
                        + "ORDER BY p.hsk_level ASC, LENGTH(p.chinese_text) ASC",
                rs -> {
                    long entryId = rs.getLong("entry_id");
                    if (!exampleByEntry.containsKey(entryId)) {
                        exampleByEntry.put(entryId, mapPhraseRow(rs, 0));
                    }
                },
                ids.toArray());

        List<HskEntrySummary> summaries = new ArrayList<>(rows.size());
        for (HskRow row : rows) {
            summaries.add(new HskEntrySummary(
                    row.id(),
                    row.simplified(),
                    row.hskLevel(),
                    row.entryType(),
                    readingsByEntry.getOrDefault(row.id(), List.of()),
                    srsEnrolled.getOrDefault(row.id(), Boolean.FALSE),
                    exampleByEntry.get(row.id())));
        }
        return summaries;
    }

    /**
     * Maps a JDBC result row to a lightweight {@link HskRow}.
     *
     * @param rs result set positioned at a row
     * @param rowNum row index
     * @return mapped {@link HskRow}
     * @throws SQLException if column reading fails
     */
    private HskRow mapHskRow(ResultSet rs, int rowNum) throws SQLException {
        return new HskRow(
                rs.getLong("id"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"),
                rs.getString("entry_type"));
    }

    /**
     * Maps a JDBC result row to a {@link PhraseDto}.
     *
     * @param rs result set positioned at a row
     * @param rowNum row index
     * @return mapped {@link PhraseDto}
     * @throws SQLException if column reading fails
     */
    private PhraseDto mapPhraseRow(ResultSet rs, int rowNum) throws SQLException {
        List<String> tokens = objectMapper.readValue(
                rs.getString("tokens_json"), new TypeReference<>() {
                });
        return new PhraseDto(
                rs.getLong("id"),
                rs.getInt("hsk_level"),
                rs.getString("chinese_text"),
                rs.getString("pinyin_tone"),
                rs.getString("english_translation"),
                tokens,
                rs.getString("audio_clip_key"));
    }

    /**
     * Internal base projection of an HSK entry row before reading hydration.
     *
     * @param id entry primary key
     * @param simplified simplified Chinese text
     * @param hskLevel HSK level (1–9)
     * @param entryType {@code "character"} or {@code "word"}
     */
    private record HskRow(long id, String simplified, int hskLevel, String entryType) {
    }
}
