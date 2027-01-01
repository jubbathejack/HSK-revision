package com.hsk.app.practice;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingService;
import com.hsk.app.practice.MockExamModels.MissedEntryDto;
import com.hsk.app.practice.MockExamModels.MockExamQuestionDto;
import com.hsk.app.practice.MockExamModels.MockExamResultDto;
import com.hsk.app.practice.MockExamModels.MockExamSectionScoreDto;
import com.hsk.app.practice.MockExamModels.MockExamSectionSummary;
import com.hsk.app.practice.MockExamModels.MockExamSessionDto;
import com.hsk.app.practice.MockExamModels.StartMockExamRequest;
import com.hsk.app.practice.MockExamModels.SubmitMockExamRequest;
import com.hsk.app.practice.MockExamRepository.ExamCandidate;
import com.hsk.app.practice.MockExamRepository.ExamClozePhrase;
import com.hsk.app.practice.MockExamRepository.MockExamSessionHeader;
import com.hsk.app.practice.MockExamRepository.StoredExamQuestion;
import com.hsk.app.practice.PracticeModels.CharacterGradeResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Service generating balanced, timed mock HSK 3.0 mini-exams and grading deferred batch
 * submissions authoritatively against stored exam questions.
 */
@Service
public class MockExamService {

    /**
     * Passing score threshold for mock HSK exams (60%).
     */
    private static final double PASS_THRESHOLD = 0.60;

    /**
     * Canonical section keys in display order.
     */
    private static final List<String> SECTION_ORDER = List.of(
            "listening",
            "reading",
            "cloze",
            "tone",
            "writing");

    /**
     * Human-readable labels for each mock exam section key.
     */
    private static final Map<String, String> SECTION_LABELS = Map.of(
            "listening", "Listening",
            "reading", "Reading",
            "cloze", "Cloze",
            "tone", "Tones",
            "writing", "Writing");

    /**
     * Repository for mock exam queries and persistence.
     */
    private final MockExamRepository repository;

    /**
     * Handwriting service evaluating strict stroke order for Writing section questions.
     */
    private final HandwritingService handwritingService;

    /**
     * Jackson 3 JSON mapper serializing section scores for persistence.
     */
    private final ObjectMapper objectMapper;

    /**
     * Constructs the mock exam service.
     *
     * @param repository mock exam repository
     * @param handwritingService handwriting stroke-order evaluation service
     * @param objectMapper Jackson 3 JSON mapper
     */
    public MockExamService(
            MockExamRepository repository,
            HandwritingService handwritingService,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.handwritingService = handwritingService;
        this.objectMapper = objectMapper;
    }

    /**
     * Starts a new timed mock HSK exam for the requested level with balanced sections across
     * Listening, Reading, Cloze, Tones, and Writing. Falls back gracefully from Listening (or
     * Cloze/Tone/Writing if scarce) into Reading so every HSK level 1–9 yields a complete exam.
     *
     * @param request validated exam configuration
     * @return started mock exam session payload with ordered sections and questions
     */
    @Transactional
    public MockExamSessionDto startMockExam(StartMockExamRequest request) {
        int level = Math.clamp(request.level(), 1, 7);
        int questionCount = resolveQuestionCount(level, request.questionCount());
        int timeLimitSeconds = resolveTimeLimitSeconds(level, request.timeLimitSeconds());

        int listeningTarget = Math.max(2, (int) Math.round(questionCount * 0.20));
        int clozeTarget = Math.max(2, (int) Math.round(questionCount * 0.20));
        int toneTarget = Math.max(2, (int) Math.round(questionCount * 0.15));
        // Live HSK 3.0 has no Writing exam at Level 1 (Listening + Reading only).
        int writingTarget = level == 1 ? 0 : Math.max(2, (int) Math.round(questionCount * 0.15));
        if (level == 1) {
            listeningTarget = Math.max(2, (int) Math.round(questionCount * 0.25));
        }
        int readingTarget = Math.max(2,
                questionCount - listeningTarget - clozeTarget - toneTarget - writingTarget);

        Set<Long> usedEntryIds = new HashSet<>();

        List<BuiltQuestion> listeningQuestions = buildListeningSection(level, listeningTarget, usedEntryIds);
        List<BuiltQuestion> clozeQuestions = buildClozeSection(level, clozeTarget, usedEntryIds);
        List<BuiltQuestion> writingQuestions = writingTarget > 0
                ? buildWritingSection(level, writingTarget, usedEntryIds)
                : List.of();
        List<BuiltQuestion> toneQuestions = buildToneSection(level, toneTarget, usedEntryIds);

        int shortfall = (listeningTarget - listeningQuestions.size())
                + (clozeTarget - clozeQuestions.size())
                + (writingTarget - writingQuestions.size())
                + (toneTarget - toneQuestions.size());
        int effectiveReadingTarget = readingTarget + Math.max(0, shortfall);
        List<BuiltQuestion> readingQuestions = buildReadingSection(level, effectiveReadingTarget, usedEntryIds);

        Map<String, List<BuiltQuestion>> bySection = new LinkedHashMap<>();
        bySection.put("listening", listeningQuestions);
        bySection.put("reading", readingQuestions);
        bySection.put("cloze", clozeQuestions);
        bySection.put("tone", toneQuestions);
        bySection.put("writing", writingQuestions);

        List<MockExamSectionSummary> sections = new ArrayList<>();
        List<MockExamQuestionDto> questionDtos = new ArrayList<>(questionCount);
        List<StoredExamQuestion> storedQuestions = new ArrayList<>(questionCount);

        int index = 0;
        for (String sectionKey : SECTION_ORDER) {
            List<BuiltQuestion> items = bySection.getOrDefault(sectionKey, List.of());
            if (items.isEmpty()) {
                continue;
            }
            String label = sectionLabel(sectionKey);
            sections.add(new MockExamSectionSummary(sectionKey, label, items.size()));
            for (BuiltQuestion item : items) {
                questionDtos.add(new MockExamQuestionDto(
                        index,
                        sectionKey,
                        label,
                        item.entryId(),
                        item.questionType(),
                        item.promptText(),
                        item.hintText(),
                        item.options(),
                        item.audioClipKey(),
                        item.targetChar(),
                        item.targetWord(),
                        item.targetCharacters(),
                        item.targetCharacterCount()));
                storedQuestions.add(new StoredExamQuestion(
                        index,
                        sectionKey,
                        item.entryId(),
                        item.questionType(),
                        item.promptText(),
                        item.expectedAnswer(),
                        item.storedTargetWord()));
                index++;
            }
        }

        Instant startedAt = Instant.now();
        long sessionId = repository.createMockExamSession(level, questionDtos.size(), timeLimitSeconds, startedAt);
        repository.saveExamQuestions(sessionId, storedQuestions);

        return new MockExamSessionDto(
                sessionId,
                level,
                timeLimitSeconds,
                startedAt.toString(),
                List.copyOf(sections),
                List.copyOf(questionDtos));
    }

