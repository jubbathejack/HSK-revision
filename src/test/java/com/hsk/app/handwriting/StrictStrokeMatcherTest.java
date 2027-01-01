package com.hsk.app.handwriting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class StrictStrokeMatcherTest {

    private final StrictStrokeMatcher matcher = new StrictStrokeMatcher();

    // Canonical '十' in 1024x1024 screen space: stroke 0 = horizontal, stroke 1 = vertical
    private final List<List<PointDto>> shiMedians = List.of(
            List.of(new PointDto(110, 450), new PointDto(500, 440), new PointDto(920, 430)),
            List.of(new PointDto(480, 100), new PointDto(500, 500), new PointDto(505, 920)));

    // Canonical '二': stroke 0 = top horizontal, stroke 1 = bottom horizontal
    private final List<List<PointDto>> erMedians = List.of(
            List.of(new PointDto(240, 290), new PointDto(780, 290)),
            List.of(new PointDto(120, 740), new PointDto(900, 740)));

    @Test
    void acceptsCorrectStrictStrokeOrder() {
        List<List<PointDto>> user = List.of(
                List.of(new PointDto(130, 460), new PointDto(510, 450), new PointDto(890, 440)),
                List.of(new PointDto(490, 120), new PointDto(505, 510), new PointDto(505, 890)));

        HandwritingEvaluateResponse res = matcher.evaluateCharacter("十", "freehand", user, shiMedians);
        assertTrue(res.passed());
        assertTrue(res.orderMatched());
        assertEquals(2, res.expectedStrokeCount());
        assertEquals(2, res.actualStrokeCount());
    }

    @Test
    void rejectsOutOfOrderPerpendicularStrokes() {
        // User draws vertical first, horizontal second -> wrong stroke order for '十'
        List<List<PointDto>> reversedOrder = List.of(
                List.of(new PointDto(490, 120), new PointDto(505, 890)),
                List.of(new PointDto(130, 460), new PointDto(890, 440)));

        HandwritingEvaluateResponse res = matcher.evaluateCharacter("十", "freehand", reversedOrder, shiMedians);
        assertFalse(res.passed());
        assertFalse(res.orderMatched());

        StrokeCheckResponse firstStroke = matcher.checkSingleStroke(0, reversedOrder.get(0), shiMedians);
        assertFalse(firstStroke.accepted());
        assertEquals("wrong_direction", firstStroke.reason());
    }

    @Test
    void rejectsOutOfOrderParallelStrokes() {
        // User draws bottom bar first, top bar second -> wrong stroke order for '二'
        List<List<PointDto>> bottomFirst = List.of(
                List.of(new PointDto(130, 745), new PointDto(880, 740)),
                List.of(new PointDto(250, 295), new PointDto(770, 290)));

        HandwritingEvaluateResponse res = matcher.evaluateCharacter("二", "freehand", bottomFirst, erMedians);
        assertFalse(res.passed());
        assertFalse(res.orderMatched());
    }

    @Test
    void rejectsReversedStrokeDirection() {
        // Right-to-left instead of left-to-right on stroke 0 of '十'
        List<PointDto> rightToLeft = List.of(new PointDto(900, 440), new PointDto(120, 450));
        StrokeCheckResponse check = matcher.checkSingleStroke(0, rightToLeft, shiMedians);
        assertFalse(check.accepted());
        assertEquals("wrong_direction", check.reason());
    }

    @Test
    void freehandModeAcceptsShiftedAndScaledCharacterWhileStillRejectingWrongOrder() {
        // Scale '十' down to 0.8x and shift (+120, +90)
        List<List<PointDto>> shiftedScaled = List.of(
                List.of(new PointDto(208, 450), new PointDto(520, 442), new PointDto(856, 434)),
                List.of(new PointDto(504, 170), new PointDto(520, 490), new PointDto(524, 826)));

        HandwritingEvaluateResponse ok = matcher.evaluateCharacter("十", "freehand", shiftedScaled, shiMedians);
        assertTrue(ok.passed(), "Expected shifted/scaled freehand '十' to pass: " + ok.feedbackSummary());
        assertTrue(ok.orderMatched());

        List<List<PointDto>> reversedShifted = List.of(shiftedScaled.get(1), shiftedScaled.get(0));
        HandwritingEvaluateResponse bad = matcher.evaluateCharacter("十", "freehand", reversedShifted, shiMedians);
        assertFalse(bad.passed());
        assertFalse(bad.orderMatched());
    }

    @Test
    void cornerAwareMatcherAcceptsBentStrokeWithUnevenDrawingSpeed() {
        // Canonical horizontal-turning-down (横折) stroke with crisp 90-degree corner at (760, 250)
        List<List<PointDto>> hengZheMedians = List.of(
                List.of(new PointDto(200, 250), new PointDto(760, 250), new PointDto(760, 800)));

        // Realistic uneven drawing speed: dense points on horizontal leg, sparse on vertical leg
        List<PointDto> unevenBent = List.of(
                new PointDto(210, 255),
                new PointDto(300, 252),
                new PointDto(420, 250),
                new PointDto(540, 248),
                new PointDto(660, 250),
                new PointDto(755, 252),
                new PointDto(760, 520),
                new PointDto(758, 790));

        StrokeCheckResponse check = matcher.checkSingleStroke(0, unevenBent, hengZheMedians, "guided");
        assertTrue(check.accepted(), "Expected corner-aware bent stroke to pass: " + check.message());
    }

    @Test
    void guidedCheckPopulatesDirectionalHintOffsetsWhenStrokeIsDisplaced() {
        // Horizontal stroke drawn far below and to the right of stroke 0 of '十'
        List<PointDto> displaced = List.of(
                new PointDto(260, 760),
                new PointDto(650, 750),
                new PointDto(960, 745));

        StrokeCheckResponse check = matcher.checkSingleStroke(0, displaced, shiMedians, "guided");
        assertFalse(check.accepted());
        assertTrue(check.hintDx() != null && check.hintDy() != null,
                "Expected directional hintDx/hintDy for displaced stroke");
        assertTrue(check.hintDy() < 0.0,
                "Expected negative hintDy nudging stroke upward toward expected position, got " + check.hintDy());
    }
}
