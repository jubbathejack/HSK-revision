package com.hsk.app.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * Configures content-based {@code ETag} generation for static frontend assets so browsers
 * automatically revalidate and refresh updated JS, CSS, and HTML across container rebuilds
 * despite reproducible JAR entry timestamps.
 */
@Configuration
public class StaticAssetCacheConfig {

    /**
     * Constructs the static asset cache configuration.
     */
    public StaticAssetCacheConfig() {
        // Default constructor.
    }

    /**
     * Registers a {@link ShallowEtagHeaderFilter} scoped strictly to static asset GET/HEAD
     * requests while leaving API endpoints (such as Range-capable audio streaming) untouched.
     *
     * @return configured {@link FilterRegistrationBean} for {@link StaticAssetEtagFilter}
     */
    @Bean
    public FilterRegistrationBean<ShallowEtagHeaderFilter> staticAssetEtagFilter() {
        FilterRegistrationBean<ShallowEtagHeaderFilter> registration =
                new FilterRegistrationBean<>(new StaticAssetEtagFilter());
        registration.addUrlPatterns("/*");
        return registration;
    }

    /**
     * {@link ShallowEtagHeaderFilter} restricted to non-API {@code GET} and {@code HEAD} requests.
     */
    private static final class StaticAssetEtagFilter extends ShallowEtagHeaderFilter {

        /**
         * Constructs the static asset ETag filter.
         */
        private StaticAssetEtagFilter() {
            // Default constructor.
        }

        /**
         * Skips ETag computation for non-GET/HEAD requests and dynamic API or actuator paths.
         *
         * @param request incoming HTTP request
         * @return {@code true} if the request should bypass ETag computation
         */
        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            String method = request.getMethod();
            if (!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
                return true;
            }
            String uri = request.getRequestURI();
            return uri == null || uri.startsWith("/api/") || uri.startsWith("/actuator/");
        }
    }
}
