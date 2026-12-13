package com.hsk.app.handwriting;

import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckResponse;
import com.hsk.app.handwriting.HandwritingModels.StrokeFeedback;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Pure geometric matcher enforcing strict Mandarin stroke order, stroke count, stroke direction,
 * and normalized trajectory proximity in a {@code 1024x1024} top-down coordinate space.
 */
@Component
public class StrictStrokeMatcher {

    /**
     * Number of equidistant points used when resampling polylines for comparison.
     */
    private static final int RESAMPLE_POINTS = 24;

    /**
     * Minimum cosine similarity required between user and canonical stroke direction vectors.
     */
    private static final double MIN_DIRECTION_COSINE = 0.30;

    /**
     * Maximum allowed mean Euclidean distance in {@code 1024x1024} space for guided mode.
     */
    private static final double GUIDED_MAX_MEAN_DISTANCE = 195.0;

    /**
     * Maximum allowed mean Euclidean distance in {@code 1024x1024} space for freehand recall mode.
     */
    private static final double FREEHAND_MAX_MEAN_DISTANCE = 225.0;

    /**
     * Maximum allowed start/end anchor offset in {@code 1024x1024} space.
     */
    private static final double MAX_ENDPOINT_DISTANCE = 260.0;

    /**
     * Minimum ratio of user stroke arc length to canonical median arc length.
     */
    private static final double MIN_LENGTH_RATIO = 0.35;

    /**
     * Maximum ratio of user stroke arc length to canonical median arc length.
     */
    private static final double MAX_LENGTH_RATIO = 2.40;

    /**
     * Constructs the strict stroke matcher component.
     */
    public StrictStrokeMatcher() {
        // Default constructor.
    }

    /**
     * Evaluates a single user stroke strictly against canonical stroke {@code strokeIndex}.
     *
     * @param strokeIndex zero-based expected stroke index
     * @param userPoints captured points for the user's stroke
     * @param canonicalMedians canonical median polylines for the target character
     * @return single-stroke validation response
     */
    public StrokeCheckResponse checkSingleStroke(
            int strokeIndex,
            List<PointDto> userPoints,
            List<List<PointDto>> canonicalMedians) {
        if (strokeIndex < 0 || strokeIndex >= canonicalMedians.size()) {
            return new StrokeCheckResponse(false, strokeIndex, 0.0,
                    "extra_stroke", "All expected strokes for this character are already complete.");
        }
        StrokeEval eval = evaluateStroke(userPoints, canonicalMedians.get(strokeIndex), GUIDED_MAX_MEAN_DISTANCE);
        String message = switch (eval.reason()) {
            case "ok" -> "Stroke " + (strokeIndex + 1) + " matched.";
            case "wrong_direction" -> "Stroke " + (strokeIndex + 1)
                    + " was drawn in the wrong direction or out of order.";
            case "wrong_length" -> "Stroke " + (strokeIndex + 1)
                    + " length does not match the expected stroke.";
            default -> "Stroke " + (strokeIndex + 1)
                    + " did not match expected stroke order/position.";
        };
        return new StrokeCheckResponse(eval.matched(), strokeIndex, eval.score(), eval.reason(), message);
    }

