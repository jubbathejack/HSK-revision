package com.hsk.app.profile;

import com.hsk.app.profile.ProfileModels.UserProfile;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Servlet filter resolving the active passwordless learner profile for every {@code /api/**}
 * request and storing it in {@link ProfileContext} for the duration of the request.
 *
 * <p>Resolution priority:
 * <ol>
 *   <li>{@code X-Profile-Id} request header (if referencing an existing profile)</li>
 *   <li>{@code hsk_profile_id} cookie (if referencing an existing profile)</li>
 *   <li>{@code X-Forwarded-User} or {@code Remote-User} header (auto-creates/resolves bound profile)</li>
 *   <li>Default seeded profile ({@code 1L}, or lowest remaining profile ID)</li>
 * </ol>
 */
@Component
public class ProfileFilter extends OncePerRequestFilter {

    /**
     * Request header allowing explicit per-request profile selection.
     */
    public static final String HEADER_PROFILE_ID = "X-Profile-Id";

    /**
     * Browser cookie persisting the learner's selected profile across page reloads.
     */
    public static final String COOKIE_PROFILE_ID = "hsk_profile_id";

    /**
     * Reverse-proxy header forwarding the authenticated upstream username (e.g. NGINX).
     */
    public static final String HEADER_FORWARDED_USER = "X-Forwarded-User";

    /**
     * Alternative reverse-proxy header forwarding the authenticated upstream username.
     */
    public static final String HEADER_REMOTE_USER = "Remote-User";

    /**
     * Profile service used to validate profile IDs and auto-create external user profiles.
     */
    private final ProfileService profileService;

    /**
     * Constructs the profile resolution filter.
     *
     * @param profileService profile service
     */
    public ProfileFilter(ProfileService profileService) {
        this.profileService = profileService;
    }

    /**
     * Skips static asset requests outside {@code /api/**}.
     *
     * @param request incoming HTTP request
     * @return {@code true} if this request should bypass profile resolution
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI();
        }
        if (path == null) {
            return true;
        }
        return !(path.equals("/api") || path.startsWith("/api/"));
    }

    /**
     * Resolves the active learner profile, populates {@link ProfileContext}, executes the downstream
     * filter chain, and unconditionally clears {@link ProfileContext} in a {@code finally} block.
     *
     * @param request incoming HTTP request
     * @param response outgoing HTTP response
     * @param filterChain remaining filter chain
     * @throws ServletException if servlet processing fails
     * @throws IOException if I/O fails
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        try {
            ResolvedProfile resolved = resolveProfile(request);
            ProfileContext.setCurrentProfile(resolved.profileId(), resolved.source());
            filterChain.doFilter(request, response);
        } finally {
            ProfileContext.clear();
        }
    }

    /**
     * Applies the ordered priority rules to resolve a valid learner profile for the request.
     *
     * @param request incoming HTTP request
     * @return resolved profile ID and source label
     */
    private ResolvedProfile resolveProfile(HttpServletRequest request) {
        Long headerId = parsePositiveLong(request.getHeader(HEADER_PROFILE_ID));
        if (headerId != null && profileService.exists(headerId)) {
            return new ResolvedProfile(headerId, ProfileContext.SOURCE_HEADER);
        }

        Long cookieId = readProfileCookie(request);
        if (cookieId != null && profileService.exists(cookieId)) {
            return new ResolvedProfile(cookieId, ProfileContext.SOURCE_COOKIE);
        }

        String externalUser = request.getHeader(HEADER_FORWARDED_USER);
        if (externalUser == null || externalUser.isBlank()) {
            externalUser = request.getHeader(HEADER_REMOTE_USER);
        }
        if (externalUser != null && !externalUser.isBlank()) {
            Optional<UserProfile> externalProfile = profileService.resolveOrCreateExternalUser(externalUser);
            if (externalProfile.isPresent()) {
                return new ResolvedProfile(externalProfile.get().id(), ProfileContext.SOURCE_EXTERNAL_USER);
            }
        }

        return new ResolvedProfile(profileService.resolveFallbackProfileId(), ProfileContext.SOURCE_DEFAULT);
    }

    /**
     * Reads and parses the {@link #COOKIE_PROFILE_ID} cookie if present.
     *
     * @param request incoming HTTP request
     * @return parsed positive profile ID, or {@code null} if absent or malformed
     */
    private Long readProfileCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (COOKIE_PROFILE_ID.equals(cookie.getName())) {
                return parsePositiveLong(cookie.getValue());
            }
        }
        return null;
    }

    /**
     * Safely parses a positive {@code long} from an untrusted header or cookie string.
     *
     * @param raw raw string value
     * @return positive {@link Long}, or {@code null} if blank, non-numeric, or non-positive
     */
    private Long parsePositiveLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(raw.trim());
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /**
     * Internal resolution result pairing a valid profile ID with its resolution source.
     *
     * @param profileId resolved learner profile ID
     * @param source resolution source label
     */
    private record ResolvedProfile(long profileId, String source) {
    }
}
