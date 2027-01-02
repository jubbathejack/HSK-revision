package com.hsk.app.placement;

import com.hsk.app.placement.PlacementModels.PlacementAnswerRequest;
import com.hsk.app.placement.PlacementModels.PlacementAnswerResponse;
import com.hsk.app.placement.PlacementModels.PlacementApplyRequest;
import com.hsk.app.placement.PlacementModels.PlacementLevelStatDto;
import com.hsk.app.placement.PlacementModels.PlacementOptionDto;
import com.hsk.app.placement.PlacementModels.PlacementQuestionDto;
import com.hsk.app.placement.PlacementModels.PlacementResultDto;
import com.hsk.app.placement.PlacementModels.PlacementStartResponse;
import com.hsk.app.practice.PracticeRepository;
import com.hsk.app.practice.PracticeRepository.QuizCandidate;
import com.hsk.app.profile.ProfileContext;
import com.hsk.app.progress.ProgressModels.LearnerPreferencesDto;
import com.hsk.app.progress.ProgressModels.UpdateLearnerPreferencesRequest;
import com.hsk.app.progress.ProgressRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * In-memory profile-scoped adaptive staircase placement service spanning HSK 1–9.
 */
@Service
public class PlacementService {

    /**
     * Total questions asked in a standard adaptive placement run.
     */
    private static final int TOTAL_STEPS = 12;

    /**
     * Initial HSK level probed on question 1.
     */
    private static final int START_LEVEL = 2;

    /**
     * Maximum concurrent active placement sessions kept in memory.
     */
    private static final int MAX_SESSIONS = 200;

    /**
     * Expiration window for idle placement sessions.
     */
    private static final Duration SESSION_TTL = Duration.ofMinutes(60);

    /**
     * Cycled question types across placement steps.
     */
    private static final List<String> QUESTION_TYPES = List.of(
            "hanzi_to_meaning",
            "meaning_to_hanzi",
            "tone");

    /**
     * Practice repository providing level-filtered HSK vocabulary candidates.
     */
    private final PracticeRepository practiceRepository;

    /**
     * Progress repository used to persist the calibrated target level and onboarding flag.
     */
    private final ProgressRepository progressRepository;

    /**
     * Bounded in-memory map of active placement sessions keyed by opaque session ID.
     */
    private final Map<String, ActivePlacementSession> sessions = new ConcurrentHashMap<>();

    /**
     * Constructs the placement service.
     *
     * @param practiceRepository practice repository
     * @param progressRepository progress repository
     */
    public PlacementService(PracticeRepository practiceRepository, ProgressRepository progressRepository) {
        this.practiceRepository = practiceRepository;
        this.progressRepository = progressRepository;
    }

    /**
     * Starts a fresh 12-question adaptive staircase placement session for the active profile.
     *
     * @return session ID and initial question
     */
    public PlacementStartResponse startSession() {
        evictExpiredSessions();
        long profileId = ProfileContext.currentProfileId();
        String sessionId = UUID.randomUUID().toString();
        ActivePlacementSession session = new ActivePlacementSession(profileId, START_LEVEL, Instant.now());
        BuiltQuestion first = buildNextQuestion(session);
        session.currentQuestion = first;
        sessions.put(sessionId, session);
        return new PlacementStartResponse(sessionId, first.dto());
    }

    /**
     * Grades the submitted answer for an active placement session and returns either the next
     * adaptive question or the final calibrated placement recommendation.
     *
     * @param request placement answer payload
     * @return optional answer response, empty when session is missing, expired, or owned by another profile
     */
    public Optional<PlacementAnswerResponse> submitAnswer(PlacementAnswerRequest request) {
        evictExpiredSessions();
        ActivePlacementSession session = sessions.get(request.sessionId());
        if (session == null || session.profileId != ProfileContext.currentProfileId()) {
            return Optional.empty();
        }
        synchronized (session) {
            if (session.currentQuestion == null) {
                return Optional.empty();
            }
            BuiltQuestion q = session.currentQuestion;
            String chosen = request.selectedOption().trim();
            boolean correct = q.expectedAnswer().equals(chosen);
            int level = q.dto().hskLevel();

            session.askedByLevel.merge(level, 1, Integer::sum);
            if (correct) {
                session.correctCount++;
                session.correctByLevel.merge(level, 1, Integer::sum);
                session.currentLevel = Math.min(7, level + 1);
            } else {
                session.currentLevel = Math.max(1, level - 1);
            }
            session.answeredCount++;
            session.touchedAt = Instant.now();

            String explanation = correct
                    ? "Correct! " + q.explanation()
                    : "Not quite — answer: " + q.explanation();

            if (session.answeredCount >= TOTAL_STEPS) {
                PlacementResultDto result = buildResult(session);
                sessions.remove(request.sessionId());
                session.currentQuestion = null;
                return Optional.of(new PlacementAnswerResponse(
                        correct, q.expectedAnswer(), explanation, true, null, result));
            }

            BuiltQuestion next = buildNextQuestion(session);
            if (next == null) {
                PlacementResultDto result = buildResult(session);
                sessions.remove(request.sessionId());
                session.currentQuestion = null;
                return Optional.of(new PlacementAnswerResponse(
                        correct, q.expectedAnswer(), explanation, true, null, result));
            }

            session.currentQuestion = next;
            return Optional.of(new PlacementAnswerResponse(
                    correct, q.expectedAnswer(), explanation, false, next.dto(), null));
        }
    }

