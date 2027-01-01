-- Phase 2C: Per-stroke failure tracking on handwriting attempts for weak-stroke diagnostics.
ALTER TABLE handwriting_attempts ADD COLUMN failed_stroke_indices_json TEXT;
