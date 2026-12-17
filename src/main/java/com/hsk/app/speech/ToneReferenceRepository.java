package com.hsk.app.speech;

import com.hsk.app.profile.ProfileContext;
import com.hsk.app.speech.PronunciationEvaluator.AnalyzedReference;
import com.hsk.app.speech.PronunciationEvaluator.ExtractedReferenceSyllable;
import com.hsk.app.speech.SpeechModels.PitchPointDto;
import com.hsk.app.speech.ToneAnalyzer.ContourMetrics;
import com.hsk.app.speech.ToneReferenceModels.RecommendedCalibrationPhraseDto;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceDto;
import com.hsk.app.speech.ToneReferenceModels.ToneReferenceSyllableDto;
import com.hsk.app.speech.ToneReferenceProfile.PhraseReference;
import com.hsk.app.speech.ToneReferenceProfile.ReferenceContour;
import com.hsk.app.speech.ToneReferenceProfile.ToneCategory;
import com.hsk.app.speech.ToneSandhiNormalizer.SandhiSyllable;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * JDBC repository persisting native speaker tone reference recordings, extracted Chao pitch
 * contours, and building active {@link ToneReferenceProfile} snapshots from SQLite.
 */
@Repository
public class ToneReferenceRepository {

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper for serializing and reading 7-point Chao contour JSON arrays.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the tone reference repository.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON mapper
     */
    public ToneReferenceRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Persists a native speaker reference recording together with its extracted per-syllable
     * contours and optional validated WAV bytes.
     *
     * @param speakerLabel speaker identifier
     * @param phraseId optional linked {@code example_phrases.id}
     * @param analyzed analyzed reference metadata and syllable contours
     * @param audioWav validated 16 kHz mono WAV bytes, or {@code null}
     * @param createdAt UTC creation timestamp
     * @return generated {@code speech_tone_references.id}
     */
    public long saveReference(
            String speakerLabel,
            Long phraseId,
            AnalyzedReference analyzed,
            byte[] audioWav,
            Instant createdAt) {
        long profileId = ProfileContext.currentProfileId();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO speech_tone_references "
                            + "(profile_id, speaker_label, phrase_id, expected_text, normalized_text, "
                            + "expected_pinyin, spoken_expected_pinyin, recognized_text, syllable_count, "
                            + "duration_seconds, utterance_span_semitones, baseline_tone_score, enabled, "
                            + "audio_wav, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, profileId);
            ps.setString(2, speakerLabel);
            if (phraseId == null) {
                ps.setNull(3, Types.INTEGER);
            } else {
                ps.setLong(3, phraseId);
            }
            ps.setString(4, analyzed.expectedText());
            ps.setString(5, analyzed.normalizedText());
            ps.setString(6, analyzed.expectedPinyinTone());
            ps.setString(7, analyzed.spokenExpectedPinyin());
            ps.setString(8, analyzed.recognizedText());
            ps.setInt(9, analyzed.syllables().size());
            ps.setDouble(10, 0.0);
            ps.setDouble(11, analyzed.utteranceSpanSemitones());
            ps.setDouble(12, analyzed.baselineToneScore());
            if (audioWav == null) {
                ps.setNull(13, Types.BLOB);
            } else {
                ps.setBytes(13, audioWav);
            }
            ps.setString(14, createdAt.toString());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        long refId = key == null ? 0L : key.longValue();
        insertSyllables(refId, analyzed.syllables());
        return refId;
    }

    /**
     * Updates the recorded audio duration on a newly saved reference row.
     *
     * @param referenceId reference primary key
     * @param durationSeconds validated audio duration in seconds
     */
    public void updateDurationSeconds(long referenceId, double durationSeconds) {
        jdbcTemplate.update(
                "UPDATE speech_tone_references SET duration_seconds = ? WHERE id = ? AND profile_id = ?",
                Math.round(durationSeconds * 1000.0) / 1000.0,
                referenceId,
                ProfileContext.currentProfileId());
    }

