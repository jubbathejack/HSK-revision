package com.hsk.app.profile;

/**
 * Thread-local holder tracking the active learner profile ID and resolution source
 * for the current HTTP request or background operation.
 */
public final class ProfileContext {

    /**
     * Primary key of the seeded default learner profile.
     */
    public static final long DEFAULT_PROFILE_ID = 1L;

    /**
     * Resolution source indicating fallback to the default profile.
     */
    public static final String SOURCE_DEFAULT = "default";

    /**
     * Resolution source indicating selection via the {@code X-Profile-Id} request header.
     */
    public static final String SOURCE_HEADER = "header";

    /**
     * Resolution source indicating selection via the {@code hsk_profile_id} cookie.
     */
    public static final String SOURCE_COOKIE = "cookie";

    /**
     * Resolution source indicating auto-binding via {@code X-Forwarded-User} or {@code Remote-User}.
     */
    public static final String SOURCE_EXTERNAL_USER = "external_user";

    /**
     * Thread-local active learner profile ID.
     */
    private static final ThreadLocal<Long> CURRENT_PROFILE_ID = new ThreadLocal<>();

    /**
     * Thread-local resolution source describing how the active profile was chosen.
     */
    private static final ThreadLocal<String> CURRENT_SOURCE = new ThreadLocal<>();

    /**
     * Prevents instantiation of this static utility class.
     */
    private ProfileContext() {
        // Static utility class.
    }

    /**
     * Returns the active learner profile ID for the current thread, defaulting to
     * {@link #DEFAULT_PROFILE_ID} when unset.
     *
     * @return active profile ID
     */
    public static long currentProfileId() {
        Long id = CURRENT_PROFILE_ID.get();
        return id == null ? DEFAULT_PROFILE_ID : id;
    }

    /**
     * Returns the resolution source for the current thread, defaulting to {@link #SOURCE_DEFAULT}.
     *
     * @return resolution source identifier
     */
    public static String currentSource() {
        String source = CURRENT_SOURCE.get();
        return source == null ? SOURCE_DEFAULT : source;
    }

    /**
     * Indicates whether the active profile for the current thread was resolved from a request header
     * ({@code X-Profile-Id}, {@code X-Forwarded-User}, or {@code Remote-User}).
     *
     * @return {@code true} if resolved from an HTTP request header
     */
    public static boolean isFromHeader() {
        String source = currentSource();
        return SOURCE_HEADER.equals(source) || SOURCE_EXTERNAL_USER.equals(source);
    }

    /**
     * Sets the active learner profile ID for the current thread with the default source marker.
     *
     * @param profileId learner profile primary key
     */
    public static void setCurrentProfileId(long profileId) {
        setCurrentProfile(profileId, SOURCE_DEFAULT);
    }

    /**
     * Sets both the active learner profile ID and resolution source for the current thread.
     *
     * @param profileId learner profile primary key
     * @param source resolution source label
     */
    public static void setCurrentProfile(long profileId, String source) {
        CURRENT_PROFILE_ID.set(profileId);
        CURRENT_SOURCE.set(source == null ? SOURCE_DEFAULT : source);
    }

    /**
     * Clears thread-local profile state to prevent leakage across pooled servlet threads.
     */
    public static void clear() {
        CURRENT_PROFILE_ID.remove();
        CURRENT_SOURCE.remove();
    }
}
