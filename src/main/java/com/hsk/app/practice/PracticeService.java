package com.hsk.app.practice;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingService;
import com.hsk.app.practice.PracticeModels.QuizAnswerResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import com.hsk.app.practice.PracticeModels.QuizQuestionDto;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeRepository.ClozePhrase;
import com.hsk.app.practice.PracticeRepository.QuizCandidate;
import com.hsk.app.speech.SpeechRepository;
import com.hsk.app.speech.SpeechRepository.SpeechAttemptSummary;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service generating HSK 3.0 practice questions (multiple choice, sentence cloze,
 * tone identification, listening comprehension, speaking pronunciation, and strict stroke-order handwriting)
 * and grading answers server-side.
 */
@Service
public class PracticeService {

    /**
     * Ordered question types cycled in {@code mixed} quiz mode.
     */
    private static final List<String> MIXED_TYPES = List.of(
            "hanzi_to_meaning",
            "meaning_to_hanzi",
            "cloze",
            "tone",
            "handwriting");

    /**
     * Repository for quiz candidate queries and session persistence.
     */
    private final PracticeRepository repository;

    /**
     * Handwriting service used to grade handwriting quiz questions strictly by stroke order.
     */
    private final HandwritingService handwritingService;

    /**
     * Speech repository used to verify persisted speaking quiz attempts server-side.
     */
    private final SpeechRepository speechRepository;

    /**
     * Constructs the practice service.
     *
     * @param repository practice repository
     * @param handwritingService handwriting service
     * @param speechRepository speech attempt repository
     */
    public PracticeService(
            PracticeRepository repository,
            HandwritingService handwritingService,
            SpeechRepository speechRepository) {
        this.repository = repository;
        this.handwritingService = handwritingService;
        this.speechRepository = speechRepository;
    }

    /**
     * Starts a new quiz session and generates up to {@code request.count()} questions.
     *
     * @param request quiz configuration
     * @return created session with generated questions
     */
    @Transactional
    public QuizSessionDto startQuiz(StartQuizRequest request) {
        int count = Math.clamp(request.count(), 1, 30);
        boolean requireAudio = "listening".equals(request.mode());
        List<QuizCandidate> candidates = repository.findCandidates(
                request.level(), request.focusWeak(), requireAudio, count * 2);

        List<QuizQuestionDto> questions = new ArrayList<>(count);
        int idx = 0;
        for (QuizCandidate candidate : candidates) {
            if (questions.size() >= count) {
                break;
            }
            String qType = "mixed".equals(request.mode())
                    ? MIXED_TYPES.get(idx % MIXED_TYPES.size())
                    : request.mode();
            QuizQuestionDto q = buildQuestion(candidate, qType, request.level());
            if (q != null) {
                questions.add(q);
                idx++;
            }
        }

        long sessionId = repository.createSession(request.level(), request.mode(), questions.size());
        return new QuizSessionDto(sessionId, request.level(), request.mode(), questions);
    }

    /**
     * Starts a lesson-scoped checkpoint quiz drawing questions exclusively from the lesson's
     * vocabulary entries while sourcing level-appropriate distractors.
     *
     * @param lessonId owning lesson ID
     * @param hskLevel HSK level of the lesson
     * @param entryIds lesson vocabulary entry IDs
     * @param count requested question count (clamped to {@code 1..15})
     * @return created lesson checkpoint session and questions
     */
    @Transactional
    public QuizSessionDto startLessonQuiz(long lessonId, int hskLevel, List<Long> entryIds, int count) {
        int boundedCount = Math.clamp(count, 1, 15);
        List<QuizCandidate> candidates = new ArrayList<>(repository.findCandidatesByIds(entryIds));
        Collections.shuffle(candidates, ThreadLocalRandom.current());

        List<QuizQuestionDto> questions = new ArrayList<>(boundedCount);
        int idx = 0;
        for (QuizCandidate candidate : candidates) {
            if (questions.size() >= boundedCount) {
                break;
            }
            String qType = MIXED_TYPES.get(idx % MIXED_TYPES.size());
            QuizQuestionDto q = buildQuestion(candidate, qType, hskLevel);
            if (q != null) {
                questions.add(q);
                idx++;
            }
        }

        long sessionId = repository.createSession(hskLevel, "lesson_checkpoint", questions.size(), lessonId);
        return new QuizSessionDto(sessionId, hskLevel, "lesson_checkpoint", questions);
    }

