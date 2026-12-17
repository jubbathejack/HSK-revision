package com.hsk.app.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hsk.app.profile.ProfileModels.CreateProfileRequest;
import com.hsk.app.profile.ProfileModels.UpdateProfileRequest;
import com.hsk.app.profile.ProfileModels.UserProfile;
import com.hsk.app.profile.ProfileService.ProfileConflictException;
import com.hsk.app.profile.ProfileService.ProfileValidationException;
import com.hsk.app.speech.ToneReferenceService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ProfileServiceTest {

    private ProfileRepository repository;
    private ToneReferenceService toneReferenceService;
    private ProfileService service;

    @BeforeEach
    void setUp() {
        repository = mock(ProfileRepository.class);
        toneReferenceService = mock(ToneReferenceService.class);
        service = new ProfileService(repository, toneReferenceService);
    }

    @Test
    void createProfileValidatesNameColorAndDuplicates() {
        when(repository.findByNameIgnoreCase("Alice")).thenReturn(Optional.empty());
        when(repository.createProfile(eq("Alice"), eq("#1d5f8a"), isNull(), any(Instant.class)))
                .thenReturn(new UserProfile(2L, "Alice", "#1d5f8a", null, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z"));

        UserProfile created = service.createProfile(new CreateProfileRequest("  Alice\u0007 ", "#1D5F8A"));
        assertEquals(2L, created.id());
        assertEquals("Alice", created.name());
        assertEquals("#1d5f8a", created.avatarColor());

        // Blank name rejected
        assertThrows(ProfileValidationException.class,
                () -> service.createProfile(new CreateProfileRequest("   ", null)));

        // Over-length name rejected
        assertThrows(ProfileValidationException.class,
                () -> service.createProfile(new CreateProfileRequest("A".repeat(41), null)));

        // Invalid color rejected
        assertThrows(ProfileValidationException.class,
                () -> service.createProfile(new CreateProfileRequest("Bob", "not-a-color")));

        // Duplicate name rejected
        when(repository.findByNameIgnoreCase("Alice"))
                .thenReturn(Optional.of(created));
        assertThrows(ProfileConflictException.class,
                () -> service.createProfile(new CreateProfileRequest("Alice", null)));
    }

    @Test
    void updateProfilePreservesExistingColorWhenOmittedAndChecksConflicts() {
        UserProfile existing = new UserProfile(2L, "Alice", "#2d6a4f", null, "t1", "t1");
        UserProfile other = new UserProfile(3L, "Bob", "#1d5f8a", null, "t1", "t1");
        when(repository.findById(2L)).thenReturn(Optional.of(existing));
        when(repository.findByNameIgnoreCase("Alicia")).thenReturn(Optional.empty());
        when(repository.findByNameIgnoreCase("Bob")).thenReturn(Optional.of(other));

        assertThrows(ProfileConflictException.class,
                () -> service.updateProfile(2L, new UpdateProfileRequest("Bob", null)));

        when(repository.updateProfile(eq(2L), eq("Alicia"), eq("#2d6a4f"), any(Instant.class))).thenReturn(1);
        UserProfile updated = new UserProfile(2L, "Alicia", "#2d6a4f", null, "t1", "t2");
        when(repository.findById(2L)).thenReturn(Optional.of(existing)).thenReturn(Optional.of(updated));

        Optional<UserProfile> result = service.updateProfile(2L, new UpdateProfileRequest("Alicia", ""));
        assertTrue(result.isPresent());
        assertEquals("Alicia", result.get().name());
        assertEquals("#2d6a4f", result.get().avatarColor());
    }

    @Test
    void deleteProfileRefusesLastRemainingProfileAndEvictsToneCacheOnDelete() {
        when(repository.existsById(1L)).thenReturn(true);
        when(repository.countProfiles()).thenReturn(1L);

        assertThrows(ProfileValidationException.class, () -> service.deleteProfile(1L));

        when(repository.existsById(2L)).thenReturn(true);
        when(repository.countProfiles()).thenReturn(2L);
        when(repository.deleteProfile(2L)).thenReturn(1);

        assertTrue(service.deleteProfile(2L));
        verify(toneReferenceService).invalidateProfile(2L);

        when(repository.existsById(99L)).thenReturn(false);
        assertFalse(service.deleteProfile(99L));
    }

    @Test
    void resolveOrCreateExternalUserDisambiguatesCollidingDisplayNames() {
        when(repository.findByExternalUser("alice")).thenReturn(Optional.empty());
        when(repository.findByNameIgnoreCase("alice"))
                .thenReturn(Optional.of(new UserProfile(2L, "Alice", "#b53a2d", null, "t1", "t1")));
        when(repository.findByNameIgnoreCase("alice (2)")).thenReturn(Optional.empty());
        when(repository.createProfile(eq("alice (2)"), any(String.class), eq("alice"), any(Instant.class)))
                .thenReturn(new UserProfile(3L, "alice (2)", "#2d6a4f", "alice", "t2", "t2"));

        Optional<UserProfile> resolved = service.resolveOrCreateExternalUser("  alice  ");
        assertTrue(resolved.isPresent());
        assertEquals("alice (2)", resolved.get().name());
        assertEquals("alice", resolved.get().externalUser());
    }

    @Test
    void flywayV7UpgradePreservesExistingLearnerRowsAndEnforcesScopedConstraintsAndCascadeDelete() throws Exception {
        Path tempDb = Path.of("/tmp/hsk-v7-migration-test.db");
        Files.deleteIfExists(tempDb);
        Files.deleteIfExists(Path.of("/tmp/hsk-v7-migration-test.db-wal"));
        Files.deleteIfExists(Path.of("/tmp/hsk-v7-migration-test.db-shm"));

        try {
            DriverManagerDataSource ds = new DriverManagerDataSource(
                    "jdbc:sqlite:" + tempDb + "?foreign_keys=on");

            // Migrate strictly up to V6 first
            Flyway.configure()
                    .dataSource(ds)
                    .locations("classpath:db/migration")
                    .target("6")
                    .load()
                    .migrate();

            JdbcTemplate jdbc = new JdbcTemplate(ds);

            // Seed minimal curriculum rows needed by learner foreign keys
            jdbc.update("INSERT INTO hsk_entries (id, simplified, hsk_level, entry_type, source_order) "
                    + "VALUES (10, '你好', 1, 'word', 1)");
            jdbc.update("INSERT INTO hanzi_characters (char_utf8, first_hsk_level, stroke_count, pinyin_json, "
                    + "radical, decomposition, svg_paths_json, medians_json) "
                    + "VALUES ('你', 1, 7, '[\"nǐ\"]', '亻', '⿰亻尔', '[]', '[]')");
            jdbc.update("INSERT INTO example_phrases (id, hsk_level, chinese_text, pinyin_tone, "
                    + "english_translation, tokens_json) VALUES (20, 1, '你好！', 'nǐ hǎo', 'Hello!', '[\"你好\"]')");
            jdbc.update("INSERT INTO lessons (id, slug, hsk_level, lesson_number, title, summary, "
                    + "objectives_json, grammar_notes_json, estimated_minutes) "
                    + "VALUES (30, 'hsk1-l01', 1, 1, 'Greetings', 'Basics', '[]', '[]', 15)");

            // Populate every learner-owned table BEFORE V7
            jdbc.update("INSERT INTO srs_cards (id, entry_id, card_type, state, due_at) "
                    + "VALUES (100, 10, 'recognition', 'review', '2026-12-20T00:00:00Z')");
            jdbc.update("INSERT INTO review_logs (id, card_id, rating, response_time_ms, reviewed_at) "
                    + "VALUES (101, 100, 4, 900, '2026-12-17T10:00:00Z')");
            jdbc.update("INSERT INTO handwriting_attempts (id, char_utf8, mode, stroke_count_expected, "
                    + "stroke_count_actual, order_matched, score, passed, attempted_at) "
                    + "VALUES (102, '你', 'freehand', 7, 7, 1, 0.92, 1, '2026-12-17T10:01:00Z')");
            jdbc.update("INSERT INTO quiz_sessions (id, hsk_level_filter, quiz_mode, total_questions, "
                    + "correct_count, started_at, completed_at, lesson_id) "
                    + "VALUES (103, 1, 'mixed', 5, 4, '2026-12-17T10:02:00Z', '2026-12-17T10:05:00Z', 30)");
            jdbc.update("INSERT INTO quiz_answers (id, session_id, entry_id, question_type, prompt_text, "
                    + "expected_answer, submitted_answer, is_correct, answered_at) "
                    + "VALUES (104, 103, 10, 'hanzi_to_meaning', '你好', 'hello', 'hello', 1, '2026-12-17T10:03:00Z')");
            jdbc.update("INSERT INTO lesson_progress (lesson_id, status, current_step, vocab_reviewed, "
                    + "grammar_reviewed, handwriting_passed_json, best_quiz_score, attempts_count, "
                    + "started_at, completed_at, updated_at) "
                    + "VALUES (30, 'completed', 4, 1, 1, '[\"你\"]', 0.95, 1, "
                    + "'2026-12-17T10:00:00Z', '2026-12-17T10:05:00Z', '2026-12-17T10:05:00Z')");
            jdbc.update("INSERT INTO speech_attempts (id, target_type, entry_id, phrase_id, expected_text, "
                    + "expected_pinyin, recognized_text, recognized_pinyin, overall_score, segmental_score, "
                    + "tone_score, passed, syllable_details_json, attempted_at) "
                    + "VALUES (105, 'entry', 10, 20, '你好', 'nǐ hǎo', '你好', 'ni3 hao3', 0.9, 0.95, "
                    + "0.85, 1, '[]', '2026-12-17T10:06:00Z')");
            jdbc.update("INSERT INTO speech_tone_references (id, speaker_label, phrase_id, expected_text, "
                    + "normalized_text, expected_pinyin, spoken_expected_pinyin, recognized_text, "
                    + "syllable_count, duration_seconds, utterance_span_semitones, baseline_tone_score, "
                    + "enabled, audio_wav, created_at) "
                    + "VALUES (106, 'Native', 20, '你好', '你好', 'nǐ hǎo', 'ní hǎo', '你好', 2, 1.2, "
                    + "8.5, 0.91, 1, NULL, '2026-12-17T10:07:00Z')");
            jdbc.update("INSERT INTO speech_tone_reference_syllables (id, reference_id, syllable_index, "
                    + "character, base_syllable, canonical_tone, spoken_tone, is_final, prev_tone, next_tone, "
                    + "voiced, contour_json, start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip, "
                    + "min_pos_fraction, baseline_detected_tone, baseline_tone_score) "
                    + "VALUES (107, 106, 0, '你', 'ni', 3, 2, 0, 0, 3, 1, '[2.5,3.5]', 2.5, 3.5, 3.0, 2.5, "
                    + "3.5, 1.0, 0.0, 0.1, 2, 0.9)");

            // Now apply V7 migration with foreign_keys=on
            Flyway.configure()
                    .dataSource(ds)
                    .locations("classpath:db/migration")
                    .load()
                    .migrate();

            // Verify Default profile #1 exists and all pre-existing rows retained with profile_id = 1
            assertEquals("Default", jdbc.queryForObject(
                    "SELECT name FROM user_profiles WHERE id = 1", String.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM srs_cards WHERE id = 100", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM review_logs WHERE id = 101", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM handwriting_attempts WHERE id = 102", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM quiz_sessions WHERE id = 103", Long.class));
            assertEquals(103L, jdbc.queryForObject("SELECT session_id FROM quiz_answers WHERE id = 104", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM lesson_progress WHERE lesson_id = 30", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM speech_attempts WHERE id = 105", Long.class));
            assertEquals(1L, jdbc.queryForObject("SELECT profile_id FROM speech_tone_references WHERE id = 106", Long.class));
            assertEquals(106L, jdbc.queryForObject("SELECT reference_id FROM speech_tone_reference_syllables WHERE id = 107", Long.class));

            // Create profile #2 and verify UNIQUE constraints allow identical (entry_id, card_type) and (lesson_id)
            jdbc.update("INSERT INTO user_profiles (id, name, avatar_color, created_at, updated_at) "
                    + "VALUES (2, 'Learner 2', '#2d6a4f', datetime('now'), datetime('now'))");
            jdbc.update("INSERT INTO srs_cards (id, profile_id, entry_id, card_type, state, due_at) "
                    + "VALUES (200, 2, 10, 'recognition', 'new', '2026-12-20T00:00:00Z')");
            jdbc.update("INSERT INTO review_logs (id, profile_id, card_id, rating, response_time_ms, reviewed_at) "
                    + "VALUES (201, 2, 200, 3, 500, '2026-12-17T11:00:00Z')");
            jdbc.update("INSERT INTO lesson_progress (profile_id, lesson_id, status, current_step, updated_at) "
                    + "VALUES (2, 30, 'in_progress', 1, '2026-12-17T11:00:00Z')");
            jdbc.update("INSERT INTO quiz_sessions (id, profile_id, hsk_level_filter, quiz_mode, total_questions, started_at) "
                    + "VALUES (203, 2, 1, 'mixed', 1, '2026-12-17T11:00:00Z')");
            jdbc.update("INSERT INTO quiz_answers (id, session_id, entry_id, question_type, prompt_text, "
                    + "expected_answer, submitted_answer, is_correct, answered_at) "
                    + "VALUES (204, 203, 10, 'hanzi_to_meaning', '你好', 'hello', 'hello', 1, '2026-12-17T11:00:00Z')");
            jdbc.update("INSERT INTO speech_tone_references (id, profile_id, speaker_label, phrase_id, expected_text, "
                    + "normalized_text, expected_pinyin, spoken_expected_pinyin, recognized_text, syllable_count, "
                    + "duration_seconds, utterance_span_semitones, baseline_tone_score, enabled, created_at) "
                    + "VALUES (206, 2, 'Ref2', 20, '你好', '你好', 'nǐ hǎo', 'ní hǎo', '你好', 2, 1.0, 7.0, 0.8, 1, '2026-12-17T11:00:00Z')");
            jdbc.update("INSERT INTO speech_tone_reference_syllables (id, reference_id, syllable_index, character, "
                    + "base_syllable, canonical_tone, spoken_tone, is_final, voiced, contour_json, start_mean, end_mean, "
                    + "mean_chao, min_chao, max_chao, slope, dip, min_pos_fraction, baseline_tone_score) "
                    + "VALUES (207, 206, 0, '你', 'ni', 3, 2, 0, 1, '[2.5,3.5]', 2.5, 3.5, 3.0, 2.5, 3.5, 1.0, 0.0, 0.1, 0.8)");

            // Deleting profile #2 cascades ONLY profile #2 rows (including children quiz_answers & tone syllables)
            jdbc.update("DELETE FROM user_profiles WHERE id = 2");
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM srs_cards", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM review_logs", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM lesson_progress", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM quiz_sessions", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM quiz_answers", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM speech_tone_references", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM speech_tone_reference_syllables", Integer.class));
            assertNotNull(jdbc.queryForObject("SELECT status FROM lesson_progress WHERE profile_id = 1 AND lesson_id = 30", String.class));
        } finally {
            Files.deleteIfExists(tempDb);
            Files.deleteIfExists(Path.of("/tmp/hsk-v7-migration-test.db-wal"));
            Files.deleteIfExists(Path.of("/tmp/hsk-v7-migration-test.db-shm"));
        }
    }
}
