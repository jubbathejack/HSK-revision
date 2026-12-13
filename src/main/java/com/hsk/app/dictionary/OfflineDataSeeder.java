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
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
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
     * Populates the offline datasets inside a single transaction if {@code hsk_entries} is empty.
     *
     * @param args Spring Boot application arguments
     * @throws IOException if any bundled classpath resource cannot be read
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Integer existing = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM hsk_entries", Integer.class);
        if (existing != null && existing > 0) {
            LOG.info("Offline datasets already seeded ({} HSK entries).", existing);
            return;
        }

        long startMs = System.currentTimeMillis();
        Map<String, List<Long>> wordToEntryIds = seedHskVocabulary();
        Map<String, Integer> charMinLevel = computeCharMinLevels(wordToEntryIds);
        seedHanziCharacters(charMinLevel);
        seedExamplePhrases(wordToEntryIds);
        seedCedictEntries();
        LOG.info("Completed offline dataset seeding in {} ms.", System.currentTimeMillis() - startMs);
    }

    /**
     * Reads {@code data/hsk-vocab-1-3.json} and inserts HSK entries, readings, and FTS5 index rows.
     *
     * @return map from simplified Chinese word to inserted {@code hsk_entries.id} values
     * @throws IOException if the resource cannot be read
     */
    private Map<String, List<Long>> seedHskVocabulary() throws IOException {
        ClassPathResource resource = new ClassPathResource("data/hsk-vocab-1-3.json");
        JsonNode root;
        try (InputStream in = resource.getInputStream()) {
            root = objectMapper.readTree(in);
        }

        Map<String, List<Long>> wordToIds = new HashMap<>();
        JsonNode entries = root.get("entries");
        for (JsonNode entry : entries) {
            String simplified = entry.get("simplified").asString();
            int level = entry.get("hskLevel").asInt();
            String entryType = entry.get("entryType").asString();
            int sourceOrder = entry.get("sourceOrder").asInt();

            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO hsk_entries (simplified, hsk_level, entry_type, source_order) VALUES (?, ?, ?, ?)",
                        new String[]{"id"});
                ps.setString(1, simplified);
                ps.setInt(2, level);
                ps.setString(3, entryType);
                ps.setInt(4, sourceOrder);
                return ps;
            }, keyHolder);

            Number key = keyHolder.getKey();
            long entryId = key == null ? 0L : key.longValue();
            wordToIds.computeIfAbsent(simplified, k -> new ArrayList<>()).add(entryId);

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

                jdbcTemplate.update(
                        "INSERT INTO hsk_entry_readings "
                                + "(entry_id, is_primary, pinyin_tone, pinyin_numbered, pinyin_plain, "
                                + "pos_tags, definition, full_definition) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        entryId, primary ? 1 : 0, pyTone, pyNum, pyPlain, posTags, gloss, fullDef);

                ftsPlain.append(pyPlain).append(' ');
                ftsNum.append(pyNum).append(' ');
                ftsDef.append(fullDef).append(' ');
            }

            jdbcTemplate.update(
                    "INSERT INTO hsk_fts (entry_id, simplified, pinyin_plain, pinyin_numbered, definition) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    entryId, simplified, ftsPlain.toString().trim(), ftsNum.toString().trim(),
                    ftsDef.toString().trim());
        }
        LOG.info("Seeded {} HSK 3.0 vocabulary entries.", entries.size());
        return wordToIds;
    }

    /**
     * Computes the lowest HSK level at which each individual CJK character appears.
     *
     * @param wordToEntryIds map of simplified words to HSK entry IDs
     * @return map from single-character UTF-8 string to minimum HSK level (1–3)
     */
    private Map<String, Integer> computeCharMinLevels(Map<String, List<Long>> wordToEntryIds) {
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
     * Reads {@code data/hanzi-strokes.json.gz} and inserts stroke paths and median point vectors.
     *
     * @param charMinLevel minimum HSK level map for HSK 1–3 characters
     * @throws IOException if the compressed stroke dataset cannot be read
     */
    private void seedHanziCharacters(Map<String, Integer> charMinLevel) throws IOException {
        ClassPathResource resource = new ClassPathResource("data/hanzi-strokes.json.gz");
        List<HanziSeedRecord> records;
        try (InputStream in = new GZIPInputStream(resource.getInputStream())) {
            records = objectMapper.readValue(in, new TypeReference<>() {
            });
        }

        for (int start = 0; start < records.size(); start += BATCH_SIZE) {
            List<HanziSeedRecord> chunk = records.subList(start, Math.min(records.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO hanzi_characters "
                            + "(char_utf8, first_hsk_level, stroke_count, pinyin_json, radical, "
                            + "decomposition, svg_paths_json, medians_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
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
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
        LOG.info("Seeded {} Hanzi character stroke records.", records.size());
    }

    /**
     * Reads {@code data/example-phrases.json.gz} and inserts example sentences linked to HSK entries.
     *
     * @param wordToEntryIds map from simplified words to HSK entry IDs
     * @throws IOException if the compressed phrase dataset cannot be read
     */
    private void seedExamplePhrases(Map<String, List<Long>> wordToEntryIds) throws IOException {
        ClassPathResource resource = new ClassPathResource("data/example-phrases.json.gz");
        List<PhraseSeedRecord> phrases;
        try (InputStream in = new GZIPInputStream(resource.getInputStream())) {
            phrases = objectMapper.readValue(in, new TypeReference<>() {
            });
        }

        List<long[]> entryPhraseLinks = new ArrayList<>();
        for (PhraseSeedRecord p : phrases) {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO example_phrases "
                                + "(hsk_level, chinese_text, pinyin_tone, english_translation, tokens_json) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        new String[]{"id"});
                ps.setInt(1, p.hskLevel());
                ps.setString(2, p.chineseText());
                ps.setString(3, p.pinyinTone());
                ps.setString(4, p.englishTranslation());
                ps.setString(5, writeJsonQuietly(p.tokens()));
                return ps;
            }, keyHolder);

            Number key = keyHolder.getKey();
            long phraseId = key == null ? 0L : key.longValue();
            for (String word : p.matchedWords()) {
                List<Long> entryIds = wordToEntryIds.get(word);
                if (entryIds != null) {
                    for (Long entryId : entryIds) {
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
        LOG.info("Seeded {} example phrases ({} entry links).", phrases.size(), entryPhraseLinks.size());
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
     * Deserialization record for bundled Hanzi stroke records.
     *
     * @param character single UTF-8 CJK character
     * @param pinyin list of pinyin strings
     * @param radical Kangxi radical character
     * @param decomposition IDS structural decomposition
     * @param strokes SVG path commands per stroke
     * @param medians canonical point arrays per stroke
     */
    private record HanziSeedRecord(
            String character,
            List<String> pinyin,
            String radical,
            String decomposition,
            List<String> strokes,
            List<List<List<Integer>>> medians) {
    }

    /**
     * Deserialization record for bundled example phrase records.
     *
     * @param hskLevel estimated HSK level (1–3)
     * @param chineseText Simplified Chinese sentence
     * @param pinyinTone space-separated tone-marked pinyin
     * @param englishTranslation English translation
     * @param tokens segmented word/punctuation tokens
     * @param matchedWords unique HSK 1–3 words appearing in the sentence
     */
    private record PhraseSeedRecord(
            int hskLevel,
            String chineseText,
            String pinyinTone,
            String englishTranslation,
            List<String> tokens,
            List<String> matchedWords) {
    }
}
