package com.hsk.app.dictionary;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Seeds the SQLite database on first startup using the bundled offline HSK 3.0 vocabulary,
 * Make Me a Hanzi stroke geometry, Tatoeba example phrases, and CC-CEDICT datasets.
 */
@Component
@Order(1)
public class OfflineDataSeeder implements ApplicationRunner {

    /**
     * Logger for dataset seeding progress and timing.
     */
    private static final Logger LOG = LoggerFactory.getLogger(OfflineDataSeeder.class);

    /**
     * JDBC batch chunk size for bulk-inserting CC-CEDICT rows efficiently.
     */
    private static final int BATCH_SIZE = 2000;

    /**
     * JDBC template used for schema checks and parameterized inserts.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper used to read bundled JSON datasets.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the offline data seeder.
     *
     * @param jdbcTemplate JDBC template connected to SQLite
     * @param objectMapper Jackson JSON object mapper
     */
    public OfflineDataSeeder(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Incrementally populates and upgrades the offline datasets inside a single transaction,
     * preserving existing rows and user progress while seeding newly added HSK 3.0 levels.
     *
     * @param args Spring Boot application arguments
     * @throws IOException if any bundled classpath resource cannot be read
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        long startMs = System.currentTimeMillis();
        VocabSeedSummary vocabSummary = seedHskVocabulary();
        Map<String, Integer> charMinLevel = computeCharMinLevels();
        boolean charsUpdated = seedHanziCharacters(charMinLevel, vocabSummary.insertedCount() > 0);
        boolean phrasesUpdated = seedExamplePhrases(vocabSummary.wordToIds(), vocabSummary.insertedEntryIds());
        boolean cedictUpdated = seedCedictIfEmpty();

        if (vocabSummary.insertedCount() > 0 || charsUpdated || phrasesUpdated || cedictUpdated) {
            LOG.info("Completed offline dataset seeding/upgrade in {} ms.",
                    System.currentTimeMillis() - startMs);
        } else {
            LOG.info("Offline datasets already up to date ({} HSK entries).", vocabSummary.totalCount());
        }
    }

