package com.hsk.app.lesson;

import java.io.IOException;
import java.io.InputStream;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Seeds the HSK 3.0 thematic lessons, vocabulary mappings, character introductions, and
 * contextual phrase links after core offline datasets are populated.
 */
@Component
@Order(2)
public class LessonSeeder implements ApplicationRunner {

    /**
     * Logger for lesson curriculum seeding progress.
     */
    private static final Logger LOG = LoggerFactory.getLogger(LessonSeeder.class);

    /**
     * Maximum number of contextual example phrases linked per lesson.
     */
    private static final int MAX_PHRASES_PER_LESSON = 6;

    /**
     * Batch chunk size for bulk-inserting lesson rows and link tables.
     */
    private static final int BATCH_SIZE = 2000;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper used to read {@code data/lessons-1-9.json}.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the lesson seeder.
     *
     * @param jdbcTemplate JDBC template
     * @param objectMapper Jackson JSON object mapper
     */
    public LessonSeeder(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Incrementally populates missing lessons from {@code data/lessons-1-9.json} keyed by
     * {@code slug}, along with {@code lesson_entries}, {@code lesson_characters}, and {@code lesson_phrases}.
     *
     * @param args Spring Boot application arguments
     * @throws IOException if the curriculum resource cannot be read
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Map<String, ExistingLessonMeta> existingMetaBySlug = loadExistingLessonMeta();

        JsonNode root;
        try (InputStream in = new ClassPathResource("data/lessons-1-9.json").getInputStream()) {
            root = objectMapper.readTree(in);
        }

        JsonNode lessonsNode = root.get("lessons");
        int refreshedCount = refreshChangedLessons(lessonsNode, existingMetaBySlug);
        List<JsonNode> missingLessons = new ArrayList<>();
        for (JsonNode lessonNode : lessonsNode) {
            String slug = lessonNode.get("slug").asString();
            if (!existingMetaBySlug.containsKey(slug)) {
                missingLessons.add(lessonNode);
            }
        }
        if (missingLessons.isEmpty()) {
            if (refreshedCount > 0) {
                LOG.info("Refreshed grammar/metadata for {} existing lessons ({} total).",
                        refreshedCount, existingMetaBySlug.size());
            } else {
                LOG.info("Lessons already up to date ({} lessons).", existingMetaBySlug.size());
            }
            return;
        }

        Set<String> existingSlugs = existingMetaBySlug.keySet();
        long startMs = System.currentTimeMillis();
        Map<String, Long> entryKeyToId = loadEntryLookup();
        Set<String> availableHanzi = loadAvailableHanzi();
        Map<Long, List<Long>> entryToPhraseIds = loadEntryToPhraseIds();
        Map<Long, PhraseMeta> phraseMetaById = loadPhraseMeta();

        // Batch insert missing lesson header rows, then reload slug -> id once.
        for (int start = 0; start < missingLessons.size(); start += BATCH_SIZE) {
            List<JsonNode> chunk = missingLessons.subList(start, Math.min(missingLessons.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT INTO lessons (slug, hsk_level, lesson_number, title, summary, "
                            + "objectives_json, grammar_notes_json, estimated_minutes) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            JsonNode n = chunk.get(i);
                            ps.setString(1, n.get("slug").asString());
                            ps.setInt(2, n.get("hskLevel").asInt());
                            ps.setInt(3, n.get("lessonNumber").asInt());
                            ps.setString(4, n.get("title").asString());
                            ps.setString(5, n.get("summary").asString());
                            ps.setString(6, objectMapper.writeValueAsString(n.get("objectives")));
                            ps.setString(7, objectMapper.writeValueAsString(n.get("grammarNotes")));
                            ps.setInt(8, n.get("estimatedMinutes").asInt());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }

        Map<String, Long> slugToId = loadExistingLessonsBySlug();
        Set<String> seenCharacters = new HashSet<>();
        List<LessonEntryLink> entryLinks = new ArrayList<>();
        List<LessonCharLink> charLinks = new ArrayList<>();
        List<LessonPhraseLink> phraseLinks = new ArrayList<>();

        for (JsonNode lessonNode : lessonsNode) {
            String slug = lessonNode.get("slug").asString();
            boolean shouldSeedLinks = !existingSlugs.contains(slug);
            Long lessonId = slugToId.get(slug);

            List<Long> lessonEntryIds = new ArrayList<>();
            Set<String> lessonChars = new LinkedHashSet<>();

            int entryOrder = 0;
            for (JsonNode ref : lessonNode.get("entryRefs")) {
                int level = ref.get("hskLevel").asInt();
                int sourceOrder = ref.get("sourceOrder").asInt();
                String simplified = ref.get("simplified").asString();
                collectHanziCharacters(simplified, availableHanzi, lessonChars);

                Long entryId = entryKeyToId.get(level + ":" + sourceOrder);
                if (entryId == null) {
                    continue;
                }
                entryOrder++;
                lessonEntryIds.add(entryId);
                if (shouldSeedLinks && lessonId != null) {
                    entryLinks.add(new LessonEntryLink(lessonId, entryId, entryOrder));
                }
            }

            int charOrder = 0;
            for (String ch : lessonChars) {
                charOrder++;
                boolean isNew = seenCharacters.add(ch);
                if (shouldSeedLinks && lessonId != null) {
                    charLinks.add(new LessonCharLink(lessonId, ch, isNew ? 1 : 0, charOrder));
                }
            }

            if (shouldSeedLinks && lessonId != null) {
                List<Long> topPhraseIds = rankPhrasesForLesson(lessonEntryIds, entryToPhraseIds, phraseMetaById);
                int phraseOrder = 0;
                for (Long phraseId : topPhraseIds) {
                    phraseOrder++;
                    phraseLinks.add(new LessonPhraseLink(lessonId, phraseId, phraseOrder));
                }
            }
        }

        batchInsertEntryLinks(entryLinks);
        batchInsertCharLinks(charLinks);
        batchInsertPhraseLinks(phraseLinks);

        LOG.info("Seeded {} lessons ({} entry links, refreshed {}, total lessons: {}) in {} ms.",
                missingLessons.size(), entryLinks.size(), refreshedCount,
                slugToId.size(), System.currentTimeMillis() - startMs);
    }

    /**
     * Loads existing lesson primary keys keyed by stable {@code slug}.
     *
     * @return map from lesson slug to ID
     */
    private Map<String, Long> loadExistingLessonsBySlug() {
        Map<String, Long> map = new HashMap<>();
        jdbcTemplate.query("SELECT id, slug FROM lessons", rs -> {
            map.put(rs.getString("slug"), rs.getLong("id"));
        });
        return map;
    }

    /**
     * Loads existing lesson metadata keyed by stable {@code slug} so curriculum upgrades can
     * refresh authored grammar notes without touching {@code lesson_progress}.
     *
     * @return map from lesson slug to existing metadata snapshot
     */
    private Map<String, ExistingLessonMeta> loadExistingLessonMeta() {
        Map<String, ExistingLessonMeta> map = new HashMap<>();
        jdbcTemplate.query(
                "SELECT id, slug, title, summary, objectives_json, grammar_notes_json, estimated_minutes FROM lessons",
                rs -> {
                    map.put(rs.getString("slug"), new ExistingLessonMeta(
                            rs.getLong("id"),
                            rs.getString("title"),
                            rs.getString("summary"),
                            rs.getString("objectives_json"),
                            rs.getString("grammar_notes_json"),
                            rs.getInt("estimated_minutes")));
                });
        return map;
    }

    /**
     * Updates title, summary, objectives, grammar notes, and estimated duration for existing
     * lessons whose serialized curriculum payload differs from {@code data/lessons-1-9.json}.
     *
     * @param lessonsNode JSON array of lesson definitions
     * @param existingMetaBySlug existing lesson metadata keyed by slug
     * @return number of updated lessons
     */
    private int refreshChangedLessons(
            JsonNode lessonsNode,
            Map<String, ExistingLessonMeta> existingMetaBySlug) {
        if (existingMetaBySlug.isEmpty() || lessonsNode == null) {
            return 0;
        }
        List<LessonMetaUpdate> updates = new ArrayList<>();
        for (JsonNode n : lessonsNode) {
            String slug = n.get("slug").asString();
            ExistingLessonMeta existing = existingMetaBySlug.get(slug);
            if (existing == null) {
                continue;
            }
            String title = n.get("title").asString();
            String summary = n.get("summary").asString();
            String objectivesJson = objectMapper.writeValueAsString(n.get("objectives"));
            String grammarJson = objectMapper.writeValueAsString(n.get("grammarNotes"));
            int estMinutes = n.get("estimatedMinutes").asInt();

            boolean changed = !title.equals(existing.title())
                    || !summary.equals(existing.summary())
                    || !objectivesJson.equals(existing.objectivesJson())
                    || !grammarJson.equals(existing.grammarNotesJson())
                    || estMinutes != existing.estimatedMinutes();
            if (changed) {
                updates.add(new LessonMetaUpdate(
                        existing.id(), title, summary, objectivesJson, grammarJson, estMinutes));
            }
        }
        for (int start = 0; start < updates.size(); start += BATCH_SIZE) {
            List<LessonMetaUpdate> chunk = updates.subList(start, Math.min(updates.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "UPDATE lessons SET title = ?, summary = ?, objectives_json = ?, "
                            + "grammar_notes_json = ?, estimated_minutes = ? WHERE id = ?",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            LessonMetaUpdate u = chunk.get(i);
                            ps.setString(1, u.title());
                            ps.setString(2, u.summary());
                            ps.setString(3, u.objectivesJson());
                            ps.setString(4, u.grammarNotesJson());
                            ps.setInt(5, u.estimatedMinutes());
                            ps.setLong(6, u.id());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
        return updates.size();
    }

    /**
     * Loads a lookup map keyed by {@code "hskLevel:sourceOrder"} to {@code hsk_entries.id}.
     *
     * @return entry lookup map
     */
    private Map<String, Long> loadEntryLookup() {
        Map<String, Long> map = new HashMap<>();
        jdbcTemplate.query("SELECT id, hsk_level, source_order FROM hsk_entries", rs -> {
            String key = rs.getInt("hsk_level") + ":" + rs.getInt("source_order");
            map.put(key, rs.getLong("id"));
        });
        return map;
    }

    /**
     * Loads all characters present in {@code hanzi_characters} to satisfy foreign key constraints.
     *
     * @return set of supported single CJK character strings
     */
    private Set<String> loadAvailableHanzi() {
        Set<String> set = new HashSet<>();
        jdbcTemplate.query("SELECT char_utf8 FROM hanzi_characters", rs -> {
            set.add(rs.getString("char_utf8"));
        });
        return set;
    }

    /**
     * Preloads all {@code entry_phrases} associations keyed by {@code entry_id}.
     *
     * @return map from HSK entry ID to linked phrase IDs
     */
    private Map<Long, List<Long>> loadEntryToPhraseIds() {
        Map<Long, List<Long>> map = new HashMap<>();
        jdbcTemplate.query("SELECT entry_id, phrase_id FROM entry_phrases", rs -> {
            map.computeIfAbsent(rs.getLong("entry_id"), k -> new ArrayList<>())
                    .add(rs.getLong("phrase_id"));
        });
        return map;
    }

    /**
     * Preloads phrase ranking metadata ({@code hsk_level} and character length) keyed by phrase ID.
     *
     * @return map from phrase ID to {@link PhraseMeta}
     */
    private Map<Long, PhraseMeta> loadPhraseMeta() {
        Map<Long, PhraseMeta> map = new HashMap<>();
        jdbcTemplate.query("SELECT id, hsk_level, LENGTH(chinese_text) AS text_len FROM example_phrases", rs -> {
            map.put(rs.getLong("id"), new PhraseMeta(rs.getInt("hsk_level"), rs.getInt("text_len")));
        });
        return map;
    }

    /**
     * Ranks candidate example phrases for a lesson in memory, prioritizing phrases matching multiple
     * lesson entries, lower HSK levels, and concise text length.
     *
     * @param lessonEntryIds HSK entry IDs in the lesson
     * @param entryToPhraseIds entry-to-phrase lookup map
     * @param phraseMetaById phrase metadata lookup map
     * @return ordered list of up to {@link #MAX_PHRASES_PER_LESSON} phrase IDs
     */
    private List<Long> rankPhrasesForLesson(
            List<Long> lessonEntryIds,
            Map<Long, List<Long>> entryToPhraseIds,
            Map<Long, PhraseMeta> phraseMetaById) {
        if (lessonEntryIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> matchCounts = new LinkedHashMap<>();
        for (Long entryId : lessonEntryIds) {
            List<Long> phrases = entryToPhraseIds.get(entryId);
            if (phrases == null) {
                continue;
            }
            for (Long phraseId : phrases) {
                matchCounts.merge(phraseId, 1, Integer::sum);
            }
        }
        if (matchCounts.isEmpty()) {
            return List.of();
        }
        return matchCounts.entrySet().stream()
                .sorted(Comparator.<Map.Entry<Long, Integer>>comparingInt(Map.Entry::getValue).reversed()
                        .thenComparingInt(e -> {
                            PhraseMeta meta = phraseMetaById.get(e.getKey());
                            return meta == null ? Integer.MAX_VALUE : meta.hskLevel();
                        })
                        .thenComparingInt(e -> {
                            PhraseMeta meta = phraseMetaById.get(e.getKey());
                            return meta == null ? Integer.MAX_VALUE : meta.textLen();
                        })
                        .thenComparingLong(Map.Entry::getKey))
                .limit(MAX_PHRASES_PER_LESSON)
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Extracts unique Hanzi code points from a word that exist in {@code hanzi_characters}.
     *
     * @param word Chinese word
     * @param availableHanzi supported character set
     * @param target collector preserving appearance order
     */
    private void collectHanziCharacters(String word, Set<String> availableHanzi, Set<String> target) {
        word.codePoints().forEach(cp -> {
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                String ch = new String(Character.toChars(cp));
                if (availableHanzi.contains(ch)) {
                    target.add(ch);
                }
            }
        });
    }

    /**
     * Batch-inserts {@code lesson_entries} join rows in chunks.
     *
     * @param links rows to insert
     */
    private void batchInsertEntryLinks(List<LessonEntryLink> links) {
        for (int start = 0; start < links.size(); start += BATCH_SIZE) {
            List<LessonEntryLink> chunk = links.subList(start, Math.min(links.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT OR IGNORE INTO lesson_entries (lesson_id, entry_id, display_order) VALUES (?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            LessonEntryLink link = chunk.get(i);
                            ps.setLong(1, link.lessonId());
                            ps.setLong(2, link.entryId());
                            ps.setInt(3, link.displayOrder());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
    }

    /**
     * Batch-inserts {@code lesson_characters} join rows in chunks.
     *
     * @param links rows to insert
     */
    private void batchInsertCharLinks(List<LessonCharLink> links) {
        for (int start = 0; start < links.size(); start += BATCH_SIZE) {
            List<LessonCharLink> chunk = links.subList(start, Math.min(links.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT OR IGNORE INTO lesson_characters "
                            + "(lesson_id, char_utf8, is_new_in_lesson, display_order) VALUES (?, ?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            LessonCharLink link = chunk.get(i);
                            ps.setLong(1, link.lessonId());
                            ps.setString(2, link.charUtf8());
                            ps.setInt(3, link.isNewInLesson());
                            ps.setInt(4, link.displayOrder());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
    }

    /**
     * Batch-inserts {@code lesson_phrases} join rows in chunks.
     *
     * @param links rows to insert
     */
    private void batchInsertPhraseLinks(List<LessonPhraseLink> links) {
        for (int start = 0; start < links.size(); start += BATCH_SIZE) {
            List<LessonPhraseLink> chunk = links.subList(start, Math.min(links.size(), start + BATCH_SIZE));
            jdbcTemplate.batchUpdate(
                    "INSERT OR IGNORE INTO lesson_phrases (lesson_id, phrase_id, display_order) VALUES (?, ?, ?)",
                    new BatchPreparedStatementSetter() {
                        @Override
                        public void setValues(PreparedStatement ps, int i) throws SQLException {
                            LessonPhraseLink link = chunk.get(i);
                            ps.setLong(1, link.lessonId());
                            ps.setLong(2, link.phraseId());
                            ps.setInt(3, link.displayOrder());
                        }

                        @Override
                        public int getBatchSize() {
                            return chunk.size();
                        }
                    });
        }
    }

    /**
     * Lightweight phrase ranking metadata projection.
     *
     * @param hskLevel estimated phrase HSK level
     * @param textLen Chinese text character count
     */
    private record PhraseMeta(int hskLevel, int textLen) {
    }

    /**
     * Pending {@code lesson_entries} batch-insert tuple.
     *
     * @param lessonId owning lesson ID
     * @param entryId HSK entry ID
     * @param displayOrder 1-based position within lesson
     */
    private record LessonEntryLink(long lessonId, long entryId, int displayOrder) {
    }

    /**
     * Pending {@code lesson_characters} batch-insert tuple.
     *
     * @param lessonId owning lesson ID
     * @param charUtf8 single UTF-8 CJK character
     * @param isNewInLesson {@code 1} if newly introduced in this lesson, {@code 0} otherwise
     * @param displayOrder 1-based position within lesson
     */
    private record LessonCharLink(long lessonId, String charUtf8, int isNewInLesson, int displayOrder) {
    }

    /**
     * Pending {@code lesson_phrases} batch-insert tuple.
     *
     * @param lessonId owning lesson ID
     * @param phraseId example phrase ID
     * @param displayOrder 1-based position within lesson
     */
    private record LessonPhraseLink(long lessonId, long phraseId, int displayOrder) {
    }

    /**
     * Snapshot of an existing {@code lessons} row used to detect curriculum content updates.
     *
     * @param id lesson primary key
     * @param title lesson title
     * @param summary lesson summary
     * @param objectivesJson serialized JSON objectives array
     * @param grammarNotesJson serialized JSON grammar notes array
     * @param estimatedMinutes estimated lesson duration in minutes
     */
    private record ExistingLessonMeta(
            long id,
            String title,
            String summary,
            String objectivesJson,
            String grammarNotesJson,
            int estimatedMinutes) {
    }

    /**
     * Pending metadata update payload for an existing {@code lessons} row.
     *
     * @param id lesson primary key
     * @param title updated lesson title
     * @param summary updated lesson summary
     * @param objectivesJson updated serialized JSON objectives array
     * @param grammarNotesJson updated serialized JSON grammar notes array
     * @param estimatedMinutes updated estimated lesson duration in minutes
     */
    private record LessonMetaUpdate(
            long id,
            String title,
            String summary,
            String objectivesJson,
            String grammarNotesJson,
            int estimatedMinutes) {
    }
}