    /**
     * Evaluates a complete multi-stroke drawing strictly in stroke order {@code 0..N-1}.
     *
     * @param character target character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @param userStrokes ordered strokes drawn by the user
     * @param canonicalMedians canonical strokes in strict order
     * @return aggregate evaluation response with per-stroke diagnostics
     */
    public HandwritingEvaluateResponse evaluateCharacter(
            String character,
            String mode,
            List<List<PointDto>> userStrokes,
            List<List<PointDto>> canonicalMedians) {
        int expectedCount = canonicalMedians.size();
        int actualCount = userStrokes.size();
        double maxDist = "guided".equals(mode) ? GUIDED_MAX_MEAN_DISTANCE : FREEHAND_MAX_MEAN_DISTANCE;

        int overlap = Math.min(expectedCount, actualCount);
        List<StrokeFeedback> feedbacks = new ArrayList<>(Math.max(expectedCount, actualCount));
        double scoreSum = 0.0;
        boolean allMatched = (expectedCount == actualCount);

        for (int i = 0; i < overlap; i++) {
            StrokeEval eval = evaluateStroke(userStrokes.get(i), canonicalMedians.get(i), maxDist);
            feedbacks.add(new StrokeFeedback(i, eval.matched(), eval.score(), eval.reason()));
            scoreSum += eval.score();
            if (!eval.matched()) {
                allMatched = false;
            }
        }
        for (int i = overlap; i < expectedCount; i++) {
            feedbacks.add(new StrokeFeedback(i, false, 0.0, "missing_stroke"));
            allMatched = false;
        }
        for (int i = overlap; i < actualCount; i++) {
            feedbacks.add(new StrokeFeedback(i, false, 0.0, "extra_stroke"));
            allMatched = false;
        }

        int denom = Math.max(expectedCount, actualCount);
        double overallScore = denom == 0 ? 0.0 : Math.round((scoreSum / denom) * 1000.0) / 1000.0;
        boolean orderMatched = allMatched;
        boolean passed = allMatched && overallScore >= 0.55;

        String summary;
        if (passed) {
            summary = "Correct stroke order and form (" + expectedCount + " strokes).";
        } else if (actualCount != expectedCount) {
            summary = "Expected " + expectedCount + " strokes, received " + actualCount + ".";
        } else {
            long badCount = feedbacks.stream().filter(f -> !f.matched()).count();
            summary = badCount + " stroke(s) did not match strict stroke order or position.";
        }

        return new HandwritingEvaluateResponse(
                character,
                mode,
                passed,
                orderMatched,
                expectedCount,
                actualCount,
                overallScore,
                summary,
                feedbacks);
    }

    /**
     * Evaluates one user stroke against one canonical median polyline.
     *
     * @param rawUser raw user points
     * @param rawCanonical canonical median points
     * @param maxMeanDistance maximum permissible mean point distance
     * @return internal evaluation metrics
     */
    private StrokeEval evaluateStroke(
            List<PointDto> rawUser,
            List<PointDto> rawCanonical,
            double maxMeanDistance) {
        if (rawUser == null || rawUser.size() < 2 || rawCanonical == null || rawCanonical.size() < 2) {
            return new StrokeEval(false, 0.0, "too_short");
        }

        double userLength = pathLength(rawUser);
        double canonLength = pathLength(rawCanonical);
        if (canonLength < 1.0) {
            return new StrokeEval(false, 0.0, "invalid_canonical");
        }

        double lengthRatio = userLength / canonLength;
        if (lengthRatio < MIN_LENGTH_RATIO || lengthRatio > MAX_LENGTH_RATIO) {
            return new StrokeEval(false, 0.15, "wrong_length");
        }

        List<PointDto> user = resample(rawUser, RESAMPLE_POINTS);
        List<PointDto> canon = resample(rawCanonical, RESAMPLE_POINTS);

        double dirCos = directionCosine(user.get(0), user.get(user.size() - 1),
                canon.get(0), canon.get(canon.size() - 1));

        // For short/bent strokes where overall start->end is tiny, check half-stroke directions too
        double endToEndCanon = distance(canon.get(0), canon.get(canon.size() - 1));
        if (endToEndCanon > 40.0 && dirCos < MIN_DIRECTION_COSINE) {
            return new StrokeEval(false, Math.max(0.0, dirCos * 0.4), "wrong_direction");
        }

        // Also check first-half direction vs second-half direction for L-shaped/hooked strokes
        int mid = RESAMPLE_POINTS / 2;
        double firstHalfCos = directionCosine(user.get(0), user.get(mid), canon.get(0), canon.get(mid));
        double secondHalfCos = directionCosine(
                user.get(mid), user.get(user.size() - 1), canon.get(mid), canon.get(canon.size() - 1));
        if (firstHalfCos < -0.15 || secondHalfCos < -0.15) {
            return new StrokeEval(false, 0.25, "wrong_direction");
        }

        double distSum = 0.0;
        for (int i = 0; i < RESAMPLE_POINTS; i++) {
            distSum += distance(user.get(i), canon.get(i));
        }
        double meanDist = distSum / RESAMPLE_POINTS;
        double startDist = distance(user.get(0), canon.get(0));
        double endDist = distance(user.get(user.size() - 1), canon.get(canon.size() - 1));

        double normalizedScore = Math.max(0.0, 1.0 - (meanDist / (maxMeanDistance * 1.45)));
        double roundedScore = Math.round(normalizedScore * 1000.0) / 1000.0;

        if (meanDist > maxMeanDistance || startDist > MAX_ENDPOINT_DISTANCE || endDist > MAX_ENDPOINT_DISTANCE) {
            return new StrokeEval(false, roundedScore, "wrong_position");
        }
        return new StrokeEval(true, roundedScore, "ok");
    }

