package com.hsk.app.metrics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class PrometheusTextFormatterTest {

    @Test
    void formatsHeadersLabelsAndEscaping() {
        PrometheusTextFormatter formatter = new PrometheusTextFormatter();
        formatter.header("hsk_test_metric", "gauge", "Help with \\ slash and\nnewline\r");
        formatter.sample("hsk_test_metric", 42L,
                "profile", "Alice \"A\" \\ \n\r中文",
                "level", PrometheusTextFormatter.formatHskLevel(7));
        formatter.sample("hsk_test_metric", 0.750000);

        String expected = "# HELP hsk_test_metric Help with \\\\ slash and\\nnewline\n"
                + "# TYPE hsk_test_metric gauge\n"
                + "hsk_test_metric{profile=\"Alice \\\"A\\\" \\\\ \\n中文\",level=\"7-9\"} 42\n"
                + "hsk_test_metric 0.75\n";
        assertEquals(expected, formatter.toString());
    }

    @Test
    void formatsDoublesUsingRootLocaleAndNormalizesNonFiniteValues() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("0", PrometheusTextFormatter.formatDouble(0.0));
            assertEquals("0", PrometheusTextFormatter.formatDouble(-0.0));
            assertEquals("0", PrometheusTextFormatter.formatDouble(Double.NaN));
            assertEquals("0", PrometheusTextFormatter.formatDouble(Double.POSITIVE_INFINITY));
            assertEquals("0", PrometheusTextFormatter.formatDouble(Double.NEGATIVE_INFINITY));
            assertEquals("0.333333", PrometheusTextFormatter.formatDouble(1.0 / 3.0));
            assertEquals("1.5", PrometheusTextFormatter.formatDouble(1.500000));
            assertEquals("0", PrometheusTextFormatter.formatDouble(0.0000001));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void mapsHskLevelsAndRejectsOddLabelPairs() {
        assertEquals("1", PrometheusTextFormatter.formatHskLevel(1));
        assertEquals("6", PrometheusTextFormatter.formatHskLevel(6));
        assertEquals("7-9", PrometheusTextFormatter.formatHskLevel(7));

        PrometheusTextFormatter formatter = new PrometheusTextFormatter();
        assertThrows(IllegalArgumentException.class,
                () -> formatter.sample("hsk_invalid", 1L, "only_key"));
    }
}
