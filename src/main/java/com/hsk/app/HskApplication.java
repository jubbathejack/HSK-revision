package com.hsk.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the offline HSK 3.0 practice and training web application.
 */
@SpringBootApplication
public class HskApplication {

    /**
     * Constructs the Spring Boot application class.
     */
    public HskApplication() {
        // Default constructor required for Spring configuration proxies.
    }

    /**
     * Launches the HSK 3.0 web application.
     *
     * @param args command-line arguments passed to the JVM
     */
    public static void main(String[] args) {
        SpringApplication.run(HskApplication.class, args);
    }
}
