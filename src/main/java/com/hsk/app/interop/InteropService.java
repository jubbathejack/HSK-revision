package com.hsk.app.interop;

import com.hsk.app.interop.InteropModels.ExportPayload;
import com.hsk.app.interop.InteropModels.InteropImportRequest;
import com.hsk.app.interop.InteropModels.InteropImportResponse;
import com.hsk.app.interop.InteropModels.InteropMatchedItemDto;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.srs.SrsModels.WordEnrollRequest;
import com.hsk.app.srs.SrsService;
import com.hsk.app.wordlist.WordListModels.CreateWordListRequest;
import com.hsk.app.wordlist.WordListModels.WordListSummaryDto;
import com.hsk.app.wordlist.WordListRepository;
import com.hsk.app.wordlist.WordListService;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Service providing offline vocabulary import and export interoperability for Pleco
 * ({@code .txt} and XML), Skritter CSV, and Anki TSV formats. XML parsing enforces strict XXE
 * hardening and rejects DTD declarations.
 */
@Service
public class InteropService {

    /**
     * Regex stripping optional inline Traditional bracket variants (e.g. {@code 学习[學習]}).
     */
    private static final Pattern BRACKET_VARIANT = Pattern.compile("\\[[^\\]]*\\]");

    /**
     * Regex stripping basic HTML tags inside imported Anki TSV cells.
     */
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");

    /**
     * Maximum preview sample rows returned in import responses.
     */
    private static final int MAX_SAMPLE_ROWS = 25;

    /**
     * JDBC template connected to SQLite.
     */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Repository managing custom word list records.
     */
    private final WordListRepository wordListRepository;

    /**
     * Service creating custom word lists and checking name uniqueness.
     */
    private final WordListService wordListService;

    /**
     * SRS service used to enroll matched words or mark them already known.
     */
    private final SrsService srsService;

    /**
     * Constructs the vocabulary interoperability service.
     *
     * @param jdbcTemplate JDBC template
     * @param wordListRepository custom word list repository
     * @param wordListService custom word list service
     * @param srsService SRS service
     */
    public InteropService(
            JdbcTemplate jdbcTemplate,
            WordListRepository wordListRepository,
            WordListService wordListService,
            SrsService srsService) {
        this.jdbcTemplate = jdbcTemplate;
        this.wordListRepository = wordListRepository;
        this.wordListService = wordListService;
        this.srsService = srsService;
    }