    /**
     * Reads {@code data/hsk-vocab-1-9.json} and batch-inserts any missing HSK entries, readings, and
     * FTS5 index rows keyed by {@code (hskLevel, sourceOrder)}.
     *
     * @return vocabulary seeding summary including total word-to-ID map and newly inserted IDs
     * @throws IOException if the resource cannot be read
     */
    private VocabSeedSummary seedHskVocabulary() throws IOException {
        Map<String, Long> existingByKey = new HashMap<>();
        Map<String, List<Long>> wordToIds = new HashMap<>();
        jdbcTemplate.query("SELECT id, simplified, hsk_level, source_order FROM hsk_entries", rs -> {
            long id = rs.getLong("id");
            String simplified = rs.getString("simplified");
            int lvl = rs.getInt("hsk_level");
            int order = rs.getInt("source_order");
            existingByKey.put(lvl + ":" + order, id);
            wordToIds.computeIfAbsent(simplified, k -> new ArrayList<>()).add(id);
        });

        ClassPathResource resource = new ClassPathResource("data/hsk-vocab-1-9.json");
        JsonNode root;
        try (InputStream in = resource.getInputStream()) {
            root = objectMapper.readTree(in);
        }

        JsonNode entries = root.get("entries");
        List<JsonNode> missingEntries = new ArrayList<>();
        for (JsonNode entry : entries) {
            String key = entry.get("hskLevel").asInt() + ":" + entry.get("sourceOrder").asInt();
            if (!existingByKey.containsKey(key)) {
                missingEntries.add(entry);
            }
        }

        if (missingEntries.isEmpty()) {
            return new VocabSeedSummary(existingByKey.size(), 0, wordToIds, Set.of());
        }

        for (int start = 0; start < missingEntries.size(); start += BATCH_SIZE) {
            List<JsonNode> chunk = missingEntries.subList(start, Math.min(missingEntries.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO hsk_entries (simplified, hsk_level, entry_type, source_order) VALUES (?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            JsonNode entry = chunk.get(i);
                            ps.setString(1, entry.get("simplified").asString());
                            ps.setInt(2, entry.get("hskLevel").asInt());
                            ps.setString(3, entry.get("entryType").asString());
                            ps.setInt(4, entry.get("sourceOrder").asInt());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        // Reload IDs once after batch-inserting entries so readings and FTS can also be batch-inserted.
        Map<String, Long> refreshedByKey = new HashMap<>();
        wordToIds.clear();
        jdbcTemplate.query("SELECT id, simplified, hsk_level, source_order FROM hsk_entries", rs -> {
            long id = rs.getLong("id");
            String simplified = rs.getString("simplified");
            int lvl = rs.getInt("hsk_level");
            int order = rs.getInt("source_order");
            refreshedByKey.put(lvl + ":" + order, id);
            wordToIds.computeIfAbsent(simplified, k -> new ArrayList<>()).add(id);
        });

        List<ReadingSeedRow> readingRows = new ArrayList<>(missingEntries.size() * 2);
        List<FtsSeedRow> ftsRows = new ArrayList<>(missingEntries.size());
        Set<Long> insertedIds = new LinkedHashSet<>();

        for (JsonNode entry : missingEntries) {
            String key = entry.get("hskLevel").asInt() + ":" + entry.get("sourceOrder").asInt();
            Long entryId = refreshedByKey.get(key);
            if (entryId == null) {
                continue;
            }
            insertedIds.add(entryId);
            String simplified = entry.get("simplified").asString();
            StringBuilder ftsPlain = new StringBuilder();
            StringBuilder ftsNum = new StringBuilder();
            StringBuilder ftsDef = new StringBuilder();

            for (JsonNode reading : entry.get("readings")) {
                boolean primary = reading.get("primary").asBoolean();
                String pyTone = reading.get("pinyinTone").asString();
                String pyNum = reading.get("pinyinNumbered").asString();
                String pyPlain = reading.get("pinyinPlain").asString();
                String posTags = reading.get("posTags").asString();
                String gloss = reading.get("gloss").asString();
                String fullDef = reading.get("fullDefinition").asString();

                readingRows.add(new ReadingSeedRow(
                        entryId, primary ? 1 : 0, pyTone, pyNum, pyPlain, posTags, gloss, fullDef));

                ftsPlain.append(pyPlain).append(' ');
                ftsNum.append(pyNum).append(' ');
                ftsDef.append(fullDef).append(' ');
            }

            ftsRows.add(new FtsSeedRow(
                    entryId,
                    simplified,
                    ftsPlain.toString().trim(),
                    ftsNum.toString().trim(),
                    ftsDef.toString().trim()));
        }

        for (int start = 0; start < readingRows.size(); start += BATCH_SIZE) {
            List<ReadingSeedRow> chunk = readingRows.subList(start, Math.min(readingRows.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO hsk_entry_readings "
                            + "(entry_id, is_primary, pinyin_tone, pinyin_numbered, pinyin_plain, "
                            + "pos_tags, definition, full_definition) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ReadingSeedRow r = chunk.get(i);
                            ps.setLong(1, r.entryId());
                            ps.setInt(2, r.isPrimary());
                            ps.setString(3, r.pinyinTone());
                            ps.setString(4, r.pinyinNumbered());
                            ps.setString(5, r.pinyinPlain());
                            ps.setString(6, r.posTags());
                            ps.setString(7, r.definition());
                            ps.setString(8, r.fullDefinition());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        for (int start = 0; start < ftsRows.size(); start += BATCH_SIZE) {
            List<FtsSeedRow> chunk = ftsRows.subList(start, Math.min(ftsRows.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO hsk_fts (entry_id, simplified, pinyin_plain, pinyin_numbered, definition) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            FtsSeedRow f = chunk.get(i);
                            ps.setLong(1, f.entryId());
                            ps.setString(2, f.simplified());
                            ps.setString(3, f.pinyinPlain());
                            ps.setString(4, f.pinyinNumbered());
                            ps.setString(5, f.definition());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        LOG.info("Seeded {} HSK 3.0 vocabulary entries (total: {}).",
                missingEntries.size(), refreshedByKey.size());
        return new VocabSeedSummary(refreshedByKey.size(), missingEntries.size(), wordToIds, insertedIds);
    }

    /**
     * Computes the lowest HSK level at which each individual CJK character appears.
     *
     * @return map from single-character UTF-8 string to minimum HSK level (1–9)
     */
    private Map<String, Integer> computeCharMinLevels() {
        Map<String, Integer> charLevels = new HashMap<>();
        jdbcTemplate.query(
                "SELECT simplified, MIN(hsk_level) AS min_lvl FROM hsk_entries GROUP BY simplified",
                rs -> {
                    String word = rs.getString("simplified");
                    int minLvl = rs.getInt("min_lvl");
                    word.codePoints().forEach(cp -> {
                        if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                            String ch = new String(Character.toChars(cp));
                            charLevels.merge(ch, minLvl, Math::min);
                        }
                    });
                });
        return charLevels;
    }

    /**
     * Reads {@code data/hanzi-strokes.json.gz} when needed, inserts missing character stroke rows,
     * and updates {@code first_hsk_level} for characters newly assigned an HSK level.
     *
     * @param charMinLevel minimum HSK level map for HSK 1–9 characters
     * @param vocabInserted whether new HSK vocabulary entries were inserted in this run
     * @return {@code true} if any characters were inserted or updated
     * @throws IOException if the compressed stroke dataset cannot be read
     */
    private boolean seedHanziCharacters(Map<String, Integer> charMinLevel, boolean vocabInserted) throws IOException {
        Map<String, Integer> existingLevels = new HashMap<>();
        Set<String> needsMetaBackfill = new LinkedHashSet<>();
        jdbcTemplate.query(
                "SELECT char_utf8, first_hsk_level, stroke_matches_json FROM hanzi_characters",
                rs -> {
                    String ch = rs.getString("char_utf8");
                    int raw = rs.getInt("first_hsk_level");
                    existingLevels.put(ch, rs.wasNull() ? null : raw);
                    if (rs.getString("stroke_matches_json") == null) {
                        needsMetaBackfill.add(ch);
                    }
                });

        boolean needsSync = vocabInserted || existingLevels.isEmpty() || !needsMetaBackfill.isEmpty();
        if (!needsSync) {
            for (String ch : charMinLevel.keySet()) {
                if (!existingLevels.containsKey(ch)) {
                    needsSync = true;
                    break;
                }
            }
        }
        if (!needsSync) {
            return false;
        }

        ClassPathResource resource = new ClassPathResource("data/hanzi-strokes.json.gz");
        List<HanziSeedRecord> records;
        try (InputStream in = new GZIPInputStream(resource.getInputStream())) {
            records = objectMapper.readValue(in, new TypeReference<>() {
            });
        }

        List<HanziSeedRecord> toInsert = new ArrayList<>();
        List<Object[]> toUpdateLevel = new ArrayList<>();
        List<HanziSeedRecord> toBackfillMeta = new ArrayList<>();
        for (HanziSeedRecord item : records) {
            String ch = item.character();
            Integer newLevel = charMinLevel.get(ch);
            if (!existingLevels.containsKey(ch)) {
                toInsert.add(item);
                existingLevels.put(ch, newLevel);
            } else {
                if (newLevel != null) {
                    Integer oldLevel = existingLevels.get(ch);
                    if (oldLevel == null || newLevel < oldLevel) {
                        toUpdateLevel.add(new Object[]{newLevel, ch});
                        existingLevels.put(ch, newLevel);
                    }
                }
                if (needsMetaBackfill.contains(ch)) {
                    toBackfillMeta.add(item);
                }
            }
        }

        for (int start = 0; start < toInsert.size(); start += BATCH_SIZE) {
            List<HanziSeedRecord> chunk = toInsert.subList(start, Math.min(toInsert.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO hanzi_characters "
                            + "(char_utf8, first_hsk_level, stroke_count, pinyin_json, radical, "
                            + "decomposition, svg_paths_json, medians_json, "
                            + "etymology_type, etymology_hint, etymology_phonetic, etymology_semantic, "
                            + "stroke_matches_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            HanziSeedRecord item = chunk.get(i);
                            Integer lvl = charMinLevel.get(item.character());
                            ps.setString(1, item.character());
                            if (lvl == null) {
                                ps.setNull(2, java.sql.Types.INTEGER);
                            } else {
                                ps.setInt(2, lvl);
                            }
                            ps.setInt(3, item.strokes().size());
                            ps.setString(4, writeJsonQuietly(item.pinyin()));
                            ps.setString(5, item.radical() == null ? "" : item.radical());
                            ps.setString(6, item.decomposition() == null ? "" : item.decomposition());
                            ps.setString(7, writeJsonQuietly(item.strokes()));
                            ps.setString(8, writeJsonQuietly(item.medians()));
                            EtymologySeed ety = item.etymology();
                            ps.setString(9, ety == null ? null : ety.type());
                            ps.setString(10, ety == null ? null : ety.hint());
                            ps.setString(11, ety == null ? null : ety.phonetic());
                            ps.setString(12, ety == null ? null : ety.semantic());
                            ps.setString(13, writeJsonQuietly(item.matches() == null ? List.of() : item.matches()));
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        for (int start = 0; start < toUpdateLevel.size(); start += BATCH_SIZE) {
            List<Object[]> chunk = toUpdateLevel.subList(
                    start, Math.min(toUpdateLevel.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "UPDATE hanzi_characters SET first_hsk_level = ? WHERE char_utf8 = ?",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setInt(1, (Integer) chunk.get(i)[0]);
                            ps.setString(2, (String) chunk.get(i)[1]);
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        for (int start = 0; start < toBackfillMeta.size(); start += BATCH_SIZE) {
            List<HanziSeedRecord> chunk = toBackfillMeta.subList(
                    start, Math.min(toBackfillMeta.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "UPDATE hanzi_characters SET etymology_type = ?, etymology_hint = ?, "
                            + "etymology_phonetic = ?, etymology_semantic = ?, stroke_matches_json = ? "
                            + "WHERE char_utf8 = ?",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            HanziSeedRecord item = chunk.get(i);
                            EtymologySeed ety = item.etymology();
                            ps.setString(1, ety == null ? null : ety.type());
                            ps.setString(2, ety == null ? null : ety.hint());
                            ps.setString(3, ety == null ? null : ety.phonetic());
                            ps.setString(4, ety == null ? null : ety.semantic());
                            ps.setString(5, writeJsonQuietly(item.matches() == null ? List.of() : item.matches()));
                            ps.setString(6, item.character());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        if (!toInsert.isEmpty() || !toUpdateLevel.isEmpty() || !toBackfillMeta.isEmpty()) {
            LOG.info("Seeded {} new Hanzi stroke records, updated {} character levels, and backfilled {} etymology/match records.",
                    toInsert.size(), toUpdateLevel.size(), toBackfillMeta.size());
            return true;
        }
        return false;
    }

    /**
     * Reads {@code data/example-phrases.json.gz} when needed and batch-inserts any missing phrases
     * and {@code entry_phrases} associations.
     *
     * @param wordToEntryIds map from simplified words to HSK entry IDs
     * @param insertedEntryIds newly inserted HSK entry IDs requiring phrase links on upgrade
     * @return {@code true} if any phrases or links were inserted
     * @throws IOException if the compressed phrase dataset cannot be read
     */
    private boolean seedExamplePhrases(
            Map<String, List<Long>> wordToEntryIds,
            Set<Long> insertedEntryIds) throws IOException {
        Map<String, Long> existingPhraseIds = new HashMap<>();
        jdbcTemplate.query("SELECT id, chinese_text FROM example_phrases", rs -> {
            existingPhraseIds.put(rs.getString("chinese_text"), rs.getLong("id"));
        });

        if (!existingPhraseIds.isEmpty() && insertedEntryIds.isEmpty()) {
            return false;
        }

        ClassPathResource resource = new ClassPathResource("data/example-phrases.json.gz");
        List<PhraseSeedRecord> phrases;
        try (InputStream in = new GZIPInputStream(resource.getInputStream())) {
            phrases = objectMapper.readValue(in, new TypeReference<>() {
            });
        }

        List<PhraseSeedRecord> missingPhrases = new ArrayList<>();
        for (PhraseSeedRecord p : phrases) {
            if (!existingPhraseIds.containsKey(p.chineseText())) {
                missingPhrases.add(p);
            }
        }

        if (!missingPhrases.isEmpty()) {
            for (int start = 0; start < missingPhrases.size(); start += BATCH_SIZE) {
                List<PhraseSeedRecord> chunk = missingPhrases.subList(
                        start, Math.min(missingPhrases.size(), start + BATCH_SIZE));
                jdbcTemplate.batchUpdate(
                        "INSERT INTO example_phrases "
                                + "(hsk_level, chinese_text, pinyin_tone, english_translation, tokens_json) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        new BatchPreparedStatementSetter() {
                            @Override
                            public void setValues(PreparedStatement ps, int i) throws SQLException {
                                PhraseSeedRecord p = chunk.get(i);
                                ps.setInt(1, p.hskLevel());
                                ps.setString(2, p.chineseText());
                                ps.setString(3, p.pinyinTone());
                                ps.setString(4, p.englishTranslation());
                                ps.setString(5, writeJsonQuietly(p.tokens()));
                            }

                            @Override
                            public int getBatchSize() {
                                return chunk.size();
                            }
                        });
            }

            existingPhraseIds.clear();
            jdbcTemplate.query("SELECT id, chinese_text FROM example_phrases", rs -> {
                existingPhraseIds.put(rs.getString("chinese_text"), rs.getLong("id"));
            });
        }

        Set<String> newPhraseTexts = new HashSet<>(missingPhrases.size());
        for (PhraseSeedRecord p : missingPhrases) {
            newPhraseTexts.add(p.chineseText());
        }

        List<long[]> entryPhraseLinks = new ArrayList<>();
        for (PhraseSeedRecord p : phrases) {
            Long phraseId = existingPhraseIds.get(p.chineseText());
            if (phraseId == null) {
                continue;
            }
            boolean isNewPhrase = newPhraseTexts.contains(p.chineseText());
            for (String word : p.matchedWords()) {
                List<Long> entryIds = wordToEntryIds.get(word);
                if (entryIds == null) {
                    continue;
                }
                for (Long entryId : entryIds) {
                    if (isNewPhrase || insertedEntryIds.contains(entryId)) {
                        entryPhraseLinks.add(new long[]{entryId, phraseId});
                    }
                }
            }
        }

        for (int start = 0; start < entryPhraseLinks.size(); start += BATCH_SIZE) {
            List<long[]> chunk = entryPhraseLinks.subList(
                    start, Math.min(entryPhraseLinks.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT OR IGNORE INTO entry_phrases (entry_id, phrase_id) VALUES (?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            ps.setLong(1, chunk.get(i)[0]);
                            ps.setLong(2, chunk.get(i)[1]);
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        if (!missingPhrases.isEmpty() || !entryPhraseLinks.isEmpty()) {
            LOG.info("Seeded {} new example phrases ({} entry links).",
                    missingPhrases.size(), entryPhraseLinks.size());
            return true;
        }
        return false;
    }

    /**
     * Populates {@code cedict_entries} and {@code cedict_fts} if empty.
     *
     * @return {@code true} if CC-CEDICT entries were seeded
     * @throws IOException if the compressed CC-CEDICT dataset cannot be read
     */
    private boolean seedCedictIfEmpty() throws IOException {
        Integer cedictCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM cedict_entries", Integer.class);
        if (cedictCount != null && cedictCount > 0) {
            return false;
        }
        seedCedictEntries();
        return true;
    }

    /**
     * Reads {@code data/cedict-simplified.tsv.gz} and populates {@code cedict_entries} and {@code cedict_fts}.
     *
     * @throws IOException if the compressed CC-CEDICT dataset cannot be read
     */
    private void seedCedictEntries() throws IOException {
        ClassPathResource resource = new ClassPathResource("data/cedict-simplified.tsv.gz");
        List<String[]> rows = new ArrayList<>(130000);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(resource.getInputStream()), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                String[] cols = line.split("\t", 6);
                if (cols.length == 6) {
                    rows.add(cols);
                }
            }
        }

        for (int start = 0; start < rows.size(); start += BATCH_SIZE) {
            List<String[]> chunk = rows.subList(start, Math.min(rows.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO cedict_entries "
                            + "(simplified, traditional, pinyin_tone, pinyin_numbered, pinyin_plain, definitions) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            String[] c = chunk.get(i);
                            ps.setString(1, c[0]);
                            ps.setString(2, c[1]);
                            ps.setString(3, c[2]);
                            ps.setString(4, c[3]);
                            ps.setString(5, c[4]);
                            ps.setString(6, c[5]);
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        jdbcTemplate.execute(
                "INSERT INTO cedict_fts (cedict_id, simplified, pinyin_plain, definitions) "
                        + "SELECT id, simplified, pinyin_plain, definitions FROM cedict_entries");
        LOG.info("Seeded {} CC-CEDICT dictionary entries.", rows.size());
    }

    /**
     * Serializes a Java object to JSON without propagating checked exceptions.
     *
     * @param value object to serialize
     * @return JSON string representation
     */
    private String writeJsonQuietly(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    /**
     * Deserialization record for Make Me a Hanzi etymology metadata.
     *
     * @param type character formation category ({@code pictophonetic}, {@code ideographic}, or {@code pictographic})
     * @param hint concise mnemonic or structural explanation
     * @param phonetic phonetic component character, or {@code null}
     * @param semantic semantic component character, or {@code null}
     */
    private record EtymologySeed(
            String type,
            String hint,
            String phonetic,
            String semantic) {
    }

    /**
     * Deserialization record for bundled Hanzi stroke records.
     *
     * @param character single UTF-8 CJK character
     * @param pinyin list of pinyin strings
     * @param radical Kangxi radical character
     * @param decomposition IDS structural decomposition
     * @param strokes SVG path commands per stroke
     * @param medians canonical point arrays per stroke
     * @param etymology optional Make Me a Hanzi etymology breakdown
     * @param matches optional per-stroke IDS component match path arrays
     */
    private record HanziSeedRecord(
            String character,
            List<String> pinyin,
            String radical,
            String decomposition,
            List<String> strokes,
            List<List<List<Integer>>> medians,
            EtymologySeed etymology,
            List<List<Integer>> matches) {
    }

    /**
     * Deserialization record for bundled example phrase records.
     *
     * @param hskLevel estimated HSK level (1–9)
     * @param chineseText Simplified Chinese sentence
     * @param pinyinTone space-separated tone-marked pinyin
     * @param englishTranslation English translation
     * @param tokens segmented word/punctuation tokens
     * @param matchedWords unique HSK 1–9 words appearing in the sentence
     */
    private record PhraseSeedRecord(
            int hskLevel,
            String chineseText,
            String pinyinTone,
            String englishTranslation,
            List<String> tokens,
            List<String> matchedWords) {
    }

    /**
     * Summary returned after incremental HSK vocabulary seeding.
     *
     * @param totalCount total {@code hsk_entries} rows present after seeding
     * @param insertedCount number of entries newly inserted in this run
     * @param wordToIds map from simplified Chinese text to {@code hsk_entries.id} values
     * @param insertedEntryIds set of newly inserted {@code hsk_entries.id} values
     */
    private record VocabSeedSummary(
            int totalCount,
            int insertedCount,
            Map<String, List<Long>> wordToIds,
            Set<Long> insertedEntryIds) {
    }

    /**
     * Intermediate projection for batch-inserting {@code hsk_entry_readings} rows.
     *
     * @param entryId owning HSK entry ID
     * @param isPrimary {@code 1} for primary reading, {@code 0} otherwise
     * @param pinyinTone tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param pinyinPlain toneless searchable pinyin
     * @param posTags parsed part-of-speech tags
     * @param definition clean gloss
     * @param fullDefinition full definition string
     */
    private record ReadingSeedRow(
            long entryId,
            int isPrimary,
            String pinyinTone,
            String pinyinNumbered,
            String pinyinPlain,
            String posTags,
            String definition,
            String fullDefinition) {
    }

    /**
     * Intermediate projection for batch-inserting {@code hsk_fts} index rows.
     *
     * @param entryId owning HSK entry ID
     * @param simplified simplified Chinese word
     * @param pinyinPlain toneless pinyin tokens
     * @param pinyinNumbered tone-numbered pinyin tokens
     * @param definition combined definitions
     */
    private record FtsSeedRow(
            long entryId,
            String simplified,
            String pinyinPlain,
            String pinyinNumbered,
            String definition) {
    }
}
