package com.hsk.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-welcome-test.db",
        "HSK_SPEECH_ENABLED=false"
})
class WelcomePageIntegrationTest {

    @LocalServerPort
    private int port;

    @BeforeAll
    static void cleanDbBefore() throws Exception {
        deleteDbFiles();
    }

    @AfterAll
    static void cleanDbAfter() throws Exception {
        deleteDbFiles();
    }

    private static void deleteDbFiles() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-welcome-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-welcome-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-welcome-test.db-shm"));
    }

    @Test
    void rootWelcomePageAndStaticAssetsServeFullContentOverEmbeddedTomcat() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        String baseUrl = "http://127.0.0.1:" + port;

        HttpResponse<String> rootRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, rootRes.statusCode());
        assertTrue(rootRes.body().contains("<title>HSK 3.0 Practice</title>"));
        assertTrue(rootRes.body().contains("/js/app.js"));
        assertTrue(rootRes.headers().firstValue("Cache-Control").orElse("").contains("no-cache"));
        assertTrue(rootRes.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"));
        assertTrue(rootRes.headers().firstValue("Last-Modified").isEmpty());

        HttpResponse<String> rootStaleImsRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/"))
                        .header("If-Modified-Since", "Fri, 01 Feb 1980 00:00:00 GMT")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, rootStaleImsRes.statusCode());
        assertTrue(rootStaleImsRes.body().contains("<title>HSK 3.0 Practice</title>"));

        HttpResponse<String> appJsRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/js/app.js")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, appJsRes.statusCode());
        assertFalse(appJsRes.body().isBlank());
        assertTrue(appJsRes.body().contains("createMultiCharWriter"));
        String etag = appJsRes.headers().firstValue("ETag").orElse("");
        assertFalse(etag.isBlank());
        assertTrue(appJsRes.headers().firstValue("Cache-Control").orElse("").contains("no-cache"));
        assertTrue(appJsRes.headers().firstValue("Last-Modified").isEmpty());

        HttpResponse<String> appJsNotModifiedRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/js/app.js"))
                        .header("If-None-Match", etag)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(304, appJsNotModifiedRes.statusCode());

        HttpResponse<String> appJsStaleImsRes = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/js/app.js"))
                        .header("If-Modified-Since", "Fri, 01 Feb 1980 00:00:00 GMT")
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, appJsStaleImsRes.statusCode());
        assertFalse(appJsStaleImsRes.body().isBlank());
    }
}
