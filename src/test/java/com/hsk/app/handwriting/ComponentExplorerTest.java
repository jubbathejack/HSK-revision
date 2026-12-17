package com.hsk.app.handwriting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentCharacterDto;
import com.hsk.app.handwriting.HandwritingModels.ComponentLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.ConfusableItemDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableLookupResponse;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ComponentExplorerTest {

    private HandwritingRepository repository;
    private HandwritingService service;

    @BeforeEach
    void setUp() {
        repository = mock(HandwritingRepository.class);
        service = new HandwritingService(repository, new StrictStrokeMatcher());
    }

    @Test
    void extractIdsComponentsSkipsOperatorsAndDeduplicates() {
        List<String> parts = HandwritingService.extractIdsComponents("⿲辛讠辛", "讠");
        assertEquals(List.of("辛", "讠"), parts);

        List<String> unknown = HandwritingService.extractIdsComponents("⿱？乚", "己");
        assertEquals(List.of("乚", "己"), unknown);
    }

    @Test
    void lookupComponentGroupsCharactersByHskLevel() {
        when(repository.findCharactersByComponent("青", 0)).thenReturn(List.of(
                new ComponentCharacterDto("请", 1, 10, "qǐng", "讠", "⿰讠青", 10L, "please"),
                new ComponentCharacterDto("晴", 2, 12, "qíng", "日", "⿰日青", 20L, "sunny"),
                new ComponentCharacterDto("静", 5, 14, "jìng", "青", "⿰青争", 50L, "quiet"),
                new ComponentCharacterDto("倩", null, 10, "qiàn", "亻", "⿰亻青", null, "")));

        ComponentLookupResponse res = service.lookupComponent("青", 0);
        assertEquals("青", res.component());
        assertEquals(4, res.totalCharacters());
        assertEquals(4, res.groups().size());
        assertEquals(1, res.groups().get(0).hskLevel());
        assertEquals("请", res.groups().get(0).characters().get(0).character());
        assertEquals(null, res.groups().get(3).hskLevel());
    }

    @Test
    void findConfusablesRanksCuratedAndComponentMatchesWithHomophones() {
        when(repository.findCharacter("已")).thenReturn(Optional.of(new CharacterPracticeDto(
                "已", 1, 3, "己", "？", List.of("yǐ"), List.of(), List.of(), null)));
        when(repository.findCharactersByCharList(anyCollection())).thenReturn(List.of(
                new ComponentCharacterDto("己", 1, 3, "jǐ", "己", "⿱？乚", 11L, "self"),
                new ComponentCharacterDto("巳", null, 3, "sì", "巳", "⿻乚？", null, "")));
        when(repository.findCharactersByComponentsOrRadical(eq("已"), eq("己"), eq(List.of("己")), anyInt()))
                .thenReturn(List.of());
        when(repository.findCharacterHomophones("已", List.of("yǐ"), 8)).thenReturn(List.of(
                new ConfusableItemDto("以", 12L, 1, "yǐ", "using", 4, "人", "⿰？人", "Same pinyin & tone")));

        ConfusableLookupResponse res = service.findConfusables("已").orElseThrow();
        assertEquals("已", res.character());
        assertTrue(res.visuallySimilar().stream().anyMatch(i -> "己".equals(i.character())
                && "Classic visual pair".equals(i.reason())));
        assertEquals("以", res.homophones().get(0).character());
    }
}
