/**
 * Interactive 1024x1024 Pointer-Events handwriting canvas controller tailored for
 * iPad (touch + Apple Pencil), iPhone, and desktop pointers.
 */
export class HanziCanvas {
  /**
   * @param {HTMLCanvasElement} canvas
   * @param {{ onStrokeComplete?: (strokeIndex: number, points: Array<{x:number,y:number}>) => void }} [hooks]
   */
  constructor(canvas, hooks = {}) {
    this.canvas = canvas;
    this.ctx = canvas.getContext('2d');
    this.hooks = hooks;

    this.gridStyle = 'mizige'; // 'mizige' | 'tianzige' | 'none'
    this.showGuide = true;
    this.svgPaths = [];
    this.medians = [];

    this.strokes = []; // Array of { points: [{x, y, p}], status: 'neutral'|'ok'|'bad' }
    this.activeStroke = null;
    this.activePointerId = null;
    this.animatingIndex = -1;
    this.animTimer = null;

    this.bindEvents();
    this.render();
  }

  /**
   * Loads character SVG stroke paths and canonical medians onto the canvas.
   * @param {{ svgPaths?: string[], medians?: Array<Array<{x:number,y:number}>> } | null} charData
   */
  setCharacter(charData) {
    this.stopAnimation();
    this.svgPaths = charData?.svgPaths || [];
    this.medians = charData?.medians || [];
    this.clear();
  }

  /**
   * Toggles ghost guide rendering (on for Guided mode, off for Freehand Recall).
   * @param {boolean} visible
   */
  setShowGuide(visible) {
    this.showGuide = visible;
    this.render();
  }

  /**
   * Cycles between Mi-zi-ge, Tian-zi-ge, and blank practice grids.
   * @returns {string}
   */
  cycleGrid() {
    if (this.gridStyle === 'mizige') {
      this.gridStyle = 'tianzige';
    } else if (this.gridStyle === 'tianzige') {
      this.gridStyle = 'none';
    } else {
      this.gridStyle = 'mizige';
    }
    this.render();
    return this.gridStyle;
  }

  /**
   * Clears all user-drawn strokes.
   */
  clear() {
    this.strokes = [];
    this.activeStroke = null;
    this.activePointerId = null;
    this.render();
  }

  /**
   * Removes the most recently drawn stroke.
   */
  undo() {
    if (this.strokes.length > 0) {
      this.strokes.pop();
      this.render();
    }
  }

  /**
   * Marks a stroke index with validation status ('ok' | 'bad' | 'neutral').
   * @param {number} index
   * @param {'ok'|'bad'|'neutral'} status
   */
  setStrokeStatus(index, status) {
    if (this.strokes[index]) {
      this.strokes[index].status = status;
      this.render();
    }
  }

  /**
   * Removes the last stroke if a guided stroke failed strict order validation.
   */
  rejectLastStroke() {
    if (this.strokes.length > 0) {
      this.strokes.pop();
      this.render();
    }
  }

  /**
   * Returns user strokes in canonical 1024x1024 format expected by the Java backend.
   * @returns {Array<Array<{x: number, y: number}>>}
   */
  getCanonicalStrokes() {
    return this.strokes.map((s) => s.points.map((pt) => ({
      x: Math.round(pt.x * 10) / 10,
      y: Math.round(pt.y * 10) / 10,
    })));
  }

  /**
   * Returns current number of completed user strokes.
   * @returns {number}
   */
  getStrokeCount() {
    return this.strokes.length;
  }

  /**
   * Plays a step-by-step animation highlighting strokes 1..N in strict order.
   */
  playStrokeOrderAnimation() {
    this.stopAnimation();
    if (this.svgPaths.length === 0) {
      return;
    }
    this.animatingIndex = 0;
    this.render();
    this.animTimer = window.setInterval(() => {
      this.animatingIndex += 1;
      if (this.animatingIndex >= this.svgPaths.length) {
        this.stopAnimation();
      } else {
        this.render();
      }
    }, 650);
  }