    /**
     * Authoritatively grades a mock HSK exam session in one deferred batch, persisting answers,
     * overall score, elapsed time, and per-section scores. Unanswered questions count as missed.
     *
     * @param request validated batch submission
     * @return outcome indicating either graded results, missing session, or duplicate submission
     */
    @Transactional
    public SubmitOutcome submitMockExam(SubmitMockExamRequest request) {
        Optional<MockExamSessionHeader> maybeHeader = repository.findMockExamSession(request.sessionId());
        if (maybeHeader.isEmpty()) {
            return SubmitOutcome.notFound();
        }
        MockExamSessionHeader header = maybeHeader.get();
        if (header.completedAt() != null && !header.completedAt().isBlank()) {
            return SubmitOutcome.alreadyCompleted();
        }

        List<StoredExamQuestion> storedQuestions = repository.findStoredQuestions(header.sessionId());
        if (storedQuestions.isEmpty()) {
            return SubmitOutcome.notFound();
        }

        List<QuizAnswerSubmission> submitted = request.answers() == null ? List.of() : request.answers();
        boolean[] consumed = new boolean[submitted.size()];

        Map<Long, ExamCandidate> candidateCache = new HashMap<>();
        List<QuizAnswerResult> results = new ArrayList<>(storedQuestions.size());
        Map<String, int[]> sectionTallies = new LinkedHashMap<>();
        Map<Long, MissedEntryDto> missedByEntry = new LinkedHashMap<>();
        int correctCount = 0;

        for (StoredExamQuestion stored : storedQuestions) {
            int[] tally = sectionTallies.computeIfAbsent(stored.section(), k -> new int[2]);
            tally[0]++;

            QuizAnswerSubmission matched = findMatchingSubmission(stored, submitted, consumed);
            ExamCandidate candidate = candidateCache.computeIfAbsent(
                    stored.entryId(),
                    id -> repository.findCandidateById(id).orElse(null));

            QuizAnswerResult result = gradeStoredQuestion(stored, matched, candidate);
            results.add(result);
            if (result.correct()) {
                correctCount++;
                tally[1]++;
            } else if (candidate != null) {
                missedByEntry.putIfAbsent(
                        candidate.id(),
                        new MissedEntryDto(
                                candidate.id(),
                                candidate.simplified(),
                                candidate.hskLevel(),
                                candidate.pinyinTone(),
                                candidate.definition(),
                                stored.section()));
            }

            repository.saveAnswer(
                    header.sessionId(),
                    stored.entryId(),
                    stored.questionType(),
                    stored.promptText(),
                    result.expectedAnswer(),
                    result.submittedAnswer(),
                    result.correct());
        }

        List<MockExamSectionScoreDto> sectionScores = new ArrayList<>(sectionTallies.size());
        for (Map.Entry<String, int[]> entry : sectionTallies.entrySet()) {
            String key = entry.getKey();
            int total = entry.getValue()[0];
            int correct = entry.getValue()[1];
            double accuracy = total <= 0 ? 0.0 : roundThreeDecimals((double) correct / total);
            sectionScores.add(new MockExamSectionScoreDto(key, sectionLabel(key), total, correct, accuracy));
        }

        int totalQuestions = storedQuestions.size();
        double score = totalQuestions <= 0 ? 0.0 : roundThreeDecimals((double) correctCount / totalQuestions);
        boolean passed = score >= PASS_THRESHOLD;
        int clientElapsed = Math.max(0, request.elapsedSeconds());
        int serverElapsed = computeServerElapsedSeconds(header.startedAt(), Instant.now());
        int elapsedSeconds = Math.max(clientElapsed, serverElapsed);
        boolean timedOut = elapsedSeconds > header.timeLimitSeconds() + 15;

        String sectionScoresJson = objectMapper.writeValueAsString(sectionScores);
        repository.completeMockExamSession(
                header.sessionId(),
                totalQuestions,
                correctCount,
                elapsedSeconds,
                sectionScoresJson);

        MockExamResultDto dto = new MockExamResultDto(
                header.sessionId(),
                header.hskLevel(),
                totalQuestions,
                correctCount,
                score,
                passed,
                elapsedSeconds,
                header.timeLimitSeconds(),
                List.copyOf(sectionScores),
                List.copyOf(results),
                List.copyOf(missedByEntry.values()),
                timedOut);
        return SubmitOutcome.completed(dto);
    }

