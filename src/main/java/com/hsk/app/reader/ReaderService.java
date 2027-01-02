package com.hsk.app.reader;

import com.hsk.app.reader.ReaderModels.AnalyzeTextResponse;
import com.hsk.app.reader.ReaderModels.IPlusOneFeedResponse;
import com.hsk.app.reader.ReaderModels.IPlusOneSentenceDto;
import com.hsk.app.reader.ReaderModels.MiningCandidateDto;
import com.hsk.app.reader.ReaderModels.ReadabilitySummary;
import com.hsk.app.reader.ReaderModels.ReaderTokenDto;
import com.hsk.app.reader.ReaderModels.SpottedGrammarDto;
import com.hsk.app.reader.ReaderRepository.CedictGloss;
import com.hsk.app.reader.ReaderRepository.CorpusPhraseRow;
import com.hsk.app.reader.ReaderRepository.HskLexiconEntry;
import com.hsk.app.reader.ReaderRepository.LessonGrammarRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Service segmenting arbitrary pasted Simplified Chinese passages offline via greedy longest-match
 * against HSK 1–9 and CC-CEDICT lexicons, computing readability/SRS metrics, and mining {@code i+1}
 * sentences and vocabulary candidates.
 */
@Service
public class ReaderService {

    /**
     * Maximum CJK code-point length considered during greedy longest-match word segmentation.
     */
    private static final int MAX_WORD_LEN = 8;

    /**
     * Thread-safe Jackson 3 mapper for parsing corpus {@code tokens_json}.
     */
    private static final ObjectMapper TOKEN_MAPPER = new ObjectMapper();

    /**
     * Generic noun placeholders excluded from standalone single-cue grammar matching.
     */
    private static final Set<String> GRAMMAR_STOP_WORDS = Set.of(
            "一点", "东西", "时候", "地方", "朋友", "问题", "学校", "中国",
            "今天", "明天", "昨天", "早饭", "午饭", "晚饭", "火车", "飞机",
            "汽车", "足球", "篮球", "咖啡", "时间", "爸爸", "妈妈", "老师",
            "学生", "工作", "公司", "电脑", "手机", "自行车", "出租车");

    /**
     * High-value paired Mandarin correlative grammar cues matched in order within 35 characters.
     */
    private static final List<List<String>> KNOWN_CORRELATIVES = List.of(
            List.of("虽然", "但是"),
            List.of("因为", "所以"),
            List.of("不仅", "而且"),
            List.of("不但", "而且"),
            List.of("如果", "就"),
            List.of("只要", "就"),
            List.of("只有", "才"),
            List.of("无论", "都"),
            List.of("不管", "都"),
            List.of("一边", "一边"),
            List.of("既然", "就"),
            List.of("即使", "也"),
            List.of("哪怕", "也"),
            List.of("尽管", "还是"),
            List.of("越", "越"),
            List.of("既", "又"));

    /**
     * Repository backing lexicon loading, fallback glosses, and SRS status queries.
     */
    private final ReaderRepository repository;

    /**
     * Lazily initialized in-memory HSK and CC-CEDICT word cache for fast segmentation.
     */
    private volatile LexiconCache lexiconCache;

    /**
     * Lazily compiled immutable grammar-pattern rules loaded from bundled HSK 1–9 lessons.
     */
    private volatile List<CompiledGrammarRule> grammarRulesCache;

    /**
     * Constructs the reader service.
     *
     * @param repository reader repository
     */
    public ReaderService(ReaderRepository repository) {
        this.repository = repository;
    }

