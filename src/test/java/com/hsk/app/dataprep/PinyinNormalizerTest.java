package com.hsk.app.dataprep;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PinyinNormalizerTest {

    @Test
    void repairsKnownPdfSpacingTyposAndConvertsFormats() {
        List<String> repairs = new ArrayList<>();
        String fixed = PinyinNormalizer.repairPdfPinyin("fàng uǎn", repairs, "饭馆");
        assertEquals("fàn guǎn", fixed);
        assertEquals(1, repairs.size());
        assertEquals("fan4 guan3", PinyinNormalizer.toNumberedPinyin(fixed));
        assertEquals("ni3 hao3", PinyinNormalizer.toNumberedPinyin("ni3 hao3"));
        assertEquals("shei2", PinyinNormalizer.toNumberedPinyin("shei2？"));
        assertEquals("fanguan", PinyinNormalizer.toPlainPinyin(fixed));
        assertEquals("fàn guǎn", PinyinNormalizer.toToneMarkedPinyin("fan4 guan3"));
        assertTrue(PinyinNormalizer.areSyllablesValid(fixed));
        assertTrue(PinyinNormalizer.areSyllablesValid("dà xué"));
    }
}
