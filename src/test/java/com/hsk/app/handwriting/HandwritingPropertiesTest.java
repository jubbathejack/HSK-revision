package com.hsk.app.handwriting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HandwritingPropertiesTest {

    @Test
    void defaultsToSmoothStrokeAnimation() {
        HandwritingProperties props = new HandwritingProperties();
        assertEquals(HandwritingProperties.MODE_SMOOTH, props.getStrokeAnimationMode());
        assertEquals(HandwritingProperties.MODE_SMOOTH, props.getNormalizedStrokeAnimationMode());
        assertTrue(props.isSmoothStrokeAnimation());
        assertTrue(props.isSnapStrokes());
        assertTrue(props.isShowOrderNumbers());
        assertFalse(props.isThinStylusInk());
    }

    @Test
    void allowsOverridingCanvasBooleanDefaults() {
        HandwritingProperties props = new HandwritingProperties();
        props.setSnapStrokes(false);
        props.setShowOrderNumbers(false);
        props.setThinStylusInk(true);
        assertFalse(props.isSnapStrokes());
        assertFalse(props.isShowOrderNumbers());
        assertTrue(props.isThinStylusInk());
    }

    @Test
    void normalizesInstantAliasesToInstant() {
        HandwritingProperties props = new HandwritingProperties();
        for (String value : new String[]{"instant", "INSTANT", " step ", "discrete", "Discrete"}) {
            props.setStrokeAnimationMode(value);
            assertEquals(HandwritingProperties.MODE_INSTANT, props.getNormalizedStrokeAnimationMode());
            assertFalse(props.isSmoothStrokeAnimation());
        }
    }

    @Test
    void fallsBackToSmoothForNullBlankOrUnknownValues() {
        HandwritingProperties props = new HandwritingProperties();
        for (String value : new String[]{null, "", "   ", "smooth", "SMOOTH", "unknown"}) {
            props.setStrokeAnimationMode(value);
            assertEquals(HandwritingProperties.MODE_SMOOTH, props.getNormalizedStrokeAnimationMode());
            assertTrue(props.isSmoothStrokeAnimation());
        }
    }
}
