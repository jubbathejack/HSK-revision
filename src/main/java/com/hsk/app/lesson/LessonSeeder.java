package com.hsk.app.lesson;

import java.io.IOException;
import java.io.InputStream;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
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
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Jackson mapper used to read {@code data/lessons-1-3.json}.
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
     * Populates {@code lessons}, {@code lesson_entries}, {@code lesson_characters}, and
     * {@code lesson_phrases} when the {@code lessons} table is empty.
     *
     * @param args Spring Boot application arguments
     * @throws IOException if the curriculum resource cannot be read
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        Integer existing = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM lessons", Integer.class);
        if (existing != null && existing > 0) {
            LOG.info("Lessons already seeded ({} lessons).", existing);
            return;
        }

        long startMs = System.currentTimeMillis();
        Map<String, Long> entryKeyToId = loadEntryLookup();
        Set<String> availableHanzi = loadAvailableHanzi();
        Set<String> seenCharacters = new HashSet<>();

        JsonNode root;
        try (InputStream in = new ClassPathResource("data/lessons-1-3.json").getInputStream()) {
            root = objectMapper.readTree(in);
        }

        JsonNode lessonsNode = root.get("lessons");
        int totalEntriesLinked = 0;
        for (JsonNode lessonNode : lessonsNode) {
            long lessonId = insertLesson(lessonNode);
            List<Long> lessonEntryIds = new ArrayList<>();
            Set<String> lessonChars = new LinkedHashSet<>();

            int entryOrder = 0;
            for (JsonNode ref : lessonNode.get("entryRefs")) {
                int level = ref.get("hskLevel").asInt();
                int sourceOrder = ref.get("sourceOrder").asInt();
                String simplified = ref.get("simplified").asString();
                Long entryId = entryKeyToId.get(level + ":" + sourceOrder);
                if (entryId == null) {
                    continue;
                }
                entryOrder++;
                totalEntriesLinked++;
                lessonEntryIds.add(entryId);
                jdbcTemplate.update(
                        "INSERT OR IGNORE INTO lesson_entries (lesson_id, entry_id, display_order) VALUES (?, ?, ?)",
                        lessonId, entryId, entryOrder);

                collectHanziCharacters(simplified, availableHanzi, lessonChars);
            }

            linkLessonCharacters(lessonId, lessonChars, seenCharacters);
            linkLessonPhrases(lessonId, lessonEntryIds);
        }

        LOG.info("Seeded {} lessons ({} entry links) in {} ms.",
                lessonsNode.size(), totalEntriesLinked, System.currentTimeMillis() - startMs);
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
     * Inserts one lesson header row and returns its generated primary key.
     *
     * @param lessonNode JSON node describing the lesson
     * @return generated {@code lessons.id}
     */
    private long insertLesson(JsonNode lessonNode) {
        String slug = lessonNode.get("slug").asString();
        int hskLevel = lessonNode.get("hskLevel").asInt();
        int lessonNumber = lessonNode.get("lessonNumber").asInt();
        String title = lessonNode.get("title").asString();
        String summary = lessonNode.get("summary").asString();
        int estimatedMinutes = lessonNode.get("estimatedMinutes").asInt();
        String objectivesJson = objectMapper.writeValueAsString(lessonNode.get("objectives"));
        String grammarJson = objectMapper.writeValueAsString(lessonNode.get("grammarNotes"));

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO lessons (slug, hsk_level, lesson_number, title, summary, "
                            + "objectives_json, grammar_notes_json, estimated_minutes) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setString(1, slug);
            ps.setInt(2, hskLevel);
            ps.setInt(3, lessonNumber);
            ps.setString(4, title);
            ps.setString(5, summary);
            ps.setString(6, objectivesJson);
            ps.setString(7, grammarJson);
            ps.setInt(8, estimatedMinutes);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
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
     * Links characters to a lesson and records whether each character is newly introduced.
     *
     * @param lessonId lesson ID
     * @param lessonChars ordered unique characters in the lesson
     * @param seenCharacters cumulative set of characters introduced in earlier lessons
     */
    private void linkLessonCharacters(long lessonId, Set<String> lessonChars, Set<String> seenCharacters) {
        int order = 0;
        for (String ch : lessonChars) {
            order++;
            boolean isNew = seenCharacters.add(ch);
            jdbcTemplate.update(
                    "INSERT OR IGNORE INTO lesson_characters "
                            + "(lesson_id, char_utf8, is_new_in_lesson, display_order) VALUES (?, ?, ?, ?)",
                    lessonId, ch, isNew ? 1 : 0, order);
        }
    }

    /**
     * Selects up to {@link #MAX_PHRASES_PER_LESSON} contextual phrases matching the lesson's entries,
     * prioritizing phrases that cover multiple lesson words with concise text.
     *
     * @param lessonId lesson ID
     * @param lessonEntryIds HSK entry IDs belonging to the lesson
     */
    private void linkLessonPhrases(long lessonId, List<Long> lessonEntryIds) {
        if (lessonEntryIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(lessonEntryIds.size(), "?"));
        List<Long> phraseIds = jdbcTemplate.queryForList(
                "SELECT p.id FROM example_phrases p "
                        + "INNER JOIN entry_phrases ep ON ep.phrase_id = p.id "
                        + "WHERE ep.entry_id IN (" + placeholders + ") "
                        + "GROUP BY p.id "
                        + "ORDER BY COUNT(DISTINCT ep.entry_id) DESC, p.hsk_level ASC, LENGTH(p.chinese_text) ASC "
                        + "LIMIT ?",
                Long.class,
                appendLimit(lessonEntryIds, MAX_PHRASES_PER_LESSON));

        int order = 0;
        for (Long phraseId : phraseIds) {
            order++;
            jdbcTemplate.update(
                    "INSERT OR IGNORE INTO lesson_phrases (lesson_id, phrase_id, display_order) VALUES (?, ?, ?)",
                    lessonId, phraseId, order);
        }
    }

    /**
     * Appends an integer limit parameter to an entry ID array for positional JDBC binding.
     *
     * @param entryIds list of entry IDs
     * @param limit trailing limit value
     * @return combined parameter array
     */
    private Object[] appendLimit(List<Long> entryIds, int limit) {
        Object[] params = new Object[entryIds.size() + 1];
        for (int i = 0; i < entryIds.size(); i++) {
            params[i] = entryIds.get(i);
        }
        params[entryIds.size()] = limit;
        return params;
    }
}
