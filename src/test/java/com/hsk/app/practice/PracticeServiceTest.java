package com.hsk.app.practice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingService;
import com.hsk.app.practice.PracticeModels.QuizAnswerResult;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import com.hsk.app.practice.PracticeModels.QuizQuestionDto;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeRepository.QuizCandidate;
import com.hsk.app.practice.PracticeRepository.QuizSessionMeta;
import com.hsk.app.practice.PracticeRepository.StoredQuizQuestion;
import com.hsk.app.practice.PracticeService.QuizSessionAlreadyCompletedException;
import com.hsk.app.speech.SpeechRepository;
import com.hsk.app.speech.SpeechRepository.SpeechAttemptSummary;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PracticeServiceTest {

    private PracticeRepository repository;
    private HandwritingService handwritingService;
    private SpeechRepository speechRepository;
    private PracticeService service;

    @BeforeEach
    void setUp() {
        repository = mock(PracticeRepository.class);
        handwritingService = mock(HandwritingService.class);
        speechRepository = mock(SpeechRepository.class);
        service = new PracticeService(repository, handwritingService, speechRepository);
    }

    @Test
    void handwritingQuizIncludesAllCharactersForMultiCharWordAndIdiom() {
        QuizCandidate idiom = new QuizCandidate(
                101L, "四面楚歌", 7, "sì miàn chǔ gē", "si4 mian4 chu3 ge1",
                "surrounded by enemies on all sides", "rd_idiom");

        when(repository.findCandidates(7, false, false, 2)).thenReturn(List.of(idiom));
        when(repository.createSession(7, "handwriting", 1)).thenReturn(55L);
        when(repository.findCandidateById(101L)).thenReturn(Optional.of(idiom));

        for (String ch : List.of("四", "面", "楚", "歌")) {
            when(handwritingService.getCharacter(ch)).thenReturn(Optional.of(dummyCharDto(ch)));
        }

        QuizSessionDto session = service.startQuiz(new StartQuizRequest(7, "handwriting", 1, false));
        assertEquals(1, session.questions().size());
        QuizQuestionDto q = session.questions().get(0);
        assertEquals("handwriting", q.questionType());
        assertEquals("四", q.targetCharacter());
        assertEquals(List.of("四", "面", "楚", "歌"), q.targetCharacters());
        assertEquals(4, q.targetCharacterCount());

        when(repository.findSessionMeta(55L)).thenReturn(Optional.of(
                new QuizSessionMeta(55L, "handwriting", 1, Instant.now(), null, null)));
        when(repository.findSessionQuestions(55L)).thenReturn(List.of(
                new StoredQuizQuestion(0, 101L, "handwriting", q.promptText(), "四")));
        when(repository.findSessionMeta(56L)).thenReturn(Optional.of(
                new QuizSessionMeta(56L, "handwriting", 1, Instant.now(), null, null)));
        when(repository.findSessionQuestions(56L)).thenReturn(List.of(
                new StoredQuizQuestion(0, 101L, "handwriting", q.promptText(), "四")));

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        List<List<PointDto>> strokeFail = List.of(List.of(new PointDto(200, 100), new PointDto(100, 100)));

        for (String ch : List.of("四", "面", "楚", "歌")) {
            when(handwritingService.evaluate(new HandwritingEvaluateRequest(ch, "freehand", strokePass)))
                    .thenReturn(Optional.of(new HandwritingEvaluateResponse(
                            ch, "freehand", true, true, 1, 1, 0.92, "Passed", List.of())));
        }
        when(handwritingService.evaluate(new HandwritingEvaluateRequest("楚", "freehand", strokeFail)))
                .thenReturn(Optional.of(new HandwritingEvaluateResponse(
                        "楚", "freehand", false, false, 1, 1, 0.25, "Wrong stroke order", List.of())));

        // All 4 pass (session 55)
        SubmitQuizResponse allPass = service.submitQuiz(new SubmitQuizRequest(
                55L,
                List.of(new QuizAnswerSubmission(
                        101L, "handwriting", q.promptText(), "handwriting", null, "四", null,
                        List.of(strokePass, strokePass, strokePass, strokePass)))))
                .orElseThrow();
        assertEquals(1, allPass.correctCount());
        QuizAnswerResult passRes = allPass.results().get(0);
        assertTrue(passRes.correct());
        assertEquals("四面楚歌", passRes.expectedAnswer());
        assertEquals("4/4 characters passed", passRes.submittedAnswer());
        assertEquals(4, passRes.characterResults().size());
        assertTrue(passRes.characterResults().stream().allMatch(r -> r.passed()));

        // One char fails (and one missing/empty slot) -> fails with per-character breakdown (session 56)
        SubmitQuizResponse partialFail = service.submitQuiz(new SubmitQuizRequest(
                56L,
                List.of(new QuizAnswerSubmission(
                        101L, "handwriting", q.promptText(), "handwriting", null, "四", null,
                        List.of(strokePass, strokePass, strokeFail, List.of())))))
                .orElseThrow();
        assertEquals(0, partialFail.correctCount());
        QuizAnswerResult failRes = partialFail.results().get(0);
        assertFalse(failRes.correct());
        assertEquals("2/4 characters passed", failRes.submittedAnswer());
        assertEquals(4, failRes.characterResults().size());
        assertTrue(failRes.characterResults().get(0).passed());
        assertTrue(failRes.characterResults().get(1).passed());
        assertFalse(failRes.characterResults().get(2).passed());
        assertFalse(failRes.characterResults().get(3).passed());
        assertEquals("No strokes submitted", failRes.characterResults().get(3).summary());
    }

    @Test
    void dictationQuizHidesHanziAndPinyinAndGradesAllCharacters() {
        QuizCandidate audioWord = new QuizCandidate(
                201L, "你好", 1, "nǐ hǎo", "ni3 hao3", "hello", "rd_nihao");
        QuizCandidate fallbackWord = new QuizCandidate(
                202L, "谢谢", 1, "xiè xie", "xie4 xie5", "thank you", null);

        when(repository.findCandidates(1, false, true, 4)).thenReturn(List.of(audioWord));
        when(repository.findCandidates(1, false, false, 4)).thenReturn(List.of(audioWord, fallbackWord));
        when(repository.createSession(eq(1), eq("dictation"), anyInt())).thenReturn(66L);
        when(repository.findSessionMeta(66L)).thenReturn(Optional.of(
                new QuizSessionMeta(66L, "dictation", 2, Instant.now(), null, null)));
        when(repository.findCandidateById(201L)).thenReturn(Optional.of(audioWord));
        when(repository.findCandidateById(202L)).thenReturn(Optional.of(fallbackWord));

        for (String ch : List.of("你", "好", "谢")) {
            when(handwritingService.getCharacter(ch)).thenReturn(Optional.of(dummyCharDto(ch)));
        }

        QuizSessionDto session = service.startQuiz(new StartQuizRequest(1, "dictation", 2, false));
        assertEquals(2, session.questions().size());

        QuizQuestionDto q0 = session.questions().get(0);
        assertEquals("dictation", q0.questionType());
        assertEquals("hello", q0.promptText());
        assertFalse(q0.hintText().contains("你好"));
        assertFalse(q0.hintText().contains("nǐ"));
        assertNull(q0.targetCharacter());
        assertTrue(q0.targetCharacters().isEmpty());
        assertEquals(2, q0.targetCharacterCount());
        assertEquals("rd_nihao", q0.audioClipKey());

        QuizQuestionDto q1 = session.questions().get(1);
        assertEquals("dictation", q1.questionType());
        assertEquals("thank you", q1.promptText());
        assertFalse(q1.hintText().contains("谢谢"));
        assertFalse(q1.hintText().contains("xiè"));
        assertEquals(2, q1.targetCharacterCount());

        when(repository.findSessionQuestions(66L)).thenReturn(List.of(
                new StoredQuizQuestion(0, 201L, "dictation", q0.promptText(), null),
                new StoredQuizQuestion(1, 202L, "dictation", q1.promptText(), null)));

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        when(handwritingService.evaluate(any())).thenAnswer(inv -> {
            HandwritingEvaluateRequest req = inv.getArgument(0);
            return Optional.of(new HandwritingEvaluateResponse(
                    req.character(), "freehand", true, true, 1, 1, 0.9, "Passed", List.of()));
        });

        // Partial submission (1/2) must grade against the stored 2-question session total
        SubmitQuizResponse res = service.submitQuiz(new SubmitQuizRequest(
                66L,
                List.of(new QuizAnswerSubmission(
                        201L, "dictation", q0.promptText(), "dictation", null, null, null,
                        List.of(strokePass, strokePass)))))
                .orElseThrow();
        assertEquals(2, res.totalQuestions());
        assertEquals(1, res.correctCount());
        assertEquals(0.5, res.score(), 1e-6);
        assertTrue(res.results().get(0).correct());
        assertEquals("你好", res.results().get(0).expectedAnswer());
        assertEquals(2, res.results().get(0).characterResults().size());
        assertFalse(res.results().get(1).correct());
        assertEquals("(no answer submitted)", res.results().get(1).submittedAnswer());
    }

    @Test
    void handwritingQuizRetainsLegacySingleCharacterGradingCompatibility() {
        QuizCandidate word = new QuizCandidate(
                301L, "好了", 1, "hǎo le", "hao3 le5", "ready; finished", null);
        when(repository.findSessionMeta(77L)).thenReturn(Optional.of(
                new QuizSessionMeta(77L, "handwriting", 1, Instant.now(), null, null)));
        when(repository.findSessionQuestions(77L)).thenReturn(List.of());
        when(repository.findCandidateById(301L)).thenReturn(Optional.of(word));

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        when(handwritingService.evaluate(new HandwritingEvaluateRequest("好", "freehand", strokePass)))
                .thenReturn(Optional.of(new HandwritingEvaluateResponse(
                        "好", "freehand", true, true, 1, 1, 0.88, "Passed", List.of())));

        SubmitQuizResponse res = service.submitQuiz(new SubmitQuizRequest(
                77L,
                List.of(new QuizAnswerSubmission(
                        301L, "handwriting", "Write character '好' (from 好了)", "handwriting",
                        strokePass, "好", null, null))))
                .orElseThrow();
        assertEquals(1, res.correctCount());
        assertTrue(res.results().get(0).correct());
        assertEquals("好", res.results().get(0).expectedAnswer());
        assertEquals(1, res.results().get(0).characterResults().size());
    }

    @Test
    void duplicateSubmissionThrowsConflictAndSpoofedAnswersAreIgnored() {
        Instant startedAt = Instant.parse("2026-12-25T10:00:00Z");
        when(repository.findSessionMeta(88L)).thenReturn(Optional.of(
                new QuizSessionMeta(88L, "mixed", 2, startedAt, Instant.now(), null)));

        assertThrows(QuizSessionAlreadyCompletedException.class, () -> service.submitQuiz(
                new SubmitQuizRequest(88L, List.of(new QuizAnswerSubmission(
                        1L, "hanzi_to_meaning", "一", "one", null, null, null, null)))));

        // Spoofed entryId/questionType does not match stored question -> graded incorrect
        QuizCandidate target = new QuizCandidate(401L, "电脑", 2, "diàn nǎo", "dian4 nao3", "computer", null);
        when(repository.findSessionMeta(89L)).thenReturn(Optional.of(
                new QuizSessionMeta(89L, "mixed", 1, startedAt, null, null)));
        when(repository.findSessionQuestions(89L)).thenReturn(List.of(
                new StoredQuizQuestion(0, 401L, "meaning_to_hanzi", "computer", null)));
        when(repository.findCandidateById(401L)).thenReturn(Optional.of(target));

        SubmitQuizResponse spoofRes = service.submitQuiz(new SubmitQuizRequest(
                89L,
                List.of(new QuizAnswerSubmission(
                        999L, "hanzi_to_meaning", "一", "one", null, null, null, null))))
                .orElseThrow();
        assertEquals(1, spoofRes.totalQuestions());
        assertEquals(0, spoofRes.correctCount());
        assertEquals("meaning_to_hanzi", spoofRes.results().get(0).questionType());
        assertEquals("电脑", spoofRes.results().get(0).expectedAnswer());
    }

    @Test
    void staleOrReusedSpeechAttemptIsRejectedDuringQuizGrading() {
        Instant startedAt = Instant.parse("2026-12-25T10:00:00Z");
        QuizCandidate word = new QuizCandidate(501L, "学习", 1, "xué xí", "xue2 xi2", "to study", null);
        when(repository.findSessionMeta(90L)).thenReturn(Optional.of(
                new QuizSessionMeta(90L, "speaking", 2, startedAt, null, null)));
        when(repository.findSessionQuestions(90L)).thenReturn(List.of(
                new StoredQuizQuestion(0, 501L, "speaking", "学习", null),
                new StoredQuizQuestion(1, 501L, "speaking", "学习", null)));
        when(repository.findCandidateById(501L)).thenReturn(Optional.of(word));

        // Attempt 10 was created BEFORE the quiz started (stale)
        when(speechRepository.findAttemptSummary(10L)).thenReturn(Optional.of(
                new SpeechAttemptSummary(10L, 501L, "学习", "学习", 0.95, 0.95, 0.95, true,
                        startedAt.minusSeconds(30).toString())));
        // Attempt 11 was already consumed by a previous quiz answer
        when(repository.isSpeechAttemptAlreadyUsed(11L)).thenReturn(true);

        SubmitQuizResponse res = service.submitQuiz(new SubmitQuizRequest(
                90L,
                List.of(
                        new QuizAnswerSubmission(501L, "speaking", "学习", "speaking", null, null, 10L, null),
                        new QuizAnswerSubmission(501L, "speaking", "学习", "speaking", null, null, 11L, null))))
                .orElseThrow();
        assertEquals(0, res.correctCount());
        assertEquals("(stale speech attempt)", res.results().get(0).submittedAnswer());
        assertEquals("(speech attempt already used)", res.results().get(1).submittedAnswer());
    }

    @Test
    void dictationRedactsTargetHanziFromPromptDefinition() {
        QuizCandidate singleCharLeak = new QuizCandidate(
                601L, "面", 2, "miàn", "mian4",
                "suffix forming location words, as in 前面 'in front'", "rd_mian");
        QuizCandidate parenLeak = new QuizCandidate(
                602L, "结果", 4, "jié guǒ", "jie2 guo3",
                "result; outcome; to kill (结果)", "rd_jieguo");

        when(repository.findCandidates(2, false, true, 2)).thenReturn(List.of(singleCharLeak));
        when(repository.createSession(2, "dictation", 1)).thenReturn(91L);
        for (String ch : List.of("面", "结", "果")) {
            when(handwritingService.getCharacter(ch)).thenReturn(Optional.of(dummyCharDto(ch)));
        }

        QuizSessionDto singleSession = service.startQuiz(new StartQuizRequest(2, "dictation", 1, false));
        String singlePrompt = singleSession.questions().get(0).promptText();
        assertFalse(singlePrompt.contains("面"));
        assertTrue(singlePrompt.contains("前＿"));

        when(repository.findCandidates(4, false, true, 2)).thenReturn(List.of(parenLeak));
        when(repository.createSession(4, "dictation", 1)).thenReturn(92L);

        QuizSessionDto parenSession = service.startQuiz(new StartQuizRequest(4, "dictation", 1, false));
        String parenPrompt = parenSession.questions().get(0).promptText();
        assertFalse(parenPrompt.contains("结果"));
        assertFalse(parenPrompt.contains("结"));
        assertFalse(parenPrompt.contains("果"));
        assertEquals("result; outcome; to kill", parenPrompt);
    }

    private static CharacterPracticeDto dummyCharDto(String ch) {
        return new CharacterPracticeDto(
                ch, 1, 1, "", "", List.of("a1"), List.of("M 0 0"),
                List.of(List.of(new PointDto(100, 100), new PointDto(200, 100))), null);
    }
}
