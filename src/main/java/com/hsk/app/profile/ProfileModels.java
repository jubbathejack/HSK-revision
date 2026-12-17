package com.hsk.app.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable request and response DTO records for passwordless multi-user learner profiles.
 */
public final class ProfileModels {

    /**
     * Prevents instantiation of this DTO container class.
     */
    private ProfileModels() {
        // DTO container.
    }

    /**
     * Learner profile representation returned by the profiles API.
     *
     * @param id profile primary key
     * @param name display name (unique, 1–40 characters)
     * @param avatarColor hex avatar badge color (e.g. {@code #b53a2d})
     * @param externalUser optional reverse-proxy username bound to this profile
     * @param createdAt UTC creation timestamp
     * @param updatedAt UTC last-updated timestamp
     */
    public record UserProfile(
            long id,
            String name,
            String avatarColor,
            String externalUser,
            String createdAt,
            String updatedAt) {
    }

    /**
     * Request payload for creating a new learner profile.
     *
     * @param name desired display name (1–40 characters)
     * @param avatarColor optional hex color ({@code #RRGGBB}); defaults to {@code #b53a2d}
     */
    public record CreateProfileRequest(
            @NotBlank @Size(min = 1, max = 40) String name,
            @Size(max = 16) String avatarColor) {
    }

    /**
     * Request payload for updating an existing learner profile's display name and avatar color.
     *
     * @param name updated display name (1–40 characters)
     * @param avatarColor optional updated hex color ({@code #RRGGBB})
     */
    public record UpdateProfileRequest(
            @NotBlank @Size(min = 1, max = 40) String name,
            @Size(max = 16) String avatarColor) {
    }

    /**
     * Response listing all available learner profiles alongside the active request profile metadata.
     *
     * @param activeProfileId active profile primary key for the current request
     * @param currentProfileId alias of {@code activeProfileId} for client compatibility
     * @param resolutionSource source that determined the active profile
     *                         ({@code header}, {@code cookie}, {@code external_user}, or {@code default})
     * @param fromHeader {@code true} if the active profile came from an HTTP request header
     * @param profiles ordered list of all learner profiles
     */
    public record ProfileListResponse(
            long activeProfileId,
            long currentProfileId,
            String resolutionSource,
            boolean fromHeader,
            List<UserProfile> profiles) {
    }
}