    /**
     * Segments pasted Chinese text into lexical tokens annotated with HSK levels, pinyin,
     * English definitions, and SRS familiarity status, plus readability breakdown, {@code i+1}
     * sentences, and ranked unseen mining candidates.
     *
     * @param rawText raw pasted text (newlines normalized internally)
     * @return segmented tokens, readability summary, and mining metadata
     */
    public AnalyzeTextResponse analyze(String rawText) {
        String normalized = rawText == null ? "" : rawText.replace("\r\n", "\n").replace('\r', '\n');
        LexiconCache cache = getOrLoadLexicon();
        List<RawSegment> rawSegments = segmentText(normalized, cache);

        Set<Long> hskEntryIds = new LinkedHashSet<>();
        Set<String> nonHskWords = new LinkedHashSet<>();
        Set<String> distinctCjkTokens = new LinkedHashSet<>();
        int hanCharCount = 0;

        for (RawSegment seg : rawSegments) {
            if (!seg.cjk()) {
                continue;
            }
            hanCharCount += seg.text().codePointCount(0, seg.text().length());
            distinctCjkTokens.add(seg.text());
            HskLexiconEntry hsk = cache.hskLexicon().get(seg.text());
            if (hsk != null) {
                hskEntryIds.add(hsk.id());
            } else {
                nonHskWords.add(seg.text());
            }
        }

        Map<Long, String> srsStatuses = repository.findSrsStatusBatch(hskEntryIds);
        Map<String, CedictGloss> cedictGlosses = repository.findCedictLookupBatch(nonHskWords);

        Set<String> missingSingleChars = new LinkedHashSet<>();
        for (String word : nonHskWords) {
            if (!cedictGlosses.containsKey(word) && word.codePointCount(0, word.length()) == 1) {
                missingSingleChars.add(word);
            }
        }
        Map<String, String> charPinyinFallback = repository.findCharPinyinBatch(missingSingleChars);

        List<ReaderTokenDto> tokens = new ArrayList<>(rawSegments.size());
        Map<Integer, Integer> countsByLevel = new LinkedHashMap<>();
        for (int lvl = 1; lvl <= 7; lvl++) {
            countsByLevel.put(lvl, 0);
        }

        int totalWordTokens = 0;
        int hsk1To3 = 0;
        int hsk4To6 = 0;
        int hsk7To9 = 0;
        int nonHsk = 0;
        int mastered = 0;
        int learning = 0;
        int unseen = 0;

        for (RawSegment seg : rawSegments) {
            if (!seg.cjk()) {
                tokens.add(new ReaderTokenDto(seg.text(), false, null, "", "", null, "unseen"));
                continue;
            }

            totalWordTokens++;
            HskLexiconEntry hsk = cache.hskLexicon().get(seg.text());
            if (hsk != null) {
                int lvl = Math.clamp(hsk.hskLevel(), 1, 7);
                countsByLevel.merge(lvl, 1, Integer::sum);
                if (lvl <= 3) {
                    hsk1To3++;
                } else if (lvl <= 6) {
                    hsk4To6++;
                } else {
                    hsk7To9++;
                }

                String status = srsStatuses.getOrDefault(hsk.id(), "unseen");
                if ("mastered".equals(status)) {
                    mastered++;
                } else if ("learning".equals(status)) {
                    learning++;
                } else {
                    unseen++;
                }

                tokens.add(new ReaderTokenDto(
                        seg.text(),
                        true,
                        lvl,
                        hsk.primaryPinyin(),
                        hsk.primaryDefinition(),
                        hsk.id(),
                        status));
            } else {
                nonHsk++;
                unseen++;
                CedictGloss gloss = cedictGlosses.get(seg.text());
                String pinyin = gloss != null
                        ? gloss.primaryPinyin()
                        : charPinyinFallback.getOrDefault(seg.text(), "");
                String def = gloss != null ? gloss.primaryDefinition() : "";
                tokens.add(new ReaderTokenDto(seg.text(), true, null, pinyin, def, null, "unseen"));
            }
        }

        ReadabilitySummary readability = buildReadabilitySummary(
                totalWordTokens, hsk1To3, hsk4To6, hsk7To9, nonHsk,
                countsByLevel, mastered, learning, unseen);

        List<IPlusOneSentenceDto> iPlusOneSentences = extractIPlusOneSentences(tokens);
        List<MiningCandidateDto> miningCandidates = buildMiningCandidates(tokens, iPlusOneSentences);

        List<SpottedGrammarDto> spottedGrammar = spotGrammarPatterns(normalized);
        return new AnalyzeTextResponse(
                hanCharCount,
                totalWordTokens,
                distinctCjkTokens.size(),
                List.copyOf(tokens),
                readability,
                iPlusOneSentences,
                miningCandidates,
                spottedGrammar);
    }

