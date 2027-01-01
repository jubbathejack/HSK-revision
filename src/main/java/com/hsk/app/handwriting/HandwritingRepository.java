package com.hsk.app.handwriting;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentCharacterDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableItemDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingTargetSummary;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingModels.RadicalSummary;
import com.hsk.app.profile.ProfileContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository for loading Hanzi stroke geometry and persisting handwriting practice attempts.
 */
@Repository
public class HandwritingRepository {

    /**
     * Baseline Y offset used by Make Me a Hanzi coordinates before converting to top-down canvas space.
     */
    private static final double MMH_Y_BASELINE = 900.0;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper for decoding JSON stroke and median arrays.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the handwriting repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON object mapper
     */
    public HandwritingRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Lists characters available for handwriting practice, optionally filtered by HSK level.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9 characters)
     * @param limit maximum characters to return
     * @param offset pagination offset
     * @return ordered list of character practice summaries
     */
    public List<HandwritingTargetSummary> listPracticeCharacters(int level, int limit, int offset) {
        return listPracticeCharacters(level, "", "", 0, 0, limit, offset);
    }

    /**
     * Lists characters available for handwriting practice filtered by HSK level, radical,
     * IDS component, and stroke-count bounds.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9 characters)
     * @param radical optional exact Kangxi radical filter
     * @param component optional radical or IDS component filter
     * @param minStrokes optional inclusive minimum stroke count ({@code <= 0} to disable)
     * @param maxStrokes optional inclusive maximum stroke count ({@code <= 0} to disable)
     * @param limit maximum characters to return
     * @param offset pagination offset
     * @return ordered list of character practice summaries
     */
    public List<HandwritingTargetSummary> listPracticeCharacters(
            int level,
            String radical,
            String component,
            int minStrokes,
            int maxStrokes,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT h.char_utf8, h.first_hsk_level, h.stroke_count, h.pinyin_json, h.radical, "
                        + "COUNT(a.id) AS attempt_count, COALESCE(SUM(a.passed), 0) AS pass_count "
                        + "FROM hanzi_characters h "
                        + "LEFT JOIN handwriting_attempts a ON a.char_utf8 = h.char_utf8 AND a.profile_id = ? "
                        + "WHERE h.first_hsk_level IS NOT NULL");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        if (level > 0) {
            sql.append(" AND h.first_hsk_level = ?");
            params.add(level);
        }
        if (radical != null && !radical.isBlank()) {
            sql.append(" AND h.radical = ?");
            params.add(radical.trim());
        }
        if (component != null && !component.isBlank()) {
            String cleanComp = component.trim();
            sql.append(" AND (h.radical = ? OR h.decomposition LIKE ? ESCAPE '\\')");
            params.add(cleanComp);
            params.add("%" + escapeLike(cleanComp) + "%");
        }
        if (minStrokes > 0) {
            sql.append(" AND h.stroke_count >= ?");
            params.add(minStrokes);
        }
        if (maxStrokes > 0) {
            sql.append(" AND h.stroke_count <= ?");
            params.add(maxStrokes);
        }
        sql.append(" GROUP BY h.char_utf8 ORDER BY h.first_hsk_level ASC, h.stroke_count ASC, h.char_utf8 ASC "
                + "LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    List<String> pinyinList = objectMapper.readValue(
                            rs.getString("pinyin_json"), new TypeReference<>() {
                            });
                    String primaryPinyin = pinyinList.isEmpty() ? "" : pinyinList.get(0);
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    return new HandwritingTargetSummary(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            primaryPinyin,
                            rs.getString("radical"),
                            rs.getLong("attempt_count"),
                            rs.getLong("pass_count"));
                },
                params.toArray());
    }

    /**
     * Lists distinct Kangxi radicals represented in HSK 1–9 characters with character counts and
     * stroke-count bounds.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9)
     * @return radicals ordered by descending character frequency
     */
    public List<RadicalSummary> listRadicals(int level) {
        StringBuilder sql = new StringBuilder(
                "SELECT radical, COUNT(*) AS char_count, MIN(stroke_count) AS min_strokes, "
                        + "MAX(stroke_count) AS max_strokes "
                        + "FROM hanzi_characters "
                        + "WHERE first_hsk_level IS NOT NULL AND radical != ''");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND first_hsk_level = ?");
            params.add(level);
        }
        sql.append(" GROUP BY radical ORDER BY char_count DESC, radical ASC");
        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> new RadicalSummary(
                        rs.getString("radical"),
                        rs.getInt("char_count"),
                        rs.getInt("min_strokes"),
                        rs.getInt("max_strokes")),
                params.toArray());
    }

    /**
     * Finds all characters whose radical or IDS decomposition contains the requested component.
     *
     * @param component single radical or component character
     * @param level optional HSK level filter ({@code 0} for all characters including extended)
     * @return matching characters ordered by HSK level and stroke count
     */
    public List<ComponentCharacterDto> findCharactersByComponent(String component, int level) {
        String cleanComp = component == null ? "" : component.trim();
        if (cleanComp.isEmpty()) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT h.char_utf8, h.first_hsk_level, h.stroke_count, h.pinyin_json, "
                        + "h.radical, h.decomposition, "
                        + "(SELECT e.id FROM hsk_entries e WHERE e.simplified = h.char_utf8 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_entry_id, "
                        + "(SELECT r.definition FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.simplified = h.char_utf8 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_definition "
                        + "FROM hanzi_characters h "
                        + "WHERE (h.radical = ? OR h.decomposition LIKE ? ESCAPE '\\')");
        List<Object> params = new ArrayList<>();
        params.add(cleanComp);
        params.add("%" + escapeLike(cleanComp) + "%");
        if (level > 0) {
            sql.append(" AND h.first_hsk_level = ?");
            params.add(level);
        }
        sql.append(" ORDER BY CASE WHEN h.first_hsk_level IS NULL THEN 99 ELSE h.first_hsk_level END ASC, "
                + "h.stroke_count ASC, h.char_utf8 ASC");

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> {
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    long rawEntryId = rs.getLong("primary_entry_id");
                    Long entryId = rs.wasNull() ? null : rawEntryId;
                    List<String> pinyin = objectMapper.readValue(
                            rs.getString("pinyin_json"), new TypeReference<>() {
                            });
                    String primaryPinyin = pinyin.isEmpty() ? "" : pinyin.get(0);
                    String def = rs.getString("primary_definition");
                    return new ComponentCharacterDto(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            primaryPinyin,
                            safeString(rs.getString("radical")),
                            safeString(rs.getString("decomposition")),
                            entryId,
                            def == null ? "" : def);
                },
                params.toArray());
    }

    /**
     * Loads candidate visually related HSK characters sharing the same radical or any extracted
     * IDS structural component.
     *
     * @param excludeChar target character to exclude
     * @param radical target character's radical
     * @param components extracted IDS component characters
     * @param limit maximum candidate rows
     * @return candidate rows as {@link ComponentCharacterDto}
     */
    public List<ComponentCharacterDto> findCharactersByComponentsOrRadical(
            String excludeChar,
            String radical,
            List<String> components,
            int limit) {
        StringBuilder predicates = new StringBuilder();
        List<Object> params = new ArrayList<>();
        if (radical != null && !radical.isBlank()) {
            predicates.append("h.radical = ?");
            params.add(radical.trim());
        }
        if (components != null) {
            for (String comp : components) {
                if (comp == null || comp.isBlank()) {
                    continue;
                }
                if (!predicates.isEmpty()) {
                    predicates.append(" OR ");
                }
                predicates.append("h.decomposition LIKE ? ESCAPE '\\'");
                params.add("%" + escapeLike(comp.trim()) + "%");
            }
        }
        if (predicates.isEmpty()) {
            return List.of();
        }
        String sql = "SELECT h.char_utf8, h.first_hsk_level, h.stroke_count, h.pinyin_json, "
                + "h.radical, h.decomposition, "
                + "(SELECT e.id FROM hsk_entries e WHERE e.simplified = h.char_utf8 "
                + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_entry_id, "
                + "(SELECT r.definition FROM hsk_entries e "
                + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                + "WHERE e.simplified = h.char_utf8 "
                + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_definition "
                + "FROM hanzi_characters h "
                + "WHERE h.char_utf8 != ? AND h.first_hsk_level IS NOT NULL "
                + "AND (" + predicates + ") "
                + "ORDER BY h.first_hsk_level ASC, h.stroke_count ASC LIMIT ?";
        List<Object> finalParams = new ArrayList<>(params.size() + 2);
        finalParams.add(excludeChar);
        finalParams.addAll(params);
        finalParams.add(limit);

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> {
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    long rawEntryId = rs.getLong("primary_entry_id");
                    Long entryId = rs.wasNull() ? null : rawEntryId;
                    List<String> pinyin = objectMapper.readValue(
                            rs.getString("pinyin_json"), new TypeReference<>() {
                            });
                    String primaryPinyin = pinyin.isEmpty() ? "" : pinyin.get(0);
                    String def = rs.getString("primary_definition");
                    return new ComponentCharacterDto(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            primaryPinyin,
                            safeString(rs.getString("radical")),
                            safeString(rs.getString("decomposition")),
                            entryId,
                            def == null ? "" : def);
                },
                finalParams.toArray());
    }

    /**
     * Loads character and HSK entry metadata for an explicit list of characters.
     *
     * @param chars collection of single UTF-8 CJK characters
     * @return list of {@link ComponentCharacterDto} records
     */
    public List<ComponentCharacterDto> findCharactersByCharList(Collection<String> chars) {
        if (chars == null || chars.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(chars.size(), "?"));
        return jdbcTemplate.query(
                "SELECT h.char_utf8, h.first_hsk_level, h.stroke_count, h.pinyin_json, "
                        + "h.radical, h.decomposition, "
                        + "(SELECT e.id FROM hsk_entries e WHERE e.simplified = h.char_utf8 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_entry_id, "
                        + "(SELECT r.definition FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "WHERE e.simplified = h.char_utf8 "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1) AS primary_definition "
                        + "FROM hanzi_characters h WHERE h.char_utf8 IN (" + placeholders + ") "
                        + "ORDER BY CASE WHEN h.first_hsk_level IS NULL THEN 99 ELSE h.first_hsk_level END ASC",
                (rs, rowNum) -> {
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    long rawEntryId = rs.getLong("primary_entry_id");
                    Long entryId = rs.wasNull() ? null : rawEntryId;
                    List<String> pinyin = objectMapper.readValue(
                            rs.getString("pinyin_json"), new TypeReference<>() {
                            });
                    String primaryPinyin = pinyin.isEmpty() ? "" : pinyin.get(0);
                    String def = rs.getString("primary_definition");
                    return new ComponentCharacterDto(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            primaryPinyin,
                            safeString(rs.getString("radical")),
                            safeString(rs.getString("decomposition")),
                            entryId,
                            def == null ? "" : def);
                },
                chars.toArray());
    }

    /**
     * Finds single-character HSK homophones sharing the target character's base toneless pinyin,
     * ranking exact-tone homophones ahead of different-tone homophones.
     *
     * @param character target single UTF-8 CJK character
     * @param fallbackPinyin fallback pinyin list from {@code hanzi_characters}
     * @param limit maximum homophones to return
     * @return list of {@link ConfusableItemDto} homophones
     */
    public List<ConfusableItemDto> findCharacterHomophones(
            String character,
            List<String> fallbackPinyin,
            int limit) {
        List<PinyinTarget> targets = jdbcTemplate.query(
                "SELECT r.pinyin_plain, r.pinyin_numbered FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE e.simplified = ? ORDER BY r.is_primary DESC, e.hsk_level ASC LIMIT 1",
                (rs, rowNum) -> new PinyinTarget(
                        safeString(rs.getString("pinyin_plain")),
                        safeString(rs.getString("pinyin_numbered"))),
                character);

        String plain = targets.isEmpty() ? "" : targets.get(0).plain();
        String numbered = targets.isEmpty() ? "" : targets.get(0).numbered();
        if (plain.isEmpty() && fallbackPinyin != null && !fallbackPinyin.isEmpty()) {
            plain = PinyinNormalizer.toPlainPinyin(fallbackPinyin.get(0));
            numbered = PinyinNormalizer.toNumberedPinyin(fallbackPinyin.get(0));
        }
        if (plain.isEmpty()) {
            return List.of();
        }

        String finalNumbered = numbered;
        Map<String, ConfusableItemDto> deduped = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, r.pinyin_tone, r.pinyin_numbered, r.definition, "
                        + "COALESCE(h.stroke_count, 0) AS stroke_count, "
                        + "COALESCE(h.radical, '') AS radical, "
                        + "COALESCE(h.decomposition, '') AS decomposition "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id AND r.is_primary = 1 "
                        + "LEFT JOIN hanzi_characters h ON h.char_utf8 = e.simplified "
                        + "WHERE LENGTH(e.simplified) = 1 AND e.simplified != ? AND r.pinyin_plain = ? "
                        + "ORDER BY CASE WHEN r.pinyin_numbered = ? THEN 0 ELSE 1 END ASC, "
                        + "e.hsk_level ASC, e.source_order ASC LIMIT ?",
                rs -> {
                    String ch = rs.getString("simplified");
                    if (!deduped.containsKey(ch)) {
                        boolean exactTone = finalNumbered.equalsIgnoreCase(safeString(rs.getString("pinyin_numbered")));
                        deduped.put(ch, new ConfusableItemDto(
                                ch,
                                rs.getLong("id"),
                                rs.getInt("hsk_level"),
                                safeString(rs.getString("pinyin_tone")),
                                safeString(rs.getString("definition")),
                                rs.getInt("stroke_count"),
                                safeString(rs.getString("radical")),
                                safeString(rs.getString("decomposition")),
                                exactTone ? "Same pinyin & tone" : "Same base pinyin"));
                    }
                },
                character,
                plain,
                finalNumbered,
                limit * 2);

        List<ConfusableItemDto> list = new ArrayList<>(deduped.values());
        return list.size() > limit ? List.copyOf(list.subList(0, limit)) : List.copyOf(list);
    }

    /**
     * Escapes SQL LIKE wildcards ({@code \}, {@code %}, {@code _}) for parameterized queries.
     *
     * @param value raw substring
     * @return escaped LIKE pattern literal
     */
    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * Returns a non-null trimmed string.
     *
     * @param value nullable string
     * @return trimmed string or empty
     */
    private String safeString(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * Projection holding normalized plain and tone-numbered pinyin for homophone matching.
     *
     * @param plain toneless searchable pinyin
     * @param numbered tone-numbered pinyin
     */
    private record PinyinTarget(String plain, String numbered) {
    }

    /**
     * Loads stroke geometry and medians (converted to {@code 1024x1024} top-down canvas coordinates)
     * for a single Chinese character.
     *
     * @param character single UTF-8 CJK character
     * @return optional character practice geometry
     */
    public Optional<CharacterPracticeDto> findCharacter(String character) {
        List<CharacterPracticeDto> rows = jdbcTemplate.query(
                "SELECT char_utf8, first_hsk_level, stroke_count, radical, decomposition, "
                        + "pinyin_json, svg_paths_json, medians_json, "
                        + "etymology_type, etymology_hint, etymology_phonetic, etymology_semantic, "
                        + "stroke_matches_json "
                        + "FROM hanzi_characters WHERE char_utf8 = ?",
                (rs, rowNum) -> {
                    int lvl = rs.getInt("first_hsk_level");
                    Integer firstLevel = rs.wasNull() ? null : lvl;
                    List<String> pinyin = objectMapper.readValue(
                            rs.getString("pinyin_json"), new TypeReference<>() {
                            });
                    List<String> svgPaths = objectMapper.readValue(
                            rs.getString("svg_paths_json"), new TypeReference<>() {
                            });
                    List<List<List<Double>>> rawMedians = objectMapper.readValue(
                            rs.getString("medians_json"), new TypeReference<>() {
                            });
                    String etyType = rs.getString("etymology_type");
                    String etyHint = rs.getString("etymology_hint");
                    String etyPhonetic = rs.getString("etymology_phonetic");
                    String etySemantic = rs.getString("etymology_semantic");
                    HandwritingModels.EtymologyDto etymology = hasAnyNonBlank(etyType, etyHint, etyPhonetic, etySemantic)
                            ? new HandwritingModels.EtymologyDto(etyType, etyHint, etyPhonetic, etySemantic)
                            : null;
                    List<Integer> strokeComponents = parseStrokeComponents(rs.getString("stroke_matches_json"));
                    return new CharacterPracticeDto(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            rs.getString("radical"),
                            rs.getString("decomposition"),
                            pinyin,
                            svgPaths,
                            convertMediansToCanvasSpace(rawMedians),
                            null,
                            etymology,
                            strokeComponents);
                },
                character);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        CharacterPracticeDto base = rows.get(0);
        String audioClipKey = findPrimaryAudioClipKey(base.character());
        return Optional.of(new CharacterPracticeDto(
                base.character(),
                base.firstHskLevel(),
                base.strokeCount(),
                base.radical(),
                base.decomposition(),
                base.pinyin(),
                base.svgPaths(),
                base.medians(),
                audioClipKey,
                base.etymology(),
                base.strokeComponents()));
    }

    /**
     * Checks whether at least one string argument is non-null and non-blank.
     *
     * @param values candidate string values
     * @return {@code true} if any value contains non-whitespace text
     */
    private boolean hasAnyNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Parses Make Me a Hanzi {@code stroke_matches_json} into a flat list of top-level component
     * indices per stroke ({@code -1} when unmatched or absent).
     *
     * @param matchesJson raw JSON array of per-stroke IDS path arrays
     * @return immutable list of top-level component indices
     */
    private List<Integer> parseStrokeComponents(String matchesJson) {
        if (matchesJson == null || matchesJson.isBlank()) {
            return List.of();
        }
        List<List<Integer>> raw = objectMapper.readValue(matchesJson, new TypeReference<>() {
        });
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Integer> components = new ArrayList<>(raw.size());
        for (List<Integer> path : raw) {
            if (path != null && !path.isEmpty() && path.get(0) != null) {
                components.add(path.get(0));
            } else {
                components.add(-1);
            }
        }
        return List.copyOf(components);
    }

    /**
     * Records a handwriting evaluation attempt in SQLite without per-stroke failure indices.
     *
     * @param character target character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param expectedStrokes expected stroke count
     * @param actualStrokes submitted stroke count
     * @param orderMatched whether strict stroke order matched
     * @param score overall similarity score
     * @param passed whether the attempt passed
     */
    public void recordAttempt(
            String character,
            String mode,
            int expectedStrokes,
            int actualStrokes,
            boolean orderMatched,
            double score,
            boolean passed) {
        recordAttempt(character, mode, expectedStrokes, actualStrokes, orderMatched, score, passed, List.of());
    }

    /**
     * Records a handwriting evaluation attempt in SQLite alongside optional failed zero-based
     * stroke indices for weakness diagnostics.
     *
     * @param character target character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param expectedStrokes expected stroke count
     * @param actualStrokes submitted stroke count
     * @param orderMatched whether strict stroke order matched
     * @param score overall similarity score
     * @param passed whether the attempt passed
     * @param failedStrokeIndices zero-based stroke indices missed during this attempt
     */
    public void recordAttempt(
            String character,
            String mode,
            int expectedStrokes,
            int actualStrokes,
            boolean orderMatched,
            double score,
            boolean passed,
            List<Integer> failedStrokeIndices) {
        String failedJson = null;
        if (failedStrokeIndices != null && !failedStrokeIndices.isEmpty()) {
            TreeSet<Integer> normalized = new TreeSet<>();
            for (Integer idx : failedStrokeIndices) {
                if (idx != null && idx >= 0 && idx < 64) {
                    normalized.add(idx);
                }
            }
            if (!normalized.isEmpty()) {
                failedJson = objectMapper.writeValueAsString(List.copyOf(normalized));
            }
        }
        jdbcTemplate.update(
                "INSERT INTO handwriting_attempts "
                        + "(profile_id, char_utf8, mode, stroke_count_expected, stroke_count_actual, "
                        + "order_matched, score, passed, attempted_at, failed_stroke_indices_json) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ProfileContext.currentProfileId(),
                character,
                mode,
                expectedStrokes,
                actualStrokes,
                orderMatched ? 1 : 0,
                score,
                passed ? 1 : 0,
                Instant.now().toString(),
                failedJson);
    }

    /**
     * Finds the active profile's historically stubborn stroke indices for a character across its
     * most recent 25 attempts containing failure diagnostics. Returns indices missed at least
     * twice, ordered by frequency descending (tie-break index ascending), capped at 5 entries.
     *
     * @param character single UTF-8 CJK character
     * @return immutable list of weak zero-based stroke indices
     */
    public List<Integer> findWeakStrokeIndices(String character) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT failed_stroke_indices_json FROM handwriting_attempts "
                        + "WHERE profile_id = ? AND char_utf8 = ? "
                        + "AND failed_stroke_indices_json IS NOT NULL "
                        + "ORDER BY id DESC LIMIT 25",
                String.class,
                ProfileContext.currentProfileId(),
                character);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Integer, Integer> counts = new HashMap<>();
        for (String json : rows) {
            if (json == null || json.isBlank()) {
                continue;
            }
            try {
                List<Integer> indices = objectMapper.readValue(json, new TypeReference<>() {
                });
                if (indices == null) {
                    continue;
                }
                TreeSet<Integer> uniquePerAttempt = new TreeSet<>();
                for (Integer idx : indices) {
                    if (idx != null && idx >= 0 && idx < 64) {
                        uniquePerAttempt.add(idx);
                    }
                }
                for (Integer idx : uniquePerAttempt) {
                    counts.merge(idx, 1, Integer::sum);
                }
            } catch (RuntimeException ignored) {
                // Skip malformed legacy payloads defensively.
            }
        }
        return counts.entrySet().stream()
                .filter(entry -> entry.getValue() >= 2)
                .sorted(Comparator.<Map.Entry<Integer, Integer>>comparingInt(Map.Entry::getValue)
                        .reversed()
                        .thenComparingInt(Map.Entry::getKey))
                .limit(5)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Resolves the primary offline audio clip key for a single-character HSK entry if available.
     *
     * @param character single UTF-8 CJK character
     * @return primary audio clip key, or {@code null} if not found
     */
    private String findPrimaryAudioClipKey(String character) {
        List<String> keys = jdbcTemplate.queryForList(
                "SELECT r.audio_clip_key FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE e.simplified = ? AND r.audio_clip_key IS NOT NULL "
                        + "ORDER BY r.is_primary DESC, e.hsk_level ASC LIMIT 1",
                String.class,
                character);
        return keys.isEmpty() ? null : keys.get(0);
    }

    /**
     * Converts Make Me a Hanzi Y-up medians into {@code 1024x1024} top-down canvas coordinates
     * using {@code canvasY = 900 - mmhY}.
     *
     * @param rawMedians nested list of {@code [x, y]} points in Make Me a Hanzi space
     * @return normalized stroke medians in top-down canvas coordinates
     */
    private List<List<PointDto>> convertMediansToCanvasSpace(List<List<List<Double>>> rawMedians) {
        List<List<PointDto>> converted = new ArrayList<>(rawMedians.size());
        for (List<List<Double>> stroke : rawMedians) {
            List<PointDto> points = new ArrayList<>(stroke.size());
            for (List<Double> pt : stroke) {
                double x = pt.get(0);
                double y = MMH_Y_BASELINE - pt.get(1);
                points.add(new PointDto(x, y));
            }
            converted.add(points);
        }
        return converted;
    }
}