    /**
     * Persists the learner's chosen or recommended placement level and marks onboarding completed.
     *
     * @param request placement apply payload
     * @return updated learner preferences snapshot
     */
    @Transactional
    public LearnerPreferencesDto applyPlacement(PlacementApplyRequest request) {
        return progressRepository.upsertLearnerPreferences(new UpdateLearnerPreferencesRequest(
                true,
                request.recommendedLevel(),
                request.targetExamDate(),
                request.dailyMinutesGoal()));
    }

    /**
     * Generates the next adaptive question at {@code session.currentLevel} avoiding repeated entries.
     *
     * @param session active placement session
     * @return built question with expected answer, or {@code null} if no candidates remain
     */
    private BuiltQuestion buildNextQuestion(ActivePlacementSession session) {
        int level = Math.clamp(session.currentLevel, 1, 7);
        List<QuizCandidate> pool = new ArrayList<>(practiceRepository.findCandidates(level, false, false, 30));
        if (pool.size() < 4) {
            pool = new ArrayList<>(practiceRepository.findCandidates(0, false, false, 30));
        }
        if (pool.isEmpty()) {
            return null;
        }
        Collections.shuffle(pool, ThreadLocalRandom.current());

        QuizCandidate target = null;
        for (QuizCandidate c : pool) {
            if (!session.usedEntryIds.contains(c.id()) && c.definition() != null && !c.definition().isBlank()) {
                target = c;
                break;
            }
        }
        if (target == null) {
            target = pool.get(0);
        }
        session.usedEntryIds.add(target.id());

        String qType = QUESTION_TYPES.get(session.answeredCount % QUESTION_TYPES.size());
        if ("tone".equals(qType) && (target.pinyinTone() == null || target.pinyinTone().isBlank())) {
            qType = "hanzi_to_meaning";
        }

        String prompt;
        String promptPinyin = "";
        String subPrompt;
        String expected;
        List<PlacementOptionDto> options = new ArrayList<>(4);
        Set<String> seenValues = new LinkedHashSet<>();

        switch (qType) {
            case "meaning_to_hanzi" -> {
                prompt = shortenDefinition(target.definition());
                subPrompt = "Choose the matching Chinese word";
                expected = target.simplified();
                options.add(new PlacementOptionDto(target.simplified(), target.simplified()));
                seenValues.add(target.simplified());
                for (QuizCandidate d : pool) {
                    if (options.size() >= 4) {
                        break;
                    }
                    if (d.id() != target.id() && seenValues.add(d.simplified())) {
                        options.add(new PlacementOptionDto(d.simplified(), d.simplified()));
                    }
                }
            }
            case "tone" -> {
                prompt = target.simplified();
                subPrompt = "Choose the correct pinyin and tones";
                expected = target.pinyinTone().trim();
                options.add(new PlacementOptionDto(expected, expected));
                seenValues.add(expected);
                for (QuizCandidate d : pool) {
                    if (options.size() >= 4) {
                        break;
                    }
                    String pin = d.pinyinTone() == null ? "" : d.pinyinTone().trim();
                    if (d.id() != target.id() && !pin.isEmpty() && seenValues.add(pin)) {
                        options.add(new PlacementOptionDto(pin, pin));
                    }
                }
            }
            default -> {
                qType = "hanzi_to_meaning";
                prompt = target.simplified();
                subPrompt = "Choose the best English meaning";
                expected = shortenDefinition(target.definition());
                options.add(new PlacementOptionDto(expected, expected));
                seenValues.add(expected);
                for (QuizCandidate d : pool) {
                    if (options.size() >= 4) {
                        break;
                    }
                    String def = shortenDefinition(d.definition());
                    if (d.id() != target.id() && !def.isEmpty() && seenValues.add(def)) {
                        options.add(new PlacementOptionDto(def, def));
                    }
                }
            }
        }

        Collections.shuffle(options, ThreadLocalRandom.current());
        String explanation = target.simplified() + " (" + target.pinyinTone() + ") — "
                + shortenDefinition(target.definition());

        PlacementQuestionDto dto = new PlacementQuestionDto(
                session.answeredCount,
                TOTAL_STEPS,
                level,
                qType,
                prompt,
                promptPinyin,
                subPrompt,
                List.copyOf(options));
        return new BuiltQuestion(dto, expected, explanation);
    }