    /**
     * Mines curated offline corpus sentences from {@code example_phrases} containing exactly one
     * unseen HSK word (falling back to {@code i+2} sentences if fewer strict matches are found).
     *
     * @param level optional HSK level filter ({@code 0} for all levels, or {@code 1..7})
     * @param limit maximum sentences to return ({@code 1..50})
     * @return {@code i+1} reading feed response
     */
    public IPlusOneFeedResponse findIPlusOneFeed(int level, int limit) {
        int safeLevel = level <= 0 ? 0 : Math.clamp(level, 1, 7);
        int safeLimit = Math.clamp(limit, 1, 50);
        LexiconCache cache = getOrLoadLexicon();
        Set<Long> knownIds = repository.findKnownSrsEntryIds();
        List<CorpusPhraseRow> pool = repository.findCorpusPhrasesForIPlusOne(safeLevel, Math.max(safeLimit * 25, 250));

        List<IPlusOneSentenceDto> iPlusOne = new ArrayList<>(safeLimit);
        List<IPlusOneSentenceDto> iPlusTwoFallback = new ArrayList<>(safeLimit);
        Set<String> seenText = new LinkedHashSet<>();

        for (CorpusPhraseRow row : pool) {
            if (iPlusOne.size() >= safeLimit) {
                break;
            }
            if (!seenText.add(row.chineseText())) {
                continue;
            }
            List<String> phraseTokens = parsePhraseTokens(row.tokensJson());
            if (phraseTokens.isEmpty()) {
                continue;
            }
            int hskWordCount = 0;
            int nonHskUnknownCount = 0;
            Map<Long, HskLexiconEntry> unknownHsk = new LinkedHashMap<>();
            for (String tok : phraseTokens) {
                if (!containsHan(tok)) {
                    continue;
                }
                HskLexiconEntry entry = cache.hskLexicon().get(tok);
                if (entry == null) {
                    nonHskUnknownCount++;
                    continue;
                }
                hskWordCount++;
                if (!knownIds.contains(entry.id())) {
                    unknownHsk.putIfAbsent(entry.id(), entry);
                }
            }
            if (hskWordCount < 3 || nonHskUnknownCount > 0) {
                continue;
            }
            if (unknownHsk.size() == 1) {
                HskLexiconEntry target = unknownHsk.values().iterator().next();
                iPlusOne.add(new IPlusOneSentenceDto(
                        row.chineseText(),
                        row.englishTranslation(),
                        target.simplified(),
                        target.id(),
                        Math.clamp(target.hskLevel(), 1, 7),
                        target.primaryPinyin(),
                        target.primaryDefinition(),
                        row.audioClipKey(),
                        1));
            } else if (unknownHsk.size() == 2 && iPlusTwoFallback.size() < safeLimit) {
                HskLexiconEntry target = unknownHsk.values().iterator().next();
                iPlusTwoFallback.add(new IPlusOneSentenceDto(
                        row.chineseText(),
                        row.englishTranslation(),
                        target.simplified(),
                        target.id(),
                        Math.clamp(target.hskLevel(), 1, 7),
                        target.primaryPinyin(),
                        target.primaryDefinition(),
                        row.audioClipKey(),
                        2));
            }
        }

        List<IPlusOneSentenceDto> combined = new ArrayList<>(iPlusOne);
        if (combined.size() < safeLimit) {
            for (IPlusOneSentenceDto fb : iPlusTwoFallback) {
                if (combined.size() >= safeLimit) {
                    break;
                }
                combined.add(fb);
            }
        }
        return new IPlusOneFeedResponse(safeLevel, combined.size(), List.copyOf(combined));
    }