    /**
     * Builds Listening comprehension questions from candidates with indexed offline audio clips.
     *
     * @param level HSK level
     * @param quota target question count
     * @param usedEntryIds set of already-selected entry IDs updated in place
     * @return generated listening questions (may be empty if no audio clips are indexed)
     */
    private List<BuiltQuestion> buildListeningSection(int level, int quota, Set<Long> usedEntryIds) {
        List<ExamCandidate> candidates = repository.findCandidates(level, true, quota * 3);
        List<BuiltQuestion> items = new ArrayList<>(quota);
        for (ExamCandidate cand : candidates) {
            if (items.size() >= quota) {
                break;
            }
            if (cand.audioClipKey() == null || cand.audioClipKey().isBlank() || !usedEntryIds.add(cand.id())) {
                continue;
            }
            List<String> options = buildMeaningOptions(cand, level);
            items.add(new BuiltQuestion(
                    cand.id(),
                    "listening",
                    "Listen and select the matching meaning",
                    "Tap Play to hear the word",
                    options,
                    cand.audioClipKey(),
                    null,
                    null,
                    List.of(),
                    0,
                    cand.definition(),
                    null));
        }
        return items;
    }

    /**
     * Builds sentence Cloze questions from candidates with linked example sentences.
     *
     * @param level HSK level
     * @param quota target question count
     * @param usedEntryIds set of already-selected entry IDs updated in place
     * @return generated cloze questions
     */
    private List<BuiltQuestion> buildClozeSection(int level, int quota, Set<Long> usedEntryIds) {
        List<ExamCandidate> candidates = repository.findClozeCandidates(level, quota * 4);
        List<BuiltQuestion> items = new ArrayList<>(quota);
        for (ExamCandidate cand : candidates) {
            if (items.size() >= quota) {
                break;
            }
            if (usedEntryIds.contains(cand.id())) {
                continue;
            }
            Optional<ExamClozePhrase> maybePhrase = repository.findClozePhraseForEntry(cand.id(), cand.simplified());
            if (maybePhrase.isEmpty()) {
                continue;
            }
            ExamClozePhrase phrase = maybePhrase.get();
            if (!phrase.chineseText().contains(cand.simplified())) {
                continue;
            }
            String masked = phrase.chineseText().replace(cand.simplified(), "____");
            if (masked.contains(cand.simplified())) {
                continue;
            }
            usedEntryIds.add(cand.id());
            List<String> options = buildClozeWordOptions(cand, level);
            items.add(new BuiltQuestion(
                    cand.id(),
                    "cloze",
                    masked,
                    phrase.englishTranslation(),
                    options,
                    null,
                    null,
                    null,
                    List.of(),
                    0,
                    cand.simplified(),
                    null));
        }
        return items;
    }