    /**
     * Checks whether a quiz session ID belongs to the specified lesson.
     *
     * @param sessionId quiz session ID
     * @param lessonId lesson ID
     * @return {@code true} if the session is owned by the lesson
     */
    public boolean isLessonQuizSession(long sessionId, long lessonId) {
        return repository.sessionBelongsToLesson(sessionId, lessonId);
    }

    /**
     * Grades all submitted answers for a quiz session and persists the completed session.
     *
     * @param request batch answer submission
     * @return optional grading summary, empty if the session ID does not exist
     */
    @Transactional
    public Optional<SubmitQuizResponse> submitQuiz(SubmitQuizRequest request) {
        if (!repository.sessionExists(request.sessionId())) {
            return Optional.empty();
        }
        List<QuizAnswerResult> results = new ArrayList<>(request.answers().size());
        int correctCount = 0;

        for (QuizAnswerSubmission sub : request.answers()) {
            QuizAnswerResult result = gradeSingleAnswer(sub);
            results.add(result);
            if (result.correct()) {
                correctCount++;
            }
            repository.saveAnswer(
                    request.sessionId(),
                    sub.entryId(),
                    sub.questionType(),
                    sub.promptText(),
                    result.expectedAnswer(),
                    result.submittedAnswer(),
                    result.correct());
        }

        int total = results.size();
        repository.completeSession(request.sessionId(), total, correctCount);
        double score = total == 0 ? 0.0 : Math.round(((double) correctCount / total) * 1000.0) / 1000.0;
        return Optional.of(new SubmitQuizResponse(request.sessionId(), total, correctCount, score, results));
    }

    /**
     * Builds one concrete question for a candidate vocabulary entry.
     *
     * @param target target vocabulary entry
     * @param qType requested question type
     * @param levelFilter HSK level filter used for distractors
     * @return generated {@link QuizQuestionDto}, or {@code null} if a fallback is unavailable
     */
    private QuizQuestionDto buildQuestion(QuizCandidate target, String qType, int levelFilter) {
        if ("speaking".equals(qType)) {
            return new QuizQuestionDto(
                    target.id(),
                    "speaking",
                    target.simplified(),
                    target.pinyinTone() + " — " + target.definition(),
                    List.of(),
                    null,
                    target.audioClipKey());
        }

        if ("listening".equals(qType)) {
            if (target.audioClipKey() != null && !target.audioClipKey().isBlank()) {
                return new QuizQuestionDto(
                        target.id(),
                        "listening",
                        "Listen and select the matching meaning",
                        "Tap Play to hear the word",
                        buildMeaningOptions(target, levelFilter),
                        null,
                        target.audioClipKey());
            }
            qType = "hanzi_to_meaning";
        }

        if ("cloze".equals(qType)) {
            Optional<ClozePhrase> maybePhrase = repository.findClozePhraseForEntry(target.id());
            if (maybePhrase.isPresent() && maybePhrase.get().chineseText().contains(target.simplified())) {
                ClozePhrase phrase = maybePhrase.get();
                String masked = phrase.chineseText().replaceFirst(
                        java.util.regex.Pattern.quote(target.simplified()), "____");
                List<String> options = buildWordOptions(target, levelFilter);
                return new QuizQuestionDto(
                        target.id(),
                        "cloze",
                        masked,
                        phrase.englishTranslation(),
                        options,
                        null,
                        null);
            }
            qType = "hanzi_to_meaning";
        }

        if ("handwriting".equals(qType)) {
            String targetChar = firstHanziCharacter(target.simplified());
            if (targetChar != null && handwritingService.getCharacter(targetChar).isPresent()) {
                return new QuizQuestionDto(
                        target.id(),
                        "handwriting",
                        "Write character '" + targetChar + "' (from " + target.simplified() + ")",
                        target.pinyinTone() + " — " + target.definition(),
                        List.of(),
                        targetChar,
                        target.audioClipKey());
            }
            qType = "meaning_to_hanzi";
        }

        if ("tone".equals(qType)) {
            List<String> toneOptions = buildToneOptions(target.pinyinTone(), target.pinyinNumbered());
            if (toneOptions.size() >= 2) {
                return new QuizQuestionDto(
                        target.id(),
                        "tone",
                        target.simplified(),
                        target.definition(),
                        toneOptions,
                        null,
                        null);
            }
            qType = "hanzi_to_meaning";
        }

        if ("meaning_to_hanzi".equals(qType)) {
            return new QuizQuestionDto(
                    target.id(),
                    "meaning_to_hanzi",
                    target.definition(),
                    target.pinyinTone(),
                    buildWordOptions(target, levelFilter),
                    null,
                    target.audioClipKey());
        }

        return new QuizQuestionDto(
                target.id(),
                "hanzi_to_meaning",
                target.simplified(),
                target.pinyinTone(),
                buildMeaningOptions(target, levelFilter),
                null,
                target.audioClipKey());
    }

