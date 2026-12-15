package com.hsk.app.dataprep;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Utility for normalizing, validating, and converting Mandarin pinyin across tone-marked,
 * tone-numbered, and plain searchable forms.
 */
public final class PinyinNormalizer {

    /**
     * Pattern matching one tone-numbered pinyin syllable such as {@code ni3}, {@code nv3}, or {@code er2}.
     */
    private static final Pattern NUMBERED_SYLLABLE = Pattern.compile("^([a-zü]+)([1-5])?$");

    /**
     * Pattern matching common tone-marked vowel characters mapped to base vowel and tone number.
     */
    private static final Map<Character, ToneReplacement> TONE_CHAR_MAP = buildToneCharMap();

    /**
     * Pattern matching stray CJK characters and Chinese punctuation accidentally placed in PDF pinyin cells.
     */
    private static final Pattern STRAY_CJK_NOISE = Pattern.compile("[\\p{IsHan}、，。；：]+");

    /**
     * Known syllable-boundary spacing typos present in the source HSK 3.0 PDFs mapped to corrected pinyin.
     */
    private static final Map<String, String> KNOWN_PDF_TYPOS = Map.ofEntries(
            Map.entry("fàng uǎn", "fàn guǎn"),
            Map.entry("bàng ōng shì", "bàn gōng shì"),
            Map.entry("bīng uǎn", "bīn guǎn"),
            Map.entry("dàng āo", "dàn gāo"),
            Map.entry("náng uò", "nán guò"),
            Map.entry("shēng āo", "shēn gāo"),
            Map.entry("gāolíng", "gāo líng"),
            Map.entry("gǎ nēn", "gǎn ēn"),
            Map.entry("yáng é", "yán gé"),
            Map.entry("mǐng ǎn", "mǐn gǎn"),
            Map.entry("zhuǎng ào", "zhuǎn gào"),
            Map.entry("gāng à", "gān gà"),
            Map.entry("jiàng é", "jiàn gé"),
            Map.entry("míng ē", "mín gē"),
            Map.entry("biàng é", "biàn gé"),
            Map.entry("biàng ēng", "biàn gēng"),
            Map.entry("dāng e", "dān ge"),
            Map.entry("fǎng ǎn", "fǎn gǎn"),
            Map.entry("fēng ē", "fēn gē"),
            Map.entry("gāng ē", "gān gē"),
            Map.entry("guāng ǎn", "guān gǎn"),
            Map.entry("guàng ài", "guàn gài"),
            Map.entry("háng ài", "hán gài"),
            Map.entry("láng ān", "lán gān"),
            Map.entry("quàng ào", "quàn gào"),
            Map.entry("réng é", "rén gé"),
            Map.entry("shuǐ zhǎng chuáng āo", "shuǐ zhǎng chuán gāo"),
            Map.entry("xīng ān qíng yuàn", "xīn gān qíng yuàn"),
            Map.entry("xuāng ào", "xuān gào"),
            Map.entry("yǎng ài", "yǎn gài"),
            Map.entry("yuáng ào", "yuán gào")
    );

    /**
     * Valid Mandarin initials used when verifying syllable segmentation.
     */
    private static final Set<String> VALID_INITIALS = Set.of(
            "", "b", "p", "m", "f", "d", "t", "n", "l",
            "g", "k", "h", "j", "q", "x",
            "zh", "ch", "sh", "r", "z", "c", "s", "y", "w"
    );

    /**
     * Valid Mandarin finals (with {@code v} representing {@code ü}) permitted after an initial consonant.
     */
    private static final Set<String> VALID_FINALS = Set.of(
            "a", "o", "e", "i", "u", "v", "er",
            "ai", "ei", "ao", "ou", "ia", "ie", "ua", "uo", "ue", "ve",
            "iao", "iou", "iu", "uai", "uei", "ui",
            "an", "en", "in", "un", "vn", "ian", "uan", "van",
            "ang", "eng", "ing", "ong", "iang", "uang", "ueng", "iong",
            "m", "n", "ng", "r"
    );

    /**
     * Valid Mandarin zero-initial syllables permitted without a preceding initial consonant.
     */
    private static final Set<String> STANDALONE_FINALS = Set.of(
            "a", "o", "e", "er", "ai", "ei", "ao", "ou", "an", "en", "ang", "eng", "m", "n", "ng", "r"
    );