    /**
     * Partitions segmented reader tokens on sentence boundaries ({@code 。！？\n}) and returns
     * sentences containing at least 3 HSK word tokens, zero unknown non-HSK CJK tokens, and
     * exactly 1 unseen HSK word.
     *
     * @param tokens ordered segmented reader tokens
     * @return list of {@code i+1} sentence DTOs
     */
    private List<IPlusOneSentenceDto> extractIPlusOneSentences(List<ReaderTokenDto> tokens) {
        List<IPlusOneSentenceDto> results = new ArrayList<>();
        StringBuilder sentenceBuf = new StringBuilder();
        int hskWordCount = 0;
        int nonHskUnknownCount = 0;
        Map<Long, ReaderTokenDto> unknownHsk = new LinkedHashMap<>();

        for (ReaderTokenDto tok : tokens) {
            String text = tok.text() == null ? "" : tok.text();
            if (!tok.cjk()) {
                int start = 0;
                for (int i = 0; i < text.length(); i++) {
                    char ch = text.charAt(i);
                    if (ch == '。' || ch == '！' || ch == '？' || ch == '\n') {
                        if (ch != '\n') {
                            sentenceBuf.append(text, start, i + 1);
                        } else {
                            sentenceBuf.append(text, start, i);
                        }
                        flushIPlusOneSentence(sentenceBuf, hskWordCount, nonHskUnknownCount, unknownHsk, results);
                        sentenceBuf.setLength(0);
                        hskWordCount = 0;
                        nonHskUnknownCount = 0;
                        unknownHsk.clear();
                        start = i + 1;
                    }
                }
                if (start < text.length()) {
                    sentenceBuf.append(text, start, text.length());
                }
                continue;
            }
            sentenceBuf.append(text);
            if (tok.entryId() != null) {
                hskWordCount++;
                if ("unseen".equals(tok.srsStatus())) {
                    unknownHsk.putIfAbsent(tok.entryId(), tok);
                }
            } else {
                nonHskUnknownCount++;
            }
        }
        flushIPlusOneSentence(sentenceBuf, hskWordCount, nonHskUnknownCount, unknownHsk, results);
        return List.copyOf(results);
    }

    /**
     * Evaluates a completed sentence buffer and appends it to {@code results} when it qualifies as
     * an {@code i+1} sentence ({@code hskWordCount >= 3}, {@code nonHskUnknownCount == 0}, and
     * {@code unknownHsk.size() == 1}).
     *
     * @param buf accumulated sentence text
     * @param hskWordCount count of HSK word tokens in the sentence
     * @param nonHskUnknownCount count of unknown non-HSK CJK tokens in the sentence
     * @param unknownHsk distinct unseen HSK tokens keyed by {@code entryId}
     * @param results output list updated in place
     */
    private void flushIPlusOneSentence(
            StringBuilder buf,
            int hskWordCount,
            int nonHskUnknownCount,
            Map<Long, ReaderTokenDto> unknownHsk,
            List<IPlusOneSentenceDto> results) {
        if (hskWordCount < 3 || nonHskUnknownCount > 0 || unknownHsk.size() != 1) {
            return;
        }
        String sentence = buf.toString().trim();
        if (sentence.isEmpty()) {
            return;
        }
        ReaderTokenDto target = unknownHsk.values().iterator().next();
        results.add(new IPlusOneSentenceDto(
                sentence,
                "",
                target.text(),
                target.entryId(),
                target.hskLevel() == null ? 1 : target.hskLevel(),
                target.primaryPinyin(),
                target.primaryDefinition(),
                null,
                1));
    }

