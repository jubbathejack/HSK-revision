package com.hsk.app.handwriting;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingTargetSummary;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
        StringBuilder sql = new StringBuilder(
                "SELECT h.char_utf8, h.first_hsk_level, h.stroke_count, h.pinyin_json, h.radical, "
                        + "COUNT(a.id) AS attempt_count, COALESCE(SUM(a.passed), 0) AS pass_count "
                        + "FROM hanzi_characters h "
                        + "LEFT JOIN handwriting_attempts a ON a.char_utf8 = h.char_utf8 "
                        + "WHERE h.first_hsk_level IS NOT NULL");
        List<Object> params = new ArrayList<>();
        if (level > 0) {
            sql.append(" AND h.first_hsk_level = ?");
            params.add(level);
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
     * Loads stroke geometry and medians (converted to {@code 1024x1024} top-down canvas coordinates)
     * for a single Chinese character.
     *
     * @param character single UTF-8 CJK character
     * @return optional character practice geometry
     */
    public Optional<CharacterPracticeDto> findCharacter(String character) {
        List<CharacterPracticeDto> rows = jdbcTemplate.query(
                "SELECT char_utf8, first_hsk_level, stroke_count, radical, decomposition, "
                        + "pinyin_json, svg_paths_json, medians_json "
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
                    return new CharacterPracticeDto(
                            rs.getString("char_utf8"),
                            firstLevel,
                            rs.getInt("stroke_count"),
                            rs.getString("radical"),
                            rs.getString("decomposition"),
                            pinyin,
                            svgPaths,
                            convertMediansToCanvasSpace(rawMedians),
                            null);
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
                audioClipKey));
    }

    /**
     * Records a handwriting evaluation attempt in SQLite.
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
        jdbcTemplate.update(
                "INSERT INTO handwriting_attempts "
                        + "(char_utf8, mode, stroke_count_expected, stroke_count_actual, "
                        + "order_matched, score, passed, attempted_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                character,
                mode,
                expectedStrokes,
                actualStrokes,
                orderMatched ? 1 : 0,
                score,
                passed ? 1 : 0,
                Instant.now().toString());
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
