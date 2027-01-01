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
     * Evaluates a single user stroke strictly against canonical stroke {@code strokeIndex} using
     * {@code guided} tolerance.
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
        return checkSingleStroke(strokeIndex, userPoints, canonicalMedians, "guided");
    }

    /**
     * Evaluates a single user stroke strictly against canonical stroke {@code strokeIndex} using
     * the requested practice mode tolerance ({@code guided} or {@code freehand}).
     *
     * @param strokeIndex zero-based expected stroke index
     * @param userPoints captured points for the user's stroke
     * @param canonicalMedians canonical median polylines for the target character
     * @param mode practice mode ({@code guided} or {@code freehand})
     * @return single-stroke validation response including optional centroid nudge offsets
     */
    public StrokeCheckResponse checkSingleStroke(
            int strokeIndex,
            List<PointDto> userPoints,
            List<List<PointDto>> canonicalMedians,
            String mode) {
        if (strokeIndex < 0 || strokeIndex >= canonicalMedians.size()) {
            return new StrokeCheckResponse(false, strokeIndex, 0.0,
                    "extra_stroke", "All expected strokes for this character are already complete.");
        }
        double maxDist = "freehand".equals(mode) ? FREEHAND_MAX_MEAN_DISTANCE : GUIDED_MAX_MEAN_DISTANCE;
        StrokeEval eval = evaluateStroke(userPoints, canonicalMedians.get(strokeIndex), maxDist);
        String message = switch (eval.reason()) {
            case "ok" -> "Stroke " + (strokeIndex + 1) + " matched.";
            case "wrong_direction" -> "Stroke " + (strokeIndex + 1)
                    + " was drawn in the wrong direction or out of order.";
            case "wrong_length" -> "Stroke " + (strokeIndex + 1)
                    + " length does not match the expected stroke.";
            default -> "Stroke " + (strokeIndex + 1)
                    + " did not match expected stroke order/position.";
        };
        return new StrokeCheckResponse(
                eval.matched(), strokeIndex, eval.score(), eval.reason(), message, eval.hintDx(), eval.hintDy());
    }

    /**
     * Evaluates a complete multi-stroke drawing strictly in stroke order {@code 0..N-1}.
     * In {@code freehand} mode, a soft bounding-box normalization (scale clamped to {@code [0.65, 1.55]},
     * translation clamped to {@code <= 220px}) is applied so neatly proportioned smaller or slightly
     * shifted characters are graded fairly without relaxing strict order or direction checks.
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
        boolean freehand = !"guided".equals(mode);
        double maxDist = freehand ? FREEHAND_MAX_MEAN_DISTANCE : GUIDED_MAX_MEAN_DISTANCE;

        List<List<PointDto>> evalStrokes = userStrokes;
        if (freehand && expectedCount == actualCount && expectedCount >= 2) {
            evalStrokes = softNormalizeStrokes(userStrokes, canonicalMedians);
        }

        int overlap = Math.min(expectedCount, actualCount);
        List<StrokeFeedback> feedbacks = new ArrayList<>(Math.max(expectedCount, actualCount));
        double scoreSum = 0.0;
        boolean allMatched = (expectedCount == actualCount);

        for (int i = 0; i < overlap; i++) {
            StrokeEval rawEval = evaluateStroke(userStrokes.get(i), canonicalMedians.get(i), maxDist);
            StrokeEval chosen = rawEval;
            if (evalStrokes != userStrokes) {
                StrokeEval normEval = evaluateStroke(evalStrokes.get(i), canonicalMedians.get(i), maxDist);
                if (normEval.matched() && (!rawEval.matched() || normEval.score() > rawEval.score())) {
                    chosen = normEval;
                }
            }
            feedbacks.add(new StrokeFeedback(i, chosen.matched(), chosen.score(), chosen.reason()));
            scoreSum += chosen.score();
            if (!chosen.matched()) {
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
     * Applies a soft clamped scale and translation alignment mapping a user's multi-stroke drawing
     * bounding box toward the canonical character bounding box without warping aspect ratios.
     *
     * @param userStrokes raw user strokes
     * @param canonicalMedians canonical reference strokes
     * @return softly normalized strokes, or the original list when drawing bounds are too tiny
     */
    private List<List<PointDto>> softNormalizeStrokes(
            List<List<PointDto>> userStrokes,
            List<List<PointDto>> canonicalMedians) {
        BBox userBox = computeBoundingBox(userStrokes);
        BBox canonBox = computeBoundingBox(canonicalMedians);
        if (userBox == null || canonBox == null) {
            return userStrokes;
        }
        double userSpan = Math.max(userBox.width(), userBox.height());
        double canonSpan = Math.max(canonBox.width(), canonBox.height());
        if (userSpan < 180.0 || canonSpan < 180.0) {
            return userStrokes;
        }
        double scale = Math.clamp(canonSpan / userSpan, 0.65, 1.55);
        double clampedShiftX = Math.clamp(canonBox.centerX() - userBox.centerX(), -220.0, 220.0);
        double clampedShiftY = Math.clamp(canonBox.centerY() - userBox.centerY(), -220.0, 220.0);

        List<List<PointDto>> normalized = new ArrayList<>(userStrokes.size());
        for (List<PointDto> stroke : userStrokes) {
            List<PointDto> pts = new ArrayList<>(stroke.size());
            for (PointDto p : stroke) {
                double nx = userBox.centerX() + clampedShiftX + (p.x() - userBox.centerX()) * scale;
                double ny = userBox.centerY() + clampedShiftY + (p.y() - userBox.centerY()) * scale;
                pts.add(new PointDto(nx, ny));
            }
            normalized.add(pts);
        }
        return normalized;
    }

    /**
     * Computes the axis-aligned bounding box spanning all points in a collection of strokes.
     *
     * @param strokes collection of polylines
     * @return bounding box, or {@code null} if no points exist
     */
    private BBox computeBoundingBox(List<List<PointDto>> strokes) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        boolean found = false;
        for (List<PointDto> stroke : strokes) {
            for (PointDto p : stroke) {
                found = true;
                minX = Math.min(minX, p.x());
                minY = Math.min(minY, p.y());
                maxX = Math.max(maxX, p.x());
                maxY = Math.max(maxY, p.y());
            }
        }
        return found ? new BBox(minX, minY, maxX, maxY) : null;
    }

    /**
     * Evaluates one user stroke against one canonical median polyline using corner-aware segment
     * direction checks.
     *
     * @param rawUser raw user points
     * @param rawCanonical canonical median points
     * @param maxMeanDistance maximum permissible mean point distance
     * @return internal evaluation metrics including optional position hint offset
     */
    private StrokeEval evaluateStroke(
            List<PointDto> rawUser,
            List<PointDto> rawCanonical,
            double maxMeanDistance) {
        if (rawUser == null || rawUser.size() < 2 || rawCanonical == null || rawCanonical.size() < 2) {
            return new StrokeEval(false, 0.0, "too_short", null, null);
        }

        double userLength = pathLength(rawUser);
        double canonLength = pathLength(rawCanonical);
        if (canonLength < 1.0) {
            return new StrokeEval(false, 0.0, "invalid_canonical", null, null);
        }

        double lengthRatio = userLength / canonLength;
        if (lengthRatio < MIN_LENGTH_RATIO || lengthRatio > MAX_LENGTH_RATIO) {
            return new StrokeEval(false, 0.15, "wrong_length", null, null);
        }

        List<PointDto> user = resample(rawUser, RESAMPLE_POINTS);
        List<PointDto> canon = resample(rawCanonical, RESAMPLE_POINTS);

        double dirCos = directionCosine(user.get(0), user.get(user.size() - 1),
                canon.get(0), canon.get(canon.size() - 1));

        // For short/bent strokes where overall start->end is tiny, check segment directions too.
        double endToEndCanon = distance(canon.get(0), canon.get(canon.size() - 1));
        if (endToEndCanon > 40.0 && dirCos < MIN_DIRECTION_COSINE) {
            return new StrokeEval(false, Math.max(0.0, dirCos * 0.4), "wrong_direction", null, null);
        }

        // Split bent/hooked strokes at their dominant turning point instead of rigid 50% midpoint.
        int canonCorner = findTurningPointIndex(canon);
        int userCorner = findTurningPointIndex(user);
        int splitCanon = canonCorner >= 0 ? canonCorner : RESAMPLE_POINTS / 2;
        int splitUser = canonCorner >= 0 ? (userCorner >= 0 ? userCorner : splitCanon) : RESAMPLE_POINTS / 2;
        double firstHalfCos = directionCosine(
                user.get(0), user.get(splitUser), canon.get(0), canon.get(splitCanon));
        double secondHalfCos = directionCosine(
                user.get(splitUser), user.get(user.size() - 1),
                canon.get(splitCanon), canon.get(canon.size() - 1));
        if (firstHalfCos < -0.15 || secondHalfCos < -0.15) {
            return new StrokeEval(false, 0.25, "wrong_direction", null, null);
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
            PointDto uCenter = centroid(user);
            PointDto cCenter = centroid(canon);
            double hintDx = Math.round((cCenter.x() - uCenter.x()) * 10.0) / 10.0;
            double hintDy = Math.round((cCenter.y() - uCenter.y()) * 10.0) / 10.0;
            return new StrokeEval(false, roundedScore, "wrong_position", hintDx, hintDy);
        }
        return new StrokeEval(true, roundedScore, "ok", null, null);
    }

    /**
     * Detects the dominant corner/turning-point vertex index along a resampled polyline when the
     * bend exceeds approximately 35 degrees ({@code cos < 0.82}).
     *
     * @param pts resampled polyline of length {@link #RESAMPLE_POINTS}
     * @return interior vertex index in {@code [3, RESAMPLE_POINTS - 4]}, or {@code -1} if roughly straight
     */
    private int findTurningPointIndex(List<PointDto> pts) {
        if (pts.size() < 8) {
            return -1;
        }
        double minCos = 0.82;
        int bestIdx = -1;
        int look = 2;
        for (int i = 3; i <= pts.size() - 4; i++) {
            double cos = directionCosine(pts.get(i - look), pts.get(i), pts.get(i), pts.get(i + look));
            if (cos < minCos) {
                minCos = cos;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    /**
     * Computes the arithmetic centroid of a list of points.
     *
     * @param pts input points
     * @return centroid coordinate
     */
    private PointDto centroid(List<PointDto> pts) {
        double sx = 0.0;
        double sy = 0.0;
        for (PointDto p : pts) {
            sx += p.x();
            sy += p.y();
        }
        return new PointDto(sx / pts.size(), sy / pts.size());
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
     * Axis-aligned 2D bounding box helper.
     *
     * @param minX minimum X coordinate
     * @param minY minimum Y coordinate
     * @param maxX maximum X coordinate
     * @param maxY maximum Y coordinate
     */
    private record BBox(double minX, double minY, double maxX, double maxY) {

        /**
         * Returns bounding box width.
         *
         * @return width span
         */
        double width() {
            return maxX - minX;
        }

        /**
         * Returns bounding box height.
         *
         * @return height span
         */
        double height() {
            return maxY - minY;
        }

        /**
         * Returns bounding box horizontal center.
         *
         * @return center X coordinate
         */
        double centerX() {
            return (minX + maxX) / 2.0;
        }

        /**
         * Returns bounding box vertical center.
         *
         * @return center Y coordinate
         */
        double centerY() {
            return (minY + maxY) / 2.0;
        }
    }

    /**
     * Internal stroke match evaluation outcome.
     *
     * @param matched whether the stroke passed validation
     * @param score similarity score
     * @param reason diagnostic reason code
     * @param hintDx optional horizontal centroid nudge offset
     * @param hintDy optional vertical centroid nudge offset
     */
    private record StrokeEval(boolean matched, double score, String reason, Double hintDx, Double hintDy) {
    }
}
