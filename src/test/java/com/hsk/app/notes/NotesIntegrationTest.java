package com.hsk.app.notes;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hsk.app.speech.SpeechRecognizer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "HSK_DB_PATH=/tmp/hsk-notes-integration-test.db"
})
class NotesIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private SpeechRecognizer speechRecognizer;

    @BeforeAll
    static void cleanDb() throws Exception {
        Files.deleteIfExists(Path.of("/tmp/hsk-notes-integration-test.db"));
        Files.deleteIfExists(Path.of("/tmp/hsk-notes-integration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-notes-integration-test.db-shm"));
    }

    @Test
    void crudTrimBlankDeleteValidationAndUnknownEntryReturnExpectedResponses() throws Exception {
        long profileId = createProfile("Notes-CRUD-User");
        JsonNode entry = fetchFirstEntryForLevel(2);
        long entryId = entry.get("id").asLong();

        // Absent note returns 200 with exists=false and empty noteText
        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryId").value(entryId))
                .andExpect(jsonPath("$.noteText").value(""))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.exists").value(false));

        // Saving trims leading/trailing whitespace and persists note
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("noteText", "  Compare 终于 vs 到底 (mnemonic)  \n"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryId").value(entryId))
                .andExpect(jsonPath("$.noteText").value("Compare 终于 vs 到底 (mnemonic)"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.exists").value(true));

        // Reloading returns persisted note
        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteText").value("Compare 终于 vs 到底 (mnemonic)"))
                .andExpect(jsonPath("$.exists").value(true));

        // Updating overwrites existing note cleanly
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("noteText", "Updated synonym distinction"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteText").value("Updated synonym distinction"))
                .andExpect(jsonPath("$.exists").value(true));

        // Saving blank text deletes note and returns exists=false
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "   \t\n  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entryId").value(entryId))
                .andExpect(jsonPath("$.noteText").value(""))
                .andExpect(jsonPath("$.updatedAt").value(nullValue()))
                .andExpect(jsonPath("$.exists").value(false));

        // Confirm note is gone after blank save
        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false));

        // Unknown entryId throws 404 on PUT
        mockMvc.perform(put("/api/notes/entry/999999999")
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "Should fail"))))
                .andExpect(status().isNotFound());

        // Overlong note (> 2000 chars) rejected with 400
        String tooLong = "a".repeat(2001);
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", tooLong))))
                .andExpect(status().isBadRequest());

        // Save again then test explicit DELETE (204) and idempotent repeat DELETE
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "To delete"))))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isNoContent());

        mockMvc.perform(delete("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false));
    }

    @Test
    void searchAndPaginationMatchNoteTextSimplifiedPinyinAndDefinition() throws Exception {
        long profileId = createProfile("Notes-Search-User");
        JsonNode entries = fetchEntriesForLevel(2, 3);
        assertTrue(entries.size() >= 2, "Expected at least 2 HSK Level 2 entries");

        JsonNode first = entries.get(0);
        JsonNode second = entries.get(1);
        long firstId = first.get("id").asLong();
        long secondId = second.get("id").asLong();
        String firstSimplified = first.get("simplified").asText();
        String firstPinyinNumbered = first.get("readings").get(0).get("pinyinNumbered").asText();
        String firstPinyinPlain = firstPinyinNumbered.replaceAll("[1-5\\s]+", "");
        String secondDefinition = second.get("readings").get(0).get("definition").asText();

        mockMvc.perform(put("/api/notes/entry/" + firstId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("noteText", "AlphaMnemonic 100% distinct"))))
                .andExpect(status().isOk());

        // Brief pause isn't strictly required because ORDER BY updated_at DESC, id DESC is deterministic.
        mockMvc.perform(put("/api/notes/entry/" + secondId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("noteText", "BetaSynonym comparison"))))
                .andExpect(status().isOk());

        // List all with pagination
        mockMvc.perform(get("/api/notes?limit=1&offset=0")
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.notes", hasSize(1)))
                .andExpect(jsonPath("$.notes[0].entryId").value(secondId))
                .andExpect(jsonPath("$.notes[0].simplified").value(second.get("simplified").asText()))
                .andExpect(jsonPath("$.notes[0].hskLevel").value(2))
                .andExpect(jsonPath("$.notes[0].primaryPinyin").isNotEmpty())
                .andExpect(jsonPath("$.notes[0].primaryDefinition").isNotEmpty());

        mockMvc.perform(get("/api/notes?limit=1&offset=1")
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.notes", hasSize(1)))
                .andExpect(jsonPath("$.notes[0].entryId").value(firstId));

        // Search by note text (case-insensitive)
        mockMvc.perform(get("/api/notes")
                        .param("q", "alphamnemonic")
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.notes[0].entryId").value(firstId));

        // Search by literal LIKE wildcard '%' only matches note containing '%'
        mockMvc.perform(get("/api/notes")
                        .param("q", "100%")
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.notes[0].entryId").value(firstId));

        // Search by simplified Hanzi
        mockMvc.perform(get("/api/notes")
                        .param("q", firstSimplified)
                        .header("X-Profile-Id", String.valueOf(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes[?(@.entryId == " + firstId + ")]").exists());

        // Search by plain pinyin
        if (!firstPinyinPlain.isBlank()) {
            mockMvc.perform(get("/api/notes")
                            .param("q", firstPinyinPlain)
                            .header("X-Profile-Id", String.valueOf(profileId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.notes[?(@.entryId == " + firstId + ")]").exists());
        }

        // Search by primary English definition fragment
        String defToken = extractSearchableEnglishToken(secondDefinition);
        if (!defToken.isEmpty()) {
            mockMvc.perform(get("/api/notes")
                            .param("q", defToken)
                            .header("X-Profile-Id", String.valueOf(profileId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.notes[?(@.entryId == " + secondId + ")]").exists());
        }
    }

    @Test
    void multiProfileIsolationKeepsNotesSeparateAcrossProfiles() throws Exception {
        long profileA = createProfile("Notes-Profile-A");
        long profileB = createProfile("Notes-Profile-B");
        assertNotEquals(profileA, profileB);

        long entryId = fetchFirstEntryForLevel(2).get("id").asLong();

        // Save note on Profile A
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "Profile A private note"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true));

        // Profile B does NOT see Profile A's note
        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false))
                .andExpect(jsonPath("$.noteText").value(""));

        mockMvc.perform(get("/api/notes")
                        .header("X-Profile-Id", String.valueOf(profileB)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.notes", hasSize(0)));

        // Profile B saves its own distinct note for the exact same entryId
        mockMvc.perform(put("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("noteText", "Profile B separate note"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteText").value("Profile B separate note"));

        // Verify both profiles still see only their own note
        MvcResult aList = mockMvc.perform(get("/api/notes")
                        .header("X-Profile-Id", String.valueOf(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andReturn();
        JsonNode aJson = objectMapper.readTree(aList.getResponse().getContentAsString());
        assertEquals("Profile A private note", aJson.get("notes").get(0).get("noteText").asText());

        // Deleting Profile B's note does NOT affect Profile A
        mockMvc.perform(delete("/api/notes/entry/" + entryId)
                        .with(csrf())
                        .header("X-Profile-Id", String.valueOf(profileB)))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.noteText").value("Profile A private note"));

        // Deleting Profile B cascades cleanly while Profile A remains untouched
        mockMvc.perform(delete("/api/profiles/" + profileB).with(csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/notes/entry/" + entryId)
                        .header("X-Profile-Id", String.valueOf(profileA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(true))
                .andExpect(jsonPath("$.noteText").value("Profile A private note"));
    }

    @Test
    void notesFrontendModuleServedOfflineWithStrictCspCompliance() throws Exception {
        MvcResult result = mockMvc.perform(get("/js/notes.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("export function createNotesWidget")))
                .andExpect(content().string(containsString("export function openAllNotesModal")))
                .andExpect(content().string(not(containsString("innerHTML"))))
                .andExpect(content().string(not(containsString("https://"))))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("style="), "notes.js must not contain inline style attributes");
    }

    private long createProfile(String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/profiles")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", name))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private JsonNode fetchFirstEntryForLevel(int level) throws Exception {
        JsonNode entries = fetchEntriesForLevel(level, 1);
        assertTrue(entries.size() >= 1, "Expected at least one entry for HSK level " + level);
        return entries.get(0);
    }

    private JsonNode fetchEntriesForLevel(int level, int limit) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/dictionary/search")
                        .param("level", String.valueOf(level))
                        .param("limit", String.valueOf(limit)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("hskResults");
    }

    private String extractSearchableEnglishToken(String definition) {
        if (definition == null) {
            return "";
        }
        for (String token : definition.split("[^A-Za-z]+")) {
            if (token.length() >= 4) {
                return token;
            }
        }
        return "";
    }
}