    /**
     * Exports vocabulary entries for the active learner profile in Pleco {@code .txt}, Pleco XML,
     * Skritter CSV, or Anki TSV format.
     *
     * @param rawFormat requested format ({@code pleco_txt}, {@code pleco_xml}, {@code skritter_csv}, or {@code anki_tsv})
     * @param rawScope export scope ({@code srs}, {@code list}, or {@code level})
     * @param level HSK level ({@code 1..7}) used when {@code scope} is {@code level}
     * @param listId custom word list primary key used when {@code scope} is {@code list}
     * @return downloadable UTF-8 {@link ExportPayload}
     */
    @Transactional(readOnly = true)
    public ExportPayload exportVocabulary(String rawFormat, String rawScope, int level, Long listId) {
        String format = normalizeExportFormat(rawFormat);
        String scope = (rawScope == null || rawScope.isBlank()) ? "level" : rawScope.trim().toLowerCase(Locale.ROOT);
        long profileId = ProfileContext.currentProfileId();

        String scopeLabel;
        String fileSlug;
        List<ExportRow> rows;
        if ("srs".equals(scope)) {
            scopeLabel = "Enrolled SRS Words";
            fileSlug = "srs";
            rows = loadExportRows(
                    "SELECT DISTINCT e.id, e.simplified, e.hsk_level, "
                            + "COALESCE((SELECT r.pinyin_tone FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS pinyin, "
                            + "COALESCE((SELECT r.definition FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS definition, "
                            + "COALESCE((SELECT c.traditional FROM cedict_entries c WHERE c.simplified = e.simplified "
                            + "  LIMIT 1), e.simplified) AS traditional, "
                            + "COALESCE((SELECT p.chinese_text FROM example_phrases p "
                            + "  INNER JOIN entry_phrases l ON l.phrase_id = p.id "
                            + "  WHERE l.entry_id = e.id LIMIT 1), '') AS example_zh "
                            + "FROM hsk_entries e "
                            + "INNER JOIN srs_cards sc ON sc.entry_id = e.id AND sc.profile_id = ? "
                            + "ORDER BY e.hsk_level ASC, e.source_order ASC, e.id ASC",
                    profileId);
        } else if ("list".equals(scope)) {
            if (listId == null || wordListRepository.findSummaryById(listId).isEmpty()) {
                throw new IllegalArgumentException("Valid custom word list ID is required for scope=list");
            }
            WordListSummaryDto summary = wordListRepository.findSummaryById(listId).orElseThrow();
            scopeLabel = summary.name();
            fileSlug = "list-" + listId;
            rows = loadExportRows(
                    "SELECT e.id, e.simplified, e.hsk_level, "
                            + "COALESCE((SELECT r.pinyin_tone FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS pinyin, "
                            + "COALESCE((SELECT r.definition FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS definition, "
                            + "COALESCE((SELECT c.traditional FROM cedict_entries c WHERE c.simplified = e.simplified "
                            + "  LIMIT 1), e.simplified) AS traditional, "
                            + "COALESCE((SELECT p.chinese_text FROM example_phrases p "
                            + "  INNER JOIN entry_phrases l ON l.phrase_id = p.id "
                            + "  WHERE l.entry_id = e.id LIMIT 1), '') AS example_zh "
                            + "FROM hsk_entries e "
                            + "INNER JOIN word_list_items wli ON wli.entry_id = e.id "
                            + "WHERE wli.list_id = ? "
                            + "ORDER BY wli.added_at DESC, e.id ASC",
                    listId);
        } else {
            int safeLevel = Math.clamp(level, 1, 7);
            scopeLabel = safeLevel >= 7 ? "HSK 7-9" : "HSK " + safeLevel;
            fileSlug = safeLevel >= 7 ? "hsk-7-9" : "hsk-" + safeLevel;
            rows = loadExportRows(
                    "SELECT e.id, e.simplified, e.hsk_level, "
                            + "COALESCE((SELECT r.pinyin_tone FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS pinyin, "
                            + "COALESCE((SELECT r.definition FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                            + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS definition, "
                            + "COALESCE((SELECT c.traditional FROM cedict_entries c WHERE c.simplified = e.simplified "
                            + "  LIMIT 1), e.simplified) AS traditional, "
                            + "COALESCE((SELECT p.chinese_text FROM example_phrases p "
                            + "  INNER JOIN entry_phrases l ON l.phrase_id = p.id "
                            + "  WHERE l.entry_id = e.id LIMIT 1), '') AS example_zh "
                            + "FROM hsk_entries e "
                            + "WHERE e.hsk_level = ? "
                            + "ORDER BY e.source_order ASC, e.id ASC",
                    safeLevel);
        }

        return switch (format) {
            case "pleco_xml" -> new ExportPayload(
                    "hsk3-" + fileSlug + "-pleco.xml",
                    "application/xml; charset=UTF-8",
                    serializePlecoXml(scopeLabel, rows).getBytes(StandardCharsets.UTF_8));
            case "skritter_csv" -> new ExportPayload(
                    "hsk3-" + fileSlug + "-skritter.csv",
                    "text/csv; charset=UTF-8",
                    serializeSkritterCsv(rows).getBytes(StandardCharsets.UTF_8));
            case "anki_tsv" -> new ExportPayload(
                    "hsk3-" + fileSlug + "-anki.tsv",
                    "text/tab-separated-values; charset=UTF-8",
                    serializeAnkiTsv(rows).getBytes(StandardCharsets.UTF_8));
            default -> new ExportPayload(
                    "hsk3-" + fileSlug + "-pleco.txt",
                    "text/plain; charset=UTF-8",
                    serializePlecoTxt(scopeLabel, rows).getBytes(StandardCharsets.UTF_8));
        };
    }

