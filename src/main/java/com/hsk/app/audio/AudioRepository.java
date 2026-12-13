package com.hsk.app.audio;

import com.hsk.app.audio.AudioModels.AudioClipRecord;
import com.hsk.app.audio.AudioModels.AudioStatusResponse;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
     * Looks up a single audio clip record by its deterministic clip key.
     *
     * @param clipKey clip identifier
     * @return optional clip metadata
     */
    public Optional<AudioClipRecord> findByClipKey(String clipKey) {
        List<AudioClipRecord> rows = jdbcTemplate.query(
                "SELECT clip_key, target_type, chinese_text, pinyin_numbered, file_path, "
                        + "mime_type, duration_ms, source, sha256 FROM audio_clips WHERE clip_key = ?",
                (rs, rowNum) -> new AudioClipRecord(
                        rs.getString("clip_key"),
                        rs.getString("target_type"),
                        rs.getString("chinese_text"),
                        rs.getString("pinyin_numbered"),
                        rs.getString("file_path"),
                        rs.getString("mime_type"),
                        rs.getInt("duration_ms"),
                        rs.getString("source"),
                        rs.getString("sha256")),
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
                + "(clip_key, target_type, chinese_text, pinyin_numbered, file_path, mime_type, duration_ms, source, sha256) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(clip_key) DO UPDATE SET "
                + "target_type = excluded.target_type, "
                + "chinese_text = excluded.chinese_text, "
                + "pinyin_numbered = excluded.pinyin_numbered, "
                + "file_path = excluded.file_path, "
                + "mime_type = excluded.mime_type, "
                + "duration_ms = excluded.duration_ms, "
                + "source = excluded.source, "
                + "sha256 = excluded.sha256";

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
     * Aggregates counts of indexed audio clips grouped by target type.
     *
     * @param enabled whether audio serving is currently enabled
     * @return status summary response
     */
    public AudioStatusResponse loadStatus(boolean enabled) {
        long[] counts = new long[4];
        jdbcTemplate.query(
                "SELECT target_type, COUNT(*) AS cnt FROM audio_clips GROUP BY target_type",
                rs -> {
                    String type = rs.getString("target_type");
                    long cnt = rs.getLong("cnt");
                    counts[0] += cnt;
                    if ("reading".equals(type)) {
                        counts[1] = cnt;
                    } else if ("phrase".equals(type)) {
                        counts[2] = cnt;
                    } else if ("grammar_example".equals(type)) {
                        counts[3] = cnt;
                    }
                });
        return new AudioStatusResponse(enabled, counts[0], counts[1], counts[2], counts[3]);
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
}