  /**
   * Stops any running stroke-order animation.
   */
  stopAnimation() {
    if (this.animTimer !== null) {
      window.clearInterval(this.animTimer);
      this.animTimer = null;
    }
    this.animatingIndex = -1;
    this.render();
  }

  /**
   * Binds Pointer Events with touch-action suppression for iPad & iPhone Safari.
   */
  bindEvents() {
    const toCanvasPoint = (ev) => {
      const rect = this.canvas.getBoundingClientRect();
      const x = ((ev.clientX - rect.left) / rect.width) * 1024;
      const y = ((ev.clientY - rect.top) / rect.height) * 1024;
      const p = ev.pressure && ev.pressure > 0 ? ev.pressure : 0.5;
      return {
        x: Math.max(-128, Math.min(1152, x)),
        y: Math.max(-128, Math.min(1152, y)),
        p,
      };
    };

    this.canvas.addEventListener('pointerdown', (ev) => {
      if (this.activePointerId !== null) {
        return;
      }
      ev.preventDefault();
      this.stopAnimation();
      this.activePointerId = ev.pointerId;
      if (this.canvas.setPointerCapture) {
        try {
          this.canvas.setPointerCapture(ev.pointerId);
        } catch (_) {
          // Ignore capture errors on synthetic pointers
        }
      }
      const pt = toCanvasPoint(ev);
      this.activeStroke = { points: [pt], status: 'neutral' };
      this.render();
    });

    this.canvas.addEventListener('pointermove', (ev) => {
      if (ev.pointerId !== this.activePointerId || !this.activeStroke) {
        return;
      }
      ev.preventDefault();
      const pt = toCanvasPoint(ev);
      const pts = this.activeStroke.points;
      const last = pts[pts.length - 1];
      if (Math.hypot(pt.x - last.x, pt.y - last.y) >= 4) {
        pts.push(pt);
        this.render();
      }
    });

    const finishStroke = (ev) => {
      if (ev.pointerId !== this.activePointerId || !this.activeStroke) {
        return;
      }
      ev.preventDefault();
      const pts = this.activeStroke.points;
      this.activeStroke = null;
      this.activePointerId = null;

      if (pts.length >= 2) {
        const strokeIndex = this.strokes.length;
        this.strokes.push({ points: pts, status: 'neutral' });
        this.render();
        if (this.hooks.onStrokeComplete) {
          this.hooks.onStrokeComplete(
            strokeIndex,
            pts.map((pt) => ({ x: Math.round(pt.x * 10) / 10, y: Math.round(pt.y * 10) / 10 })),
          );
        }
      } else {
        this.render();
      }
    };

    this.canvas.addEventListener('pointerup', finishStroke);
    this.canvas.addEventListener('pointercancel', finishStroke);
  }

  /**
   * Redraws grid, ghost strokes, animation highlight, and user ink strokes.
   */
  render() {
    const ctx = this.ctx;
    ctx.clearRect(0, 0, 1024, 1024);

    this.drawGrid(ctx);
    this.drawGuidePaths(ctx);

    for (const stroke of this.strokes) {
      this.drawUserStroke(ctx, stroke.points, stroke.status);
    }
    if (this.activeStroke) {
      this.drawUserStroke(ctx, this.activeStroke.points, 'neutral');
    }
  }

  /**
   * Draws Mǐzìgé or Tiánzìgé character reference lines.
   * @param {CanvasRenderingContext2D} ctx
   */
  drawGrid(ctx) {
    if (this.gridStyle === 'none') {
      return;
    }
    ctx.save();
    ctx.strokeStyle = '#e4ddd0';
    ctx.lineWidth = 3;
    ctx.setLineDash([14, 12]);

    // Crosshairs
    ctx.beginPath();
    ctx.moveTo(512, 0);
    ctx.lineTo(512, 1024);
    ctx.moveTo(0, 512);
    ctx.lineTo(1024, 512);
    ctx.stroke();

    if (this.gridStyle === 'mizige') {
      ctx.beginPath();
      ctx.moveTo(0, 0);
      ctx.lineTo(1024, 1024);
      ctx.moveTo(1024, 0);
      ctx.lineTo(0, 1024);
      ctx.stroke();
    }
    ctx.restore();
  }

