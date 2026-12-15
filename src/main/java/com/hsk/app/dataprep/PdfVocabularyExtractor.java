package com.hsk.app.dataprep;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Extracts and normalizes HSK 3.0 Levels 1–9 vocabulary entries from the source PDF files
 * using Apache PDFBox coordinate-aware text stripping.
 */
public final class PdfVocabularyExtractor {

    /**
     * Minimum Y coordinate separating table body rows from page headers.
     */
    private static final float MIN_BODY_Y = 100.0f;

    /**
     * Maximum Y coordinate separating table body rows from page footers.
     */
    private static final float MAX_BODY_Y = 795.0f;

    /**
     * X-coordinate boundary separating the Word column from the Pinyin column.
     */
    private static final float COL_PINYIN_MIN_X = 150.0f;

    /**
     * X-coordinate boundary separating the Pinyin column from the Definition column.
     */
    private static final float COL_DEF_MIN_X = 275.0f;

    /**
     * Pattern extracting leading part-of-speech tag block such as {@code (n./v.)} from definitions.
     */
    private static final Pattern POS_PREFIX_PATTERN = Pattern.compile("^\\(([^)]+)\\)\\s*(.*)$");

    /**
     * Combined level index stored in {@code hsk_entries.hsk_level} for the HSK 7–9 band.
     */
    private static final int HSK_LEVEL_7_9 = 7;

    /**
     * Prevents instantiation of CLI/utility class.
     */
    private PdfVocabularyExtractor() {
        // Utility class.
    }

    /**
     * CLI entry point that extracts all HSK 3.0 vocabulary PDFs (Levels 1–6 and 7–9) in {@code inputDir}
     * and writes normalized JSON to {@code src/main/resources/data/hsk-vocab-1-9.json}.
     *
     * @param args optional arguments: {@code [inputDir] [outputJsonPath]}
     * @throws IOException if reading PDFs or writing output fails
     */
    public static void main(String[] args) throws IOException {
        Path inputDir = args.length > 0 ? Path.of(args[0]) : Path.of("/project");
        Path outputPath = args.length > 1
                ? Path.of(args[1])
                : inputDir.resolve("src/main/resources/data/hsk-vocab-1-9.json");

        ExtractionResult result = extractAll(inputDir);
        Files.createDirectories(outputPath.getParent());
        ObjectMapper mapper = JsonMapper.builder()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .build();
        mapper.writeValue(outputPath.toFile(), result);

        System.out.printf(
                "Extracted %d entries (L1=%d, L2=%d, L3=%d, L4=%d, L5=%d, L6=%d, L7-9=%d), %d pinyin repairs, %d warnings.%n",
                result.entries().size(),
                result.countsByLevel().getOrDefault(1, 0),
                result.countsByLevel().getOrDefault(2, 0),
                result.countsByLevel().getOrDefault(3, 0),
                result.countsByLevel().getOrDefault(4, 0),
                result.countsByLevel().getOrDefault(5, 0),
                result.countsByLevel().getOrDefault(6, 0),
                result.countsByLevel().getOrDefault(HSK_LEVEL_7_9, 0),
                result.pinyinCorrections().size(),
                result.warnings().size());
        for (String correction : result.pinyinCorrections()) {
            System.out.println("  REPAIR: " + correction);
        }
        for (String warning : result.warnings()) {
            System.out.println("  WARN: " + warning);
        }
    }