    /**
     * Prevents instantiation of utility class.
     */
    private PinyinNormalizer() {
        // Utility class.
    }

    /**
     * Normalizes raw PDF pinyin text, removing stray CJK artifacts and repairing known or structurally
     * invalid syllable-boundary spacing errors.
     *
     * @param rawPinyin raw pinyin string extracted from a PDF cell
     * @param corrections list populated with an audit note whenever a typo is repaired
     * @param word the associated Chinese word for audit logging
     * @return normalized tone-marked pinyin string
     */
    public static String repairPdfPinyin(String rawPinyin, List<String> corrections, String word) {
        String cleaned = rawPinyin == null ? "" : STRAY_CJK_NOISE.matcher(rawPinyin).replaceAll(" ");
        String trimmed = Normalizer.normalize(cleaned.trim().replaceAll("\\s+", " "), Normalizer.Form.NFC);
        if (trimmed.isEmpty()) {
            return trimmed;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : KNOWN_PDF_TYPOS.entrySet()) {
            if (lower.equals(entry.getKey())) {
                String fixed = entry.getValue();
                if (corrections != null) {
                    corrections.add(word + ": '" + rawPinyin.trim() + "' -> '" + fixed + "'");
                }
                return fixed;
            }
        }

        String algorithmicallyRepaired = repairSplitSyllables(trimmed);
        if (!algorithmicallyRepaired.equals(rawPinyin == null ? "" : rawPinyin.trim().replaceAll("\\s+", " "))) {
            if (corrections != null) {
                corrections.add(word + ": '" + rawPinyin.trim() + "' -> '" + algorithmicallyRepaired + "'");
            }
        }
        return algorithmicallyRepaired;
    }

    /**
     * Repairs deterministic PDF syllable-splitting artifacts across adjacent pinyin tokens, including
     * split {@code lü e} / {@code nü e} pairs and split {@code -ng <invalid vowel-initial>} boundaries.
     *
     * @param normalizedPinyin whitespace-normalized NFC pinyin string
     * @return repaired pinyin string
     */
    private static String repairSplitSyllables(String normalizedPinyin) {
        String[] rawTokens = normalizedPinyin.split(" ");
        if (rawTokens.length < 2) {
            return normalizedPinyin;
        }
        List<String> out = new ArrayList<>(rawTokens.length);
        int i = 0;
        while (i < rawTokens.length) {
            String cur = rawTokens[i];
            if (i + 1 < rawTokens.length) {
                String next = rawTokens[i + 1];
                String curLower = cur.toLowerCase(Locale.ROOT);
                String nextLower = next.toLowerCase(Locale.ROOT);
                if (("lü".equals(curLower) || "nü".equals(curLower))
                        && ("e".equals(nextLower) || "ē".equals(nextLower) || "é".equals(nextLower)
                                || "ě".equals(nextLower) || "è".equals(nextLower))) {
                    out.add(cur + next);
                    i += 2;
                    continue;
                }
                if (curLower.endsWith("ng") && curLower.length() >= 4
                        && !isTokenValid(next)
                        && isTokenValid("g" + next)) {
                    out.add(cur.substring(0, cur.length() - 1));
                    out.add("g" + next);
                    i += 2;
                    continue;
                }
            }
            out.add(cur);
            i++;
        }
        return String.join(" ", out);
    }

    /**
     * Checks whether a single pinyin token (tone-marked or numbered) is structurally valid.
     *
     * @param token single pinyin token
     * @return {@code true} if valid
     */
    private static boolean isTokenValid(String token) {
        String numbered = convertSyllableToNumbered(token);
        if (numbered.isEmpty()) {
            return false;
        }
        return isSingleSyllableValid(numbered.replaceAll("[1-5]$", ""));
    }

