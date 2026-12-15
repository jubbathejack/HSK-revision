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

        // Tone-marked syllabic n (嗯 -> ǹg), split lüe/nüe, split -ng <vowel>, and stray CJK cleanup
        assertEquals("ng4", PinyinNormalizer.toNumberedPinyin("ǹg"));
        assertTrue(PinyinNormalizer.areSyllablesValid("ǹg"));

        assertEquals("cè lüè", PinyinNormalizer.repairPdfPinyin("cè lü è", repairs, "策略"));
        assertEquals("nüè dài", PinyinNormalizer.repairPdfPinyin("nü è dài", repairs, "虐待"));
        assertEquals("jūn guān", PinyinNormalizer.repairPdfPinyin("jūng uān", repairs, "军官"));
        assertEquals("jùn gōng", PinyinNormalizer.repairPdfPinyin("jùng ōng", repairs, "竣工"));
        assertEquals("zūn guì", PinyinNormalizer.repairPdfPinyin("zūng uì", repairs, "尊贵"));
        assertEquals("gāo líng", PinyinNormalizer.repairPdfPinyin("gāolíng 名、", repairs, "高龄"));
        assertEquals("gǎn ēn", PinyinNormalizer.repairPdfPinyin("gǎ nēn", repairs, "感恩"));
        assertEquals("yán gé", PinyinNormalizer.repairPdfPinyin("yáng é", repairs, "严格"));
        assertTrue(PinyinNormalizer.areSyllablesValid("cè lüè"));
        assertTrue(PinyinNormalizer.areSyllablesValid("nüè dài"));
        assertTrue(PinyinNormalizer.areSyllablesValid("jūn guān"));
        assertTrue(PinyinNormalizer.areSyllablesValid("jùn gōng"));
        assertTrue(PinyinNormalizer.areSyllablesValid("zūn guì"));
    }
}
