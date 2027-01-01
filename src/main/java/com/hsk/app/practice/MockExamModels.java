package com.hsk.app.practice;

import com.hsk.app.practice.PracticeModels.QuizAnswerResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for timed mock HSK 3.0 mini-exams.
 */
public final class MockExamModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private MockExamModels() {
        // Container class.
    }

    /**
     * Request starting a new timed mock HSK exam for a specific HSK level.
     *
     * @param level HSK level ({@code 1..7}, where {@code 7} represents HSK 7–9)
     * @param questionCount optional requested question count ({@code 10..40}); uses level default when {@code null}
     * @param timeLimitSeconds optional time limit in seconds ({@code 60..3600}); uses level default when {@code null}
     */
    public record StartMockExamRequest(
            @Min(1) @Max(7) int level,
            @Min(10) @Max(40) Integer questionCount,
            @Min(60) @Max(3600) Integer timeLimitSeconds) {
    }

    /**
     * High-level summary of one exam section delivered inside {@link MockExamSessionDto}.
     *
     * @param section machine-readable section key ({@code listening}, {@code reading}, {@code cloze},
     *                {@code tone}, or {@code writing})
     * @param label human-readable section display label
     * @param questionCount number of questions allocated to this section
     */
    public record MockExamSectionSummary(
            String section,
            String label,
            int questionCount) {
    }

    /**
     * Single mock exam question delivered to the client without exposing the expected answer.
     *
     * @param questionIndex zero-based sequential question index within the exam
     * @param section machine-readable section key
     * @param sectionLabel human-readable section label
     * @param entryId linked HSK entry ID
     * @param questionType concrete question format ({@code listening}, {@code hanzi_to_meaning},
     *                     {@code meaning_to_hanzi}, {@code cloze}, {@code tone}, or {@code handwriting})
     * @param promptText main question prompt shown to the learner
     * @param hintText secondary prompt cue (e.g. English translation or pinyin)
     * @param options multiple-choice options, or empty for {@code handwriting} questions
     * @param audioClipKey deterministic offline audio clip key when available, or {@code null}
     * @param targetChar first target CJK character for {@code handwriting} questions, or {@code null}
     * @param targetWord full simplified Chinese word for {@code handwriting} questions, or {@code null}
     * @param targetCharacters ordered list of target CJK characters for {@code handwriting} questions, or empty
     * @param targetCharacterCount expected character count for {@code handwriting} questions, or {@code 0}
     */
    public record MockExamQuestionDto(
            int questionIndex,
            String section,
            String sectionLabel,
            long entryId,
            String questionType,
            String promptText,
            String hintText,
            List<String> options,
            String audioClipKey,
            String targetChar,
            String targetWord,
            List<String> targetCharacters,
            int targetCharacterCount) {
    }

    /**
     * Started timed mock HSK exam session payload.
     *
     * @param sessionId persisted {@code quiz_sessions.id}
     * @param hskLevel HSK level being tested ({@code 1..7})
     * @param timeLimitSeconds exam countdown duration in seconds
     * @param startedAt UTC ISO-8601 start timestamp
     * @param sections ordered list of section summaries present in this exam
     * @param questions ordered list of exam questions grouped by section
     */
    public record MockExamSessionDto(
            long sessionId,
            int hskLevel,
            int timeLimitSeconds,
            String startedAt,
            List<MockExamSectionSummary> sections,
            List<MockExamQuestionDto> questions) {
    }

    /**
     * Deferred batch submission grading a completed or timed-out mock HSK exam.
     *
     * @param sessionId persisted mock exam session ID
     * @param elapsedSeconds total learner elapsed time in seconds ({@code 0..7200})
     * @param answers submitted answers (missing or unanswered questions are graded as incorrect)
     */
    public record SubmitMockExamRequest(
            @Min(1) long sessionId,
            @Min(0) @Max(7200) int elapsedSeconds,
            @NotNull @Size(max = 40) List<@Valid QuizAnswerSubmission> answers) {
    }

    /**
     * Section-level accuracy breakdown computed on mock exam submission.
     *
     * @param section machine-readable section key
     * @param label human-readable section label
     * @param total total questions in this section
     * @param correct correct answers in this section
     * @param accuracy section accuracy fraction in {@code [0.0, 1.0]}
     */
    public record MockExamSectionScoreDto(
            String section,
            String label,
            int total,
            int correct,
            double accuracy) {
    }

    /**
     * Deduplicated missed vocabulary entry surfaced after mock exam grading for one-click SRS enrollment.
     *
     * @param entryId HSK entry ID
     * @param simplified simplified Chinese word
     * @param hskLevel HSK level ({@code 1..7})
     * @param primaryPinyin primary tone-marked pinyin
     * @param primaryDefinition primary English definition
     * @param section section where the entry was first missed
     */
    public record MissedEntryDto(
            long entryId,
            String simplified,
            int hskLevel,
            String primaryPinyin,
            String primaryDefinition,
            String section) {
    }

    /**
     * Complete graded mock HSK exam report returned by {@code POST /api/practice/mock-exam/submit}.
     *
     * @param sessionId persisted mock exam session ID
     * @param hskLevel HSK level tested ({@code 1..7})
     * @param totalQuestions total questions in the exam
     * @param correctCount total questions answered correctly
     * @param score overall accuracy fraction in {@code [0.0, 1.0]}
     * @param passed {@code true} when {@code score >= 0.60}
     * @param elapsedSeconds recorded elapsed duration in seconds
     * @param timeLimitSeconds configured time limit in seconds
     * @param sectionScores ordered per-section accuracy breakdown
     * @param results ordered per-question grading feedback
     * @param missedEntries deduplicated list of missed vocabulary entries for rapid SRS enrollment
     * @param timedOut {@code true} when server-observed or submitted elapsed time exceeded the limit plus 15s grace
     * @param scaledScore HSK 3.0 scaled score computed from {@code score * maxScaledScore}
     * @param maxScaledScore maximum HSK 3.0 scale points ({@code 200} for L1–2, {@code 300} for L3–9)
     */
    public record MockExamResultDto(
            long sessionId,
            int hskLevel,
            int totalQuestions,
            int correctCount,
            double score,
            boolean passed,
            int elapsedSeconds,
            int timeLimitSeconds,
            List<MockExamSectionScoreDto> sectionScores,
            List<QuizAnswerResult> results,
            List<MissedEntryDto> missedEntries,
            boolean timedOut,
            int scaledScore,
            int maxScaledScore) {

        /**
         * Backward-compatible constructor defaulting {@code timedOut} to {@code false} and deriving
         * HSK 3.0 scaled points.
         *
         * @param sessionId persisted mock exam session ID
         * @param hskLevel HSK level tested ({@code 1..7})
         * @param totalQuestions total questions in the exam
         * @param correctCount total questions answered correctly
         * @param score overall accuracy fraction in {@code [0.0, 1.0]}
         * @param passed {@code true} when {@code score >= 0.60}
         * @param elapsedSeconds recorded elapsed duration in seconds
         * @param timeLimitSeconds configured time limit in seconds
         * @param sectionScores ordered per-section accuracy breakdown
         * @param results ordered per-question grading feedback
         * @param missedEntries deduplicated missed vocabulary entries
         */
        public MockExamResultDto(
                long sessionId,
                int hskLevel,
                int totalQuestions,
                int correctCount,
                double score,
                boolean passed,
                int elapsedSeconds,
                int timeLimitSeconds,
                List<MockExamSectionScoreDto> sectionScores,
                List<QuizAnswerResult> results,
                List<MissedEntryDto> missedEntries) {
            this(sessionId, hskLevel, totalQuestions, correctCount, score, passed,
                    elapsedSeconds, timeLimitSeconds, sectionScores, results, missedEntries, false,
                    (int) Math.round(score * (hskLevel <= 2 ? 200 : 300)),
                    hskLevel <= 2 ? 200 : 300);
        }

        /**
         * Backward-compatible constructor deriving HSK 3.0 scaled points from {@code score} and {@code hskLevel}.
         *
         * @param sessionId persisted mock exam session ID
         * @param hskLevel HSK level tested ({@code 1..7})
         * @param totalQuestions total questions in the exam
         * @param correctCount total questions answered correctly
         * @param score overall accuracy fraction in {@code [0.0, 1.0]}
         * @param passed {@code true} when {@code score >= 0.60}
         * @param elapsedSeconds recorded elapsed duration in seconds
         * @param timeLimitSeconds configured time limit in seconds
         * @param sectionScores ordered per-section accuracy breakdown
         * @param results ordered per-question grading feedback
         * @param missedEntries deduplicated missed vocabulary entries
         * @param timedOut whether the attempt exceeded the time limit
         */
        public MockExamResultDto(
                long sessionId,
                int hskLevel,
                int totalQuestions,
                int correctCount,
                double score,
                boolean passed,
                int elapsedSeconds,
                int timeLimitSeconds,
                List<MockExamSectionScoreDto> sectionScores,
                List<QuizAnswerResult> results,
                List<MissedEntryDto> missedEntries,
                boolean timedOut) {
            this(sessionId, hskLevel, totalQuestions, correctCount, score, passed,
                    elapsedSeconds, timeLimitSeconds, sectionScores, results, missedEntries, timedOut,
                    (int) Math.round(score * (hskLevel <= 2 ? 200 : 300)),
                    hskLevel <= 2 ? 200 : 300);
        }
    }
}
