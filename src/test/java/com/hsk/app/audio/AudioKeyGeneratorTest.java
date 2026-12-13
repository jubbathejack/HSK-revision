package com.hsk.app.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class AudioKeyGeneratorTest {

    private static final Pattern VALID_KEY = Pattern.compile("^[a-z0-9_-]{8,64}$");

    @Test
    void generatesDeterministicKeysMatchingOfflineBuilder() {
        String haiKey = AudioKeyGenerator.forReading("还", "hai2");
        String huanKey = AudioKeyGenerator.forReading("还", "huan2");

        assertEquals("rd_43f595e23cb9fded", haiKey);
        assertEquals("rd_d947ab02939e3034", huanKey);
        assertNotEquals(haiKey, huanKey);

        assertEquals(haiKey, AudioKeyGenerator.forReading("  还 ", "  HAI2  "));
        assertTrue(VALID_KEY.matcher(haiKey).matches());

        String phraseKey = AudioKeyGenerator.forPhrase("我爱你。");
        assertTrue(phraseKey.startsWith("ph_"));
        assertTrue(VALID_KEY.matcher(phraseKey).matches());
        assertEquals(phraseKey, AudioKeyGenerator.forPhrase("  我爱你。 "));

        String grammarKey = AudioKeyGenerator.forGrammarExample("你好！");
        assertTrue(grammarKey.startsWith("gr_"));
        assertTrue(VALID_KEY.matcher(grammarKey).matches());
        assertNotEquals(AudioKeyGenerator.forPhrase("你好！"), grammarKey);
    }
}
