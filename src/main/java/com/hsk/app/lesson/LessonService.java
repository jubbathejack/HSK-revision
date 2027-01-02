package com.hsk.app.lesson;

import com.hsk.app.dictionary.DictionaryModels.HskEntrySummary;
import com.hsk.app.dictionary.DictionaryModels.PhraseDto;
import com.hsk.app.lesson.LessonModels.LessonCharacterDto;
import com.hsk.app.lesson.LessonModels.LessonDetailDto;
import com.hsk.app.lesson.LessonModels.LessonEnrollSrsRequest;
import com.hsk.app.lesson.LessonModels.LessonEnrollSrsResponse;
import com.hsk.app.lesson.LessonModels.LessonListResponse;
import com.hsk.app.lesson.LessonModels.LessonProgressDto;
import com.hsk.app.lesson.LessonModels.LessonQuizSubmitResponse;
import com.hsk.app.lesson.LessonModels.LessonSummaryDto;
import com.hsk.app.lesson.LessonModels.UpdateLessonProgressRequest;
import com.hsk.app.lesson.LessonRepository.LessonHeader;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeService;
import com.hsk.app.srs.SrsRepository;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Business service coordinating HSK 3.0 lesson navigation, step progress persistence,
 * opt-in SRS enrollment, and checkpoint quiz grading.
 */
@Service
public class LessonService {

    /**
     * Minimum checkpoint quiz score fraction required to mark a lesson completed.
     */
    private static final double CHECKPOINT_PASS_THRESHOLD = 0.80;

    /**
     * Repository for lesson curriculum and progress storage.
     */
    private final LessonRepository lessonRepository;

    /**
     * SRS repository for opt-in lesson vocabulary flashcard enrollment.
     */
    private final SrsRepository srsRepository;

    /**
     * Practice service generating and grading lesson-scoped checkpoint quizzes.
     */
    private final PracticeService practiceService;

    /**
     * Constructs the lesson service.
     *
     * @param lessonRepository lesson repository
     * @param srsRepository SRS repository
     * @param practiceService practice quiz service
     */
    public LessonService(
            LessonRepository lessonRepository,
            SrsRepository srsRepository,
            PracticeService practiceService) {
        this.lessonRepository = lessonRepository;
        this.srsRepository = srsRepository;
        this.practiceService = practiceService;
    }

    /**
     * Lists lessons filtered by HSK level alongside completion totals and next recommendation.
     *
     * @param level HSK level filter ({@code 0} for all levels 1–9)
     * @return lesson directory response
     */
    public LessonListResponse listLessons(int level) {
        List<LessonSummaryDto> summaries = lessonRepository.findSummaries(level);
        int completedCount = 0;
        Long firstInProgress = null;
        Long firstNotStarted = null;

        for (LessonSummaryDto item : summaries) {
            String status = item.progress().status();
            if ("completed".equals(status)) {
                completedCount++;
            } else if ("in_progress".equals(status) && firstInProgress == null) {
                firstInProgress = item.id();
            } else if ("not_started".equals(status) && firstNotStarted == null) {
                firstNotStarted = item.id();
            }
        }

        Long recommendedId = firstInProgress != null
                ? firstInProgress
                : (firstNotStarted != null ? firstNotStarted
                        : (summaries.isEmpty() ? null : summaries.get(0).id()));

        return new LessonListResponse(recommendedId, summaries.size(), completedCount, summaries);
    }

    /**
     * Loads complete detail for a single lesson including entries, grammar notes, characters,
     * contextual phrases, and current progress.
     *
     * @param lessonId lesson primary key
     * @return optional lesson detail DTO
     */
    public Optional<LessonDetailDto> getLessonDetail(long lessonId) {
        Optional<LessonHeader> maybeHeader = lessonRepository.findLessonHeader(lessonId);
        if (maybeHeader.isEmpty()) {
            return Optional.empty();
        }
        LessonHeader header = maybeHeader.get();
        LessonProgressDto progress = lessonRepository.findProgress(lessonId);
        Set<String> passedSet = new LinkedHashSet<>(progress.handwritingPassedChars());

        List<HskEntrySummary> entries = lessonRepository.findLessonEntries(lessonId);
        List<LessonCharacterDto> characters = lessonRepository.findLessonCharacters(lessonId, passedSet);
        List<PhraseDto> phrases = lessonRepository.findLessonPhrases(lessonId);

        return Optional.of(new LessonDetailDto(
                header.id(),
                header.slug(),
                header.hskLevel(),
                header.lessonNumber(),
                header.title(),
                header.summary(),
                header.estimatedMinutes(),
                header.objectives(),
                header.grammarNotes(),
                entries,
                characters,
                phrases,
                progress));
    }