    /**
     * Builds a ranked list of unseen HSK vocabulary mining candidates, placing {@code i+1} target
     * words first, then ordering by frequency descending and HSK level ascending.
     *
     * @param tokens ordered segmented reader tokens
     * @param iPlusOneSentences extracted {@code i+1} sentences from the same passage
     * @return ranked mining candidate list
     */
    private List<MiningCandidateDto> buildMiningCandidates(
            List<ReaderTokenDto> tokens,
            List<IPlusOneSentenceDto> iPlusOneSentences) {
        Set<Long> iPlusOneIds = new LinkedHashSet<>();
        for (IPlusOneSentenceDto s : iPlusOneSentences) {
            iPlusOneIds.add(s.targetEntryId());
        }
        Map<Long, ReaderTokenDto> firstToken = new LinkedHashMap<>();
        Map<Long, Integer> freq = new LinkedHashMap<>();
        for (ReaderTokenDto tok : tokens) {
            if (!tok.cjk() || tok.entryId() == null || !"unseen".equals(tok.srsStatus())) {
                continue;
            }
            firstToken.putIfAbsent(tok.entryId(), tok);
            freq.merge(tok.entryId(), 1, Integer::sum);
        }
        List<MiningCandidateDto> candidates = new ArrayList<>(firstToken.size());
        for (Map.Entry<Long, ReaderTokenDto> e : firstToken.entrySet()) {
            ReaderTokenDto t = e.getValue();
            long entryId = e.getKey();
            candidates.add(new MiningCandidateDto(
                    entryId,
                    t.text(),
                    t.hskLevel() == null ? 1 : t.hskLevel(),
                    t.primaryPinyin(),
                    t.primaryDefinition(),
                    freq.getOrDefault(entryId, 1),
                    iPlusOneIds.contains(entryId)));
        }
        candidates.sort(Comparator
                .comparing(MiningCandidateDto::inIPlusOne).reversed()
                .thenComparing(Comparator.comparingInt(MiningCandidateDto::frequency).reversed())
                .thenComparingInt(MiningCandidateDto::hskLevel));
        return List.copyOf(candidates);
    }