    /**
     * Parses external Pleco, Skritter, or Anki text, resolves matches against HSK 3.0 entries
     * (including Traditional-to-Simplified lookup via CC-CEDICT), and optionally applies list
     * membership, SRS facet enrollment, or known-word status.
     *
     * @param request validated import request payload
     * @return summary counts and preview samples
     */
    @Transactional
    public InteropImportResponse importVocabulary(InteropImportRequest request) {
        String content = request.content();
        String detectedFormat = detectFormat(content, request.format());
        boolean dryRun = Boolean.TRUE.equals(request.dryRun());

        List<ParsedCandidate> parsed = switch (detectedFormat) {
            case "pleco_xml" -> parsePlecoXml(content);
            case "skritter_csv" -> parseSkritterCsv(content);
            case "anki_tsv" -> parseAnkiTsv(content);
            default -> parsePlecoTxt(content);
        };

        Map<Long, InteropMatchedItemDto> matchedById = new LinkedHashMap<>();
        Set<String> unmatched = new LinkedHashSet<>();

        for (ParsedCandidate candidate : parsed) {
            Optional<InteropMatchedItemDto> match = resolveCandidate(candidate);
            if (match.isPresent()) {
                InteropMatchedItemDto dto = match.get();
                matchedById.putIfAbsent(dto.entryId(), dto);
            } else if (!candidate.term().isBlank()) {
                unmatched.add(candidate.term());
            }
        }

        List<InteropMatchedItemDto> matchedList = List.copyOf(matchedById.values());
        List<String> unmatchedList = List.copyOf(unmatched);

        int addedToList = 0;
        int enrolledCards = 0;
        int markedKnown = 0;
        Long targetListId = null;
        String targetListName = null;

        if (!dryRun && !matchedList.isEmpty()) {
            String rawListName = request.listName() == null ? "" : request.listName().trim();
            if (!rawListName.isEmpty()) {
                WordListSummaryDto listDto = findOrCreateWordList(rawListName);
                targetListId = listDto.id();
                targetListName = listDto.name();
                Instant now = Instant.now();
                for (InteropMatchedItemDto item : matchedList) {
                    wordListRepository.addItem(targetListId, item.entryId(), now);
                    addedToList++;
                }
            }

            if (Boolean.TRUE.equals(request.markKnown())) {
                for (InteropMatchedItemDto item : matchedList) {
                    if (srsService.setWordKnown(item.entryId(), true).isPresent()) {
                        markedKnown++;
                    }
                }
            } else if (Boolean.TRUE.equals(request.enrollSrs())) {
                List<String> facets = (request.facets() != null && !request.facets().isEmpty())
                        ? request.facets()
                        : srsService.getSettings().defaultFacets();
                if (facets == null || facets.isEmpty()) {
                    facets = List.of("recognition");
                }
                for (InteropMatchedItemDto item : matchedList) {
                    srsService.enrollWord(new WordEnrollRequest(item.entryId(), facets, false, null));
                    enrolledCards++;
                }
            }
        }

        return new InteropImportResponse(
                detectedFormat,
                dryRun,
                parsed.size(),
                matchedList.size(),
                unmatchedList.size(),
                addedToList,
                enrolledCards,
                markedKnown,
                targetListId,
                targetListName,
                matchedList.stream().limit(MAX_SAMPLE_ROWS).toList(),
                unmatchedList.stream().limit(MAX_SAMPLE_ROWS).toList());
    }

    /**
     * Resolves an existing profile-owned word list by case-insensitive name, or creates a new one.
     *
     * @param listName trimmed non-empty list name
     * @return resolved or created word list summary
     */
    private WordListSummaryDto findOrCreateWordList(String listName) {
        for (WordListSummaryDto existing : wordListRepository.findAllSummaries()) {
            if (existing.name().equalsIgnoreCase(listName)) {
                return existing;
            }
        }
        return wordListService.createWordList(new CreateWordListRequest(
                listName,
                "Imported via Pleco/Skritter/Anki Interop"));
    }

