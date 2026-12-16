package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import com.hsk.app.audio.AudioModels.AudioLevelCoverage;
import com.hsk.app.audio.AudioModels.AudioStatusResponse;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository managing {@code audio_clips} metadata and links from HSK readings and example phrases.
 */
@Repository
public class AudioRepository {

    /**
     * JDBC batch chunk size for inserting manifest rows and updating links.
     */
    private static final int BATCH_SIZE = 1000;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the audio repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public AudioRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Counts all indexed rows in {@code audio_clips}.
     *
     * @return total clip count
     */
    public long countClips() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audio_clips", Long.class);
        return count == null ? 0L : count;
    }

    /**
     * Loads a map from {@code clip_key} to its metadata fingerprint so incremental upgrades
     * (such as sample-rate bumps or newly added slow clips) are detected even when clip count is unchanged.
     *
     * @return map of {@code clip_key} to fingerprint string
     */
    public Map<String, String> findClipFingerprints() {
        Map<String, String> fingerprints = new HashMap<>();
        jdbcTemplate.query(
                "SELECT clip_key, file_path, sha256, slow_file_path, slow_sha256, sample_rate_hz FROM audio_clips",
                rs -> {
                    String clipKey = rs.getString("clip_key");
                    String fp = buildFingerprint(
                            rs.getString("file_path"),
                            rs.getString("sha256"),
                            rs.getString("slow_file_path"),
                            rs.getString("slow_sha256"),
                            getNullableInt(rs, "sample_rate_hz"));
                    fingerprints.put(clipKey, fp);
                });
        return fingerprints;
    }

    /**
     * Computes a stable metadata fingerprint for an {@link AudioClipRecord} matching {@link #findClipFingerprints()}.
     *
     * @param item audio clip record
     * @return fingerprint string
     */
    public static String fingerprint(AudioClipRecord item) {
        if (item == null) {
            return "";
        }
        return buildFingerprint(
                item.filePath(),
                item.sha256(),
                item.slowFilePath(),
                item.slowSha256(),
                item.sampleRateHz());
    }

    /**
     * Looks up a single audio clip record by its deterministic clip key.
     *
     * @param clipKey clip identifier
     * @return optional clip metadata
     */
    public Optional<AudioClipRecord> findByClipKey(String clipKey) {
        List<AudioClipRecord> rows = jdbcTemplate.query(
                "SELECT clip_key, target_type, chinese_text, pinyin_numbered, file_path, "
                        + "mime_type, duration_ms, source, sha256, slow_file_path, slow_duration_ms, "
                        + "slow_sha256, sample_rate_hz FROM audio_clips WHERE clip_key = ?",
                (rs, rowNum) -> new AudioClipRecord(
                        rs.getString("clip_key"),
                        rs.getString("target_type"),
                        rs.getString("chinese_text"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("file_path"),
                        rs.getString("mime_type"),
                        rs.getInt("duration_ms"),
                        rs.getString("source"),
                        rs.getString("sha256"),
                        rs.getString("slow_file_path"),
                        getNullableInt(rs, "slow_duration_ms"),
                        rs.getString("slow_sha256"),
                        getNullableInt(rs, "sample_rate_hz")),
                clipKey);
        return rows.stream().findFirst();
    }

    /**
     * Filters a collection of candidate clip keys down to those actually present in {@code audio_clips}.
     *
     * @param candidateKeys candidate clip keys to verify
     * @return set of existing clip keys
     */
    public Set<String> findExistingClipKeys(Collection<String> candidateKeys) {
        if (candidateKeys == null || candidateKeys.isEmpty()) {
            return Set.of();
        }
        List<String> distinct = new ArrayList<>(new LinkedHashSet<>(candidateKeys));
        Set<String> found = new LinkedHashSet<>();
        for (int start = 0; start < distinct.size(); start += BATCH_SIZE) {
            List<String> chunk = distinct.subList(start, Math.min(distinct.size(), start + BATCH_SIZE));
            String placeholders = String.join(",", Collections.nCopies(chunk.size(), "?"));
            jdbcTemplate.query(
                    "SELECT clip_key FROM audio_clips WHERE clip_key IN (" + placeholders + ")",
                    rs -> {
                        found.add(rs.getString("clip_key"));
                    },
                    chunk.toArray());
        }
        return found;
    }

    /**
     * Inserts or updates audio clip metadata rows in batches.
     *
     * @param clips clip records loaded from {@code audio-manifest.json}
     */
    public void upsertClipsBatch(List<AudioClipRecord> clips) {
        if (clips == null || clips.isEmpty()) {
            return;
        }
        String sql = "INSERT INTO audio_clips "
                + "(clip_key, target_type, chinese_text, pinyin_numbered, file_path, mime_type, "
                + "duration_ms, source, sha256, slow_file_path, slow_duration_ms, slow_sha256, sample_rate_hz) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(clip_key) DO UPDATE SET "
                + "target_type = excluded.target_type, "
                + "chinese_text = excluded.chinese_text, "
                + "pinyin_numbered = excluded.pinyin_numbered, "
                + "file_path = excluded.file_path, "
                + "mime_type = excluded.mime_type, "
                + "duration_ms = excluded.duration_ms, "
                + "source = excluded.source, "
                + "sha256 = excluded.sha256, "
                + "slow_file_path = excluded.slow_file_path, "
                + "slow_duration_ms = excluded.slow_duration_ms, "
                + "slow_sha256 = excluded.slow_sha256, "
                + "sample_rate_hz = excluded.sample_rate_hz";

        for (int start = 0; start < clips.size(); start += BATCH_SIZE) {
            List<AudioClipRecord> chunk = clips.subList(start, Math.min(clips.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(sql, new BatchPreparedStatementSetter() {
                @Override
                public void setValues(PreparedStatement ps, int i) throws SQLException {
                    AudioClipRecord item = chunk.get(i);
                    ps.setString(1, item.clipKey());
                    ps.setString(2, item.targetType());
                    ps.setString(3, item.chineseText());
                    ps.setString(4, item.pinyinNumbered());
                    ps.setString(5, item.filePath());
                    ps.setString(6, item.mimeType());
                    ps.setInt(7, item.durationMs());
                    ps.setString(8, item.source());
                    ps.setString(9, item.sha256());
                    if (item.slowFilePath() == null) {
                        ps.setNull(10, Types.VARCHAR);
                    } else {
                        ps.setString(10, item.slowFilePath());
                    }
                    if (item.slowDurationMs() == null) {
                        ps.setNull(11, Types.INTEGER);
                    } else {
                        ps.setInt(11, item.slowDurationMs());
                    }
                    if (item.slowSha256() == null) {
                        ps.setNull(12, Types.VARCHAR);
                    } else {
                        ps.setString(12, item.slowSha256());
                    }
                    if (item.sampleRateHz() == null) {
                        ps.setNull(13, Types.INTEGER);
                    } else {
                        ps.setInt(13, item.sampleRateHz());
                    }
                }

                @Override
                public int getBatchSize() {
                    return chunk.size();
                }
            });
        }
    }

    /**
     * Links unlinked {@code hsk_entry_readings} rows to matching {@code audio_clips} records.
     *
     * @return number of updated reading rows
     */
    public int linkReadingsToAudio() {
        List<ReadingLinkRow> rows = jdbcTemplate.query(
                "SELECT r.id, e.simplified, r.pinyin_numbered "
                        + "FROM hsk_entry_readings r "
                        + "INNER JOIN hsk_entries e ON e.id = r.entry_id "
                        + "WHERE r.audio_clip_key IS NULL",
                (rs, rowNum) -> new ReadingLinkRow(
                        rs.getLong("id"),
                        AudioKeyGenerator.forReading(
                                rs.getString("simplified"),
                                rs.getString("pinyin_numbered"))));
        if (rows.isEmpty()) {
            return 0;
        }
        Set<String> existingKeys = findExistingClipKeys(rows.stream().map(ReadingLinkRow::clipKey).toList());
        List<ReadingLinkRow> toUpdate = rows.stream()
                .filter(r -> existingKeys.contains(r.clipKey()))
                .toList();
        if (toUpdate.isEmpty()) {
            return 0;
        }
        for (int start = 0; start < toUpdate.size(); start += BATCH_SIZE) {
            List<ReadingLinkRow> chunk = toUpdate.subList(start, Math.min(toUpdate.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "UPDATE hsk_entry_readings SET audio_clip_key = ? WHERE id = ?",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ReadingLinkRow row = chunk.get(i);
                            ps.setString(1, row.clipKey());
                            ps.setLong(2, row.id());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
        return toUpdate.size();
    }

    /**
     * Links unlinked {@code example_phrases} rows to matching {@code audio_clips} records.
     *
     * @return number of updated phrase rows
     */
    public int linkPhrasesToAudio() {
        List<PhraseLinkRow> rows = jdbcTemplate.query(
                "SELECT id, chinese_text FROM example_phrases WHERE audio_clip_key IS NULL",
                (rs, rowNum) -> new PhraseLinkRow(
                        rs.getLong("id"),
                        AudioKeyGenerator.forPhrase(rs.getString("chinese_text"))));
        if (rows.isEmpty()) {
            return 0;
        }
        Set<String> existingKeys = findExistingClipKeys(rows.stream().map(PhraseLinkRow::clipKey).toList());
        List<PhraseLinkRow> toUpdate = rows.stream()
                .filter(r -> existingKeys.contains(r.clipKey()))
                .toList();
        if (toUpdate.isEmpty()) {
            return 0;
        }
        for (int start = 0; start < toUpdate.size(); start += BATCH_SIZE) {
            List<PhraseLinkRow> chunk = toUpdate.subList(start, Math.min(toUpdate.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "UPDATE example_phrases SET audio_clip_key = ? WHERE id = ?",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            PhraseLinkRow row = chunk.get(i);
                            ps.setString(1, row.clipKey());
                            ps.setLong(2, row.id());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
        return toUpdate.size();
    }

    /**
     * Aggregates counts of indexed audio clips grouped by target type and per-HSK-level coverage.
     *
     * @param enabled whether audio serving is currently enabled
     * @return status summary response
     */
    public AudioStatusResponse loadStatus(boolean enabled) {
        long[] counts = new long[5];
        int[] maxSampleRate = new int[1];
        jdbcTemplate.query(
                "SELECT target_type, COUNT(*) AS cnt, "
                        + "SUM(CASE WHEN slow_file_path IS NOT NULL AND slow_file_path != '' THEN 1 ELSE 0 END) AS slow_cnt, "
                        + "MAX(sample_rate_hz) AS max_sr "
                        + "FROM audio_clips GROUP BY target_type",
                rs -> {
                    String type = rs.getString("target_type");
                    long cnt = rs.getLong("cnt");
                    long slowCnt = rs.getLong("slow_cnt");
                    Integer sr = getNullableInt(rs, "max_sr");
                    counts[0] += cnt;
                    counts[4] += slowCnt;
                    if (sr != null && sr > maxSampleRate[0]) {
                        maxSampleRate[0] = sr;
                    }
                    if ("reading".equals(type)) {
                        counts[1] = cnt;
                    } else if ("phrase".equals(type)) {
                        counts[2] = cnt;
                    } else if ("grammar_example".equals(type)) {
                        counts[3] = cnt;
                    }
                });

        Map<Integer, LevelCoverageAccumulator> byLevel = new TreeMap<>();
        jdbcTemplate.query(
                "SELECT e.hsk_level, "
                        + "COUNT(r.id) AS total_readings, "
                        + "SUM(CASE WHEN r.audio_clip_key IS NOT NULL THEN 1 ELSE 0 END) AS covered_readings, "
                        + "SUM(CASE WHEN c.slow_file_path IS NOT NULL AND c.slow_file_path != '' THEN 1 ELSE 0 END) AS slow_readings "
                        + "FROM hsk_entries e "
                        + "INNER JOIN hsk_entry_readings r ON r.entry_id = e.id "
                        + "LEFT JOIN audio_clips c ON c.clip_key = r.audio_clip_key "
                        + "GROUP BY e.hsk_level "
                        + "ORDER BY e.hsk_level",
                rs -> {
                    int lvl = rs.getInt("hsk_level");
                    LevelCoverageAccumulator acc = byLevel.computeIfAbsent(lvl, k -> new LevelCoverageAccumulator());
                    acc.totalReadings = rs.getLong("total_readings");
                    acc.coveredReadings = rs.getLong("covered_readings");
                    acc.slowReadings = rs.getLong("slow_readings");
                });

        jdbcTemplate.query(
                "SELECT p.hsk_level, "
                        + "COUNT(p.id) AS total_phrases, "
                        + "SUM(CASE WHEN p.audio_clip_key IS NOT NULL THEN 1 ELSE 0 END) AS covered_phrases, "
                        + "SUM(CASE WHEN c.slow_file_path IS NOT NULL AND c.slow_file_path != '' THEN 1 ELSE 0 END) AS slow_phrases "
                        + "FROM example_phrases p "
                        + "LEFT JOIN audio_clips c ON c.clip_key = p.audio_clip_key "
                        + "GROUP BY p.hsk_level "
                        + "ORDER BY p.hsk_level",
                rs -> {
                    int lvl = rs.getInt("hsk_level");
                    LevelCoverageAccumulator acc = byLevel.computeIfAbsent(lvl, k -> new LevelCoverageAccumulator());
                    acc.totalPhrases = rs.getLong("total_phrases");
                    acc.coveredPhrases = rs.getLong("covered_phrases");
                    acc.slowPhrases = rs.getLong("slow_phrases");
                });

        List<AudioLevelCoverage> coverageByLevel = new ArrayList<>(byLevel.size());
        for (Map.Entry<Integer, LevelCoverageAccumulator> entry : byLevel.entrySet()) {
            LevelCoverageAccumulator acc = entry.getValue();
            coverageByLevel.add(new AudioLevelCoverage(
                    entry.getKey(),
                    acc.totalReadings,
                    acc.coveredReadings,
                    acc.slowReadings,
                    acc.totalPhrases,
                    acc.coveredPhrases,
                    acc.slowPhrases));
        }

        return new AudioStatusResponse(
                enabled,
                counts[0],
                counts[1],
                counts[2],
                counts[3],
                counts[4],
                maxSampleRate[0] > 0 ? maxSampleRate[0] : null,
                coverageByLevel);
    }

    /**
     * Reads a nullable integer column from a JDBC {@link ResultSet}.
     *
     * @param rs active result set row
     * @param column column name
     * @return integer value or {@code null}
     * @throws SQLException if column reading fails
     */
    private static Integer getNullableInt(ResultSet rs, String column) throws SQLException {
        Object val = rs.getObject(column);
        return val == null ? null : ((Number) val).intValue();
    }

    /**
     * Formats a canonical fingerprint string from clip path, hash, slow clip metadata, and sample rate.
     *
     * @param filePath normal-speed relative path
     * @param sha256 normal-speed SHA-256 digest
     * @param slowFilePath slow-speed relative path
     * @param slowSha256 slow-speed SHA-256 digest
     * @param sampleRateHz sample rate in Hz
     * @return pipe-delimited fingerprint string
     */
    private static String buildFingerprint(
            String filePath,
            String sha256,
            String slowFilePath,
            String slowSha256,
            Integer sampleRateHz) {
        return safeStr(filePath)
                + "|" + safeStr(sha256)
                + "|" + safeStr(slowFilePath)
                + "|" + safeStr(slowSha256)
                + "|" + (sampleRateHz == null ? "" : sampleRateHz);
    }

    /**
     * Converts {@code null} strings to empty strings for fingerprint concatenation.
     *
     * @param value nullable string
     * @return non-null string
     */
    private static String safeStr(String value) {
        return value == null ? "" : value;
    }

    /**
     * Pending link pair between an {@code hsk_entry_readings} row ID and its deterministic clip key.
     *
     * @param id reading row ID
     * @param clipKey deterministic reading clip key
     */
    private record ReadingLinkRow(long id, String clipKey) {
    }

    /**
     * Pending link pair between an {@code example_phrases} row ID and its deterministic clip key.
     *
     * @param id phrase row ID
     * @param clipKey deterministic phrase clip key
     */
    private record PhraseLinkRow(long id, String clipKey) {
    }

    /**
     * Mutable per-level accumulator merging reading and phrase audio coverage queries.
     */
    private static final class LevelCoverageAccumulator {

        /**
         * Total vocabulary reading rows for the level.
         */
        private long totalReadings;

        /**
         * Vocabulary reading rows linked to an audio clip.
         */
        private long coveredReadings;

        /**
         * Vocabulary reading rows whose linked clip has native slow audio.
         */
        private long slowReadings;

        /**
         * Total example phrase rows for the level.
         */
        private long totalPhrases;

        /**
         * Example phrase rows linked to an audio clip.
         */
        private long coveredPhrases;

        /**
         * Example phrase rows whose linked clip has native slow audio.
         */
        private long slowPhrases;

        /**
         * Constructs an empty accumulator.
         */
        private LevelCoverageAccumulator() {
            // Zero-initialized counts.
        }
    }
}