    /**
     * Computes the final recommended HSK level and breakdown from session history.
     *
     * @param session completed placement session
     * @return placement result summary
     */
    private PlacementResultDto buildResult(ActivePlacementSession session) {
        TreeMap<Integer, PlacementLevelStatDto> sorted = new TreeMap<>();
        int highestPassed = 0;
        for (Map.Entry<Integer, Integer> entry : session.askedByLevel.entrySet()) {
            int lvl = entry.getKey();
            int asked = entry.getValue();
            int corr = session.correctByLevel.getOrDefault(lvl, 0);
            sorted.put(lvl, new PlacementLevelStatDto(lvl, asked, corr));
            if (asked >= 2 && ((double) corr / asked) >= 0.65 && lvl > highestPassed) {
                highestPassed = lvl;
            }
        }
        int total = Math.max(1, session.answeredCount);
        int accuracyPct = (int) Math.round((session.correctCount * 100.0) / total);
        int recommended = highestPassed > 0
                ? highestPassed
                : (accuracyPct < 40 ? 1 : Math.clamp(session.currentLevel, 1, 7));
        String label = recommended == 7 ? "HSK 7–9" : "HSK " + recommended;
        return new PlacementResultDto(
                recommended,
                label,
                session.correctCount,
                session.answeredCount,
                accuracyPct,
                List.copyOf(sorted.values()));
    }

    /**
     * Removes expired sessions and caps total active session count.
     */
    private void evictExpiredSessions() {
        Instant cutoff = Instant.now().minus(SESSION_TTL);
        sessions.entrySet().removeIf(e -> e.getValue().touchedAt.isBefore(cutoff));
        if (sessions.size() > MAX_SESSIONS) {
            List<String> keys = new ArrayList<>(sessions.keySet());
            for (int i = 0; i < keys.size() - MAX_SESSIONS; i++) {
                sessions.remove(keys.get(i));
            }
        }
    }

    /**
     * Trims verbose CC-CEDICT-style definitions down to a concise option label.
     *
     * @param raw raw definition text
     * @return concise option string
     */
    private String shortenDefinition(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.length() <= 72) {
            return trimmed;
        }
        int semi = trimmed.indexOf(';');
        if (semi > 8 && semi <= 72) {
            return trimmed.substring(0, semi).trim();
        }
        return trimmed.substring(0, 69).trim() + "…";
    }

    /**
     * Internal representation of a generated placement question paired with its expected answer.
     *
     * @param dto client-facing question payload
     * @param expectedAnswer canonical correct option value
     * @param explanation concise answer explanation
     */
    private record BuiltQuestion(PlacementQuestionDto dto, String expectedAnswer, String explanation) {
    }

    /**
     * Mutable session state guarded per-instance for a single active placement test.
     */
    private static final class ActivePlacementSession {

        /**
         * Owning learner profile ID.
         */
        private final long profileId;

        /**
         * Entry IDs already presented in this session.
         */
        private final Set<Long> usedEntryIds = new HashSet<>();

        /**
         * Total questions asked keyed by HSK level.
         */
        private final Map<Integer, Integer> askedByLevel = new HashMap<>();

        /**
         * Correctly answered questions keyed by HSK level.
         */
        private final Map<Integer, Integer> correctByLevel = new HashMap<>();

        /**
         * Current adaptive HSK probe level.
         */
        private int currentLevel;

        /**
         * Number of questions answered so far.
         */
        private int answeredCount;

        /**
         * Total correct answers recorded so far.
         */
        private int correctCount;

        /**
         * Currently pending question awaiting an answer.
         */
        private BuiltQuestion currentQuestion;

        /**
         * Last interaction timestamp used for TTL eviction.
         */
        private volatile Instant touchedAt;

        /**
         * Creates a new active placement session.
         *
         * @param profileId owning profile primary key
         * @param startLevel initial HSK level
         * @param now creation timestamp
         */
        private ActivePlacementSession(long profileId, int startLevel, Instant now) {
            this.profileId = profileId;
            this.currentLevel = startLevel;
            this.touchedAt = now;
        }
    }
}