    /**
     * Builds Writing (strict stroke-order handwriting) questions from candidates whose characters
     * all have offline stroke geometry. HSK 1–2 keeps character-shown stroke-order practice, while
     * HSK 3–9 switches to recall-from-memory with redacted English definition and pinyin hint.
     *
     * @param level HSK level
     * @param quota target question count
     * @param usedEntryIds set of already-selected entry IDs updated in place
     * @return generated writing questions
     */
    private List<BuiltQuestion> buildWritingSection(int level, int quota, Set<Long> usedEntryIds) {
        List<ExamCandidate> candidates = repository.findWritingCandidates(level, quota * 4);
        List<BuiltQuestion> items = new ArrayList<>(quota);
        boolean showTarget = level <= 2;
        for (ExamCandidate cand : candidates) {
            if (items.size() >= quota) {
                break;
            }
            if (usedEntryIds.contains(cand.id())) {
                continue;
            }
            List<String> chars = extractHanziCharacters(cand.simplified());
            if (chars.isEmpty() || !repository.hasStrokeDataForAll(chars)) {
                continue;
            }
            usedEntryIds.add(cand.id());
            if (showTarget) {
                String prompt = chars.size() == 1
                        ? "Write character '" + chars.get(0) + "' in strict stroke order"
                        : "Write '" + cand.simplified() + "' in strict stroke order ("
                                + chars.size() + " characters)";
                items.add(new BuiltQuestion(
                        cand.id(),
                        "handwriting",
                        prompt,
                        cand.pinyinTone() + " — " + cand.definition(),
                        List.of(),
                        cand.audioClipKey(),
                        chars.get(0),
                        cand.simplified(),
                        List.copyOf(chars),
                        chars.size(),
                        cand.simplified(),
                        cand.simplified()));
            } else {
                String redactedDef = redactTargetHanzi(cand.definition(), cand.simplified(), chars);
                String prompt = "Write the " + chars.size() + "-character word from memory in strict stroke order";
                String hint = cand.pinyinTone() + " — " + redactedDef;
                items.add(new BuiltQuestion(
                        cand.id(),
                        "handwriting",
                        prompt,
                        hint,
                        List.of(),
                        cand.audioClipKey(),
                        null,
                        null,
                        List.of(),
                        chars.size(),
                        cand.simplified(),
                        cand.simplified()));
            }
        }
        return items;
    }

    /**
     * Builds Tone identification questions with generated pinyin tone distractors.
     *
     * @param level HSK level
     * @param quota target question count
     * @param usedEntryIds set of already-selected entry IDs updated in place
     * @return generated tone questions
     */
    private List<BuiltQuestion> buildToneSection(int level, int quota, Set<Long> usedEntryIds) {
        List<ExamCandidate> candidates = repository.findCandidates(level, false, quota * 4);
        List<BuiltQuestion> items = new ArrayList<>(quota);
        for (ExamCandidate cand : candidates) {
            if (items.size() >= quota) {
                break;
            }
            if (usedEntryIds.contains(cand.id())) {
                continue;
            }
            List<String> toneOptions = buildToneOptions(cand.pinyinTone(), cand.pinyinNumbered());
            if (toneOptions.size() < 2) {
                continue;
            }
            usedEntryIds.add(cand.id());
            List<String> chars = extractHanziCharacters(cand.simplified());
            String hint = redactTargetHanzi(cand.definition(), cand.simplified(), chars);
            items.add(new BuiltQuestion(
                    cand.id(),
                    "tone",
                    cand.simplified(),
                    hint,
                    toneOptions,
                    null,
                    null,
                    null,
                    List.of(),
                    0,
                    cand.pinyinTone(),
                    null));
        }
        return items;
    }

    /**
     * Builds Reading questions alternating {@code hanzi_to_meaning} and {@code meaning_to_hanzi}.
     *
     * @param level HSK level
     * @param quota target question count
     * @param usedEntryIds set of already-selected entry IDs updated in place
     * @return generated reading questions
     */
    private List<BuiltQuestion> buildReadingSection(int level, int quota, Set<Long> usedEntryIds) {
        List<ExamCandidate> candidates = repository.findCandidates(level, false, Math.max(quota * 3, 40));
        List<BuiltQuestion> items = new ArrayList<>(quota);
        int idx = 0;
        for (ExamCandidate cand : candidates) {
            if (items.size() >= quota) {
                break;
            }
            if (!usedEntryIds.add(cand.id())) {
                continue;
            }
            items.add(buildReadingItem(cand, level, idx));
            idx++;
        }
        // Fallback if level pool was exhausted due to small datasets: allow reusing entries without strict uniqueness.
        if (items.size() < quota) {
            for (ExamCandidate cand : candidates) {
                if (items.size() >= quota) {
                    break;
                }
                items.add(buildReadingItem(cand, level, idx));
                idx++;
            }
        }
        return items;
    }

    /**
     * Builds a single alternating Reading item ({@code hanzi_to_meaning} or {@code meaning_to_hanzi}).
     * Matches real HSK exam conventions: pinyin hints are shown on HSK 1–2 and hidden on HSK 3–9,
     * and audio clips are stripped on all Reading items.
     *
     * @param cand candidate vocabulary entry
     * @param level HSK level
     * @param idx running reading question index
     * @return built question record
     */
    private BuiltQuestion buildReadingItem(ExamCandidate cand, int level, int idx) {
        boolean meaningToHanzi = (idx % 2) == 1;
        String hint = level <= 2 ? cand.pinyinTone() : "";
        if (meaningToHanzi) {
            List<String> chars = extractHanziCharacters(cand.simplified());
            String prompt = redactTargetHanzi(cand.definition(), cand.simplified(), chars);
            return new BuiltQuestion(
                    cand.id(),
                    "meaning_to_hanzi",
                    prompt,
                    hint,
                    buildWordOptions(cand, level),
                    null,
                    null,
                    null,
                    List.of(),
                    0,
                    cand.simplified(),
                    null);
        }
        return new BuiltQuestion(
                cand.id(),
                "hanzi_to_meaning",
                cand.simplified(),
                hint,
                buildMeaningOptions(cand, level),
                null,
                null,
                null,
                List.of(),
                0,
                cand.definition(),
                null);
    }