    /**
     * Resolves a single parsed term to an HSK 3.0 dictionary entry, checking exact simplified
     * match first and falling back to CC-CEDICT Traditional-to-Simplified mapping.
     *
     * @param candidate parsed external term candidate
     * @return matched entry DTO if found
     */
    private Optional<InteropMatchedItemDto> resolveCandidate(ParsedCandidate candidate) {
        String term = candidate.term().trim();
        if (term.isEmpty()) {
            return Optional.empty();
        }
        Optional<InteropMatchedItemDto> direct = findHskBySimplified(term, candidate.category());
        if (direct.isPresent()) {
            return direct;
        }
        List<String> simplifiedCandidates = jdbcTemplate.queryForList(
                "SELECT DISTINCT simplified FROM cedict_entries WHERE traditional = ? LIMIT 3",
                String.class,
                term);
        for (String simp : simplifiedCandidates) {
            Optional<InteropMatchedItemDto> mapped = findHskBySimplified(simp, candidate.category());
            if (mapped.isPresent()) {
                return mapped;
            }
        }
        return Optional.empty();
    }

    /**
     * Looks up the lowest-HSK-level entry matching an exact simplified Chinese headword.
     *
     * @param simplified simplified Chinese word
     * @param category optional source category label
     * @return matched DTO or empty if absent
     */
    private Optional<InteropMatchedItemDto> findHskBySimplified(String simplified, String category) {
        List<InteropMatchedItemDto> rows = jdbcTemplate.query(
                "SELECT e.id, e.simplified, e.hsk_level, "
                        + "COALESCE((SELECT r.pinyin_tone FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                        + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS pinyin, "
                        + "COALESCE((SELECT r.definition FROM hsk_entry_readings r WHERE r.entry_id = e.id "
                        + "  ORDER BY r.is_primary DESC, r.id ASC LIMIT 1), '') AS definition "
                        + "FROM hsk_entries e WHERE e.simplified = ? "
                        + "ORDER BY e.hsk_level ASC, e.source_order ASC LIMIT 1",
                (rs, rowNum) -> new InteropMatchedItemDto(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin"),
                        rs.getString("definition"),
                        category),
                simplified);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Detects the import format from explicit hint or content signatures.
     *
     * @param content raw text content
     * @param rawFormat optional explicit format hint
     * @return normalized format key
     */
    private String detectFormat(String content, String rawFormat) {
        if (rawFormat != null && !rawFormat.isBlank() && !"auto".equalsIgnoreCase(rawFormat)) {
            return rawFormat.trim().toLowerCase(Locale.ROOT);
        }
        String trimmed = content.stripLeading();
        if (trimmed.startsWith("<") || trimmed.contains("<plecoflash")) {
            return "pleco_xml";
        }
        if (trimmed.startsWith("#separator:tab")) {
            return "anki_tsv";
        }
        if (trimmed.startsWith("//") || trimmed.contains("\t")) {
            return "pleco_txt";
        }
        if (trimmed.contains(",")) {
            return "skritter_csv";
        }
        return "pleco_txt";
    }

    /**
     * Parses Pleco plain-text flashcard exports (tab-separated with optional {@code //Category} headers).
     *
     * @param content raw Pleco {@code .txt} content
     * @return list of parsed term candidates
     */
    private List<ParsedCandidate> parsePlecoTxt(String content) {
        List<ParsedCandidate> out = new ArrayList<>();
        String category = "";
        for (String rawLine : content.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("//")) {
                category = line.substring(2).trim();
                continue;
            }
            String[] cols = line.split("\\t", -1);
            String term = cleanTerm(cols[0]);
            if (!term.isEmpty()) {
                out.add(new ParsedCandidate(term, category));
            }
        }
        return out;
    }

