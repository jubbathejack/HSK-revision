package com.hsk.app.config;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight health check endpoint for container liveness probes and reverse-proxy verification.
 */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    /**
     * Constructs the health check controller.
     */
    public HealthController() {
        // Default constructor.
    }

    /**
     * Returns an HTTP 200 status payload indicating the application is ready.
     *
     * @return response entity containing application status
     */
    @GetMapping
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "ok"));
    }
}
