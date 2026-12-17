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
import com.hsk.app.speech.SpeechRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
        when(repository.sessionExists(55L)).thenReturn(true);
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

        // All 4 pass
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

        // One char fails (and one missing/empty slot) -> fails with per-character breakdown
        SubmitQuizResponse partialFail = service.submitQuiz(new SubmitQuizRequest(
                55L,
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
        when(repository.sessionExists(66L)).thenReturn(true);
        when(repository.findCandidateById(201L)).thenReturn(Optional.of(audioWord));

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

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        when(handwritingService.evaluate(any())).thenAnswer(inv -> {
            HandwritingEvaluateRequest req = inv.getArgument(0);
            return Optional.of(new HandwritingEvaluateResponse(
                    req.character(), "freehand", true, true, 1, 1, 0.9, "Passed", List.of()));
        });

        SubmitQuizResponse res = service.submitQuiz(new SubmitQuizRequest(
                66L,
                List.of(new QuizAnswerSubmission(
                        201L, "dictation", q0.promptText(), "dictation", null, null, null,
                        List.of(strokePass, strokePass)))))
                .orElseThrow();
        assertEquals(1, res.correctCount());
        assertTrue(res.results().get(0).correct());
        assertEquals("你好", res.results().get(0).expectedAnswer());
        assertEquals(2, res.results().get(0).characterResults().size());
    }

    @Test
    void handwritingQuizRetainsLegacySingleCharacterGradingCompatibility() {
        QuizCandidate word = new QuizCandidate(
                301L, "好了", 1, "hǎo le", "hao3 le5", "ready; finished", null);
        when(repository.sessionExists(77L)).thenReturn(true);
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
    void multiCharHandwritingRejectsLegacySingleCharPayload() {
        QuizCandidate word = new QuizCandidate(
                302L, "天上", 2, "tiān shàng", "tian1 shang4", "celestial", null);
        when(repository.sessionExists(78L)).thenReturn(true);
        when(repository.findCandidateById(302L)).thenReturn(Optional.of(word));

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        when(handwritingService.evaluate(new HandwritingEvaluateRequest("天", "freehand", strokePass)))
                .thenReturn(Optional.of(new HandwritingEvaluateResponse(
                        "天", "freehand", true, true, 4, 4, 0.91, "Passed", List.of())));

        SubmitQuizResponse res = service.submitQuiz(new SubmitQuizRequest(
                78L,
                List.of(new QuizAnswerSubmission(
                        302L, "handwriting", "Write '天上' in strict stroke order (2 characters)",
                        "handwriting", strokePass, "天", null, null))))
                .orElseThrow();

        assertEquals(0, res.correctCount());
        QuizAnswerResult result = res.results().get(0);
        assertFalse(result.correct());
        assertEquals("天上", result.expectedAnswer());
        assertEquals("1/2 characters passed", result.submittedAnswer());
        assertEquals(2, result.characterResults().size());
        assertTrue(result.characterResults().get(0).passed());
        assertEquals("天", result.characterResults().get(0).character());
        assertFalse(result.characterResults().get(1).passed());
        assertEquals("上", result.characterResults().get(1).character());
        assertEquals("No strokes submitted", result.characterResults().get(1).summary());
    }

    private static CharacterPracticeDto dummyCharDto(String ch) {
        return new CharacterPracticeDto(
                ch, 1, 1, "", "", List.of("a1"), List.of("M 0 0"),
                List.of(List.of(new PointDto(100, 100), new PointDto(200, 100))), null);
    }
}
