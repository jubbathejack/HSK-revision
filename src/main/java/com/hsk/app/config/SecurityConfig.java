package com.hsk.app.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Spring Security configuration tailored for single-user passwordless operation behind an NGINX HTTPS reverse proxy.
 * Enforces strict Content-Security-Policy, security headers, and CSRF protection without interfering with
 * upstream NGINX HTTP Basic Authentication headers.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /**
     * Strict Content-Security-Policy blocking all external origins to guarantee offline integrity.
     */
    private static final String STRICT_CSP =
            "default-src 'self'; "
            + "script-src 'self'; "
            + "style-src 'self'; "
            + "img-src 'self' data:; "
            + "font-src 'self'; "
            + "connect-src 'self'; "
            + "media-src 'self' blob:; "
            + "worker-src 'self'; "
            + "frame-ancestors 'none'; "
            + "object-src 'none'; "
            + "base-uri 'self'; "
            + "form-action 'self'";

    /**
     * Constructs the security configuration bean.
     */
    public SecurityConfig() {
        // Default constructor.
    }

    /**
     * Configures HTTP security headers, CSRF cookie handling, and passwordless single-user access.
     * HTTP Basic and form login are explicitly disabled so forwarded Authorization headers from NGINX
     * Basic Auth do not cause upstream 401 challenges.
     *
     * @param http the {@link HttpSecurity} builder
     * @return the configured {@link SecurityFilterChain}
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        CsrfTokenRequestAttributeHandler requestHandler = new CsrfTokenRequestAttributeHandler();
        requestHandler.setCsrfRequestAttributeName(null);

        return http
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(requestHandler))
                .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class)
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(STRICT_CSP))
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::deny)
                        .referrerPolicy(referrer -> referrer.policy(
                                ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "microphone=(self)")))
                .build();
    }

    /**
     * Filter ensuring the deferred {@link CsrfToken} is materialized so the {@code XSRF-TOKEN} cookie
     * is issued on initial GET requests from iPad/iPhone and desktop browsers.
     */
    private static final class CsrfCookieFilter extends OncePerRequestFilter {

        /**
         * Constructs the CSRF cookie filter.
         */
        private CsrfCookieFilter() {
            // Default constructor.
        }

        /**
         * Forces evaluation of the request's {@link CsrfToken} before continuing the filter chain.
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
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (csrfToken != null) {
                csrfToken.getToken();
            }
            filterChain.doFilter(request, response);
        }
    }
}
