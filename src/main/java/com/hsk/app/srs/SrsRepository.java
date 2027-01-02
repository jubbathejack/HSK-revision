package com.hsk.app.srs;

import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.dictionary.DictionaryModels.ReadingDto;
import com.hsk.app.dictionary.DictionaryRepository;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.srs.SrsModels.CardStatusResponse;
import com.hsk.app.srs.SrsModels.FacetCardSummaryDto;
import com.hsk.app.srs.SrsModels.FlashcardItem;
import com.hsk.app.srs.SrsModels.ManagedCardDto;
import com.hsk.app.srs.SrsModels.MinedContextDto;
import com.hsk.app.srs.SrsScheduler.CardSchedule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository for enrolling, querying, managing, and updating spaced-repetition flashcards,
 * unified word records, review logs, and per-profile SRS settings.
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
     * Default facet list enrolled for newly mined or added vocabulary words.
     */
    public static final List<String> DEFAULT_FACETS = List.of("recognition");

    /**
     * Serialized JSON form of {@link #DEFAULT_FACETS}.
     */
    public static final String DEFAULT_FACETS_JSON = "[\"recognition\"]";

    /**
     * Default FSRS desired retention probability.
     */
    public static final double DEFAULT_DESIRED_RETENTION = 0.90;

    /**
     * Shared Jackson 3 mapper for encoding and decoding JSON facet arrays.
     */
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    /**
     * Allowed facet card mode whitelist.
     */
    private static final Set<String> VALID_FACETS = Set.of(
            "recognition", "recall", "handwriting", "dictation", "listening", "speaking", "cloze", "tone_draw");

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
                        + "bury_siblings, rollover_hour, timezone_offset_minutes, default_facets_json, "
                        + "desired_retention, updated_at "
                        + "FROM user_settings WHERE profile_id = ?",
                (rs, rowNum) -> {
                    double rawRetention = rs.getDouble("desired_retention");
                    double retention = rs.wasNull() || !Double.isFinite(rawRetention)
                            ? DEFAULT_DESIRED_RETENTION
                            : Math.clamp(rawRetention, 0.70, 0.97);
                    return new UserSettingsRow(
                            rs.getInt("daily_new_limit"),
                            rs.getInt("daily_review_limit"),
                            rs.getString("preferred_scheduler"),
                            rs.getInt("leech_threshold"),
                            rs.getInt("bury_siblings") != 0,
                            rs.getInt("rollover_hour"),
                            rs.getInt("timezone_offset_minutes"),
                            parseFacetListJson(rs.getString("default_facets_json"), DEFAULT_FACETS),
                            retention,
                            rs.getString("updated_at"));
                },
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
                    DEFAULT_FACETS,
                    DEFAULT_DESIRED_RETENTION,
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
                DEFAULT_FACETS,
                DEFAULT_DESIRED_RETENTION,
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
                DEFAULT_FACETS,
                DEFAULT_DESIRED_RETENTION,
                now);
    }

    /**
     * Inserts or updates SRS settings for the active profile including daily rollover hour and
     * timezone offset, preserving default facets and retention probability.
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
        return upsertUserSettings(
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings,
                rolloverHour,
                timezoneOffsetMinutes,
                DEFAULT_FACETS,
                DEFAULT_DESIRED_RETENTION,
                now);
    }

    /**
     * Inserts or updates SRS settings for the active profile including daily rollover hour,
     * timezone offset, default facets for new words, and FSRS target retention probability.
     *
     * @param dailyNewLimit daily new-card cap
     * @param dailyReviewLimit daily review cap
     * @param preferredScheduler preferred scheduler ({@code sm2} or {@code fsrs})
     * @param leechThreshold lapse threshold flagging leeches
     * @param burySiblings whether reviewing a card automatically buries its sibling modes
     * @param rolloverHour local daily rollover hour ({@code 0..6})
     * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
     * @param defaultFacets default facets for newly added words
     * @param desiredRetention FSRS target recall retention probability ({@code 0.70..0.97})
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
            List<String> defaultFacets,
            double desiredRetention,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        int safeRollover = Math.clamp(rolloverHour, 0, 6);
        int safeOffset = Math.clamp(timezoneOffsetMinutes, -720, 840);
        List<String> safeFacets = sanitizeFacetList(defaultFacets, DEFAULT_FACETS);
        String facetsJson = writeFacetListJson(safeFacets);
        double safeRetention = Double.isFinite(desiredRetention)
                ? Math.clamp(desiredRetention, 0.70, 0.97)
                : DEFAULT_DESIRED_RETENTION;
        String updatedAt = now.toString();
        jdbcTemplate.update(
                "INSERT INTO user_settings "
                        + "(profile_id, daily_new_limit, daily_review_limit, preferred_scheduler, "
                        + "leech_threshold, bury_siblings, rollover_hour, timezone_offset_minutes, "
                        + "default_facets_json, desired_retention, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id) DO UPDATE SET "
                        + "daily_new_limit = excluded.daily_new_limit, "
                        + "daily_review_limit = excluded.daily_review_limit, "
                        + "preferred_scheduler = excluded.preferred_scheduler, "
                        + "leech_threshold = excluded.leech_threshold, "
                        + "bury_siblings = excluded.bury_siblings, "
                        + "rollover_hour = excluded.rollover_hour, "
                        + "timezone_offset_minutes = excluded.timezone_offset_minutes, "
                        + "default_facets_json = excluded.default_facets_json, "
                        + "desired_retention = excluded.desired_retention, "
                        + "updated_at = excluded.updated_at",
                profileId,
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings ? 1 : 0,
                safeRollover,
                safeOffset,
                facetsJson,
                safeRetention,
                updatedAt);
        return new UserSettingsRow(
                dailyNewLimit,
                dailyReviewLimit,
                preferredScheduler,
                leechThreshold,
                burySiblings,
                safeRollover,
                safeOffset,
                safeFacets,
                safeRetention,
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
     * Enrolls a single HSK entry into the specified card type if not already present and ensures
     * its parent {@code srs_words} record is synchronized.
     *
     * @param entryId HSK entry primary key
     * @param cardType card mode ({@code recognition}, {@code recall}, {@code handwriting}, {@code dictation},
     *                 {@code listening}, {@code speaking}, or {@code cloze})
     * @param now current UTC timestamp
     * @return number of inserted rows ({@code 0} or {@code 1})
     */
    public int enrollEntry(long entryId, String cardType, Instant now) {
        int inserted = jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                        + "SELECT ?, id, ?, 'new', ? FROM hsk_entries WHERE id = ?",
                ProfileContext.currentProfileId(),
                cardType,
                now.toString(),
                entryId);
        if (inserted > 0) {
            syncWordFromCards(entryId, now);
        }
        return inserted;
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
                inserted += jdbcTemplate.update(
                        "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                                + "SELECT ?, id, ?, 'new', ? FROM hsk_entries WHERE id = ?",
                        ProfileContext.currentProfileId(),
                        cardType,
                        now.toString(),
                        entryId);
            }
        }
        if (inserted > 0) {
            syncMissingWordsForProfile(now);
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
        int inserted = jdbcTemplate.update(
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
        if (inserted > 0) {
            syncMissingWordsForProfile(now);
        }
        return inserted;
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
        int inserted = jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards (profile_id, entry_id, card_type, state, due_at) "
                        + "SELECT ?, id, ?, 'new', ? FROM hsk_entries WHERE hsk_level = ?",
                ProfileContext.currentProfileId(),
                cardType,
                now.toString(),
                level);
        if (inserted > 0) {
            syncMissingWordsForProfile(now);
        }
        return inserted;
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
                        + "c.fsrs_stability, c.fsrs_difficulty, "
                        + "c.mined_sentence_zh, c.mined_sentence_pinyin, c.mined_sentence_en, "
                        + "c.mined_audio_key, c.mined_source_title, "
                        + "COALESCE(w.mastery_tier, 'seen') AS word_mastery_tier, "
                        + "e.simplified, e.hsk_level "
                        + "FROM srs_cards c "
                        + "INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "LEFT JOIN srs_words w ON w.profile_id = c.profile_id AND w.entry_id = c.entry_id "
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
     * Loads a card's full persisted scheduling state (including entry ID, card type, FSRS stability,
     * difficulty, and last review timestamp) scoped to the active profile.
     *
     * @param cardId card primary key
     * @return optional stored scheduling snapshot
     */
    public Optional<StoredCardSchedule> findStoredCardSchedule(long cardId) {
        List<StoredCardSchedule> rows = jdbcTemplate.query(
                "SELECT id, entry_id, card_type, state, ease_factor, interval_days, repetitions, lapses, due_at, "
                        + "last_reviewed_at, fsrs_stability, fsrs_difficulty "
                        + "FROM srs_cards WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> new StoredCardSchedule(
                        rs.getLong("id"),
                        rs.getLong("entry_id"),
                        rs.getString("card_type"),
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
                "SELECT id, entry_id, card_type, state, ease_factor, interval_days, repetitions, lapses, due_at, "
                        + "last_reviewed_at, fsrs_stability, fsrs_difficulty "
                        + "FROM srs_cards WHERE profile_id = ? AND id IN (" + placeholders + ")",
                rs -> {
                    StoredCardSchedule snap = new StoredCardSchedule(
                            rs.getLong("id"),
                            rs.getLong("entry_id"),
                            rs.getString("card_type"),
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
     * Automatically buries non-suspended sibling cards sharing {@code entryId} whose
     * {@code card_type} is in {@code targetCardTypes} (excluding {@code cardId}) until
     * {@code buriedUntil}, returning the newly buried card IDs.
     *
     * @param cardId card primary key that was just reviewed
     * @param entryId vocabulary entry ID shared by sibling cards
     * @param targetCardTypes set of sibling facet card types eligible for burying
     * @param buriedUntil logical study date string ({@code YYYY-MM-DD}) until which siblings are buried
     * @return list of newly buried sibling card IDs
     */
    public List<Long> burySiblingCardsByTypesReturningIds(
            long cardId,
            long entryId,
            Set<String> targetCardTypes,
            String buriedUntil) {
        if (targetCardTypes == null || targetCardTypes.isEmpty()) {
            return List.of();
        }
        long profileId = ProfileContext.currentProfileId();
        List<String> types = new ArrayList<>(targetCardTypes);
        String typePlaceholders = String.join(",", Collections.nCopies(types.size(), "?"));
        List<Object> selectParams = new ArrayList<>(types.size() + 4);
        selectParams.add(profileId);
        selectParams.add(entryId);
        selectParams.add(cardId);
        selectParams.add(buriedUntil);
        selectParams.addAll(types);

        List<Long> siblingIds = jdbcTemplate.queryForList(
                "SELECT id FROM srs_cards "
                        + "WHERE profile_id = ? AND entry_id = ? AND id != ? AND suspended = 0 "
                        + "AND (buried_until IS NULL OR buried_until < ?) "
                        + "AND card_type IN (" + typePlaceholders + ")",
                Long.class,
                selectParams.toArray());
        if (siblingIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(siblingIds.size(), "?"));
        List<Object> updateParams = new ArrayList<>(siblingIds.size() + 2);
        updateParams.add(buriedUntil);
        updateParams.add(profileId);
        updateParams.addAll(siblingIds);
        jdbcTemplate.update(
                "UPDATE srs_cards SET buried_until = ? WHERE profile_id = ? AND id IN (" + placeholders + ")",
                updateParams.toArray());
        return siblingIds;
    }

    /**
     * Gently nudges active future-due {@code review} sibling cards in {@code targetCardTypes} forward
     * by a capped percentage (+15%, clamped to 1–7 days) and boosts FSRS stability by 12% when present.
     *
     * @param entryId vocabulary entry ID shared by sibling facets
     * @param targetCardTypes sibling facet types eligible for cross-skill boost
     * @param now current UTC timestamp
     * @return count of sibling cards nudged forward
     */
    public int nudgeSiblingCards(long entryId, Set<String> targetCardTypes, Instant now) {
        if (targetCardTypes == null || targetCardTypes.isEmpty()) {
            return 0;
        }
        long profileId = ProfileContext.currentProfileId();
        List<String> types = new ArrayList<>(targetCardTypes);
        String typePlaceholders = String.join(",", Collections.nCopies(types.size(), "?"));
        List<Object> params = new ArrayList<>(types.size() + 3);
        params.add(profileId);
        params.add(entryId);
        params.add(now.toString());
        params.addAll(types);

        List<NudgeCandidateRow> candidates = jdbcTemplate.query(
                "SELECT id, interval_days, due_at, fsrs_stability FROM srs_cards "
                        + "WHERE profile_id = ? AND entry_id = ? AND suspended = 0 "
                        + "AND state = 'review' AND interval_days >= 1 AND due_at > ? "
                        + "AND card_type IN (" + typePlaceholders + ")",
                (rs, rowNum) -> new NudgeCandidateRow(
                        rs.getLong("id"),
                        rs.getInt("interval_days"),
                        parseRequiredInstantOrDefault(rs.getString("due_at"), now),
                        getNullableDouble(rs, "fsrs_stability")),
                params.toArray());
        if (candidates.isEmpty()) {
            return 0;
        }
        int nudged = 0;
        for (NudgeCandidateRow candidate : candidates) {
            int deltaDays = (int) Math.clamp(Math.round(candidate.intervalDays() * 0.15), 1L, 7L);
            int nextInterval = candidate.intervalDays() + deltaDays;
            Instant nextDueAt = candidate.dueAt().plus(deltaDays, ChronoUnit.DAYS);
            Double nextStability = candidate.fsrsStability() != null
                    ? Math.round(candidate.fsrsStability() * 1.12 * 10000.0) / 10000.0
                    : null;
            nudged += jdbcTemplate.update(
                    "UPDATE srs_cards SET interval_days = ?, due_at = ?, fsrs_stability = ? "
                            + "WHERE id = ? AND profile_id = ?",
                    nextInterval,
                    nextDueAt.toString(),
                    nextStability,
                    candidate.cardId(),
                    profileId);
        }
        return nudged;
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
                        + "c.fsrs_stability, c.fsrs_difficulty, "
                        + "c.mined_sentence_zh, c.mined_sentence_pinyin, c.mined_sentence_en, "
                        + "c.mined_audio_key, c.mined_source_title, "
                        + "COALESCE(w.mastery_tier, 'seen') AS word_mastery_tier, "
                        + "e.simplified, e.hsk_level "
                        + "FROM srs_cards c "
                        + "INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "LEFT JOIN srs_words w ON w.profile_id = c.profile_id AND w.entry_id = c.entry_id "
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
                        + "c.fsrs_stability, c.fsrs_difficulty, "
                        + "c.mined_sentence_zh, c.mined_sentence_pinyin, c.mined_sentence_en, "
                        + "c.mined_audio_key, c.mined_source_title, "
                        + "COALESCE(w.mastery_tier, 'seen') AS word_mastery_tier, "
                        + "e.simplified, e.hsk_level "
                        + "FROM srs_cards c "
                        + "INNER JOIN hsk_entries e ON e.id = c.entry_id "
                        + "LEFT JOIN srs_words w ON w.profile_id = c.profile_id AND w.entry_id = c.entry_id "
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
        if (VALID_FACETS.contains(cardType)) {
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
                    r.fsrsDifficulty(),
                    Map.of(),
                    r.minedContext(),
                    r.wordMasteryTier()));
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
        MinedContextDto minedContext = buildMinedContext(
                rs.getString("mined_sentence_zh"),
                rs.getString("mined_sentence_pinyin"),
                rs.getString("mined_sentence_en"),
                rs.getString("mined_audio_key"),
                rs.getString("mined_source_title"));
        String masteryTier = rs.getString("word_mastery_tier");
        if (masteryTier == null || masteryTier.isBlank()) {
            masteryTier = "seen";
        }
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
                rs.getInt("hsk_level"),
                minedContext,
                masteryTier);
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
     * Checks whether the given HSK vocabulary entry exists in {@code hsk_entries}.
     *
     * @param entryId HSK entry primary key
     * @return {@code true} if the entry exists
     */
    public boolean hskEntryExists(long entryId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM hsk_entries WHERE id = ?",
                Long.class,
                entryId);
        return count != null && count > 0;
    }

    /**
     * Loads the unified {@code srs_words} record for a vocabulary entry in the active profile.
     *
     * @param entryId HSK entry primary key
     * @return optional {@link WordRow}
     */
    public Optional<WordRow> findWord(long entryId) {
        long profileId = ProfileContext.currentProfileId();
        List<WordRow> rows = jdbcTemplate.query(
                "SELECT id, entry_id, enabled_facets_json, mastery_tier, marked_known, "
                        + "first_seen_at, burned_at, updated_at "
                        + "FROM srs_words WHERE profile_id = ? AND entry_id = ?",
                (rs, rowNum) -> new WordRow(
                        rs.getLong("id"),
                        rs.getLong("entry_id"),
                        parseFacetListJson(rs.getString("enabled_facets_json"), List.of()),
                        rs.getString("mastery_tier"),
                        rs.getInt("marked_known") != 0,
                        rs.getString("first_seen_at"),
                        rs.getString("burned_at"),
                        rs.getString("updated_at")),
                profileId,
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Loads all enrolled facet cards belonging to a vocabulary entry in the active profile.
     *
     * @param entryId HSK entry primary key
     * @return ordered list of {@link FacetCardSummaryDto}
     */
    public List<FacetCardSummaryDto> findFacetsForEntry(long entryId) {
        long profileId = ProfileContext.currentProfileId();
        return jdbcTemplate.query(
                "SELECT id, card_type, state, interval_days, repetitions, lapses, suspended, "
                        + "buried_until, due_at, fsrs_stability, fsrs_difficulty, "
                        + "mined_sentence_zh, mined_sentence_pinyin, mined_sentence_en, "
                        + "mined_audio_key, mined_source_title "
                        + "FROM srs_cards WHERE profile_id = ? AND entry_id = ? "
                        + "ORDER BY card_type ASC",
                (rs, rowNum) -> new FacetCardSummaryDto(
                        rs.getLong("id"),
                        rs.getString("card_type"),
                        rs.getString("state"),
                        rs.getInt("interval_days"),
                        rs.getInt("repetitions"),
                        rs.getInt("lapses"),
                        rs.getInt("suspended") != 0,
                        rs.getString("buried_until"),
                        rs.getString("due_at"),
                        getNullableDouble(rs, "fsrs_stability"),
                        getNullableDouble(rs, "fsrs_difficulty"),
                        buildMinedContext(
                                rs.getString("mined_sentence_zh"),
                                rs.getString("mined_sentence_pinyin"),
                                rs.getString("mined_sentence_en"),
                                rs.getString("mined_audio_key"),
                                rs.getString("mined_source_title"))),
                profileId,
                entryId);
    }

    /**
     * Inserts or updates a unified {@code srs_words} row for the active profile and returns its ID.
     *
     * @param entryId HSK entry primary key
     * @param enabledFacets ordered list of enabled facet names
     * @param masteryTier unified mastery tier
     * @param markedKnown whether the learner marked this word as already known
     * @param burnedAt optional ISO-8601 UTC timestamp when the word reached {@code burned}
     * @param now current UTC timestamp
     * @return primary key of the {@code srs_words} row
     */
    public long upsertWord(
            long entryId,
            List<String> enabledFacets,
            String masteryTier,
            boolean markedKnown,
            String burnedAt,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        String safeFacetsJson = writeFacetListJson(sanitizeFacetList(enabledFacets, List.of()));
        String updatedAt = now.toString();
        jdbcTemplate.update(
                "INSERT INTO srs_words "
                        + "(profile_id, entry_id, enabled_facets_json, mastery_tier, marked_known, "
                        + "first_seen_at, burned_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, entry_id) DO UPDATE SET "
                        + "enabled_facets_json = excluded.enabled_facets_json, "
                        + "mastery_tier = excluded.mastery_tier, "
                        + "marked_known = excluded.marked_known, "
                        + "burned_at = COALESCE(excluded.burned_at, srs_words.burned_at), "
                        + "updated_at = excluded.updated_at",
                profileId,
                entryId,
                safeFacetsJson,
                masteryTier,
                markedKnown ? 1 : 0,
                updatedAt,
                burnedAt,
                updatedAt);
        Long wordId = jdbcTemplate.queryForObject(
                "SELECT id FROM srs_words WHERE profile_id = ? AND entry_id = ?",
                Long.class,
                profileId,
                entryId);
        return wordId == null ? 0L : wordId;
    }

    /**
     * Recomputes and persists the parent {@code srs_words} row for {@code entryId} from its current
     * {@code srs_cards}, and links {@code srs_cards.word_id} back to that row.
     *
     * @param entryId HSK entry primary key
     * @param now current UTC timestamp
     * @return updated unified mastery tier
     */
    public String syncWordFromCards(long entryId, Instant now) {
        long profileId = ProfileContext.currentProfileId();
        Optional<WordRow> existingOpt = findWord(entryId);
        List<FacetCardSummaryDto> facets = findFacetsForEntry(entryId);
        boolean markedKnown = existingOpt.map(WordRow::markedKnown).orElse(false);
        String existingBurnedAt = existingOpt.map(WordRow::burnedAt).orElse(null);

        List<String> enabledFacets = new ArrayList<>();
        if (markedKnown) {
            existingOpt.map(WordRow::enabledFacets)
                    .filter(list -> !list.isEmpty())
                    .ifPresent(enabledFacets::addAll);
            if (enabledFacets.isEmpty()) {
                for (FacetCardSummaryDto f : facets) {
                    enabledFacets.add(f.cardType());
                }
            }
        } else {
            for (FacetCardSummaryDto f : facets) {
                if (!f.suspended()) {
                    enabledFacets.add(f.cardType());
                }
            }
        }

        String masteryTier = computeMasteryTier(facets, markedKnown);
        String burnedAt = "burned".equals(masteryTier)
                ? (existingBurnedAt != null ? existingBurnedAt : now.toString())
                : existingBurnedAt;
        long wordId = upsertWord(entryId, enabledFacets, masteryTier, markedKnown, burnedAt, now);
        if (wordId > 0L) {
            jdbcTemplate.update(
                    "UPDATE srs_cards SET word_id = ? WHERE profile_id = ? AND entry_id = ? "
                            + "AND (word_id IS NULL OR word_id != ?)",
                    wordId,
                    profileId,
                    entryId,
                    wordId);
        }
        return masteryTier;
    }

    /**
     * Bulk-creates missing {@code srs_words} rows for all enrolled entries in the active profile
     * and backfills any null {@code srs_cards.word_id} pointers.
     *
     * @param now current UTC timestamp
     */
    public void syncMissingWordsForProfile(Instant now) {
        long profileId = ProfileContext.currentProfileId();
        String nowStr = now.toString();
        jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_words "
                        + "(profile_id, entry_id, enabled_facets_json, mastery_tier, marked_known, "
                        + "first_seen_at, updated_at) "
                        + "SELECT profile_id, entry_id, '[\"' || group_concat(card_type, '\",\"') || '\"]', "
                        + "'seen', 0, ?, ? "
                        + "FROM ("
                        + "  SELECT profile_id, entry_id, card_type "
                        + "  FROM srs_cards WHERE profile_id = ? "
                        + "  ORDER BY entry_id ASC, card_type ASC"
                        + ") GROUP BY profile_id, entry_id",
                nowStr,
                nowStr,
                profileId);
        jdbcTemplate.update(
                "UPDATE srs_cards SET word_id = ("
                        + "  SELECT w.id FROM srs_words w "
                        + "  WHERE w.profile_id = srs_cards.profile_id AND w.entry_id = srs_cards.entry_id"
                        + ") WHERE profile_id = ? AND word_id IS NULL",
                profileId);
    }

    /**
     * Enrolls or activates a single facet card for an entry, linking it to {@code wordId} and
     * optionally attaching or updating a {@code 1T} mined sentence context snapshot.
     *
     * @param entryId HSK entry primary key
     * @param wordId parent {@code srs_words.id}
     * @param cardType facet card mode
     * @param minedContext optional {@code 1T} sentence context snapshot
     * @param unsuspendIfExisting whether an already-existing suspended facet should be unsuspended
     * @param now current UTC timestamp
     */
    public void enrollOrActivateFacet(
            long entryId,
            long wordId,
            String cardType,
            MinedContextDto minedContext,
            boolean unsuspendIfExisting,
            Instant now) {
        long profileId = ProfileContext.currentProfileId();
        String zh = minedContext != null ? trimToNull(minedContext.sentenceZh()) : null;
        String pinyin = (zh != null && minedContext != null) ? trimToNull(minedContext.sentencePinyin()) : null;
        String en = (zh != null && minedContext != null) ? trimToNull(minedContext.sentenceEn()) : null;
        String audioKey = (zh != null && minedContext != null) ? trimToNull(minedContext.audioClipKey()) : null;
        String sourceTitle = (zh != null && minedContext != null) ? trimToNull(minedContext.sourceTitle()) : null;

        int inserted = jdbcTemplate.update(
                "INSERT OR IGNORE INTO srs_cards "
                        + "(profile_id, entry_id, word_id, card_type, state, due_at, "
                        + "mined_sentence_zh, mined_sentence_pinyin, mined_sentence_en, "
                        + "mined_audio_key, mined_source_title) "
                        + "VALUES (?, ?, ?, ?, 'new', ?, ?, ?, ?, ?, ?)",
                profileId,
                entryId,
                wordId,
                cardType,
                now.toString(),
                zh,
                pinyin,
                en,
                audioKey,
                sourceTitle);
        if (inserted == 0) {
            if (zh != null) {
                jdbcTemplate.update(
                        "UPDATE srs_cards SET word_id = ?, "
                                + "suspended = CASE WHEN ? = 1 THEN 0 ELSE suspended END, "
                                + "mined_sentence_zh = ?, mined_sentence_pinyin = ?, "
                                + "mined_sentence_en = ?, mined_audio_key = ?, mined_source_title = ? "
                                + "WHERE profile_id = ? AND entry_id = ? AND card_type = ?",
                        wordId,
                        unsuspendIfExisting ? 1 : 0,
                        zh,
                        pinyin,
                        en,
                        audioKey,
                        sourceTitle,
                        profileId,
                        entryId,
                        cardType);
            } else {
                jdbcTemplate.update(
                        "UPDATE srs_cards SET word_id = ?, "
                                + "suspended = CASE WHEN ? = 1 THEN 0 ELSE suspended END "
                                + "WHERE profile_id = ? AND entry_id = ? AND card_type = ?",
                        wordId,
                        unsuspendIfExisting ? 1 : 0,
                        profileId,
                        entryId,
                        cardType);
            }
        }
    }

    /**
     * Updates suspension flags across an entry's facet cards so only {@code activeFacets} remain
     * active when {@code suspendOthers} is {@code true}.
     *
     * @param entryId HSK entry primary key
     * @param activeFacets facet modes that should be active (unsuspended)
     * @param suspendOthers whether facets outside {@code activeFacets} should be suspended
     */
    public void setSuspendedForEntryFacets(long entryId, Set<String> activeFacets, boolean suspendOthers) {
        long profileId = ProfileContext.currentProfileId();
        if (activeFacets == null || activeFacets.isEmpty()) {
            if (suspendOthers) {
                setAllEntryCardsSuspended(entryId, true);
            }
            return;
        }
        List<String> list = new ArrayList<>(activeFacets);
        String placeholders = String.join(",", Collections.nCopies(list.size(), "?"));
        List<Object> unsuspendParams = new ArrayList<>(list.size() + 2);
        unsuspendParams.add(profileId);
        unsuspendParams.add(entryId);
        unsuspendParams.addAll(list);
        jdbcTemplate.update(
                "UPDATE srs_cards SET suspended = 0 WHERE profile_id = ? AND entry_id = ? "
                        + "AND card_type IN (" + placeholders + ")",
                unsuspendParams.toArray());
        if (suspendOthers) {
            List<Object> suspendParams = new ArrayList<>(list.size() + 2);
            suspendParams.add(profileId);
            suspendParams.add(entryId);
            suspendParams.addAll(list);
            jdbcTemplate.update(
                    "UPDATE srs_cards SET suspended = 1 WHERE profile_id = ? AND entry_id = ? "
                            + "AND card_type NOT IN (" + placeholders + ")",
                    suspendParams.toArray());
        }
    }

    /**
     * Suspends or unsuspends all flashcard facets belonging to {@code entryId} in the active profile.
     *
     * @param entryId HSK entry primary key
     * @param suspended {@code true} to suspend all facets, {@code false} to unsuspend all facets
     */
    public void setAllEntryCardsSuspended(long entryId, boolean suspended) {
        jdbcTemplate.update(
                "UPDATE srs_cards SET suspended = ? WHERE profile_id = ? AND entry_id = ?",
                suspended ? 1 : 0,
                ProfileContext.currentProfileId(),
                entryId);
    }

    /**
     * Computes the unified word-level mastery tier from its facet cards and {@code markedKnown} flag.
     *
     * @param facets facet card summaries belonging to the word
     * @param markedKnown whether the learner marked this word as already known
     * @return mastery tier token ({@code seen}, {@code learning}, {@code familiar}, {@code mastered},
     *         or {@code burned})
     */
    public String computeMasteryTier(List<FacetCardSummaryDto> facets, boolean markedKnown) {
        boolean hasBurned = false;
        boolean hasMastered = false;
        boolean hasFamiliar = false;
        boolean hasLearning = false;
        for (FacetCardSummaryDto f : facets) {
            double stability = f.fsrsStability() != null ? f.fsrsStability() : -1.0;
            if ("review".equals(f.state()) && (f.intervalDays() >= 180 || stability >= 180.0)) {
                hasBurned = true;
            } else if ("review".equals(f.state())
                    && (f.intervalDays() >= 14
                            || (f.fsrsStability() == null && f.repetitions() >= 3)
                            || stability >= 14.0)) {
                hasMastered = true;
            } else if ("review".equals(f.state()) && f.intervalDays() >= 4) {
                hasFamiliar = true;
            } else if (!"new".equals(f.state())) {
                hasLearning = true;
            }
        }
        if (hasBurned) {
            return "burned";
        }
        if (markedKnown || hasMastered) {
            return "mastered";
        }
        if (hasFamiliar) {
            return "familiar";
        }
        if (hasLearning) {
            return "learning";
        }
        return "seen";
    }

    /**
     * Sanitizes a list of facet names against {@link #VALID_FACETS}, preserving order and removing
     * duplicates.
     *
     * @param raw raw facet list
     * @param fallback fallback list when sanitized result is empty
     * @return immutable sanitized facet list
     */
    public List<String> sanitizeFacetList(List<String> raw, List<String> fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null) {
                String trimmed = item.trim();
                if (VALID_FACETS.contains(trimmed)) {
                    clean.add(trimmed);
                }
            }
        }
        return clean.isEmpty() ? fallback : List.copyOf(clean);
    }

    /**
     * Parses a JSON array of facet strings safely, falling back on malformed or empty payloads.
     *
     * @param raw JSON array string
     * @param fallback fallback list when parsing yields no valid facets
     * @return sanitized list of facet strings
     */
    private List<String> parseFacetListJson(String raw, List<String> fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            List<String> parsed = JSON_MAPPER.readValue(raw, new TypeReference<>() {
            });
            return sanitizeFacetList(parsed, fallback);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    /**
     * Serializes a list of facet strings as a compact JSON array.
     *
     * @param facets facet list to serialize
     * @return JSON array string
     */
    private String writeFacetListJson(List<String> facets) {
        try {
            return JSON_MAPPER.writeValueAsString(facets == null ? List.of() : facets);
        } catch (RuntimeException ex) {
            return DEFAULT_FACETS_JSON;
        }
    }

    /**
     * Constructs a {@link MinedContextDto} when {@code sentenceZh} is non-blank, otherwise {@code null}.
     *
     * @param sentenceZh Chinese sentence text
     * @param sentencePinyin optional sentence pinyin
     * @param sentenceEn optional English translation
     * @param audioKey optional audio clip key
     * @param sourceTitle optional source title
     * @return populated DTO or {@code null}
     */
    private MinedContextDto buildMinedContext(
            String sentenceZh,
            String sentencePinyin,
            String sentenceEn,
            String audioKey,
            String sourceTitle) {
        String cleanZh = trimToNull(sentenceZh);
        if (cleanZh == null) {
            return null;
        }
        return new MinedContextDto(
                cleanZh,
                trimToNull(sentencePinyin),
                trimToNull(sentenceEn),
                trimToNull(audioKey),
                trimToNull(sourceTitle));
    }

    /**
     * Trims a nullable string and converts blank values to {@code null}.
     *
     * @param value nullable string
     * @return trimmed non-empty string or {@code null}
     */
    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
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
     * @param defaultFacets default facets enrolled for newly mined or added words
     * @param desiredRetention FSRS target recall retention probability ({@code 0.70..0.97})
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
            List<String> defaultFacets,
            double desiredRetention,
            String updatedAt) {

        /**
         * Backward-compatible constructor defaulting {@code burySiblings} to {@code true}, rollover
         * fields to UTC midnight, {@code defaultFacets} to {@code ["recognition"]}, and
         * {@code desiredRetention} to {@code 0.90}.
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
                    DEFAULT_BURY_SIBLINGS, DEFAULT_ROLLOVER_HOUR, DEFAULT_TIMEZONE_OFFSET_MINUTES,
                    DEFAULT_FACETS, DEFAULT_DESIRED_RETENTION, updatedAt);
        }

        /**
         * Backward-compatible constructor defaulting rollover, default facets, and desired retention.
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
                    burySiblings, DEFAULT_ROLLOVER_HOUR, DEFAULT_TIMEZONE_OFFSET_MINUTES,
                    DEFAULT_FACETS, DEFAULT_DESIRED_RETENTION, updatedAt);
        }

        /**
         * Backward-compatible constructor defaulting {@code defaultFacets} and {@code desiredRetention}.
         *
         * @param dailyNewLimit daily new-card cap
         * @param dailyReviewLimit daily review cap
         * @param preferredScheduler preferred scheduler
         * @param leechThreshold lapse threshold flagging leeches
         * @param burySiblings whether reviewing a card automatically buries its sibling modes
         * @param rolloverHour local daily rollover hour ({@code 0..6})
         * @param timezoneOffsetMinutes client timezone offset in minutes ({@code -720..840})
         * @param updatedAt ISO-8601 UTC update timestamp
         */
        public UserSettingsRow(
                int dailyNewLimit,
                int dailyReviewLimit,
                String preferredScheduler,
                int leechThreshold,
                boolean burySiblings,
                int rolloverHour,
                int timezoneOffsetMinutes,
                String updatedAt) {
            this(dailyNewLimit, dailyReviewLimit, preferredScheduler, leechThreshold,
                    burySiblings, rolloverHour, timezoneOffsetMinutes,
                    DEFAULT_FACETS, DEFAULT_DESIRED_RETENTION, updatedAt);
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
     * Persisted scheduling state of an SRS card including entry ID, card type, and optional FSRS columns.
     *
     * @param cardId card primary key
     * @param entryId vocabulary entry ID
     * @param cardType facet card mode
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
            String cardType,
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
         * Backward-compatible constructor omitting {@code entryId} and {@code cardType}.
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
            this(cardId, 0L, "recognition", state, easeFactor, intervalDays, repetitions, lapses,
                    dueAt, lastReviewedAt, fsrsStability, fsrsDifficulty);
        }

        /**
         * Backward-compatible constructor omitting {@code cardType}.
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
        public StoredCardSchedule(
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
            this(cardId, entryId, "recognition", state, easeFactor, intervalDays, repetitions, lapses,
                    dueAt, lastReviewedAt, fsrsStability, fsrsDifficulty);
        }
    }

    /**
     * Persisted unified word record from {@code srs_words}.
     *
     * @param id word primary key
     * @param entryId linked HSK entry ID
     * @param enabledFacets ordered list of enabled facet modes
     * @param masteryTier unified mastery tier
     * @param markedKnown whether the learner marked this word as already known
     * @param firstSeenAt ISO-8601 timestamp when the word was first tracked
     * @param burnedAt optional ISO-8601 timestamp when the word reached {@code burned}
     * @param updatedAt ISO-8601 timestamp of last update
     */
    public record WordRow(
            long id,
            long entryId,
            List<String> enabledFacets,
            String masteryTier,
            boolean markedKnown,
            String firstSeenAt,
            String burnedAt,
            String updatedAt) {
    }

    /**
     * Candidate row loaded for cross-skill interval nudges.
     *
     * @param cardId SRS card primary key
     * @param intervalDays current interval in days
     * @param dueAt current future due timestamp
     * @param fsrsStability optional persisted FSRS stability
     */
    private record NudgeCandidateRow(
            long cardId,
            int intervalDays,
            Instant dueAt,
            Double fsrsStability) {
    }

    /**
     * Internal projection of a joined {@code srs_cards}, {@code srs_words}, and {@code hsk_entries} row.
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
     * @param minedContext optional {@code 1T} mined sentence context
     * @param wordMasteryTier unified word-level mastery tier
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
            int hskLevel,
            MinedContextDto minedContext,
            String wordMasteryTier) {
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
     * Loads hydrated read-only flashcards for an off-schedule Cram Mode session without writing to
     * {@code srs_cards}, {@code srs_words}, or {@code review_logs}.
     *
     * @param level HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param lessonId optional lesson primary key scope
     * @param listId optional profile-owned custom word list primary key scope
     * @param cardType requested cram card mode
     * @param limit maximum number of entries to return
     * @param leechThreshold active profile's leech threshold
     * @return hydrated cram {@link FlashcardItem} list
     */
    public List<FlashcardItem> findCramCards(
            int level,
            Long lessonId,
            Long listId,
            String cardType,
            int limit,
            int leechThreshold) {
        long profileId = ProfileContext.currentProfileId();
        String safeCardType = (cardType == null || cardType.isBlank() || "all".equals(cardType))
                ? "recognition"
                : cardType;
        int safeLimit = Math.clamp(limit, 1, 100);

        String baseSelect = "SELECT e.id AS entry_id, e.simplified, e.hsk_level, "
                + "sc.id AS card_id, sc.state, sc.interval_days, sc.ease_factor, sc.repetitions, sc.lapses, "
                + "COALESCE(sc.suspended, 0) AS suspended, sc.buried_until, "
                + "sc.fsrs_stability, sc.fsrs_difficulty, "
                + "sc.mined_sentence_zh, sc.mined_sentence_pinyin, sc.mined_sentence_en, "
                + "sc.mined_audio_key, sc.mined_source_title, "
                + "COALESCE(sw.mastery_tier, 'seen') AS mastery_tier "
                + "FROM hsk_entries e ";
        String joins = "LEFT JOIN srs_cards sc ON sc.entry_id = e.id AND sc.profile_id = ? AND sc.card_type = ? "
                + "LEFT JOIN srs_words sw ON sw.entry_id = e.id AND sw.profile_id = ? ";

        List<Object> params = new ArrayList<>();
        String sql;
        if (lessonId != null) {
            sql = baseSelect
                    + "INNER JOIN lesson_entries le ON le.entry_id = e.id "
                    + joins
                    + "WHERE le.lesson_id = ? "
                    + "ORDER BY le.display_order ASC LIMIT ?";
            params.add(profileId);
            params.add(safeCardType);
            params.add(profileId);
            params.add(lessonId);
            params.add(safeLimit);
        } else if (listId != null) {
            sql = baseSelect
                    + "INNER JOIN word_list_items wli ON wli.entry_id = e.id "
                    + joins
                    + "WHERE wli.list_id = ? "
                    + "ORDER BY wli.added_at DESC, e.id ASC LIMIT ?";
            params.add(profileId);
            params.add(safeCardType);
            params.add(profileId);
            params.add(listId);
            params.add(safeLimit);
        } else if (level >= 1 && level <= 7) {
            sql = baseSelect + joins + "WHERE e.hsk_level = ? ORDER BY RANDOM() LIMIT ?";
            params.add(profileId);
            params.add(safeCardType);
            params.add(profileId);
            params.add(level);
            params.add(safeLimit);
        } else {
            sql = baseSelect + joins + "ORDER BY e.hsk_level ASC, RANDOM() LIMIT ?";
            params.add(profileId);
            params.add(safeCardType);
            params.add(profileId);
            params.add(safeLimit);
        }

        List<CardRow> rows = jdbcTemplate.query(sql, (rs, rowNum) -> {
            long entryId = rs.getLong("entry_id");
            long rawCardId = rs.getLong("card_id");
            long cardId = rs.wasNull() ? -entryId : rawCardId;
            String state = rs.getString("state");
            double rawEase = rs.getDouble("ease_factor");
            double easeFactor = rs.wasNull() ? 2.5 : rawEase;
            double rawStab = rs.getDouble("fsrs_stability");
            Double fsrsStability = rs.wasNull() ? null : rawStab;
            double rawDiff = rs.getDouble("fsrs_difficulty");
            Double fsrsDifficulty = rs.wasNull() ? null : rawDiff;
            String minedZh = rs.getString("mined_sentence_zh");
            MinedContextDto mined = (minedZh != null && !minedZh.isBlank())
                    ? new MinedContextDto(
                            minedZh,
                            rs.getString("mined_sentence_pinyin"),
                            rs.getString("mined_sentence_en"),
                            rs.getString("mined_audio_key"),
                            rs.getString("mined_source_title"))
                    : null;
            return new CardRow(
                    cardId,
                    entryId,
                    safeCardType,
                    state == null ? "new" : state,
                    rs.getInt("interval_days"),
                    easeFactor,
                    rs.getInt("repetitions"),
                    rs.getInt("lapses"),
                    rs.getInt("suspended") == 1,
                    rs.getString("buried_until"),
                    fsrsStability,
                    fsrsDifficulty,
                    rs.getString("simplified"),
                    rs.getInt("hsk_level"),
                    mined,
                    rs.getString("mastery_tier"));
        }, params.toArray());

        return hydrateCards(rows, leechThreshold);
    }

    /**
     * Looks up a lesson title by primary key for Cram Mode display headers.
     *
     * @param lessonId lesson primary key
     * @return lesson title or empty if missing
     */
    public Optional<String> findLessonTitle(long lessonId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT title FROM lessons WHERE id = ?",
                String.class,
                lessonId);
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
    }

    /**
     * Looks up a custom word list name owned by the active learner profile.
     *
     * @param listId word list primary key
     * @return list name or empty if missing
     */
    public Optional<String> findWordListName(long listId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT name FROM word_lists WHERE id = ? AND profile_id = ?",
                String.class,
                listId,
                ProfileContext.currentProfileId());
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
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
