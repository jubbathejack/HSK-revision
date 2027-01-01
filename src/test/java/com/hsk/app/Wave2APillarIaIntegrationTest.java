package com.hsk.app;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-wave2a-test.db"
})
class Wave2APillarIaIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2a-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2a-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-wave2a-test.db-shm"));
    }

    @Test
    void modularCssFilesServeWithEtagNoCacheAndOfflineSafety() throws Exception {
        for (String path : List.of(
                "/styles.css",
                "/css/base.css",
                "/css/components.css",
                "/css/studio.css",
                "/css/responsive.css")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(header().exists("ETag"))
                    .andExpect(header().string("Cache-Control", containsString("no-cache")))
                    .andExpect(content().string(not(containsString("https://"))));
        }
    }

    @Test
    void phase2aJsAssetsPassOfflineAndStrictCspChecks() throws Exception {
        for (String path : List.of(
                "/js/today.js",
                "/js/dict-drawer.js",
                "/js/zen-studio.js",
                "/sw.js")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("https://"))))
                    .andExpect(content().string(not(containsString("innerHTML"))))
                    .andExpect(content().string(not(containsString("style="))));
        }

        mockMvc.perform(get("/js/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("https://"))))
                .andExpect(content().string(not(containsString(".innerHTML"))))
                .andExpect(content().string(not(containsString("style="))));
    }

    @Test
    void indexHtmlUsesFivePillarShellDictionaryDrawerZenBarAndModularCss() throws Exception {
        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/styles.css\"")))
                .andExpect(content().string(containsString("href=\"/css/base.css\"")))
                .andExpect(content().string(containsString("href=\"/css/components.css\"")))
                .andExpect(content().string(containsString("href=\"/css/studio.css\"")))
                .andExpect(content().string(containsString("href=\"/css/responsive.css\"")))
                .andExpect(content().string(containsString("data-tab=\"today\"")))
                .andExpect(content().string(containsString("data-tab=\"learn\"")))
                .andExpect(content().string(containsString("data-tab=\"studio\"")))
                .andExpect(content().string(containsString("data-tab=\"read\"")))
                .andExpect(content().string(containsString("data-tab=\"progress\"")))
                .andExpect(content().string(containsString("id=\"dict-drawer\"")))
                .andExpect(content().string(containsString("id=\"zen-session-bar\"")))
                .andExpect(content().string(not(containsString("mobile-more-sheet"))))
                .andExpect(content().string(not(containsString("https://"))));
    }

    @Test
    void serviceWorkerPrecachesModularCssAndPhase2aModules() throws Exception {
        mockMvc.perform(get("/sw.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hsk-pwa-v")))
                .andExpect(content().string(org.hamcrest.Matchers.matchesPattern("(?s).*const CACHE_VERSION = 'hsk-pwa-v(1[89]|[2-9][0-9])'.*")))
                .andExpect(content().string(containsString("/css/base.css")))
                .andExpect(content().string(containsString("/css/components.css")))
                .andExpect(content().string(containsString("/css/studio.css")))
                .andExpect(content().string(containsString("/css/responsive.css")))
                .andExpect(content().string(containsString("/js/today.js")))
                .andExpect(content().string(containsString("/js/dict-drawer.js")))
                .andExpect(content().string(containsString("/js/zen-studio.js")));
    }
}