    /**
     * Safely parses a stored {@code example_phrases.tokens_json} string into a token list.
     *
     * @param tokensJson raw JSON array string
     * @return parsed token list, or empty list on malformed input
     */
    private List<String> parsePhraseTokens(String tokensJson) {
        if (tokensJson == null || tokensJson.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = TOKEN_MAPPER.readValue(tokensJson, new TypeReference<>() {
            });
            return parsed == null ? List.of() : parsed;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    /**
     * Returns {@code true} if the string contains at least one CJK Han code point.
     *
     * @param text input text
     * @return {@code true} when any code point is Han script
     */
    private boolean containsHan(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (isHanCodePoint(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /**
     * Loads and caches the HSK + CC-CEDICT segmentation dictionaries once populated by startup seeders.
     *
     * @return loaded {@link LexiconCache}
     */
    private LexiconCache getOrLoadLexicon() {
        LexiconCache existing = lexiconCache;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (lexiconCache != null) {
                return lexiconCache;
            }
            Map<String, HskLexiconEntry> hsk = Map.copyOf(repository.loadHskLexicon());
            Set<String> cedict = Set.copyOf(repository.loadCedictWordSet());
            LexiconCache loaded = new LexiconCache(hsk, cedict);
            if (!hsk.isEmpty()) {
                lexiconCache = loaded;
            }
            return loaded;
        }
    }

    /**
     * Segments text into contiguous non-CJK runs (with isolated {@code "\n"} tokens) and
     * greedy longest-match CJK word tokens up to {@link #MAX_WORD_LEN} code points.
     *
     * @param text normalized input text
     * @param cache in-memory HSK and CC-CEDICT lookup dictionaries
     * @return ordered list of raw segments
     */
    private List<RawSegment> segmentText(String text, LexiconCache cache) {
        if (text.isEmpty()) {
            return List.of();
        }
        int[] codePoints = text.codePoints().toArray();
        List<RawSegment> segments = new ArrayList<>();
        int n = codePoints.length;
        int i = 0;

        while (i < n) {
            int cp = codePoints[i];
            if (cp == '\n') {
                segments.add(new RawSegment("\n", false));
                i++;
                continue;
            }
            if (!isHanCodePoint(cp)) {
                int start = i;
                while (i < n && codePoints[i] != '\n' && !isHanCodePoint(codePoints[i])) {
                    i++;
                }
                segments.add(new RawSegment(new String(codePoints, start, i - start), false));
                continue;
            }

            int maxPossible = 0;
            while (maxPossible < MAX_WORD_LEN && (i + maxPossible) < n && isHanCodePoint(codePoints[i + maxPossible])) {
                maxPossible++;
            }

            String matched = null;
            int matchedLen = 1;
            for (int len = maxPossible; len >= 2; len--) {
                String candidate = new String(codePoints, i, len);
                if (cache.hskLexicon().containsKey(candidate) || cache.cedictWords().contains(candidate)) {
                    matched = candidate;
                    matchedLen = len;
                    break;
                }
            }

            if (matched == null) {
                matched = new String(codePoints, i, 1);
            }
            segments.add(new ReaderSegmentPlaceholder(matched).toRaw());
            i += matchedLen;
        }
        return segments;
    }

    /**
     * Builds rounded integer readability percentages summing to 100 when tokens are present.
     *
     * @param total total CJK word tokens
     * @param hsk1To3 count in HSK 1–3
     * @param hsk4To6 count in HSK 4–6
     * @param hsk7To9 count in HSK 7–9
     * @param nonHsk count outside HSK
     * @param countsByLevel map of per-level token counts
     * @param mastered count of mastered tokens
     * @param learning count of learning tokens
     * @param unseen count of unseen tokens
     * @return immutable {@link ReadabilitySummary}
     */
    private ReadabilitySummary buildReadabilitySummary(
            int total,
            int hsk1To3,
            int hsk4To6,
            int hsk7To9,
            int nonHsk,
            Map<Integer, Integer> countsByLevel,
            int mastered,
            int learning,
            int unseen) {
        if (total <= 0) {
            return new ReadabilitySummary(
                    0, 0, 0, 0, 0, 0, 0, 0, Map.copyOf(countsByLevel), 0, 0, 0);
        }
        int[] counts = {hsk1To3, hsk4To6, hsk7To9, nonHsk};
        int[] pcts = allocateRoundedPercentages(counts, total);
        return new ReadabilitySummary(
                hsk1To3,
                hsk4To6,
                hsk7To9,
                nonHsk,
                pcts[0],
                pcts[1],
                pcts[2],
                pcts[3],
                Map.copyOf(countsByLevel),
                mastered,
                learning,
                unseen);
    }

    /**
     * Allocates integer percentages using largest-remainder rounding so non-empty passages sum to 100.
     *
     * @param counts bucket counts
     * @param total sum of bucket counts
     * @return array of integer percentages summing to 100
     */
    private int[] allocateRoundedPercentages(int[] counts, int total) {
        int[] pcts = new int[counts.length];
        double[] remainders = new double[counts.length];
        int sum = 0;
        for (int i = 0; i < counts.length; i++) {
            double exact = (counts[i] * 100.0) / total;
            pcts[i] = (int) Math.floor(exact);
            remainders[i] = exact - pcts[i];
            sum += pcts[i];
        }
        int remaining = 100 - sum;
        while (remaining > 0) {
            int bestIdx = 0;
            for (int i = 1; i < remainders.length; i++) {
                if (remainders[i] > remainders[bestIdx]) {
                    bestIdx = i;
                }
            }
            pcts[bestIdx]++;
            remainders[bestIdx] = -1.0;
            remaining--;
        }
        return pcts;
    }

    /**
     * Checks whether a Unicode code point belongs to the Han (CJK) script.
     *
     * @param codePoint Unicode code point
     * @return {@code true} if Han script
     */
    private boolean isHanCodePoint(int codePoint) {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN;
    }

    /**
     * Cached in-memory snapshot of the HSK lexicon and CC-CEDICT word set.
     *
     * @param hskLexicon map of simplified HSK words to primary entry projections
     * @param cedictWords set of simplified CC-CEDICT words up to length 8
     */
    private record LexiconCache(Map<String, HskLexiconEntry> hskLexicon, Set<String> cedictWords) {
    }

    /**
     * Raw unhydrated segment produced during longest-match tokenization.
     *
     * @param text segment surface text
     * @param cjk whether the segment is a CJK word token
     */
    private record RawSegment(String text, boolean cjk) {
    }

    /**
     * Spots up to 8 bundled HSK 1–9 grammar notes matching the analyzed Chinese passage without
     * calling any external API or LLM.
     *
     * @param text normalized Chinese passage
     * @return deduplicated, ranked spotted grammar hits
     */
    private List<SpottedGrammarDto> spotGrammarPatterns(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<CompiledGrammarRule> rules = getOrLoadGrammarRules();
        if (rules.isEmpty()) {
            return List.of();
        }
        List<ScoredGrammarHit> hits = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();

        for (CompiledGrammarRule rule : rules) {
            String matchedCue = matchGrammarRule(text, rule);
            if (matchedCue != null) {
                int score = (rule.pairFirst() != null ? 100 : 0)
                        + matchedCue.length() * 10
                        + rule.hskLevel();
                hits.add(new ScoredGrammarHit(
                        score,
                        new SpottedGrammarDto(
                                rule.lessonId(),
                                rule.hskLevel(),
                                rule.lessonTitle(),
                                rule.title(),
                                rule.pattern(),
                                rule.explanation(),
                                matchedCue)));
            }
        }

        List<SpottedGrammarDto> deduped = new ArrayList<>();
        for (ScoredGrammarHit hit : hits.stream()
                .sorted(Comparator.comparingInt(ScoredGrammarHit::score).reversed())
                .toList()) {
            String titleKey = hit.dto().title().trim().toLowerCase(java.util.Locale.ROOT);
            if (seenKeys.add(titleKey)) {
                deduped.add(hit.dto());
                if (deduped.size() >= 8) {
                    break;
                }
            }
        }
        return deduped;
    }

    /**
     * Tests one compiled grammar rule against passage text.
     *
     * @param text normalized passage
     * @param rule compiled grammar rule
     * @return matched cue string or {@code null}
     */
    private String matchGrammarRule(String text, CompiledGrammarRule rule) {
        if (rule.pairFirst() != null && rule.pairSecond() != null) {
            int startIdx = text.indexOf(rule.pairFirst());
            while (startIdx >= 0) {
                int searchFrom = startIdx + rule.pairFirst().length();
                int endIdx = text.indexOf(rule.pairSecond(), searchFrom);
                if (endIdx >= 0 && (endIdx - searchFrom) <= 35) {
                    return rule.pairFirst() + "…" + rule.pairSecond();
                }
                startIdx = text.indexOf(rule.pairFirst(), searchFrom);
            }
        }
        for (String cue : rule.singleCues()) {
            if (text.contains(cue)) {
                return cue;
            }
        }
        return null;
    }

    /**
     * Returns cached compiled grammar rules, loading lazily from SQLite on first call.
     *
     * @return immutable list of compiled rules
     */
    private List<CompiledGrammarRule> getOrLoadGrammarRules() {
        List<CompiledGrammarRule> cached = grammarRulesCache;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (grammarRulesCache != null) {
                return grammarRulesCache;
            }
            List<LessonGrammarRow> rows = repository.loadAllLessonGrammarNotes();
            List<CompiledGrammarRule> compiled = new ArrayList<>();
            for (LessonGrammarRow row : rows) {
                if (row.grammarNotesJson().isBlank()) {
                    continue;
                }
                try {
                    List<Map<String, Object>> notes = TOKEN_MAPPER.readValue(
                            row.grammarNotesJson(), new TypeReference<>() {
                            });
                    if (notes == null) {
                        continue;
                    }
                    for (Map<String, Object> note : notes) {
                        CompiledGrammarRule rule = compileGrammarNote(row, note);
                        if (rule != null) {
                            compiled.add(rule);
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Skip malformed grammar JSON defensively.
                }
            }
            grammarRulesCache = List.copyOf(compiled);
            return grammarRulesCache;
        }
    }

    /**
     * Compiles a single lesson grammar note into paired correlative or multi-character CJK cues.
     *
     * @param row owning lesson projection
     * @param note raw grammar note map
     * @return compiled rule, or {@code null} when no high-signal CJK cues can be extracted
     */
    private CompiledGrammarRule compileGrammarNote(LessonGrammarRow row, Map<String, Object> note) {
        String title = String.valueOf(note.getOrDefault("title", "")).trim();
        String pattern = String.valueOf(note.getOrDefault("pattern", "")).trim();
        String explanation = String.valueOf(note.getOrDefault("explanation", "")).trim();
        if (title.isEmpty() || pattern.isEmpty()) {
            return null;
        }
        String combined = pattern + " " + title;
        String pairFirst = null;
        String pairSecond = null;
        for (List<String> pair : KNOWN_CORRELATIVES) {
            if (combined.contains(pair.get(0)) && combined.contains(pair.get(1))) {
                if (pair.get(0).equals(pair.get(1))) {
                    int first = combined.indexOf(pair.get(0));
                    if (first >= 0 && combined.indexOf(pair.get(1), first + pair.get(0).length()) >= 0) {
                        pairFirst = pair.get(0);
                        pairSecond = pair.get(1);
                        break;
                    }
                } else {
                    pairFirst = pair.get(0);
                    pairSecond = pair.get(1);
                    break;
                }
            }
        }

        Set<String> singleCues = new LinkedHashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[\\u4E00-\\u9FFF]{2,5}").matcher(pattern);
        while (m.find()) {
            String tok = m.group();
            if (!GRAMMAR_STOP_WORDS.contains(tok)
                    && (pairFirst == null || (!tok.equals(pairFirst) && !tok.equals(pairSecond)))) {
                singleCues.add(tok);
            }
        }
        if (singleCues.isEmpty() && pairFirst == null) {
            if (pattern.contains("比") && pattern.contains("A") && pattern.contains("B")) {
                singleCues.add("比");
            } else if (pattern.contains("离") && pattern.contains("A") && pattern.contains("B")) {
                singleCues.add("离");
            }
        }
        if (pairFirst == null && singleCues.isEmpty()) {
            return null;
        }
        return new CompiledGrammarRule(
                row.lessonId(),
                row.hskLevel(),
                row.lessonTitle(),
                title,
                pattern,
                explanation,
                pairFirst,
                pairSecond,
                List.copyOf(singleCues));
    }

    /**
     * Compiled offline grammar pattern rule extracted from bundled lessons.
     *
     * @param lessonId owning lesson primary key
     * @param hskLevel HSK level ({@code 1..7})
     * @param lessonTitle owning lesson title
     * @param title grammar topic title
     * @param pattern structural formula
     * @param explanation explanation text
     * @param pairFirst optional first correlative marker
     * @param pairSecond optional second correlative marker
     * @param singleCues multi-character CJK cue tokens
     */
    private record CompiledGrammarRule(
            long lessonId,
            int hskLevel,
            String lessonTitle,
            String title,
            String pattern,
            String explanation,
            String pairFirst,
            String pairSecond,
            List<String> singleCues) {
    }

    /**
     * Scored grammar hit used to rank matched patterns.
     *
     * @param score ranking weight
     * @param dto client-facing grammar hit DTO
     */
    private record ScoredGrammarHit(int score, SpottedGrammarDto dto) {
    }

    /**
     * Helper wrapper creating a CJK {@link RawSegment}.
     *
     * @param text matched CJK surface string
     */
    private record ReaderSegmentPlaceholder(String text) {

        /**
         * Converts this placeholder into a CJK {@link RawSegment}.
         *
         * @return CJK raw segment
         */
        private RawSegment toRaw() {
            return new RawSegment(text, true);
        }
    }
}
