package com.hsk.app.practice;

import com.hsk.app.dataprep.PinyinNormalizer;
import com.hsk.app.handwriting.HandwritingModels.ConfusableItemDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingService;
import com.hsk.app.practice.PracticeModels.CharacterGradeResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import com.hsk.app.practice.PracticeModels.QuizQuestionDto;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.StartTonePairDrillRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeRepository.ClozePhrase;
import com.hsk.app.practice.PracticeRepository.MeasureWordCandidate;
import com.hsk.app.practice.PracticeRepository.PolyphoneWordRow;
import com.hsk.app.practice.PracticeRepository.QuizCandidate;
import com.hsk.app.practice.PracticeRepository.QuizSessionMeta;
import com.hsk.app.practice.PracticeRepository.StoredQuizQuestion;
import com.hsk.app.speech.SpeechRepository;
import com.hsk.app.speech.SpeechRepository.SpeechAttemptSummary;
import com.hsk.app.speech.ToneSandhiNormalizer;
import com.hsk.app.speech.ToneSandhiNormalizer.SandhiSyllable;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Service generating HSK 3.0 practice questions (multiple choice, sentence cloze,
 * tone identification, listening comprehension, audio dictation, speaking pronunciation,
 * sentence reordering, measure-word collocations, polyphone readings, and multi-character
 * strict stroke-order handwriting) and grading answers server-side.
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
            "handwriting",
            "sentence_reorder");

    /**
     * Ordered question types cycled in lesson checkpoint quizzes (with optional audio listening upgrade).
     */
    private static final List<String> LESSON_CHECKPOINT_TYPES = List.of(
            "hanzi_to_meaning",
            "meaning_to_hanzi",
            "cloze",
            "tone",
            "handwriting");

    /**
     * Regex stripping Chinese/ASCII punctuation and whitespace when grading {@code sentence_reorder}.
     */
    private static final java.util.regex.Pattern PUNCT_STRIP =
            java.util.regex.Pattern.compile("[\\s\\p{P}，。！？；：、“”‘’（）《》【】—…·]+");

    /**
     * Regex matching CC-CEDICT classifier annotation lists ({@code CL:...}).
     */
    private static final java.util.regex.Pattern CL_SECTION_PATTERN =
            java.util.regex.Pattern.compile("CL:([^/;\\]\\)]+)");

    /**
     * Regex matching bracketed pinyin annotations inside CC-CEDICT classifier items.
     */
    private static final java.util.regex.Pattern BRACKET_PINYIN_PATTERN =
            java.util.regex.Pattern.compile("\\[[^\\]]*\\]");

    /**
     * Regex extracting contiguous CJK Unified Ideograph sequences.
     */
    private static final java.util.regex.Pattern CJK_RUN_PATTERN =
            java.util.regex.Pattern.compile("[\\u4E00-\\u9FFF]+");

    /**
     * Curated pool of 40 common HSK classifiers used as unambiguous distractors.
     */
    private static final List<String> COMMON_CLASSIFIERS = List.of(
            "个", "本", "张", "条", "只", "位", "把", "件", "块", "辆",
            "间", "台", "支", "根", "片", "颗", "座", "场", "份", "道",
            "门", "部", "顿", "套", "项", "笔", "名", "封", "朵", "双",
            "瓶", "杯", "碗", "盘", "棵", "匹", "头", "艘", "架", "栋");

    /**
     * Characters excluded from polyphone drills because their alternating readings are tone sandhi.
     */
    private static final Set<String> SANDHI_ONLY_CHARS = Set.of("不", "一");

    /**
     * Toned pinyin vowels used to exclude neutral-tone syllables from polyphone drills.
     */
    private static final String TONED_VOWELS = "āáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜ";

    /**
     * Thread-safe Jackson 3 mapper for parsing {@code example_phrases.tokens_json}.
     */
    private static final ObjectMapper TOKEN_MAPPER = new ObjectMapper();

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
     * Lazily constructed read-only index of true non-neutral polyphone characters across HSK 1–9.
     */
    private volatile PolyphoneIndex polyphoneIndex;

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
     * Starts a new quiz session and generates up to {@code request.count()} questions, optionally
     * scoped strictly to entries in a learner-owned custom word list.
     *
     * @param request quiz configuration
     * @return created session with generated questions
     */
    @Transactional
    public QuizSessionDto startQuiz(StartQuizRequest request) {
        int count = Math.clamp(request.count(), 1, 30);
        Long listId = request.listId();
        boolean listScoped = listId != null;
        if (listScoped) {
            if (!repository.wordListExistsForProfile(listId)) {
                throw new PracticeWordListNotFoundException("Word list not found: " + listId);
            }
            if (repository.countEntriesInWordList(listId) == 0) {
                throw new PracticeWordListEmptyException("Word list has no entries: " + listId);
            }
        }

        int effectiveLevelFilter = listScoped ? 0 : request.level();
        List<QuizQuestionDto> questions = new ArrayList<>(count);
        List<String> expectedAnswers = new ArrayList<>(count);

        if (!listScoped && "sentence_reorder".equals(request.mode())) {
            List<PracticeRepository.ReorderPhrase> phrases =
                    repository.findReorderPhrasesByLevel(request.level(), count * 5);
            Set<String> seenSentences = new HashSet<>();
            for (PracticeRepository.ReorderPhrase phrase : phrases) {
                if (questions.size() >= count) {
                    break;
                }
                if (phrase.chineseText() == null || !seenSentences.add(phrase.chineseText())) {
                    continue;
                }
                BuiltQuizItem item = buildReorderFromPhrase(phrase);
                if (item != null) {
                    questions.add(item.question());
                    expectedAnswers.add(item.expectedAnswer());
                }
            }
            long sessionId = repository.createSession(effectiveLevelFilter, request.mode(), questions.size());
            repository.saveSessionQuestions(sessionId, questions, expectedAnswers);
            return new QuizSessionDto(sessionId, effectiveLevelFilter, request.mode(), questions);
        }

        if ("measure_word".equals(request.mode())) {
            List<BuiltQuizItem> items = buildMeasureWordQuestions(
                    request.level(), listId, request.focusWeak(), count);
            for (BuiltQuizItem item : items) {
                questions.add(item.question());
                expectedAnswers.add(item.expectedAnswer());
            }
            long sessionId = repository.createSession(effectiveLevelFilter, request.mode(), questions.size());
            repository.saveSessionQuestions(sessionId, questions, expectedAnswers);
            return new QuizSessionDto(sessionId, effectiveLevelFilter, request.mode(), questions);
        }

        if ("polyphone".equals(request.mode())) {
            List<BuiltQuizItem> items = buildPolyphoneQuestions(
                    request.level(), listId, request.focusWeak(), count);
            for (BuiltQuizItem item : items) {
                questions.add(item.question());
                expectedAnswers.add(item.expectedAnswer());
            }
            long sessionId = repository.createSession(effectiveLevelFilter, request.mode(), questions.size());
            repository.saveSessionQuestions(sessionId, questions, expectedAnswers);
            return new QuizSessionDto(sessionId, effectiveLevelFilter, request.mode(), questions);
        }

        List<QuizCandidate> candidates;
        if (listScoped) {
            candidates = loadWordListCandidates(listId, request.mode(), request.focusWeak(), count);
        } else if ("dictation".equals(request.mode())) {
            Map<Long, QuizCandidate> merged = new LinkedHashMap<>();
            for (QuizCandidate c : repository.findCandidates(
                    request.level(), request.focusWeak(), true, count * 2)) {
                merged.putIfAbsent(c.id(), c);
            }
            if (merged.size() < count) {
                for (QuizCandidate c : repository.findCandidates(
                        request.level(), request.focusWeak(), false, count * 2)) {
                    merged.putIfAbsent(c.id(), c);
                }
            }
            candidates = new ArrayList<>(merged.values());
        } else if ("confusable_choice".equals(request.mode()) || "confusable_handwriting".equals(request.mode())) {
            candidates = buildConfusableCandidatePool(request.level(), request.focusWeak(), count);
        } else {
            boolean requireAudio = "listening".equals(request.mode());
            candidates = repository.findCandidates(
                    request.level(), request.focusWeak(), requireAudio, count * 2);
        }

        int idx = 0;
        Set<String> seenReorderSentences = new HashSet<>();
        for (QuizCandidate candidate : candidates) {
            if (questions.size() >= count) {
                break;
            }
            String qType = "mixed".equals(request.mode())
                    ? MIXED_TYPES.get(idx % MIXED_TYPES.size())
                    : request.mode();
            int distractorLevel = listScoped ? candidate.hskLevel() : request.level();
            BuiltQuizItem item = buildQuizItem(
                    candidate, qType, distractorLevel, listScoped, seenReorderSentences);
            if (item != null) {
                questions.add(item.question());
                expectedAnswers.add(item.expectedAnswer());
                idx++;
            }
        }

        long sessionId = repository.createSession(effectiveLevelFilter, request.mode(), questions.size());
        repository.saveSessionQuestions(sessionId, questions, expectedAnswers);
        return new QuizSessionDto(sessionId, effectiveLevelFilter, request.mode(), questions);
    }

    /**
     * Loads candidate entries strictly from a profile-owned custom word list according to quiz mode.
     *
     * @param listId custom word list primary key
     * @param mode requested quiz mode
     * @param focusWeak whether to prioritize weak items first
     * @param count requested question count
     * @return ordered list of candidate entries from the word list
     */
    private List<QuizCandidate> loadWordListCandidates(
            long listId,
            String mode,
            boolean focusWeak,
            int count) {
        if ("dictation".equals(mode)) {
            Map<Long, QuizCandidate> merged = new LinkedHashMap<>();
            for (QuizCandidate c : repository.findCandidatesForWordList(listId, focusWeak, true, count * 2)) {
                merged.putIfAbsent(c.id(), c);
            }
            if (merged.size() < count) {
                for (QuizCandidate c : repository.findCandidatesForWordList(listId, focusWeak, false, count * 2)) {
                    merged.putIfAbsent(c.id(), c);
                }
            }
            return new ArrayList<>(merged.values());
        }
        if ("listening".equals(mode)) {
            List<QuizCandidate> withAudio = repository.findCandidatesForWordList(listId, focusWeak, true, count * 2);
            if (!withAudio.isEmpty()) {
                return withAudio;
            }
            return repository.findCandidatesForWordList(listId, focusWeak, false, count * 2);
        }
        return repository.findCandidatesForWordList(listId, focusWeak, false, count * 2);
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
        return startLessonQuiz(lessonId, hskLevel, entryIds, count, List.of());
    }

    /**
     * Starts a lesson-scoped checkpoint quiz, optionally restricted to {@code retryEntryIds}
     * intersected with the lesson's entries for targeted missed-item remediation.
     *
     * @param lessonId owning lesson ID
     * @param hskLevel HSK level of the lesson
     * @param entryIds lesson vocabulary entry IDs
     * @param count requested question count (clamped to {@code 1..15})
     * @param retryEntryIds optional subset of lesson entry IDs to retry exclusively
     * @return created lesson checkpoint session and questions
     */
    @Transactional
    public QuizSessionDto startLessonQuiz(
            long lessonId,
            int hskLevel,
            List<Long> entryIds,
            int count,
            List<Long> retryEntryIds) {
        int boundedCount = Math.clamp(count, 1, 15);
        List<Long> targetIds = entryIds;
        if (retryEntryIds != null && !retryEntryIds.isEmpty()) {
            Set<Long> allowed = new HashSet<>(entryIds);
            List<Long> filtered = retryEntryIds.stream()
                    .filter(allowed::contains)
                    .distinct()
                    .toList();
            if (!filtered.isEmpty()) {
                targetIds = filtered;
            }
        }
        List<QuizCandidate> candidates = new ArrayList<>(repository.findCandidatesByIds(targetIds));
        Collections.shuffle(candidates, ThreadLocalRandom.current());

        List<QuizQuestionDto> questions = new ArrayList<>(boundedCount);
        List<String> expectedAnswers = new ArrayList<>(boundedCount);
        Set<String> seenReorderSentences = new HashSet<>();
        int idx = 0;
        for (QuizCandidate candidate : candidates) {
            if (questions.size() >= boundedCount) {
                break;
            }
            String qType = LESSON_CHECKPOINT_TYPES.get(idx % LESSON_CHECKPOINT_TYPES.size());
            if ("meaning_to_hanzi".equals(qType)
                    && candidate.audioClipKey() != null
                    && !candidate.audioClipKey().isBlank()
                    && (idx % 2 == 1)) {
                qType = "listening";
            }
            BuiltQuizItem item = buildQuizItem(
                    candidate, qType, hskLevel, false, seenReorderSentences);
            if (item == null) {
                item = buildQuizItem(candidate, "hanzi_to_meaning", hskLevel, false, seenReorderSentences);
            }
            if (item != null) {
                questions.add(item.question());
                expectedAnswers.add(item.expectedAnswer());
                idx++;
            }
        }

        long sessionId = repository.createSession(hskLevel, "lesson_checkpoint", questions.size(), lessonId);
        repository.saveSessionQuestions(sessionId, questions, expectedAnswers);
        return new QuizSessionDto(sessionId, hskLevel, "lesson_checkpoint", questions);
    }

    /**
     * Starts a targeted 2-character tone-pair or sandhi drill session drawing HSK words matching
     * the requested canonical tone pair or sandhi rule.
     *
     * @param request tone-pair drill parameters
     * @return created drill session with matching questions
     */
    @Transactional
    public QuizSessionDto startTonePairDrill(StartTonePairDrillRequest request) {
        int count = Math.clamp(request.count(), 1, 20);
        boolean requireAudio = "listening".equals(request.drillMode());
        String sandhiRule = safeText(request.sandhiRule());

        List<QuizCandidate> matches = filterTonePairCandidates(
                repository.findTwoCharCandidates(request.level(), requireAudio),
                request.firstTone(),
                request.secondTone(),
                sandhiRule,
                count);

        if (matches.size() < count && request.level() > 0) {
            Set<Long> seenIds = new LinkedHashSet<>();
            for (QuizCandidate m : matches) {
                seenIds.add(m.id());
            }
            List<QuizCandidate> fallback = filterTonePairCandidates(
                    repository.findTwoCharCandidates(0, requireAudio),
                    request.firstTone(),
                    request.secondTone(),
                    sandhiRule,
                    count);
            for (QuizCandidate cand : fallback) {
                if (matches.size() >= count) {
                    break;
                }
                if (seenIds.add(cand.id())) {
                    matches.add(cand);
                }
            }
        }

        List<QuizQuestionDto> questions = new ArrayList<>(count);
        for (QuizCandidate candidate : matches) {
            if (questions.size() >= count) {
                break;
            }
            QuizQuestionDto q = buildQuestion(candidate, request.drillMode(), request.level());
            if (q != null) {
                questions.add(q);
            }
        }

        String modeLabel = sandhiRule.isEmpty()
                ? "tone_pair_" + request.firstTone() + "_" + request.secondTone()
                : "tone_pair_" + sandhiRule;
        long sessionId = repository.createSession(request.level(), modeLabel, questions.size());
        repository.saveSessionQuestions(sessionId, questions);
        return new QuizSessionDto(sessionId, request.level(), modeLabel, questions);
    }

    /**
     * Filters 2-character candidates down to those matching either a sandhi rule or canonical tone pair.
     *
     * @param candidates raw 2-character candidates
     * @param firstTone target first canonical tone (1–4)
     * @param secondTone target second canonical tone (1–4)
     * @param sandhiRule optional sandhi rule key
     * @param limit maximum matches to collect
     * @return mutable list of matching candidates
     */
    private List<QuizCandidate> filterTonePairCandidates(
            List<QuizCandidate> candidates,
            int firstTone,
            int secondTone,
            String sandhiRule,
            int limit) {
        List<QuizCandidate> matches = new ArrayList<>(limit);
        for (QuizCandidate cand : candidates) {
            if (matches.size() >= limit) {
                break;
            }
            List<String> hanzi = ToneSandhiNormalizer.extractHanziCharacters(cand.simplified());
            if (hanzi.size() != 2) {
                continue;
            }
            List<SandhiSyllable> syllables = ToneSandhiNormalizer.normalize(
                    cand.simplified(), cand.pinyinNumbered());
            if (syllables.size() != 2) {
                continue;
            }
            SandhiSyllable s0 = syllables.get(0);
            SandhiSyllable s1 = syllables.get(1);
            if (matchesTonePairRule(s0, s1, firstTone, secondTone, sandhiRule)) {
                matches.add(cand);
            }
        }
        return matches;
    }

    /**
     * Evaluates whether a 2-syllable word satisfies the requested tone-pair or sandhi drill criterion.
     *
     * @param s0 first syllable metadata
     * @param s1 second syllable metadata
     * @param firstTone canonical first tone
     * @param secondTone canonical second tone
     * @param sandhiRule optional sandhi rule identifier
     * @return {@code true} if the word matches
     */
    private boolean matchesTonePairRule(
            SandhiSyllable s0,
            SandhiSyllable s1,
            int firstTone,
            int secondTone,
            String sandhiRule) {
        if ("third_tone_sandhi".equals(sandhiRule)) {
            return s0.canonicalTone() == 3 && s1.canonicalTone() == 3;
        }
        if ("bu_sandhi".equals(sandhiRule)) {
            return "不".equals(s0.character())
                    && (s0.canonicalTone() == 4 || s0.spokenTone() == 2)
                    && s1.canonicalTone() == 4;
        }
        if ("yi_to_t2".equals(sandhiRule)) {
            return "一".equals(s0.character())
                    && (s0.canonicalTone() == 1 || s0.spokenTone() == 2)
                    && s1.canonicalTone() == 4;
        }
        if ("yi_to_t4".equals(sandhiRule)) {
            return "一".equals(s0.character())
                    && (s0.canonicalTone() == 1 || s0.spokenTone() == 4)
                    && s1.canonicalTone() >= 1
                    && s1.canonicalTone() <= 3;
        }
        return s0.canonicalTone() == firstTone && s1.canonicalTone() == secondTone;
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
        Optional<QuizSessionMeta> maybeMeta = repository.findSessionMeta(request.sessionId());
        if (maybeMeta.isEmpty()) {
            return Optional.empty();
        }
        QuizSessionMeta meta = maybeMeta.get();
        if (meta.completedAt() != null) {
            throw new QuizSessionAlreadyCompletedException("Quiz session has already been submitted.");
        }

        List<StoredQuizQuestion> storedQuestions = repository.findSessionQuestions(request.sessionId());
        List<QuizAnswerResult> results = new ArrayList<>();
        Set<Long> usedSpeechAttemptIds = new HashSet<>();
        int correctCount = 0;

        if (!storedQuestions.isEmpty()) {
            boolean[] matched = new boolean[request.answers().size()];
            for (StoredQuizQuestion sq : storedQuestions) {
                int matchIdx = findMatchingSubmissionIndex(sq, request.answers(), matched);
                QuizAnswerSubmission authoritativeSub;
                Long verifiedSpeechAttemptId = null;
                QuizAnswerResult result;

                if (matchIdx < 0) {
                    authoritativeSub = new QuizAnswerSubmission(
                            sq.entryId(),
                            sq.questionType(),
                            sq.promptText(),
                            "(no answer submitted)",
                            null,
                            sq.targetCharacter(),
                            null,
                            null);
                    result = buildUnansweredResult(sq);
                } else {
                    matched[matchIdx] = true;
                    QuizAnswerSubmission submitted = request.answers().get(matchIdx);
                    authoritativeSub = new QuizAnswerSubmission(
                            sq.entryId(),
                            sq.questionType(),
                            sq.promptText(),
                            submitted.submittedAnswer(),
                            submitted.strokes(),
                            sq.targetCharacter(),
                            submitted.speechAttemptId(),
                            submitted.characterStrokes());
                    GradedAnswer graded = gradeSingleAnswerWithMetadata(
                            authoritativeSub, meta.startedAt(), usedSpeechAttemptIds, sq.expectedAnswer());
                    result = graded.result();
                    verifiedSpeechAttemptId = graded.verifiedSpeechAttemptId();
                }

                results.add(result);
                if (result.correct()) {
                    correctCount++;
                }
                if (repository.findCandidateById(sq.entryId()).isPresent()) {
                    repository.saveAnswer(
                            request.sessionId(),
                            sq.entryId(),
                            sq.questionType(),
                            sq.promptText(),
                            result.expectedAnswer(),
                            result.submittedAnswer(),
                            result.correct(),
                            verifiedSpeechAttemptId);
                }
            }
            int total = storedQuestions.size();
            repository.completeSession(request.sessionId(), total, correctCount);
            double score = Math.round(((double) correctCount / total) * 1000.0) / 1000.0;
            return Optional.of(new SubmitQuizResponse(request.sessionId(), total, correctCount, score, results));
        }

        // Legacy fallback for pre-V11 in-progress sessions without quiz_session_questions rows.
        for (QuizAnswerSubmission sub : request.answers()) {
            boolean entryExists = repository.findCandidateById(sub.entryId()).isPresent();
            GradedAnswer graded = gradeSingleAnswerWithMetadata(sub, meta.startedAt(), usedSpeechAttemptIds, null);
            QuizAnswerResult result = graded.result();
            results.add(result);
            if (result.correct()) {
                correctCount++;
            }
            if (entryExists) {
                repository.saveAnswer(
                        request.sessionId(),
                        sub.entryId(),
                        sub.questionType(),
                        sub.promptText(),
                        result.expectedAnswer(),
                        result.submittedAnswer(),
                        result.correct(),
                        graded.verifiedSpeechAttemptId());
            }
        }

        int total = results.size();
        repository.completeSession(request.sessionId(), total, correctCount);
        double score = total == 0 ? 0.0 : Math.round(((double) correctCount / total) * 1000.0) / 1000.0;
        return Optional.of(new SubmitQuizResponse(request.sessionId(), total, correctCount, score, results));
    }

    /**
     * Matches an authoritative stored question against at most one submitted answer, preferring an
     * exact {@code (entryId, questionType, promptText)} match, then {@code (entryId, questionType)},
     * before falling back to {@code entryId}.
     *
     * @param sq stored authoritative question
     * @param submissions client-submitted answer list
     * @param matched tracking array of already-claimed submission indices
     * @return matched index in {@code submissions}, or {@code -1} if unanswered
     */
    private int findMatchingSubmissionIndex(
            StoredQuizQuestion sq,
            List<QuizAnswerSubmission> submissions,
            boolean[] matched) {
        for (int i = 0; i < submissions.size(); i++) {
            if (matched[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submissions.get(i);
            if (sub.entryId() == sq.entryId()
                    && sq.questionType().equals(sub.questionType())
                    && sq.promptText().equals(sub.promptText())) {
                return i;
            }
        }
        for (int i = 0; i < submissions.size(); i++) {
            if (matched[i]) {
                continue;
            }
            QuizAnswerSubmission sub = submissions.get(i);
            if (sub.entryId() == sq.entryId() && sq.questionType().equals(sub.questionType())) {
                return i;
            }
        }
        for (int i = 0; i < submissions.size(); i++) {
            if (matched[i]) {
                continue;
            }
            if (submissions.get(i).entryId() == sq.entryId()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Builds an incorrect grading result for a stored question omitted from the client submission.
     *
     * @param sq unanswered authoritative question
     * @return incorrect {@link QuizAnswerResult}
     */
    private QuizAnswerResult buildUnansweredResult(StoredQuizQuestion sq) {
        Optional<QuizCandidate> maybeCandidate = repository.findCandidateById(sq.entryId());
        if (maybeCandidate.isEmpty()) {
            return new QuizAnswerResult(
                    sq.entryId(), sq.questionType(), false, "", "(no answer submitted)",
                    "Entry not found.", List.of());
        }
        QuizCandidate target = maybeCandidate.get();
        String expected = switch (sq.questionType()) {
            case "sentence_reorder", "measure_word", "polyphone" ->
                    sq.expectedAnswer() != null && !sq.expectedAnswer().isBlank()
                            ? sq.expectedAnswer()
                            : target.simplified();
            case "meaning_to_hanzi", "cloze", "confusable_choice", "handwriting", "dictation",
                    "confusable_handwriting", "speaking" -> target.simplified();
            case "tone" -> target.pinyinTone();
            default -> target.definition();
        };
        String explanation = target.simplified() + " (" + target.pinyinTone() + ") — " + target.definition()
                + " | No answer submitted.";
        return new QuizAnswerResult(
                sq.entryId(), sq.questionType(), false, expected, "(no answer submitted)", explanation, List.of());
    }

    /**
     * Builds one concrete question paired with an optional authoritative expected answer
     * (populated for {@code sentence_reorder} items).
     *
     * @param target target vocabulary entry
     * @param qType requested question type
     * @param levelFilter HSK level filter used for distractors
     * @param listScoped whether the session is strictly scoped to a custom word list
     * @param seenReorderSentences sentences already selected for {@code sentence_reorder} in this session
     * @return built quiz item pairing client DTO and optional stored expected answer
     */
    private BuiltQuizItem buildQuizItem(
            QuizCandidate target,
            String qType,
            int levelFilter,
            boolean listScoped,
            Set<String> seenReorderSentences) {
        if ("sentence_reorder".equals(qType)) {
            for (PracticeRepository.ReorderPhrase phrase
                    : repository.findReorderPhrasesForEntry(target.id(), 10)) {
                if (phrase.chineseText() == null || seenReorderSentences.contains(phrase.chineseText())) {
                    continue;
                }
                BuiltQuizItem item = buildReorderFromPhrase(phrase);
                if (item != null) {
                    seenReorderSentences.add(phrase.chineseText());
                    return item;
                }
            }
            if (!listScoped) {
                for (PracticeRepository.ReorderPhrase phrase
                        : repository.findReorderPhrasesByLevel(levelFilter, 15)) {
                    if (phrase.chineseText() == null || seenReorderSentences.contains(phrase.chineseText())) {
                        continue;
                    }
                    BuiltQuizItem item = buildReorderFromPhrase(phrase);
                    if (item != null) {
                        seenReorderSentences.add(phrase.chineseText());
                        return item;
                    }
                }
            }
            return new BuiltQuizItem(buildQuestion(target, "hanzi_to_meaning", levelFilter), null);
        }
        return new BuiltQuizItem(buildQuestion(target, qType, levelFilter), null);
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
                    List.of(),
                    0,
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
                        List.of(),
                        0,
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
                        List.of(),
                        0,
                        null);
            }
            qType = "hanzi_to_meaning";
        }

        if ("handwriting".equals(qType)) {
            List<String> chars = extractHanziCharacters(target.simplified());
            if (hasStrokeDataForAll(chars)) {
                String prompt = chars.size() == 1
                        ? "Write character '" + chars.get(0) + "' (from " + target.simplified() + ")"
                        : "Write '" + target.simplified() + "' in strict stroke order ("
                                + chars.size() + " characters)";
                return new QuizQuestionDto(
                        target.id(),
                        "handwriting",
                        prompt,
                        target.pinyinTone() + " — " + target.definition(),
                        List.of(),
                        chars.get(0),
                        List.copyOf(chars),
                        chars.size(),
                        target.audioClipKey());
            }
            qType = "meaning_to_hanzi";
        }

        if ("dictation".equals(qType)) {
            List<String> chars = extractHanziCharacters(target.simplified());
            if (hasStrokeDataForAll(chars)) {
                String unit = chars.size() == 1 ? "character" : "characters";
                String hint = (target.audioClipKey() != null && !target.audioClipKey().isBlank())
                        ? "听写 Dictation — Listen and write all " + chars.size() + " " + unit
                                + " freehand in strict stroke order"
                        : "听写 Dictation — Write all " + chars.size() + " " + unit
                                + " from memory in strict stroke order";
                return new QuizQuestionDto(
                        target.id(),
                        "dictation",
                        redactDictationPrompt(target.definition(), target.simplified(), chars),
                        hint,
                        List.of(),
                        null,
                        List.of(),
                        chars.size(),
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
                        List.of(),
                        0,
                        null);
            }
            qType = "hanzi_to_meaning";
        }

        if ("confusable_choice".equals(qType)) {
            List<String> opts = buildConfusableWordOptions(target, levelFilter);
            return new QuizQuestionDto(
                    target.id(),
                    "confusable_choice",
                    target.definition(),
                    target.pinyinTone() + " · Distinguish confusable / homophone Hanzi",
                    opts,
                    null,
                    List.of(),
                    0,
                    target.audioClipKey());
        }

        if ("confusable_handwriting".equals(qType)) {
            List<String> chars = extractHanziCharacters(target.simplified());
            if (hasStrokeDataForAll(chars)) {
                List<String> contrasts = gatherConfusableContrasts(target, 3);
                String hint = target.pinyinTone() + (contrasts.isEmpty()
                        ? " · Write from memory in strict stroke order"
                        : " · Distinguish from: " + String.join(" / ", contrasts));
                return new QuizQuestionDto(
                        target.id(),
                        "confusable_handwriting",
                        target.definition(),
                        hint,
                        List.of(),
                        null,
                        List.of(),
                        chars.size(),
                        target.audioClipKey());
            }
            qType = "meaning_to_hanzi";
        }

        if ("meaning_to_hanzi".equals(qType)) {
            return new QuizQuestionDto(
                    target.id(),
                    "meaning_to_hanzi",
                    target.definition(),
                    target.pinyinTone(),
                    buildWordOptions(target, levelFilter),
                    null,
                    List.of(),
                    0,
                    target.audioClipKey());
        }

        return new QuizQuestionDto(
                target.id(),
                "hanzi_to_meaning",
                target.simplified(),
                target.pinyinTone(),
                buildMeaningOptions(target, levelFilter),
                null,
                List.of(),
                0,
                target.audioClipKey());
    }

    /**
     * Grades a single answer server-side against the canonical vocabulary entry, stored expected
     * answer, stroke engine, or verified single-use speech attempt.
     *
     * @param sub submitted answer
     * @param sessionStartedAt UTC timestamp when the quiz session began, or {@code null}
     * @param usedSpeechAttemptIds set of speech attempt IDs already consumed within this submission
     * @param storedExpectedAnswer optional authoritative expected answer from {@code quiz_session_questions}
     * @return graded answer paired with the verified speech attempt ID to persist, if any
     */
    private GradedAnswer gradeSingleAnswerWithMetadata(
            QuizAnswerSubmission sub,
            Instant sessionStartedAt,
            Set<Long> usedSpeechAttemptIds,
            String storedExpectedAnswer) {
        Optional<QuizCandidate> maybeCandidate = repository.findCandidateById(sub.entryId());
        if (maybeCandidate.isEmpty()) {
            return new GradedAnswer(new QuizAnswerResult(
                    sub.entryId(), sub.questionType(), false, "", safeText(sub.submittedAnswer()),
                    "Entry not found.", List.of()), null);
        }
        QuizCandidate target = maybeCandidate.get();
        String explanation = target.simplified() + " (" + target.pinyinTone() + ") — " + target.definition();

        if ("sentence_reorder".equals(sub.questionType())) {
            String expected = storedExpectedAnswer != null && !storedExpectedAnswer.isBlank()
                    ? storedExpectedAnswer
                    : target.simplified();
            String submitted = safeText(sub.submittedAnswer());
            String normExpected = stripPunctuationAndWhitespace(expected);
            String normSubmitted = stripPunctuationAndWhitespace(submitted);
            boolean correct = !normExpected.isEmpty() && normExpected.equals(normSubmitted);
            String detail = expected + " | " + explanation;
            return new GradedAnswer(new QuizAnswerResult(
                    sub.entryId(), "sentence_reorder", correct, expected, submitted, detail, List.of()), null);
        }

        if ("measure_word".equals(sub.questionType())) {
            Set<String> allValid = extractClassifiers(
                    repository.findAllCedictDefinitionsForSimplified(target.simplified()));
            String expected = storedExpectedAnswer != null && !storedExpectedAnswer.isBlank()
                    ? storedExpectedAnswer.trim()
                    : allValid.stream().findFirst().orElse("个");
            String submitted = safeText(sub.submittedAnswer());
            boolean correct = !submitted.isEmpty()
                    && (submitted.equals(expected) || allValid.contains(submitted));
            String validNote = allValid.isEmpty()
                    ? ""
                    : " | Valid CL: " + String.join("、", allValid);
            String detail = "一" + expected + target.simplified() + " — " + explanation + validNote;
            return new GradedAnswer(new QuizAnswerResult(
                    sub.entryId(), "measure_word", correct, expected, submitted, detail, List.of()), null);
        }

        if ("polyphone".equals(sub.questionType())) {
            String expected = storedExpectedAnswer != null && !storedExpectedAnswer.isBlank()
                    ? storedExpectedAnswer.trim()
                    : target.pinyinTone();
            String submitted = safeText(sub.submittedAnswer());
            boolean correct = !expected.isEmpty() && expected.equalsIgnoreCase(submitted);
            String contrastNote = buildPolyphoneContrastNote(sub.targetCharacter(), expected);
            String detail = explanation + contrastNote;
            return new GradedAnswer(new QuizAnswerResult(
                    sub.entryId(), "polyphone", correct, expected, submitted, detail, List.of()), null);
        }

        if ("handwriting".equals(sub.questionType())
                || "dictation".equals(sub.questionType())
                || "confusable_handwriting".equals(sub.questionType())) {
            return new GradedAnswer(gradeWritingAnswer(sub, target, explanation), null);
        }

        if ("speaking".equals(sub.questionType())) {
            if (sub.speechAttemptId() == null) {
                return new GradedAnswer(new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(no speech attempt)",
                        explanation, List.of()), null);
            }
            long attemptId = sub.speechAttemptId();
            if (usedSpeechAttemptIds.contains(attemptId) || repository.isSpeechAttemptAlreadyUsed(attemptId)) {
                return new GradedAnswer(new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(speech attempt already used)",
                        explanation + " | Each recording can only be submitted once.", List.of()), null);
            }
            Optional<SpeechAttemptSummary> maybeAttempt = speechRepository.findAttemptSummary(attemptId);
            if (maybeAttempt.isEmpty()) {
                return new GradedAnswer(new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(speech attempt not found)",
                        explanation + " | Recorded attempt could not be verified.", List.of()), null);
            }
            SpeechAttemptSummary attempt = maybeAttempt.get();
            if (sessionStartedAt != null && attempt.attemptedAt() != null && !attempt.attemptedAt().isBlank()) {
                try {
                    Instant attemptTime = Instant.parse(attempt.attemptedAt().trim());
                    if (attemptTime.isBefore(sessionStartedAt.minusSeconds(1))) {
                        return new GradedAnswer(new QuizAnswerResult(
                                sub.entryId(), "speaking", false, target.simplified(),
                                "(stale speech attempt)",
                                explanation + " | Recording was created before this quiz started.", List.of()), null);
                    }
                } catch (DateTimeParseException ignored) {
                    // Reject unparseable attempt timestamps? Keep safe mismatch result.
                    return new GradedAnswer(new QuizAnswerResult(
                            sub.entryId(), "speaking", false, target.simplified(),
                            "(invalid speech attempt)",
                            explanation + " | Recording timestamp could not be verified.", List.of()), null);
                }
            }
            String attemptExpected = attempt.expectedText() == null ? "" : attempt.expectedText().trim();
            boolean entryMatches = attempt.entryId() == null || attempt.entryId().longValue() == target.id();
            boolean textMatches = target.simplified().equals(attemptExpected);
            if (!entryMatches || !textMatches) {
                return new GradedAnswer(new QuizAnswerResult(
                        sub.entryId(), "speaking", false, target.simplified(),
                        "(speech attempt mismatch)",
                        explanation + " | Recorded attempt does not match the quiz prompt.", List.of()), null);
            }
            usedSpeechAttemptIds.add(attemptId);
            String recognized = attempt.recognizedText() == null || attempt.recognizedText().isBlank()
                    ? "(no speech detected)"
                    : attempt.recognizedText();
            long overallPct = Math.round(attempt.overallScore() * 100.0);
            long tonePct = Math.round(attempt.toneScore() * 100.0);
            return new GradedAnswer(new QuizAnswerResult(
                    sub.entryId(),
                    "speaking",
                    attempt.passed(),
                    target.simplified(),
                    recognized + " (" + overallPct + "%)",
                    explanation + " | Recognized \"" + recognized + "\" (" + overallPct
                            + "%, tones " + tonePct + "%)",
                    List.of()), attemptId);
        }

        String expected = switch (sub.questionType()) {
            case "meaning_to_hanzi", "cloze", "confusable_choice" -> target.simplified();
            case "tone" -> target.pinyinTone();
            default -> target.definition();
        };
        String submitted = safeText(sub.submittedAnswer());
        boolean correct = expected.equalsIgnoreCase(submitted);
        return new GradedAnswer(new QuizAnswerResult(
                sub.entryId(), sub.questionType(), correct, expected, submitted, explanation, List.of()), null);
    }

    /**
     * Grades single- or multi-character {@code handwriting} and {@code dictation} answers strictly
     * by stroke order and form for every character in the target word.
     *
     * @param sub submitted writing answer
     * @param target canonical vocabulary candidate
     * @param explanation base word explanation
     * @return graded quiz result including per-character feedback
     */
    private QuizAnswerResult gradeWritingAnswer(
            QuizAnswerSubmission sub,
            QuizCandidate target,
            String explanation) {
        String qType = sub.questionType();
        List<String> expectedChars = extractHanziCharacters(target.simplified());
        if (expectedChars.isEmpty()) {
            return new QuizAnswerResult(
                    sub.entryId(), qType, false, target.simplified(), "(no characters)", explanation, List.of());
        }

        List<List<List<PointDto>>> charStrokesList = sub.characterStrokes();
        if (charStrokesList != null && !charStrokesList.isEmpty()) {
            List<CharacterGradeResult> charResults = new ArrayList<>(expectedChars.size());
            boolean allPassed = charStrokesList.size() == expectedChars.size();
            int passedCount = 0;
            List<String> failedNotes = new ArrayList<>();

            for (int i = 0; i < expectedChars.size(); i++) {
                String ch = expectedChars.get(i);
                List<List<PointDto>> charStrokes = i < charStrokesList.size() ? charStrokesList.get(i) : null;
                if (charStrokes == null || charStrokes.isEmpty()) {
                    String msg = "No strokes submitted";
                    charResults.add(new CharacterGradeResult(ch, false, 0.0, msg));
                    allPassed = false;
                    failedNotes.add(ch + ": " + msg);
                } else {
                    Optional<HandwritingEvaluateResponse> eval = handwritingService.evaluate(
                            new HandwritingEvaluateRequest(ch, "freehand", charStrokes));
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
            String detailNote = allPassed
                    ? "All characters passed strict stroke order"
                    : String.join("; ", failedNotes);
            return new QuizAnswerResult(
                    sub.entryId(),
                    qType,
                    allPassed,
                    target.simplified(),
                    submittedSummary,
                    explanation + " | " + detailNote,
                    List.copyOf(charResults));
        }

        // Legacy single-character stroke payload compatibility
        if ("handwriting".equals(qType)
                && sub.strokes() != null
                && !sub.strokes().isEmpty()
                && (expectedChars.size() == 1 || isLegacySingleCharPrompt(sub.promptText()))) {
            String targetChar = sub.targetCharacter() != null && !sub.targetCharacter().isBlank()
                    ? sub.targetCharacter().trim()
                    : expectedChars.get(0);
            Optional<HandwritingEvaluateResponse> eval = handwritingService.evaluate(
                    new HandwritingEvaluateRequest(targetChar, "freehand", sub.strokes()));
            boolean passed = eval.map(HandwritingEvaluateResponse::passed).orElse(false);
            double score = eval.map(HandwritingEvaluateResponse::overallScore).orElse(0.0);
            String summary = eval.map(HandwritingEvaluateResponse::feedbackSummary)
                    .orElse("Character stroke data unavailable.");
            return new QuizAnswerResult(
                    sub.entryId(),
                    "handwriting",
                    passed,
                    targetChar,
                    passed ? "Stroke order passed" : summary,
                    explanation + " | " + summary,
                    List.of(new CharacterGradeResult(targetChar, passed, score, summary)));
        }

        if (("handwriting".equals(qType)
                || "dictation".equals(qType)
                || "confusable_handwriting".equals(qType))
                && sub.strokes() != null
                && !sub.strokes().isEmpty()) {
            return gradeIncompleteLegacyMultiCharStrokes(sub, target, explanation, expectedChars);
        }

        List<CharacterGradeResult> missingResults = new ArrayList<>(expectedChars.size());
        for (String ch : expectedChars) {
            missingResults.add(new CharacterGradeResult(ch, false, 0.0, "No strokes submitted"));
        }
        String legacyTarget = ("handwriting".equals(qType)
                && isLegacySingleCharPrompt(sub.promptText())
                && sub.targetCharacter() != null && !sub.targetCharacter().isBlank())
                ? sub.targetCharacter().trim()
                : target.simplified();
        return new QuizAnswerResult(
                sub.entryId(),
                qType,
                false,
                legacyTarget,
                "(no strokes)",
                explanation + " | No strokes submitted.",
                List.copyOf(missingResults));
    }

    /**
     * Checks whether a quiz prompt came from a legacy single-character handwriting question.
     *
     * @param promptText submitted question prompt text
     * @return {@code true} if the prompt asks for a single character via the legacy prefix
     */
    private boolean isLegacySingleCharPrompt(String promptText) {
        return promptText != null && promptText.startsWith("Write character '");
    }

    /**
     * Grades a legacy single-{@code strokes} payload submitted against a multi-character
     * {@code handwriting} or {@code dictation} question by grading only the first character
     * and failing any remaining unsubmitted characters.
     *
     * @param sub submitted writing answer containing legacy {@code strokes}
     * @param target canonical vocabulary candidate
     * @param explanation base word explanation
     * @param expectedChars ordered expected Hanzi characters for the target word
     * @return graded quiz result with per-character breakdown
     */
    private QuizAnswerResult gradeIncompleteLegacyMultiCharStrokes(
            QuizAnswerSubmission sub,
            QuizCandidate target,
            String explanation,
            List<String> expectedChars) {
        String qType = sub.questionType();
        String firstChar = expectedChars.get(0);
        Optional<HandwritingEvaluateResponse> eval = handwritingService.evaluate(
                new HandwritingEvaluateRequest(firstChar, "freehand", sub.strokes()));
        boolean firstPassed = eval.map(HandwritingEvaluateResponse::passed).orElse(false);
        double firstScore = eval.map(HandwritingEvaluateResponse::overallScore).orElse(0.0);
        String firstSummary = eval.map(HandwritingEvaluateResponse::feedbackSummary)
                .orElse("Character stroke data unavailable.");
        List<CharacterGradeResult> charResults = new ArrayList<>(expectedChars.size());
        charResults.add(new CharacterGradeResult(firstChar, firstPassed, firstScore, firstSummary));
        for (int i = 1; i < expectedChars.size(); i++) {
            charResults.add(new CharacterGradeResult(expectedChars.get(i), false, 0.0, "No strokes submitted"));
        }
        boolean allPassed = expectedChars.size() == 1 && firstPassed;
        int passedCount = firstPassed ? 1 : 0;
        String incompleteLabel = "dictation".equals(qType)
                ? "Incomplete multi-character dictation"
                : "Incomplete multi-character handwriting";
        return new QuizAnswerResult(
                sub.entryId(),
                qType,
                allPassed,
                target.simplified(),
                passedCount + "/" + expectedChars.size() + " characters passed",
                explanation + " | " + (allPassed ? firstSummary : incompleteLabel),
                List.copyOf(charResults));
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
     * Builds a blended candidate pool prioritizing curated visual confusables and same-length
     * HSK homophones before falling back to general candidates.
     *
     * @param level HSK level filter
     * @param focusWeak whether to prioritize weak items in fallback
     * @param count requested question count
     * @return deduplicated candidate list
     */
    private List<QuizCandidate> buildConfusableCandidatePool(int level, boolean focusWeak, int count) {
        Map<Long, QuizCandidate> merged = new LinkedHashMap<>();
        List<String> curatedChars = handwritingService.getCuratedVisualConfusableCharacters();
        List<QuizCandidate> visualPool = new ArrayList<>(
                repository.findCandidatesBySimplifiedList(curatedChars, level));
        List<QuizCandidate> homophonePool = new ArrayList<>(
                repository.findCandidatesWithHomophones(level, count * 3));

        int maxPool = Math.max(visualPool.size(), homophonePool.size());
        for (int i = 0; i < maxPool; i++) {
            if (i < visualPool.size()) {
                QuizCandidate v = visualPool.get(i);
                merged.putIfAbsent(v.id(), v);
            }
            if (i < homophonePool.size()) {
                QuizCandidate h = homophonePool.get(i);
                merged.putIfAbsent(h.id(), h);
            }
        }
        if (merged.size() < count) {
            for (QuizCandidate c : repository.findCandidates(level, focusWeak, false, count * 2)) {
                merged.putIfAbsent(c.id(), c);
            }
        }
        return new ArrayList<>(merged.values());
    }

    /**
     * Gathers up to {@code limit} visually similar or homophone contrast forms for a target entry.
     *
     * @param target target vocabulary entry
     * @param limit maximum contrast items to return
     * @return ordered list of distinct contrast Chinese words or characters
     */
    private List<String> gatherConfusableContrasts(QuizCandidate target, int limit) {
        Set<String> contrasts = new LinkedHashSet<>();
        List<String> chars = extractHanziCharacters(target.simplified());
        if (chars.size() == 1) {
            Optional<ConfusableLookupResponse> confusables = handwritingService.findConfusables(chars.get(0));
            if (confusables.isPresent()) {
                for (ConfusableItemDto item : confusables.get().visuallySimilar()) {
                    if (!item.character().equals(target.simplified())) {
                        contrasts.add(item.character());
                    }
                    if (contrasts.size() >= limit) {
                        return List.copyOf(contrasts);
                    }
                }
                for (ConfusableItemDto item : confusables.get().homophones()) {
                    if (!item.character().equals(target.simplified())) {
                        contrasts.add(item.character());
                    }
                    if (contrasts.size() >= limit) {
                        return List.copyOf(contrasts);
                    }
                }
            }
        }

        String plain = PinyinNormalizer.toPlainPinyin(target.pinyinNumbered());
        int charLen = target.simplified().codePointCount(0, target.simplified().length());
        for (QuizCandidate hom : repository.findHomophoneDistractors(
                target.id(), plain, target.pinyinNumbered(), charLen, 6)) {
            if (!hom.simplified().equals(target.simplified())) {
                contrasts.add(hom.simplified());
            }
            if (contrasts.size() >= limit) {
                break;
            }
        }
        return List.copyOf(contrasts);
    }

    /**
     * Builds four shuffled Chinese word options prioritizing visual confusables and homophones.
     *
     * @param target target vocabulary entry
     * @param levelFilter HSK level filter
     * @return shuffled list of up to four distinct options
     */
    private List<String> buildConfusableWordOptions(QuizCandidate target, int levelFilter) {
        Set<String> opts = new LinkedHashSet<>();
        opts.add(target.simplified());
        for (String contrast : gatherConfusableContrasts(target, 3)) {
            opts.add(contrast);
            if (opts.size() >= 4) {
                break;
            }
        }
        if (opts.size() < 4) {
            for (QuizCandidate dist : repository.findDistractors(target.id(), levelFilter, 8)) {
                opts.add(dist.simplified());
                if (opts.size() >= 4) {
                    break;
                }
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
     * Extracts all Hanzi code points from a Chinese string in order, preserving duplicates.
     *
     * @param text Chinese text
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
     * Checks whether stroke geometry is available for every character in the given list.
     *
     * @param chars ordered Hanzi character list
     * @return {@code true} if {@code chars} is non-empty and all characters have stroke data
     */
    private boolean hasStrokeDataForAll(List<String> chars) {
        if (chars == null || chars.isEmpty()) {
            return false;
        }
        for (String ch : chars) {
            if (handwritingService.getCharacter(ch).isEmpty()) {
                return false;
            }
        }
        return true;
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
     * Exception thrown when a quiz references a custom word list not found in the active profile.
     */
    public static class PracticeWordListNotFoundException extends RuntimeException {

        /**
         * Constructs the exception with an explanatory error message.
         *
         * @param message error detail
         */
        public PracticeWordListNotFoundException(String message) {
            super(message);
        }
    }

    /**
     * Exception thrown when a quiz references a custom word list that contains zero vocabulary entries.
     */
    public static class PracticeWordListEmptyException extends RuntimeException {

        /**
         * Constructs the exception with an explanatory error message.
         *
         * @param message error detail
         */
        public PracticeWordListEmptyException(String message) {
            super(message);
        }
    }

    /**
     * Exception thrown when a learner attempts to re-submit an already completed quiz session.
     */
    public static class QuizSessionAlreadyCompletedException extends RuntimeException {

        /**
         * Constructs the exception with an explanatory error message.
         *
         * @param message error detail
         */
        public QuizSessionAlreadyCompletedException(String message) {
            super(message);
        }
    }

    /**
     * Redacts occurrences of the target word or its characters from a dictation prompt definition.
     *
     * @param definition raw English gloss definition
     * @param simplified target simplified Chinese word
     * @param chars extracted Hanzi characters of the target word
     * @return sanitized prompt text with target Hanzi removed or masked
     */
    private String redactDictationPrompt(String definition, String simplified, List<String> chars) {
        if (definition == null || definition.isBlank()) {
            return "Write the dictated word";
        }
        String sanitized = definition;
        if (simplified != null && !simplified.isBlank()) {
            sanitized = sanitized
                    .replace(" (" + simplified + ")", "")
                    .replace("(" + simplified + ")", "")
                    .replace(simplified, "＿".repeat(Math.max(1, chars.size())));
        }
        for (String ch : chars) {
            if (ch != null && !ch.isBlank()) {
                sanitized = sanitized.replace(ch, "＿");
            }
        }
        sanitized = sanitized.replaceAll("\\s{2,}", " ").trim();
        return sanitized.isBlank() ? "Write the dictated word" : sanitized;
    }

    /**
     * Parses a tokenized example phrase into a shuffled {@code sentence_reorder} question containing
     * 4–8 non-punctuation word tokens, guaranteeing the shuffled sequence differs from canonical order.
     *
     * @param phrase candidate tokenized example phrase
     * @return built quiz item pairing client DTO and canonical expected sentence, or {@code null} if unsuitable
     */
    private BuiltQuizItem buildReorderFromPhrase(PracticeRepository.ReorderPhrase phrase) {
        if (phrase == null || phrase.tokensJson() == null || phrase.tokensJson().isBlank()) {
            return null;
        }
        if (phrase.englishTranslation() == null || phrase.englishTranslation().isBlank()) {
            return null;
        }
        List<String> rawTokens;
        try {
            rawTokens = TOKEN_MAPPER.readValue(phrase.tokensJson(), new TypeReference<>() {
            });
        } catch (RuntimeException ex) {
            return null;
        }
        if (rawTokens == null || rawTokens.isEmpty()) {
            return null;
        }
        List<String> wordTokens = new ArrayList<>();
        for (String token : rawTokens) {
            if (token == null) {
                continue;
            }
            String cleaned = stripPunctuationAndWhitespace(token);
            if (!cleaned.isEmpty() && cleaned.codePoints().anyMatch(
                    cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
                wordTokens.add(cleaned);
            }
        }
        if (wordTokens.size() < 4 || wordTokens.size() > 8) {
            return null;
        }
        Set<String> uniqueTokens = new HashSet<>(wordTokens);
        if (uniqueTokens.size() < 2) {
            return null;
        }

        List<String> shuffled = new ArrayList<>(wordTokens);
        for (int attempt = 0; attempt < 12; attempt++) {
            Collections.shuffle(shuffled, ThreadLocalRandom.current());
            if (!shuffled.equals(wordTokens)) {
                break;
            }
        }
        if (shuffled.equals(wordTokens)) {
            Collections.rotate(shuffled, 1);
        }

        String expectedSentence = String.join("", wordTokens);
        QuizQuestionDto dto = new QuizQuestionDto(
                phrase.entryId(),
                "sentence_reorder",
                phrase.englishTranslation().trim(),
                "Tap words in order (" + wordTokens.size() + " words)",
                List.copyOf(shuffled),
                null,
                List.of(),
                wordTokens.size(),
                phrase.audioClipKey());
        return new BuiltQuizItem(dto, expectedSentence);
    }

    /**
     * Strips whitespace and Chinese/ASCII punctuation from text for normalized sentence grading.
     *
     * @param text raw text
     * @return stripped text, or empty string when input is null
     */
    private String stripPunctuationAndWhitespace(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return PUNCT_STRIP.matcher(text).replaceAll("");
    }

    /**
     * Generates unambiguous measure-word collocation ({@code 量词}) questions from HSK nouns with
     * CC-CEDICT {@code CL:} annotations, preferring specific non-{@code 个} classifiers first.
     *
     * @param level HSK level filter ({@code 0} for all levels)
     * @param listId optional custom word list ID
     * @param focusWeak whether to prioritize weak items with SRS lapses
     * @param count requested number of questions
     * @return generated quiz items with authoritative primary classifier answers
     */
    private List<BuiltQuizItem> buildMeasureWordQuestions(
            int level,
            Long listId,
            boolean focusWeak,
            int count) {
        List<MeasureWordCandidate> rawCandidates = repository.findMeasureWordCandidates(
                level, listId, focusWeak, Math.max(count * 6, 30));
        List<BuiltQuizItem> specificItems = new ArrayList<>();
        List<BuiltQuizItem> generalItems = new ArrayList<>();
        Set<String> seenSimplified = new HashSet<>();

        for (MeasureWordCandidate cand : rawCandidates) {
            if (specificItems.size() >= count) {
                break;
            }
            if (cand.simplified() == null || !seenSimplified.add(cand.simplified())) {
                continue;
            }
            Set<String> validClassifiers = extractClassifiers(cand.cedictDefinitions());
            if (validClassifiers.isEmpty()) {
                continue;
            }
            String primarySpecific = null;
            for (String cl : validClassifiers) {
                if (!"个".equals(cl)) {
                    primarySpecific = cl;
                    break;
                }
            }
            String expected = primarySpecific != null
                    ? primarySpecific
                    : validClassifiers.iterator().next();
            List<String> options = buildClassifierOptions(expected, validClassifiers);
            if (options.size() < 2) {
                continue;
            }
            QuizQuestionDto dto = new QuizQuestionDto(
                    cand.entryId(),
                    "measure_word",
                    "一 ___ " + cand.simplified(),
                    cand.pinyinTone() + " — " + cand.definition(),
                    options,
                    null,
                    List.of(),
                    0,
                    cand.audioClipKey());
            BuiltQuizItem item = new BuiltQuizItem(dto, expected);
            if (primarySpecific != null) {
                specificItems.add(item);
            } else {
                generalItems.add(item);
            }
        }

        List<BuiltQuizItem> result = new ArrayList<>(count);
        for (BuiltQuizItem item : specificItems) {
            if (result.size() >= count) {
                break;
            }
            result.add(item);
        }
        if (result.size() < count) {
            for (BuiltQuizItem item : generalItems) {
                if (result.size() >= count) {
                    break;
                }
                result.add(item);
            }
        }
        return result;
    }

    /**
     * Builds up to four shuffled classifier options containing {@code expected} and distractors
     * strictly excluding every documented valid classifier for the noun.
     *
     * @param expected canonical expected classifier
     * @param allValid all valid classifiers documented for the noun
     * @return shuffled option list
     */
    private List<String> buildClassifierOptions(String expected, Set<String> allValid) {
        List<String> distractors = new ArrayList<>();
        for (String cl : COMMON_CLASSIFIERS) {
            if (!cl.equals(expected) && !allValid.contains(cl)) {
                distractors.add(cl);
            }
        }
        Collections.shuffle(distractors, ThreadLocalRandom.current());
        List<String> options = new ArrayList<>(4);
        options.add(expected);
        for (int i = 0; i < distractors.size() && options.size() < 4; i++) {
            options.add(distractors.get(i));
        }
        Collections.shuffle(options, ThreadLocalRandom.current());
        return options;
    }

    /**
     * Parses all simplified Chinese classifiers (1–2 CJK characters) listed inside CC-CEDICT
     * {@code CL:...} annotations.
     *
     * @param cedictDefinitions raw or concatenated CC-CEDICT definition strings
     * @return ordered set of valid simplified classifiers
     */
    private Set<String> extractClassifiers(String cedictDefinitions) {
        Set<String> classifiers = new LinkedHashSet<>();
        if (cedictDefinitions == null || cedictDefinitions.isBlank()) {
            return classifiers;
        }
        Matcher sectionMatcher = CL_SECTION_PATTERN.matcher(cedictDefinitions);
        while (sectionMatcher.find()) {
            String section = sectionMatcher.group(1);
            for (String piece : section.split(",")) {
                String cleaned = BRACKET_PINYIN_PATTERN.matcher(piece).replaceAll("").trim();
                int pipeIdx = cleaned.indexOf('|');
                if (pipeIdx >= 0 && pipeIdx + 1 < cleaned.length()) {
                    cleaned = cleaned.substring(pipeIdx + 1).trim();
                }
                Matcher cjkMatcher = CJK_RUN_PATTERN.matcher(cleaned);
                if (cjkMatcher.find()) {
                    String cl = cjkMatcher.group();
                    if (cl.length() >= 1 && cl.length() <= 2) {
                        classifiers.add(cl);
                    }
                }
            }
        }
        return classifiers;
    }

    /**
     * Generates polyphone reading ({@code 多音字}) questions for multi-character HSK words
     * containing characters with two or more distinct non-neutral readings.
     *
     * @param level HSK level filter ({@code 0} for all levels)
     * @param listId optional custom word list ID
     * @param focusWeak whether to prioritize entries with SRS lapses
     * @param count requested number of questions
     * @return generated quiz items with authoritative target-character syllable readings
     */
    private List<BuiltQuizItem> buildPolyphoneQuestions(
            int level,
            Long listId,
            boolean focusWeak,
            int count) {
        PolyphoneIndex index = getPolyphoneIndex();
        if (index.allOccurrences().isEmpty()) {
            return List.of();
        }

        List<PolyphoneOccurrence> pool = new ArrayList<>();
        if (listId != null) {
            Set<Long> allowedEntryIds = new HashSet<>(repository.findWordListEntryIds(listId));
            for (PolyphoneOccurrence occ : index.allOccurrences()) {
                if (allowedEntryIds.contains(occ.entryId())) {
                    pool.add(occ);
                }
            }
        } else if (level > 0) {
            for (PolyphoneOccurrence occ : index.allOccurrences()) {
                if (occ.hskLevel() == level) {
                    pool.add(occ);
                }
            }
            if (pool.isEmpty()) {
                pool.addAll(index.allOccurrences());
            }
        } else {
            pool.addAll(index.allOccurrences());
        }

        Collections.shuffle(pool, ThreadLocalRandom.current());
        if (focusWeak) {
            Set<Long> weakIds = new HashSet<>(repository.findWeakEntryIds(200));
            if (!weakIds.isEmpty()) {
                List<PolyphoneOccurrence> weakFirst = new ArrayList<>(pool.size());
                List<PolyphoneOccurrence> rest = new ArrayList<>(pool.size());
                for (PolyphoneOccurrence occ : pool) {
                    if (weakIds.contains(occ.entryId())) {
                        weakFirst.add(occ);
                    } else {
                        rest.add(occ);
                    }
                }
                weakFirst.addAll(rest);
                pool = weakFirst;
            }
        }

        List<BuiltQuizItem> items = new ArrayList<>(count);
        Set<String> seenChars = new HashSet<>();
        Set<Long> seenEntries = new HashSet<>();
        List<PolyphoneOccurrence> overflow = new ArrayList<>();

        for (PolyphoneOccurrence occ : pool) {
            if (items.size() >= count) {
                break;
            }
            if (seenEntries.contains(occ.entryId())) {
                continue;
            }
            if (seenChars.contains(occ.character())) {
                overflow.add(occ);
                continue;
            }
            BuiltQuizItem item = buildPolyphoneItem(occ, index);
            if (item != null) {
                items.add(item);
                seenChars.add(occ.character());
                seenEntries.add(occ.entryId());
            }
        }

        if (items.size() < count) {
            for (PolyphoneOccurrence occ : overflow) {
                if (items.size() >= count) {
                    break;
                }
                if (seenEntries.contains(occ.entryId())) {
                    continue;
                }
                BuiltQuizItem item = buildPolyphoneItem(occ, index);
                if (item != null) {
                    items.add(item);
                    seenEntries.add(occ.entryId());
                }
            }
        }
        return items;
    }

    /**
     * Constructs a single polyphone question with contrasting character readings padded with
     * tone variants up to four options and audio suppressed to avoid leaking the answer.
     *
     * @param occ target polyphone occurrence
     * @param index cached polyphone index
     * @return built quiz item, or {@code null} if fewer than two distinct readings exist
     */
    private BuiltQuizItem buildPolyphoneItem(PolyphoneOccurrence occ, PolyphoneIndex index) {
        Map<String, List<PolyphoneOccurrence>> readings = index.byChar().get(occ.character());
        if (readings == null || readings.size() < 2) {
            return null;
        }
        Set<String> optionSet = new LinkedHashSet<>();
        optionSet.add(occ.reading());
        for (String altReading : readings.keySet()) {
            if (!altReading.equals(occ.reading())) {
                optionSet.add(altReading);
                if (optionSet.size() >= 4) {
                    break;
                }
            }
        }
        if (optionSet.size() < 4) {
            String basePlain = PinyinNormalizer.toPlainPinyin(occ.reading())
                    .replace("v", "u:")
                    .trim();
            if (!basePlain.isEmpty() && !basePlain.contains(" ")) {
                String normalizedBase = basePlain.replace("u:", "v");
                for (int tone = 1; tone <= 4 && optionSet.size() < 4; tone++) {
                    String variant = PinyinNormalizer.toToneMarkedPinyin(normalizedBase + tone);
                    if (variant != null && !variant.isBlank() && hasToneMark(variant)) {
                        optionSet.add(variant.toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        if (optionSet.size() < 2) {
            return null;
        }
        List<String> options = new ArrayList<>(optionSet);
        Collections.shuffle(options, ThreadLocalRandom.current());
        QuizQuestionDto dto = new QuizQuestionDto(
                occ.entryId(),
                "polyphone",
                occ.simplified() + " · Reading of 【" + occ.character() + "】",
                occ.definition(),
                options,
                occ.character(),
                List.of(occ.character()),
                1,
                null);
        return new BuiltQuizItem(dto, occ.reading());
    }

    /**
     * Formats a concise contrasting word example showing another reading of a polyphone character
     * for post-answer grading explanations.
     *
     * @param targetCharacter single polyphone character
     * @param expectedReading expected syllable reading in the quiz prompt
     * @return contrast explanation suffix, or empty string if unavailable
     */
    private String buildPolyphoneContrastNote(String targetCharacter, String expectedReading) {
        if (targetCharacter == null || targetCharacter.isBlank()) {
            return "";
        }
        PolyphoneIndex index = getPolyphoneIndex();
        Map<String, List<PolyphoneOccurrence>> readings = index.byChar().get(targetCharacter.trim());
        if (readings == null || readings.size() < 2) {
            return "";
        }
        for (Map.Entry<String, List<PolyphoneOccurrence>> entry : readings.entrySet()) {
            if (!entry.getKey().equalsIgnoreCase(expectedReading) && !entry.getValue().isEmpty()) {
                PolyphoneOccurrence contrast = entry.getValue().get(0);
                return " | Contrast: " + contrast.simplified() + " (" + contrast.pinyinTone() + ")";
            }
        }
        return "";
    }

    /**
     * Lazily constructs and caches the read-only polyphone reading index from HSK 1–9 compounds.
     *
     * @return populated {@link PolyphoneIndex}
     */
    private PolyphoneIndex getPolyphoneIndex() {
        PolyphoneIndex cached = polyphoneIndex;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (polyphoneIndex != null) {
                return polyphoneIndex;
            }
            List<PolyphoneWordRow> rows = repository.findAllCompoundWordsForPolyphones();
            Map<String, Map<String, List<PolyphoneOccurrence>>> rawByChar = new HashMap<>();
            for (PolyphoneWordRow row : rows) {
                if (row.simplified() == null || row.pinyinTone() == null || row.pinyinTone().isBlank()) {
                    continue;
                }
                List<String> chars = extractHanziCharacters(row.simplified());
                String[] syllables = row.pinyinTone().trim().split("\\s+");
                if (chars.size() < 2 || chars.size() != syllables.length) {
                    continue;
                }
                for (int i = 0; i < chars.size(); i++) {
                    String ch = chars.get(i);
                    if (SANDHI_ONLY_CHARS.contains(ch)) {
                        continue;
                    }
                    String reading = syllables[i].trim().toLowerCase(Locale.ROOT);
                    if (!hasToneMark(reading)) {
                        continue;
                    }
                    PolyphoneOccurrence occ = new PolyphoneOccurrence(
                            row.entryId(),
                            row.simplified(),
                            row.hskLevel(),
                            row.pinyinTone(),
                            row.definition(),
                            ch,
                            reading);
                    rawByChar
                            .computeIfAbsent(ch, k -> new LinkedHashMap<>())
                            .computeIfAbsent(reading, k -> new ArrayList<>())
                            .add(occ);
                }
            }

            Map<String, Map<String, List<PolyphoneOccurrence>>> filtered = new LinkedHashMap<>();
            List<PolyphoneOccurrence> allOccurrences = new ArrayList<>();
            for (Map.Entry<String, Map<String, List<PolyphoneOccurrence>>> entry : rawByChar.entrySet()) {
                if (entry.getValue().size() >= 2) {
                    Map<String, List<PolyphoneOccurrence>> immutableReadings = new LinkedHashMap<>();
                    for (Map.Entry<String, List<PolyphoneOccurrence>> rEntry : entry.getValue().entrySet()) {
                        List<PolyphoneOccurrence> list = List.copyOf(rEntry.getValue());
                        immutableReadings.put(rEntry.getKey(), list);
                        allOccurrences.addAll(list);
                    }
                    filtered.put(entry.getKey(), Collections.unmodifiableMap(immutableReadings));
                }
            }
            PolyphoneIndex built = new PolyphoneIndex(
                    Collections.unmodifiableMap(filtered),
                    List.copyOf(allOccurrences));
            if (!filtered.isEmpty()) {
                polyphoneIndex = built;
            }
            return built;
        }
    }

    /**
     * Checks whether a pinyin syllable contains a Mandarin lexical tone diacritic.
     *
     * @param syllable lowercase tone-marked pinyin syllable
     * @return {@code true} if the syllable carries tone 1–4 marking
     */
    private boolean hasToneMark(String syllable) {
        if (syllable == null || syllable.isEmpty()) {
            return false;
        }
        for (int i = 0; i < syllable.length(); i++) {
            if (TONED_VOWELS.indexOf(syllable.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Single occurrence of a polyphone character inside an HSK compound word.
     *
     * @param entryId HSK entry primary key
     * @param simplified simplified Chinese compound word
     * @param hskLevel HSK level
     * @param pinyinTone full tone-marked pinyin of the compound word
     * @param definition primary English definition
     * @param character single polyphone character
     * @param reading lowercase tone-marked reading of {@code character} in this word
     */
    private record PolyphoneOccurrence(
            long entryId,
            String simplified,
            int hskLevel,
            String pinyinTone,
            String definition,
            String character,
            String reading) {
    }

    /**
     * Read-only cached lookup index of true non-neutral polyphone characters across HSK 1–9.
     *
     * @param byChar map from polyphone character to map of distinct readings and occurrences
     * @param allOccurrences flat list of all qualifying compound word occurrences
     */
    private record PolyphoneIndex(
            Map<String, Map<String, List<PolyphoneOccurrence>>> byChar,
            List<PolyphoneOccurrence> allOccurrences) {
    }

    /**
     * Internal wrapper pairing a generated quiz question DTO with an optional authoritative
     * expected answer stored in {@code quiz_session_questions}.
     *
     * @param question client-facing quiz question DTO
     * @param expectedAnswer authoritative expected answer (used by {@code sentence_reorder},
     *                       {@code measure_word}, and {@code polyphone}), or {@code null}
     */
    private record BuiltQuizItem(QuizQuestionDto question, String expectedAnswer) {
    }

    /**
     * Internal wrapper pairing a graded answer result with any verified speech attempt ID consumed.
     *
     * @param result graded quiz answer result
     * @param verifiedSpeechAttemptId optional single-use speech attempt ID to persist
     */
    private record GradedAnswer(QuizAnswerResult result, Long verifiedSpeechAttemptId) {
    }
}
