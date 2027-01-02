package com.hsk.app.reader;

import com.hsk.app.profile.ProfileContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository supporting offline Chinese text segmentation, batch CC-CEDICT/character
 * fallback glosses, and learner SRS status lookups.
 */
@Repository
public class ReaderRepository {

    /**
     * Maximum number of SQLite {@code IN (?)} parameters per batch query.
     */
    private static final int BATCH_SIZE = 400;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson JSON object mapper for decoding character pinyin arrays.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the reader repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON object mapper
     */
    public ReaderRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Loads the full HSK 1–9 lexicon keyed by simplified Chinese word, preferring the lowest
     * HSK level when a surface form appears in multiple entries.
     *
     * @return immutable-order map from simplified Chinese text to {@link HskLexiconEntry}
     */
    public Map<String, HskLexiconEntry> loadHskLexicon() {
        Map<String, HskLexiconEntry> map = new LinkedHashMap<>(12000);
        jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.definition "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC",
                rs -> {
                    String simplified = rs.getString("simplified");
                    map.putIfAbsent(simplified, new HskLexiconEntry(
                            rs.getLong("id"),
                            simplified,
                            rs.getInt("hsk_level"),
                            rs.getString("pinyin_tone"),
                            rs.getString("definition")));
                });
        return map;
    }

    /**
     * Loads distinct simplified CC-CEDICT words up to length 8 for longest-match segmentation.
     *
     * @return set of distinct simplified CC-CEDICT word strings
     */
    public Set<String> loadCedictWordSet() {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT DISTINCT simplified FROM cedict_entries WHERE LENGTH(simplified) BETWEEN 1 AND 8",
                String.class);
        return new HashSet<>(rows);
    }

    /**
     * Looks up primary pinyin and concise definitions from CC-CEDICT for a batch of Chinese words.
     *
     * @param words collection of simplified Chinese tokens
     * @return map from simplified word to {@link CedictGloss}
     */
    public Map<String, CedictGloss> findCedictLookupBatch(Collection<String> words) {
        if (words == null || words.isEmpty()) {
            return Map.of();
        }
        Map<String, CedictGloss> results = new HashMap<>();
        List<String> list = new ArrayList<>(words);
        for (int start = 0; start < list.size(); start += BATCH_SIZE) {
            List<String> chunk = list.subList(start, Math.min(list.size(), start + BATCH_SIZE));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            jdbcTemplate.query(
                    "SELECT simplified, pinyin_tone, definitions FROM cedict_entries "
                            + "WHERE simplified IN (" + placeholders + ") ORDER BY id ASC",
                    rs -> {
                        String simp = rs.getString("simplified");
                        results.putIfAbsent(simp, new CedictGloss(
                                safeString(rs.getString("pinyin_tone")),
                                extractFirstDefinition(rs.getString("definitions"))));
                    },
                    chunk.toArray());
        }
        return results;
    }

    /**
     * Looks up fallback primary pinyin from {@code hanzi_characters.pinyin_json} for single CJK
     * characters absent from both HSK and CC-CEDICT word entries.
     *
     * @param chars collection of single UTF-8 CJK character strings
     * @return map from character to primary pinyin reading
     */
    public Map<String, String> findCharPinyinBatch(Collection<String> chars) {
        if (chars == null || chars.isEmpty()) {
            return Map.of();
        }
        Map<String, String> results = new HashMap<>();
        List<String> list = new ArrayList<>(chars);
        for (int start = 0; start < list.size(); start += BATCH_SIZE) {
            List<String> chunk = list.subList(start, Math.min(list.size(), start + BATCH_SIZE));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            jdbcTemplate.query(
                    "SELECT char_utf8, pinyin_json FROM hanzi_characters WHERE char_utf8 IN (" + placeholders + ")",
                    rs -> {
                        String ch = rs.getString("char_utf8");
                        String json = rs.getString("pinyin_json");
                        if (json != null && !json.isBlank()) {
                            List<String> readings = objectMapper.readValue(json, new TypeReference<>() {
                            });
                            if (!readings.isEmpty() && !readings.get(0).isBlank()) {
                                results.putIfAbsent(ch, readings.get(0));
                            }
                        }
                    },
                    chunk.toArray());
        }
        return results;
    }

    /**
     * Resolves learner SRS status ({@code "mastered"}, {@code "learning"}, or {@code "unseen"})
     * for a batch of HSK entry IDs.
     *
     * @param entryIds collection of HSK entry IDs
     * @return map from entry ID to status label
     */
    public Map<Long, String> findSrsStatusBatch(Collection<Long> entryIds) {
        if (entryIds == null || entryIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> results = new HashMap<>();
        List<Long> list = new ArrayList<>(entryIds);
        long profileId = ProfileContext.currentProfileId();
        for (int start = 0; start < list.size(); start += BATCH_SIZE) {
            List<Long> chunk = list.subList(start, Math.min(list.size(), start + BATCH_SIZE));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            List<Object> params = new ArrayList<>(chunk.size() + 1);
            params.add(profileId);
            params.addAll(chunk);
            jdbcTemplate.query(
                    "SELECT entry_id, "
                            + "MAX(CASE WHEN state = 'review' AND ("
                            + "interval_days >= 14 "
                            + "OR (fsrs_stability IS NULL AND repetitions >= 3) "
                            + "OR (fsrs_stability IS NOT NULL AND fsrs_stability >= 14.0)) THEN 2 "
                            + "WHEN state != 'new' THEN 1 ELSE 0 END) AS status_rank "
                            + "FROM srs_cards WHERE profile_id = ? AND entry_id IN (" + placeholders
                            + ") GROUP BY entry_id",
                    rs -> {
                        long entryId = rs.getLong("entry_id");
                        int rank = rs.getInt("status_rank");
                        String status = rank >= 2 ? "mastered" : (rank == 1 ? "learning" : "unseen");
                        results.put(entryId, status);
                    },
                    params.toArray());
            jdbcTemplate.query(
                    "SELECT entry_id FROM srs_words WHERE profile_id = ? AND marked_known = 1 "
                            + "AND entry_id IN (" + placeholders + ")",
                    rs -> {
                        results.put(rs.getLong("entry_id"), "mastered");
                    },
                    params.toArray());
        }
        return results;
    }

    /**
     * Loads the set of HSK entry IDs for which the active profile has an active non-new SRS card
     * ({@code state != 'new'}) or marked the word as known in {@code srs_words}, so the corpus
     * {@code i+1} feed can distinguish known vs unseen words.
     *
     * @return set of known/enrolled HSK entry IDs
     */
    public Set<Long> findKnownSrsEntryIds() {
        long profileId = ProfileContext.currentProfileId();
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT DISTINCT entry_id FROM srs_cards WHERE profile_id = ? AND state != 'new' "
                        + "UNION "
                        + "SELECT entry_id FROM srs_words WHERE profile_id = ? AND marked_known = 1",
                Long.class,
                profileId,
                profileId);
        return new HashSet<>(ids);
    }

    /**
     * Loads candidate example sentences from {@code example_phrases} for the offline {@code i+1}
     * corpus reading feed, optionally filtered by HSK level.
     *
     * @param level HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param limit maximum candidate phrases to sample
     * @return list of candidate corpus phrases
     */
    public List<CorpusPhraseRow> findCorpusPhrasesForIPlusOne(int level, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, hsk_level, chinese_text, english_translation, tokens_json, audio_clip_key "
                        + "FROM example_phrases "
                        + "WHERE chinese_text IS NOT NULL AND TRIM(chinese_text) != '' "
                        + "AND tokens_json IS NOT NULL AND TRIM(tokens_json) != ''");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY RANDOM() LIMIT ?");
        params.add(Math.max(1, limit));
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new CorpusPhraseRow(
                        rs.getLong("id"),
                        rs.getInt("hsk_level"),
                        rs.getString("chinese_text"),
                        safeString(rs.getString("english_translation")),
                        rs.getString("tokens_json"),
                        rs.getString("audio_clip_key")),
                params.toArray());
    }

    /**
     * Extracts the first semicolon- or slash-delimited gloss from a CC-CEDICT definition string.
     *
     * @param definitions raw CC-CEDICT definitions string
     * @return concise primary definition
     */
    private String extractFirstDefinition(String definitions) {
        if (definitions == null || definitions.isBlank()) {
            return "";
        }
        String trimmed = definitions.trim();
        int semiIdx = trimmed.indexOf(';');
        if (semiIdx > 0) {
            return trimmed.substring(0, semiIdx).trim();
        }
        return trimmed;
    }

    /**
     * Returns a trimmed non-null string.
     *
     * @param value nullable string
     * @return trimmed string or empty
     */
    private String safeString(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * Lightweight HSK lexicon projection held in memory for greedy longest-match segmentation.
     *
     * @param id HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level (1–7)
     * @param primaryPinyin primary tone-marked pinyin
     * @param primaryDefinition primary English definition
     */
    public record HskLexiconEntry(
            long id,
            String simplified,
            int hskLevel,
            String primaryPinyin,
            String primaryDefinition) {
    }

    /**
     * Lightweight CC-CEDICT gloss returned for non-HSK Chinese tokens.
     *
     * @param primaryPinyin tone-marked pinyin
     * @param primaryDefinition concise primary definition
     */
    public record CedictGloss(String primaryPinyin, String primaryDefinition) {
    }

    /**
     * Loads bundled HSK 1–9 lesson grammar note JSON payloads for offline grammar pattern spotting.
     *
     * @return ordered list of lesson grammar projections
     */
    public List<LessonGrammarRow> loadAllLessonGrammarNotes() {
        return jdbcTemplate.query(
                "SELECT id, hsk_level, title, grammar_notes_json "
                        + "FROM lessons WHERE grammar_notes_json IS NOT NULL "
                        + "ORDER BY hsk_level ASC, lesson_number ASC",
                (rs, rowNum) -> new LessonGrammarRow(
                        rs.getLong("id"),
                        rs.getInt("hsk_level"),
                        safeString(rs.getString("title")),
                        safeString(rs.getString("grammar_notes_json"))));
    }

    /**
     * Minimal lesson grammar projection used by the offline grammar spotter.
     *
     * @param lessonId owning lesson primary key
     * @param hskLevel HSK level ({@code 1..7})
     * @param lessonTitle lesson title
     * @param grammarNotesJson raw JSON array of lesson grammar notes
     */
    public record LessonGrammarRow(
            long lessonId,
            int hskLevel,
            String lessonTitle,
            String grammarNotesJson) {
    }

    /**
     * Example corpus sentence row projected for {@code i+1} reading feed matching.
     *
     * @param id phrase primary key
     * @param hskLevel assigned HSK level
     * @param chineseText full Simplified Chinese sentence
     * @param englishTranslation English translation
     * @param tokensJson JSON array of pre-segmented tokens
     * @param audioClipKey optional offline phrase audio clip key
     */
    public record CorpusPhraseRow(
            long id,
            int hskLevel,
            String chineseText,
            String englishTranslation,
            String tokensJson,
            String audioClipKey) {
    }
}
