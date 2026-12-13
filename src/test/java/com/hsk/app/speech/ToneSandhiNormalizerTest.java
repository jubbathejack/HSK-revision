package com.hsk.app.speech;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.hsk.app.speech.ToneSandhiNormalizer.SandhiSyllable;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToneSandhiNormalizerTest {

    @Test
    void appliesThirdToneSandhiChains() {
        List<SandhiSyllable> niHao = ToneSandhiNormalizer.normalize("你好", "nǐ hǎo");
        assertEquals(2, niHao.size());
        assertEquals(3, niHao.get(0).canonicalTone());
        assertEquals(2, niHao.get(0).spokenTone());
        assertEquals(3, niHao.get(1).spokenTone());
        assertFalse(niHao.get(0).sandhiNote().isBlank());
        assertEquals("ní hǎo", ToneSandhiNormalizer.toSpokenToneMarkedPinyin(niHao));

        List<SandhiSyllable> woHenHao = ToneSandhiNormalizer.normalize("我很好", "wǒ hěn hǎo");
        assertEquals(2, woHenHao.get(0).spokenTone());
        assertEquals(2, woHenHao.get(1).spokenTone());
        assertEquals(3, woHenHao.get(2).spokenTone());
    }

    @Test
    void appliesBuAndYiSandhiRulesAndPreservesOrdinals() {
        List<SandhiSyllable> buShi = ToneSandhiNormalizer.normalize("不是", "bù shì");
        assertEquals(2, buShi.get(0).spokenTone());
        assertEquals(4, buShi.get(1).spokenTone());

        List<SandhiSyllable> yiGe = ToneSandhiNormalizer.normalize("一个", "yī gè");
        assertEquals(2, yiGe.get(0).spokenTone());

        List<SandhiSyllable> yiTian = ToneSandhiNormalizer.normalize("一天", "yī tiān");
        assertEquals(4, yiTian.get(0).spokenTone());

        List<SandhiSyllable> diYi = ToneSandhiNormalizer.normalize("第一", "dì yī");
        assertEquals(1, diYi.get(1).spokenTone());

        List<SandhiSyllable> standaloneYi = ToneSandhiNormalizer.normalize("一", "yī");
        assertEquals(1, standaloneYi.get(0).spokenTone());
    }
}
