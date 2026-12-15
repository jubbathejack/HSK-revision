package com.hsk.app.practice;

import com.hsk.app.handwriting.HandwritingModels.PointDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for HSK 3.0 practice quizzes.
 */
public final class PracticeModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private PracticeModels() {
        // Container class.
    }

    /**
     * Request starting a new practice quiz session.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9, or {@code 1..7})
     * @param mode quiz mode ({@code mixed}, {@code hanzi_to_meaning}, {@code meaning_to_hanzi},
     *             {@code cloze}, {@code tone}, {@code handwriting}, {@code listening}, or {@code speaking})
     * @param count number of questions to generate (1–30)
     * @param focusWeak whether to prioritize weak items from SRS/quizzes/handwriting
     */
    public record StartQuizRequest(
            @Min(0) @Max(9) int level,
            @NotBlank @Pattern(
                    regexp = "mixed|hanzi_to_meaning|meaning_to_hanzi|cloze|tone|handwriting|listening|speaking")
            String mode,
            @Min(1) @Max(30) int count,
            boolean focusWeak) {
    }

    /**
     * Single generated question delivered to the client (without exposing the expected answer).
     *
     * @param entryId linked HSK entry ID
     * @param questionType concrete question format
     * @param promptText main question prompt
     * @param hintText secondary hint (e.g., pinyin or English translation)
     * @param options multiple-choice options, or empty for handwriting questions
     * @param targetCharacter single CJK character for {@code handwriting} prompts, or {@code null}
     * @param audioClipKey deterministic offline audio clip key for audio playback, or {@code null}
     */
    public record QuizQuestionDto(
            long entryId,
            String questionType,
            String promptText,
            String hintText,
            List<String> options,
            String targetCharacter,
            String audioClipKey) {
    }

    /**
     * Started quiz session payload containing generated questions.
     *
     * @param sessionId persisted quiz session ID
     * @param levelFilter HSK level filter used
     * @param quizMode requested quiz mode
     * @param questions generated questions
     */
    public record QuizSessionDto(
            long sessionId,
            int levelFilter,
            String quizMode,
            List<QuizQuestionDto> questions) {
    }

    /**
     * Single learner answer submitted for grading.
     *
     * @param entryId HSK entry ID
     * @param questionType question format
     * @param promptText original question prompt
     * @param submittedAnswer selected option text (or {@code "handwriting"} / {@code "speaking"})
     * @param strokes optional captured strokes when {@code questionType} is {@code handwriting}
     * @param targetCharacter optional target character for {@code handwriting} questions
     * @param speechAttemptId optional persisted speech attempt ID for {@code speaking} questions
     */
    public record QuizAnswerSubmission(
            @Min(1) long entryId,
            @NotBlank @Pattern(
                    regexp = "hanzi_to_meaning|meaning_to_hanzi|cloze|tone|handwriting|listening|speaking")
            String questionType,
            @NotBlank @Size(max = 300) String promptText,
            @Size(max = 300) String submittedAnswer,
            @Size(max = 64) List<@NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto>> strokes,
            @Size(max = 4) String targetCharacter,
            @Min(1) Long speechAttemptId) {
    }

    /**
     * Batch submission grading all answers in a quiz session.
     *
     * @param sessionId quiz session ID
     * @param answers ordered list of learner answers
     */
    public record SubmitQuizRequest(
            @Min(1) long sessionId,
            @NotEmpty @Size(max = 30) List<@Valid QuizAnswerSubmission> answers) {
    }

    /**
     * Per-question grading result returned to the learner.
     *
     * @param entryId HSK entry ID
     * @param questionType question format
     * @param correct whether the answer was graded correct
     * @param expectedAnswer canonical expected answer
     * @param submittedAnswer learner's submitted answer
     * @param explanation brief explanation (word, pinyin, definition)
     */
    public record QuizAnswerResult(
            long entryId,
            String questionType,
            boolean correct,
            String expectedAnswer,
            String submittedAnswer,
            String explanation) {
    }

    /**
     * Aggregate grading summary for a completed quiz session.
     *
     * @param sessionId quiz session ID
     * @param totalQuestions total questions graded
     * @param correctCount number of correct answers
     * @param score score fraction in {@code [0.0, 1.0]}
     * @param results per-question feedback
     */
    public record SubmitQuizResponse(
            long sessionId,
            int totalQuestions,
            int correctCount,
            double score,
            List<QuizAnswerResult> results) {
    }
}