    /**
     * Extracts HSK 3.0 Levels 1–6 and combined Levels 7–9 ({@code hskLevel=7}) vocabulary entries
     * from the PDF files in {@code inputDir}.
     *
     * @param inputDir directory containing {@code HSK1-Vocabulary-3.0.pdf} through {@code HSK7-9-Vocabulary-3.0.pdf}
     * @return structured extraction result with counts, entries, and audit messages
     * @throws IOException if any PDF cannot be read
     */
    public static ExtractionResult extractAll(Path inputDir) throws IOException {
        List<VocabularyEntry> allEntries = new ArrayList<>();
        List<String> corrections = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<Integer, Integer> counts = new LinkedHashMap<>();

        for (int level = 1; level <= HSK_LEVEL_7_9; level++) {
            String fileName = level == HSK_LEVEL_7_9
                    ? "HSK7-9-Vocabulary-3.0.pdf"
                    : "HSK" + level + "-Vocabulary-3.0.pdf";
            Path pdfPath = inputDir.resolve(fileName);
            List<VocabularyEntry> levelEntries = extractPdf(pdfPath.toFile(), level, corrections, warnings);
            counts.put(level, levelEntries.size());
            allEntries.addAll(levelEntries);
        }

        return new ExtractionResult(allEntries, counts, corrections, warnings);
    }

