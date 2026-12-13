CREATE TABLE IF NOT EXISTS audio_clips (
    clip_key TEXT PRIMARY KEY,
    target_type TEXT NOT NULL,
    chinese_text TEXT NOT NULL,
    pinyin_numbered TEXT NOT NULL,
    file_path TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    duration_ms INTEGER NOT NULL,
    source TEXT NOT NULL,
    sha256 TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_audio_clips_target ON audio_clips(target_type, chinese_text);

ALTER TABLE hsk_entry_readings ADD COLUMN audio_clip_key TEXT REFERENCES audio_clips(clip_key);
ALTER TABLE example_phrases ADD COLUMN audio_clip_key TEXT REFERENCES audio_clips(clip_key);

CREATE INDEX IF NOT EXISTS idx_readings_audio_key ON hsk_entry_readings(audio_clip_key);
CREATE INDEX IF NOT EXISTS idx_phrases_audio_key ON example_phrases(audio_clip_key);
