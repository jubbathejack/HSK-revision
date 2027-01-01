package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import com.hsk.app.dictionary.DictionaryRepository;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.srs.SrsModels.CardStatusResponse;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsModels.ManagedCardDto;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * JDBC repository for enrolling, querying, managing, and updating spaced-repetition flashcards,
 * review logs, and per-profile SRS settings.
 */
@Repository
public class SrsRepository {

    /**
     * Default daily new-card introduction cap.
     */
    public static final int DEFAULT_DAILY_NEW_LIMIT = 15;

    /**
     * Default daily due-review cap.
     */
    public static final int DEFAULT_DAILY_REVIEW_LIMIT = 30;

    /**
     * Default spaced-repetition scheduling engine.
     */
    public static final String DEFAULT_SCHEDULER = "sm2";

    /**
     * Default lapse threshold flagging a card as a leech.
     */
    public static final int DEFAULT_LEECH_THRESHOLD = 6;

    /**
     * Default setting for automatically burying sibling card modes after review.
     */
    public static final boolean DEFAULT_BURY_SIBLINGS = true;

    /**
     * Default daily study rollover hour (UTC midnight for backward compatibility).
     */
    public static final int DEFAULT_ROLLOVER_HOUR = 0;

    /**
     * Default timezone offset in minutes relative to UTC.
     */
    public static final int DEFAULT_TIMEZONE_OFFSET_MINUTES = 0;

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
     * Loads persisted SRS settings for the active profile, falling back to defaults when no row exists.
     *
     * @return active profile's {@link UserSettingsRow}
     */
    public UserSettingsRow findUserSettings() {
        long profileId = ProfileContext.currentProfileId();
        List<UserSettingsRow> rows = jdbcTemplate.query(
                "SELECT daily_new_limit, daily_review_limit, preferred_scheduler, leech_threshold, "
                        + "bury_siblings, rollover_hour, timezone_offset_minutes, updated_at "
                        + "FROM user_settings WHERE profile_id = ?",
                (rs, rowNum) -> new UserSettingsRow(
                        rs.getInt("daily_new_limit"),
                        rs.getInt("daily_review_limit"),
                        rs.getString("preferred_scheduler"),
                        rs.getInt("leech_threshold"),
                        rs.getInt("bury_siblings") != 0,
                        rs.getInt("rollover_hour"),
                        rs.getInt("timezone_offset_minutes"),
                        rs.getString("updated_at")),
                profileId);
        if (rows.isEmpty()) {
            return new UserSettingsRow(
                    DEFAULT_DAILY_NEW_LIMIT,
                    DEFAULT_DAILY_REVIEW_LIMIT,
                    DEFAULT_SCHEDULER,
                    DEFAULT_LEECH_THRESHOLD,
                    DEFAULT_BURY_SIBLINGS,
                    DEFAULT_ROLLOVER_HOUR,
                    DEFAULT_TIMEZONE_OFFSET_MINUTES,
                    null);
        }
        return rows.get(0);
    }

    /**
     * Inserts or updates SRS settings for the active profile using default sibling burying.
     *
     * @param dailyNewLimit daily new-card cap
     * @param dailyReviewLimit daily review cap
     * @param preferredScheduler preferred scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leeches
     * @param now current UTC timestamp
     * @return persisted {@link UserSettingsRow}
     */
    public UserSettingsRow upsertUserSettings(
            int dailyNewLimit,
            int dailyReviewLimit,
            String preferredScheduler,
            int leechThreshold,
            Instant now) {
        return upsertUserSettings(
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                DEFAULT_BURY_SIBLINGS,
                DEFAULT_ROLLOVER_HOUR,
                DEFAULT_TIMEZONE_OFFSET_MINUTES,
                now);
    }

    /**
     * Inserts or updates SRS settings for the active profile using default rollover hour and UTC offset.
     *
     * @param dailyNewLimit daily new-card cap
     * @param dailyReviewLimit daily review cap
     * @param preferredScheduler preferred scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leeches
     * @param burySiblings whether reviewing a card automatically buries its sibling modes
     * @param now current UTC timestamp
     * @return persisted {@link UserSettingsRow}
     */
    public UserSettingsRow upsertUserSettings(
            int dailyNewLimit,
            int dailyReviewLimit,
            String preferredScheduler,
            int leechThreshold,
            boolean burySiblings,
            Instant now) {
        return upsertUserSettings(
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings,
                DEFAULT_ROLLOVER_HOUR,
                DEFAULT_TIMEZONE_OFFSET_MINUTES,
                now);
    }

    /**
     * Inserts or updates SRS settings for the active profile including daily rollover hour and
     * timezone offset.
     *
     * @param dailyNewLimit daily new-card cap
     * @param dailyReviewLimit daily review cap
     * @param preferredScheduler preferred scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leeches
     * @param burySiblings whether reviewing a card automatically buries its sibling modes
     * @param rolloverHour local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
     * @param now current UTC timestamp
     * @return persisted {@link UserSettingsRow}
     */
    public UserSettingsRow upsertUserSettings(
            int dailyNewLimit,
            int dailyReviewLimit,
            String preferredScheduler,
            int leechThreshold,
            boolean burySiblings,
            int rolloverHour,
            int timezoneOffsetMinutes,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        int safeRollover = Math.clamp(rolloverHour, 0, 6);
        int safeOffset = Math.clamp(timezoneOffsetMinutes, -720, 840);
        String updatedAt = now.toString();
        jdbcTemplate.update(
                "INSERT INTO user_settings "
                        + "(profile_id, daily_new_limit, daily_review_limit, preferred_scheduler, "
                        + "leech_threshold, bury_siblings, rollover_hour, timezone_offset_minutes, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id) DO UPDATE SET "
                        + "daily_new_limit = excluded.daily_new_limit, "
                        + "daily_review_limit = excluded.daily_review_limit, "
                        + "preferred_scheduler = excluded.preferred_scheduler, "
                        + "leech_threshold = excluded.leech_threshold, "
                        + "bury_siblings = excluded.bury_siblings, "
                        + "rollover_hour = excluded.rollover_hour, "
                        + "timezone_offset_minutes = excluded.timezone_offset_minutes, "
                        + "updated_at = excluded.updated_at",
                profileId,
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings ? 1 : 0,
                safeRollover,
                safeOffset,
                updatedAt);
        return new UserSettingsRow(
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings,
                safeRollover,
                safeOffset,
                updatedAt);
    }

