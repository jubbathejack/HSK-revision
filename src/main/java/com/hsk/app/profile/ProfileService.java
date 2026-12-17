package com.hsk.app.profile;

import com.hsk.app.profile.ProfileModels.CreateProfileRequest;
import com.hsk.app.profile.ProfileModels.ProfileListResponse;
import com.hsk.app.profile.ProfileModels.UpdateProfileRequest;
import com.hsk.app.profile.ProfileModels.UserProfile;
import com.hsk.app.speech.ToneReferenceService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Business service coordinating passwordless multi-user learner profile CRUD, validation,
 * cascading deletion safeguards, and NGINX external-user auto-binding.
 */
@Service
public class ProfileService {

    /**
     * Default avatar color applied when a client omits {@code avatarColor}.
     */
    public static final String DEFAULT_AVATAR_COLOR = "#b53a2d";

    /**
     * Maximum permitted length for a profile display name.
     */
    private static final int MAX_NAME_LENGTH = 40;

    /**
     * Validation pattern for 6-digit hex RGB colors.
     */
    private static final Pattern HEX_COLOR_PATTERN = Pattern.compile("^#[0-9a-fA-F]{6}$");

    /**
     * Preset color palette cycled when auto-creating profiles from reverse-proxy user headers.
     */
    private static final List<String> AUTO_AVATAR_PALETTE = List.of(
            "#b53a2d",
            "#2d6a4f",
            "#1d5f8a",
            "#7b4b94",
            "#b5651d",
            "#2a7f7f");

    /**
     * JDBC repository managing {@code user_profiles}.
     */
    private final ProfileRepository repository;

    /**
     * Tone reference service notified to evict per-profile cached contours when a profile is deleted.
     */
    private final ToneReferenceService toneReferenceService;

    /**
     * Constructs the profile service.
     *
     * @param repository profile repository
     * @param toneReferenceService tone reference service
     */
    public ProfileService(ProfileRepository repository, ToneReferenceService toneReferenceService) {
        this.repository = repository;
        this.toneReferenceService = toneReferenceService;
    }

    /**
     * Lists all learner profiles along with the currently active request profile metadata.
     *
     * @return profile list response
     */
    public ProfileListResponse listProfiles() {
        long activeId = ProfileContext.currentProfileId();
        String source = ProfileContext.currentSource();
        boolean fromHeader = ProfileContext.isFromHeader();
        List<UserProfile> profiles = repository.listProfiles();
        return new ProfileListResponse(activeId, activeId, source, fromHeader, profiles);
    }

    /**
     * Retrieves a single learner profile by primary key.
     *
     * @param id profile primary key
     * @return optional profile
     */
    public Optional<UserProfile> getProfile(long id) {
        if (id <= 0) {
            return Optional.empty();
        }
        return repository.findById(id);
    }

    /**
     * Checks whether a learner profile exists for the given primary key.
     *
     * @param id profile primary key
     * @return {@code true} if present
     */
    public boolean exists(long id) {
        return id > 0 && repository.existsById(id);
    }

    /**
     * Resolves a valid fallback profile ID, preferring {@link ProfileContext#DEFAULT_PROFILE_ID}
     * and falling back to the lowest remaining profile ID if profile 1 was removed.
     *
     * @return valid fallback profile ID
     */
    public long resolveFallbackProfileId() {
        if (repository.existsById(ProfileContext.DEFAULT_PROFILE_ID)) {
            return ProfileContext.DEFAULT_PROFILE_ID;
        }
        return repository.findFirstProfileId().orElse(ProfileContext.DEFAULT_PROFILE_ID);
    }

    /**
     * Creates a new passwordless learner profile after sanitizing and validating its name and color.
     *
     * @param request profile creation payload
     * @return persisted {@link UserProfile}
     */
    @Transactional
    public UserProfile createProfile(CreateProfileRequest request) {
        String cleanName = sanitizeAndValidateName(request == null ? null : request.name());
        String color = sanitizeAndValidateColor(
                request == null ? null : request.avatarColor(), DEFAULT_AVATAR_COLOR);
        if (repository.findByNameIgnoreCase(cleanName).isPresent()) {
            throw new ProfileConflictException("A profile named '" + cleanName + "' already exists.");
        }
        try {
            return repository.createProfile(cleanName, color, null, Instant.now());
        } catch (DataIntegrityViolationException ex) {
            throw new ProfileConflictException("A profile named '" + cleanName + "' already exists.");
        }
    }

    /**
     * Renames or recolors an existing learner profile.
     *
     * @param id profile primary key
     * @param request update payload
     * @return optional updated {@link UserProfile}, empty if the profile ID does not exist
     */
    @Transactional
    public Optional<UserProfile> updateProfile(long id, UpdateProfileRequest request) {
        Optional<UserProfile> maybeExisting = repository.findById(id);
        if (maybeExisting.isEmpty()) {
            return Optional.empty();
        }
        UserProfile existing = maybeExisting.get();
        String cleanName = sanitizeAndValidateName(request == null ? null : request.name());
        String color = sanitizeAndValidateColor(
                request == null ? null : request.avatarColor(), existing.avatarColor());

        Optional<UserProfile> duplicate = repository.findByNameIgnoreCase(cleanName);
        if (duplicate.isPresent() && duplicate.get().id() != id) {
            throw new ProfileConflictException("A profile named '" + cleanName + "' already exists.");
        }
        try {
            repository.updateProfile(id, cleanName, color, Instant.now());
        } catch (DataIntegrityViolationException ex) {
            throw new ProfileConflictException("A profile named '" + cleanName + "' already exists.");
        }
        return repository.findById(id);
    }

