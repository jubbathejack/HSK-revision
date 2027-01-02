package com.hsk.app.placement;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Immutable DTOs and validated request payloads for the 3-minute adaptive HSK 3.0 placement test.
 */
public final class PlacementModels {

    /**
     * Prevents instantiation of DTO container class.
     */
    private PlacementModels() {
        // Container class.
    }

    /**
     * Single selectable answer option presented during a placement question.
     *
     * @param value canonical option value submitted when answering
     * @param label user-facing display label
     */
    public record PlacementOptionDto(String value, String label) {
    }

    /**
     * Single adaptive placement question rendered inside the placement dialog.
     *
     * @param stepIndex zero-based question index ({@code 0..totalSteps-1})
     * @param totalSteps total planned question count
     * @param hskLevel HSK level being probed ({@code 1..7}, where {@code 7} represents HSK 7–9)
     * @param questionType question format ({@code hanzi_to_meaning}, {@code meaning_to_hanzi}, or {@code tone})
     * @param prompt primary prompt text (Hanzi or English definition)
     * @param promptPinyin optional pinyin hint for tone/meaning questions
     * @param subPrompt brief instruction line
     * @param options four shuffled answer choices
     */
    public record PlacementQuestionDto(
            int stepIndex,
            int totalSteps,
            int hskLevel,
            String questionType,
            String prompt,
            String promptPinyin,
            String subPrompt,
            List<PlacementOptionDto> options) {
    }

    /**
     * Response returned when starting a new adaptive placement session.
     *
     * @param sessionId opaque session identifier scoped to the active profile
     * @param question first question to answer
     */
    public record PlacementStartResponse(
            String sessionId,
            PlacementQuestionDto question) {
    }

    /**
     * Request submitting a learner's selected answer for the active placement step.
     *
     * @param sessionId active placement session identifier
     * @param selectedOption value of the option chosen by the learner
     */
    public record PlacementAnswerRequest(
            @NotBlank @Size(max = 64) String sessionId,
            @NotBlank @Size(max = 120) String selectedOption) {
    }

    /**
     * Per-level accuracy tally included in the placement result summary.
     *
     * @param hskLevel HSK level ({@code 1..7})
     * @param asked count of questions asked at this level
     * @param correct count of correctly answered questions at this level
     */
    public record PlacementLevelStatDto(int hskLevel, int asked, int correct) {
    }

    /**
     * Final placement calibration recommendation returned after completing the staircase test.
     *
     * @param recommendedLevel calibrated HSK starting level ({@code 1..7})
     * @param recommendedLabel human-readable label (e.g. {@code "HSK 3"} or {@code "HSK 7–9"})
     * @param correctCount total correct answers
     * @param totalQuestions total questions answered
     * @param accuracyPct rounded overall accuracy percentage ({@code 0..100})
     * @param breakdown per-level accuracy stats ordered ascending
     */
    public record PlacementResultDto(
            int recommendedLevel,
            String recommendedLabel,
            int correctCount,
            int totalQuestions,
            int accuracyPct,
            List<PlacementLevelStatDto> breakdown) {
    }

    /**
     * Response returned after grading one placement answer.
     *
     * @param correct whether the submitted option matched the expected answer
     * @param expectedAnswer canonical expected answer value
     * @param explanation concise feedback explanation
     * @param done {@code true} when the placement test is complete
     * @param nextQuestion next adaptive question when {@code done} is {@code false}, else {@code null}
     * @param result final calibration recommendation when {@code done} is {@code true}, else {@code null}
     */
    public record PlacementAnswerResponse(
            boolean correct,
            String expectedAnswer,
            String explanation,
            boolean done,
            PlacementQuestionDto nextQuestion,
            PlacementResultDto result) {
    }

    /**
     * Request applying the recommended placement level and optional study goals to the active profile.
     *
     * @param recommendedLevel HSK target level to apply ({@code 1..7})
     * @param dailyMinutesGoal optional daily study goal in minutes ({@code 5..120})
     * @param targetExamDate optional ISO-8601 target exam date ({@code YYYY-MM-DD})
     */
    public record PlacementApplyRequest(
            @Min(1) @Max(7) int recommendedLevel,
            @Min(5) @Max(120) Integer dailyMinutesGoal,
            @Size(max = 16) String targetExamDate) {
    }
}