    /**
     * Grades a single answer server-side against the canonical vocabulary entry or stroke engine.
     *
     * @param sub submitted answer
     * @return grading result with explanation
     */
    private QuizAnswerResult gradeSingleAnswer(QuizAnswerSubmission sub) {
        Optional<QuizCandidate> maybeCandidate = repository.findCandidateById(sub.entryId());
        if (maybeCandidate.isEmpty()) {
            return new QuizAnswerResult(
                    sub.entryId(), sub.questionType(), false, "", safeText(sub.submittedAnswer()),
                    "Entry not found.");
        }
        QuizCandidate target = maybeCandidate.get();
        String explanation = target.simplified() + " (" + target.pinyinTone() + ") — " + target.definition();

        if ("handwriting".equals(sub.questionType())) {
            String targetChar = sub.targetCharacter() != null && !sub.targetCharacter().isBlank()
                    ? sub.targetCharacter().trim()
                    : firstHanziCharacter(target.simplified());
            if (targetChar == null || sub.strokes() == null || sub.strokes().isEmpty()) {
                return new QuizAnswerResult(
                        sub.entryId(), "handwriting", false,
                        targetChar == null ? target.simplified() : targetChar,
                        "(no strokes)",
                        explanation);
            }
            Optional<HandwritingEvaluateResponse> eval = handwritingService.evaluate(
                    new HandwritingEvaluateRequest(targetChar, "freehand", sub.strokes()));
            boolean passed = eval.map(HandwritingEvaluateResponse::passed).orElse(false);
            String summary = eval.map(HandwritingEvaluateResponse::feedbackSummary)
                    .orElse("Character stroke data unavailable.");
            return new QuizAnswerResult(
                    sub.entryId(),
                    "handwriting",
                    passed,
                    targetChar,
                    passed ? "Stroke order passed" : summary,
                    explanation + " | " + summary);
        }

        if ("speaking".equals(sub.questionType())) {
            if (sub.speechAttemptId() == null) {
                return new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(no speech attempt)",
                        explanation);
            }
            Optional<SpeechAttemptSummary> maybeAttempt = speechRepository.findAttemptSummary(sub.speechAttemptId());
            if (maybeAttempt.isEmpty()) {
                return new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(speech attempt not found)",
                        explanation + " | Recorded attempt could not be verified.");
            }
            SpeechAttemptSummary attempt = maybeAttempt.get();
            String attemptExpected = attempt.expectedText() == null ? "" : attempt.expectedText().trim();
            boolean entryMatches = attempt.entryId() == null || attempt.entryId().longValue() == target.id();
            boolean textMatches = target.simplified().equals(attemptExpected);
            if (!entryMatches || !textMatches) {
                return new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(speech attempt mismatch)",
                        explanation + " | Recorded attempt does not match the quiz prompt.");
            }
            String recognized = attempt.recognizedText() == null || attempt.recognizedText().isBlank()
                    ? "(no speech detected)"
                    : attempt.recognizedText();
            long overallPct = Math.round(attempt.overallScore() * 100.0);
            long tonePct = Math.round(attempt.toneScore() * 100.0);
            return new QuizAnswerResult(
                    sub.entryId(),
                    "speaking",
                    attempt.passed(),
                    target.simplified(),
                    recognized + " (" + overallPct + "%)",
                    explanation + " | Recognized \"" + recognized + "\" (" + overallPct
                            + "%, tones " + tonePct + "%)");
        }

        String expected = switch (sub.questionType()) {
            case "meaning_to_hanzi", "cloze" -> target.simplified();
            case "tone" -> target.pinyinTone();
            default -> target.definition();
        };
        String submitted = safeText(sub.submittedAnswer());
        boolean correct = expected.equalsIgnoreCase(submitted);
        return new QuizAnswerResult(sub.entryId(), sub.questionType(), correct, expected, submitted, explanation);
    }

    /**
     * Builds four shuffled Chinese word options including the target word.
     *
     * @param target target vocabulary entry
     * @param levelFilter HSK level filter
     * @return shuffled option list
     */
    private List<String> buildWordOptions(QuizCandidate target, int levelFilter) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.simplified());
        for (QuizCandidate dist : repository.findDistractors(target.id(), levelFilter, 8)) {
            opts.add(dist.simplified());
            if (opts.size() >= 4) {
                break;
            }
        }
        List<String> list = new ArrayList<>(opts);
        Collections.shuffle(list, ThreadLocalRandom.current());
        return list;
    }

    /**
     * Builds four shuffled English definition options including the target definition.
     *
     * @param target target vocabulary entry
     * @param levelFilter HSK level filter
     * @return shuffled option list
     */
    private List<String> buildMeaningOptions(QuizCandidate target, int levelFilter) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.definition());
        for (QuizCandidate dist : repository.findDistractors(target.id(), levelFilter, 8)) {
            opts.add(dist.definition());
            if (opts.size() >= 4) {
                break;
            }
        }
        List<String> list = new ArrayList<>(opts);
        Collections.shuffle(list, ThreadLocalRandom.current());
        return list;
    }

    /**
     * Generates plausible tone-variant pinyin distractors for tone identification questions.
     *
     * @param correctTonePinyin canonical tone-marked pinyin
     * @param numberedPinyin tone-numbered pinyin
     * @return shuffled list of up to four distinct tone options
     */
    private List<String> buildToneOptions(String correctTonePinyin, String numberedPinyin) {
        String[] syllables = numberedPinyin.trim().split("\\s+");
        if (syllables.length == 0 || syllables[0].isEmpty()) {
            return List.of();
        }
        Set<String> opts = new LinkedHashSet<>();
        opts.add(correctTonePinyin);
        String baseFirst = syllables[0].replaceAll("[1-5]$", "");

        for (int tone = 1; tone <= 4; tone++) {
            String[] copy = syllables.clone();
            copy[0] = baseFirst + tone;
            String variant = PinyinNormalizer.toToneMarkedPinyin(String.join(" ", copy));
            if (!variant.isBlank()) {
                opts.add(variant);
            }
        }
        List<String> list = new ArrayList<>(opts);
        if (list.size() > 4) {
            list = new ArrayList<>(list.subList(0, 4));
        }
        Collections.shuffle(list, ThreadLocalRandom.current());
        return list;
    }

    /**
     * Extracts the first Hanzi code point from a Chinese string.
     *
     * @param text Chinese text
     * @return first CJK character string, or {@code null} if none present
     */
    private String firstHanziCharacter(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) {
                return new String(Character.toChars(cp));
            }
            i += Character.charCount(cp);
        }
        return null;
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
}