    /**
     * Updates step progress or records a passed character drill for a lesson.
     *
     * @param lessonId lesson primary key
     * @param request progress update fields
     * @return optional updated progress DTO, empty if the lesson ID does not exist
     */
    @Transactional
    public Optional<LessonProgressDto> updateProgress(long lessonId, UpdateLessonProgressRequest request) {
        if (lessonRepository.findLessonHeader(lessonId).isEmpty()) {
            return Optional.empty();
        }
        LessonProgressDto existing = lessonRepository.findProgress(lessonId);
        int nextStep = request.currentStep() != null ? request.currentStep() : existing.currentStep();
        boolean vocabReviewed = request.vocabReviewed() != null
                ? request.vocabReviewed()
                : existing.vocabReviewed();
        boolean grammarReviewed = request.grammarReviewed() != null
                ? request.grammarReviewed()
                : existing.grammarReviewed();

        Set<String> passedChars = new LinkedHashSet<>(existing.handwritingPassedChars());
        if (request.passedHandwritingChar() != null && !request.passedHandwritingChar().isBlank()) {
            String trimmedChar = request.passedHandwritingChar().trim();
            if (lessonRepository.isCharacterInLesson(lessonId, trimmedChar)) {
                passedChars.add(trimmedChar);
            }
        }

        String nextStatus = "completed".equals(existing.status()) ? "completed" : "in_progress";
        lessonRepository.upsertStepProgress(
                lessonId, nextStatus, nextStep, vocabReviewed, grammarReviewed, passedChars, Instant.now());

        return Optional.of(lessonRepository.findProgress(lessonId));
    }

    /**
     * Enrolls all vocabulary entries of a lesson into the requested SRS flashcard modes.
     *
     * @param lessonId lesson primary key
     * @param request enrollment card types
     * @return optional enrollment summary, empty if the lesson does not exist
     */
    @Transactional
    public Optional<LessonEnrollSrsResponse> enrollInSrs(long lessonId, LessonEnrollSrsRequest request) {
        if (lessonRepository.findLessonHeader(lessonId).isEmpty()) {
            return Optional.empty();
        }
        List<Long> entryIds = lessonRepository.findLessonEntryIds(lessonId);
        Instant now = Instant.now();
        int enrolledCount = 0;
        for (Long entryId : entryIds) {
            for (String cardType : request.cardTypes()) {
                enrolledCount += srsRepository.enrollEntry(entryId, cardType, now);
            }
        }
        return Optional.of(new LessonEnrollSrsResponse(lessonId, enrolledCount));
    }

    /**
     * Starts a checkpoint quiz scoped to a lesson's vocabulary entries.
     *
     * @param lessonId lesson primary key
     * @return optional quiz session DTO, empty if the lesson does not exist
     */
    @Transactional
    public Optional<QuizSessionDto> startCheckpointQuiz(long lessonId) {
        return startCheckpointQuiz(lessonId, List.of());
    }

    /**
     * Starts a checkpoint quiz scoped to a lesson's vocabulary entries, optionally restricted to
     * {@code retryEntryIds} for targeted missed-item remediation.
     *
     * @param lessonId lesson primary key
     * @param retryEntryIds optional subset of entry IDs to retry exclusively
     * @return optional quiz session DTO, empty if the lesson does not exist
     */
    @Transactional
    public Optional<QuizSessionDto> startCheckpointQuiz(long lessonId, List<Long> retryEntryIds) {
        Optional<LessonHeader> maybeHeader = lessonRepository.findLessonHeader(lessonId);
        if (maybeHeader.isEmpty()) {
            return Optional.empty();
        }
        List<Long> entryIds = lessonRepository.findLessonEntryIds(lessonId);
        List<Long> retry = retryEntryIds == null ? List.of() : retryEntryIds;
        int questionCount = retry.isEmpty()
                ? Math.clamp(entryIds.size(), 5, 10)
                : Math.clamp(retry.size(), 1, 15);
        QuizSessionDto session = practiceService.startLessonQuiz(
                lessonId, maybeHeader.get().hskLevel(), entryIds, questionCount, retry);
        return Optional.of(session);
    }

    /**
     * Grades a lesson checkpoint quiz submission and marks the lesson completed when passing.
     *
     * @param lessonId lesson primary key
     * @param request submitted quiz answers
     * @return optional checkpoint evaluation response, empty if lesson or session does not match
     */
    @Transactional
    public Optional<LessonQuizSubmitResponse> submitCheckpointQuiz(long lessonId, SubmitQuizRequest request) {
        if (lessonRepository.findLessonHeader(lessonId).isEmpty()
                || !practiceService.isLessonQuizSession(request.sessionId(), lessonId)) {
            return Optional.empty();
        }
        Optional<SubmitQuizResponse> maybeQuiz = practiceService.submitQuiz(request);
        if (maybeQuiz.isEmpty()) {
            return Optional.empty();
        }
        SubmitQuizResponse quizResult = maybeQuiz.get();
        boolean passed = quizResult.score() >= CHECKPOINT_PASS_THRESHOLD;
        lessonRepository.recordCheckpointOutcome(lessonId, quizResult.score(), passed, Instant.now());
        LessonProgressDto updated = lessonRepository.findProgress(lessonId);
        return Optional.of(new LessonQuizSubmitResponse(
                quizResult, passed, CHECKPOINT_PASS_THRESHOLD, updated));
    }
}