    /**
     * Inserts all per-syllable extracted contour rows for a persisted tone reference.
     *
     * @param referenceId parent {@code speech_tone_references.id}
     * @param syllables extracted syllable contours
     */
    private void insertSyllables(long referenceId, List<ExtractedReferenceSyllable> syllables) {
        for (ExtractedReferenceSyllable syl : syllables) {
            String contourJson = syl.voiced()
                    ? objectMapper.writeValueAsString(syl.chaoPoints())
                    : "[]";
            ContourMetrics m = syl.metrics();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO speech_tone_reference_syllables "
                                + "(reference_id, syllable_index, character, base_syllable, canonical_tone, "
                                + "spoken_tone, is_final, prev_tone, next_tone, voiced, contour_json, "
                                + "start_mean, end_mean, mean_chao, min_chao, max_chao, slope, dip, "
                                + "min_pos_fraction, baseline_detected_tone, baseline_tone_score) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                ps.setLong(1, referenceId);
                ps.setInt(2, syl.syllableIndex());
                ps.setString(3, syl.character());
                ps.setString(4, syl.baseSyllable());
                ps.setInt(5, syl.canonicalTone());
                ps.setInt(6, syl.spokenTone());
                ps.setInt(7, syl.finalSyllable() ? 1 : 0);
                ps.setInt(8, syl.prevTone());
                ps.setInt(9, syl.nextTone());
                ps.setInt(10, syl.voiced() ? 1 : 0);
                ps.setString(11, contourJson);
                ps.setDouble(12, m.startMean());
                ps.setDouble(13, m.endMean());
                ps.setDouble(14, m.mean());
                ps.setDouble(15, m.min());
                ps.setDouble(16, m.max());
                ps.setDouble(17, m.slope());
                ps.setDouble(18, m.dip());
                ps.setDouble(19, m.minPosFraction());
                if (syl.baselineDetectedTone() == null) {
                    ps.setNull(20, Types.INTEGER);
                } else {
                    ps.setInt(20, syl.baselineDetectedTone());
                }
                ps.setDouble(21, syl.baselineToneScore());
                return ps;
            });
        }
    }

    /**
     * Lists all saved native speaker tone references newest-first without loading WAV BLOB payloads.
     *
     * @return list of reference DTOs with per-syllable contours
     */
    public List<ToneReferenceDto> findAllReferences() {
        long profileId = ProfileContext.currentProfileId();
        List<ReferenceHeaderRow> headers = jdbcTemplate.query(
                "SELECT id, speaker_label, phrase_id, expected_text, expected_pinyin, "
                        + "spoken_expected_pinyin, recognized_text, syllable_count, duration_seconds, "
                        + "baseline_tone_score, enabled, (audio_wav IS NOT NULL) AS has_audio, created_at "
                        + "FROM speech_tone_references WHERE profile_id = ? ORDER BY created_at DESC, id DESC",
                (rs, rowNum) -> mapHeaderRow(rs),
                profileId);
        if (headers.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ToneReferenceSyllableDto>> syllablesByRef = loadAllSyllableDtos(profileId);
        return headers.stream()
                .map(h -> toDto(h, syllablesByRef.getOrDefault(h.id(), List.of())))
                .toList();
    }

    /**
     * Looks up a single native speaker tone reference by ID without loading its WAV BLOB.
     *
     * @param id reference primary key
     * @return optional reference DTO
     */
    public Optional<ToneReferenceDto> findReferenceById(long id) {
        List<ReferenceHeaderRow> headers = jdbcTemplate.query(
                "SELECT id, speaker_label, phrase_id, expected_text, expected_pinyin, "
                        + "spoken_expected_pinyin, recognized_text, syllable_count, duration_seconds, "
                        + "baseline_tone_score, enabled, (audio_wav IS NOT NULL) AS has_audio, created_at "
                        + "FROM speech_tone_references WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> mapHeaderRow(rs),
                id,
                ProfileContext.currentProfileId());
        if (headers.isEmpty()) {
            return Optional.empty();
        }
        List<ToneReferenceSyllableDto> syllables = loadSyllableDtosForReference(id);
        return Optional.of(toDto(headers.get(0), syllables));
    }

    /**
     * Retrieves the stored 16 kHz mono WAV audio bytes for a reference recording, if present.
     *
     * @param id reference primary key
     * @return optional WAV byte array
     */
    public Optional<byte[]> findAudioWavById(long id) {
        List<byte[]> rows = jdbcTemplate.query(
                "SELECT audio_wav FROM speech_tone_references WHERE id = ? AND profile_id = ?",
                (rs, rowNum) -> rs.getBytes("audio_wav"),
                id,
                ProfileContext.currentProfileId());
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        byte[] bytes = rows.get(0);
        return bytes == null || bytes.length == 0 ? Optional.empty() : Optional.of(bytes);
    }

    /**
     * Updates whether a saved reference recording is active for tone calibration.
     *
     * @param id reference primary key
     * @param enabled desired active flag
     * @return number of rows updated ({@code 0} if not found)
     */
    public int updateEnabled(long id, boolean enabled) {
        return jdbcTemplate.update(
                "UPDATE speech_tone_references SET enabled = ? WHERE id = ? AND profile_id = ?",
                enabled ? 1 : 0,
                id,
                ProfileContext.currentProfileId());
    }

    /**
     * Deletes a saved reference recording and its cascaded syllable contours.
     *
     * @param id reference primary key
     * @return number of rows deleted ({@code 0} if not found)
     */
    public int deleteById(long id) {
        return jdbcTemplate.update(
                "DELETE FROM speech_tone_references WHERE id = ? AND profile_id = ?",
                id,
                ProfileContext.currentProfileId());
    }

    /**
     * Counts all currently enabled native speaker reference recordings.
     *
     * @return enabled reference count
     */
    public int countEnabledReferences() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM speech_tone_references WHERE profile_id = ? AND enabled = 1",
                Integer.class,
                ProfileContext.currentProfileId());
        return count == null ? 0 : count;
    }

    /**
     * Looks up canonical tone-marked pinyin for a bundled example phrase ID.
     *
     * @param phraseId {@code example_phrases.id}
     * @return optional canonical pinyin
     */
    public Optional<String> findPhrasePinyinById(long phraseId) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT pinyin_tone FROM example_phrases WHERE id = ?",
                String.class,
                phraseId);
        return rows.stream().findFirst();
    }

    /**
     * Builds an immutable {@link ToneReferenceProfile} containing all enabled native speaker
     * reference contours indexed by phrase ID, normalized Hanzi text, and global {@link ToneCategory}.
     *
     * @return active {@link ToneReferenceProfile}
     */
    public ToneReferenceProfile loadActiveProfile() {
        long profileId = ProfileContext.currentProfileId();
        List<ActiveRefHeader> headers = jdbcTemplate.query(
                "SELECT id, speaker_label, phrase_id, normalized_text, syllable_count "
                        + "FROM speech_tone_references WHERE profile_id = ? AND enabled = 1 ORDER BY id ASC",
                (rs, rowNum) -> {
                    long rawPhraseId = rs.getLong("phrase_id");
                    Long phraseId = rs.wasNull() ? null : rawPhraseId;
                    return new ActiveRefHeader(
                            rs.getLong("id"),
                            rs.getString("speaker_label"),
                            phraseId,
                            rs.getString("normalized_text"),
                            rs.getInt("syllable_count"));
                },
                profileId);
        if (headers.isEmpty()) {
            return ToneReferenceProfile.EMPTY;
        }

        Map<Long, List<ReferenceContour>> slotsByRefId = new LinkedHashMap<>();
        for (ActiveRefHeader h : headers) {
            slotsByRefId.put(h.id(), new ArrayList<>(Collections.nCopies(Math.max(0, h.syllableCount()), null)));
        }
        Map<Long, ActiveRefHeader> headerById = new LinkedHashMap<>();
        for (ActiveRefHeader h : headers) {
            headerById.put(h.id(), h);
        }

        Map<ToneCategory, List<ReferenceContour>> globalByCategory = new EnumMap<>(ToneCategory.class);
        jdbcTemplate.query(
                "SELECT s.reference_id, s.syllable_index, s.spoken_tone, s.is_final, s.voiced, s.contour_json, "
                        + "s.start_mean, s.end_mean, s.mean_chao, s.min_chao, s.max_chao, s.slope, s.dip, "
                        + "s.min_pos_fraction "
                        + "FROM speech_tone_reference_syllables s "
                        + "INNER JOIN speech_tone_references r ON r.id = s.reference_id "
                        + "WHERE r.profile_id = ? AND r.enabled = 1 AND s.voiced = 1 "
                        + "ORDER BY r.id ASC, s.syllable_index ASC",
                rs -> {
                    long refId = rs.getLong("reference_id");
                    ActiveRefHeader header = headerById.get(refId);
                    if (header == null) {
                        return;
                    }
                    double[] points = parseContourArray(rs.getString("contour_json"));
                    if (points.length < 2) {
                        return;
                    }
                    int spokenTone = rs.getInt("spoken_tone");
                    boolean isFinal = rs.getInt("is_final") != 0;
                    ReferenceContour contour = new ReferenceContour(
                            points,
                            rs.getDouble("start_mean"),
                            rs.getDouble("end_mean"),
                            rs.getDouble("mean_chao"),
                            rs.getDouble("min_chao"),
                            rs.getDouble("max_chao"),
                            rs.getDouble("slope"),
                            rs.getDouble("dip"),
                            rs.getDouble("min_pos_fraction"),
                            spokenTone,
                            isFinal,
                            header.speakerLabel());

                    int sylIdx = rs.getInt("syllable_index");
                    List<ReferenceContour> slots = slotsByRefId.get(refId);
                    if (slots != null && sylIdx >= 0 && sylIdx < slots.size()) {
                        slots.set(sylIdx, contour);
                    }
                    ToneCategory cat = ToneCategory.from(spokenTone, isFinal);
                    globalByCategory.computeIfAbsent(cat, k -> new ArrayList<>()).add(contour);
                },
                profileId);

        Map<Long, List<PhraseReference>> byPhraseId = new LinkedHashMap<>();
        Map<String, List<PhraseReference>> byNormalizedText = new LinkedHashMap<>();
        for (ActiveRefHeader h : headers) {
            PhraseReference phraseRef = new PhraseReference(
                    h.id(),
                    h.speakerLabel(),
                    h.syllableCount(),
                    slotsByRefId.get(h.id()));
            if (h.phraseId() != null) {
                byPhraseId.computeIfAbsent(h.phraseId(), k -> new ArrayList<>()).add(phraseRef);
            }
            if (h.normalizedText() != null && !h.normalizedText().isEmpty()) {
                byNormalizedText.computeIfAbsent(h.normalizedText(), k -> new ArrayList<>()).add(phraseRef);
            }
        }

        Map<Long, List<PhraseReference>> immutableByPhrase = new LinkedHashMap<>();
        byPhraseId.forEach((k, v) -> immutableByPhrase.put(k, List.copyOf(v)));
        Map<String, List<PhraseReference>> immutableByText = new LinkedHashMap<>();
        byNormalizedText.forEach((k, v) -> immutableByText.put(k, List.copyOf(v)));
        Map<ToneCategory, List<ReferenceContour>> immutableGlobal = new EnumMap<>(ToneCategory.class);
        globalByCategory.forEach((k, v) -> immutableGlobal.put(k, List.copyOf(v)));

        return new ToneReferenceProfile(headers.size(), immutableByPhrase, immutableByText, immutableGlobal);
    }

    /**
     * Selects up to {@code maxCount} HSK 1–2 example phrases greedily covering all Mandarin tone
     * categories (T1, T2, non-final half-T3, final T3, T4, neutral T5) and tone sandhi patterns.
     *
     * @param maxCount maximum recommended phrases to return
     * @return ordered list of recommended calibration phrases
     */
    public List<RecommendedCalibrationPhraseDto> findRecommendedCalibrationPhrases(int maxCount) {
        if (maxCount <= 0) {
            return List.of();
        }
        List<CandidatePhraseRow> rows = jdbcTemplate.query(
                "SELECT id, hsk_level, chinese_text, pinyin_tone, english_translation "
                        + "FROM example_phrases WHERE hsk_level IN (1, 2) "
                        + "ORDER BY hsk_level ASC, id ASC LIMIT 200",
                (rs, rowNum) -> new CandidatePhraseRow(
                        rs.getLong("id"),
                        rs.getInt("hsk_level"),
                        rs.getString("chinese_text"),
                        rs.getString("pinyin_tone"),
                        rs.getString("english_translation")));

        List<ScoredPhraseCandidate> pool = new ArrayList<>();
        for (CandidatePhraseRow row : rows) {
            if (row.chineseText().contains("/") || row.pinyinTone().contains("/")) {
                continue;
            }
            List<SandhiSyllable> syls = ToneSandhiNormalizer.normalize(row.chineseText(), row.pinyinTone());
            if (syls.size() < 4 || syls.size() > 12) {
                continue;
            }
            Set<ToneCategory> cats = EnumSet.noneOf(ToneCategory.class);
            boolean hasSandhi = false;
            for (int i = 0; i < syls.size(); i++) {
                SandhiSyllable s = syls.get(i);
                boolean isFinal = (i == syls.size() - 1);
                cats.add(ToneCategory.from(s.spokenTone(), isFinal));
                if (!s.sandhiNote().isEmpty()) {
                    hasSandhi = true;
                }
            }
            pool.add(new ScoredPhraseCandidate(row, cats, hasSandhi));
        }

        List<RecommendedCalibrationPhraseDto> selected = new ArrayList<>();
        Set<ToneCategory> covered = EnumSet.noneOf(ToneCategory.class);
        boolean coveredSandhi = false;
        List<ScoredPhraseCandidate> remaining = new ArrayList<>(pool);

        while (selected.size() < maxCount && !remaining.isEmpty()) {
            ScoredPhraseCandidate best = null;
            int bestGain = -1;
            for (ScoredPhraseCandidate cand : remaining) {
                int gain = 0;
                for (ToneCategory c : cand.categories()) {
                    if (!covered.contains(c)) {
                        gain += 2;
                    }
                }
                if (cand.hasSandhi() && !coveredSandhi) {
                    gain += 2;
                }
                if (gain > bestGain || (gain == bestGain && best != null
                        && cand.categories().size() > best.categories().size())) {
                    best = cand;
                    bestGain = gain;
                }
            }
            if (best == null) {
                break;
            }
            remaining.remove(best);
            covered.addAll(best.categories());
            if (best.hasSandhi()) {
                coveredSandhi = true;
            }
            selected.add(new RecommendedCalibrationPhraseDto(
                    best.row().id(),
                    best.row().hskLevel(),
                    best.row().chineseText(),
                    best.row().pinyinTone(),
                    best.row().englishTranslation(),
                    buildCoverageNote(best.categories(), best.hasSandhi())));
        }
        return List.copyOf(selected);
    }

    /**
     * Formats a concise human-readable tone coverage tag for a recommended calibration phrase.
     *
     * @param categories covered {@link ToneCategory} set
     * @param hasSandhi whether tone sandhi occurs in the phrase
     * @return descriptive coverage note
     */
    private static String buildCoverageNote(Set<ToneCategory> categories, boolean hasSandhi) {
        List<String> parts = new ArrayList<>();
        if (categories.contains(ToneCategory.TONE_1)) {
            parts.add("T1");
        }
        if (categories.contains(ToneCategory.TONE_2)) {
            parts.add("T2");
        }
        if (categories.contains(ToneCategory.TONE_3_NONFINAL)) {
            parts.add("T3 (half)");
        }
        if (categories.contains(ToneCategory.TONE_3_FINAL)) {
            parts.add("T3 (final)");
        }
        if (categories.contains(ToneCategory.TONE_4)) {
            parts.add("T4");
        }
        if (categories.contains(ToneCategory.TONE_5)) {
            parts.add("Neutral");
        }
        String note = "Covers " + String.join(", ", parts);
        return hasSandhi ? note + " · Sandhi" : note;
    }

    /**
     * Loads all syllable contour DTOs for a learner profile grouped by {@code reference_id}.
     *
     * @param profileId learner profile primary key
     * @return map of {@code reference_id} to ordered syllable DTOs
     */
    private Map<Long, List<ToneReferenceSyllableDto>> loadAllSyllableDtos(long profileId) {
        Map<Long, List<ToneReferenceSyllableDto>> grouped = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT s.reference_id, s.syllable_index, s.character, s.base_syllable, s.canonical_tone, "
                        + "s.spoken_tone, s.is_final, s.voiced, s.contour_json, s.baseline_detected_tone, "
                        + "s.baseline_tone_score "
                        + "FROM speech_tone_reference_syllables s "
                        + "INNER JOIN speech_tone_references r ON r.id = s.reference_id "
                        + "WHERE r.profile_id = ? "
                        + "ORDER BY s.reference_id ASC, s.syllable_index ASC",
                rs -> {
                    long refId = rs.getLong("reference_id");
                    grouped.computeIfAbsent(refId, k -> new ArrayList<>()).add(mapSyllableDto(rs));
                },
                profileId);
        return grouped;
    }

    /**
     * Loads ordered syllable contour DTOs for a single {@code reference_id}.
     *
     * @param referenceId reference primary key
     * @return ordered list of syllable DTOs
     */
    private List<ToneReferenceSyllableDto> loadSyllableDtosForReference(long referenceId) {
        return jdbcTemplate.query(
                "SELECT reference_id, syllable_index, character, base_syllable, canonical_tone, "
                        + "spoken_tone, is_final, voiced, contour_json, baseline_detected_tone, "
                        + "baseline_tone_score "
                        + "FROM speech_tone_reference_syllables WHERE reference_id = ? "
                        + "ORDER BY syllable_index ASC",
                (rs, rowNum) -> mapSyllableDto(rs),
                referenceId);
    }

    /**
     * Maps a {@code speech_tone_reference_syllables} result set row to {@link ToneReferenceSyllableDto}.
     *
     * @param rs SQL result set positioned at a syllable row
     * @return mapped {@link ToneReferenceSyllableDto}
     * @throws java.sql.SQLException if column reading fails
     */
    private ToneReferenceSyllableDto mapSyllableDto(java.sql.ResultSet rs) throws java.sql.SQLException {
        int rawDetected = rs.getInt("baseline_detected_tone");
        Integer detected = rs.wasNull() ? null : rawDetected;
        boolean voiced = rs.getInt("voiced") != 0;
        double[] pts = voiced ? parseContourArray(rs.getString("contour_json")) : new double[0];
        return new ToneReferenceSyllableDto(
                rs.getInt("syllable_index"),
                rs.getString("character"),
                rs.getString("base_syllable"),
                rs.getInt("canonical_tone"),
                rs.getInt("spoken_tone"),
                rs.getInt("is_final") != 0,
                voiced,
                detected,
                rs.getDouble("baseline_tone_score"),
                ReferenceContour.toPitchPoints(pts));
    }

    /**
     * Maps a {@code speech_tone_references} header row without reading the WAV BLOB column.
     *
     * @param rs SQL result set positioned at a header row
     * @return mapped {@link ReferenceHeaderRow}
     * @throws java.sql.SQLException if column reading fails
     */
    private static ReferenceHeaderRow mapHeaderRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        long rawPhraseId = rs.getLong("phrase_id");
        Long phraseId = rs.wasNull() ? null : rawPhraseId;
        return new ReferenceHeaderRow(
                rs.getLong("id"),
                rs.getString("speaker_label"),
                phraseId,
                rs.getString("expected_text"),
                rs.getString("expected_pinyin"),
                rs.getString("spoken_expected_pinyin"),
                rs.getString("recognized_text"),
                rs.getInt("syllable_count"),
                rs.getDouble("duration_seconds"),
                rs.getDouble("baseline_tone_score"),
                rs.getInt("enabled") != 0,
                rs.getInt("has_audio") != 0,
                rs.getString("created_at"));
    }

    /**
     * Converts a header row and its syllable list into a {@link ToneReferenceDto}.
     *
     * @param h header row
     * @param syllables syllable DTOs
     * @return complete {@link ToneReferenceDto}
     */
    private static ToneReferenceDto toDto(ReferenceHeaderRow h, List<ToneReferenceSyllableDto> syllables) {
        int voicedCount = 0;
        int missedCount = 0;
        for (ToneReferenceSyllableDto s : syllables) {
            if (s.voiced()) {
                voicedCount++;
                if (s.baselineToneScore() < 0.65) {
                    missedCount++;
                }
            }
        }
        return new ToneReferenceDto(
                h.id(),
                h.speakerLabel(),
                h.phraseId(),
                h.expectedText(),
                h.expectedPinyin(),
                h.spokenExpectedPinyin(),
                h.recognizedText(),
                h.syllableCount(),
                voicedCount,
                h.durationSeconds(),
                h.baselineToneScore(),
                missedCount,
                h.enabled(),
                h.hasAudio(),
                h.createdAt(),
                List.copyOf(syllables));
    }

    /**
     * Parses a JSON array of Chao 1–5 floats into a primitive {@code double[]} array.
     *
     * @param json JSON string (e.g. {@code [2.4, 2.7, ...]})
     * @return parsed Chao values, or empty array if invalid
     */
    private double[] parseContourArray(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return new double[0];
        }
        List<Double> list = objectMapper.readValue(json, new TypeReference<>() {
        });
        double[] out = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            out[i] = list.get(i);
        }
        return out;
    }

    /**
     * Internal row projection for {@code speech_tone_references} headers.
     *
     * @param id reference primary key
     * @param speakerLabel speaker label
     * @param phraseId optional example phrase ID
     * @param expectedText expected Chinese text
     * @param expectedPinyin canonical pinyin
     * @param spokenExpectedPinyin spoken sandhi pinyin
     * @param recognizedText ASR transcript
     * @param syllableCount syllable count
     * @param durationSeconds duration in seconds
     * @param baselineToneScore average baseline tone score
     * @param enabled enabled flag
     * @param hasAudio whether audio BLOB is stored
     * @param createdAt ISO-8601 timestamp
     */
    private record ReferenceHeaderRow(
            long id,
            String speakerLabel,
            Long phraseId,
            String expectedText,
            String expectedPinyin,
            String spokenExpectedPinyin,
            String recognizedText,
            int syllableCount,
            double durationSeconds,
            double baselineToneScore,
            boolean enabled,
            boolean hasAudio,
            String createdAt) {
    }

    /**
     * Lightweight active reference header projection used when loading {@link ToneReferenceProfile}.
     *
     * @param id reference ID
     * @param speakerLabel speaker label
     * @param phraseId optional phrase ID
     * @param normalizedText Hanzi-only normalized text
     * @param syllableCount expected syllable count
     */
    private record ActiveRefHeader(
            long id,
            String speakerLabel,
            Long phraseId,
            String normalizedText,
            int syllableCount) {
    }

    /**
     * Candidate row projected from {@code example_phrases} when selecting calibration sentences.
     *
     * @param id phrase ID
     * @param hskLevel HSK level
     * @param chineseText Chinese text
     * @param pinyinTone tone-marked pinyin
     * @param englishTranslation English translation
     */
    private record CandidatePhraseRow(
            long id,
            int hskLevel,
            String chineseText,
            String pinyinTone,
            String englishTranslation) {
    }

    /**
     * Phrase candidate paired with its covered {@link ToneCategory} set for greedy selection.
     *
     * @param row database phrase row
     * @param categories covered tone categories
     * @param hasSandhi whether tone sandhi occurs in the phrase
     */
    private record ScoredPhraseCandidate(
            CandidatePhraseRow row,
            Set<ToneCategory> categories,
            boolean hasSandhi) {
    }
}
