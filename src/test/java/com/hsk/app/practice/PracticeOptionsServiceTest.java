package com.hsk.app.practice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableItemDto;
import com.hsk.app.handwriting.HandwritingModels.ConfusableLookupResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.PointDto;
import com.hsk.app.handwriting.HandwritingService;
import com.hsk.app.practice.PracticeModels.QuizAnswerSubmission;
import com.hsk.app.practice.PracticeModels.QuizQuestionDto;
import com.hsk.app.practice.PracticeModels.QuizSessionDto;
import com.hsk.app.practice.PracticeModels.StartQuizRequest;
import com.hsk.app.practice.PracticeModels.StartTonePairDrillRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizRequest;
import com.hsk.app.practice.PracticeModels.SubmitQuizResponse;
import com.hsk.app.practice.PracticeRepository.QuizCandidate;
import com.hsk.app.speech.SpeechRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PracticeOptionsServiceTest {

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
    void confusableChoiceAndHandwritingModesSurfacePeersAndGradeStrictly() {
        QuizCandidate yi = new QuizCandidate(10L, "已", 2, "yǐ", "yi3", "already", null);
        when(handwritingService.getCuratedVisualConfusableCharacters()).thenReturn(List.of("已", "己"));
        when(repository.findCandidatesBySimplifiedList(List.of("已", "己"), 2)).thenReturn(List.of(yi));
        when(repository.findCandidatesWithHomophones(2, 3)).thenReturn(List.of());
        when(handwritingService.findConfusables("已")).thenReturn(Optional.of(new ConfusableLookupResponse(
                "已",
                List.of(new ConfusableItemDto("己", 11L, 1, "jǐ", "self", 3, "己", "", "Classic visual pair")),
                List.of(new ConfusableItemDto("以", 12L, 1, "yǐ", "by", 4, "人", "", "Same pinyin & tone")))));
        when(repository.findHomophoneDistractors(10L, "yi", "yi3", 1, 6)).thenReturn(List.of());
        when(repository.findDistractors(10L, 2, 8)).thenReturn(List.of(
                new QuizCandidate(13L, "大", 1, "dà", "da4", "big", null)));
        when(repository.createSession(2, "confusable_choice", 1)).thenReturn(81L);
        when(repository.createSession(2, "confusable_handwriting", 1)).thenReturn(82L);
        when(repository.findSessionMeta(81L)).thenReturn(Optional.of(
                new com.hsk.app.practice.PracticeRepository.QuizSessionMeta(
                        81L, "confusable_choice", 1, java.time.Instant.now(), null, null)));
        when(repository.findSessionMeta(82L)).thenReturn(Optional.of(
                new com.hsk.app.practice.PracticeRepository.QuizSessionMeta(
                        82L, "confusable_handwriting", 1, java.time.Instant.now(), null, null)));
        when(repository.findSessionQuestions(81L)).thenReturn(List.of());
        when(repository.findSessionQuestions(82L)).thenReturn(List.of());
        when(repository.findCandidateById(10L)).thenReturn(Optional.of(yi));
        when(handwritingService.getCharacter("已")).thenReturn(Optional.of(new CharacterPracticeDto(
                "已", 2, 3, "己", "？", List.of("yǐ"), List.of(), List.of(), null)));

        QuizSessionDto choiceSession = service.startQuiz(new StartQuizRequest(2, "confusable_choice", 1, false));
        QuizQuestionDto cq = choiceSession.questions().get(0);
        assertEquals("confusable_choice", cq.questionType());
        assertTrue(cq.options().containsAll(List.of("已", "己", "以")));

        SubmitQuizResponse choiceGrade = service.submitQuiz(new SubmitQuizRequest(
                81L,
                List.of(new QuizAnswerSubmission(
                        10L, "confusable_choice", cq.promptText(), "已", null, null, null, null))))
                .orElseThrow();
        assertTrue(choiceGrade.results().get(0).correct());

        QuizSessionDto hwSession = service.startQuiz(new StartQuizRequest(2, "confusable_handwriting", 1, false));
        QuizQuestionDto hq = hwSession.questions().get(0);
        assertEquals("confusable_handwriting", hq.questionType());
        assertTrue(hq.hintText().contains("己"));

        List<List<PointDto>> strokePass = List.of(List.of(new PointDto(100, 100), new PointDto(200, 100)));
        when(handwritingService.evaluate(any())).thenReturn(Optional.of(
                new HandwritingEvaluateResponse("已", "freehand", true, true, 3, 3, 0.9, "Passed", List.of())));
        SubmitQuizResponse hwGrade = service.submitQuiz(new SubmitQuizRequest(
                82L,
                List.of(new QuizAnswerSubmission(
                        10L, "confusable_handwriting", hq.promptText(), "confusable_handwriting",
                        null, null, null, List.of(strokePass)))))
                .orElseThrow();
        assertTrue(hwGrade.results().get(0).correct());
    }

    @Test
    void startTonePairDrillFiltersMatchingTonePairsAndSandhiRules() {
        QuizCandidate t2t3 = new QuizCandidate(1L, "回答", 2, "huí dá", "hui2 da2", "answer", "rd_1");
        QuizCandidate t3t3 = new QuizCandidate(2L, "你好", 1, "nǐ hǎo", "ni3 hao3", "hello", "rd_2");
        QuizCandidate buT4 = new QuizCandidate(3L, "不要", 1, "bú yào", "bu2 yao4", "don't", "rd_3");
        QuizCandidate yiT2 = new QuizCandidate(4L, "一定", 2, "yí dìng", "yi2 ding4", "certainly", "rd_4");

        when(repository.findTwoCharCandidates(0, false)).thenReturn(List.of(t2t3, t3t3, buT4, yiT2));
        when(repository.createSession(eq(0), eq("tone_pair_2_2"), anyInt())).thenReturn(91L);
        when(repository.createSession(eq(0), eq("tone_pair_third_tone_sandhi"), anyInt())).thenReturn(92L);
        when(repository.createSession(eq(0), eq("tone_pair_bu_sandhi"), anyInt())).thenReturn(93L);
        when(repository.createSession(eq(0), eq("tone_pair_yi_to_t2"), anyInt())).thenReturn(94L);

        QuizSessionDto pairSession = service.startTonePairDrill(
                new StartTonePairDrillRequest(0, 2, 2, "speaking", "", 5));
        assertEquals(1, pairSession.questions().size());
        assertEquals("回答", pairSession.questions().get(0).promptText());

        QuizSessionDto thirdSession = service.startTonePairDrill(
                new StartTonePairDrillRequest(0, 3, 3, "speaking", "third_tone_sandhi", 5));
        assertEquals(1, thirdSession.questions().size());
        assertEquals("你好", thirdSession.questions().get(0).promptText());

        QuizSessionDto buSession = service.startTonePairDrill(
                new StartTonePairDrillRequest(0, 4, 4, "speaking", "bu_sandhi", 5));
        assertEquals(1, buSession.questions().size());
        assertEquals("不要", buSession.questions().get(0).promptText());

        QuizSessionDto yiSession = service.startTonePairDrill(
                new StartTonePairDrillRequest(0, 1, 4, "speaking", "yi_to_t2", 5));
        assertEquals(1, yiSession.questions().size());
        assertEquals("一定", yiSession.questions().get(0).promptText());
    }
}
