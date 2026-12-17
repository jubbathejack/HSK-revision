package com.hsk.app.progress;

import com.hsk.app.progress.ProgressAnalyticsModels.ProgressAnalyticsResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing extended learner progress analytics (study heatmap, 7-day due forecast,
 * per-tone accuracy, distinct Hanzi mastery, and recent timed mock HSK exams).
 */
@RestController
@RequestMapping("/api/progress")
public class ProgressAnalyticsController {

    /**
     * Service computing extended progress analytics.
     */
    private final ProgressAnalyticsService analyticsService;

    /**
     * Constructs the progress analytics controller.
     *
     * @param analyticsService progress analytics service bean
     */
    public ProgressAnalyticsController(ProgressAnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    /**
     * Returns extended progress analytics for the active learner profile over the requested heatmap
     * window ({@code days} clamped to {@code 30..365}, defaulting to {@code 90}).
     *
     * @param days optional heatmap window length in days
     * @return extended progress analytics payload
     */
    @GetMapping("/analytics")
    public ProgressAnalyticsResponse analytics(
            @RequestParam(name = "days", required = false, defaultValue = "90") Integer days) {
        return analyticsService.getAnalytics(days);
    }
}