    /**
     * Deletes a learner profile and cascades removal of all learner data owned by it.
     * Refuses deleting the last remaining profile so at least one profile always exists.
     *
     * @param id profile primary key
     * @return {@code true} if deleted, {@code false} if the profile ID does not exist
     */
    @Transactional
    public boolean deleteProfile(long id) {
        if (id <= 0 || !repository.existsById(id)) {
            return false;
        }
        if (repository.countProfiles() <= 1L) {
            throw new ProfileValidationException("Cannot delete the last remaining profile.");
        }
        int deleted = repository.deleteProfile(id);
        if (deleted > 0) {
            toneReferenceService.invalidateProfile(id);
            return true;
        }
        return false;
    }

    /**
     * Resolves an existing profile bound to a reverse-proxy username ({@code X-Forwarded-User} or
     * {@code Remote-User}), or automatically creates one on first sight.
     *
     * @param rawExternalUser raw external username header value
     * @return optional resolved or newly created {@link UserProfile}
     */
    @Transactional
    public Optional<UserProfile> resolveOrCreateExternalUser(String rawExternalUser) {
        if (rawExternalUser == null) {
            return Optional.empty();
        }
        String externalUser = stripControlChars(rawExternalUser).trim();
        if (externalUser.isEmpty()) {
            return Optional.empty();
        }
        if (externalUser.length() > 120) {
            externalUser = externalUser.substring(0, 120);
        }

        Optional<UserProfile> existing = repository.findByExternalUser(externalUser);
        if (existing.isPresent()) {
            return existing;
        }

        String displayName = deriveUniqueDisplayName(externalUser);
        int colorIdx = Math.floorMod(externalUser.hashCode(), AUTO_AVATAR_PALETTE.size());
        String color = AUTO_AVATAR_PALETTE.get(colorIdx);

        try {
            return Optional.of(repository.createProfile(displayName, color, externalUser, Instant.now()));
        } catch (DataIntegrityViolationException ex) {
            return repository.findByExternalUser(externalUser);
        }
    }

    /**
     * Derives a unique 1–40 character display name from an external username, appending a numeric
     * suffix if a profile with the same name already exists.
     *
     * @param externalUser sanitized external username
     * @return available unique display name
     */
    private String deriveUniqueDisplayName(String externalUser) {
        String base = externalUser.length() > MAX_NAME_LENGTH
                ? externalUser.substring(0, MAX_NAME_LENGTH).trim()
                : externalUser;
        if (base.isEmpty()) {
            base = "User";
        }
        if (repository.findByNameIgnoreCase(base).isEmpty()) {
            return base;
        }
        for (int suffix = 2; suffix <= 999; suffix++) {
            String tag = " (" + suffix + ")";
            int maxBaseLen = MAX_NAME_LENGTH - tag.length();
            String prefix = base.length() > maxBaseLen ? base.substring(0, maxBaseLen).trim() : base;
            String candidate = prefix + tag;
            if (repository.findByNameIgnoreCase(candidate).isEmpty()) {
                return candidate;
            }
        }
        return "User-" + (System.currentTimeMillis() % 100000);
    }

    /**
     * Trims, strips control characters, and validates that a profile name is between 1 and 40 chars.
     *
     * @param rawName raw input name
     * @return sanitized display name
     */
    private String sanitizeAndValidateName(String rawName) {
        if (rawName == null) {
            throw new ProfileValidationException("Profile name is required.");
        }
        String cleaned = stripControlChars(rawName).trim();
        if (cleaned.isEmpty() || cleaned.length() > MAX_NAME_LENGTH) {
            throw new ProfileValidationException(
                    "Profile name must be between 1 and " + MAX_NAME_LENGTH + " characters.");
        }
        return cleaned;
    }

    /**
     * Validates an optional hex RGB color string, returning {@code fallback} when omitted or blank.
     *
     * @param rawColor optional input color
     * @param fallback fallback color used when {@code rawColor} is null or blank
     * @return lowercase validated {@code #rrggbb} hex string
     */
    private String sanitizeAndValidateColor(String rawColor, String fallback) {
        if (rawColor == null || rawColor.isBlank()) {
            return fallback;
        }
        String trimmed = rawColor.trim().toLowerCase(Locale.ROOT);
        if (!HEX_COLOR_PATTERN.matcher(trimmed).matches()) {
            throw new ProfileValidationException("avatarColor must be a 6-digit hex color like #b53a2d.");
        }
        return trimmed;
    }

    /**
     * Removes ASCII and Unicode ISO control characters from user-supplied profile text.
     *
     * @param input raw input string
     * @return string free of control characters
     */
    private String stripControlChars(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (!Character.isISOControl(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Runtime exception signaling invalid profile parameters or a forbidden delete (HTTP 400).
     */
    public static class ProfileValidationException extends RuntimeException {

        /**
         * Constructs a profile validation exception.
         *
         * @param message diagnostic validation message
         */
        public ProfileValidationException(String message) {
            super(message);
        }
    }

    /**
     * Runtime exception signaling a duplicate profile name conflict (HTTP 409).
     */
    public static class ProfileConflictException extends RuntimeException {

        /**
         * Constructs a profile conflict exception.
         *
         * @param message diagnostic conflict message
         */
        public ProfileConflictException(String message) {
            super(message);
        }
    }
}
