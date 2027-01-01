package com.hsk.app.handwriting;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties controlling interactive handwriting canvas behavior.
 */
@Component
@ConfigurationProperties(prefix = "hsk.handwriting")
public class HandwritingProperties {

    /**
     * Animation mode value that progressively fills each stroke along its writing direction.
     */
    public static final String MODE_SMOOTH = "smooth";

    /**
     * Animation mode value that highlights each complete stroke immediately in sequence.
     */
    public static final String MODE_INSTANT = "instant";

    /**
     * Configured stroke-order animation mode ({@code smooth} or {@code instant}).
     */
    private String strokeAnimationMode = MODE_SMOOTH;

    /**
     * Whether accepted strokes snap into crisp Make Me a Hanzi calligraphy glyphs by default.
     */
    private boolean snapStrokes = true;

    /**
     * Whether numbered start badges are shown on guided strokes by default.
     */
    private boolean showOrderNumbers = true;

    /**
     * Whether raw pen strokes render with thinner pressure-sensitive Apple Pencil widths by default.
     */
    private boolean thinStylusInk = false;

    /**
     * Constructs handwriting properties with default values.
     */
    public HandwritingProperties() {
        // Default constructor for Spring Boot configuration binding.
    }

    /**
     * Returns the raw configured stroke-order animation mode.
     *
     * @return configured stroke animation mode
     */
    public String getStrokeAnimationMode() {
        return strokeAnimationMode;
    }

    /**
     * Sets the configured stroke-order animation mode.
     *
     * @param strokeAnimationMode animation mode ({@code smooth} or {@code instant})
     */
    public void setStrokeAnimationMode(String strokeAnimationMode) {
        this.strokeAnimationMode = strokeAnimationMode;
    }

    /**
     * Returns whether accepted strokes snap to crisp calligraphy glyphs by default.
     *
     * @return {@code true} when stroke snapping is enabled by default
     */
    public boolean isSnapStrokes() {
        return snapStrokes;
    }

    /**
     * Sets whether accepted strokes snap to crisp calligraphy glyphs by default.
     *
     * @param snapStrokes stroke snapping default flag
     */
    public void setSnapStrokes(boolean snapStrokes) {
        this.snapStrokes = snapStrokes;
    }

    /**
     * Returns whether stroke-order number badges are shown by default.
     *
     * @return {@code true} when stroke-order numbers are shown by default
     */
    public boolean isShowOrderNumbers() {
        return showOrderNumbers;
    }

    /**
     * Sets whether stroke-order number badges are shown by default.
     *
     * @param showOrderNumbers order-number visibility default flag
     */
    public void setShowOrderNumbers(boolean showOrderNumbers) {
        this.showOrderNumbers = showOrderNumbers;
    }

    /**
     * Returns whether thinner stylus ink is enabled by default for raw strokes.
     *
     * @return {@code true} when thin stylus ink is enabled by default
     */
    public boolean isThinStylusInk() {
        return thinStylusInk;
    }

    /**
     * Sets whether thinner stylus ink is enabled by default for raw strokes.
     *
     * @param thinStylusInk thin stylus ink default flag
     */
    public void setThinStylusInk(boolean thinStylusInk) {
        this.thinStylusInk = thinStylusInk;
    }

    /**
     * Returns the normalized stroke-order animation mode, mapping {@code instant}, {@code step},
     * and {@code discrete} to {@link #MODE_INSTANT} and defaulting all other values to
     * {@link #MODE_SMOOTH}.
     *
     * @return normalized mode ({@code smooth} or {@code instant})
     */
    public String getNormalizedStrokeAnimationMode() {
        if (strokeAnimationMode == null || strokeAnimationMode.isBlank()) {
            return MODE_SMOOTH;
        }
        String normalized = strokeAnimationMode.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case MODE_INSTANT, "step", "discrete" -> MODE_INSTANT;
            default -> MODE_SMOOTH;
        };
    }

    /**
     * Returns whether smooth directional stroke-order animation is active.
     *
     * @return {@code true} when normalized mode is {@link #MODE_SMOOTH}
     */
    public boolean isSmoothStrokeAnimation() {
        return MODE_SMOOTH.equals(getNormalizedStrokeAnimationMode());
    }
}
