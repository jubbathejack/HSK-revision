package com.hsk.app.handwriting;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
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
        "HSK_DB_PATH=/tmp/hsk-handwriting-config-test.db",
        "hsk.handwriting.stroke-animation-mode=instant",
        "hsk.handwriting.snap-strokes=false",
        "hsk.handwriting.show-order-numbers=false",
        "hsk.handwriting.thin-stylus-ink=true"
})
class HandwritingConfigOverrideIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @BeforeAll
    static void cleanTestDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-handwriting-config-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-handwriting-config-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-handwriting-config-test.db-shm"));
    }

    @Test
    void configEndpointReflectsPropertyOverride() throws Exception {
        mockMvc.perform(get("/api/handwriting/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strokeAnimationMode").value("instant"))
                .andExpect(jsonPath("$.smoothStrokeAnimation").value(false))
                .andExpect(jsonPath("$.snapStrokes").value(false))
                .andExpect(jsonPath("$.showOrderNumbers").value(false))
                .andExpect(jsonPath("$.thinStylusInk").value(true));
    }
}
