package com.hsk.app.metrics;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PrometheusMetricsControllerTest {

    private PrometheusMetricsProperties properties;
    private PrometheusMetricsService metricsService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        properties = new PrometheusMetricsProperties();
        metricsService = mock(PrometheusMetricsService.class);
        when(metricsService.renderMetrics()).thenReturn(
                "# HELP hsk_profiles Total number of configured learner profiles.\n"
                        + "# TYPE hsk_profiles gauge\n"
                        + "hsk_profiles 1\n");
        mockMvc = MockMvcBuilders
                .standaloneSetup(new PrometheusMetricsController(properties, metricsService))
                .build();
    }

    @Test
    void returnsNotFoundWhenDisabled() throws Exception {
        properties.setEnabled(false);

        mockMvc.perform(get("/metrics"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"));

        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void enforcesBearerTokenWhenConfigured() throws Exception {
        properties.setBearerToken("secret-token-123");

        mockMvc.perform(get("/metrics"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer realm=\"hsk-metrics\""))
                .andExpect(header().string("Cache-Control", "no-store"));

        mockMvc.perform(get("/metrics").header("Authorization", "Bearer wrong-token"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/metrics").header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/metrics").header("Authorization", "Bearer secret-token-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", PrometheusTextFormatter.CONTENT_TYPE_004))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("hsk_profiles 1")));

        mockMvc.perform(get("/actuator/prometheus").header("Authorization", "bearer secret-token-123"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", PrometheusTextFormatter.CONTENT_TYPE_004));
    }

    @Test
    void allowsPasswordlessScrapesAndIgnoresBasicAuthWhenTokenIsBlank() throws Exception {
        properties.setBearerToken("");

        mockMvc.perform(get("/metrics")
                        .header("Authorization", "Basic dXNlcjpwYXNz")
                        .header("Accept",
                                "application/openmetrics-text;version=1.0.0;escaping=allow-utf-8;q=0.6,"
                                        + "text/plain;version=0.0.4;q=0.1,*/*;q=0.1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", PrometheusTextFormatter.CONTENT_TYPE_004))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("hsk_profiles 1")));
    }
}
