/**
 * Shared client-side Mandarin stroke matcher mirroring StrictStrokeMatcher.java for
 * zero-latency Skritter-style live per-stroke recognition in canonical 1024x1024 canvas space.
 */

const RESAMPLE_POINTS = 24;
const GUIDED_MAX_MEAN_DIST = 195;
const FREEHAND_MAX_MEAN_DIST = 245;
const GUIDED_MAX_ENDPOINT_DIST = 260;
const FREEHAND_MAX_ENDPOINT_DIST = 300;
const GUIDED_MIN_LEN_RATIO = 0.35;
const GUIDED_MAX_LEN_RATIO = 2.40;
const FREEHAND_MIN_LEN_RATIO = 0.30;
const FREEHAND_MAX_LEN_RATIO = 2.65;
const GUIDED_MIN_DIR_COS = 0.30;
const FREEHAND_MIN_DIR_COS = 0.22;
const GUIDED_MIN_HALF_COS = -0.15;
const FREEHAND_MIN_HALF_COS = -0.25;

/**
 * Computes Euclidean distance between two points.
 * @param {{x: number, y: number}} a
 * @param {{x: number, y: number}} b
 * @returns {number}
 */
export function pointDistance(a, b) {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

/**
 * Computes total Euclidean arc length of a polyline.
 * @param {Array<{x: number, y: number}>} pts
 * @returns {number}
 */
export function polylineLength(pts) {
  if (!Array.isArray(pts) || pts.length < 2) {
    return 0;
  }
  let len = 0;
  for (let i = 1; i < pts.length; i += 1) {
    len += pointDistance(pts[i - 1], pts[i]);
  }
  return len;
}

/**
 * Resamples a polyline into equidistant points along its arc length.
 * @param {Array<{x: number, y: number}>} raw
 * @param {number} count
 * @returns {Array<{x: number, y: number}>}
 */
function resamplePolyline(raw, count) {
  const total = polylineLength(raw);
  if (total < 1e-6) {
    return Array.from({ length: count }, () => ({ x: raw[0].x, y: raw[0].y }));
  }
  const step = total / (count - 1);
  const src = raw.map((p) => ({ x: p.x, y: p.y }));
  const dst = [src[0]];
  let acc = 0;
  let i = 1;
  while (i < src.length && dst.length < count) {
    const prev = src[i - 1];
    const curr = src[i];
    const seg = pointDistance(prev, curr);
    if (acc + seg >= step && seg > 1e-6) {
      const r = (step - acc) / seg;
      const interp = {
        x: prev.x + r * (curr.x - prev.x),
        y: prev.y + r * (curr.y - prev.y),
      };
      dst.push(interp);
      src[i - 1] = interp;
      acc = 0;
    } else {
      acc += seg;
      i += 1;
    }
  }
  while (dst.length < count) {
    dst.push(src[src.length - 1]);
  }
  return dst;
}

/**
 * Computes cosine similarity between vector a0->a1 and vector b0->b1.
 * @param {{x: number, y: number}} a0
 * @param {{x: number, y: number}} a1
 * @param {{x: number, y: number}} b0
 * @param {{x: number, y: number}} b1
 * @returns {number}
 */
function directionCosine(a0, a1, b0, b1) {
  const ax = a1.x - a0.x;
  const ay = a1.y - a0.y;
  const bx = b1.x - b0.x;
  const by = b1.y - b0.y;
  const mag = Math.hypot(ax, ay) * Math.hypot(bx, by);
  if (mag < 1e-6) {
    return 1;
  }
  return (ax * bx + ay * by) / mag;
}

/**
 * Detects the dominant corner/turning-point vertex index when the bend exceeds ~35 degrees.
 * @param {Array<{x: number, y: number}>} pts
 * @returns {number}
 */
function findTurningPointIndex(pts) {
  if (pts.length < 8) {
    return -1;
  }
  let minCos = 0.82;
  let bestIdx = -1;
  for (let i = 3; i <= pts.length - 4; i += 1) {
    const cos = directionCosine(pts[i - 2], pts[i], pts[i], pts[i + 2]);
    if (cos < minCos) {
      minCos = cos;
      bestIdx = i;
    }
  }
  return bestIdx;
}

/**
 * Computes the arithmetic centroid of a list of points.
 * @param {Array<{x: number, y: number}>} pts
 * @returns {{x: number, y: number}}
 */
function centroid(pts) {
  let sx = 0;
  let sy = 0;
  for (const p of pts) {
    sx += p.x;
    sy += p.y;
  }
  return { x: sx / pts.length, y: sy / pts.length };
}

/**
 * Formats a concise human-readable diagnostic message for a stroke check failure reason.
 * @param {number} strokeIndex zero-based stroke index
 * @param {string} reason diagnostic code
 * @returns {string}
 */
export function formatStrokeFailureMessage(strokeIndex, reason) {
  const n = strokeIndex + 1;
  switch (reason) {
    case 'ok':
      return `Stroke ${n} matched.`;
    case 'wrong_direction':
      return `Stroke ${n} was drawn in the wrong direction or out of order.`;
    case 'wrong_length':
      return `Stroke ${n} length does not match the expected stroke.`;
    case 'too_short':
      return `Stroke ${n} was too short — draw across the full stroke path.`;
    case 'extra_stroke':
      return 'All expected strokes for this character are already complete.';
    default:
      return `Stroke ${n} did not match expected stroke order or position.`;
  }
}

/**
 * Validates one user-drawn stroke against the canonical median polyline in 1024x1024 canvas space.
 * @param {Array<{x: number, y: number}>} rawUser
 * @param {Array<{x: number, y: number}>} rawCanon
 * @param {'guided' | 'freehand'} [mode]
 * @returns {{
 *   matched: boolean,
 *   score: number,
 *   reason: string,
 *   message: string,
 *   hintDx: number | null,
 *   hintDy: number | null
 * }}
 */
export function matchSingleStrokeClient(rawUser, rawCanon, mode = 'guided') {
  const freehand = mode === 'freehand';
  if (!Array.isArray(rawUser) || rawUser.length < 2 || !Array.isArray(rawCanon) || rawCanon.length < 2) {
    return {
      matched: false,
      score: 0,
      reason: 'too_short',
      message: 'Stroke was too short.',
      hintDx: null,
      hintDy: null,
    };
  }
  const userLen = polylineLength(rawUser);
  const canonLen = polylineLength(rawCanon);
  if (canonLen < 1) {
    return {
      matched: false,
      score: 0,
      reason: 'invalid_canonical',
      message: 'Canonical stroke data is unavailable.',
      hintDx: null,
      hintDy: null,
    };
  }

  const minLenRatio = freehand ? FREEHAND_MIN_LEN_RATIO : GUIDED_MIN_LEN_RATIO;
  const maxLenRatio = freehand ? FREEHAND_MAX_LEN_RATIO : GUIDED_MAX_LEN_RATIO;
  const lengthRatio = userLen / canonLen;
  if (lengthRatio < minLenRatio || lengthRatio > maxLenRatio) {
    return {
      matched: false,
      score: 0.15,
      reason: 'wrong_length',
      message: 'Stroke length does not match the expected stroke.',
      hintDx: null,
      hintDy: null,
    };
  }

  const user = resamplePolyline(rawUser, RESAMPLE_POINTS);
  const canon = resamplePolyline(rawCanon, RESAMPLE_POINTS);

  const dirCos = directionCosine(user[0], user[user.length - 1], canon[0], canon[canon.length - 1]);
  const endToEndCanon = pointDistance(canon[0], canon[canon.length - 1]);
  const minDirCos = freehand ? FREEHAND_MIN_DIR_COS : GUIDED_MIN_DIR_COS;
  if (endToEndCanon > 40 && dirCos < minDirCos) {
    return {
      matched: false,
      score: Math.max(0, Math.round(dirCos * 400) / 1000),
      reason: 'wrong_direction',
      message: 'Drawn in the wrong direction or out of order.',
      hintDx: null,
      hintDy: null,
    };
  }

  const canonCorner = findTurningPointIndex(canon);
  const userCorner = findTurningPointIndex(user);
  const splitCanon = canonCorner >= 0 ? canonCorner : Math.floor(RESAMPLE_POINTS / 2);
  const splitUser = canonCorner >= 0 ? (userCorner >= 0 ? userCorner : splitCanon) : Math.floor(RESAMPLE_POINTS / 2);
  const firstHalfCos = directionCosine(user[0], user[splitUser], canon[0], canon[splitCanon]);
  const secondHalfCos = directionCosine(
    user[splitUser],
    user[user.length - 1],
    canon[splitCanon],
    canon[canon.length - 1],
  );
  const minHalfCos = freehand ? FREEHAND_MIN_HALF_COS : GUIDED_MIN_HALF_COS;
  if (firstHalfCos < minHalfCos || secondHalfCos < minHalfCos) {
    return {
      matched: false,
      score: 0.25,
      reason: 'wrong_direction',
      message: 'Drawn in the wrong direction or out of order.',
      hintDx: null,
      hintDy: null,
    };
  }

  let distSum = 0;
  for (let i = 0; i < RESAMPLE_POINTS; i += 1) {
    distSum += pointDistance(user[i], canon[i]);
  }
  const meanDist = distSum / RESAMPLE_POINTS;
  const startDist = pointDistance(user[0], canon[0]);
  const endDist = pointDistance(user[user.length - 1], canon[canon.length - 1]);
  const maxMeanDist = freehand ? FREEHAND_MAX_MEAN_DIST : GUIDED_MAX_MEAN_DIST;
  const maxEndpointDist = freehand ? FREEHAND_MAX_ENDPOINT_DIST : GUIDED_MAX_ENDPOINT_DIST;

  const normalizedScore = Math.max(0, 1 - (meanDist / (maxMeanDist * 1.45)));
  const roundedScore = Math.round(normalizedScore * 1000) / 1000;

  if (meanDist > maxMeanDist || startDist > maxEndpointDist || endDist > maxEndpointDist) {
    const uCenter = centroid(user);
    const cCenter = centroid(canon);
    return {
      matched: false,
      score: roundedScore,
      reason: 'wrong_position',
      message: 'Did not match expected stroke position.',
      hintDx: Math.round((cCenter.x - uCenter.x) * 10) / 10,
      hintDy: Math.round((cCenter.y - uCenter.y) * 10) / 10,
    };
  }

  return {
    matched: true,
    score: roundedScore,
    reason: 'ok',
    message: 'Stroke matched.',
    hintDx: null,
    hintDy: null,
  };
}
