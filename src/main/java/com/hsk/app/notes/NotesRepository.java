package com.hsk.app.notes;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.notes.NotesModels.NoteDto;
import com.hsk.app.notes.NotesModels.NoteWithEntryDto;
import com.hsk.app.profile.ProfileContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Parameterized JDBC repository managing persistence and search for profile-scoped
 * {@code entry_notes} records.
 */
@Repository
public class NotesRepository {

    /**
     * SQLite LIKE escape character used to neutralize user-supplied wildcard characters.
     */
    private static final String LIKE_ESCAPE = "\\";

    /**
     * JDBC template executing parameterized SQLite queries.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the study notes repository.
     *
     * @param jdbcTemplate JDBC template connected to SQLite
     */
    public NotesRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Checks whether an HSK vocabulary entry exists for the given primary key.
     *
     * @param entryId HSK entry primary key
     * @return {@code true} if the entry exists in {@code hsk_entries}
     */
    public boolean entryExists(long entryId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM hsk_entries WHERE id = ?",
                Integer.class,
                entryId);
        return count != null && count > 0;
    }

    /**
     * Finds the saved study note for an entry in the currently active learner profile.
     *
     * @param entryId HSK entry primary key
     * @return optional saved {@link NoteDto}
     */
    public Optional<NoteDto> findNote(long entryId) {
        long profileId = ProfileContext.currentProfileId();
        List<NoteDto> rows = jdbcTemplate.query(
                "SELECT entry_id, note_text, updated_at "
                        + "FROM entry_notes "
                        + "WHERE profile_id = ? AND entry_id = ?",
                this::mapNoteDto,
                profileId,
                entryId);
        return rows.stream().findFirst();
    }

    /**
     * Inserts or updates the personal study note for an entry in the active learner profile.
     *
     * @param entryId HSK entry primary key
     * @param noteText trimmed non-blank note text
     * @param updatedAt UTC ISO-8601 timestamp
     */
    public void upsertNote(long entryId, String noteText, String updatedAt) {
        long profileId = ProfileContext.currentProfileId();
        jdbcTemplate.update(
                "INSERT INTO entry_notes (profile_id, entry_id, note_text, updated_at) "
                        + "VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT(profile_id, entry_id) "
                        + "DO UPDATE SET note_text = excluded.note_text, updated_at = excluded.updated_at",
                profileId,
                entryId,
                noteText,
                updatedAt);
    }

    /**
     * Deletes the personal study note for an entry in the active learner profile, if present.
     *
     * @param entryId HSK entry primary key
     */
    public void deleteNote(long entryId) {
        long profileId = ProfileContext.currentProfileId();
        jdbcTemplate.update(
                "DELETE FROM entry_notes WHERE profile_id = ? AND entry_id = ?",
                profileId,
                entryId);
    }

    /**
     * Counts all study notes for the active learner profile matching an optional search query.
     *
     * @param query trimmed search filter (blank matches all notes)
     * @return total matching notes for the active profile
     */
    public long countNotes(String query) {
        long profileId = ProfileContext.currentProfileId();
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) "
                        + "FROM entry_notes n "
                        + "JOIN hsk_entries e ON e.id = n.entry_id "
                        + "WHERE n.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(profileId);
        appendSearchFilter(sql, params, query);

        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    /**
     * Lists paginated study notes enriched with entry metadata for the active learner profile.
     *
     * @param query trimmed search filter matching note text, simplified Hanzi, pinyin, or definition
     * @param limit maximum number of notes to return
     * @param offset zero-based pagination offset
     * @return ordered list of matching {@link NoteWithEntryDto} records
     */
    public List<NoteWithEntryDto> listNotes(String query, int limit, int offset) {
        long profileId = ProfileContext.currentProfileId();
        StringBuilder sql = new StringBuilder(
                "SELECT n.entry_id, e.simplified, e.hsk_level, "
                        + "COALESCE((SELECT r.pinyin_tone FROM hsk_entry_readings r "
                        + "WHERE r.entry_id = e.id ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS primary_pinyin, "
                        + "COALESCE((SELECT r.definition FROM hsk_entry_readings r "
                        + "WHERE r.entry_id = e.id ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS primary_definition, "
                        + "n.note_text, n.updated_at "
                        + "FROM entry_notes n "
                        + "JOIN hsk_entries e ON e.id = n.entry_id "
                        + "WHERE n.profile_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(profileId);
        appendSearchFilter(sql, params, query);
        sql.append(" ORDER BY n.updated_at DESC, n.id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);

        return jdbcTemplate.query(sql.toString(), this::mapNoteWithEntryDto, params.toArray());
    }

    /**
     * Appends parameterized search predicates matching note text, simplified Hanzi, pinyin readings,
     * or English definitions when the search query is non-empty.
     *
     * @param sql mutable SQL query builder
     * @param params mutable JDBC bind parameter list
     * @param query trimmed search query string
     */
    private void appendSearchFilter(StringBuilder sql, List<Object> params, String query) {
        if (query == null || query.isEmpty()) {
            return;
        }
        String rawLike = "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%";
        String exactCaseLike = "%" + escapeLike(query) + "%";
        String plainPinyin = PinyinNormalizer.toPlainPinyin(query);
        String plainLike = plainPinyin.isEmpty() ? null : "%" + escapeLike(plainPinyin) + "%";

        sql.append(" AND (LOWER(n.note_text) LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("' ")
                .append("OR n.note_text LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("' ")
                .append("OR e.simplified LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("' ")
                .append("OR EXISTS (SELECT 1 FROM hsk_entry_readings r WHERE r.entry_id = e.id AND (")
                .append("LOWER(r.pinyin_tone) LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("' ")
                .append("OR LOWER(r.pinyin_numbered) LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("' ")
                .append("OR LOWER(r.definition) LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("'");
        params.add(rawLike);
        params.add(exactCaseLike);
        params.add(exactCaseLike);
        params.add(rawLike);
        params.add(rawLike);
        params.add(rawLike);

        if (plainLike != null) {
            sql.append(" OR LOWER(r.pinyin_plain) LIKE ? ESCAPE '").append(LIKE_ESCAPE).append("'");
            params.add(plainLike);
        }
        sql.append(")))");
    }

    /**
     * Escapes SQLite {@code LIKE} wildcard characters ({@code \}, {@code %}, {@code _}) in user input.
     *
     * @param value raw user search text
     * @return escaped string safe for use inside a parameterized {@code LIKE} clause
     */
    private String escapeLike(String value) {
        return value
                .replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
                .replace("%", LIKE_ESCAPE + "%")
                .replace("_", LIKE_ESCAPE + "_");
    }

    /**
     * Maps a JDBC result row to a {@link NoteDto}.
     *
     * @param rs JDBC result set positioned at a row
     * @param rowNum zero-based row index
     * @return mapped {@link NoteDto}
     * @throws SQLException if column reading fails
     */
    private NoteDto mapNoteDto(ResultSet rs, int rowNum) throws SQLException {
        return new NoteDto(
                rs.getLong("entry_id"),
                rs.getString("note_text"),
                rs.getString("updated_at"),
                true);
    }

    /**
     * Maps a JDBC result row to a {@link NoteWithEntryDto}.
     *
     * @param rs JDBC result set positioned at a row
     * @param rowNum zero-based row index
     * @return mapped {@link NoteWithEntryDto}
     * @throws SQLException if column reading fails
     */
    private NoteWithEntryDto mapNoteWithEntryDto(ResultSet rs, int rowNum) throws SQLException {
        return new NoteWithEntryDto(
                rs.getLong("entry_id"),
                rs.getString("simplified"),
                rs.getInt("hsk_level"),
                rs.getString("primary_pinyin"),
                rs.getString("primary_definition"),
                rs.getString("note_text"),
                rs.getString("updated_at"));
    }
}
