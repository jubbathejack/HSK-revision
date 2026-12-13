package com.hsk.app.audio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Deterministic generator for portable audio clip keys matching {@code data-prep/build_audio.py}.
 */
public final class AudioKeyGenerator {

    /**
     * Number of lowercase hex characters retained from the SHA-256 digest.
     */
    private static final int DIGEST_HEX_LENGTH = 16;

    /**
     * Prevents instantiation of utility class.
     */
    private AudioKeyGenerator() {
        // Utility class.
    }

    /**
     * Computes the deterministic clip key for a dictionary reading (disambiguated by pinyin).
     *
     * @param chineseText simplified Chinese word or character
     * @param pinyinNumbered tone-numbered pinyin for the specific reading
     * @return deterministic reading clip key prefixed with {@code rd_}
     */
    public static String forReading(String chineseText, String pinyinNumbered) {
        String normText = normalizeText(chineseText);
        String normPinyin = normalizePinyin(pinyinNumbered);
        return "rd_" + sha256Prefix("reading|" + normText + "|" + normPinyin);
    }

    /**
     * Computes the deterministic clip key for an example phrase.
     *
     * @param chineseText Simplified Chinese phrase or sentence
     * @return deterministic phrase clip key prefixed with {@code ph_}
     */
    public static String forPhrase(String chineseText) {
        String normText = normalizeText(chineseText);
        return "ph_" + sha256Prefix("phrase|" + normText + "|");
    }

    /**
     * Computes the deterministic clip key for a lesson grammar example sentence.
     *
     * @param chineseText Simplified Chinese grammar example sentence
     * @return deterministic grammar example clip key prefixed with {@code gr_}
     */
    public static String forGrammarExample(String chineseText) {
        String normText = normalizeText(chineseText);
        return "gr_" + sha256Prefix("grammar_example|" + normText + "|");
    }

    /**
     * Normalizes Chinese text by trimming outer whitespace.
     *
     * @param text raw Chinese text
     * @return trimmed text or empty string
     */
    private static String normalizeText(String text) {
        return text == null ? "" : text.trim();
    }

    /**
     * Normalizes tone-numbered pinyin to lowercase single-space-delimited tokens.
     *
     * @param pinyin raw tone-numbered pinyin
     * @return normalized pinyin string
     */
    private static String normalizePinyin(String pinyin) {
        if (pinyin == null || pinyin.isBlank()) {
            return "";
        }
        return pinyin.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /**
     * Computes the first 16 lowercase hexadecimal characters of the UTF-8 SHA-256 hash.
     *
     * @param input canonical key string
     * @return 16-character lowercase hex digest prefix
     */
    private static String sha256Prefix(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, DIGEST_HEX_LENGTH);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 digest algorithm unavailable", ex);
        }
    }
}
