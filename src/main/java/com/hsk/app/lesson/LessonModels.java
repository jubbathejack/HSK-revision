package com.hsk.app.lesson;

import com.hsk.app.dictionary.DictionaryModels.HskEntrySummary;
import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for HSK 3.0 thematic lessons.
 */
public final class LessonModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private LessonModels() {
        // Container class.
    }

    /**
     * Annotated sentence illustrating a lesson grammar point.
     *
     * @param chinese Simplified Chinese example sentence
     * @param pinyin tone-marked pinyin transcription
     * @param english English translation
     * @param audioClipKey deterministic offline audio clip key, or {@code null} if unavailable
     */
    public record GrammarExampleDto(String chinese, String pinyin, String english, String audioClipKey) {
    }

    /**
     * Structured grammar note included in a lesson.
     *
     * @param title concise grammar topic heading
     * @param pattern structural formula or pattern
     * @param explanation brief learner explanation
     * @param examples annotated example sentences
     */
    public record GrammarNoteDto(
            String title,
            String pattern,
            String explanation,
            List<GrammarExampleDto> examples) {
    }

    /**
     * Learner progress state for an individual lesson.
     *
     * @param status lifecycle status ({@code not_started}, {@code in_progress}, or {@code completed})
     * @param currentStep zero-based stepper index ({@code 0..4})
     * @param vocabReviewed whether vocabulary step has been reviewed
     * @param grammarReviewed whether grammar and phrases step has been reviewed
     * @param handwritingPassedChars list of new characters passed in strict stroke-order drill
     * @param bestQuizScore best checkpoint quiz score in {@code [0.0, 1.0]}
     * @param attemptsCount total checkpoint quiz attempts
     * @param completedAt ISO-8601 completion timestamp, or {@code null}
     */
    public record LessonProgressDto(
            String status,
            int currentStep,
            boolean vocabReviewed,
            boolean grammarReviewed,
            List<String> handwritingPassedChars,
            double bestQuizScore,
            int attemptsCount,
            String completedAt) {
    }

    /**
     * Summary representation of a lesson shown in the curriculum directory.
     *
     * @param id lesson primary key
     * @param slug stable portable lesson identifier
     * @param hskLevel HSK 3.0 level (1–9)
     * @param lessonNumber one-based order within the level
     * @param title lesson title
     * @param summary short description of the lesson theme
     * @param estimatedMinutes estimated completion duration in minutes
     * @param wordCount number of vocabulary entries taught in the lesson
     * @param newCharCount number of characters introduced for the first time in this lesson
     * @param progress learner progress snapshot for this lesson
     */
    public record LessonSummaryDto(
            long id,
            String slug,
            int hskLevel,
            int lessonNumber,
            String title,
            String summary,
            int estimatedMinutes,
            int wordCount,
            int newCharCount,
            LessonProgressDto progress) {
    }

    /**
     * Response listing lessons alongside curriculum completion counts and next recommendation.
     *
     * @param nextRecommendedLessonId ID of the recommended lesson to start or resume, or {@code null}
     * @param totalLessons total lessons matching the filter
     * @param completedLessons completed lessons matching the filter
     * @param lessons ordered lesson summaries
     */
    public record LessonListResponse(
            Long nextRecommendedLessonId,
            int totalLessons,
            int completedLessons,
            List<LessonSummaryDto> lessons) {
    }

    /**
     * Character metadata for the lesson's strict handwriting drill step.
     *
     * @param character single UTF-8 CJK character
     * @param strokeCount expected stroke count
     * @param radical Kangxi radical
     * @param decomposition IDS structural decomposition
     * @param isNewInLesson {@code true} if first introduced in this lesson
     * @param passedInLesson {@code true} if already passed inside this lesson's drill
     */
    public record LessonCharacterDto(
            String character,
            int strokeCount,
            String radical,
            String decomposition,
            boolean isNewInLesson,
            boolean passedInLesson) {
    }

    /**
     * Complete payload for rendering the 5-step guided lesson player.
     *
     * @param id lesson primary key
     * @param slug stable portable lesson slug
     * @param hskLevel HSK 3.0 level
     * @param lessonNumber one-based unit number within the level
     * @param title lesson title
     * @param summary lesson summary
     * @param estimatedMinutes estimated duration in minutes
     * @param objectives learning objectives list
     * @param grammarNotes grammar note cards
     * @param entries ordered HSK vocabulary entries for this lesson
     * @param characters unique characters appearing in this lesson's vocabulary
     * @param phrases contextual example phrases curated for this lesson
     * @param progress current learner progress for this lesson
     */
    public record LessonDetailDto(
            long id,
            String slug,
            int hskLevel,
            int lessonNumber,
            String title,
            String summary,
            int estimatedMinutes,
            List<String> objectives,
            List<GrammarNoteDto> grammarNotes,
            List<HskEntrySummary> entries,
            List<LessonCharacterDto> characters,
            List<PhraseDto> phrases,
            LessonProgressDto progress) {
    }

    /**
     * Request updating stepper state or recording a passed handwriting character inside a lesson.
     *
     * @param currentStep optional zero-based step index ({@code 0..4})
     * @param vocabReviewed optional vocabulary completion flag
     * @param grammarReviewed optional grammar completion flag
     * @param passedHandwritingChar optional single character passed in strict stroke-order drill
     */
    public record UpdateLessonProgressRequest(
            @Min(0) @Max(4) Integer currentStep,
            Boolean vocabReviewed,
            Boolean grammarReviewed,
            @Size(min = 1, max = 4) String passedHandwritingChar) {
    }

    /**
     * Request enrolling all vocabulary entries of a lesson into spaced-repetition flashcards.
     *
     * @param cardTypes list of card modes to enroll ({@code recognition}, {@code recall}, {@code handwriting},
     *                  {@code dictation}, {@code listening}, {@code speaking}, {@code cloze}, or {@code tone_draw})
     */
    public record LessonEnrollSrsRequest(
            @NotEmpty @Size(max = 8) List<@Pattern(
                    regexp = "recognition|recall|handwriting|dictation|listening|speaking|cloze|tone_draw") String> cardTypes) {
    }

    /**
     * Optional request body when starting a lesson checkpoint quiz to retry only missed entries.
     *
     * @param retryEntryIds optional subset of lesson entry IDs to drill exclusively
     */
    public record StartLessonQuizRequest(
            @Size(max = 20) List<@Min(1) Long> retryEntryIds) {
    }

    /**
     * Result returned after enrolling a lesson's vocabulary into SRS flashcards.
     *
     * @param lessonId lesson primary key
     * @param enrolledCount number of newly created SRS cards
     */
    public record LessonEnrollSrsResponse(long lessonId, int enrolledCount) {
    }

    /**
     * Grading result returned after submitting a lesson checkpoint quiz.
     *
     * @param quizResult detailed per-question quiz results
     * @param passedCheckpoint {@code true} if the score met or exceeded {@code passThreshold}
     * @param passThreshold minimum required score fraction to complete the lesson
     * @param updatedProgress updated lesson progress snapshot
     */
    public record LessonQuizSubmitResponse(
            SubmitQuizResponse quizResult,
            boolean passedCheckpoint,
            double passThreshold,
            LessonProgressDto updatedProgress) {
    }
}