    /**
     * Extracts vocabulary rows from one HSK level PDF file.
     *
     * @param pdfFile PDF file to parse
     * @param level HSK 3.0 level number (1–3)
     * @param corrections audit list receiving repaired pinyin entries
     * @param warnings audit list receiving validation warnings
     * @return ordered list of extracted {@link VocabularyEntry} items
     * @throws IOException if PDF loading or text extraction fails
     */
    private static List<VocabularyEntry> extractPdf(
            File pdfFile,
            int level,
            List<String> corrections,
            List<String> warnings) throws IOException {
        List<PositionedText> spans = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdfFile)) {
            PDFTextStripper stripper = new PDFTextStripper() {
                /**
                 * Collects text spans along with page index and X/Y coordinates.
                 *
                 * @param text extracted string fragment
                 * @param textPositions character positions for the fragment
                 */
                @Override
                protected void writeString(String text, List<TextPosition> textPositions) {
                    if (textPositions.isEmpty()) {
                        return;
                    }
                    TextPosition first = textPositions.get(0);
                    float y = first.getYDirAdj();
                    if (y >= MIN_BODY_Y && y <= MAX_BODY_Y) {
                        spans.add(new PositionedText(
                                getCurrentPageNo(),
                                first.getXDirAdj(),
                                y,
                                text.trim()));
                    }
                }
            };
            stripper.setSortByPosition(true);
            stripper.setStartPage(2);
            stripper.setEndPage(doc.getNumberOfPages());
            stripper.getText(doc);
        }

        List<LineRow> lines = groupIntoLines(spans);
        return assembleEntries(lines, level, corrections, warnings);
    }

    /**
     * Groups individual PDF text spans into horizontal visual lines keyed by page and rounded Y coordinate.
     *
     * @param spans raw text spans inside the table body region
     * @return chronologically ordered table lines
     */
    private static List<LineRow> groupIntoLines(List<PositionedText> spans) {
        spans.sort(Comparator.comparingInt(PositionedText::page)
                .thenComparingDouble(PositionedText::y)
                .thenComparingDouble(PositionedText::x));

        List<LineRow> lines = new ArrayList<>();
        for (PositionedText span : spans) {
            if (span.text().isEmpty()) {
                continue;
            }
            LineRow target = null;
            if (!lines.isEmpty()) {
                LineRow last = lines.get(lines.size() - 1);
                if (last.page == span.page() && Math.abs(last.y - span.y()) <= 3.0f) {
                    target = last;
                }
            }
            if (target == null) {
                target = new LineRow(span.page(), span.y());
                lines.add(target);
            }
            target.addSpan(span.x(), span.text());
        }
        return lines;
    }

    /**
     * Assembles grouped horizontal lines into structured {@link VocabularyEntry} objects,
     * handling {@code also:} secondary readings and vertically-centered multi-line wrapped definitions.
     *
     * @param lines horizontal lines extracted from one PDF
     * @param level HSK 3.0 level number
     * @param corrections audit list for pinyin and missing-glyph repairs
     * @param warnings audit list for suspicious syllables
     * @return assembled vocabulary entries in PDF order
     */
    private static List<VocabularyEntry> assembleEntries(
            List<LineRow> lines,
            int level,
            List<String> corrections,
            List<String> warnings) {
        int[] assignedAnchor = assignLinesToAnchors(lines);

        List<MutableEntry> rawEntries = new ArrayList<>();
        MutableEntry currentEntry = null;
        MutableReading currentReading = null;
        int order = 0;

        for (int i = 0; i < lines.size(); i++) {
            LineRow line = lines.get(i);
            String word = line.word();
            String pinyin = line.pinyin();
            String def = line.definition();

            if (!word.isEmpty()) {
                if (level == HSK_LEVEL_7_9 && "唆".equals(word) && "luō suo".equalsIgnoreCase(pinyin)) {
                    word = "啰唆";
                    if (corrections != null) {
                        corrections.add("L7-9 唆 (luō suo): restored missing PDF glyph -> '啰唆'");
                    }
                }
                order++;
                currentEntry = new MutableEntry(word, level, order);
                rawEntries.add(currentEntry);
                currentReading = new MutableReading(true, pinyin, "");
                appendAssignedDefinitionBefore(lines, assignedAnchor, i, currentReading.definition);
                if (!def.isEmpty()) {
                    appendDefinitionFragment(currentReading.definition, def);
                }
                appendAssignedDefinitionAfter(lines, assignedAnchor, i, currentReading.definition);
                currentEntry.readings.add(currentReading);
            } else if (pinyin.startsWith("also:") && currentEntry != null) {
                String altPinyin = pinyin.substring("also:".length()).trim();
                currentReading = new MutableReading(false, altPinyin, "");
                appendAssignedDefinitionBefore(lines, assignedAnchor, i, currentReading.definition);
                if (!def.isEmpty()) {
                    appendDefinitionFragment(currentReading.definition, def);
                }
                appendAssignedDefinitionAfter(lines, assignedAnchor, i, currentReading.definition);
                currentEntry.readings.add(currentReading);
            } else if (currentReading != null && !pinyin.isEmpty()) {
                currentReading.pinyin.append(' ').append(pinyin);
            }
        }

        List<VocabularyEntry> entries = new ArrayList<>(rawEntries.size());
        for (MutableEntry entry : rawEntries) {
            entries.add(entry.toImmutable(corrections, warnings));
        }
        return entries;
    }

    /**
     * Maps each non-anchor continuation line index to its owning anchor row index (either the preceding
     * anchor or a closely preceding/vertically-centered following anchor on the same page).
     *
     * @param lines chronologically ordered table lines
     * @return array of owning anchor indices per line index ({@code -1} if unassigned)
     */
    private static int[] assignLinesToAnchors(List<LineRow> lines) {
        int n = lines.size();
        boolean[] isAnchor = new boolean[n];
        int[] assigned = new int[n];
        java.util.Arrays.fill(assigned, -1);

        int[] prevAnchor = new int[n];
        int lastAnchor = -1;
        for (int i = 0; i < n; i++) {
            LineRow l = lines.get(i);
            isAnchor[i] = !l.word().isEmpty() || l.pinyin().startsWith("also:");
            if (isAnchor[i]) {
                lastAnchor = i;
                assigned[i] = i;
            }
            prevAnchor[i] = lastAnchor;
        }

        int[] nextAnchor = new int[n];
        int upcoming = -1;
        for (int i = n - 1; i >= 0; i--) {
            if (isAnchor[i]) {
                upcoming = i;
            }
            nextAnchor[i] = upcoming;
        }

        for (int i = 0; i < n; i++) {
            if (isAnchor[i]) {
                continue;
            }
            LineRow line = lines.get(i);
            int pIdx = prevAnchor[i];
            int nIdx = nextAnchor[i];

            if (!line.pinyin().isEmpty() || line.definition().isEmpty()) {
                assigned[i] = pIdx;
                continue;
            }

            boolean samePagePrev = pIdx >= 0 && lines.get(pIdx).page == line.page;
            boolean samePageNext = nIdx >= 0 && lines.get(nIdx).page == line.page;

            if (!samePagePrev && samePageNext) {
                assigned[i] = nIdx;
            } else if (!samePageNext) {
                assigned[i] = pIdx;
            } else {
                LineRow prev = lines.get(pIdx);
                LineRow next = lines.get(nIdx);
                boolean nextInlineStartsPos = POS_PREFIX_PATTERN.matcher(next.definition()).matches();
                if (nextInlineStartsPos) {
                    assigned[i] = pIdx;
                } else {
                    boolean lineStartsPos = POS_PREFIX_PATTERN.matcher(line.definition()).matches();
                    float distPrev = Math.abs(line.y - prev.y);
                    float distNext = Math.abs(next.y - line.y);
                    boolean attachNext = (lineStartsPos && distNext <= 35.0f)
                            || (distNext + 0.5f < distPrev && distNext <= 32.0f)
                            || (i > 0 && assigned[i - 1] == nIdx);
                    assigned[i] = attachNext ? nIdx : pIdx;
                }
            }
        }
        return assigned;
    }

    /**
     * Appends definition lines assigned to {@code anchorIdx} that visually precede {@code anchorIdx}.
     *
     * @param lines extracted lines
     * @param assignedAnchor line-to-anchor assignment array
     * @param anchorIdx current anchor line index
     * @param target definition buffer
     */
    private static void appendAssignedDefinitionBefore(
            List<LineRow> lines,
            int[] assignedAnchor,
            int anchorIdx,
            StringBuilder target) {
        int start = anchorIdx;
        while (start > 0 && lines.get(start - 1).page == lines.get(anchorIdx).page
                && assignedAnchor[start - 1] == anchorIdx) {
            start--;
        }
        for (int j = start; j < anchorIdx; j++) {
            appendDefinitionFragment(target, lines.get(j).definition());
        }
    }

    /**
     * Appends definition lines assigned to {@code anchorIdx} that visually follow {@code anchorIdx}.
     *
     * @param lines extracted lines
     * @param assignedAnchor line-to-anchor assignment array
     * @param anchorIdx current anchor line index
     * @param target definition buffer
     */
    private static void appendAssignedDefinitionAfter(
            List<LineRow> lines,
            int[] assignedAnchor,
            int anchorIdx,
            StringBuilder target) {
        int page = lines.get(anchorIdx).page;
        for (int j = anchorIdx + 1; j < lines.size(); j++) {
            if (lines.get(j).page != page && assignedAnchor[j] != anchorIdx) {
                break;
            }
            if (assignedAnchor[j] == anchorIdx) {
                appendDefinitionFragment(target, lines.get(j).definition());
            } else if (!lines.get(j).word().isEmpty() || lines.get(j).pinyin().startsWith("also:")) {
                break;
            }
        }
    }

    /**
     * Appends a non-empty definition text fragment to a buffer separated by a space.
     *
     * @param target destination string builder
     * @param fragment definition text fragment
     */
    private static void appendDefinitionFragment(StringBuilder target, String fragment) {
        if (fragment == null || fragment.isBlank()) {
            return;
        }
        if (!target.isEmpty()) {
            target.append(' ');
        }
        target.append(fragment.trim());
    }

    /**
     * Splits a definition string into its parenthesized part-of-speech tag and remaining gloss.
     *
     * @param rawDefinition full definition column text
     * @return parsed POS and clean gloss pair
     */
    private static PosAndGloss splitPosAndGloss(String rawDefinition) {
        String clean = rawDefinition.trim().replaceAll("\\s+", " ");
        Matcher matcher = POS_PREFIX_PATTERN.matcher(clean);
        if (matcher.matches()) {
            return new PosAndGloss(matcher.group(1).trim(), matcher.group(2).trim());
        }
        return new PosAndGloss("", clean);
    }

    /**
     * Single positioned text fragment extracted from PDFBox.
     *
     * @param page one-based PDF page number
     * @param x horizontal position in points
     * @param y vertical position in points
     * @param text trimmed text content
     */
    private record PositionedText(int page, float x, float y, String text) {
    }

    /**
     * Parsed part-of-speech tag and gloss text.
     *
     * @param pos part-of-speech string inside parentheses
     * @param gloss English definition text
     */
    private record PosAndGloss(String pos, String gloss) {
    }

    /**
     * Mutable row accumulator grouping spans along a single visual Y coordinate.
     */
    private static final class LineRow {

        /**
         * One-based page index of this line.
         */
        private final int page;

        /**
         * Baseline Y coordinate of this line.
         */
        private final float y;

        /**
         * Text accumulated in the Word column.
         */
        private final StringBuilder wordCol = new StringBuilder();

        /**
         * Text accumulated in the Pinyin column.
         */
        private final StringBuilder pinyinCol = new StringBuilder();

        /**
         * Text accumulated in the Definition column.
         */
        private final StringBuilder defCol = new StringBuilder();

        /**
         * Creates a line accumulator for a page and Y coordinate.
         *
         * @param page one-based page number
         * @param y vertical coordinate
         */
        private LineRow(int page, float y) {
            this.page = page;
            this.y = y;
        }

        /**
         * Appends a span to the appropriate column based on its X coordinate.
         *
         * @param x horizontal coordinate
         * @param text fragment text
         */
        private void addSpan(float x, String text) {
            StringBuilder target;
            if (x < COL_PINYIN_MIN_X) {
                target = wordCol;
            } else if (x < COL_DEF_MIN_X) {
                target = pinyinCol;
            } else {
                target = defCol;
            }
            if (!target.isEmpty()) {
                target.append(' ');
            }
            target.append(text);
        }

        /**
         * Returns the assembled Word column text.
         *
         * @return trimmed word string
         */
        private String word() {
            return wordCol.toString().trim();
        }

        /**
         * Returns the assembled Pinyin column text.
         *
         * @return trimmed pinyin string
         */
        private String pinyin() {
            return pinyinCol.toString().trim();
        }

        /**
         * Returns the assembled Definition column text.
         *
         * @return trimmed definition string
         */
        private String definition() {
            return defCol.toString().trim();
        }
    }

    /**
     * Mutable accumulator for a vocabulary entry while reading consecutive PDF lines.
     */
    private static final class MutableEntry {

        /**
         * Simplified Chinese word or character.
         */
        private final String word;

        /**
         * HSK 3.0 level ({@code 1..6}, or {@code 7} for Levels 7–9).
         */
        private final int level;

        /**
         * One-based sequence order within the level PDF.
         */
        private final int sourceOrder;

        /**
         * Readings collected for this entry.
         */
        private final List<MutableReading> readings = new ArrayList<>();

        /**
         * Creates a mutable entry builder.
         *
         * @param word simplified Chinese word
         * @param level HSK 3.0 level
         * @param sourceOrder sequence order inside the PDF
         */
        private MutableEntry(String word, int level, int sourceOrder) {
            this.word = word;
            this.level = level;
            this.sourceOrder = sourceOrder;
        }

        /**
         * Finalizes this entry, normalizing pinyin, splitting slash-separated readings, deduplicating
         * identical readings, and parsing part-of-speech tags.
         *
         * @param corrections audit list for pinyin spacing repairs
         * @param warnings audit list for unvalidated syllables
         * @return immutable {@link VocabularyEntry}
         */
        private VocabularyEntry toImmutable(List<String> corrections, List<String> warnings) {
            List<VocabularyReading> finalReadings = new ArrayList<>(readings.size());
            java.util.Set<String> seenReadings = new java.util.HashSet<>();
            for (MutableReading r : readings) {
                String rawPinyin = r.pinyin.toString().trim();
                String[] pinyinVariants = rawPinyin.contains("/") ? rawPinyin.split("/") : new String[]{rawPinyin};
                String cleanDef = r.definition.toString().trim().replaceAll("\\s+", " ");
                PosAndGloss pg = splitPosAndGloss(cleanDef);

                for (int idx = 0; idx < pinyinVariants.length; idx++) {
                    String variant = pinyinVariants[idx].trim();
                    if (variant.isEmpty()) {
                        continue;
                    }
                    String repaired = PinyinNormalizer.repairPdfPinyin(variant, corrections, word);
                    if (!PinyinNormalizer.areSyllablesValid(repaired)) {
                        warnings.add("L" + level + " " + word + ": suspicious pinyin '" + repaired + "'");
                    }
                    String dedupeKey = repaired.toLowerCase(java.util.Locale.ROOT) + "\t" + cleanDef;
                    if (!seenReadings.add(dedupeKey)) {
                        continue;
                    }
                    boolean isPrimary = finalReadings.isEmpty() && r.primary && idx == 0;
                    finalReadings.add(new VocabularyReading(
                            isPrimary,
                            repaired,
                            PinyinNormalizer.toNumberedPinyin(repaired),
                            PinyinNormalizer.toPlainPinyin(repaired),
                            pg.pos(),
                            pg.gloss(),
                            cleanDef));
                }
            }
            String entryType = word.codePointCount(0, word.length()) == 1 ? "character" : "word";
            return new VocabularyEntry(word, level, entryType, sourceOrder, finalReadings);
        }
    }

    /**
     * Mutable accumulator for a single pronunciation and definition block.
     */
    private static final class MutableReading {

        /**
         * Whether this reading is the main row rather than an {@code also:} sub-row.
         */
        private final boolean primary;

        /**
         * Raw pinyin text buffer.
         */
        private final StringBuilder pinyin = new StringBuilder();

        /**
         * Raw definition text buffer.
         */
        private final StringBuilder definition = new StringBuilder();

        /**
         * Creates a mutable reading builder.
         *
         * @param primary whether this is the primary pronunciation
         * @param initialPinyin initial pinyin text
         * @param initialDef initial definition text
         */
        private MutableReading(boolean primary, String initialPinyin, String initialDef) {
            this.primary = primary;
            if (initialPinyin != null) {
                this.pinyin.append(initialPinyin.trim());
            }
            if (initialDef != null) {
                this.definition.append(initialDef.trim());
            }
        }
    }

    /**
     * Normalized pronunciation and English definition for an HSK 3.0 entry.
     *
     * @param primary {@code true} for the primary row, {@code false} for {@code also:} rows
     * @param pinyinTone normalized tone-marked pinyin
     * @param pinyinNumbered tone-numbered pinyin
     * @param pinyinPlain toneless searchable pinyin
     * @param posTags parsed part-of-speech tag
     * @param gloss cleaned English gloss without POS prefix
     * @param fullDefinition complete original definition string
     */
    public record VocabularyReading(
            boolean primary,
            String pinyinTone,
            String pinyinNumbered,
            String pinyinPlain,
            String posTags,
            String gloss,
            String fullDefinition) {
    }

    /**
     * Normalized HSK 3.0 vocabulary entry extracted from a level PDF.
     *
     * @param simplified simplified Chinese word or character
     * @param hskLevel HSK 3.0 level ({@code 1..6}, or {@code 7} for Levels 7–9)
     * @param entryType {@code "character"} or {@code "word"}
     * @param sourceOrder one-based position in the source level PDF
     * @param readings primary and alternate pronunciations/definitions
     */
    public record VocabularyEntry(
            String simplified,
            int hskLevel,
            String entryType,
            int sourceOrder,
            List<VocabularyReading> readings) {
    }

    /**
     * Complete extraction payload including audit metadata.
     *
     * @param entries all extracted vocabulary entries across Levels 1–9
     * @param countsByLevel entry count per HSK level
     * @param pinyinCorrections audit messages for repaired pinyin strings
     * @param warnings audit messages for any remaining anomalous pinyin strings
     */
    public record ExtractionResult(
            List<VocabularyEntry> entries,
            Map<Integer, Integer> countsByLevel,
            List<String> pinyinCorrections,
            List<String> warnings) {
    }
}