    /**
     * Matches one unconsumed submitted answer against an authoritative stored exam question.
     *
     * @param stored authoritative stored question
     * @param submitted client-submitted answer list
     * @param consumed boolean tracking array of already-matched submissions
     * @return matching submission, or {@code null} if the question was left unanswered
     */
    private QuizAnswerSubmission findMatchingSubmission(
            StoredExamQuestion stored,
            List<QuizAnswerSubmission> submitted,
            boolean[] consumed) {
        // 0. Exact match on client-supplied questionIndex + entryId
        for (int i = 0; i < submitted.size(); i++) {
            if (consumed[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submitted.get(i);
            if (sub.questionIndex() != null
                    && sub.questionIndex() == stored.questionIndex()
                    && sub.entryId() == stored.entryId()) {
                consumed[i] = true;
                return sub;
            }
        }
        // 1. Exact match on entryId + questionType + promptText
        for (int i = 0; i < submitted.size(); i++) {
            if (consumed[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submitted.get(i);
            if (sub.entryId() == stored.entryId()
                    && stored.questionType().equals(sub.questionType())
                    && stored.promptText().equals(sub.promptText())) {
                consumed[i] = true;
                return sub;
            }
        }
        // 2. Match on entryId + questionType
        for (int i = 0; i < submitted.size(); i++) {
            if (consumed[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submitted.get(i);
            if (sub.entryId() == stored.entryId()
                    && stored.questionType().equals(sub.questionType())) {
                consumed[i] = true;
                return sub;
            }
        }
        // 3. Match on entryId only
        for (int i = 0; i < submitted.size(); i++) {
            if (consumed[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submitted.get(i);
            if (sub.entryId() == stored.entryId()) {
                consumed[i] = true;
                return sub;
            }
        }
        return null;
    }

    /**
     * Grades one stored exam question against its matched submission (or marks it incorrect when
     * unanswered).
     *
     * @param stored authoritative stored exam question
     * @param sub matched learner submission, or {@code null} when unanswered
     * @param candidate linked HSK entry candidate for explanation formatting, or {@code null}
     * @return graded {@link QuizAnswerResult}
     */
    private QuizAnswerResult gradeStoredQuestion(
            StoredExamQuestion stored,
            QuizAnswerSubmission sub,
            ExamCandidate candidate) {
        String explanation = candidate == null
                ? stored.expectedAnswer()
                : candidate.simplified() + " (" + candidate.pinyinTone() + ") — " + candidate.definition();

        if (sub == null) {
            return new QuizAnswerResult(
                    stored.entryId(),
                    stored.questionType(),
                    false,
                    stored.expectedAnswer(),
                    "(unanswered)",
                    explanation + " | Unanswered.",
                    List.of());
        }

        if ("handwriting".equals(stored.questionType())) {
            return gradeWritingQuestion(stored, sub, explanation);
        }

        String submitted = safeText(sub.submittedAnswer());
        if (submitted.isEmpty()) {
            return new QuizAnswerResult(
                    stored.entryId(),
                    stored.questionType(),
                    false,
                    stored.expectedAnswer(),
                    "(unanswered)",
                    explanation + " | Unanswered.",
                    List.of());
        }
        boolean correct = stored.expectedAnswer().equalsIgnoreCase(submitted);
        return new QuizAnswerResult(
                stored.entryId(),
                stored.questionType(),
                correct,
                stored.expectedAnswer(),
                submitted,
                explanation,
                List.of());
    }

    /**
     * Grades a Writing section question via strict stroke-order evaluation across all target
     * characters.
     *
     * @param stored stored writing question
     * @param sub submitted stroke payload
     * @param explanation base word explanation
     * @return graded result with per-character breakdown
     */
    private QuizAnswerResult gradeWritingQuestion(
            StoredExamQuestion stored,
            QuizAnswerSubmission sub,
            String explanation) {
        String targetWord = stored.targetWord() != null && !stored.targetWord().isBlank()
                ? stored.targetWord()
                : stored.expectedAnswer();
        List<String> expectedChars = extractHanziCharacters(targetWord);
        if (expectedChars.isEmpty()) {
            return new QuizAnswerResult(
                    stored.entryId(), "handwriting", false, targetWord, "(no characters)", explanation, List.of());
        }

        List<List<List<PointDto>>> charStrokesList = sub.characterStrokes();
        if (charStrokesList != null && !charStrokesList.isEmpty()) {
            return evaluateCharacterStrokeList(stored.entryId(), targetWord, expectedChars, charStrokesList, explanation);
        }

        if (sub.strokes() != null && !sub.strokes().isEmpty()) {
            List<List<List<PointDto>>> singleList = new ArrayList<>(expectedChars.size());
            singleList.add(sub.strokes());
            return evaluateCharacterStrokeList(stored.entryId(), targetWord, expectedChars, singleList, explanation);
        }

        List<CharacterGradeResult> missing = new ArrayList<>(expectedChars.size());
        for (String ch : expectedChars) {
            missing.add(new CharacterGradeResult(ch, false, 0.0, "No strokes submitted"));
        }
        return new QuizAnswerResult(
                stored.entryId(),
                "handwriting",
                false,
                targetWord,
                "(no strokes)",
                explanation + " | No strokes submitted.",
                List.copyOf(missing));
    }

    /**
     * Evaluates an ordered list of per-character strokes against {@code expectedChars}.
     *
     * @param entryId HSK entry ID
     * @param targetWord full expected word
     * @param expectedChars expected Hanzi characters in order
     * @param charStrokesList submitted strokes per character
     * @param explanation base explanation string
     * @return graded {@link QuizAnswerResult}
     */
    private QuizAnswerResult evaluateCharacterStrokeList(
            long entryId,
            String targetWord,
            List<String> expectedChars,
            List<List<List<PointDto>>> charStrokesList,
            String explanation) {
        List<CharacterGradeResult> charResults = new ArrayList<>(expectedChars.size());
        boolean allPassed = charStrokesList.size() == expectedChars.size();
        int passedCount = 0;
        List<String> failedNotes = new ArrayList<>();

        for (int i = 0; i < expectedChars.size(); i++) {
            String ch = expectedChars.get(i);
            List<List<PointDto>> strokes = i < charStrokesList.size() ? charStrokesList.get(i) : null;
            if (strokes == null || strokes.isEmpty()) {
                charResults.add(new CharacterGradeResult(ch, false, 0.0, "No strokes submitted"));
                allPassed = false;
                failedNotes.add(ch + ": No strokes submitted");
            } else {
                Optional<HandwritingEvaluateResponse> eval = handwritingService.evaluate(
                        new HandwritingEvaluateRequest(ch, "freehand", strokes));
                boolean passed = eval.map(HandwritingEvaluateResponse::passed).orElse(false);
                double score = eval.map(HandwritingEvaluateResponse::overallScore).orElse(0.0);
                String summary = eval.map(HandwritingEvaluateResponse::feedbackSummary)
                        .orElse("Character stroke data unavailable.");
                charResults.add(new CharacterGradeResult(ch, passed, score, summary));
                if (passed) {
                    passedCount++;
                } else {
                    allPassed = false;
                    failedNotes.add(ch + ": " + summary);
                }
            }
        }

        String submittedSummary = passedCount + "/" + expectedChars.size() + " characters passed";
        String detail = allPassed
                ? "All characters passed strict stroke order"
                : String.join("; ", failedNotes);
        return new QuizAnswerResult(
                entryId,
                "handwriting",
                allPassed,
                targetWord,
                submittedSummary,
                explanation + " | " + detail,
                List.copyOf(charResults));
    }

    /**
     * Builds up to four shuffled English meaning options including the target's definition.
     *
     * @param target target vocabulary entry
     * @param level HSK level for distractors
     * @return shuffled list of meaning options
     */
    private List<String> buildMeaningOptions(ExamCandidate target, int level) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.definition());
        for (ExamCandidate dist : repository.findDistractors(target.id(), level, 8)) {
            opts.add(dist.definition());
            if (opts.size() >= 4) {
                break;
            }
        }
        List<String> list = new ArrayList<>(opts);
        Collections.shuffle(list, ThreadLocalRandom.current());
        return List.copyOf(list);
    }

    /**
     * Builds up to four shuffled Simplified Chinese word options including the target word.
     *
     * @param target target vocabulary entry
     * @param level HSK level for distractors
     * @return shuffled list of word options
     */
    private List<String> buildWordOptions(ExamCandidate target, int level) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.simplified());
        for (ExamCandidate dist : repository.findDistractors(target.id(), level, 8)) {
            opts.add(dist.simplified());
            if (opts.size() >= 4) {
                break;
            }
        }
        List<String> list = new ArrayList<>(opts);
        Collections.shuffle(list, ThreadLocalRandom.current());
        return List.copyOf(list);
    }

    /**
     * Builds up to four shuffled Simplified Chinese word options for sentence cloze questions,
     * preferring distractors with the same character length as the target word so blanks do not
     * leak length cues.
     *
     * @param target target vocabulary entry
     * @param level HSK level for distractors
     * @return shuffled list of word options
     */
    private List<String> buildClozeWordOptions(ExamCandidate target, int level) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.simplified());
        int charLen = Math.max(1, target.simplified().codePointCount(0, target.simplified().length()));
        for (ExamCandidate dist : repository.findSameLengthDistractors(target.id(), level, charLen, 12)) {
            opts.add(dist.simplified());
            if (opts.size() >= 4) {
                break;
            }
        }
        List<String> list = new ArrayList<>(opts);
        Collections.shuffle(list, ThreadLocalRandom.current());
        return List.copyOf(list);
    }

    /**
     * Generates up to four shuffled tone-variant pinyin options including the canonical reading.
     * For multi-syllable words, varies tones across multiple syllable positions so learners must
     * recognize the entire tone contour instead of only syllable 1.
     *
     * @param correctTonePinyin canonical tone-marked pinyin
     * @param numberedPinyin tone-numbered pinyin
     * @return shuffled tone options
     */
    private List<String> buildToneOptions(String correctTonePinyin, String numberedPinyin) {
        if (numberedPinyin == null || numberedPinyin.isBlank()) {
            return List.of();
        }
        String[] syllables = numberedPinyin.trim().split("\\s+");
        if (syllables.length == 0 || syllables[0].isEmpty()) {
            return List.of();
        }
        Set<String> opts = new LinkedHashSet<>();
        opts.add(correctTonePinyin);
        List<Integer> tonedIndices = new ArrayList<>();
        for (int i = 0; i < syllables.length; i++) {
            String syl = syllables[i];
            if (syl.matches(".*[1-5]$")) {
                tonedIndices.add(i);
            }
        }
        if (tonedIndices.isEmpty()) {
            tonedIndices.add(0);
        }

        if (tonedIndices.size() == 1) {
            int pos = tonedIndices.get(0);
            String base = syllables[pos].replaceAll("[1-5]$", "");
            for (int tone = 1; tone <= 4; tone++) {
                String[] copy = syllables.clone();
                copy[pos] = base + tone;
                String variant = PinyinNormalizer.toToneMarkedPinyin(String.join(" ", copy));
                if (!variant.isBlank()) {
                    opts.add(variant);
                }
            }
        } else {
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            int attempts = 0;
            while (opts.size() < 4 && attempts < 32) {
                attempts++;
                String[] copy = syllables.clone();
                int pos = tonedIndices.get(attempts <= tonedIndices.size()
                        ? (attempts - 1)
                        : rng.nextInt(tonedIndices.size()));
                String orig = copy[pos];
                String base = orig.replaceAll("[1-5]$", "");
                int origTone = orig.matches(".*[1-5]$") ? (orig.charAt(orig.length() - 1) - '0') : 0;
                int newTone = 1 + rng.nextInt(4);
                if (newTone == origTone) {
                    newTone = (newTone % 4) + 1;
                }
                copy[pos] = base + newTone;
                // Occasionally vary a second syllable on longer words for richer distractors.
                if (attempts % 3 == 0 && tonedIndices.size() >= 2) {
                    int pos2 = tonedIndices.get((tonedIndices.indexOf(pos) + 1) % tonedIndices.size());
                    String orig2 = copy[pos2];
                    String base2 = orig2.replaceAll("[1-5]$", "");
                    int origTone2 = orig2.matches(".*[1-5]$") ? (orig2.charAt(orig2.length() - 1) - '0') : 0;
                    int newTone2 = (origTone2 % 4) + 1;
                    copy[pos2] = base2 + newTone2;
                }
                String variant = PinyinNormalizer.toToneMarkedPinyin(String.join(" ", copy));
                if (!variant.isBlank()) {
                    opts.add(variant);
                }
            }
        }

        List<String> list = new ArrayList<>(opts);
        if (list.size() > 4) {
            list = new ArrayList<>(list.subList(0, 4));
        }
        Collections.shuffle(list, ThreadLocalRandom.current());
        return List.copyOf(list);
    }

    /**
     * Redacts the target simplified word and any of its individual Hanzi characters from an English
     * gloss/definition so prompts and hints do not leak the answer in Chinese characters.
     *
     * @param definition raw English definition string
     * @param simplified target simplified Chinese word
     * @param chars extracted Hanzi characters of the target word
     * @return redacted definition string
     */
    private String redactTargetHanzi(String definition, String simplified, List<String> chars) {
        if (definition == null || definition.isBlank()) {
            return "";
        }
        String result = definition;
        if (simplified != null && !simplified.isBlank()) {
            result = result.replaceAll(Pattern.quote(simplified), "___");
        }
        if (chars != null) {
            for (String ch : chars) {
                if (ch != null && !ch.isBlank()) {
                    result = result.replaceAll(Pattern.quote(ch), "___");
                }
            }
        }
        // Collapse adjacent placeholder underscores produced by multi-char words.
        result = result.replaceAll("(?:___){2,}", "___");
        // Strip empty parentheticals left behind (e.g., "see (___)").
        result = result.replaceAll("\\s*\\(___\\)", "");
        return result.trim();
    }

    /**
     * Computes non-negative server-observed elapsed seconds since {@code startedAtIso}.
     *
     * @param startedAtIso stored ISO-8601 UTC start timestamp, or {@code null}
     * @param now current UTC timestamp
     * @return elapsed seconds, or {@code 0} if {@code startedAtIso} is missing or unparseable
     */
    private int computeServerElapsedSeconds(String startedAtIso, Instant now) {
        if (startedAtIso == null || startedAtIso.isBlank()) {
            return 0;
        }
        try {
            Instant startedAt = Instant.parse(startedAtIso.trim());
            long diff = java.time.Duration.between(startedAt, now).getSeconds();
            return (int) Math.clamp(diff, 0L, 86400L);
        } catch (java.time.format.DateTimeParseException ex) {
            return 0;
        }
    }

    /**
     * Resolves question count using HSK-tier defaults (L1–3: 20, L4–6: 25, L7–9: 30) when omitted.
     *
     * @param level HSK level ({@code 1..7})
     * @param requested nullable requested question count
     * @return bounded question count in {@code 10..40}
     */
    private int resolveQuestionCount(int level, Integer requested) {
        if (requested != null) {
            return Math.clamp(requested, 10, 40);
        }
        if (level <= 3) {
            return 20;
        }
        if (level <= 6) {
            return 25;
        }
        return 30;
    }

    /**
     * Resolves exam time limit using HSK-tier defaults (L1–3: 900s, L4–6: 1200s, L7–9: 1500s) when
     * omitted.
     *
     * @param level HSK level ({@code 1..7})
     * @param requested nullable requested time limit in seconds
     * @return bounded time limit in {@code 60..3600}
     */
    private int resolveTimeLimitSeconds(int level, Integer requested) {
        if (requested != null) {
            return Math.clamp(requested, 60, 3600);
        }
        if (level <= 3) {
            return 900;
        }
        if (level <= 6) {
            return 1200;
        }
        return 1500;
    }

    /**
     * Extracts ordered Hanzi code points from a Chinese word.
     *
     * @param text simplified Chinese text
     * @return ordered list of single CJK character strings
     */
    private List<String> extractHanziCharacters(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> chars = new ArrayList<>();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                chars.add(new String(Character.toChars(cp)));
            }
            i += Character.charCount(cp);
        }
        return chars;
    }

