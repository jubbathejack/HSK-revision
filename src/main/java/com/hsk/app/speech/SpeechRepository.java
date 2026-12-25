package com.hsk.app.speech;

import com.hsk.app.profile.ProfileContext;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository supporting offline Mandarin pinyin resolution for recognized speech and
 * persistence of {@code speech_attempts} evaluation history.
 */
@Repository
public class SpeechRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper for decoding {@code hanzi_characters.pinyin_json}.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the speech repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON mapper
     */
    public SpeechRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Looks up the primary tone-numbered pinyin for a simplified Chinese word across HSK entries
     * first, falling back to CC-CEDICT.
     *
     * @param simplified simplified Chinese word
     * @return optional tone-numbered pinyin string
     */
    public Optional<String> findWordPinyinNumbered(String simplified) {
        List<String> hsk = jdbcTemplate.queryForList(
                "SELECT r.pinyin_numbered FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "WHERE e.simplified = ? "
                        + "ORDER BY r.is_primary DESC, e.hsk_level ASC LIMIT 1",
                String.class,
                simplified);
        if (!hsk.isEmpty()) {
            return Optional.of(hsk.get(0));
        }

        List<String> cedict = jdbcTemplate.queryForList(
                "SELECT pinyin_numbered FROM cedict_entries WHERE simplified = ? LIMIT 1",
                String.class,
                simplified);
        return cedict.stream().findFirst();
    }

    /**
     * Looks up a single CJK character's primary pinyin from {@code hanzi_characters} when it is not
     * covered by HSK or CC-CEDICT word lookups.
     *
     * @param ch single UTF-8 CJK character
     * @return optional primary pinyin reading
     */
    public Optional<String> findCharPinyin(String ch) {
        List<String> jsonList = jdbcTemplate.queryForList(
                "SELECT pinyin_json FROM hanzi_characters WHERE char_utf8 = ?",
                String.class,
                ch);
        if (jsonList.isEmpty()) {
            return Optional.empty();
        }
        List<String> readings = objectMapper.readValue(jsonList.get(0), new TypeReference<>() {
        });
        return readings.isEmpty() ? Optional.empty() : Optional.of(readings.get(0));
    }

    /**
     * Looks up the primary tone-marked pinyin for an HSK entry ID when the client omits
     * {@code expectedPinyin}.
     *
     * @param entryId HSK entry primary key
     * @return optional primary tone-marked pinyin
     */
    public Optional<String> findEntryPrimaryPinyinTone(long entryId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT pinyin_tone FROM hsk_entry_readings WHERE entry_id = ? "
                        + "ORDER BY is_primary DESC, id ASC LIMIT 1",
                String.class,
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Loads recent serialized {@code syllable_details_json} payloads from {@code speech_attempts}
     * for 4×4 tone-pair and sandhi mastery aggregation.
     *
     * @param limit maximum attempt rows to inspect
     * @return list of raw JSON strings ordered most recent first
     */
    public List<String> findAllSyllableDetailsJson(int limit) {
        return jdbcTemplate.queryForList(
                "SELECT syllable_details_json FROM speech_attempts WHERE profile_id = ? "
                        + "ORDER BY id DESC LIMIT ?",
                String.class,
                ProfileContext.currentProfileId(),
                Math.max(1, limit));
    }

    /**
     * Persists a graded pronunciation evaluation attempt in {@code speech_attempts} and returns its
     * generated primary key.
     *
     * @param targetType target context ({@code entry}, {@code phrase}, {@code lesson_phrase}, or {@code quiz})
     * @param entryId optional HSK entry ID
     * @param phraseId optional example phrase ID
     * @param expectedText expected Chinese text
     * @param expectedPinyin canonical expected pinyin
     * @param recognizedText recognized Chinese text
     * @param recognizedPinyin recognized pinyin
     * @param overallScore composite overall score
     * @param segmentalScore initial/final score
     * @param toneScore tone contour score
     * @param passed whether attempt passed
     * @param syllableDetailsJson serialized syllable breakdown JSON
     * @param attemptedAt UTC attempt timestamp
     * @return generated {@code speech_attempts.id}
     */
    public long saveAttempt(
            String targetType,
            Long entryId,
            Long phraseId,
            String expectedText,
            String expectedPinyin,
            String recognizedText,
            String recognizedPinyin,
            double overallScore,
            double segmentalScore,
            double toneScore,
            boolean passed,
            String syllableDetailsJson,
            Instant attemptedAt) {
        long profileId = ProfileContext.currentProfileId();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO speech_attempts "
                            + "(profile_id, target_type, entry_id, phrase_id, expected_text, expected_pinyin, "
                            + "recognized_text, recognized_pinyin, overall_score, segmental_score, "
                            + "tone_score, passed, syllable_details_json, attempted_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setString(2, targetType);
            if (entryId == null) {
                ps.setNull(3, java.sql.Types.INTEGER);
            } else {
                ps.setLong(3, entryId);
            }
            if (phraseId == null) {
                ps.setNull(4, java.sql.Types.INTEGER);
            } else {
                ps.setLong(4, phraseId);
            }
            ps.setString(5, expectedText);
            ps.setString(6, expectedPinyin);
            ps.setString(7, recognizedText);
            ps.setString(8, recognizedPinyin);
            ps.setDouble(9, overallScore);
            ps.setDouble(10, segmentalScore);
            ps.setDouble(11, toneScore);
            ps.setInt(12, passed ? 1 : 0);
            ps.setString(13, syllableDetailsJson);
            ps.setString(14, attemptedAt.toString());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    /**
     * Looks up a persisted speech evaluation attempt by ID for server-side quiz verification.
     *
     * @param attemptId persisted {@code speech_attempts.id}
     * @return summary record if found
     */
    public Optional<SpeechAttemptSummary> findAttemptSummary(long attemptId) {
        if (attemptId <= 0) {
            return Optional.empty();
        }
        List<SpeechAttemptSummary> rows = jdbcTemplate.query("""
                SELECT id, entry_id, expected_text, recognized_text,
                       overall_score, segmental_score, tone_score, passed, attempted_at
                FROM speech_attempts
                WHERE id = ? AND profile_id = ?
                """, (rs, rowNum) -> {
            long rawEntryId = rs.getLong("entry_id");
            Long entryId = rs.wasNull() ? null : rawEntryId;
            return new SpeechAttemptSummary(
                    rs.getLong("id"),
                    entryId,
                    rs.getString("expected_text"),
                    rs.getString("recognized_text"),
                    rs.getDouble("overall_score"),
                    rs.getDouble("segmental_score"),
                    rs.getDouble("tone_score"),
                    rs.getInt("passed") != 0,
                    rs.getString("attempted_at")
            );
        }, attemptId, ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Compact summary of a persisted {@code speech_attempts} row.
     *
     * @param id             row primary key
     * @param entryId        optional linked {@code hsk_entries.id}
     * @param expectedText   expected Chinese text evaluated
     * @param recognizedText recognized ASR transcript
     * @param overallScore   combined pronunciation score (0–1)
     * @param segmentalScore segmental pinyin accuracy score (0–1)
     * @param toneScore      tone accuracy score (0–1)
     * @param passed         whether evaluation passed threshold
     * @param attemptedAt    optional ISO-8601 attempt timestamp
     */
    public record SpeechAttemptSummary(
            long id,
            Long entryId,
            String expectedText,
            String recognizedText,
            double overallScore,
            double segmentalScore,
            double toneScore,
            boolean passed,
            String attemptedAt
    ) {

        /**
         * Backward-compatible constructor omitting {@code attemptedAt}.
         *
         * @param id             row primary key
         * @param entryId        optional linked {@code hsk_entries.id}
         * @param expectedText   expected Chinese text evaluated
         * @param recognizedText recognized ASR transcript
         * @param overallScore   combined pronunciation score (0–1)
         * @param segmentalScore segmental pinyin accuracy score (0–1)
         * @param toneScore      tone accuracy score (0–1)
         * @param passed         whether evaluation passed threshold
         */
        public SpeechAttemptSummary(
                long id,
                Long entryId,
                String expectedText,
                String recognizedText,
                double overallScore,
                double segmentalScore,
                double toneScore,
                boolean passed) {
            this(id, entryId, expectedText, recognizedText, overallScore, segmentalScore, toneScore, passed, null);
        }
    }
}
