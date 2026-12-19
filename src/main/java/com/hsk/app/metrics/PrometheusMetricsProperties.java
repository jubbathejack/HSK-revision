package com.hsk.app.metrics;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties controlling the built-in Prometheus text exposition exporter.
 */
@Component
@ConfigurationProperties(prefix = "hsk.metrics")
public class PrometheusMetricsProperties {

    /**
     * Whether the Prometheus metrics endpoints ({@code /metrics} and {@code /actuator/prometheus})
     * are enabled.
     */
    private boolean enabled = true;

    /**
     * Optional bearer token required in the {@code Authorization: Bearer <token>} header when
     * non-blank. Leave blank for passwordless local-network scraping.
     */
    private String bearerToken = "";

    /**
     * Constructs metrics properties with default values.
     */
    public PrometheusMetricsProperties() {
        // Default constructor for Spring Boot property binding.
    }

    /**
     * Returns whether the Prometheus metrics endpoints are enabled.
     *
     * @return {@code true} when enabled
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Sets whether the Prometheus metrics endpoints are enabled.
     *
     * @param enabled enablement flag
     */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Returns the configured optional bearer token required to scrape metrics.
     *
     * @return bearer token string, or empty string when authentication is disabled
     */
    public String getBearerToken() {
        return bearerToken;
    }

    /**
     * Sets the optional bearer token required to scrape metrics.
     *
     * @param bearerToken bearer token string, or {@code null}/blank to disable token checks
     */
    public void setBearerToken(String bearerToken) {
        this.bearerToken = bearerToken == null ? "" : bearerToken;
    }
}
