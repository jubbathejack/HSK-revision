package com.hsk.app.reader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.reader.ReaderModels.AnalyzeTextResponse;
import com.hsk.app.reader.ReaderModels.ReadabilitySummary;
import com.hsk.app.reader.ReaderModels.ReaderTokenDto;
import com.hsk.app.reader.ReaderRepository.CedictGloss;
import com.hsk.app.reader.ReaderRepository.HskLexiconEntry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReaderServiceTest {

    private ReaderRepository repository;
    private ReaderService service;

    @BeforeEach
    void setUp() {
        repository = mock(ReaderRepository.class);
        when(repository.loadHskLexicon()).thenReturn(Map.of(
                "今天", new HskLexiconEntry(1L, "今天", 1, "jīn tiān", "today"),
                "天气", new HskLexiconEntry(2L, "天气", 1, "tiān qì", "weather"),
                "人工智能", new HskLexiconEntry(3L, "人工智能", 5, "rén gōng zhì néng", "artificial intelligence"),
                "哲学", new HskLexiconEntry(4L, "哲学", 7, "zhé xué", "philosophy")));
        when(repository.loadCedictWordSet()).thenReturn(Set.of("绿茶", "人工智能"));
        when(repository.findSrsStatusBatch(anyCollection())).thenReturn(Map.of(
                1L, "mastered",
                3L, "learning"));
        when(repository.findCedictLookupBatch(anyCollection())).thenReturn(Map.of(
                "绿茶", new CedictGloss("lǜ chá", "green tea")));
        when(repository.findCharPinyinBatch(anyCollection())).thenReturn(Map.of(
                "喝", "hē"));

        service = new ReaderService(repository);
    }

    @Test
    void segmentsLongestMatchesPreservesNewlinesAndComputesReadability() {
        String passage = "今天天气很好！\n喝绿茶，聊人工智能与哲学。";
        AnalyzeTextResponse res = service.analyze(passage);

        List<String> cjkTexts = res.tokens().stream()
                .filter(ReaderTokenDto::cjk)
                .map(ReaderTokenDto::text)
                .toList();

        assertTrue(cjkTexts.containsAll(List.of("今天", "天气", "喝", "绿茶", "人工智能", "哲学")));
        assertTrue(res.tokens().stream().anyMatch(t -> !t.cjk() && "\n".equals(t.text())));
        assertTrue(res.tokens().stream().anyMatch(t -> !t.cjk() && "！".equals(t.text())));

        ReaderTokenDto todayToken = res.tokens().stream()
                .filter(t -> "今天".equals(t.text()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, todayToken.hskLevel());
        assertEquals("mastered", todayToken.srsStatus());
        assertEquals(1L, todayToken.entryId());

        ReaderTokenDto greenTea = res.tokens().stream()
                .filter(t -> "绿茶".equals(t.text()))
                .findFirst()
                .orElseThrow();
        assertNull(greenTea.hskLevel());
        assertEquals("lǜ chá", greenTea.primaryPinyin());
        assertEquals("green tea", greenTea.primaryDefinition());

        ReaderTokenDto drinkChar = res.tokens().stream()
                .filter(t -> "喝".equals(t.text()))
                .findFirst()
                .orElseThrow();
        assertEquals("hē", drinkChar.primaryPinyin());
        assertEquals("unseen", drinkChar.srsStatus());

        ReadabilitySummary summary = res.readability();
        assertEquals(2, summary.hsk1To3Count());
        assertEquals(1, summary.hsk4To6Count());
        assertEquals(1, summary.hsk7To9Count());
        assertTrue(summary.nonHskCount() >= 2);
        assertEquals(
                100,
                summary.hsk1To3Pct() + summary.hsk4To6Pct() + summary.hsk7To9Pct() + summary.nonHskPct());
        assertEquals(1, summary.masteredCount());
        assertEquals(1, summary.learningCount());
        assertFalse(res.characterCount() == 0);
    }
}