    /**
     * Counts total reviews logged today (UTC) for the active profile.
     *
     * @param todayStartUtc inclusive UTC start of today
     * @param tomorrowStartUtc exclusive UTC start of tomorrow
     * @return review count logged today
     */
    public long countReviewsToday(Instant todayStartUtc, Instant tomorrowStartUtc) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM review_logs "
                        + "WHERE profile_id = ? AND reviewed_at >= ? AND reviewed_at < ?",
                Long.class,
                ProfileContext.currentProfileId(),
                todayStartUtc.toString(),
                tomorrowStartUtc.toString());
        return count == null ? 0L : count;
    }

    /**
     * Counts distinct cards whose very first recorded review occurred today (UTC) for the active profile.
     *
     * @param todayStartUtc inclusive UTC start of today
     * @param tomorrowStartUtc exclusive UTC start of tomorrow
     * @return number of new cards introduced today
     */
    public long countNewStudiedToday(Instant todayStartUtc, Instant tomorrowStartUtc) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ("
                        + "SELECT card_id FROM review_logs WHERE profile_id = ? "
                        + "GROUP BY card_id HAVING MIN(reviewed_at) >= ? AND MIN(reviewed_at) < ?"
                        + ")",
                Long.class,
                ProfileContext.currentProfileId(),
                todayStartUtc.toString(),
                tomorrowStartUtc.toString());
        return count == null ? 0L : count;
    }

    /**
     * Checks whether a word list ID exists and belongs to the active profile.
     *
     * @param listId word list primary key
     * @return {@code true} if the list exists for the active profile
     */
    public boolean wordListExistsForProfile(long listId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM word_lists WHERE id = ? AND profile_id = ?",
                Long.class,
                listId,
                ProfileContext.currentProfileId());
        return count != null && count > 0;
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
     * Enrolls a batch of HSK entry IDs into the specified card type for the active profile.
     *
     * @param entryIds list of HSK entry IDs
     * @param cardType card mode
     * @param now current UTC timestamp
     * @return number of newly inserted cards
     */
    public int enrollEntries(List<Long> entryIds, String cardType, Instant now) {
        if (entryIds == null || entryIds.isEmpty()) {
            return 0;
        }
        int inserted = 0;
        for (Long entryId : new LinkedHashSet<>(entryIds)) {
            if (entryId != null && entryId > 0) {
                inserted += enrollEntry(entryId, cardType, now);
            }
        }
        return inserted;
    }

    /**
     * Enrolls all HSK entries belonging to a custom word list owned by the active profile.
     *
     * @param listId custom word list primary key
     * @param cardType card mode
     * @param now current UTC timestamp
     * @return number of newly inserted cards
     */
    public int enrollWordList(long listId, String cardType, Instant now) {
        long profileId = ProfileContext.currentProfileId();
        return jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                        + "SELECT ?, wli.entry_id, ?, 'new', ? "
                        + "FROM word_list_items wli "
                        + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                        + "WHERE wl.id = ? AND wl.profile_id = ?",
                profileId,
                cardType,
                now.toString(),
                listId,
                profileId);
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
        return countEnrolled(level, cardType, null);
    }

    /**
     * Counts enrolled cards matching the optional level, card type, and custom word list filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param listId optional custom word list ID filter
     * @return total enrolled cards
     */
    public long countEnrolled(int level, String cardType, Long listId) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendScopeFilters(sql, params, level, cardType, listId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts enrolled cards for a specific set of entry IDs and card mode.
     *
     * @param entryIds list of entry IDs
     * @param cardType card mode
     * @return number of enrolled cards matching the given entries and mode
     */
    public long countEnrolledForEntries(List<Long> entryIds, String cardType) {
        if (entryIds == null || entryIds.isEmpty()) {
            return 0L;
        }
        List<Long> distinctIds = new ArrayList<>(new LinkedHashSet<>(entryIds));
        String placeholders = String.join(",", Collections.nCopies(distinctIds.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(cardType);
        params.addAll(distinctIds);
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM srs_cards WHERE profile_id = ? AND card_type = ? "
                        + "AND entry_id IN (" + placeholders + ")",
                Long.class,
                params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts active due non-new cards at or before {@code now}, excluding suspended and buried cards.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param now current UTC timestamp
     * @return count of due active cards
     */
    public long countDueNow(int level, String cardType, Instant now) {
        return countDueNow(level, cardType, null, now, LocalDate.ofInstant(now, ZoneOffset.UTC).toString());
    }

    /**
     * Counts active due non-new cards at or before {@code now} matching optional list filter.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param now current UTC timestamp
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return count of due active cards
     */
    public long countDueNow(int level, String cardType, Long listId, Instant now, String todayUtc) {
        Instant learnAhead = now.plus(java.time.Duration.ofMinutes(20));
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND ("
                        + "(c.state IN ('learning', 'relearning') AND c.due_at <= ?) "
                        + "OR (c.state = 'review' AND c.due_at <= ?)) ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(learnAhead.toString());
        params.add(now.toString());
        appendActivePredicate(sql, params, todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts active unseen {@code new} cards matching the filters, excluding suspended and buried cards.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @return count of active unseen new cards
     */
    public long countNewCards(int level, String cardType) {
        return countNewCards(level, cardType, null, LocalDate.now(ZoneOffset.UTC).toString());
    }

    /**
     * Counts active unseen {@code new} cards matching the optional list filter.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return count of active unseen new cards
     */
    public long countNewCards(int level, String cardType, Long listId, String todayUtc) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.state = 'new' ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendActivePredicate(sql, params, todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts suspended cards matching optional scope filters for the active profile.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param listId optional custom word list ID
     * @return suspended card count
     */
    public long countSuspended(int level, String cardType, Long listId) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.suspended = 1");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendScopeFilters(sql, params, level, cardType, listId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts currently buried cards ({@code buried_until > todayUtc}) matching optional scope filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param listId optional custom word list ID
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return currently buried card count
     */
    public long countBuried(int level, String cardType, Long listId, String todayUtc) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.buried_until IS NOT NULL AND c.buried_until > ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Counts cards meeting or exceeding the leech lapse threshold matching optional scope filters.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param listId optional custom word list ID
     * @param leechThreshold lapse threshold
     * @return leech card count
     */
    public long countLeeches(int level, String cardType, Long listId, int leechThreshold) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.lapses >= ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(leechThreshold);
        appendScopeFilters(sql, params, level, cardType, listId);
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
        String todayUtc = LocalDate.ofInstant(now, ZoneOffset.UTC).toString();
        return findStudyQueue(
                level, cardType, null, false, DEFAULT_LEECH_THRESHOLD, dueLimit, newLimit, now, todayUtc);
    }

    /**
     * Fetches active study queue cards supporting custom word list filtering, leech-only drills,
     * bury/suspend exclusions, and daily cap limits.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param leechesOnly whether to select active leech cards only
     * @param leechThreshold active profile's leech lapse threshold
     * @param dueLimit max due cards
     * @param newLimit max new cards
     * @param now current UTC timestamp
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return ordered list of hydrated flashcards
     */
    public List<FlashcardItem> findStudyQueue(
            int level,
            String cardType,
            Long listId,
            boolean leechesOnly,
            int leechThreshold,
            int dueLimit,
            int newLimit,
            Instant now,
            String todayUtc) {
        return findStudyQueue(
                level, cardType, listId, leechesOnly, leechThreshold, dueLimit, newLimit, false, now, todayUtc);
    }

    /**
     * Fetches active study queue cards supporting custom word list filtering, leech-only drills,
     * bury/suspend exclusions, 20-minute learn-ahead relearning, optional sibling deduplication,
     * and daily cap limits.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param leechesOnly whether to select active leech cards only
     * @param leechThreshold active profile's leech lapse threshold
     * @param dueLimit max due cards
     * @param newLimit max new cards
     * @param dedupeSiblings whether to include at most one card mode per vocabulary entry
     * @param now current UTC timestamp
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return ordered list of hydrated flashcards
     */
    public List<FlashcardItem> findStudyQueue(
            int level,
            String cardType,
            Long listId,
            boolean leechesOnly,
            int leechThreshold,
            int dueLimit,
            int newLimit,
            boolean dedupeSiblings,
            Instant now,
            String todayUtc) {
        if (leechesOnly) {
            int maxCards = Math.min(Math.max(0, dueLimit) + Math.max(0, newLimit), 500);
            List<CardRow> leechRows = queryLeechCardRows(
                    level, cardType, listId, leechThreshold, maxCards, todayUtc);
            return hydrateCards(leechRows, leechThreshold);
        }
        Set<Long> seenEntryIds = dedupeSiblings ? new HashSet<>() : null;
        List<CardRow> dueRows = queryCardRows(
                level, cardType, listId, false, dueLimit, seenEntryIds, now, todayUtc);
        List<CardRow> newRows = queryCardRows(
                level, cardType, listId, true, newLimit, seenEntryIds, now, todayUtc);
        List<CardRow> combined = new ArrayList<>(dueRows.size() + newRows.size());
        combined.addAll(dueRows);
        combined.addAll(newRows);
        return hydrateCards(combined, leechThreshold);
    }

    /**
     * Fetches active {@code learning} or {@code relearning} cards due within the 20-minute
     * learn-ahead window so learners can finish in-progress relearning even after reaching their
     * daily review limit.
     *
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param leechThreshold active profile's leech lapse threshold
     * @param limit max learn-ahead cards to return
     * @param dedupeSiblings whether to include at most one card mode per vocabulary entry
     * @param now current UTC timestamp
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return hydrated learn-ahead flashcards
     */
    public List<FlashcardItem> findLearnAheadQueue(
            int level,
            String cardType,
            Long listId,
            int leechThreshold,
            int limit,
            boolean dedupeSiblings,
            Instant now,
            String todayUtc) {
        if (limit <= 0) {
            return List.of();
        }
        Instant learnAhead = now.plus(Duration.ofMinutes(20));
        int fetchLimit = dedupeSiblings ? Math.min(limit * 4, 200) : limit;
        StringBuilder sql = new StringBuilder(
                "SELECT c.id, c.entry_id, c.card_type, c.state, c.interval_days, c.ease_factor, "
                        + "c.repetitions, c.lapses, c.suspended, c.buried_until, "
                        + "c.fsrs_stability, c.fsrs_difficulty, e.simplified, e.hsk_level "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.state IN ('learning', 'relearning') "
                        + "AND c.due_at <= ? ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(learnAhead.toString());
        appendActivePredicate(sql, params, todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        sql.append(" ORDER BY c.due_at ASC LIMIT ?");
        params.add(fetchLimit);

        List<CardRow> rawRows = jdbcTemplate.query(sql.toString(), this::mapCardRow, params.toArray());
        List<CardRow> rows = dedupeSiblings
                ? dedupeByEntryId(rawRows, new HashSet<>(), limit)
                : rawRows;
        return hydrateCards(rows, leechThreshold);
    }

    /**
     * Loads a card's current SM-2 scheduling parameters by ID.
     *
     * @param cardId card primary key
     * @return optional scheduling snapshot
     */
    public Optional<CardSchedule> findCardSchedule(long cardId) {
        return findStoredCardSchedule(cardId).map(c -> new CardSchedule(
                c.state(),
                c.easeFactor(),
                c.intervalDays(),
                c.repetitions(),
                c.lapses(),
                c.dueAt()));
    }

    /**
     * Loads a card's full persisted scheduling state (including entry ID, FSRS stability, difficulty,
     * and last review timestamp) scoped to the active profile.
     *
     * @param cardId card primary key
     * @return optional stored scheduling snapshot
     */
    public Optional<StoredCardSchedule> findStoredCardSchedule(long cardId) {
        List<StoredCardSchedule> rows = jdbcTemplate.query(
                "SELECT id, entry_id, state, ease_factor, interval_days, repetitions, lapses, due_at, "
                        + "last_reviewed_at, fsrs_stability, fsrs_difficulty "
                        + "FROM srs_cards WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> new StoredCardSchedule(
                        rs.getLong("id"),
                        rs.getLong("entry_id"),
                        rs.getString("state"),
                        rs.getDouble("ease_factor"),
                        rs.getInt("interval_days"),
                        rs.getInt("repetitions"),
                        rs.getInt("lapses"),
                        parseRequiredInstantOrDefault(rs.getString("due_at"), Instant.now()),
                        parseNullableInstant(rs.getString("last_reviewed_at")),
                        getNullableDouble(rs, "fsrs_stability"),
                        getNullableDouble(rs, "fsrs_difficulty")),
                cardId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Loads full persisted scheduling snapshots for a batch of card IDs scoped to the active profile.
     *
     * @param cardIds list of card primary keys
     * @return map of card ID to {@link StoredCardSchedule}
     */
    public Map<Long, StoredCardSchedule> findStoredCardSchedules(List<Long> cardIds) {
        if (cardIds == null || cardIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(cardIds.size(), "?"));
        List<Object> params = new ArrayList<>(cardIds.size() + 1);
        params.add(ProfileContext.currentProfileId());
        params.addAll(cardIds);
        Instant fallbackNow = Instant.now();
        Map<Long, StoredCardSchedule> map = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT id, entry_id, state, ease_factor, interval_days, repetitions, lapses, due_at, "
                        + "last_reviewed_at, fsrs_stability, fsrs_difficulty "
                        + "FROM srs_cards WHERE profile_id = ? AND id IN (" + placeholders + ")",
                rs -> {
                    StoredCardSchedule snap = new StoredCardSchedule(
                            rs.getLong("id"),
                            rs.getLong("entry_id"),
                            rs.getString("state"),
                            rs.getDouble("ease_factor"),
                            rs.getInt("interval_days"),
                            rs.getInt("repetitions"),
                            rs.getInt("lapses"),
                            parseRequiredInstantOrDefault(rs.getString("due_at"), fallbackNow),
                            parseNullableInstant(rs.getString("last_reviewed_at")),
                            getNullableDouble(rs, "fsrs_stability"),
                            getNullableDouble(rs, "fsrs_difficulty"));
                    map.put(snap.cardId(), snap);
                },
                params.toArray());
        return map;
    }

    /**
     * Persists updated SM-2 scheduling fields on {@code srs_cards} and appends a {@code review_logs} entry.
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
        saveReviewReturningLogId(cardId, updated, null, null, rating, responseTimeMs, now);
    }

    /**
     * Persists updated scheduling fields (including optional FSRS stability and difficulty) on
     * {@code srs_cards}, clears any stale bury marker, and appends a {@code review_logs} entry.
     *
     * @param cardId card primary key
     * @param updated updated scheduling parameters
     * @param fsrsStability nullable FSRS stability in days
     * @param fsrsDifficulty nullable FSRS difficulty
     * @param rating learner rating (1–4)
     * @param responseTimeMs response latency in milliseconds
     * @param now current UTC timestamp
     */
    public void saveReview(
            long cardId,
            CardSchedule updated,
            Double fsrsStability,
            Double fsrsDifficulty,
            int rating,
            long responseTimeMs,
            Instant now) {
        saveReviewReturningLogId(cardId, updated, fsrsStability, fsrsDifficulty, rating, responseTimeMs, now);
    }

    /**
     * Persists updated scheduling fields and appends a {@code review_logs} entry, returning the
     * generated review log row ID for single-step undo support.
     *
     * @param cardId card primary key
     * @param updated updated scheduling parameters
     * @param fsrsStability nullable FSRS stability in days
     * @param fsrsDifficulty nullable FSRS difficulty
     * @param rating learner rating (1–4)
     * @param responseTimeMs response latency in milliseconds
     * @param now current UTC timestamp
     * @return generated {@code review_logs.id}, or {@code null} if unavailable
     */
    public Long saveReviewReturningLogId(
            long cardId,
            CardSchedule updated,
            Double fsrsStability,
            Double fsrsDifficulty,
            int rating,
            long responseTimeMs,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        jdbcTemplate.update(
                "UPDATE srs_cards SET state = ?, ease_factor = ?, interval_days = ?, "
                        + "repetitions = ?, lapses = ?, due_at = ?, last_reviewed_at = ?, "
                        + "fsrs_stability = ?, fsrs_difficulty = ?, buried_until = NULL "
                        + "WHERE id = ? AND profile_id = ?",
                updated.state(),
                updated.easeFactor(),
                updated.intervalDays(),
                updated.repetitions(),
                updated.lapses(),
                updated.dueAt().toString(),
                now.toString(),
                fsrsStability,
                fsrsDifficulty,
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
        return jdbcTemplate.queryForObject("SELECT last_insert_rowid()", Long.class);
    }

    /**
     * Saves or replaces the active profile's single-step SRS review undo snapshot.
     *
     * @param previous previous card schedule prior to the review
     * @param reviewLogId generated review log ID to delete on undo, or {@code null}
     * @param buriedSiblingIdsJson JSON array of sibling card IDs newly buried by this review
     * @param now current UTC timestamp
     */
    public void saveUndoSnapshot(
            StoredCardSchedule previous,
            Long reviewLogId,
            String buriedSiblingIdsJson,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        jdbcTemplate.update(
                "INSERT INTO srs_undo_snapshots ("
                        + "profile_id, card_id, review_log_id, prev_state, prev_ease_factor, "
                        + "prev_interval_days, prev_repetitions, prev_lapses, prev_due_at, "
                        + "prev_last_reviewed_at, prev_fsrs_stability, prev_fsrs_difficulty, "
                        + "buried_sibling_ids_json, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id) DO UPDATE SET "
                        + "card_id = excluded.card_id, "
                        + "review_log_id = excluded.review_log_id, "
                        + "prev_state = excluded.prev_state, "
                        + "prev_ease_factor = excluded.prev_ease_factor, "
                        + "prev_interval_days = excluded.prev_interval_days, "
                        + "prev_repetitions = excluded.prev_repetitions, "
                        + "prev_lapses = excluded.prev_lapses, "
                        + "prev_due_at = excluded.prev_due_at, "
                        + "prev_last_reviewed_at = excluded.prev_last_reviewed_at, "
                        + "prev_fsrs_stability = excluded.prev_fsrs_stability, "
                        + "prev_fsrs_difficulty = excluded.prev_fsrs_difficulty, "
                        + "buried_sibling_ids_json = excluded.buried_sibling_ids_json, "
                        + "created_at = excluded.created_at",
                profileId,
                previous.cardId(),
                reviewLogId,
                previous.state(),
                previous.easeFactor(),
                previous.intervalDays(),
                previous.repetitions(),
                previous.lapses(),
                previous.dueAt().toString(),
                previous.lastReviewedAt() != null ? previous.lastReviewedAt().toString() : null,
                previous.fsrsStability(),
                previous.fsrsDifficulty(),
                buriedSiblingIdsJson != null ? buriedSiblingIdsJson : "[]",
                now.toString());
    }

    /**
     * Loads the active profile's durable single-step undo snapshot if one exists.
     *
     * @return optional {@link UndoSnapshotRow}
     */
    public Optional<UndoSnapshotRow> findUndoSnapshot() {
        long profileId = ProfileContext.currentProfileId();
        List<UndoSnapshotRow> rows = jdbcTemplate.query(
                "SELECT card_id, review_log_id, prev_state, prev_ease_factor, prev_interval_days, "
                        + "prev_repetitions, prev_lapses, prev_due_at, prev_last_reviewed_at, "
                        + "prev_fsrs_stability, prev_fsrs_difficulty, buried_sibling_ids_json "
                        + "FROM srs_undo_snapshots WHERE profile_id = ?",
                (rs, rowNum) -> {
                    Object logObj = rs.getObject("review_log_id");
                    Long logId = logObj == null ? null : ((Number) logObj).longValue();
                    return new UndoSnapshotRow(
                            rs.getLong("card_id"),
                            logId,
                            rs.getString("prev_state"),
                            rs.getDouble("prev_ease_factor"),
                            rs.getInt("prev_interval_days"),
                            rs.getInt("prev_repetitions"),
                            rs.getInt("prev_lapses"),
                            rs.getString("prev_due_at"),
                            rs.getString("prev_last_reviewed_at"),
                            getNullableDouble(rs, "prev_fsrs_stability"),
                            getNullableDouble(rs, "prev_fsrs_difficulty"),
                            rs.getString("buried_sibling_ids_json"));
                },
                profileId);
        return rows.stream().findFirst();
    }

    /**
     * Deletes the active profile's stored single-step undo snapshot.
     */
    public void deleteUndoSnapshot() {
        jdbcTemplate.update(
                "DELETE FROM srs_undo_snapshots WHERE profile_id = ?",
                ProfileContext.currentProfileId());
    }

    /**
     * Restores an SRS card's previous scheduling fields from an undo snapshot.
     *
     * @param snapshot undo snapshot to restore
     * @return number of affected rows
     */
    public int restoreCardSchedule(UndoSnapshotRow snapshot) {
        return jdbcTemplate.update(
                "UPDATE srs_cards SET state = ?, ease_factor = ?, interval_days = ?, "
                        + "repetitions = ?, lapses = ?, due_at = ?, last_reviewed_at = ?, "
                        + "fsrs_stability = ?, fsrs_difficulty = ? "
                        + "WHERE id = ? AND profile_id = ?",
                snapshot.prevState(),
                snapshot.prevEaseFactor(),
                snapshot.prevIntervalDays(),
                snapshot.prevRepetitions(),
                snapshot.prevLapses(),
                snapshot.prevDueAt(),
                snapshot.prevLastReviewedAt(),
                snapshot.prevFsrsStability(),
                snapshot.prevFsrsDifficulty(),
                snapshot.cardId(),
                ProfileContext.currentProfileId());
    }

    /**
     * Deletes a single review log entry belonging to the active profile.
     *
     * @param reviewLogId review log primary key
     */
    public void deleteReviewLogById(long reviewLogId) {
        jdbcTemplate.update(
                "DELETE FROM review_logs WHERE id = ? AND profile_id = ?",
                reviewLogId,
                ProfileContext.currentProfileId());
    }

    /**
     * Clears {@code buried_until} on a specific list of sibling card IDs belonging to the active profile.
     *
     * @param cardIds card primary keys to unbury
     * @return number of unburied rows
     */
    public int unburyCardsByIds(List<Long> cardIds) {
        if (cardIds == null || cardIds.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(cardIds.size(), "?"));
        List<Object> params = new ArrayList<>(cardIds.size() + 1);
        params.add(ProfileContext.currentProfileId());
        params.addAll(cardIds);
        return jdbcTemplate.update(
                "UPDATE srs_cards SET buried_until = NULL WHERE profile_id = ? AND id IN (" + placeholders + ")",
                params.toArray());
    }

    /**
     * Buries a card until the given UTC date ({@code YYYY-MM-DD}) for the active profile.
     *
     * @param cardId card primary key
     * @param buriedUntil UTC date string ({@code YYYY-MM-DD})
     * @param leechThreshold active leech threshold
     * @return updated card status, or empty if card does not exist in active profile
     */
    public Optional<CardStatusResponse> buryCard(long cardId, String buriedUntil, int leechThreshold) {
        long profileId = ProfileContext.currentProfileId();
        int updated = jdbcTemplate.update(
                "UPDATE srs_cards SET buried_until = ? WHERE id = ? AND profile_id = ?",
                buriedUntil,
                cardId,
                profileId);
        if (updated == 0) {
            return Optional.empty();
        }
        return findCardStatus(cardId, leechThreshold);
    }

    /**
     * Automatically buries all non-suspended sibling card modes sharing {@code entryId} (excluding
     * {@code cardId}) until {@code buriedUntil} for the active profile.
     *
     * @param cardId card primary key that was just reviewed
     * @param entryId vocabulary entry ID shared by sibling cards
     * @param buriedUntil UTC date string ({@code YYYY-MM-DD}) until which siblings are buried
     * @return number of sibling cards newly buried
     */
    public int burySiblingCards(long cardId, long entryId, String buriedUntil) {
        return burySiblingCardsReturningIds(cardId, entryId, buriedUntil).size();
    }

    /**
     * Automatically buries all non-suspended sibling card modes sharing {@code entryId} (excluding
     * {@code cardId}) until {@code buriedUntil} and returns the IDs of siblings newly buried.
     *
     * @param cardId card primary key that was just reviewed
     * @param entryId vocabulary entry ID shared by sibling cards
     * @param buriedUntil UTC date string ({@code YYYY-MM-DD}) until which siblings are buried
     * @return list of newly buried sibling card IDs
     */
    public List<Long> burySiblingCardsReturningIds(long cardId, long entryId, String buriedUntil) {
        long profileId = ProfileContext.currentProfileId();
        List<Long> siblingIds = jdbcTemplate.queryForList(
                "SELECT id FROM srs_cards "
                        + "WHERE profile_id = ? AND entry_id = ? AND id != ? AND suspended = 0 "
                        + "AND (buried_until IS NULL OR buried_until < ?)",
                Long.class,
                profileId,
                entryId,
                cardId,
                buriedUntil);
        if (siblingIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(siblingIds.size(), "?"));
        List<Object> params = new ArrayList<>(siblingIds.size() + 2);
        params.add(buriedUntil);
        params.add(profileId);
        params.addAll(siblingIds);
        jdbcTemplate.update(
                "UPDATE srs_cards SET buried_until = ? WHERE profile_id = ? AND id IN (" + placeholders + ")",
                params.toArray());
        return siblingIds;
    }

    /**
     * Clears any bury date on a card for the active profile.
     *
     * @param cardId card primary key
     * @param leechThreshold active leech threshold
     * @return updated card status, or empty if card does not exist in active profile
     */
    public Optional<CardStatusResponse> unburyCard(long cardId, int leechThreshold) {
        long profileId = ProfileContext.currentProfileId();
        int updated = jdbcTemplate.update(
                "UPDATE srs_cards SET buried_until = NULL WHERE id = ? AND profile_id = ?",
                cardId,
                profileId);
        if (updated == 0) {
            return Optional.empty();
        }
        return findCardStatus(cardId, leechThreshold);
    }

    /**
     * Sets a card's suspended flag for the active profile.
     *
     * @param cardId card primary key
     * @param suspended whether the card should be suspended
     * @param leechThreshold active leech threshold
     * @return updated card status, or empty if card does not exist in active profile
     */
    public Optional<CardStatusResponse> setSuspended(long cardId, boolean suspended, int leechThreshold) {
        long profileId = ProfileContext.currentProfileId();
        int updated = jdbcTemplate.update(
                "UPDATE srs_cards SET suspended = ? WHERE id = ? AND profile_id = ?",
                suspended ? 1 : 0,
                cardId,
                profileId);
        if (updated == 0) {
            return Optional.empty();
        }
        return findCardStatus(cardId, leechThreshold);
    }

    /**
     * Counts cards matching the card management filter for the active profile.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level optional HSK level filter ({@code 0} for all)
     * @param leechThreshold active leech threshold
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return total matching cards
     */
    public long countManagedCards(String filter, int level, int leechThreshold, String todayUtc) {
        return countManagedCards(filter, level, leechThreshold, todayUtc, null);
    }

    /**
     * Counts cards matching the card management filter and optional keyword query for the active profile.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level optional HSK level filter ({@code 0} for all)
     * @param leechThreshold active leech threshold
     * @param todayUtc current logical study date string ({@code YYYY-MM-DD})
     * @param query optional keyword query matching simplified Hanzi, pinyin, or English definition
     * @return total matching cards
     */
    public long countManagedCards(
            String filter,
            int level,
            int leechThreshold,
            String todayUtc,
            String query) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendManageFilters(sql, params, filter, level, leechThreshold, todayUtc, query);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Lists paginated SRS cards for the card management modal with primary pinyin and definitions.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level optional HSK level filter ({@code 0} for all)
     * @param leechThreshold active leech threshold
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @param limit page size
     * @param offset page offset
     * @return page of {@link ManagedCardDto} items
     */
    public List<ManagedCardDto> findManagedCards(
            String filter,
            int level,
            int leechThreshold,
            String todayUtc,
            int limit,
            int offset) {
        return findManagedCards(filter, level, leechThreshold, todayUtc, null, null, limit, offset);
    }

    /**
     * Lists paginated SRS cards for the card management modal supporting keyword search and sort order.
     *
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level optional HSK level filter ({@code 0} for all)
     * @param leechThreshold active leech threshold
     * @param todayUtc current logical study date string ({@code YYYY-MM-DD})
     * @param query optional keyword query matching simplified Hanzi, pinyin, or English definition
     * @param sort optional sort mode ({@code lapses}, {@code difficulty}, {@code due}, or {@code alpha})
     * @param limit page size
     * @param offset page offset
     * @return page of {@link ManagedCardDto} items
     */
    public List<ManagedCardDto> findManagedCards(
            String filter,
            int level,
            int leechThreshold,
            String todayUtc,
            String query,
            String sort,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                "SELECT c.id, c.entry_id, c.card_type, c.state, c.interval_days, c.ease_factor, "
                        + "c.repetitions, c.lapses, c.suspended, c.buried_until, "
                        + "c.fsrs_stability, c.fsrs_difficulty, c.due_at, c.last_reviewed_at, "
                        + "e.simplified, e.hsk_level "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        appendManageFilters(sql, params, filter, level, leechThreshold, todayUtc, query);
        if ("lapses".equals(sort)) {
            sql.append(" ORDER BY c.lapses DESC, c.due_at ASC");
        } else if ("difficulty".equals(sort)) {
            sql.append(" ORDER BY COALESCE(c.fsrs_difficulty, 0) DESC, c.ease_factor ASC, c.lapses DESC");
        } else if ("due".equals(sort)) {
            sql.append(" ORDER BY c.due_at ASC, e.hsk_level ASC, e.source_order ASC");
        } else if ("alpha".equals(sort)) {
            sql.append(" ORDER BY e.simplified ASC, e.hsk_level ASC");
        } else if ("buried".equals(filter)) {
            sql.append(" ORDER BY c.buried_until ASC, e.hsk_level ASC, e.source_order ASC");
        } else if ("leeches".equals(filter) || "suspended".equals(filter)) {
            sql.append(" ORDER BY c.lapses DESC, e.hsk_level ASC, e.source_order ASC");
        } else {
            sql.append(" ORDER BY c.suspended DESC, c.lapses DESC, c.due_at ASC");
        }
        sql.append(" LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        List<ManagedCardRow> rows = jdbcTemplate.query(sql.toString(), this::mapManagedCardRow, params.toArray());
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, PrimaryReading> primaryReadings = loadPrimaryReadings(
                rows.stream().map(ManagedCardRow::entryId).distinct().toList());

        List<ManagedCardDto> results = new ArrayList<>(rows.size());
        for (ManagedCardRow r : rows) {
            PrimaryReading reading = primaryReadings.get(r.entryId());
            results.add(new ManagedCardDto(
                    r.cardId(),
                    r.entryId(),
                    r.simplified(),
                    r.hskLevel(),
                    reading != null ? reading.pinyinTone() : "",
                    reading != null ? reading.definition() : "",
                    r.cardType(),
                    r.state(),
                    r.intervalDays(),
                    r.easeFactor(),
                    r.repetitions(),
                    r.lapses(),
                    r.lapses() >= leechThreshold,
                    r.suspended(),
                    r.buriedUntil(),
                    r.fsrsStability(),
                    r.fsrsDifficulty(),
                    r.dueAt(),
                    r.lastReviewedAt()));
        }
        return results;
    }

    /**
     * Loads a card's current status flags for the active profile.
     *
     * @param cardId card primary key
     * @param leechThreshold active leech threshold
     * @return optional {@link CardStatusResponse}
     */
    private Optional<CardStatusResponse> findCardStatus(long cardId, int leechThreshold) {
        List<CardStatusResponse> rows = jdbcTemplate.query(
                "SELECT id, suspended, buried_until, lapses FROM srs_cards WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> new CardStatusResponse(
                        rs.getLong("id"),
                        rs.getInt("suspended") == 1,
                        rs.getString("buried_until"),
                        rs.getInt("lapses") >= leechThreshold),
                cardId,
                ProfileContext.currentProfileId());
        return rows.stream().findFirst();
    }

    /**
     * Queries either due non-new cards (including 20-minute learn-ahead for {@code learning} and
     * {@code relearning} cards) or unseen new cards matching filters, excluding suspended and buried
     * cards and optionally deduplicating sibling cards sharing the same {@code entry_id}.
     *
     * @param level HSK level filter
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param selectNew {@code true} to select {@code new} cards, {@code false} for due cards
     * @param limit max rows
     * @param seenEntryIds optional mutable set of entry IDs to deduplicate siblings across queries
     * @param now current UTC timestamp
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return base card rows
     */
    private List<CardRow> queryCardRows(
            int level,
            String cardType,
            Long listId,
            boolean selectNew,
            int limit,
            Set<Long> seenEntryIds,
            Instant now,
            String todayUtc) {
        if (limit <= 0) {
            return List.of();
        }
        int fetchLimit = seenEntryIds != null ? Math.min(limit * 4, 500) : limit;
        StringBuilder sql = new StringBuilder(
                "SELECT c.id, c.entry_id, c.card_type, c.state, c.interval_days, c.ease_factor, "
                        + "c.repetitions, c.lapses, c.suspended, c.buried_until, "
                        + "c.fsrs_stability, c.fsrs_difficulty, e.simplified, e.hsk_level "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        if (selectNew) {
            sql.append("c.state = 'new' ");
        } else {
            Instant learnAhead = now.plus(Duration.ofMinutes(20));
            sql.append("((c.state IN ('learning', 'relearning') AND c.due_at <= ?) "
                    + "OR (c.state = 'review' AND c.due_at <= ?)) ");
            params.add(learnAhead.toString());
            params.add(now.toString());
        }
        appendActivePredicate(sql, params, todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        if (selectNew) {
            sql.append(" ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT ?");
        } else {
            sql.append(" ORDER BY CASE WHEN c.state IN ('learning', 'relearning') THEN 0 ELSE 1 END ASC, "
                    + "c.due_at ASC LIMIT ?");
        }
        params.add(fetchLimit);

        List<CardRow> rawRows = jdbcTemplate.query(sql.toString(), this::mapCardRow, params.toArray());
        if (seenEntryIds == null) {
            return rawRows;
        }
        return dedupeByEntryId(rawRows, seenEntryIds, limit);
    }

    /**
     * Filters card rows in order so at most one card mode per vocabulary {@code entry_id} is kept,
     * stopping once {@code limit} rows have been selected.
     *
     * @param rows candidate card rows in priority order
     * @param seenEntryIds mutable set tracking already-selected entry IDs
     * @param limit maximum rows to return
     * @return deduplicated card rows
     */
    private List<CardRow> dedupeByEntryId(List<CardRow> rows, Set<Long> seenEntryIds, int limit) {
        List<CardRow> result = new ArrayList<>(Math.min(rows.size(), limit));
        for (CardRow row : rows) {
            if (seenEntryIds.add(row.entryId())) {
                result.add(row);
                if (result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    /**
     * Queries active leech cards ordered by highest lapse count first.
     *
     * @param level HSK level filter
     * @param cardType card type filter
     * @param listId optional custom word list ID
     * @param leechThreshold lapse threshold
     * @param limit max rows
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     * @return base leech card rows
     */
    private List<CardRow> queryLeechCardRows(
            int level,
            String cardType,
            Long listId,
            int leechThreshold,
            int limit,
            String todayUtc) {
        if (limit <= 0) {
            return List.of();
        }
        StringBuilder sql = new StringBuilder(
                "SELECT c.id, c.entry_id, c.card_type, c.state, c.interval_days, c.ease_factor, "
                        + "c.repetitions, c.lapses, c.suspended, c.buried_until, "
                        + "c.fsrs_stability, c.fsrs_difficulty, e.simplified, e.hsk_level "
                        + "FROM srs_cards c INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "WHERE c.profile_id = ? AND c.lapses >= ? ");
        List<Object> params = new ArrayList<>();
        params.add(ProfileContext.currentProfileId());
        params.add(leechThreshold);
        appendActivePredicate(sql, params, todayUtc);
        appendScopeFilters(sql, params, level, cardType, listId);
        sql.append(" ORDER BY c.lapses DESC, c.due_at ASC LIMIT ?");
        params.add(limit);

        return jdbcTemplate.query(sql.toString(), this::mapCardRow, params.toArray());
    }

    /**
     * Appends the active-card predicate excluding suspended cards and cards buried past today (UTC).
     *
     * @param sql SQL string builder
     * @param params bind parameter list
     * @param todayUtc current UTC date string ({@code YYYY-MM-DD})
     */
    private void appendActivePredicate(StringBuilder sql, List<Object> params, String todayUtc) {
        sql.append("AND c.suspended = 0 AND (c.buried_until IS NULL OR c.buried_until <= ?)");
        params.add(todayUtc);
    }

    /**
     * Appends HSK level, card type, and optional custom word list predicates to a parameterized SQL builder.
     *
     * @param sql SQL string builder
     * @param params bind parameter list
     * @param level HSK level filter ({@code 0} for all)
     * @param cardType card type filter ({@code all} or specific mode)
     * @param listId optional custom word list ID filter
     */
    private void appendScopeFilters(
            StringBuilder sql,
            List<Object> params,
            int level,
            String cardType,
            Long listId) {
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
        if (listId != null) {
            sql.append(" AND EXISTS ("
                    + "SELECT 1 FROM word_list_items wli "
                    + "INNER JOIN word_lists wl ON wl.id = wli.list_id "
                    + "WHERE wli.list_id = ? AND wl.profile_id = ? AND wli.entry_id = c.entry_id"
                    + ")");
            params.add(listId);
            params.add(ProfileContext.currentProfileId());
        }
    }

    /**
     * Appends filter predicates for the card management browser.
     *
     * @param sql SQL string builder
     * @param params bind parameter list
     * @param filter filter token ({@code all}, {@code leeches}, {@code suspended}, or {@code buried})
     * @param level HSK level filter ({@code 0} for all)
     * @param leechThreshold active leech threshold
     * @param todayUtc current logical study date string ({@code YYYY-MM-DD})
     * @param query optional keyword query matching Hanzi, pinyin, or English definition
     */
    private void appendManageFilters(
            StringBuilder sql,
            List<Object> params,
            String filter,
            int level,
            int leechThreshold,
            String todayUtc,
            String query) {
        if (level > 0) {
            sql.append(" AND e.hsk_level = ?");
            params.add(level);
        }
        if ("leeches".equals(filter)) {
            sql.append(" AND c.lapses >= ?");
            params.add(leechThreshold);
        } else if ("suspended".equals(filter)) {
            sql.append(" AND c.suspended = 1");
        } else if ("buried".equals(filter)) {
            sql.append(" AND c.buried_until IS NOT NULL AND c.buried_until > ?");
            params.add(todayUtc);
        }
        if (query != null && !query.isBlank()) {
            String like = "%" + query.trim().toLowerCase(java.util.Locale.ROOT) + "%";
            sql.append(" AND (LOWER(e.simplified) LIKE ? OR EXISTS ("
                    + "SELECT 1 FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                    + "AND (LOWER(r.pinyin_plain) LIKE ? OR LOWER(r.pinyin_tone) LIKE ? "
                    + "OR LOWER(r.full_definition) LIKE ?)))");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
    }

    /**
     * Hydrates base card rows with readings, individual CJK character lists, up to 2 example phrases,
     * and leech/status/FSRS fields.
     *
     * @param rows base card rows
     * @param leechThreshold active profile's leech threshold
     * @return hydrated {@link FlashcardItem} list
     */
    private List<FlashcardItem> hydrateCards(List<CardRow> rows, int leechThreshold) {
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
                    phrasesByEntry.getOrDefault(r.entryId(), List.of()),
                    r.lapses() >= leechThreshold,
                    r.suspended(),
                    r.buriedUntil(),
                    r.fsrsStability(),
                    r.fsrsDifficulty()));
        }
        return items;
    }

    /**
     * Loads the primary reading (pinyin and concise definition) for each requested HSK entry ID.
     *
     * @param entryIds distinct HSK entry IDs
     * @return map of entry ID to primary reading
     */
    private Map<Long, PrimaryReading> loadPrimaryReadings(List<Long> entryIds) {
        if (entryIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(entryIds.size(), "?"));
        Map<Long, PrimaryReading> map = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT entry_id, pinyin_tone, definition "
                        + "FROM hsk_entry_readings WHERE entry_id IN (" + placeholders + ") "
                        + "ORDER BY is_primary DESC, id ASC",
                rs -> {
                    long entryId = rs.getLong("entry_id");
                    map.putIfAbsent(entryId, new PrimaryReading(
                            rs.getString("pinyin_tone"),
                            rs.getString("definition")));
                },
                entryIds.toArray());
        return map;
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
                rs.getInt("suspended") == 1,
                rs.getString("buried_until"),
                getNullableDouble(rs, "fsrs_stability"),
                getNullableDouble(rs, "fsrs_difficulty"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"));
    }

    /**
     * Maps a JDBC row into a {@link ManagedCardRow}.
     *
     * @param rs result set positioned on a row
     * @param rowNum row index
     * @return mapped {@link ManagedCardRow}
     * @throws SQLException if column reading fails
     */
    private ManagedCardRow mapManagedCardRow(ResultSet rs, int rowNum) throws SQLException {
        return new ManagedCardRow(
                rs.getLong("id"),
                rs.getLong("entry_id"),
                rs.getString("card_type"),
                rs.getString("state"),
                rs.getInt("interval_days"),
                rs.getDouble("ease_factor"),
                rs.getInt("repetitions"),
                rs.getInt("lapses"),
                rs.getInt("suspended") == 1,
                rs.getString("buried_until"),
                getNullableDouble(rs, "fsrs_stability"),
                getNullableDouble(rs, "fsrs_difficulty"),
                rs.getString("due_at"),
                rs.getString("last_reviewed_at"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"));
    }

    /**
     * Reads a nullable SQLite {@code REAL} column as a boxed {@link Double}.
     *
     * @param rs result set positioned on a row
     * @param column column name
     * @return boxed double or {@code null} if SQL {@code NULL}
     * @throws SQLException if column reading fails
     */
    private Double getNullableDouble(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        if (value == null) {
            return null;
        }
        return ((Number) value).doubleValue();
    }

    /**
     * Parses a nullable ISO-8601 UTC timestamp string into an {@link Instant}.
     *
     * @param raw timestamp string or {@code null}
     * @return parsed {@link Instant} or {@code null}
     */
    private Instant parseNullableInstant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (java.time.format.DateTimeParseException ex) {
            return null;
        }
    }

    /**
     * Parses a required ISO-8601 UTC timestamp string into an {@link Instant}, falling back to
     * {@code fallback} if the stored value is blank or malformed.
     *
     * @param raw timestamp string
     * @param fallback fallback {@link Instant} when parsing fails
     * @return parsed {@link Instant} or {@code fallback}
     */
    private Instant parseRequiredInstantOrDefault(String raw, Instant fallback) {
        Instant parsed = parseNullableInstant(raw);
        return parsed != null ? parsed : fallback;
    }

    /**
     * Persisted user settings row for a learner profile.
     *
     * @param dailyNewLimit daily new-card cap
     * @param dailyReviewLimit daily review cap
     * @param preferredScheduler preferred scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leeches
     * @param burySiblings whether reviewing a card automatically buries its sibling modes
     * @param rolloverHour local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
     * @param updatedAt ISO-8601 UTC update timestamp, or {@code null} if default
     */
    public record UserSettingsRow(
            int dailyNewLimit,
            int dailyReviewLimit,
            String preferredScheduler,
            int leechThreshold,
            boolean burySiblings,
            int rolloverHour,
            int timezoneOffsetMinutes,
            String updatedAt) {

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true} and rollover
         * fields to UTC midnight.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduler
         * @param leechThreshold lapse threshold flagging leeches
         * @param updatedAt ISO-8601 UTC update timestamp
         */
        public UserSettingsRow(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                String updatedAt) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    DEFAULT_BURY_SIBLINGS, DEFAULT_ROLLOVER_HOUR, DEFAULT_TIMEZONE_OFFSET_MINUTES, updatedAt);
        }

        /**
         * Backward-compatible constructor defaulting rollover fields to UTC midnight.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduler
         * @param leechThreshold lapse threshold flagging leeches
         * @param burySiblings whether reviewing a card automatically buries its sibling modes
         * @param updatedAt ISO-8601 UTC update timestamp
         */
        public UserSettingsRow(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                boolean burySiblings,
                String updatedAt) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    burySiblings, DEFAULT_ROLLOVER_HOUR, DEFAULT_TIMEZONE_OFFSET_MINUTES, updatedAt);
        }
    }

    /**
     * Durable single-step undo snapshot persisted for a learner profile's last flashcard review.
     *
     * @param cardId card primary key
     * @param reviewLogId optional review log ID to remove on undo
     * @param prevState previous lifecycle state
     * @param prevEaseFactor previous SM-2 ease factor
     * @param prevIntervalDays previous interval in days
     * @param prevRepetitions previous repetition count
     * @param prevLapses previous lapse count
     * @param prevDueAt previous ISO-8601 due timestamp
     * @param prevLastReviewedAt previous ISO-8601 last reviewed timestamp, or {@code null}
     * @param prevFsrsStability previous FSRS stability, or {@code null}
     * @param prevFsrsDifficulty previous FSRS difficulty, or {@code null}
     * @param buriedSiblingIdsJson JSON array of sibling card IDs newly buried by that review
     */
    public record UndoSnapshotRow(
            long cardId,
            Long reviewLogId,
            String prevState,
            double prevEaseFactor,
            int prevIntervalDays,
            int prevRepetitions,
            int prevLapses,
            String prevDueAt,
            String prevLastReviewedAt,
            Double prevFsrsStability,
            Double prevFsrsDifficulty,
            String buriedSiblingIdsJson) {
    }

    /**
     * Persisted scheduling state of an SRS card including entry ID and optional FSRS columns.
     *
     * @param cardId card primary key
     * @param entryId vocabulary entry ID
     * @param state lifecycle state
     * @param easeFactor SM-2 ease factor
     * @param intervalDays current scheduled interval in days
     * @param repetitions consecutive successful review count
     * @param lapses historical lapse count
     * @param dueAt next scheduled due timestamp
     * @param lastReviewedAt timestamp of most recent review, or {@code null}
     * @param fsrsStability persisted FSRS stability in days, or {@code null}
     * @param fsrsDifficulty persisted FSRS difficulty, or {@code null}
     */
    public record StoredCardSchedule(
            long cardId,
            long entryId,
            String state,
            double easeFactor,
            int intervalDays,
            int repetitions,
            int lapses,
            Instant dueAt,
            Instant lastReviewedAt,
            Double fsrsStability,
            Double fsrsDifficulty) {

        /**
         * Backward-compatible constructor omitting {@code entryId}.
         *
         * @param cardId card primary key
         * @param state lifecycle state
         * @param easeFactor SM-2 ease factor
         * @param intervalDays current scheduled interval in days
         * @param repetitions consecutive successful review count
         * @param lapses historical lapse count
         * @param dueAt next scheduled due timestamp
         * @param lastReviewedAt timestamp of most recent review, or {@code null}
         * @param fsrsStability persisted FSRS stability in days, or {@code null}
         * @param fsrsDifficulty persisted FSRS difficulty, or {@code null}
         */
        public StoredCardSchedule(
                long cardId,
                String state,
                double easeFactor,
                int intervalDays,
                int repetitions,
                int lapses,
                Instant dueAt,
                Instant lastReviewedAt,
                Double fsrsStability,
                Double fsrsDifficulty) {
            this(cardId, 0L, state, easeFactor, intervalDays, repetitions, lapses,
                    dueAt, lastReviewedAt, fsrsStability, fsrsDifficulty);
        }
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
     * @param suspended whether the card is suspended
     * @param buriedUntil optional UTC date until which the card is buried
     * @param fsrsStability optional persisted FSRS stability
     * @param fsrsDifficulty optional persisted FSRS difficulty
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
            boolean suspended,
            String buriedUntil,
            Double fsrsStability,
            Double fsrsDifficulty,
            String simplified,
            int hskLevel) {
    }

    /**
     * Internal projection for managed card listing rows.
     *
     * @param cardId card primary key
     * @param entryId HSK entry ID
     * @param cardType card mode
     * @param state lifecycle state
     * @param intervalDays current interval in days
     * @param easeFactor current ease factor
     * @param repetitions consecutive repetitions
     * @param lapses lapse count
     * @param suspended whether the card is suspended
     * @param buriedUntil optional UTC date until which the card is buried
     * @param fsrsStability optional persisted FSRS stability
     * @param fsrsDifficulty optional persisted FSRS difficulty
     * @param dueAt ISO-8601 due timestamp
     * @param lastReviewedAt optional ISO-8601 last reviewed timestamp
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level
     */
    private record ManagedCardRow(
            long cardId,
            long entryId,
            String cardType,
            String state,
            int intervalDays,
            double easeFactor,
            int repetitions,
            int lapses,
            boolean suspended,
            String buriedUntil,
            Double fsrsStability,
            Double fsrsDifficulty,
            String dueAt,
            String lastReviewedAt,
            String simplified,
            int hskLevel) {
    }

    /**
     * Primary reading tuple for lightweight card hydration.
     *
     * @param pinyinTone tone-marked pinyin
     * @param definition concise English definition
     */
    private record PrimaryReading(String pinyinTone, String definition) {
    }
}