    /**
     * Resolves a human-readable section label for a canonical section key.
     *
     * @param sectionKey machine-readable section key
     * @return display label
     */
    private String sectionLabel(String sectionKey) {
        return SECTION_LABELS.getOrDefault(sectionKey, sectionKey);
    }

    /**
     * Returns a non-null trimmed string.
     *
     * @param text nullable input text
     * @return trimmed string or empty
     */
    private String safeText(String text) {
        return text == null ? "" : text.trim();
    }

    /**
     * Rounds a floating-point fraction to three decimal places.
     *
     * @param value input fraction
     * @return rounded fraction
     */
    private double roundThreeDecimals(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /**
     * Internal question container pairing client-facing fields with the authoritative expected answer.
     *
     * @param entryId HSK entry ID
     * @param questionType concrete question type
     * @param promptText main prompt text
     * @param hintText secondary hint text
     * @param options multiple-choice options
     * @param audioClipKey optional offline audio clip key
     * @param targetChar first target Hanzi character exposed to client, or {@code null} when hidden
     * @param targetWord full target word exposed to client, or {@code null} when hidden
     * @param targetCharacters ordered target Hanzi characters exposed to client
     * @param targetCharacterCount character count for writing questions
     * @param expectedAnswer canonical expected answer
     * @param storedTargetWord authoritative server-side target word persisted for writing grading
     */
    private record BuiltQuestion(
            long entryId,
            String questionType,
            String promptText,
            String hintText,
            List<String> options,
            String audioClipKey,
            String targetChar,
            String targetWord,
            List<String> targetCharacters,
            int targetCharacterCount,
            String expectedAnswer,
            String storedTargetWord) {
    }

    /**
     * Outcome wrapper returned by {@link #submitMockExam(SubmitMockExamRequest)}.
     *
     * @param status outcome status ({@code COMPLETED}, {@code NOT_FOUND}, or {@code ALREADY_COMPLETED})
     * @param result graded result payload when {@code status == COMPLETED}, otherwise {@code null}
     */
    public record SubmitOutcome(SubmitStatus status, MockExamResultDto result) {

        /**
         * Creates a completed submission outcome.
         *
         * @param result graded mock exam result
         * @return completed outcome
         */
        public static SubmitOutcome completed(MockExamResultDto result) {
            return new SubmitOutcome(SubmitStatus.COMPLETED, result);
        }

        /**
         * Creates a not-found submission outcome.
         *
         * @return not-found outcome
         */
        public static SubmitOutcome notFound() {
            return new SubmitOutcome(SubmitStatus.NOT_FOUND, null);
        }

        /**
         * Creates an already-completed submission outcome.
         *
         * @return already-completed outcome
         */
        public static SubmitOutcome alreadyCompleted() {
            return new SubmitOutcome(SubmitStatus.ALREADY_COMPLETED, null);
        }
    }

    /**
     * Result states for mock exam submission processing.
     */
    public enum SubmitStatus {
        /**
         * Exam graded and persisted successfully.
         */
        COMPLETED,

        /**
         * Session ID was not found for the active learner profile.
         */
        NOT_FOUND,

        /**
         * Session was already submitted and completed previously.
         */
        ALREADY_COMPLETED
    }
}
