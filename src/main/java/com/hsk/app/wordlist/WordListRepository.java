package com.hsk.app.wordlist;

import com.hsk.app.profile.ProfileContext;
import com.hsk.app.wordlist.WordListModels.WordListEntryDto;
import com.hsk.app.wordlist.WordListModels.WordListSummaryDto;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for managing per-profile custom vocabulary word lists and tagged entries.
 */
@Repository
public class WordListRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the word list repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public WordListRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Lists all custom word lists owned by the active learner profile with item counts.
     *
     * @return ordered list of {@link WordListSummaryDto}
     */
    public List<WordListSummaryDto> findAllSummaries() {
        return jdbcTemplate.query(
                "SELECT wl.id, wl.name, wl.description, wl.created_at, wl.updated_at, "
                        + "COUNT(wli.entry_id) AS item_count "
                        + "FROM word_lists wl "
                        + "LEFT JOIN word_list_items wli ON wli.list_id = wl.id "
                        + "WHERE wl.profile_id = ? "
                        + "GROUP BY wl.id "
                        + "ORDER BY wl.updated_at DESC, wl.id DESC",
                (rs, rowNum) -> new WordListSummaryDto(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getLong("item_count"),
                        rs.getString("created_at"),
                        rs.getString("updated_at")),
                ProfileContext.currentProfileId());
    }

    /**
     * Finds a single word list summary owned by the active learner profile.
     *
     * @param listId word list primary key
     * @return optional {@link WordListSummaryDto}
     */
    public Optional<WordListSummaryDto> findSummaryById(long listId) {
        List<WordListSummaryDto> rows = jdbcTemplate.query(
                "SELECT wl.id, wl.name, wl.description, wl.created_at, wl.updated_at, "
                        + "COUNT(wli.entry_id) AS item_count "
                        + "FROM word_lists wl "
                        + "LEFT JOIN word_list_items wli ON wli.list_id = wl.id "
                        + "WHERE wl.id = ? AND wl.profile_id = ? "
                        + "GROUP BY wl.id",
                (rs, rowNum) -> new WordListSummaryDto(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("description"),
                        rs.getLong("item_count"),
                        rs.getString("created_at"),
                        rs.getString("updated_at")),
                listId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Checks whether a word list name already exists (case-insensitively) for the active profile,
     * optionally excluding a specific list ID during updates.
     *
     * @param name trimmed candidate list name
     * @param excludeListId optional list ID to exclude from duplicate check
     * @return {@code true} if a duplicate name exists in the active profile
     */
    public boolean existsByNameIgnoreCase(String name, Long excludeListId) {
        long profileId = ProfileContext.currentProfileId();
        Long count;
        if (excludeListId != null) {
            count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM word_lists "
                            + "WHERE profile_id = ? AND LOWER(name) = LOWER(?) AND id != ?",
                    Long.class,
                    profileId,
                    name,
                    excludeListId);
        } else {
            count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM word_lists "
                            + "WHERE profile_id = ? AND LOWER(name) = LOWER(?)",
                    Long.class,
                    profileId,
                    name);
        }
        return count != null && count > 0;
    }

    /**
     * Inserts a new custom word list for the active profile and returns its generated primary key.
     *
     * @param name trimmed list name
     * @param description trimmed list description
     * @param now current UTC timestamp
     * @return generated list ID
     */
    public long createWordList(String name, String description, Instant now) {
        long profileId = ProfileContext.currentProfileId();
        String ts = now.toString();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO word_lists (profile_id, name, description, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, profileId);
            ps.setString(2, name);
            ps.setString(3, description);
            ps.setString(4, ts);
            ps.setString(5, ts);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("Failed to retrieve generated word_lists primary key");
        }
        return key.longValue();
    }

    /**
     * Updates the name and description of a word list owned by the active profile.
     *
     * @param listId word list primary key
     * @param name updated list name
     * @param description updated list description
     * @param now current UTC timestamp
     * @return number of updated rows ({@code 0} or {@code 1})
     */
    public int updateWordList(long listId, String name, String description, Instant now) {
        return jdbcTemplate.update(
                "UPDATE word_lists SET name = ?, description = ?, updated_at = ? "
                        + "WHERE id = ? AND profile_id = ?",
                name,
                description,
                now.toString(),
                listId,
                ProfileContext.currentProfileId());
    }

    /**
     * Deletes a custom word list owned by the active profile (cascading its item links).
     *
     * @param listId word list primary key
     * @return number of deleted rows ({@code 0} or {@code 1})
     */
    public int deleteWordList(long listId) {
        return jdbcTemplate.update(
                "DELETE FROM word_lists WHERE id = ? AND profile_id = ?",
                listId,
                ProfileContext.currentProfileId());
    }

    /**
     * Checks whether an HSK entry ID exists in the dictionary table.
     *
     * @param entryId HSK entry primary key
     * @return {@code true} if the entry exists
     */
    public boolean entryExists(long entryId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM hsk_entries WHERE id = ?",
                Long.class,
                entryId);
        return count != null && count > 0;
    }

    /**
     * Idempotently tags an HSK entry into a word list and touches the list's {@code updated_at} timestamp.
     *
     * @param listId word list primary key (caller must verify profile ownership)
     * @param entryId HSK entry primary key
     * @param now current UTC timestamp
     */
    public void addItem(long listId, long entryId, Instant now) {
        String ts = now.toString();
        jdbcTemplate.update(
                "INSERT OR IGNORE INTO word_list_items (list_id, entry_id, added_at) VALUES (?, ?, ?)",
                listId,
                entryId,
                ts);
        jdbcTemplate.update(
                "UPDATE word_lists SET updated_at = ? WHERE id = ? AND profile_id = ?",
                ts,
                listId,
                ProfileContext.currentProfileId());
    }

    /**
     * Removes an HSK entry from a word list and touches the list's {@code updated_at} timestamp.
     *
     * @param listId word list primary key (caller must verify profile ownership)
     * @param entryId HSK entry primary key
     * @param now current UTC timestamp
     * @return number of deleted item rows ({@code 0} or {@code 1})
     */
    public int removeItem(long listId, long entryId, Instant now) {
        int removed = jdbcTemplate.update(
                "DELETE FROM word_list_items WHERE list_id = ? AND entry_id = ?",
                listId,
                entryId);
        if (removed > 0) {
            jdbcTemplate.update(
                    "UPDATE word_lists SET updated_at = ? WHERE id = ? AND profile_id = ?",
                    now.toString(),
                    listId,
                    ProfileContext.currentProfileId());
        }
        return removed;
    }

    /**
     * Loads all hydrated entries belonging to a word list owned by the active profile.
     *
     * @param listId word list primary key
     * @return ordered list of {@link WordListEntryDto}
     */
    public List<WordListEntryDto> findEntriesForList(long listId) {
        List<ItemRow> rows = jdbcTemplate.query(
                "SELECT wli.entry_id, wli.added_at, e.simplified, e.hsk_level "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "INNER JOIN hsk_entries e ON e.id = wli.entry_id "
                        + "WHERE wl.id = ? AND wl.profile_id = ? "
                        + "ORDER BY wli.added_at DESC, e.hsk_level ASC, e.source_order ASC",
                (rs, rowNum) -> new ItemRow(
                        rs.getLong("entry_id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("added_at")),
                listId,
                ProfileContext.currentProfileId());
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> entryIds = rows.stream().map(ItemRow::entryId).distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(entryIds.size(), "?"));
        Map<Long, PrimaryReading> readings = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT entry_id, pinyin_tone, definition, audio_clip_key "
                        + "FROM hsk_entry_readings WHERE entry_id IN (" + placeholders + ") "
                        + "ORDER BY is_primary DESC, id ASC",
                rs -> {
                    long entryId = rs.getLong("entry_id");
                    readings.putIfAbsent(entryId, new PrimaryReading(
                            rs.getString("pinyin_tone"),
                            rs.getString("definition"),
                            rs.getString("audio_clip_key")));
                },
                entryIds.toArray());

        List<WordListEntryDto> items = new ArrayList<>(rows.size());
        for (ItemRow row : rows) {
            PrimaryReading reading = readings.get(row.entryId());
            items.add(new WordListEntryDto(
                    row.entryId(),
                    row.simplified(),
                    row.hskLevel(),
                    reading != null ? reading.pinyinTone() : "",
                    reading != null ? reading.definition() : "",
                    reading != null ? reading.audioClipKey() : null,
                    row.addedAt()));
        }
        return items;
    }

    /**
     * Returns all word list IDs owned by the active profile that currently contain {@code entryId}.
     *
     * @param entryId HSK entry primary key
     * @return ordered list of matching word list IDs
     */
    public List<Long> findListIdsByEntry(long entryId) {
        return jdbcTemplate.queryForList(
                "SELECT wli.list_id "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "WHERE wl.profile_id = ? AND wli.entry_id = ? "
                        + "ORDER BY wli.list_id ASC",
                Long.class,
                ProfileContext.currentProfileId(),
                entryId);
    }

    /**
     * Internal projection of a word list entry row before reading hydration.
     *
     * @param entryId HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level
     * @param addedAt ISO-8601 UTC timestamp
     */
    private record ItemRow(long entryId, String simplified, int hskLevel, String addedAt) {
    }

    /**
     * Internal projection of an entry's primary reading metadata.
     *
     * @param pinyinTone primary tone-marked pinyin
     * @param definition primary concise English definition
     * @param audioClipKey optional offline audio clip key
     */
    private record PrimaryReading(String pinyinTone, String definition, String audioClipKey) {
    }
}
