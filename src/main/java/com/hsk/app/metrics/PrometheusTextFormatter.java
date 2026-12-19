package com.hsk.app.metrics;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Lightweight formatter producing output compliant with Prometheus Text Exposition Format
 * {@code 0.0.4} ({@code text/plain;version=0.0.4;charset=utf-8}).
 */
public final class PrometheusTextFormatter {

    /**
     * Canonical Prometheus {@code Content-Type} header value for exposition format {@code 0.0.4}.
     */
    public static final String CONTENT_TYPE_004 = "text/plain;version=0.0.4;charset=utf-8";

    /**
     * Internal character buffer holding formatted Prometheus exposition lines.
     */
    private final StringBuilder out = new StringBuilder(8192);

    /**
     * Constructs an empty Prometheus text formatter.
     */
    public PrometheusTextFormatter() {
        // Default constructor.
    }

    /**
     * Appends {@code # HELP} and {@code # TYPE} metadata header lines for a metric family.
     *
     * @param name valid Prometheus metric name
     * @param type metric type ({@code gauge} or {@code counter})
     * @param help human-readable description of the metric family
     * @return this formatter for fluent chaining
     */
    public PrometheusTextFormatter header(String name, String type, String help) {
        out.append("# HELP ").append(name).append(' ').append(escapeHelp(help)).append('\n');
        out.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        return this;
    }

    /**
     * Appends an unlabeled integer sample line.
     *
     * @param name metric name
     * @param value exact integer sample value
     * @return this formatter for fluent chaining
     */
    public PrometheusTextFormatter sample(String name, long value) {
        out.append(name).append(' ').append(value).append('\n');
        return this;
    }

    /**
     * Appends an unlabeled floating-point sample line.
     *
     * @param name metric name
     * @param value floating-point sample value
     * @return this formatter for fluent chaining
     */
    public PrometheusTextFormatter sample(String name, double value) {
        out.append(name).append(' ').append(formatDouble(value)).append('\n');
        return this;
    }

    /**
     * Appends a labeled integer sample line.
     *
     * @param name metric name
     * @param value exact integer sample value
     * @param labelPairs alternating label names and values (must have even length)
     * @return this formatter for fluent chaining
     */
    public PrometheusTextFormatter sample(String name, long value, String... labelPairs) {
        appendNameAndLabels(name, labelPairs);
        out.append(' ').append(value).append('\n');
        return this;
    }

    /**
     * Appends a labeled floating-point sample line.
     *
     * @param name metric name
     * @param value floating-point sample value
     * @param labelPairs alternating label names and values (must have even length)
     * @return this formatter for fluent chaining
     */
    public PrometheusTextFormatter sample(String name, double value, String... labelPairs) {
        appendNameAndLabels(name, labelPairs);
        out.append(' ').append(formatDouble(value)).append('\n');
        return this;
    }

    /**
     * Returns the complete formatted exposition text ending with a newline when non-empty.
     *
     * @return Prometheus {@code 0.0.4} exposition payload
     */
    @Override
    public String toString() {
        return out.toString();
    }

    /**
     * Maps a database HSK level integer ({@code 1..7}) to its display label ({@code "1".."6", "7-9"}).
     *
     * @param hskLevel database HSK level code
     * @return human-readable HSK level label
     */
    public static String formatHskLevel(int hskLevel) {
        return hskLevel == 7 ? "7-9" : Integer.toString(hskLevel);
    }

    /**
     * Escapes backslashes and line breaks for a Prometheus {@code # HELP} line.
     *
     * @param help raw help text
     * @return escaped help text
     */
    static String escapeHelp(String help) {
        if (help == null || help.isEmpty()) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(help.length());
        for (int i = 0; i < help.length(); i++) {
            char ch = help.charAt(i);
            switch (ch) {
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> {
                    // Strip bare carriage returns to keep exposition lines LF-terminated.
                }
                default -> escaped.append(ch);
            }
        }
        return escaped.toString();
    }

    /**
     * Escapes backslashes, double quotes, and line breaks for a Prometheus label value.
     *
     * @param value raw label value
     * @return escaped label value
     */
    static String escapeLabelValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\n' -> escaped.append("\\n");
                case '\r' -> {
                    // Strip bare carriage returns to avoid breaking single-line samples.
                }
                default -> escaped.append(ch);
            }
        }
        return escaped.toString();
    }

    /**
     * Formats a floating-point number in {@link Locale#ROOT} with up to 6 fractional digits and
     * trailing zeros stripped. Non-finite values ({@code NaN}, {@code Infinity}) normalize to
     * {@code "0"}.
     *
     * @param value raw double value
     * @return normalized numeric string
     */
    static String formatDouble(double value) {
        if (!Double.isFinite(value) || value == 0.0) {
            return "0";
        }
        BigDecimal rounded = BigDecimal.valueOf(value)
                .setScale(6, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        if (rounded.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        return rounded.toPlainString();
    }

    /**
     * Appends a metric name and optional {@code {k="v",...}} label block.
     *
     * @param name metric name
     * @param labelPairs alternating label names and values
     */
    private void appendNameAndLabels(String name, String... labelPairs) {
        if (labelPairs.length % 2 != 0) {
            throw new IllegalArgumentException("Label key/value pairs must have even length");
        }
        out.append(name);
        if (labelPairs.length == 0) {
            return;
        }
        out.append('{');
        for (int i = 0; i < labelPairs.length; i += 2) {
            if (i > 0) {
                out.append(',');
            }
            out.append(labelPairs[i])
                    .append("=\"")
                    .append(escapeLabelValue(labelPairs[i + 1]))
                    .append('"');
        }
        out.append('}');
    }
}
