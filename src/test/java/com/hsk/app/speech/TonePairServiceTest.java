package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.speech.SpeechModels.SandhiStatDto;
import com.hsk.app.speech.SpeechModels.SyllableEvaluationDto;
import com.hsk.app.speech.SpeechModels.TonePairCellDto;
import com.hsk.app.speech.SpeechModels.TonePairMatrixResponse;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class TonePairServiceTest {

    private SpeechRepository speechRepository;
    private ObjectMapper objectMapper;
    private TonePairService service;

    @BeforeEach
    void setUp() {
        speechRepository = mock(SpeechRepository.class);
        objectMapper = new ObjectMapper();
        service = new TonePairService(speechRepository, objectMapper);
    }

    @Test
    void aggregatesSixteenCellsSandhiStatsAndWeakestPair() throws Exception {
        String attempt1 = objectMapper.writeValueAsString(List.of(
                syl("你", "ni3", 3, 2, true),
                syl("好", "hao3", 3, 3, true)));
        String attempt2 = objectMapper.writeValueAsString(List.of(
                syl("不", "bu4", 4, 2, false),
                syl("要", "yao4", 4, 4, true)));
        String attempt3 = objectMapper.writeValueAsString(List.of(
                syl("一", "yi1", 1, 2, true),
                syl("定", "ding4", 4, 4, true)));
        String attempt4 = objectMapper.writeValueAsString(List.of(
                syl("一", "yi4", 4, 4, true),
                syl("起", "qi3", 3, 3, true)));

        when(speechRepository.findAllSyllableDetailsJson(2000)).thenReturn(List.of(
                attempt1, attempt2, attempt3, attempt4, "not-valid-json"));

        TonePairMatrixResponse matrix = service.getTonePairMatrix();
        assertEquals(4, matrix.totalAttemptsAnalyzed());
        assertEquals(4, matrix.totalPairSamples());
        assertEquals(16, matrix.cells().size());
        assertEquals("4+4", matrix.weakestPairCode());

        TonePairCellDto cell33 = matrix.cells().stream()
                .filter(c -> "3+3".equals(c.pairCode()))
                .findFirst()
                .orElseThrow();
        assertTrue(cell33.sandhiPair());
        assertEquals("2+3", cell33.spokenPairCode());
        assertEquals(1, cell33.sampleCount());
        assertEquals(1, cell33.passCount());
        assertEquals("strong", cell33.status());

        TonePairCellDto cell44 = matrix.cells().stream()
                .filter(c -> "4+4".equals(c.pairCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, cell44.sampleCount());
        assertEquals(0, cell44.passCount());
        assertEquals("weak", cell44.status());

        SandhiStatDto buStat = matrix.sandhiStats().stream()
                .filter(s -> "bu_sandhi".equals(s.ruleKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, buStat.sampleCount());
        assertEquals(0, buStat.passCount());

        SandhiStatDto yiT2Stat = matrix.sandhiStats().stream()
                .filter(s -> "yi_to_t2".equals(s.ruleKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, yiT2Stat.sampleCount());
        assertEquals(1, yiT2Stat.passCount());

        SandhiStatDto yiT4Stat = matrix.sandhiStats().stream()
                .filter(s -> "yi_to_t4".equals(s.ruleKey()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, yiT4Stat.sampleCount());
        assertEquals(1, yiT4Stat.passCount());
    }

    @Test
    void emptyHistoryProducesUntestedCellsAndNullWeakestPair() {
        when(speechRepository.findAllSyllableDetailsJson(2000)).thenReturn(List.of());
        TonePairMatrixResponse matrix = service.getTonePairMatrix();
        assertEquals(16, matrix.cells().size());
        assertNull(matrix.weakestPairCode());
        assertTrue(matrix.cells().stream().allMatch(c -> "untested".equals(c.status())));
    }

    private static SyllableEvaluationDto syl(
            String ch, String syl, int expectedTone, int spokenTone, boolean toneCorrect) {
        return new SyllableEvaluationDto(
                ch, syl, expectedTone, spokenTone, syl, spokenTone,
                true, true, toneCorrect, toneCorrect ? 1.0 : 0.5,
                "", "", List.of(), List.of(), "none");
    }
}
