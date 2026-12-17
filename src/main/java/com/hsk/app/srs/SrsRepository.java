package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import com.hsk.app.dictionary.DictionaryRepository;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for enrolling, querying, and updating spaced-repetition flashcards and review logs.
 */
@Repository
public class SrsRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Dictionary repository used to fetch example phrases for cards.
     */
    private final DictionaryRepository dictionaryRepository;

    /**
     * Constructs the SRS repository.
     *
     * @param jdbcTemplate JDBC template
     * @param dictionaryRepository dictionary repository
     */
    public SrsRepository(JdbcTemplate jdbcTemplate, DictionaryRepository dictionaryRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.dictionaryRepository = dictionaryRepository;
    }

    /**
     * Enrolls a single HSK entry into the specified card type if not already present.
     *
     * @param entryId HSK entry primary key
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, or {@code speaking})
     * @param now current UTC timestamp
     * @return number of inserted rows ({@code 0} or {@code 1})
     */
    public int enrollEntry(long entryId, String cardType, Instant now) {
        return jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                        + "SELECT ?, id, ?, 'new', ? FROM hsk_entries WHERE id = ?",
                ProfileContext.currentProfileId(),
                cardType,
                now.toString(),
                entryId);
    }

    /**
     * Enrolls all HSK entries for a given level into the specified card type if not already present.
     *
     * @param level HSK level (1–9)
     * @param cardType card mode
     * @param now current UTC timestamp
     * @return number of newly inserted cards
     */
    public int enrollLevel(int level, String cardType, Instant now) {
        return jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                        + "SELECT ?, id, ?, 'new', ? FROM hsk_entries WHERE hsk_level = ?",
                ProfileContext.currentProfileId(),
                cardType,
                now.toString(),
                level);
    }

    /**
     * Counts enrolled cards matching the optional level and card type filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @return total enrolled cards
     */
    public long countEnrolled(int level, String cardType) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendFilters(sql, params, level, cardType);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts due non-new cards at or before {@code now}.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param now current UTC timestamp
     * @return count of due cards
     */
    public long countDueNow(int level, String cardType, Instant now) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.state != 'new' AND c.due_at <= ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(now.toString());
        appendFilters(sql, params, level, cardType);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts unseen {@code new} cards matching the filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @return count of unseen new cards
     */
    public long countNewCards(int level, String cardType) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.state = 'new'");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendFilters(sql, params, level, cardType);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Fetches due cards first, followed by new cards up to the requested limits, hydrated for study UI.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param dueLimit max due cards
     * @param newLimit max new cards
     * @param now current UTC timestamp
     * @return ordered list of hydrated flashcards
     */
    public List<FlashcardItem> findStudyQueue(
            int level,
            String cardType,
            int dueLimit,
            int newLimit,
            Instant now) {
        List<CardRow> dueRows = queryCardRows(level, cardType, false, dueLimit, now);
        List<CardRow> newRows = queryCardRows(level, cardType, true, newLimit, now);
        List<CardRow> combined = new ArrayList<>(dueRows.size() + newRows.size());
        combined.addAll(dueRows);
        combined.addAll(newRows);
        return hydrateCards(combined);
    }

    /**
     * Loads a card's current scheduling parameters by ID.
     *
     * @param cardId card primary key
     * @return optional scheduling snapshot
     */
    public Optional<CardSchedule> findCardSchedule(long cardId) {
        List<CardSchedule> rows = jdbcTemplate.query(
                "SELECT state, ease_factor, interval_days, repetitions, lapses, due_at "
                        + "FROM srs_cards WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> new CardSchedule(
                        rs.getString("state"),
                        rs.getDouble("ease_factor"),
                        rs.getInt("interval_days"),
                        rs.getInt("repetitions"),
                        rs.getInt("lapses"),
                        Instant.parse(rs.getString("due_at"))),
                cardId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Persists updated scheduling fields on {@code srs_cards} and appends a {@code review_logs} entry.
     *
     * @param cardId card primary key
     * @param updated updated scheduling parameters
     * @param rating learner rating (1–4)
     * @param responseTimeMs response latency in milliseconds
     * @param now current UTC timestamp
     */
    public void saveReview(
            long cardId,
            CardSchedule updated,
            int rating,
            long responseTimeMs,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        jdbcTemplate.update(
                "UPDATE srs_cards SET state = ?, ease_factor = ?, interval_days = ?, "
                        + "repetitions = ?, lapses = ?, due_at = ?, last_reviewed_at = ? "
                        + "WHERE id = ? AND profile_id = ?",
                updated.state(),
                updated.easeFactor(),
                updated.intervalDays(),
                updated.repetitions(),
                updated.lapses(),
                updated.dueAt().toString(),
                now.toString(),
                cardId,
                profileId);

        jdbcTemplate.update(
                "INSERT INTO review_logs (profile_id, card_id, rating, response_time_ms, reviewed_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                profileId,
                cardId,
                rating,
                responseTimeMs,
                now.toString());
    }

    /**
     * Queries either due non-new cards or unseen new cards matching filters.
     *
     * @param level HSK level filter
     * @param cardType card type filter
     * @param selectNew {@code true} to select {@code new} cards, {@code false} for due cards
     * @param limit max rows
     * @param now current UTC timestamp
     * @return base card rows
     */
    private List<CardRow> queryCardRows(
            int level,
            String cardType,
            boolean selectNew,
            int limit,
            Instant now) {
        if (limit <= 0) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT c.id, c.entry_id, c.card_type, c.state, c.interval_days, c.ease_factor, "
                        + "c.repetitions, c.lapses, e.simplified, e.hsk_level "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        if (selectNew) {
            sql.append("c.state = 'new'");
        } else {
            sql.append("c.state != 'new' AND c.due_at <= ?");
            params.add(now.toString());
        }
        appendFilters(sql, params, level, cardType);
        if (selectNew) {
            sql.append(" ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT ?");
        } else {
            sql.append(" ORDER BY c.due_at ASC LIMIT ?");
        }
        params.add(limit);

        return jdbcTemplate.query(sql.toString(), this::mapCardRow, params.toArray());
    }

    /**
     * Appends HSK level and card type predicates to a parameterized SQL builder.
     *
     * @param sql SQL string builder
     * @param params bind parameter list
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     */
    private void appendFilters(StringBuilder sql, List<Object> params, int level, String cardType) {
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("recognition".equals(cardType) || "recall".equals(cardType)
                || "handwriting".equals(cardType) || "dictation".equals(cardType)
                || "listening".equals(cardType) || "speaking".equals(cardType)) {
            sql.append(" AND c.card_type = ?");
            params.add(cardType);
        }
    }

    /**
     * Hydrates base card rows with readings, individual CJK character lists, and up to 2 example phrases.
     *
     * @param rows base card rows
     * @return hydrated {@link FlashcardItem} list
     */
    private List<FlashcardItem> hydrateCards(List<CardRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> entryIds = rows.stream().map(CardRow::entryId).distinct().toList();
        String placeholders = String.join(",", Collections.nCopies(entryIds.size(), "?"));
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
                entryIds.toArray());

        Map<Long, List<PhraseDto>> phrasesByEntry = new LinkedHashMap<>();
        for (Long entryId : entryIds) {
            phrasesByEntry.put(entryId, dictionaryRepository.findPhrasesForEntry(entryId, 2));
        }

        List<FlashcardItem> items = new ArrayList<>(rows.size());
        for (CardRow r : rows) {
            List<String> chars = new ArrayList<>();
            r.simplified().codePoints().forEach(cp -> {
                if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                    chars.add(new String(Character.toChars(cp)));
                }
            });
            items.add(new FlashcardItem(
                    r.cardId(),
                    r.entryId(),
                    r.cardType(),
                    r.state(),
                    r.intervalDays(),
                    r.easeFactor(),
                    r.repetitions(),
                    r.lapses(),
                    r.simplified(),
                    r.hskLevel(),
                    readingsByEntry.getOrDefault(r.entryId(), List.of()),
                    chars,
                    phrasesByEntry.getOrDefault(r.entryId(), List.of())));
        }
        return items;
    }

    /**
     * Maps a JDBC row into a {@link CardRow}.
     *
     * @param rs result set positioned on a row
     * @param rowNum row index
     * @return mapped {@link CardRow}
     * @throws SQLException if column reading fails
     */
    private CardRow mapCardRow(ResultSet rs, int rowNum) throws SQLException {
        return new CardRow(
                rs.getLong("id"),
                rs.getLong("entry_id"),
                rs.getString("card_type"),
                rs.getString("state"),
                rs.getInt("interval_days"),
                rs.getDouble("ease_factor"),
                rs.getInt("repetitions"),
                rs.getInt("lapses"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"));
    }

    /**
     * Internal projection of a joined {@code srs_cards} and {@code hsk_entries} row.
     *
     * @param cardId card primary key
     * @param entryId HSK entry ID
     * @param cardType card mode
     * @param state lifecycle state
     * @param intervalDays current interval in days
     * @param easeFactor current ease factor
     * @param repetitions consecutive repetitions
     * @param lapses lapse count
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level
     */
    private record CardRow(
            long cardId,
            long entryId,
            String cardType,
            String state,
            int intervalDays,
            double easeFactor,
            int repetitions,
            int lapses,
            String simplified,
            int hskLevel) {
    }
}