    /**
     * Parses Anki TSV exports, ignoring leading {@code #} directive lines and stripping HTML tags.
     *
     * @param content raw Anki TSV content
     * @return list of parsed term candidates
     */
    private List<ParsedCandidate> parseAnkiTsv(String content) {
        List<ParsedCandidate> out = new ArrayList<>();
        for (String rawLine : content.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] cols = line.split("\\t", -1);
            String stripped = HTML_TAG_PATTERN.matcher(cols[0]).replaceAll("").trim();
            String term = cleanTerm(stripped);
            if (!term.isEmpty()) {
                String tag = cols.length >= 5 ? cols[4].trim() : "";
                out.add(new ParsedCandidate(term, tag));
            }
        }
        return out;
    }

    /**
     * Parses Skritter CSV exports using RFC-4180 quote handling and skipping header rows.
     *
     * @param content raw CSV content
     * @return list of parsed term candidates
     */
    private List<ParsedCandidate> parseSkritterCsv(String content) {
        List<ParsedCandidate> out = new ArrayList<>();
        boolean firstRow = true;
        for (String rawLine : content.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            List<String> cols = parseCsvLine(line);
            if (cols.isEmpty()) {
                continue;
            }
            String col0 = cleanTerm(cols.get(0));
            if (firstRow && ("simplified".equalsIgnoreCase(col0) || "hanzi".equalsIgnoreCase(col0))) {
                firstRow = false;
                continue;
            }
            firstRow = false;
            if (!col0.isEmpty()) {
                out.add(new ParsedCandidate(col0, ""));
            } else if (cols.size() > 1) {
                String col1 = cleanTerm(cols.get(1));
                if (!col1.isEmpty()) {
                    out.add(new ParsedCandidate(col1, ""));
                }
            }
        }
        return out;
    }

    /**
     * Parses a Pleco XML flashcard document with strict XXE hardening (rejecting any DOCTYPE/DTD).
     *
     * @param content raw XML content
     * @return list of parsed term candidates
     */
    private List<ParsedCandidate> parsePlecoXml(String content) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(new InputSource(new StringReader(content)));
            NodeList cards = doc.getElementsByTagName("card");
            List<ParsedCandidate> out = new ArrayList<>();
            for (int i = 0; i < cards.getLength(); i++) {
                Element card = (Element) cards.item(i);
                NodeList headwords = card.getElementsByTagName("headword");
                String chosen = "";
                for (int j = 0; j < headwords.getLength(); j++) {
                    Element hw = (Element) headwords.item(j);
                    String charset = hw.getAttribute("charset");
                    String text = cleanTerm(hw.getTextContent());
                    if ("sc".equalsIgnoreCase(charset) && !text.isEmpty()) {
                        chosen = text;
                        break;
                    }
                    if (chosen.isEmpty() && !text.isEmpty()) {
                        chosen = text;
                    }
                }
                if (!chosen.isEmpty()) {
                    out.add(new ParsedCandidate(chosen, ""));
                }
            }
            return out;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid or disallowed Pleco XML document.");
        }
    }

    /**
     * Parses a single RFC-4180 CSV line supporting quoted fields and escaped double quotes.
     *
     * @param line raw CSV line
     * @return decoded column values
     */
    private List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    /**
     * Removes inline bracket variants and trims whitespace from a headword candidate.
     *
     * @param raw raw term string
     * @return cleaned headword
     */
    private String cleanTerm(String raw) {
        if (raw == null) {
            return "";
        }
        String withoutBom = raw.replace("\uFEFF", "");
        return BRACKET_VARIANT.matcher(withoutBom).replaceAll("").trim();
    }

    /**
     * Normalizes requested export format string.
     *
     * @param rawFormat raw format query parameter
     * @return canonical format key
     */
    private String normalizeExportFormat(String rawFormat) {
        if (rawFormat == null || rawFormat.isBlank()) {
            return "pleco_txt";
        }
        String norm = rawFormat.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "pleco_txt", "pleco_xml", "skritter_csv", "anki_tsv" -> norm;
            default -> throw new IllegalArgumentException("Unsupported export format: " + rawFormat);
        };
    }

    /**
     * Loads vocabulary export rows using a parameterized SQL query.
     *
     * @param sql parameterized SQL query
     * @param arg single query parameter
     * @return list of export rows
     */
    private List<ExportRow> loadExportRows(String sql, Object arg) {
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ExportRow(
                        rs.getLong("id"),
                        rs.getString("simplified"),
                        rs.getString("traditional"),
                        rs.getInt("hsk_level"),
                        rs.getString("pinyin"),
                        rs.getString("definition"),
                        rs.getString("example_zh")),
                arg);
    }

    /**
     * Serializes rows to Pleco tab-separated {@code .txt} format.
     *
     * @param scopeLabel category header text
     * @param rows export rows
     * @return serialized UTF-8 text
     */
    private String serializePlecoTxt(String scopeLabel, List<ExportRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("//HSK 3.0 - ").append(sanitizeTabLine(scopeLabel)).append('\n');
        for (ExportRow r : rows) {
            sb.append(sanitizeTabLine(r.simplified()))
                    .append('\t')
                    .append(sanitizeTabLine(r.pinyin()))
                    .append('\t')
                    .append(sanitizeTabLine(r.definition()))
                    .append('\n');
        }
        return sb.toString();
    }

    /**
     * Serializes rows to Pleco Flashcards XML format ({@code formatversion="2"}).
     *
     * @param scopeLabel category label
     * @param rows export rows
     * @return serialized XML document
     */
    private String serializePlecoXml(String scopeLabel, List<ExportRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<plecoflash formatversion=\"2\">\n");
        sb.append("  <cards>\n");
        for (ExportRow r : rows) {
            sb.append("    <card language=\"chinese\">\n");
            sb.append("      <entry>\n");
            sb.append("        <headword charset=\"sc\">").append(escapeXml(r.simplified())).append("</headword>\n");
            sb.append("        <headword charset=\"tc\">").append(escapeXml(r.traditional())).append("</headword>\n");
            sb.append("        <pron type=\"hypy\">").append(escapeXml(r.pinyin())).append("</pron>\n");
            sb.append("        <defn>").append(escapeXml(r.definition())).append("</defn>\n");
            sb.append("      </entry>\n");
            sb.append("      <catassign category=\"").append(escapeXml(scopeLabel)).append("\"/>\n");
            sb.append("    </card>\n");
        }
        sb.append("  </cards>\n");
        sb.append("</plecoflash>\n");
        return sb.toString();
    }

    /**
     * Serializes rows to RFC-4180 Skritter CSV format.
     *
     * @param rows export rows
     * @return serialized CSV text
     */
    private String serializeSkritterCsv(List<ExportRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("Simplified,Traditional,Pinyin,Definition,HSK_Level\n");
        for (ExportRow r : rows) {
            sb.append(escapeCsv(r.simplified())).append(',')
                    .append(escapeCsv(r.traditional())).append(',')
                    .append(escapeCsv(r.pinyin())).append(',')
                    .append(escapeCsv(r.definition())).append(',')
                    .append(r.hskLevel()).append('\n');
        }
        return sb.toString();
    }

    /**
     * Serializes rows to Anki TSV import format with directive headers and HSK tags.
     *
     * @param rows export rows
     * @return serialized TSV text
     */
    private String serializeAnkiTsv(List<ExportRow> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("#separator:tab\n#html:false\n#tags column:5\n");
        for (ExportRow r : rows) {
            String tag = r.hskLevel() >= 7 ? "HSK_7-9" : "HSK_" + r.hskLevel();
            sb.append(sanitizeTabLine(r.simplified())).append('\t')
                    .append(sanitizeTabLine(r.pinyin())).append('\t')
                    .append(sanitizeTabLine(r.definition())).append('\t')
                    .append(sanitizeTabLine(r.exampleZh())).append('\t')
                    .append(tag).append('\n');
        }
        return sb.toString();
    }

    /**
     * Replaces tabs and newlines with single spaces for TSV/TXT output safety.
     *
     * @param value input string
     * @return sanitized string
     */
    private String sanitizeTabLine(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
    }

    /**
     * Escapes XML special characters.
     *
     * @param value input text
     * @return XML-safe text
     */
    private String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    /**
     * Escapes an RFC-4180 CSV cell value.
     *
     * @param value input text
     * @return CSV-safe cell string
     */
    private String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    /**
     * Internal parsed term candidate extracted from an external file.
     *
     * @param term cleaned Chinese headword
     * @param category optional category header or tag
     */
    private record ParsedCandidate(String term, String category) {
    }

    /**
     * Internal vocabulary projection used during export serialization.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese word
     * @param traditional Traditional Chinese variant
     * @param hskLevel HSK 3.0 level
     * @param pinyin primary tone-marked pinyin
     * @param definition primary English definition
     * @param exampleZh optional example sentence
     */
    private record ExportRow(
            long entryId,
            String simplified,
            String traditional,
            int hskLevel,
            String pinyin,
            String definition,
            String exampleZh) {
    }
}
