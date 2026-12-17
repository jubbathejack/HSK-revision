package com.hsk.app.profile;

import com.hsk.app.profile.ProfileModels.CreateProfileRequest;
import com.hsk.app.profile.ProfileModels.ProfileListResponse;
import com.hsk.app.profile.ProfileModels.UpdateProfileRequest;
import com.hsk.app.profile.ProfileModels.UserProfile;
import com.hsk.app.profile.ProfileService.ProfileConflictException;
import com.hsk.app.profile.ProfileService.ProfileValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for managing passwordless household learner profiles and switching the active
 * profile cookie without requiring per-profile authentication.
 */
@RestController
@RequestMapping("/api/profiles")
@Validated
public class ProfileController {

    /**
     * Lifetime of the {@code hsk_profile_id} selection cookie (365 days).
     */
    private static final Duration PROFILE_COOKIE_MAX_AGE = Duration.ofDays(365);

    /**
     * Business service handling profile CRUD and validation.
     */
    private final ProfileService profileService;

    /**
     * Constructs the profile controller.
     *
     * @param profileService profile service
     */
    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    /**
     * Lists all available learner profiles along with the currently active profile ID.
     *
     * @return profile directory response
     */
    @GetMapping
    public ProfileListResponse listProfiles() {
        return profileService.listProfiles();
    }

    /**
     * Creates a new passwordless learner profile.
     *
     * @param request profile name and optional avatar color
     * @return HTTP 201 Created with the created {@link UserProfile}
     */
    @PostMapping
    public ResponseEntity<UserProfile> createProfile(@Valid @RequestBody CreateProfileRequest request) {
        UserProfile created = profileService.createProfile(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    /**
     * Renames or updates the avatar color of an existing learner profile.
     *
     * @param id profile primary key
     * @param request updated name and optional color
     * @return HTTP 200 OK with updated {@link UserProfile}, or HTTP 404 if not found
     */
    @PutMapping("/{id}")
    public ResponseEntity<UserProfile> updateProfile(
            @PathVariable @Min(1) long id,
            @Valid @RequestBody UpdateProfileRequest request) {
        return profileService.updateProfile(id, request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Deletes a learner profile and all learner data scoped to it. Refuses deleting the last
     * remaining profile with HTTP 400.
     *
     * @param id profile primary key
     * @return HTTP 204 No Content if deleted, or HTTP 404 if not found
     */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteProfile(@PathVariable @Min(1) long id) {
        boolean wasActive = ProfileContext.currentProfileId() == id;
        if (!profileService.deleteProfile(id)) {
            return ResponseEntity.notFound().build();
        }
        if (wasActive) {
            long fallbackId = profileService.resolveFallbackProfileId();
            return ResponseEntity.noContent()
                    .header(HttpHeaders.SET_COOKIE, buildProfileCookie(fallbackId).toString())
                    .build();
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Selects an existing learner profile and sets the persistent {@code hsk_profile_id} cookie.
     *
     * @param id profile primary key
     * @return HTTP 200 OK with the selected {@link UserProfile} and {@code Set-Cookie} header,
     *         or HTTP 404 if the profile does not exist
     */
    @PostMapping("/{id}/select")
    public ResponseEntity<UserProfile> selectProfile(@PathVariable @Min(1) long id) {
        Optional<UserProfile> maybeProfile = profileService.getProfile(id);
        if (maybeProfile.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        UserProfile selected = maybeProfile.get();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, buildProfileCookie(selected.id()).toString())
                .body(selected);
    }

    /**
     * Maps invalid profile input or last-profile deletion attempts to HTTP 400 JSON errors.
     *
     * @param ex profile validation exception
     * @return HTTP 400 error payload
     */
    @ExceptionHandler(ProfileValidationException.class)
    public ResponseEntity<Map<String, String>> handleValidation(ProfileValidationException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }

    /**
     * Maps duplicate profile name violations to HTTP 409 Conflict JSON errors.
     *
     * @param ex profile conflict exception
     * @return HTTP 409 error payload
     */
    @ExceptionHandler(ProfileConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(ProfileConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
    }

    /**
     * Builds the persistent {@code hsk_profile_id} cookie with {@code Path=/} and {@code SameSite=Lax}.
     *
     * @param profileId selected profile ID
     * @return configured {@link ResponseCookie}
     */
    private ResponseCookie buildProfileCookie(long profileId) {
        return ResponseCookie.from(ProfileFilter.COOKIE_PROFILE_ID, Long.toString(profileId))
                .path("/")
                .sameSite("Lax")
                .httpOnly(false)
                .maxAge(PROFILE_COOKIE_MAX_AGE)
                .build();
    }
}
