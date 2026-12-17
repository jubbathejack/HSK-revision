package com.hsk.app.profile;

import com.hsk.app.profile.ProfileModels.UserProfile;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Parameterized JDBC repository managing persistence for {@code user_profiles}.
 */
@Repository
public class ProfileRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Constructs the profile repository.
     *
     * @param jdbcTemplate JDBC template
     */
    public ProfileRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Lists all learner profiles ordered by ascending ID.
     *
     * @return ordered list of profiles
     */
    public List<UserProfile> listProfiles() {
        return jdbcTemplate.query(
                "SELECT id, name, avatar_color, external_user, created_at, updated_at "
                        + "FROM user_profiles ORDER BY id ASC",
                this::mapProfile);
    }

    /**
     * Finds a learner profile by primary key.
     *
     * @param id profile primary key
     * @return optional matching profile
     */
    public Optional<UserProfile> findById(long id) {
        List<UserProfile> rows = jdbcTemplate.query(
                "SELECT id, name, avatar_color, external_user, created_at, updated_at "
                        + "FROM user_profiles WHERE id = ?",
                this::mapProfile,
                id);
        return rows.stream().findFirst();
    }

    /**
     * Checks whether a learner profile exists for the given primary key.
     *
     * @param id profile primary key
     * @return {@code true} if present
     */
    public boolean existsById(long id) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_profiles WHERE id = ?",
                Integer.class,
                id);
        return count != null && count > 0;
    }

    /**
     * Finds a learner profile bound to a specific reverse-proxy external username.
     *
     * @param externalUser external username
     * @return optional matching profile
     */
    public Optional<UserProfile> findByExternalUser(String externalUser) {
        List<UserProfile> rows = jdbcTemplate.query(
                "SELECT id, name, avatar_color, external_user, created_at, updated_at "
                        + "FROM user_profiles WHERE external_user = ?",
                this::mapProfile,
                externalUser);
        return rows.stream().findFirst();
    }

    /**
     * Finds a learner profile by case-insensitive display name.
     *
     * @param name display name
     * @return optional matching profile
     */
    public Optional<UserProfile> findByNameIgnoreCase(String name) {
        List<UserProfile> rows = jdbcTemplate.query(
                "SELECT id, name, avatar_color, external_user, created_at, updated_at "
                        + "FROM user_profiles WHERE LOWER(name) = LOWER(?) LIMIT 1",
                this::mapProfile,
                name);
        return rows.stream().findFirst();
    }

    /**
     * Counts the total number of learner profiles.
     *
     * @return total profile count
     */
    public long countProfiles() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_profiles", Long.class);
        return count == null ? 0L : count;
    }

    /**
     * Returns the lowest existing profile primary key, used as fallback when profile 1 is absent.
     *
     * @return optional first profile ID
     */
    public Optional<Long> findFirstProfileId() {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM user_profiles ORDER BY id ASC LIMIT 1",
                Long.class);
        return ids.stream().findFirst();
    }

    /**
     * Inserts a new learner profile and returns the persisted record.
     *
     * @param name sanitized display name
     * @param avatarColor validated hex color
     * @param externalUser optional external username binding
     * @param now current UTC timestamp
     * @return newly created {@link UserProfile}
     */
    public UserProfile createProfile(String name, String avatarColor, String externalUser, Instant now) {
        String nowStr = now.toString();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO user_profiles (name, avatar_color, external_user, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, name);
            ps.setString(2, avatarColor);
            if (externalUser == null) {
                ps.setNull(3, Types.VARCHAR);
            } else {
                ps.setString(3, externalUser);
            }
            ps.setString(4, nowStr);
            ps.setString(5, nowStr);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        long id = key == null ? 0L : key.longValue();
        return new UserProfile(id, name, avatarColor, externalUser, nowStr, nowStr);
    }

    /**
     * Updates a learner profile's display name and avatar color.
     *
     * @param id profile primary key
     * @param name updated sanitized display name
     * @param avatarColor updated validated hex color
     * @param now current UTC timestamp
     * @return number of rows updated
     */
    public int updateProfile(long id, String name, String avatarColor, Instant now) {
        return jdbcTemplate.update(
                "UPDATE user_profiles SET name = ?, avatar_color = ?, updated_at = ? WHERE id = ?",
                name,
                avatarColor,
                now.toString(),
                id);
    }

    /**
     * Deletes a learner profile by primary key (cascading all learner-owned rows via foreign keys).
     *
     * @param id profile primary key
     * @return number of rows deleted
     */
    public int deleteProfile(long id) {
        return jdbcTemplate.update("DELETE FROM user_profiles WHERE id = ?", id);
    }

    /**
     * Maps a JDBC result set row into a {@link UserProfile}.
     *
     * @param rs result set positioned on a profile row
     * @param rowNum row index
     * @return mapped {@link UserProfile}
     * @throws SQLException if column reading fails
     */
    private UserProfile mapProfile(ResultSet rs, int rowNum) throws SQLException {
        return new UserProfile(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("avatar_color"),
                rs.getString("external_user"),
                rs.getString("created_at"),
                rs.getString("updated_at"));
    }
}
