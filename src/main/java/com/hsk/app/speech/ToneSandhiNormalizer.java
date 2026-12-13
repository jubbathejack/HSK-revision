package com.hsk.app.speech;

import com.hsk.app.dataprep.PinyinNormalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Applies standard Mandarin tone sandhi rules (third-tone chains, {@code 一}, and {@code 不}) to
 * produce natural spoken tone targets alongside canonical citation tones.
 */
public final class ToneSandhiNormalizer {

    /**
     * Prevents instantiation of utility class.
     */
    private ToneSandhiNormalizer() {
        // Utility class.
    }

    /**
     * Computes sandhi-adjusted spoken tone targets for an expected Chinese phrase and its
     * canonical pinyin.
     *
     * @param expectedText expected Simplified Chinese text
     * @param canonicalPinyin canonical tone-marked or tone-numbered pinyin
     * @return ordered list of syllables with canonical and spoken tone targets
     */
    public static List<SandhiSyllable> normalize(String expectedText, String canonicalPinyin) {
        List<String> hanziChars = extractHanziCharacters(expectedText);
        String numbered = PinyinNormalizer.toNumberedPinyin(canonicalPinyin);
        String[] rawTokens = numbered.isBlank() ? new String[0] : numbered.split("\\s+");

        List<String> syllables = expandErhuaTokens(rawTokens, hanziChars.size());
        int count = syllables.size();
        if (count == 0) {
            return List.of();
        }

        String[] chars = new String[count];
        String[] bases = new String[count];
        int[] canonicalTones = new int[count];
        int[] spokenTones = new int[count];
        String[] notes = new String[count];

        for (int i = 0; i < count; i++) {
            chars[i] = i < hanziChars.size() ? hanziChars.get(i) : "";
            String token = syllables.get(i).toLowerCase(Locale.ROOT);
            int tone = extractTone(token);
            bases[i] = token.replaceAll("[1-5]$", "");
            canonicalTones[i] = tone;
            spokenTones[i] = tone;
            notes[i] = "";
        }

        // Pass 1: 不 (bu4 -> bu2 before Tone 4) and 一 (yi1 -> yi2 before Tone 4, yi4 before Tone 1/2/3)
        for (int i = 0; i < count - 1; i++) {
            String ch = chars[i];
            int nextTone = canonicalTones[i + 1];

            if ("不".equals(ch) && "bu".equals(bases[i]) && canonicalTones[i] == 4 && nextTone == 4) {
                spokenTones[i] = 2;
                notes[i] = "Tone sandhi: 不 (bù) changes to Tone 2 (bú) before a 4th tone.";
            } else if ("一".equals(ch) && "yi".equals(bases[i]) && canonicalTones[i] == 1) {
                boolean afterOrdinalPrefix = i > 0 && "第".equals(chars[i - 1]);
                if (!afterOrdinalPrefix && nextTone == 4) {
                    spokenTones[i] = 2;
                    notes[i] = "Tone sandhi: 一 (yī) changes to Tone 2 (yí) before a 4th tone.";
                } else if (!afterOrdinalPrefix && nextTone >= 1 && nextTone <= 3) {
                    spokenTones[i] = 4;
                    notes[i] = "Tone sandhi: 一 (yī) changes to Tone 4 (yì) before a 1st/2nd/3rd tone.";
                }
            }
        }

        // Pass 2: Third-tone sandhi (3 + 3 -> 2 + 3, iterating left-to-right across chains)
        for (int i = 0; i < count - 1; i++) {
            if (spokenTones[i] == 3 && spokenTones[i + 1] == 3) {
                spokenTones[i] = 2;
                notes[i] = "Tone sandhi: 3rd tone changes to 2nd tone before another 3rd tone.";
            }
        }

        List<SandhiSyllable> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String canonicalSyl = canonicalTones[i] == 5 ? bases[i] : bases[i] + canonicalTones[i];
            String spokenSyl = spokenTones[i] == 5 ? bases[i] : bases[i] + spokenTones[i];
            result.add(new SandhiSyllable(
                    chars[i],
                    bases[i],
                    canonicalSyl,
                    spokenSyl,
                    canonicalTones[i],
                    spokenTones[i],
                    notes[i]));
        }
        return List.copyOf(result);
    }

    /**
     * Formats a list of {@link SandhiSyllable} items as space-separated tone-marked pinyin
     * reflecting the spoken sandhi targets.
     *
     * @param syllables normalized sandhi syllables
     * @return tone-marked spoken pinyin string
     */
    public static String toSpokenToneMarkedPinyin(List<SandhiSyllable> syllables) {
        if (syllables == null || syllables.isEmpty()) {
            return "";
        }
        List<String> numbered = new ArrayList<>(syllables.size());
        for (SandhiSyllable s : syllables) {
            numbered.add(s.spokenNumbered());
        }
        return PinyinNormalizer.toToneMarkedPinyin(String.join(" ", numbered));
    }

    /**
     * Extracts individual CJK Hanzi characters in order from Chinese text, skipping punctuation.
     *
     * @param text Chinese text
     * @return list of single UTF-8 Hanzi strings
     */
    public static List<String> extractHanziCharacters(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> chars = new ArrayList<>();
        text.codePoints().forEach(cp -> {
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                chars.add(new String(Character.toChars(cp)));
            }
        });
        return chars;
    }

    /**
     * Extracts the tone digit ({@code 1..4}) from a numbered syllable, returning {@code 5} for
     * neutral tone when no digit is present.
     *
     * @param numberedSyllable lowercase tone-numbered syllable
     * @return tone number {@code 1..5}
     */
    public static int extractTone(String numberedSyllable) {
        if (numberedSyllable == null || numberedSyllable.isEmpty()) {
            return 5;
        }
        char last = numberedSyllable.charAt(numberedSyllable.length() - 1);
        if (last >= '1' && last <= '5') {
            return last - '0';
        }
        return 5;
    }

    /**
     * Splits merged erhua pinyin tokens (e.g. {@code huir4} -> {@code hui4 er5}) when the Hanzi
     * string contains the corresponding {@code 儿} character.
     *
     * @param rawTokens raw numbered pinyin tokens
     * @param hanziCount count of CJK characters in expected text
     * @return expanded syllable list
     */
    private static List<String> expandErhuaTokens(String[] rawTokens, int hanziCount) {
        List<String> out = new ArrayList<>(rawTokens.length);
        for (String tok : rawTokens) {
            if (tok.isEmpty()) {
                continue;
            }
            if (out.size() + rawTokens.length <= hanziCount
                    && tok.length() > 3
                    && tok.charAt(tok.length() - 2) == 'r'
                    && Character.isDigit(tok.charAt(tok.length() - 1))) {
                String base = tok.substring(0, tok.length() - 2) + tok.charAt(tok.length() - 1);
                out.add(base);
                out.add("er");
            } else {
                out.add(tok);
            }
        }
        return out;
    }

    /**
     * Canonical and sandhi-adjusted target metadata for one Mandarin syllable.
     *
     * @param character single Chinese character, or empty if unmapped
     * @param baseSyllable toneless pinyin letters (with {@code v} for {@code ü})
     * @param canonicalNumbered canonical tone-numbered syllable
     * @param spokenNumbered sandhi-adjusted spoken tone-numbered syllable
     * @param canonicalTone canonical citation tone ({@code 1..5})
     * @param spokenTone sandhi-adjusted spoken tone ({@code 1..5})
     * @param sandhiNote human-readable explanation if tone sandhi applies, else empty
     */
    public record SandhiSyllable(
            String character,
            String baseSyllable,
            String canonicalNumbered,
            String spokenNumbered,
            int canonicalTone,
            int spokenTone,
            String sandhiNote) {
    }
}
