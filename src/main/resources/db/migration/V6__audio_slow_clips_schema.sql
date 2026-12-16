ALTER TABLE audio_clips ADD COLUMN slow_file_path TEXT;
ALTER TABLE audio_clips ADD COLUMN slow_duration_ms INTEGER;
ALTER TABLE audio_clips ADD COLUMN slow_sha256 TEXT;
ALTER TABLE audio_clips ADD COLUMN sample_rate_hz INTEGER;
