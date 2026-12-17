package com.hsk.app.lesson;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hsk.app.lesson.LessonModels.LessonListResponse;
import com.hsk.app.lesson.LessonModels.LessonProgressDto;
import com.hsk.app.lesson.LessonModels.LessonQuizSubmitResponse;
import com.hsk.app.lesson.LessonModels.LessonSummaryDto;
import com.hsk.app.lesson.LessonModels.UpdateLessonProgressRequest;
import com.hsk.app.lesson.LessonRepository.LessonHeader;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeService;
import com.hsk.app.srs.SrsRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LessonServiceTest {

    private LessonRepository lessonRepository;
    private SrsRepository srsRepository;
    private PracticeService practiceService;
    private LessonService lessonService;

    @BeforeEach
    void setUp() {
        lessonRepository = mock(LessonRepository.class);
        srsRepository = mock(SrsRepository.class);
        practiceService = mock(PracticeService.class);
        lessonService = new LessonService(lessonRepository, srsRepository, practiceService);
    }

    @Test
    void listLessonsRecommendsInProgressThenNotStartedThenFirst() {
        LessonSummaryDto l1 = summary(1L, "completed");
        LessonSummaryDto l2 = summary(2L, "not_started");
        LessonSummaryDto l3 = summary(3L, "in_progress");

        when(lessonRepository.findSummaries(0)).thenReturn(List.of(l1, l2, l3));
        LessonListResponse withInProgress = lessonService.listLessons(0);
        assertEquals(3L, withInProgress.nextRecommendedLessonId());
        assertEquals(3, withInProgress.totalLessons());
        assertEquals(1, withInProgress.completedLessons());

        when(lessonRepository.findSummaries(0)).thenReturn(List.of(l1, l2));
        LessonListResponse withNotStarted = lessonService.listLessons(0);
        assertEquals(2L, withNotStarted.nextRecommendedLessonId());

        when(lessonRepository.findSummaries(0)).thenReturn(List.of(l1, summary(4L, "completed")));
        LessonListResponse allCompleted = lessonService.listLessons(0);
        assertEquals(1L, allCompleted.nextRecommendedLessonId());
        assertEquals(2, allCompleted.completedLessons());
    }

    @Test
    void updateProgressIgnoresForeignCharactersAndPreservesCompletedStatus() {
        when(lessonRepository.findLessonHeader(5L)).thenReturn(Optional.of(header(5L)));
        LessonProgressDto completed = new LessonProgressDto(
                "completed", 4, true, true, List.of("好"), 0.9, 1, "2026-12-13T10:00:00Z");
        when(lessonRepository.findProgress(5L)).thenReturn(completed);
        when(lessonRepository.isCharacterInLesson(5L, "龙")).thenReturn(false);

        Optional<LessonProgressDto> updated = lessonService.updateProgress(
                5L, new UpdateLessonProgressRequest(1, null, null, "龙"));

        assertTrue(updated.isPresent());
        verify(lessonRepository).upsertStepProgress(
                eq(5L),
                eq("completed"),
                eq(1),
                eq(true),
                eq(true),
                eq(Set.of("好")),
                any());
    }

    @Test
    void submitCheckpointQuizEvaluatesThresholdAndOwnership() {
        SubmitQuizRequest req = new SubmitQuizRequest(
                99L,
                List.of(new QuizAnswerSubmission(
                        10L, "hanzi_to_meaning", "好", "good", null, null, null, null)));

        when(lessonRepository.findLessonHeader(1L)).thenReturn(Optional.of(header(1L)));
        when(practiceService.isLessonQuizSession(99L, 1L)).thenReturn(false);
        assertTrue(lessonService.submitCheckpointQuiz(1L, req).isEmpty());
        verify(practiceService, never()).submitQuiz(any());

        when(practiceService.isLessonQuizSession(99L, 1L)).thenReturn(true);
        when(practiceService.submitQuiz(req))
                .thenReturn(Optional.of(new SubmitQuizResponse(99L, 10, 8, 0.80, List.of())));
        when(lessonRepository.findProgress(1L)).thenReturn(new LessonProgressDto(
                "completed", 4, true, true, List.of(), 0.80, 1, "2026-12-13T10:00:00Z"));

        Optional<LessonQuizSubmitResponse> passing = lessonService.submitCheckpointQuiz(1L, req);
        assertTrue(passing.isPresent());
        assertTrue(passing.get().passedCheckpoint());
        verify(lessonRepository).recordCheckpointOutcome(eq(1L), eq(0.80), eq(true), any());

        when(practiceService.submitQuiz(req))
                .thenReturn(Optional.of(new SubmitQuizResponse(99L, 100, 79, 0.79, List.of())));
        Optional<LessonQuizSubmitResponse> failing = lessonService.submitCheckpointQuiz(1L, req);
        assertTrue(failing.isPresent());
        assertFalse(failing.get().passedCheckpoint());
        verify(lessonRepository).recordCheckpointOutcome(eq(1L), eq(0.79), eq(false), any());
    }

    private static LessonSummaryDto summary(long id, String status) {
        return new LessonSummaryDto(
                id,
                "slug-" + id,
                1,
                (int) id,
                "Lesson " + id,
                "Summary",
                15,
                10,
                5,
                new LessonProgressDto(status, 0, false, false, List.of(), 0.0, 0, null));
    }

    private static LessonHeader header(long id) {
        return new LessonHeader(
                id, "slug-" + id, 1, (int) id, "Lesson " + id, "Summary", 15, List.of(), List.of());
    }
}
