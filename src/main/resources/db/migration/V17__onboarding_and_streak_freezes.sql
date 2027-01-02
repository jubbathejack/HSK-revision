-- Phase 2D: Onboarding preferences, target HSK goal, exam date, and earned streak freezes.
ALTER TABLE user_settings ADD COLUMN onboarding_completed INTEGER NOT NULL DEFAULT 0;
ALTER TABLE user_settings ADD COLUMN target_hsk_level INTEGER NOT NULL DEFAULT 1;
ALTER TABLE user_settings ADD COLUMN target_exam_date TEXT;
ALTER TABLE user_settings ADD COLUMN daily_minutes_goal INTEGER NOT NULL DEFAULT 15;
ALTER TABLE user_settings ADD COLUMN streak_freezes_available INTEGER NOT NULL DEFAULT 1;
ALTER TABLE user_settings ADD COLUMN streak_freezes_used_json TEXT NOT NULL DEFAULT '[]';