    /**
     * Resamples a polyline into {@code count} equidistant points along its arc length.
     *
     * @param points input polyline
     * @param count desired output point count
     * @return resampled polyline
     */
    private List<PointDto> resample(List<PointDto> points, int count) {
        double totalLength = pathLength(points);
        if (totalLength < 1e-6) {
            List<PointDto> same = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                same.add(points.get(0));
            }
            return same;
        }

        double step = totalLength / (count - 1);
        double accumulated = 0.0;
        List<PointDto> src = new ArrayList<>(points);
        List<PointDto> dst = new ArrayList<>(count);
        dst.add(src.get(0));

        int i = 1;
        while (i < src.size() && dst.size() < count) {
            PointDto prev = src.get(i - 1);
            PointDto curr = src.get(i);
            double seg = distance(prev, curr);
            if (accumulated + seg >= step) {
                double ratio = (step - accumulated) / seg;
                double nx = prev.x() + ratio * (curr.x() - prev.x());
                double ny = prev.y() + ratio * (curr.y() - prev.y());
                PointDto interpolated = new PointDto(nx, ny);
                dst.add(interpolated);
                src.set(i - 1, interpolated);
                accumulated = 0.0;
            } else {
                accumulated += seg;
                i++;
            }
        }
        while (dst.size() < count) {
            dst.add(src.get(src.size() - 1));
        }
        return dst;
    }

    /**
     * Computes total Euclidean arc length of a polyline.
     *
     * @param points polyline vertices
     * @return total arc length
     */
    private double pathLength(List<PointDto> points) {
        double len = 0.0;
        for (int i = 1; i < points.size(); i++) {
            len += distance(points.get(i - 1), points.get(i));
        }
        return len;
    }

    /**
     * Computes Euclidean distance between two points.
     *
     * @param a first point
     * @param b second point
     * @return Euclidean distance
     */
    private double distance(PointDto a, PointDto b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        return Math.hypot(dx, dy);
    }

    /**
     * Computes cosine similarity between vector {@code aStart -> aEnd} and {@code bStart -> bEnd}.
     *
     * @param aStart start of first vector
     * @param aEnd end of first vector
     * @param bStart start of second vector
     * @param bEnd end of second vector
     * @return cosine in {@code [-1.0, 1.0]}
     */
    private double directionCosine(PointDto aStart, PointDto aEnd, PointDto bStart, PointDto bEnd) {
        double ax = aEnd.x() - aStart.x();
        double ay = aEnd.y() - aStart.y();
        double bx = bEnd.x() - bStart.x();
        double by = bEnd.y() - bStart.y();
        double mag = Math.hypot(ax, ay) * Math.hypot(bx, by);
        if (mag < 1e-6) {
            return 1.0;
        }
        return (ax * bx + ay * by) / mag;
    }

    /**
     * Internal stroke match evaluation outcome.
     *
     * @param matched whether the stroke passed validation
     * @param score similarity score
     * @param reason diagnostic reason code
     */
    private record StrokeEval(boolean matched, double score, String reason) {
    }
}
