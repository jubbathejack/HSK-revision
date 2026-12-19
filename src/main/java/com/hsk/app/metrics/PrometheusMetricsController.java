package com.hsk.app.metrics;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP controller exposing Prometheus text exposition format {@code 0.0.4} metrics at
 * {@code GET /metrics} and {@code GET /actuator/prometheus}.
 */
@RestController
public class PrometheusMetricsController {

    /**
     * Bearer scheme prefix expected when {@code hsk.metrics.bearer-token} is configured.
     */
    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * Challenge header returned on unauthorized scrapes when a bearer token is configured.
     */
    private static final String WWW_AUTHENTICATE_VALUE = "Bearer realm=\"hsk-metrics\"";

    /**
     * Configuration properties controlling endpoint enablement and optional bearer auth.
     */
    private final PrometheusMetricsProperties properties;

    /**
     * Service producing the formatted Prometheus metrics payload.
     */
    private final PrometheusMetricsService metricsService;

    /**
     * Constructs the Prometheus metrics controller.
     *
     * @param properties metrics configuration properties
     * @param metricsService metrics rendering service
     */
    public PrometheusMetricsController(
            PrometheusMetricsProperties properties,
            PrometheusMetricsService metricsService) {
        this.properties = properties;
        this.metricsService = metricsService;
    }

    /**
     * Renders current application and learner progress metrics in Prometheus text exposition
     * format {@code 0.0.4}. Does not declare a {@code produces} restriction so Prometheus
     * OpenMetrics {@code Accept} headers never trigger {@code 406 Not Acceptable}.
     *
     * @param authorizationHeader optional {@code Authorization} request header
     * @return HTTP response containing Prometheus metrics text, {@code 401}, or {@code 404}
     */
    @GetMapping({"/metrics", "/actuator/prometheus"})
    public ResponseEntity<String> metrics(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorizationHeader) {
        if (!properties.isEnabled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.noStore())
                    .build();
        }
        String expectedToken = properties.getBearerToken();
        if (expectedToken != null && !expectedToken.isBlank()
                && !isBearerTokenAuthorized(authorizationHeader, expectedToken.trim())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.WWW_AUTHENTICATE, WWW_AUTHENTICATE_VALUE)
                    .build();
        }

        String payload = metricsService.renderMetrics();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_TYPE, PrometheusTextFormatter.CONTENT_TYPE_004)
                .body(payload);
    }

    /**
     * Validates a {@code Bearer <token>} header value using a constant-time byte comparison.
     *
     * @param authorizationHeader raw {@code Authorization} header value, or {@code null}
     * @param expectedToken trimmed configured bearer token
     * @return {@code true} when the header supplies the exact expected bearer token
     */
    private boolean isBearerTokenAuthorized(String authorizationHeader, String expectedToken) {
        if (authorizationHeader == null || authorizationHeader.length() <= BEARER_PREFIX.length()) {
            return false;
        }
        if (!authorizationHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return false;
        }
        String suppliedToken = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
        byte[] suppliedBytes = suppliedToken.getBytes(StandardCharsets.UTF_8);
        byte[] expectedBytes = expectedToken.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(suppliedBytes, expectedBytes);
    }
}
