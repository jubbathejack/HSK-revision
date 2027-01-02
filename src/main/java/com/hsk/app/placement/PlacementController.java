package com.hsk.app.placement;

import com.hsk.app.placement.PlacementModels.PlacementAnswerRequest;
import com.hsk.app.placement.PlacementModels.PlacementAnswerResponse;
import com.hsk.app.placement.PlacementModels.PlacementApplyRequest;
import com.hsk.app.placement.PlacementModels.PlacementStartResponse;
import com.hsk.app.progress.ProgressModels.LearnerPreferencesDto;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for the 3-minute adaptive staircase HSK 3.0 placement test.
 */
@RestController
@RequestMapping("/api/placement")
@Validated
public class PlacementController {

    /**
     * Service executing adaptive placement sessions and persisting recommendations.
     */
    private final PlacementService placementService;

    /**
     * Constructs the placement controller.
     *
     * @param placementService placement service bean
     */
    public PlacementController(PlacementService placementService) {
        this.placementService = placementService;
    }

    /**
     * Starts a new adaptive placement session for the active learner profile.
     *
     * @return session ID and first question
     */
    @PostMapping("/start")
    public PlacementStartResponse start() {
        return placementService.startSession();
    }

    /**
     * Submits an answer for the active placement question and returns the next step or final result.
     *
     * @param request validated answer payload
     * @return answer feedback alongside next question or result, or HTTP 404 if session is expired/unknown
     */
    @PostMapping("/answer")
    public ResponseEntity<PlacementAnswerResponse> answer(@Valid @RequestBody PlacementAnswerRequest request) {
        return placementService.submitAnswer(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Applies the chosen or recommended HSK level and optional goals to the active learner profile.
     *
     * @param request validated apply payload
     * @return updated learner preferences snapshot
     */
    @PostMapping("/apply")
    public LearnerPreferencesDto apply(@Valid @RequestBody PlacementApplyRequest request) {
        return placementService.applyPlacement(request);
    }
}