    /**
     * Converts tone-marked pinyin (e.g. {@code "nǐ hǎo"} or {@code "lǜ chá"}) into tone-numbered pinyin
     * (e.g. {@code "ni3 hao3"} or {@code "lv4 cha2"}).
     *
     * @param tonePinyin tone-marked pinyin string
     * @return space-separated tone-numbered pinyin string in lowercase
     */
    public static String toNumberedPinyin(String tonePinyin) {
        if (tonePinyin == null || tonePinyin.isBlank()) {
            return "";
        }
        String normalized = Normalizer.normalize(tonePinyin.trim(), Normalizer.Form.NFC);
        String[] parts = normalized.split("[\\s/]+");
        List<String> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            out.add(convertSyllableToNumbered(part));
        }
        return String.join(" ", out);
    }

    /**
     * Converts tone-marked or tone-numbered pinyin into plain lowercase ASCII letters without tones
     * (e.g. {@code "nǐ hǎo"} becomes {@code "nihao"}, {@code "lǜ"} becomes {@code "lv"}).
     *
     * @param pinyin input pinyin string
     * @return plain searchable pinyin string without spaces or tone digits
     */
    public static String toPlainPinyin(String pinyin) {
        String numbered = toNumberedPinyin(pinyin);
        return numbered.replaceAll("[1-5\\s]", "");
    }

    /**
     * Converts tone-numbered CC-CEDICT pinyin (e.g. {@code "ni3 hao3"} or {@code "lu:4 cha2"})
     * into Unicode tone-marked pinyin (e.g. {@code "nǐ hǎo"} or {@code "lǜ chá"}).
     *
     * @param numberedPinyin space-separated tone-numbered pinyin
     * @return tone-marked pinyin string
     */
    public static String toToneMarkedPinyin(String numberedPinyin) {
        if (numberedPinyin == null || numberedPinyin.isBlank()) {
            return "";
        }
        String prepared = numberedPinyin.trim().replace("u:", "v").replace("U:", "V");
        String[] tokens = prepared.split("\\s+");
        List<String> out = new ArrayList<>(tokens.length);
        for (String token : tokens) {
            out.add(convertNumberedTokenToToneMarked(token));
        }
        return String.join(" ", out);
    }

    /**
     * Checks whether every space-delimited syllable in a tone-marked pinyin string conforms to
     * standard Mandarin syllable structure.
     *
     * @param tonePinyin tone-marked pinyin string
     * @return {@code true} if all syllables appear structurally valid
     */
    public static boolean areSyllablesValid(String tonePinyin) {
        String numbered = toNumberedPinyin(tonePinyin);
        if (numbered.isEmpty()) {
            return false;
        }
        for (String token : numbered.split("\\s+")) {
            String base = token.replaceAll("[1-5]$", "");
            if (!isSingleSyllableValid(base)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Converts one tone-marked syllable token to tone-numbered form.
     *
     * @param token single pinyin syllable possibly containing tone diacritics
     * @return lowercase tone-numbered syllable
     */
    private static String convertSyllableToNumbered(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        int tone = 5;
        int explicitDigitTone = 5;
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            ToneReplacement rep = TONE_CHAR_MAP.get(ch);
            if (rep != null) {
                sb.append(rep.baseChar());
                if (rep.tone() != 5) {
                    tone = rep.tone();
                }
            } else if (ch == 'ü') {
                sb.append('v');
            } else if (!sb.isEmpty() && ch >= '1' && ch <= '5') {
                explicitDigitTone = ch - '0';
            } else if (Character.isLetter(ch)) {
                sb.append(ch);
            }
        }
        if (sb.isEmpty()) {
            return "";
        }
        if (tone == 5 && explicitDigitTone >= 1 && explicitDigitTone <= 5) {
            tone = explicitDigitTone;
        }
        if (tone >= 1 && tone <= 4) {
            sb.append(tone);
        }
        return sb.toString();
    }

    /**
     * Converts a single tone-numbered token such as {@code "hao3"} into {@code "hǎo"}.
     *
     * @param token tone-numbered pinyin token
     * @return tone-marked token
     */
    private static String convertNumberedTokenToToneMarked(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        Matcher m = NUMBERED_SYLLABLE.matcher(lower.replace('v', 'ü'));
        if (!m.matches()) {
            return token;
        }
        String letters = m.group(1);
        int tone = m.group(2) == null ? 5 : Integer.parseInt(m.group(2));
        if (tone == 5 || tone < 1 || tone > 4) {
            return letters;
        }
        int targetIndex = findToneVowelIndex(letters);
        if (targetIndex < 0) {
            return letters;
        }
        char baseVowel = letters.charAt(targetIndex);
        char markedVowel = applyTone(baseVowel, tone);
        return letters.substring(0, targetIndex) + markedVowel + letters.substring(targetIndex + 1);
    }

    /**
     * Determines the vowel index within a pinyin syllable where the tone mark should be placed
     * following standard Mandarin orthography rules.
     *
     * @param syllable lowercase letters of one pinyin syllable
     * @return zero-based index of the vowel to mark, or {@code -1} if none found
     */
    private static int findToneVowelIndex(String syllable) {
        int aIdx = syllable.indexOf('a');
        if (aIdx >= 0) {
            return aIdx;
        }
        int eIdx = syllable.indexOf('e');
        if (eIdx >= 0) {
            return eIdx;
        }
        int ouIdx = syllable.indexOf("ou");
        if (ouIdx >= 0) {
            return ouIdx;
        }
        for (int i = syllable.length() - 1; i >= 0; i--) {
            char ch = syllable.charAt(i);
            if ("iouü".indexOf(ch) >= 0) {
                return i;
            }
        }
        int nIdx = syllable.indexOf('n');
        if (nIdx >= 0) {
            return nIdx;
        }
        return syllable.indexOf('m');
    }

    /**
     * Applies a tone diacritic (1–4) to a base Mandarin vowel or syllabic nasal ({@code n}, {@code m}).
     *
     * @param vowel base vowel ({@code a, e, i, o, u, ü}) or nasal ({@code n, m})
     * @param tone tone number (1–4)
     * @return Unicode tone-marked vowel character
     */
    private static char applyTone(char vowel, int tone) {
        String marks = switch (vowel) {
            case 'a' -> "āáǎà";
            case 'e' -> "ēéěè";
            case 'i' -> "īíǐì";
            case 'o' -> "ōóǒò";
            case 'u' -> "ūúǔù";
            case 'ü' -> "ǖǘǚǜ";
            case 'n' -> "nńňǹ";
            case 'm' -> "mḿmm";
            default -> null;
        };
        if (marks == null) {
            return vowel;
        }
        return marks.charAt(tone - 1);
    }

    /**
     * Validates a single toneless pinyin syllable against valid Mandarin initial + final pairs.
     *
     * @param base toneless lowercase syllable (with {@code v} for {@code ü})
     * @return {@code true} if valid
     */
    private static boolean isSingleSyllableValid(String base) {
        if (STANDALONE_FINALS.contains(base)) {
            return true;
        }
        String trimmed = base.endsWith("r") && base.length() > 2 && !base.equals("er")
                ? base.substring(0, base.length() - 1)
                : base;
        if (STANDALONE_FINALS.contains(trimmed)) {
            return true;
        }
        for (String init : List.of("zh", "ch", "sh")) {
            if (trimmed.startsWith(init) && VALID_FINALS.contains(trimmed.substring(2))) {
                return true;
            }
        }
        if (trimmed.length() >= 2 && VALID_INITIALS.contains(trimmed.substring(0, 1))) {
            return VALID_FINALS.contains(trimmed.substring(1));
        }
        return false;
    }

    /**
     * Builds the lookup map from Unicode tone-marked vowels to base character and tone number.
     *
     * @return immutable map of accented characters to {@link ToneReplacement}
     */
    private static Map<Character, ToneReplacement> buildToneCharMap() {
        Map<Character, ToneReplacement> map = new HashMap<>();
        String[][] groups = {
                {"a", "āáǎà"},
                {"e", "ēéěè"},
                {"i", "īíǐì"},
                {"o", "ōóǒò"},
                {"u", "ūúǔù"},
                {"v", "ǖǘǚǜ"},
                {"n", "nńňǹ"},
                {"m", "mḿmm"}
        };
        for (String[] g : groups) {
            char base = g[0].charAt(0);
            String accented = g[1];
            for (int t = 0; t < 4; t++) {
                char ch = accented.charAt(t);
                if (ch != base) {
                    map.put(ch, new ToneReplacement(base, t + 1));
                }
            }
        }
        return Map.copyOf(map);
    }

    /**
     * Represents a decomposed accented vowel with its ASCII base letter and tone number.
     *
     * @param baseChar ASCII base character ({@code v} for {@code ü})
     * @param tone tone number 1–4, or 5 for neutral
     */
    private record ToneReplacement(char baseChar, int tone) {
    }
}
