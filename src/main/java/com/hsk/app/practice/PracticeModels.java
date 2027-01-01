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
     * @param level optional HSK level filter ({@code 0} for all levels 1–9, or {@code 1..7}); defaults to {@code 0}
     *              when omitted and is ignored when {@code listId} is set
     * @param mode quiz mode ({@code mixed}, {@code hanzi_to_meaning}, {@code meaning_to_hanzi},
     *             {@code cloze}, {@code tone}, {@code handwriting}, {@code dictation}, {@code listening},
     *             {@code speaking}, {@code confusable_choice}, {@code confusable_handwriting},
     *             {@code sentence_reorder}, {@code measure_word}, or {@code polyphone})
     * @param count number of questions to generate (1–30)
     * @param focusWeak optional flag to prioritize weak items from SRS/quizzes/handwriting (defaults to {@code false})
     * @param listId optional custom word list ID scoping questions strictly to entries in that list
     */
    public record StartQuizRequest(
            @Min(0) @Max(9) Integer level,
            @NotBlank @Pattern(
                    regexp = "mixed|hanzi_to_meaning|meaning_to_hanzi|cloze|tone|handwriting|dictation|listening|speaking|confusable_choice|confusable_handwriting|sentence_reorder|measure_word|polyphone")
            String mode,
            @Min(1) @Max(30) int count,
            Boolean focusWeak,
            @Min(1) Long listId) {

        /**
         * Compact constructor defaulting omitted {@code level} to {@code 0} and {@code focusWeak} to {@code false}.
         *
         * @param level optional HSK level filter
         * @param mode quiz mode
         * @param count number of questions to generate
         * @param focusWeak optional weak-item focus flag
         * @param listId optional custom word list ID
         */
        public StartQuizRequest {
            if (level == null) {
                level = 0;
            }
            if (focusWeak == null) {
                focusWeak = Boolean.FALSE;
            }
        }

        /**
         * Backward-compatible constructor omitting the optional custom word list ID filter.
         *
         * @param level HSK level filter ({@code 0} for all levels 1–9, or {@code 1..7})
         * @param mode quiz mode
         * @param count number of questions to generate (1–30)
         * @param focusWeak whether to prioritize weak items from SRS/quizzes/handwriting
         */
        public StartQuizRequest(int level, String mode, int count, boolean focusWeak) {
            this(level, mode, count, focusWeak, null);
        }
    }

    /**
     * Request starting a targeted 2-character tone-pair or sandhi drill session.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9, or {@code 1..7})
     * @param firstTone canonical first-syllable tone ({@code 1..4})
     * @param secondTone canonical second-syllable tone ({@code 1..4})
     * @param drillMode drill question format ({@code speaking}, {@code listening}, or {@code tone})
     * @param sandhiRule optional sandhi rule key ({@code third_tone_sandhi}, {@code bu_sandhi},
     *                   {@code yi_to_t2}, or {@code yi_to_t4})
     * @param count number of drill questions to generate (1–20)
     */
    public record StartTonePairDrillRequest(
            @Min(0) @Max(9) int level,
            @Min(1) @Max(4) int firstTone,
            @Min(1) @Max(4) int secondTone,
            @NotBlank @Pattern(regexp = "speaking|listening|tone") String drillMode,
            @Size(max = 32) String sandhiRule,
            @Min(1) @Max(20) int count) {
    }

    /**
     * Single generated question delivered to the client (without exposing the expected answer).
     *
     * @param entryId linked HSK entry ID
     * @param questionType concrete question format
     * @param promptText main question prompt
     * @param hintText secondary hint (e.g., pinyin or English translation)
     * @param options multiple-choice options, or empty for handwriting/dictation/speaking questions
     * @param targetCharacter first single CJK character for {@code handwriting} prompts, or {@code null}
     * @param targetCharacters ordered list of CJK characters for {@code handwriting} prompts, or empty
     * @param targetCharacterCount expected character count for {@code handwriting} and {@code dictation} prompts
     * @param audioClipKey deterministic offline audio clip key for audio playback, or {@code null}
     */
    public record QuizQuestionDto(
            long entryId,
            String questionType,
            String promptText,
            String hintText,
            List<String> options,
            String targetCharacter,
            List<String> targetCharacters,
            int targetCharacterCount,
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
     * @param submittedAnswer selected option text (or {@code "handwriting"} / {@code "dictation"} /
     *                        {@code "confusable_handwriting"} / {@code "speaking"} / assembled Chinese sentence)
     * @param strokes optional captured strokes for single-character {@code handwriting} or {@code dictation}
     * @param targetCharacter optional target character for {@code handwriting} questions
     * @param speechAttemptId optional persisted speech attempt ID for {@code speaking} questions
     * @param characterStrokes optional per-character captured strokes for multi-character {@code handwriting},
     *                         {@code dictation}, or {@code confusable_handwriting} questions
     * @param questionIndex optional zero-based question index for exact mock exam answer matching
     */
    public record QuizAnswerSubmission(
            @Min(1) long entryId,
            @NotBlank @Pattern(
                    regexp = "hanzi_to_meaning|meaning_to_hanzi|cloze|tone|handwriting|dictation|listening|speaking|confusable_choice|confusable_handwriting|sentence_reorder|measure_word|polyphone")
            String questionType,
            @NotBlank @Size(max = 300) String promptText,
            @Size(max = 300) String submittedAnswer,
            @Size(max = 64) List<@NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto>> strokes,
            @Size(max = 4) String targetCharacter,
            @Min(1) Long speechAttemptId,
            @Size(max = 8) List<@Size(max = 64) List<@NotEmpty @Size(min = 2, max = 512) List<@Valid PointDto>>> characterStrokes,
            @Min(0) @Max(100) Integer questionIndex) {

        /**
         * Backward-compatible constructor omitting {@code questionIndex}.
         *
         * @param entryId HSK entry ID
         * @param questionType question format
         * @param promptText original question prompt
         * @param submittedAnswer submitted answer text
         * @param strokes optional single-character strokes
         * @param targetCharacter optional target character
         * @param speechAttemptId optional speech attempt ID
         * @param characterStrokes optional multi-character strokes
         */
        public QuizAnswerSubmission(
                long entryId,
                String questionType,
                String promptText,
                String submittedAnswer,
                List<List<PointDto>> strokes,
                String targetCharacter,
                Long speechAttemptId,
                List<List<List<PointDto>>> characterStrokes) {
            this(entryId, questionType, promptText, submittedAnswer, strokes,
                    targetCharacter, speechAttemptId, characterStrokes, null);
        }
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
     * Per-character grading breakdown for multi-character {@code handwriting} and {@code dictation} questions.
     *
     * @param character expected single CJK character
     * @param passed {@code true} if strict stroke order and form passed
     * @param score character stroke similarity score in {@code [0.0, 1.0]}
     * @param summary concise per-character stroke evaluation message
     */
    public record CharacterGradeResult(
            String character,
            boolean passed,
            double score,
            String summary) {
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
     * @param characterResults per-character grading results for {@code handwriting}/{@code dictation}, or empty
     */
    public record QuizAnswerResult(
            long entryId,
            String questionType,
            boolean correct,
            String expectedAnswer,
            String submittedAnswer,
            String explanation,
            List<CharacterGradeResult> characterResults) {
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