  /**
   * Renders Make Me a Hanzi ghost calligraphy shapes and next-stroke cue.
   * @param {CanvasRenderingContext2D} ctx
   */
  drawGuidePaths(ctx) {
    if (this.svgPaths.length === 0) {
      return;
    }
    ctx.save();
    // Make Me a Hanzi coordinates are Y-up with baseline y=900
    ctx.translate(0, 900);
    ctx.scale(1, -1);

    if (this.showGuide) {
      for (let i = 0; i < this.svgPaths.length; i++) {
        const path = new Path2D(this.svgPaths[i]);
        if (i === this.animatingIndex) {
          ctx.fillStyle = 'rgba(180, 43, 35, 0.72)';
        } else if (i < this.strokes.length) {
          ctx.fillStyle = 'rgba(31, 122, 76, 0.14)';
        } else if (i === this.strokes.length && this.animatingIndex < 0) {
          ctx.fillStyle = 'rgba(180, 43, 35, 0.25)';
        } else {
          ctx.fillStyle = 'rgba(120, 110, 98, 0.14)';
        }
        ctx.fill(path);
      }
    } else if (this.animatingIndex >= 0) {
      for (let i = 0; i <= this.animatingIndex && i < this.svgPaths.length; i++) {
        const path = new Path2D(this.svgPaths[i]);
        ctx.fillStyle = i === this.animatingIndex
          ? 'rgba(180, 43, 35, 0.72)'
          : 'rgba(120, 110, 98, 0.25)';
        ctx.fill(path);
      }
    }
    ctx.restore();

    // Draw stroke start dot for next expected stroke in Guided mode
    const nextIdx = this.animatingIndex >= 0 ? this.animatingIndex : this.strokes.length;
    if ((this.showGuide || this.animatingIndex >= 0) && this.medians[nextIdx]?.length >= 2) {
      const start = this.medians[nextIdx][0];
      const nextPt = this.medians[nextIdx][1];
      ctx.save();
      ctx.fillStyle = '#b42b23';
      ctx.beginPath();
      ctx.arc(start.x, start.y, 16, 0, Math.PI * 2);
      ctx.fill();

      ctx.fillStyle = '#ffffff';
      ctx.font = 'bold 18px sans-serif';
      ctx.textAlign = 'center';
      ctx.textBaseline = 'middle';
      ctx.fillText(String(nextIdx + 1), start.x, start.y + 1);

      // Subtle direction indicator
      ctx.strokeStyle = 'rgba(180, 43, 35, 0.55)';
      ctx.lineWidth = 6;
      ctx.beginPath();
      ctx.moveTo(start.x, start.y);
      ctx.lineTo(nextPt.x, nextPt.y);
      ctx.stroke();
      ctx.restore();
    }
  }

  /**
   * Renders a user-drawn polyline with pressure-sensitive thickness.
   * @param {CanvasRenderingContext2D} ctx
   * @param {Array<{x:number,y:number,p:number}>} points
   * @param {'neutral'|'ok'|'bad'} status
   */
  drawUserStroke(ctx, points, status) {
    if (points.length < 2) {
      return;
    }
    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.strokeStyle = status === 'ok' ? '#1f7a4c' : status === 'bad' ? '#b91c1c' : '#1f1c18';

    for (let i = 1; i < points.length; i++) {
      const prev = points[i - 1];
      const curr = points[i];
      const pressure = curr.p || 0.5;
      ctx.lineWidth = 18 + pressure * 24;
      ctx.beginPath();
      ctx.moveTo(prev.x, prev.y);
      ctx.lineTo(curr.x, curr.y);
      ctx.stroke();
    }
    ctx.restore();
  }
}
