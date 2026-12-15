package com.hsk.app.handwriting;

import com.hsk.app.handwriting.HandwritingModels.CharacterPracticeDto;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateRequest;
import com.hsk.app.handwriting.HandwritingModels.HandwritingEvaluateResponse;
import com.hsk.app.handwriting.HandwritingModels.HandwritingTargetSummary;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckRequest;
import com.hsk.app.handwriting.HandwritingModels.StrokeCheckResponse;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service coordinating character stroke retrieval, strict stroke-order evaluation,
 * and attempt persistence.
 */
@Service
public class HandwritingService {

    /**
     * Repository for Hanzi stroke geometry and attempt history.
     */
    private final HandwritingRepository repository;

    /**
     * Geometric matcher enforcing strict stroke order.
     */
    private final StrictStrokeMatcher strokeMatcher;

    /**
     * Constructs the handwriting service.
     *
     * @param repository handwriting repository
     * @param strokeMatcher strict stroke matcher
     */
    public HandwritingService(HandwritingRepository repository, StrictStrokeMatcher strokeMatcher) {
        this.repository = repository;
        this.strokeMatcher = strokeMatcher;
    }

    /**
     * Lists characters available for handwriting practice.
     *
     * @param level HSK level filter ({@code 0} for all HSK 1–9)
     * @param limit page size
     * @param offset pagination offset
     * @return list of character summaries
     */
    public List<HandwritingTargetSummary> listCharacters(int level, int limit, int offset) {
        return repository.listPracticeCharacters(level, Math.clamp(limit, 1, 200), Math.max(0, offset));
    }

    /**
     * Loads full stroke practice geometry for a single character.
     *
     * @param character single UTF-8 CJK character
     * @return optional practice DTO
     */
    public Optional<CharacterPracticeDto> getCharacter(String character) {
        if (character == null || character.isBlank()) {
            return Optional.empty();
        }
        return repository.findCharacter(character.trim());
    }

    /**
     * Validates a single guided stroke at {@code request.strokeIndex()} without persisting.
     *
     * @param request guided stroke payload
     * @return optional stroke validation response, empty if character stroke data is unavailable
     */
    public Optional<StrokeCheckResponse> checkStroke(StrokeCheckRequest request) {
        return repository.findCharacter(request.character().trim())
                .map(dto -> strokeMatcher.checkSingleStroke(
                        request.strokeIndex(),
                        request.points(),
                        dto.medians()));
    }

    /**
     * Evaluates a complete character drawing strictly in stroke order and persists the attempt.
     *
     * @param request complete drawing evaluation payload
     * @return optional evaluation result, empty if character stroke data is unavailable
     */
    @Transactional
    public Optional<HandwritingEvaluateResponse> evaluate(HandwritingEvaluateRequest request) {
        String ch = request.character().trim();
        Optional<CharacterPracticeDto> maybeChar = repository.findCharacter(ch);
        if (maybeChar.isEmpty()) {
            return Optional.empty();
        }
        CharacterPracticeDto dto = maybeChar.get();
        HandwritingEvaluateResponse response = strokeMatcher.evaluateCharacter(
                ch, request.mode(), request.strokes(), dto.medians());
        repository.recordAttempt(
                ch,
                request.mode(),
                response.expectedStrokeCount(),
                response.actualStrokeCount(),
                response.orderMatched(),
                response.overallScore(),
                response.passed());
        return Optional.of(response);
    }
}
